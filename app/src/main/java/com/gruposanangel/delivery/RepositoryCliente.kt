package com.gruposanangel.delivery.data

import android.content.Context
import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.GeoPoint
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.io.File
import java.util.Date

class RepositoryCliente(private val dao: ClienteDao) {

    private val firestore = FirebaseFirestore.getInstance()
    private val storage = FirebaseStorage.getInstance()
    private val auth = FirebaseAuth.getInstance()

    private var listenerRegistration: ListenerRegistration? = null
    @Volatile
    private var activeListenerSignature: String? = null
    @Volatile
    private var listenerHasError: Boolean = false
    @Volatile
    private var listenerEpoch: Long = 0L
    private val TAG = "ClienteRepository"
    private val repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private val listenerMutex = Mutex()
    private val snapshotProcessingMutex = Mutex()

    private val _isListenerActive = MutableStateFlow(false)
    val isListenerActive: StateFlow<Boolean> = _isListenerActive.asStateFlow()

    // Job para controlar las corrutinas del SnapshotListener y evitar fugas o saturación


    // ============================================================
    // 🔥 1. Guardar local
    // ============================================================
    suspend fun guardarLocal(cliente: ClienteEntity) {
        try {
            dao.insert(cliente)
            Log.d(TAG, "guardarLocal: cliente insertado localmente id=${cliente.id}")
        } catch (e: Exception) {
            Log.e(TAG, "guardarLocal: error al insertar cliente localmente", e)
            throw e
        }
    }


    suspend fun eliminarLocal(id: String) {
        dao.deleteById(id)
    }

    suspend fun obtenerClientesLocalPorId(id: String): ClienteEntity? {
        return dao.getClientePorId(id)
    }

    private data class RutaEfectivaUsuario(
        val esAdmin: Boolean,
        val puesto: String,
        val idRuta: String?,
        val nombreRuta: String?,
        val rutaEspejoId: String?,
        val rutaEspejoNombre: String?,
        val enCobertura: Boolean = false
    ) {
        fun todasLasRutasTexto(): List<String> = listOfNotNull(
            rutaEspejoNombre, rutaEspejoId, nombreRuta, idRuta
        ).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        fun rutaBaseParaItinerarios(): String =
            (rutaEspejoNombre ?: rutaEspejoId ?: nombreRuta ?: idRuta ?: "").trim()
    }

    private suspend fun resolverRutaEfectivaUsuario(
        userDoc: com.google.firebase.firestore.DocumentSnapshot
    ): RutaEfectivaUsuario {
        val puesto = userDoc.getString("puestoTrabajo") ?: ""
        val pLimpio = puesto.trim().uppercase()
        val esAdmin = pLimpio == "CEO" || pLimpio.contains("GERENTE") ||
            pLimpio.contains("SUPERVISOR") || pLimpio.contains("ADMIN") || pLimpio.contains("DIRECCION")

        // 1. Verificar cobertura de emergencia activa (tiene prioridad sobre rutaAsignada)
        @Suppress("UNCHECKED_CAST")
        val cobertura = userDoc.get("coberturaActiva") as? Map<String, Any>
        val expiracion = (cobertura?.get("expiracion") as? Timestamp)?.toDate()?.time ?: 0L
        val esCoberturaValida = cobertura != null && System.currentTimeMillis() < expiracion

        val rutaRef = if (esCoberturaValida) {
            when (val rawCob = cobertura["rutaId"]) {
                is com.google.firebase.firestore.DocumentReference -> rawCob
                is String -> rawCob.trim().takeIf { it.isNotEmpty() }?.let { firestore.collection("rutas").document(it) }
                else -> userDoc.getDocumentReference("rutaAsignada")
            }
        } else {
            userDoc.getDocumentReference("rutaAsignada")
        }

        val idRuta = rutaRef?.id
        var nombreRuta: String? = null
        var rutaEspejoId: String? = null
        var rutaEspejoNombre: String? = null

        if (rutaRef != null) {
            val rutaSnap = try { rutaRef.get().await() } catch (_: Exception) { null }
            nombreRuta = rutaSnap?.getString("nombre") ?: userDoc.getString("ultimaRutaNombre") ?: idRuta
            val espejoRaw = rutaSnap?.get("rutaClientesId")
            when (espejoRaw) {
                is com.google.firebase.firestore.DocumentReference -> {
                    rutaEspejoId = espejoRaw.id.trim().takeIf { it.isNotEmpty() }
                    val espSnap = try { espejoRaw.get().await() } catch (_: Exception) { null }
                    rutaEspejoNombre = espSnap?.getString("nombre")?.trim()?.takeIf { it.isNotEmpty() } ?: rutaEspejoId
                }
                is String -> {
                    val str = espejoRaw.trim().takeIf { it.isNotEmpty() }
                    rutaEspejoId = str
                    if (str != null) {
                        val espSnap = try { firestore.collection("rutas").document(str).get().await() } catch (_: Exception) { null }
                        rutaEspejoNombre = espSnap?.getString("nombre")?.trim()?.takeIf { it.isNotEmpty() } ?: str
                    }
                }
            }
        } else {
            nombreRuta = userDoc.getString("ultimaRutaNombre") ?: userDoc.getString("ultimoAlmacenNombre")
        }

        return RutaEfectivaUsuario(
            esAdmin = esAdmin,
            puesto = puesto,
            idRuta = idRuta,
            nombreRuta = nombreRuta,
            rutaEspejoId = rutaEspejoId,
            rutaEspejoNombre = rutaEspejoNombre,
            enCobertura = esCoberturaValida
        )
    }

    private fun construirFiltroClientesVendedor(rutaInfo: RutaEfectivaUsuario): com.google.firebase.firestore.Filter? {
        val filtros = mutableListOf<com.google.firebase.firestore.Filter>()
        val rutasTexto = rutaInfo.todasLasRutasTexto().take(4)

        rutasTexto.forEach { r ->
            filtros.add(com.google.firebase.firestore.Filter.equalTo("rutaId", r))
        }

        // Estándar actual: Semana A / B + Todas (6 días × 3 = 18; total <= 22 disyunciones, bajo el límite de 30 en Firestore)
        val rutaLimpia = rutaInfo.rutaBaseParaItinerarios().replace(" ", "")
        if (rutaLimpia.isNotEmpty()) {
            val posiblesItinerarios = mutableListOf<String>()
            val dias = listOf("Lun", "Mar", "Mie", "Jue", "Vie", "Sab")
            val ciclos = listOf("A", "B", "Todas")

            dias.forEach { d ->
                ciclos.forEach { c ->
                    posiblesItinerarios.add("${rutaLimpia}_${d}_${c}")
                }
            }
            filtros.add(com.google.firebase.firestore.Filter.arrayContainsAny("itinerarios", posiblesItinerarios))
        }

        return when {
            filtros.isEmpty() -> null
            filtros.size == 1 -> filtros.first()
            else -> com.google.firebase.firestore.Filter.or(*filtros.toTypedArray())
        }
    }

    private fun mapearDocumentoCliente(
        doc: com.google.firebase.firestore.DocumentSnapshot,
        fallbackFechaCreacion: Long? = null
    ): ClienteEntity {
        val remoteLastModified = doc.getLong("lastModified") ?: 0L
        return ClienteEntity(
            id = doc.id,
            nombreNegocio = doc.getString("nombreNegocio") ?: "Sin nombre",
            nombreDueno = doc.getString("nombreDueno") ?: "",
            telefono = doc.getString("telefono") ?: "",
            correo = doc.getString("correo") ?: "",
            tipoExhibidor = doc.getString("tipoExhibidor") ?: "",
            ubicacionLat = doc.getGeoPoint("ubicacion")?.latitude ?: 0.0,
            ubicacionLon = doc.getGeoPoint("ubicacion")?.longitude ?: 0.0,
            fotografiaUrl = doc.getString("FotografiaCliente") ?: doc.getString("fotografiaUrl"),
            activo = doc.getBoolean("activo") ?: true,
            valorCliente = doc.getString("valorCliente") ?: "",
            fechaDeCreacion = doc.getTimestamp("fechaDeCreacion")?.toDate()?.time
                ?: fallbackFechaCreacion
                ?: System.currentTimeMillis(),
            syncStatus = true,
            ownerUid = doc.getString("ownerUid") ?: "",
            lastModified = remoteLastModified,
            rutaId = when (val r = doc.get("rutaId")) {
                is String -> r
                is com.google.firebase.firestore.DocumentReference -> r.id
                else -> null
            },
            itinerarios = (doc.get("itinerarios") as? List<*>)?.mapNotNull { it as? String }
        )
    }

    /**
     * Si el archivo de foto local correspondiente al hash de la URL remota ya existe en disco,
     * devuelve su ruta local para conservarla sin reescribir ni re-descargar.
     */
    private fun obtenerRutaFotoLocalSiExiste(
        context: Context,
        clienteId: String,
        remoteUrl: String?
    ): String? {
        if (remoteUrl.isNullOrBlank()) return null
        if (!remoteUrl.startsWith("http") && !remoteUrl.startsWith("gs://")) {
            val existing = File(remoteUrl)
            return if (existing.exists() && existing.length() > 0L) remoteUrl else null
        }
        val photosDir = File(context.filesDir, "clientes_photos")
        val urlHash = remoteUrl.hashCode().toString()
        val file = File(photosDir, "cliente_${clienteId}_$urlHash.jpg")
        return if (file.exists() && file.length() > 0L) file.absolutePath else null
    }

    /**
     * Obtiene todos los IDs de clientes presentes en los itinerarios activos de la ruta.
     */
    private suspend fun obtenerIdsEnItinerariosDeRuta(rutaInfo: RutaEfectivaUsuario): Set<String> {
        val rutas = rutaInfo.todasLasRutasTexto()
        if (rutas.isEmpty()) return emptySet()

        return try {
            val idsEnItinerarios = LinkedHashSet<String>()
            val itSnap = firestore.collection("rutas_itinerarios")
                .whereIn("rutaId", rutas.take(10))
                .get()
                .await()

            itSnap.documents.forEach { doc ->
                if (doc.getBoolean("activo") == false) return@forEach
                @Suppress("UNCHECKED_CAST")
                val ordenados = doc.get("clientesOrdenados") as? List<Map<String, Any?>> ?: return@forEach
                ordenados.forEach { item ->
                    val cid = (item["clienteId"] as? String)?.trim()
                    if (!cid.isNullOrEmpty()) idsEnItinerarios.add(cid)
                }
            }
            idsEnItinerarios
        } catch (e: Exception) {
            Log.w(TAG, "No se pudieron consultar IDs de rutas_itinerarios: ${e.message}")
            emptySet()
        }
    }

    /**
     * Descarga clientes que pertenezcan a los itinerarios activos de la ruta en 'rutas_itinerarios'
     * pero que no hayan llegado en la consulta principal (ej. clientes con rutaId distinto o sin campo itinerarios).
     */
    private suspend fun descargarClientesFaltantesDeItinerarios(
        idsEnItinerarios: Set<String>,
        yaDescargadosIds: Set<String>,
        localMap: Map<String, ClienteEntity>,
        forceFullSync: Boolean
    ): List<ClienteEntity> {
        if (idsEnItinerarios.isEmpty()) return emptyList()

        return try {
            val faltantes = idsEnItinerarios.filter { cid ->
                !yaDescargadosIds.contains(cid) && (forceFullSync || !localMap.containsKey(cid))
            }
            if (faltantes.isEmpty()) return emptyList()

            val extraClientes = mutableListOf<ClienteEntity>()
            faltantes.chunked(30).forEach { chunk ->
                val snap = firestore.collection("clientes")
                    .whereIn(com.google.firebase.firestore.FieldPath.documentId(), chunk)
                    .get()
                    .await()
                snap.documents.forEach { doc ->
                    val entity = mapearDocumentoCliente(doc)
                    val local = localMap[entity.id]
                    if (local != null && !local.syncStatus && local.lastModified >= entity.lastModified) {
                        return@forEach
                    }
                    extraClientes.add(entity)
                }
            }
            if (extraClientes.isNotEmpty()) {
                Log.d(TAG, "📦 Descargados ${extraClientes.size} clientes adicionales desde rutas_itinerarios.")
            }
            extraClientes
        } catch (e: Exception) {
            Log.w(TAG, "No se pudieron verificar clientes faltantes de itinerarios: ${e.message}")
            emptyList()
        }
    }

    /**
     * 🔥 Descarga de clientes filtrada por Ruta para Vendedores o masiva para Admin.
     * Implementa sincronización incremental para ahorrar datos y tiempo.
     */
    suspend fun descargarClientesFirebase(context: Context, forceFullSync: Boolean = false): Int {
        try {
            val usuarioActual = auth.currentUser?.uid ?: return 0
            val userDoc = firestore.collection("users").document(usuarioActual).get().await()
            val rutaInfo = resolverRutaEfectivaUsuario(userDoc)
            
            // SharedPreferences para persistir el punto de control de sincronización
            val prefs = context.getSharedPreferences("sync_prefs", Context.MODE_PRIVATE)
            val lastSyncKey = "last_client_sync_${usuarioActual}"
            val lastSyncTime = if (forceFullSync) 0L else prefs.getLong(lastSyncKey, 0L)

            Log.d(TAG, "Iniciando descarga (${if (forceFullSync) "FULL" else "INC"}). Rol: ${rutaInfo.puesto}. Ruta: ${rutaInfo.nombreRuta} (ID: ${rutaInfo.idRuta}, Espejo: ${rutaInfo.rutaEspejoNombre})")

            // 1. Petición Filtrada
            var query = firestore.collection("clientes") as com.google.firebase.firestore.Query
            
            // 🔥 FILTRO INCREMENTAL: Solo traer lo que cambió desde la última vez
            if (lastSyncTime > 0) {
                query = query.whereGreaterThan("lastModified", lastSyncTime)
            }

            if (!rutaInfo.esAdmin) {
                val filtroVendedor = construirFiltroClientesVendedor(rutaInfo)
                if (filtroVendedor != null) {
                    query = query.where(filtroVendedor)
                }
            }

            val snapshot = query.get().await()

            // 2. Obtener mapa de clientes locales para comparar
            val localMap = dao.getAllClientes().associateBy { it.id }

            // 3. Procesar documentos de la consulta principal
            val clientesPrincipales = coroutineScope {
                snapshot.documents.map { doc ->
                    async {
                        val id = doc.id
                        val remoteLastModified = doc.getLong("lastModified") ?: 0L
                        val local = localMap[id]

                        // 🛡️ Si tenemos cambios locales sin subir más nuevos, no sobrescribir
                        if (local != null && !local.syncStatus && local.lastModified >= remoteLastModified) {
                            return@async null
                        }
                        // 🛡️ Si ya lo tenemos y no es más nuevo, lo saltamos (A menos que sea FULL SYNC)
                        if (!forceFullSync && local != null && local.syncStatus && remoteLastModified <= local.lastModified) {
                            return@async null
                        }

                        mapearDocumentoCliente(doc)
                    }
                }.awaitAll().filterNotNull()
            }

            // 4. Garantizar que no falte ningún cliente programado en rutas_itinerarios de la ruta del vendedor
            val idsDescargados = snapshot.documents.map { it.id }.toSet()
            val clientesExtraItinerario = if (!rutaInfo.esAdmin) {
                val idsItinerarios = obtenerIdsEnItinerariosDeRuta(rutaInfo)
                descargarClientesFaltantesDeItinerarios(idsItinerarios, idsDescargados, localMap, forceFullSync)
            } else {
                emptyList()
            }

            val clientesParaGuardar = (clientesPrincipales + clientesExtraItinerario).distinctBy { it.id }

            if (clientesParaGuardar.isNotEmpty()) {
                val appContext = context.applicationContext
                val clientesListosParaRoom = clientesParaGuardar.map { c ->
                    val fotoLocal = obtenerRutaFotoLocalSiExiste(appContext, c.id, c.fotografiaUrl)
                    if (fotoLocal != null) c.copy(fotografiaUrl = fotoLocal) else c
                }
                val clientesParaDescargarFoto = clientesParaGuardar.filter { c ->
                    val url = c.fotografiaUrl
                    !url.isNullOrBlank() &&
                        (url.startsWith("http") || url.startsWith("gs://")) &&
                        obtenerRutaFotoLocalSiExiste(appContext, c.id, url) == null
                }

                dao.insertAll(clientesListosParaRoom)
                Log.d(TAG, "Sync exitosa: ${clientesListosParaRoom.size} clientes actualizados.")
                
                // Descarga de fotos solo para los que no existen aún en disco
                if (clientesParaDescargarFoto.isNotEmpty()) {
                    repositoryScope.launch {
                        procesarDescargaFotos(appContext, clientesParaDescargarFoto)
                    }
                }
            } else {
                Log.d(TAG, "No hay cambios nuevos en Firestore.")
            }
            
            // Guardar el nuevo punto de control
            val maxRemoteTime = snapshot.documents.maxOfOrNull { it.getLong("lastModified") ?: 0L } ?: System.currentTimeMillis()
            prefs.edit().putLong(lastSyncKey, maxRemoteTime).apply()
            
            return clientesParaGuardar.size
        } catch (e: Exception) {
            Log.e(TAG, "Error en descarga incremental", e)
            return -1
        }
    }

    private suspend fun procesarDescargaFotos(context: Context, clientes: List<ClienteEntity>) {
        clientes.forEach { cliente ->
            val url = cliente.fotografiaUrl
            if (!url.isNullOrBlank() && (url.startsWith("http") || url.startsWith("gs://"))) {
                val localPath = descargarFotoCliente(url, cliente.id, context)
                if (localPath != null) {
                    val actual = dao.getClientePorId(cliente.id)
                    if (actual != null && actual.fotografiaUrl != localPath) {
                        dao.actualizarFotoLocal(cliente.id, localPath)
                        Log.d(TAG, "Foto actualizada a local para cliente: ${cliente.id}")
                    }
                }
            }
        }
    }


    // ============================================================
    // 🔥 2. Sincronizar con Firebase (sube foto y datos)
    // ============================================================
    fun lanzarSincronizacionEnSegundoPlano(context: Context) {
        val appContext = context.applicationContext
        repositoryScope.launch {
            sincronizarConFirebase(appContext)
        }
    }

    suspend fun sincronizarConFirebase(context: Context): Boolean = syncMutex.withLock {
        val pendientes = try {
            dao.getClientesPendientes()
        } catch (e: Exception) {
            Log.e(TAG, "sincronizarConFirebase: error obteniendo pendientes", e)
            return@withLock false
        }

        if (pendientes.isEmpty()) return@withLock true

        val uid = auth.currentUser?.uid ?: "desconocido"
        var todosSincronizados = true

        pendientes.forEach { cliente ->
            val timeToSync = cliente.lastModified // Usamos el tiempo que ya tiene el objeto
            val ownerUidFinal = cliente.ownerUid.ifBlank { uid }

            try {
                Log.d(TAG, "Sincronizando cliente: ${cliente.nombreNegocio} (ID: ${cliente.id}) -> Ruta: ${cliente.rutaId}")

                // ---------------------------
                // 1) Subir foto a Firebase Storage (Aislado para no bloquear creación en Firestore si falla la foto)
                // ---------------------------
                var downloadUrl: String? = null
                var fotoSubidaPendiente = false
                val rutaFotoLocal = cliente.fotografiaUrl

                if (!rutaFotoLocal.isNullOrBlank()) {
                    val lower = rutaFotoLocal.lowercase()
                    if (lower.startsWith("http") || lower.startsWith("gs://")) {
                        downloadUrl = rutaFotoLocal
                    } else {
                        val file = File(rutaFotoLocal)
                        if (file.exists() && file.length() > 0L) {
                            try {
                                val ref = storage.reference.child("clientes/${cliente.id}.jpg")
                                // Usamos putFile para evitar cargar todo el archivo en memoria RAM
                                ref.putFile(android.net.Uri.fromFile(file)).await()
                                downloadUrl = ref.downloadUrl.await().toString()
                            } catch (e: Exception) {
                                Log.e(TAG, "Error subiendo foto del cliente ${cliente.id}, se subirá el cliente sin foto y se reintentará la foto.", e)
                                fotoSubidaPendiente = true
                            }
                        } else {
                            Log.w(TAG, "Archivo de foto no encontrado o vacío en: $rutaFotoLocal")
                        }
                    }
                }

                // ---------------------------
                // 2) Preparar datos para Firestore
                // ---------------------------
                val data = hashMapOf<String, Any?>(
                    "nombreNegocio" to cliente.nombreNegocio,
                    "nombreDueno" to cliente.nombreDueno,
                    "telefono" to cliente.telefono,
                    "correo" to cliente.correo,
                    "tipoExhibidor" to cliente.tipoExhibidor,
                    "ubicacion" to GeoPoint(cliente.ubicacionLat, cliente.ubicacionLon),
                    "activo" to cliente.activo,
                    "valorCliente" to cliente.valorCliente,
                    "rutaId" to cliente.rutaId,
                    "itinerarios" to (cliente.itinerarios ?: emptyList<String>()),
                    "ownerUid" to ownerUidFinal,
                    "fechaDeCreacion" to Timestamp(Date(cliente.fechaDeCreacion)),
                    "lastModified" to timeToSync
                )

                if (downloadUrl != null) {
                    data["FotografiaCliente"] = downloadUrl
                }

                // 3) Subir datos a Firestore (Operación crítica)
                firestore.collection("clientes")
                    .document(cliente.id)
                    .set(data, SetOptions.merge())
                    .await()

                Log.d(TAG, "✅ Cliente sincronizado en la Nube: ${cliente.id} con Ruta: ${cliente.rutaId}")

                // ---------------------------
                // 4) ACTUALIZAR LOCALMENTE
                // Si la foto quedó pendiente por error de red/Storage, mantenemos syncStatus=false para reintentarla.
                // ---------------------------
                dao.update(
                    cliente.copy(
                        syncStatus = !fotoSubidaPendiente,
                        ownerUid = ownerUidFinal,
                        lastModified = timeToSync
                    )
                )

                if (fotoSubidaPendiente) {
                    todosSincronizados = false
                } else {
                    Log.d(TAG, "Cliente sincronizado exitosamente: ${cliente.id}")
                }

            } catch (e: Exception) {
                Log.e(TAG, "Error sincronizando cliente ${cliente.id}, se reintentará luego.", e)
                todosSincronizados = false
            }
        }
        return@withLock todosSincronizados
    }


    // ============================================================
    // 🔥 3. Listener de cambios desde Firestore (bidireccional)
    // ============================================================
    fun escucharCambiosFirebase(context: Context) {
        val appContext = context.applicationContext
        val expectedEpoch = listenerEpoch

        repositoryScope.launch {
            listenerMutex.withLock {
                try {
                    if (expectedEpoch != listenerEpoch) return@withLock
                    val usuarioActual = auth.currentUser?.uid ?: return@withLock
                    val userDoc = firestore.collection("users").document(usuarioActual).get().await()
                    if (expectedEpoch != listenerEpoch) return@withLock

                    val rutaInfo = resolverRutaEfectivaUsuario(userDoc)
                    if (expectedEpoch != listenerEpoch) return@withLock

                    val nuevaFirma = listOf(
                        usuarioActual,
                        rutaInfo.esAdmin.toString(),
                        rutaInfo.idRuta.orEmpty(),
                        rutaInfo.nombreRuta.orEmpty(),
                        rutaInfo.rutaEspejoId.orEmpty(),
                        rutaInfo.rutaEspejoNombre.orEmpty(),
                        rutaInfo.enCobertura.toString()
                    ).joinToString("|")

                    // 🛡️ Idempotencia por firma de contexto: evitar destruir/reabrir si nada cambió
                    if (listenerRegistration != null && activeListenerSignature == nuevaFirma && !listenerHasError) {
                        Log.d(TAG, "⚡ Listener de Clientes ya activo con la misma firma ($nuevaFirma). Se omite reinicio.")
                        return@withLock
                    }

                    listenerRegistration?.remove()
                    listenerRegistration = null
                    activeListenerSignature = nuevaFirma
                    listenerHasError = false

                    Log.d(TAG, "📡 Iniciando Listener de Clientes. Ruta: ${rutaInfo.nombreRuta} (ID: ${rutaInfo.idRuta}, Espejo: ${rutaInfo.rutaEspejoNombre}, Cobertura: ${rutaInfo.enCobertura}), EsAdmin: ${rutaInfo.esAdmin}")

                    var query = firestore.collection("clientes") as com.google.firebase.firestore.Query
                    if (!rutaInfo.esAdmin) {
                        val filtroVendedor = construirFiltroClientesVendedor(rutaInfo)
                        if (filtroVendedor != null) {
                            query = query.where(filtroVendedor)
                        }
                    }

                    var reconciliacionServidorHecha = false

                    listenerRegistration = query.addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.e(TAG, "❌ Error en SnapshotListener de Clientes: ${error.message}")
                            listenerHasError = true
                            _isListenerActive.value = false
                            return@addSnapshotListener
                        }
                        if (snapshot == null) {
                            _isListenerActive.value = false
                            return@addSnapshotListener
                        }

                        listenerHasError = false
                        _isListenerActive.value = true
                        val changes = snapshot.documentChanges
                        Log.d(TAG, "🔔 Evento Firestore: ${snapshot.size()} clientes en snapshot (${changes.size} cambios).")

                        repositoryScope.launch {
                            snapshotProcessingMutex.withLock {
                                if (expectedEpoch != listenerEpoch) return@withLock

                                val localClientes = dao.getAllClientes()
                                val localMap = localClientes.associateBy { it.id }
                                val hayRemovidos = changes.any {
                                    it.type == com.google.firebase.firestore.DocumentChange.Type.REMOVED
                                }

                                // 1. Eliminar locales que ya no corresponden a mi ruta o borrados en nube
                                // Solo cuando llega snapshot confirmado del servidor (primera reconciliación o ante REMOVED)
                                if (!snapshot.metadata.hasPendingWrites() &&
                                    !snapshot.metadata.isFromCache &&
                                    (!reconciliacionServidorHecha || hayRemovidos)
                                ) {
                                    reconciliacionServidorHecha = true
                                    val remoteIds = snapshot.documents.map { it.id }.toSet()

                                    // Proteger todos los clientes que sigan programados en algún itinerario A/B o ruta espejo
                                    val idsItinerarios = if (!rutaInfo.esAdmin) {
                                        val idsIt = obtenerIdsEnItinerariosDeRuta(rutaInfo)
                                        val extra = descargarClientesFaltantesDeItinerarios(
                                            idsEnItinerarios = idsIt,
                                            yaDescargadosIds = remoteIds,
                                            localMap = localMap,
                                            forceFullSync = false
                                        )
                                        if (extra.isNotEmpty()) {
                                            val extraParaRoom = extra.map { c ->
                                                val fotoLocal = obtenerRutaFotoLocalSiExiste(appContext, c.id, c.fotografiaUrl)
                                                if (fotoLocal != null) c.copy(fotografiaUrl = fotoLocal) else c
                                            }
                                            dao.insertAll(extraParaRoom)
                                            val extraSinFotoLocal = extra.filter { c ->
                                                val url = c.fotografiaUrl
                                                !url.isNullOrBlank() &&
                                                    (url.startsWith("http") || url.startsWith("gs://")) &&
                                                    obtenerRutaFotoLocalSiExiste(appContext, c.id, url) == null
                                            }
                                            if (extraSinFotoLocal.isNotEmpty()) {
                                                repositoryScope.launch {
                                                    procesarDescargaFotos(appContext, extraSinFotoLocal)
                                                }
                                            }
                                        }
                                        idsIt
                                    } else emptySet()

                                    val idsPermitidos = remoteIds + idsItinerarios
                                    localClientes.filter { it.syncStatus && !idsPermitidos.contains(it.id) }.forEach {
                                        dao.deleteById(it.id)
                                        Log.d(TAG, "🗑️ Cliente eliminado por des-asignación o borrado: ${it.nombreNegocio}")
                                    }
                                }

                                // 2. Procesar únicamente documentChanges (ADDED / MODIFIED) en lote
                                val paraGuardar = mutableListOf<ClienteEntity>()
                                val paraDescargarFotos = mutableListOf<ClienteEntity>()

                                changes.forEach { change ->
                                    if (change.type != com.google.firebase.firestore.DocumentChange.Type.ADDED &&
                                        change.type != com.google.firebase.firestore.DocumentChange.Type.MODIFIED
                                    ) {
                                        return@forEach
                                    }

                                    val doc = change.document
                                    val local = localMap[doc.id]
                                    val remoteEntity = mapearDocumentoCliente(
                                        doc = doc,
                                        fallbackFechaCreacion = local?.fechaDeCreacion
                                    )
                                    val remoteLastModified = remoteEntity.lastModified

                                    // ⚡ BLINDAJE CONTRA SOBREESCRITURA:
                                    // Si tenemos una versión local que no se ha sincronizado y es más nueva o igual
                                    // que la remota, no la sobreescribimos para evitar el efecto "reversa".
                                    if (local != null && !local.syncStatus && local.lastModified >= remoteLastModified) {
                                        Log.d(TAG, "⏳ Saltando actualización remota para ${remoteEntity.nombreNegocio}: cambios locales pendientes.")
                                        return@forEach
                                    }

                                    val urlRemota = remoteEntity.fotografiaUrl
                                    val fotoLocalExistente = obtenerRutaFotoLocalSiExiste(
                                        context = appContext,
                                        clienteId = remoteEntity.id,
                                        remoteUrl = urlRemota
                                    )
                                    val entityFinal = if (fotoLocalExistente != null) {
                                        remoteEntity.copy(fotografiaUrl = fotoLocalExistente)
                                    } else {
                                        remoteEntity
                                    }

                                    // Solo insertar en Room si el cliente es nuevo o cambió realmente algún campo
                                    if (local == null || local != entityFinal) {
                                        paraGuardar.add(entityFinal)
                                    }

                                    // Solo descargar foto si es remota y no existe aún en disco para el hash de esta URL
                                    if (fotoLocalExistente == null &&
                                        !urlRemota.isNullOrBlank() &&
                                        (urlRemota.startsWith("http") || urlRemota.startsWith("gs://"))
                                    ) {
                                        paraDescargarFotos.add(remoteEntity)
                                    }
                                }

                                if (paraGuardar.isNotEmpty()) {
                                    dao.insertAll(paraGuardar)
                                    Log.d(TAG, "✅ Listener Clientes: ${paraGuardar.size} registros actualizados en lote.")
                                }

                                if (paraDescargarFotos.isNotEmpty()) {
                                    repositoryScope.launch {
                                        procesarDescargaFotos(appContext, paraDescargarFotos)
                                    }
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    listenerHasError = true
                    Log.e(TAG, "Error iniciando listener", e)
                }
            }
        }
    }


    suspend fun descargarFotoCliente(
        url: String,
        clienteId: String,
        context: Context
    ): String? {
        return try {
            val photosDir = File(context.filesDir, "clientes_photos")
            if (!photosDir.exists()) photosDir.mkdirs()

            // 🔥 Usamos un hash de la URL para detectar cambios en la imagen
            // aunque el clienteId sea el mismo.
            val urlHash = url.hashCode().toString()
            val fileName = "cliente_${clienteId}_$urlHash.jpg"
            val file = File(photosDir, fileName)

            // ✅ Si ya existe exactamente esta versión, NO volver a descargar
            if (file.exists()) {
                return file.absolutePath
            }

            // 🧹 Borrar versiones anteriores de este mismo cliente para no saturar disco
            photosDir.listFiles { _, name -> name.startsWith("cliente_$clienteId") }?.forEach { it.delete() }

            // 🛡️ ESTRATEGIA SEGURA: Descargar directamente a un archivo (getFile)
            storage.getReferenceFromUrl(url)
                .getFile(file)
                .await()

            Log.d("RepoCliente", "✅ Nueva foto descargada para: $clienteId")
            file.absolutePath
        } catch (e: Exception) {
            Log.e("RepoCliente", "Error descargando foto", e)
            null
        }
    }

    suspend fun actualizarUbicacionClienteLocal(
        clienteId: String,
        lat: Double,
        lon: Double
    ) {
        val now = System.currentTimeMillis()

        dao.actualizarUbicacion(
            clienteId = clienteId,
            lat = lat,
            lon = lon,
            syncStatus = false,
            lastModified = now
        )

        Log.d(TAG, "Ubicación actualizada localmente id=$clienteId")
    }


    fun stopEscuchaFirebase() {
        listenerEpoch++
        listenerRegistration?.remove()
        listenerRegistration = null
        activeListenerSignature = null
        listenerHasError = false
        _isListenerActive.value = false
    }


    fun obtenerClientesLocal(): Flow<List<ClienteEntity>> {
        return dao.getAllClientesFlow()
    }

    suspend fun obtenerClientesLocalNoFlow(): List<ClienteEntity> = withContext(Dispatchers.IO) {
        dao.getAllClientes()
    }
}
