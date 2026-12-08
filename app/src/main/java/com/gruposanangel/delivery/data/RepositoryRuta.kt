package com.gruposanangel.delivery.data

import android.util.Log
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.gruposanangel.delivery.ClienteOrdenado
import com.gruposanangel.delivery.Itinerario
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class RutaMetaRealtime(
    val id: String,
    val nombre: String,
    val activo: Boolean = true,
    val rutaEspejoId: String = "",
    val esEspejo: Boolean = false
)

class RepositoryRuta(
    private val rutaDao: RutaDao,
    private val clienteDao: ClienteDao,
    private val itinerarioDao: ItinerarioDao? = null
) {
    private val db = FirebaseFirestore.getInstance()

    companion object {
        private const val TAG = "RepositoryRuta"
        private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val listenerLock = Any()

        @Volatile private var itinerariosListener: ListenerRegistration? = null
        @Volatile private var rutasListener: ListenerRegistration? = null
        @Volatile private var primerSnapshotItinerariosRecibido: Boolean = false

        private val _itinerariosMemoria = MutableStateFlow<List<Itinerario>>(emptyList())
        val itinerariosMemoriaFlow: StateFlow<List<Itinerario>> = _itinerariosMemoria.asStateFlow()

        private val _itinerariosVersion = MutableStateFlow(0L)
        val itinerariosVersionFlow: StateFlow<Long> = _itinerariosVersion.asStateFlow()

        private val _rutasMeta = MutableStateFlow<List<RutaMetaRealtime>>(emptyList())
        val rutasMetaFlow: StateFlow<List<RutaMetaRealtime>> = _rutasMeta.asStateFlow()

        fun obtenerItinerariosEnMemoria(): List<Itinerario> = _itinerariosMemoria.value

        fun normalizarClaveRuta(raw: String): String =
            raw.trim().replace(" ", "").lowercase()

        private fun normalizarCiclo(ciclo: String): String = when (ciclo.trim().uppercase()) {
            "A", "PAR", "SEMANA A" -> "A"
            "B", "NON", "SEMANA B" -> "B"
            else -> ciclo.trim()
        }

        private fun entityToItinerario(entity: ItinerarioEntity): Itinerario? = try {
            val arr = JSONArray(entity.clientesOrdenadosJson)
            val lista = (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                ClienteOrdenado(
                    clienteId = obj.optString("clienteId", ""),
                    ordenVisita = obj.optInt("ordenVisita", i)
                )
            }
            Itinerario(
                id = entity.id,
                rutaId = entity.rutaId,
                diaSemana = entity.diaSemana,
                frecuencia = entity.frecuencia,
                activo = entity.activo,
                clientesOrdenados = lista,
                lastUpdated = entity.lastUpdated
            )
        } catch (_: Exception) {
            null
        }

        private fun itinerarioToEntity(itinerario: Itinerario): ItinerarioEntity {
            val arr = JSONArray()
            itinerario.clientesOrdenados.forEach { c ->
                arr.put(JSONObject().apply {
                    put("clienteId", c.clienteId)
                    put("ordenVisita", c.ordenVisita)
                })
            }
            return ItinerarioEntity(
                id = itinerario.id,
                rutaId = itinerario.rutaId,
                diaSemana = itinerario.diaSemana,
                frecuencia = itinerario.frecuencia,
                activo = itinerario.activo,
                clientesOrdenadosJson = arr.toString(),
                lastUpdated = itinerario.lastUpdated
            )
        }

        /**
         * Resuelve el itinerario activo del día 100% EN MEMORIA (0 ms, sin llamadas a red ni Room).
         */
        fun resolverItinerarioEnLista(
            lista: List<Itinerario>,
            rutasCandidatas: List<String>,
            dia: String,
            ciclo: String
        ): Itinerario? {
            if (lista.isEmpty() || rutasCandidatas.isEmpty()) return null
            val candidatasLimpias = rutasCandidatas
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { normalizarClaveRuta(it) }
            if (candidatasLimpias.isEmpty()) return null

            val cicloNorm = normalizarCiclo(ciclo)
            val sufijos = listOf(cicloNorm, "Todas").distinct()
            val porIdNorm = lista.associateBy { it.id.trim().lowercase() }

            for (base in candidatasLimpias) {
                val rutaSinEspacios = base.replace(" ", "")
                val encontrados = mutableListOf<Itinerario>()
                for (sufijo in sufijos) {
                    val idBuscado = "${rutaSinEspacios}_${dia}_${sufijo}".lowercase()
                    val it = porIdNorm[idBuscado]
                        ?: lista.firstOrNull { item ->
                            item.activo &&
                                normalizarClaveRuta(item.rutaId) == normalizarClaveRuta(base) &&
                                item.diaSemana.equals(dia, ignoreCase = true) &&
                                normalizarCiclo(item.frecuencia).equals(sufijo, ignoreCase = true)
                        }
                    if (it != null && it.activo && it.clientesOrdenados.isNotEmpty()) {
                        encontrados.add(it)
                    }
                }
                if (encontrados.isNotEmpty()) {
                    if (encontrados.size == 1) return encontrados.first()

                    val baseIt = encontrados.first()
                    val vistos = LinkedHashSet<String>()
                    val combinados = mutableListOf<ClienteOrdenado>()
                    encontrados.forEach { itin ->
                        itin.clientesOrdenados
                            .sortedBy { c -> c.ordenVisita }
                            .forEach { c ->
                                if (c.clienteId.isNotBlank() && vistos.add(c.clienteId)) {
                                    combinados.add(ClienteOrdenado(c.clienteId, combinados.size + 1))
                                }
                            }
                    }
                    return baseIt.copy(clientesOrdenados = combinados)
                }
            }
            return null
        }

        /**
         * Inicia un ÚNICO listener en tiempo real a nivel de app para `rutas_itinerarios` y `rutas`.
         * Mantiene Room y la caché en memoria siempre al día con Firebase para lecturas instantáneas (0 ms).
         */
        fun iniciarSincronizacionTiempoReal(
            itinerarioDao: ItinerarioDao?,
            rutaDao: RutaDao?
        ) {
            val firestore = FirebaseFirestore.getInstance()
            synchronized(listenerLock) {
                if (itinerariosListener == null) {
                    // Precarga instantánea desde Room a memoria antes del primer snapshot
                    if (_itinerariosMemoria.value.isEmpty() && itinerarioDao != null) {
                        syncScope.launch {
                            try {
                                val locales = itinerarioDao.obtenerTodos().mapNotNull(::entityToItinerario)
                                if (locales.isNotEmpty() && _itinerariosMemoria.value.isEmpty()) {
                                    _itinerariosMemoria.value = locales
                                }
                            } catch (_: Exception) { }
                        }
                    }

                    itinerariosListener = firestore.collection("rutas_itinerarios")
                        .addSnapshotListener { snapshot, error ->
                            if (error != null || snapshot == null) {
                                if (error != null) {
                                    Log.w(TAG, "Listener itinerarios en espera/offline: ${error.message}")
                                }
                                return@addSnapshotListener
                            }
                            val lista = snapshot.documents.mapNotNull { doc ->
                                try {
                                    doc.toObject(Itinerario::class.java)?.let { obj ->
                                        if (obj.id.isBlank()) obj.copy(id = doc.id) else obj
                                    }
                                } catch (_: Exception) {
                                    null
                                }
                            }

                            // Evitar borrar caché local si el snapshot viene vacío solo desde caché offline de Firestore
                            val esCacheVacia = snapshot.metadata.isFromCache && lista.isEmpty()
                            if (esCacheVacia && _itinerariosMemoria.value.isNotEmpty()) {
                                return@addSnapshotListener
                            }

                            primerSnapshotItinerariosRecibido = true
                            _itinerariosMemoria.value = lista
                            _itinerariosVersion.value = System.currentTimeMillis()
                            com.gruposanangel.delivery.ui.screens.invalidarCacheRoomSnapshotRuta()

                            if (itinerarioDao != null) {
                                syncScope.launch {
                                    try {
                                        if (lista.isEmpty()) {
                                            if (!snapshot.metadata.isFromCache) {
                                                itinerarioDao.limpiarTodos()
                                            }
                                        } else {
                                            val entities = lista.map(::itinerarioToEntity)
                                            itinerarioDao.insertarTodos(entities)
                                            if (!snapshot.metadata.isFromCache) {
                                                itinerarioDao.eliminarNoIncluidos(entities.map { it.id })
                                            }
                                        }
                                    } catch (e: Exception) {
                                        Log.e(TAG, "Error sincronizando itinerarios a Room", e)
                                    }
                                }
                            }
                        }
                }

                if (rutasListener == null) {
                    rutasListener = firestore.collection("rutas")
                        .addSnapshotListener { snapshot, error ->
                            if (error != null || snapshot == null) {
                                if (error != null) {
                                    Log.w(TAG, "Listener rutas en espera/offline: ${error.message}")
                                }
                                return@addSnapshotListener
                            }
                            if (snapshot.metadata.isFromCache && snapshot.documents.isEmpty() && _rutasMeta.value.isNotEmpty()) {
                                return@addSnapshotListener
                            }

                            val metas = snapshot.documents.map { doc ->
                                val nombre = doc.getString("nombre")?.trim()?.takeIf { it.isNotEmpty() } ?: doc.id
                                val activo = doc.getBoolean("activo") ?: true
                                val espejo = when (val espRaw = doc.get("rutaClientesId") ?: doc.get("rutaEspejoId")) {
                                    is String -> espRaw.trim()
                                    is DocumentReference -> espRaw.id.trim()
                                    else -> ""
                                }
                                val esEspejo = espejo.isNotEmpty() &&
                                    normalizarClaveRuta(espejo) != normalizarClaveRuta(doc.id) &&
                                    normalizarClaveRuta(espejo) != normalizarClaveRuta(nombre)
                                RutaMetaRealtime(
                                    id = doc.id,
                                    nombre = nombre,
                                    activo = activo,
                                    rutaEspejoId = espejo,
                                    esEspejo = esEspejo
                                )
                            }
                            _rutasMeta.value = metas

                            if (rutaDao != null) {
                                val entities = snapshot.documents.map { doc ->
                                    RutaEntity(
                                        id = doc.id,
                                        nombre = doc.getString("nombre") ?: "Sin nombre",
                                        diasVisita = doc.getString("diasVisita") ?: "",
                                        frecuencia = doc.getString("frecuencia") ?: "Semanal",
                                        activo = doc.getBoolean("activo") ?: true,
                                        lastModified = doc.getLong("lastModified") ?: System.currentTimeMillis()
                                    )
                                }
                                syncScope.launch {
                                    try {
                                        entities.forEach { rutaDao.insertarRuta(it) }
                                    } catch (e: Exception) {
                                        Log.e(TAG, "Error sincronizando rutas a Room", e)
                                    }
                                }
                            }
                        }
                }
            }
        }
    }

    fun iniciarEscuchaTiempoReal() {
        iniciarSincronizacionTiempoReal(itinerarioDao, rutaDao)
    }

    /**
     * Observa los itinerarios desde Room en tiempo real (0 latencia de red) mientras el listener
     * de Firebase mantiene Room actualizado automáticamente.
     */
    fun observarItinerariosLocal(): Flow<List<Itinerario>> {
        iniciarEscuchaTiempoReal()
        val dao = itinerarioDao ?: return itinerariosMemoriaFlow
        return dao.observarTodosFlow()
            .map { entities -> entities.mapNotNull(::entityToItinerario) }
            .onEach { lista ->
                if (lista.isNotEmpty() || primerSnapshotItinerariosRecibido) {
                    _itinerariosMemoria.value = lista
                }
            }
    }

    /**
     * Lectura 100% local (RAM -> Room), sin tocar Firestore.
     */
    suspend fun obtenerTodosLosItinerariosLocal(): List<Itinerario> {
        iniciarEscuchaTiempoReal()
        val enMem = _itinerariosMemoria.value
        if (enMem.isNotEmpty()) return enMem
        return withContext(Dispatchers.IO) {
            val locales = itinerarioDao?.obtenerTodos()?.mapNotNull(::entityToItinerario).orEmpty()
            if (locales.isNotEmpty()) {
                _itinerariosMemoria.value = locales
            }
            locales
        }
    }

    /**
     * Resuelve el itinerario del día 100% en local (RAM -> Room), sin llamadas de red.
     */
    suspend fun obtenerItinerarioParaDiaLocal(
        rutasCandidatas: List<String>,
        dia: String,
        ciclo: String
    ): Itinerario? {
        val locales = obtenerTodosLosItinerariosLocal()
        return resolverItinerarioEnLista(locales, rutasCandidatas, dia, ciclo)
    }

    /**
     * Sincroniza las rutas desde Firestore a Room.
     */
    suspend fun descargarRutasDesdeFirebase() {
        try {
            val snapshot = db.collection("rutas").get().await()
            val rutas = snapshot.documents.map { doc ->
                RutaEntity(
                    id = doc.id,
                    nombre = doc.getString("nombre") ?: "Sin nombre",
                    diasVisita = doc.getString("diasVisita") ?: "",
                    frecuencia = doc.getString("frecuencia") ?: "Semanal",
                    activo = doc.getBoolean("activo") ?: true,
                    lastModified = doc.getLong("lastModified") ?: System.currentTimeMillis()
                )
            }
            rutas.forEach { rutaDao.insertarRuta(it) }
            Log.d(TAG, "Se descargaron ${rutas.size} rutas.")
        } catch (e: Exception) {
            Log.e(TAG, "Error descargando rutas", e)
        }
    }

    fun obtenerRutasLocal(): Flow<List<RutaEntity>> = rutaDao.obtenerRutasFlow()

    /**
     * Guarda una ruta en local y la sube a Firebase.
     */
    suspend fun guardarRuta(ruta: RutaEntity) = withContext(Dispatchers.IO) {
        try {
            rutaDao.insertarRuta(ruta)
            db.collection("rutas").document(ruta.id).set(ruta, SetOptions.merge()).await()
        } catch (e: Exception) {
            Log.e(TAG, "Error guardando ruta", e)
        }
    }

    /**
     * Asigna una lista de clientes a una ruta específica.
     */
    suspend fun asignarClientesARuta(rutaId: String, clientesIds: Set<String>) = withContext(Dispatchers.IO) {
        try {
            val batch = db.batch()
            clientesIds.forEach { id ->
                val ref = db.collection("clientes").document(id)
                batch.update(ref, "rutaId", rutaId)
            }
            batch.commit().await()

            clientesIds.forEach { id ->
                val cliente = clienteDao.getClientePorId(id)
                cliente?.let {
                    clienteDao.update(it.copy(rutaId = rutaId, syncStatus = true))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error asignando clientes a ruta", e)
        }
    }

    /**
     * Obtiene todos los clientes de la base de datos local para mapeo rápido.
     */
    suspend fun obtenerTodosLosClientesLocal(): List<ClienteEntity> = withContext(Dispatchers.IO) {
        clienteDao.getAllClientes()
    }

    /**
     * Obtiene un cliente por su ID desde la DB local.
     */
    suspend fun obtenerClienteLocal(id: String): ClienteEntity? = withContext(Dispatchers.IO) {
        clienteDao.getClientePorId(id)
    }

    /**
     * Guarda un itinerario en la colección puente 'rutas_itinerarios'.
     * No toca la colección 'clientes'.
     */
    suspend fun guardarItinerario(itinerario: Itinerario) = withContext(Dispatchers.IO) {
        try {
            val data = hashMapOf(
                "id" to itinerario.id,
                "rutaId" to itinerario.rutaId,
                "diaSemana" to itinerario.diaSemana,
                "frecuencia" to itinerario.frecuencia,
                "activo" to itinerario.activo,
                "lastUpdated" to itinerario.lastUpdated,
                "clientesOrdenados" to itinerario.clientesOrdenados.map {
                    mapOf(
                        "clienteId" to it.clienteId,
                        "ordenVisita" to it.ordenVisita
                    )
                }
            )

            val itinerarioId = itinerario.id

            val docAnterior = db.collection("rutas_itinerarios").document(itinerarioId).get().await()
            val clientesAnteriores = docAnterior.toObject(Itinerario::class.java)
                ?.clientesOrdenados?.map { it.clienteId }?.toSet() ?: emptySet()

            val clientesNuevos = itinerario.clientesOrdenados.map { it.clienteId }.toSet()

            val agregados = clientesNuevos - clientesAnteriores
            val eliminados = clientesAnteriores - clientesNuevos

            val batch = db.batch()
            batch.set(db.collection("rutas_itinerarios").document(itinerarioId), data, SetOptions.merge())

            val nowMs = System.currentTimeMillis()
            agregados.forEach { id ->
                val ref = db.collection("clientes").document(id)
                val clienteLocal = clienteDao.getClientePorId(id)
                if (clienteLocal?.rutaId.isNullOrBlank()) {
                    batch.update(
                        ref,
                        mapOf(
                            "itinerarios" to com.google.firebase.firestore.FieldValue.arrayUnion(itinerarioId),
                            "rutaId" to itinerario.rutaId,
                            "lastModified" to nowMs
                        )
                    )
                } else {
                    batch.update(
                        ref,
                        mapOf(
                            "itinerarios" to com.google.firebase.firestore.FieldValue.arrayUnion(itinerarioId),
                            "lastModified" to nowMs
                        )
                    )
                }
            }

            eliminados.forEach { id ->
                val ref = db.collection("clientes").document(id)
                batch.update(
                    ref,
                    mapOf(
                        "itinerarios" to com.google.firebase.firestore.FieldValue.arrayRemove(itinerarioId),
                        "lastModified" to nowMs
                    )
                )
            }

            batch.commit().await()
            guardarItinerarioLocal(itinerario)
            val actualizados = _itinerariosMemoria.value.filterNot { it.id == itinerario.id } + itinerario
            _itinerariosMemoria.value = actualizados
            _itinerariosVersion.value = System.currentTimeMillis()
            com.gruposanangel.delivery.ui.screens.invalidarCacheRoomSnapshotRuta()

            withContext(Dispatchers.IO) {
                agregados.forEach { id ->
                    val cliente = clienteDao.getClientePorId(id)
                    cliente?.let {
                        val listaActual = it.itinerarios?.toMutableList() ?: mutableListOf()
                        val nuevaRutaId = if (it.rutaId.isNullOrBlank()) itinerario.rutaId else it.rutaId
                        val cambioItinerarios = if (!listaActual.contains(itinerarioId)) {
                            listaActual.add(itinerarioId)
                            true
                        } else {
                            false
                        }
                        if (cambioItinerarios || nuevaRutaId != it.rutaId) {
                            clienteDao.update(it.copy(itinerarios = listaActual, rutaId = nuevaRutaId, lastModified = nowMs))
                        }
                    }
                }
                eliminados.forEach { id ->
                    val cliente = clienteDao.getClientePorId(id)
                    cliente?.let {
                        val listaActual = it.itinerarios?.toMutableList() ?: mutableListOf()
                        if (listaActual.remove(itinerarioId)) {
                            clienteDao.update(it.copy(itinerarios = listaActual, lastModified = nowMs))
                        }
                    }
                }
            }

            Log.d(TAG, "Itinerario y clientes sincronizados: $itinerarioId")
        } catch (e: Exception) {
            Log.e(TAG, "Error guardando itinerario", e)
            throw e
        }
    }

    /**
     * Obtiene un itinerario específico LOCAL-FIRST (RAM -> Room).
     * Solo consulta Firestore si no hay caché local o si `forzarNube = true`.
     */
    suspend fun obtenerItinerario(id: String, forzarNube: Boolean = false): Itinerario? = withContext(Dispatchers.IO) {
        iniciarEscuchaTiempoReal()
        if (!forzarNube) {
            _itinerariosMemoria.value.firstOrNull { it.id.equals(id, ignoreCase = true) }?.let { return@withContext it }
            obtenerItinerarioLocal(id)?.let { return@withContext it }
            // Si ya tenemos itinerarios sincronizados en memoria o Room, no bloquear en red por un slot vacío
            if (primerSnapshotItinerariosRecibido || _itinerariosMemoria.value.isNotEmpty()) {
                return@withContext null
            }
        }
        try {
            val doc = db.collection("rutas_itinerarios").document(id).get().await()
            val remoto = doc.toObject(Itinerario::class.java)
            if (remoto != null) {
                guardarItinerarioLocal(remoto)
                return@withContext remoto
            }
        } catch (e: Exception) {
            Log.w(TAG, "Sin red o fallo obteniendo itinerario $id, usando caché Room: ${e.message}")
        }
        return@withContext obtenerItinerarioLocal(id)
    }

    /**
     * Resuelve el itinerario activo del día LOCAL-FIRST (RAM -> Room, 0 ms).
     * Solo consulta Firestore una vez si la caché local de itinerarios aún está completamente vacía.
     */
    suspend fun obtenerItinerarioParaDia(
        rutasCandidatas: List<String>,
        dia: String,
        ciclo: String
    ): Itinerario? = withContext(Dispatchers.IO) {
        iniciarEscuchaTiempoReal()
        val locales = obtenerTodosLosItinerariosLocal()
        if (locales.isNotEmpty() || primerSnapshotItinerariosRecibido) {
            return@withContext resolverItinerarioEnLista(locales, rutasCandidatas, dia, ciclo)
        }
        val remotos = obtenerTodosLosItinerarios(forzarNube = true)
        return@withContext resolverItinerarioEnLista(remotos, rutasCandidatas, dia, ciclo)
    }

    private suspend fun guardarItinerarioLocal(itinerario: Itinerario) {
        val dao = itinerarioDao ?: return
        try {
            dao.insertarOActualizar(itinerarioToEntity(itinerario))
        } catch (e: Exception) {
            Log.e(TAG, "Error cacheando itinerario local", e)
        }
    }

    private suspend fun obtenerItinerarioLocal(id: String): Itinerario? {
        val entity = itinerarioDao?.obtenerPorId(id) ?: return null
        return entityToItinerario(entity)
    }

    /**
     * Obtiene todos los itinerarios LOCAL-FIRST (RAM -> Room).
     * El listener en tiempo real mantiene Room y la RAM actualizados automáticamente con Firebase.
     * Pasar `forzarNube = true` solo cuando se desee forzar una descarga manual explícita.
     */
    suspend fun obtenerTodosLosItinerarios(forzarNube: Boolean = false): List<Itinerario> = withContext(Dispatchers.IO) {
        iniciarEscuchaTiempoReal()
        if (!forzarNube) {
            val locales = obtenerTodosLosItinerariosLocal()
            if (locales.isNotEmpty()) return@withContext locales
        }
        try {
            val snapshot = db.collection("rutas_itinerarios").get().await()
            val lista = snapshot.documents.mapNotNull { doc ->
                try {
                    doc.toObject(Itinerario::class.java)?.let { obj ->
                        if (obj.id.isBlank()) obj.copy(id = doc.id) else obj
                    }
                } catch (_: Exception) {
                    null
                }
            }
            if (lista.isNotEmpty()) {
                itinerarioDao?.insertarTodos(lista.map(::itinerarioToEntity))
                itinerarioDao?.eliminarNoIncluidos(lista.map { it.id })
                _itinerariosMemoria.value = lista
                _itinerariosVersion.value = System.currentTimeMillis()
                com.gruposanangel.delivery.ui.screens.invalidarCacheRoomSnapshotRuta()
            }
            lista
        } catch (e: Exception) {
            Log.e(TAG, "Error obteniendo todos los itinerarios, usando caché Room", e)
            itinerarioDao?.obtenerTodos()?.mapNotNull(::entityToItinerario) ?: emptyList()
        }
    }
}
