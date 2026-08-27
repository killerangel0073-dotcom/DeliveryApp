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
import kotlinx.coroutines.tasks.await
import java.io.File
import java.util.Date

class RepositoryCliente(private val dao: ClienteDao) {

    private val firestore = FirebaseFirestore.getInstance()
    private val storage = FirebaseStorage.getInstance()
    private val auth = FirebaseAuth.getInstance()

    private var listenerRegistration: ListenerRegistration? = null
    private val TAG = "ClienteRepository"
    private val repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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

    /**
     * 🔥 Descarga de clientes filtrada por Ruta para Vendedores o masiva para Admin.
     * Implementa sincronización incremental para ahorrar datos y tiempo.
     */
    suspend fun descargarClientesFirebase(context: Context, forceFullSync: Boolean = false): Int {
        try {
            val usuarioActual = auth.currentUser?.uid ?: return 0
            val userDoc = firestore.collection("users").document(usuarioActual).get().await()
            val puesto = userDoc.getString("puestoTrabajo") ?: ""
            val esAdmin = puesto in listOf("CEO", "Gerente General")
            
            // SharedPreferences para persistir el punto de control de sincronización
            val prefs = context.getSharedPreferences("sync_prefs", Context.MODE_PRIVATE)
            val lastSyncKey = "last_client_sync_${usuarioActual}"
            val lastSyncTime = if (forceFullSync) 0L else prefs.getLong(lastSyncKey, 0L)

            // Obtener nombre de la ruta asignada y ruta espejo
            val rutaRef = userDoc.getDocumentReference("rutaAsignada")
            var nombreRuta: String? = null
            var rutaEspejo: String? = null
            
            if (rutaRef != null) {
                val rutaSnap = rutaRef.get().await()
                nombreRuta = rutaSnap.getString("nombre")
                rutaEspejo = rutaSnap.getString("rutaClientesId")
            } else {
                nombreRuta = userDoc.getString("ultimoAlmacenNombre")
            }

            Log.d(TAG, "Iniciando descarga incremental (${if(forceFullSync) "FULL" else "INC"}). Rol: $puesto. Ruta: $nombreRuta")

            // 1. Petición Filtrada
            var query = firestore.collection("clientes") as com.google.firebase.firestore.Query
            
            // 🔥 FILTRO INCREMENTAL: Solo traer lo que cambió desde la última vez
            if (lastSyncTime > 0) {
                query = query.whereGreaterThan("lastModified", lastSyncTime)
            }

            if (!esAdmin && !nombreRuta.isNullOrEmpty()) {
                val filtros = mutableListOf<com.google.firebase.firestore.Filter>()
                
                // Filtro por ruta base
                filtros.add(com.google.firebase.firestore.Filter.equalTo("rutaId", nombreRuta))
                
                // Filtro por ruta espejo (si existe)
                if (!rutaEspejo.isNullOrEmpty() && rutaEspejo != nombreRuta) {
                    filtros.add(com.google.firebase.firestore.Filter.equalTo("rutaId", rutaEspejo))
                }

                // Filtro por itinerarios (Plan del día)
                val rutaLimpia = (rutaEspejo ?: nombreRuta).replace(" ", "")
                val posiblesItinerarios = mutableListOf<String>()
                val dias = listOf("Lun", "Mar", "Mie", "Jue", "Vie", "Sab")
                val ciclos = listOf("Par", "Non", "Todas")
                
                dias.forEach { d ->
                    ciclos.forEach { c ->
                        posiblesItinerarios.add("${rutaLimpia}_${d}_${c}")
                    }
                }
                filtros.add(com.google.firebase.firestore.Filter.arrayContainsAny("itinerarios", posiblesItinerarios))

                query = query.where(com.google.firebase.firestore.Filter.or(*filtros.toTypedArray()))
            }

            val snapshot = query.get().await()

            if (snapshot.isEmpty) {
                Log.d(TAG, "No hay cambios nuevos en Firestore.")
                // Actualizamos el reloj de sincronización aunque no haya cambios
                prefs.edit().putLong(lastSyncKey, System.currentTimeMillis()).apply()
                return 0
            }

            // 2. Obtener mapa de clientes locales para comparar
            val localMap = dao.getAllClientes().associateBy { it.id }

            // 3. Procesar documentos
            val clientesParaGuardar = coroutineScope {
                snapshot.documents.map { doc ->
                    async {
                        val id = doc.id
                        val remoteLastModified = doc.getLong("lastModified") ?: 0L
                        val local = localMap[id]

                        // 🛡️ Si ya lo tenemos y no es más nuevo, lo saltamos (A menos que sea FULL SYNC)
                        if (!forceFullSync && local != null && local.syncStatus && remoteLastModified <= local.lastModified) {
                            return@async null
                        }

                        ClienteEntity(
                            id = id,
                            nombreNegocio = doc.getString("nombreNegocio") ?: "",
                            nombreDueno = doc.getString("nombreDueno") ?: "",
                            telefono = doc.getString("telefono") ?: "",
                            correo = doc.getString("correo") ?: "",
                            tipoExhibidor = doc.getString("tipoExhibidor") ?: "",
                            ubicacionLat = doc.getGeoPoint("ubicacion")?.latitude ?: 0.0,
                            ubicacionLon = doc.getGeoPoint("ubicacion")?.longitude ?: 0.0,
                            fotografiaUrl = doc.getString("FotografiaCliente"),
                            activo = doc.getBoolean("activo") ?: true,
                            valorCliente = doc.getString("valorCliente") ?: "",
                            fechaDeCreacion = doc.getTimestamp("fechaDeCreacion")?.toDate()?.time ?: System.currentTimeMillis(),
                            syncStatus = true,
                            ownerUid = doc.getString("ownerUid") ?: "",
                            lastModified = remoteLastModified,
                            rutaId = when(val r = doc.get("rutaId")) {
                                is String -> r
                                is com.google.firebase.firestore.DocumentReference -> r.id
                                else -> null
                            },
                            itinerarios = doc.get("itinerarios") as? List<String>
                        )
                    }
                }.awaitAll().filterNotNull()
            }

            if (clientesParaGuardar.isNotEmpty()) {
                dao.insertAll(clientesParaGuardar)
                Log.d(TAG, "Sync incremental exitosa: ${clientesParaGuardar.size} clientes actualizados.")
                
                // Descarga de fotos solo para los modificados
                CoroutineScope(Dispatchers.IO).launch {
                    procesarDescargaFotos(context, clientesParaGuardar)
                }
            }
            
            // Guardar el nuevo punto de control (el timestamp más alto de lo que bajamos o el actual)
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
                    dao.actualizarFotoLocal(cliente.id, localPath)
                    Log.d(TAG, "Foto actualizada a local para cliente: ${cliente.id}")
                }
            }
        }
    }


    // ============================================================
    // 🔥 2. Sincronizar con Firebase (sube foto y datos)
    // ============================================================
    suspend fun sincronizarConFirebase(context: Context): Boolean {
        val pendientes = try {
            dao.getClientesPendientes()
        } catch (e: Exception) {
            Log.e(TAG, "sincronizarConFirebase: error obteniendo pendientes", e)
            return false
        }

        if (pendientes.isEmpty()) return true

        val uid = auth.currentUser?.uid ?: "desconocido"
        var todosSincronizados = true

        pendientes.forEach { cliente ->
            val timeToSync = cliente.lastModified // Usamos el tiempo que ya tiene el objeto

            try {
                Log.d(TAG, "Sincronizando cliente: ${cliente.nombreNegocio} (ID: ${cliente.id}) -> Ruta: ${cliente.rutaId}")
                
                // ---------------------------
                // 1) Subir foto a Firebase Storage (Usando putFile para eficiencia)
                // ---------------------------
                var downloadUrl: String? = null
                val rutaFotoLocal = cliente.fotografiaUrl

                if (!rutaFotoLocal.isNullOrBlank()) {
                    val lower = rutaFotoLocal.lowercase()
                    if (lower.startsWith("http") || lower.startsWith("gs://")) {
                        downloadUrl = rutaFotoLocal
                    } else {
                        val file = File(rutaFotoLocal)
                        if (file.exists()) {
                            val ref = storage.reference.child("clientes/${cliente.id}.jpg")
                            // Usamos putFile para evitar cargar todo el archivo en memoria RAM
                            ref.putFile(android.net.Uri.fromFile(file)).await()
                            downloadUrl = ref.downloadUrl.await().toString()
                        } else {
                            Log.w(TAG, "Archivo de foto no encontrado en: $rutaFotoLocal")
                        }
                    }
                }

                // ---------------------------
                // 2) Preparar datos para Firestore
                // 2) Preparar datos para Firestore (Uso de UPDATE para evitar borrar otros campos)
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
                // 4) ACTUALIZAR LOCALMENTE SOLO SI TODO LO ANTERIOR FUE EXITOSO
                // ---------------------------
                dao.update(
                    cliente.copy(
                        syncStatus = true,
                        ownerUid = uid,
                        lastModified = timeToSync
                    )
                )

                Log.d(TAG, "Cliente sincronizado exitosamente: ${cliente.id}")

            } catch (e: Exception) {
                Log.e(TAG, "Error sincronizando cliente ${cliente.id}, se reintentará luego.", e)
                todosSincronizados = false
            }
        }
        return todosSincronizados
    }


    // ============================================================
    // 🔥 3. Listener de cambios desde Firestore (bidireccional)
    // ============================================================
    fun escucharCambiosFirebase(context: Context) {
        listenerRegistration?.remove()

        repositoryScope.launch {
            try {
                val usuarioActual = auth.currentUser?.uid ?: return@launch
                val userDoc = firestore.collection("users").document(usuarioActual).get().await()
                val puesto = userDoc.getString("puestoTrabajo") ?: ""
                val esAdmin = puesto in listOf("CEO", "Gerente General", "Supervisor", "Administración")
                
                val rutaRef = userDoc.getDocumentReference("rutaAsignada")
                var nombreRuta: String? = null
                var rutaEspejo: String? = null
                
                if (rutaRef != null) {
                    val rutaSnap = rutaRef.get().await()
                    nombreRuta = rutaSnap.getString("nombre")
                    rutaEspejo = rutaSnap.getString("rutaClientesId")
                } else {
                    nombreRuta = userDoc.getString("ultimoAlmacenNombre")
                }

                Log.d(TAG, "📡 Iniciando Listener de Clientes. Ruta: $nombreRuta, EsAdmin: $esAdmin")

                var query = firestore.collection("clientes") as com.google.firebase.firestore.Query
                if (!esAdmin && !nombreRuta.isNullOrEmpty()) {
                    val filtros = mutableListOf<com.google.firebase.firestore.Filter>()
                    
                    filtros.add(com.google.firebase.firestore.Filter.equalTo("rutaId", nombreRuta))
                    if (!rutaEspejo.isNullOrEmpty() && rutaEspejo != nombreRuta) {
                        filtros.add(com.google.firebase.firestore.Filter.equalTo("rutaId", rutaEspejo))
                    }

                    val rutaLimpia = (rutaEspejo ?: nombreRuta).replace(" ", "")
                    val posiblesItinerarios = mutableListOf<String>()
                    val dias = listOf("Lun", "Mar", "Mie", "Jue", "Vie", "Sab")
                    val ciclos = listOf("Par", "Non", "Todas")
                    
                    dias.forEach { d ->
                        ciclos.forEach { c ->
                            posiblesItinerarios.add("${rutaLimpia}_${d}_${c}")
                        }
                    }

                    filtros.add(com.google.firebase.firestore.Filter.arrayContainsAny("itinerarios", posiblesItinerarios))
                    
                    query = query.where(com.google.firebase.firestore.Filter.or(*filtros.toTypedArray()))
                }

                listenerRegistration = query.addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.e(TAG, "❌ Error en SnapshotListener de Clientes: ${error.message}")
                        _isListenerActive.value = false
                        return@addSnapshotListener
                    }
                    if (snapshot == null) {
                        _isListenerActive.value = false
                        return@addSnapshotListener
                    }

                    _isListenerActive.value = true
                    Log.d(TAG, "🔔 Evento Firestore: ${snapshot.size()} clientes recibidos.")

                    repositoryScope.launch {
                        val remoteDocuments = snapshot.documents
                        val localClientes = dao.getAllClientes()
                        val remoteIds = remoteDocuments.map { it.id }.toSet()

                        // 1. Eliminar locales que ya no corresponden a mi ruta o borrados en nube
                        // Solo eliminamos si estamos seguros de que el snapshot es el total filtrado
                        if (!snapshot.metadata.hasPendingWrites()) {
                            localClientes.filter { it.syncStatus && !remoteIds.contains(it.id) }.forEach {
                                dao.deleteById(it.id)
                                Log.d(TAG, "🗑️ Cliente eliminado por des-asignación o borrado: ${it.nombreNegocio}")
                            }
                        }

                        // 2. Procesar documentos remotos
                        remoteDocuments.forEach { doc ->
                            val id = doc.id
                            val remoteLastModified = doc.getLong("lastModified") ?: 0L

                            val remoteEntity = ClienteEntity(
                                id = id,
                                nombreNegocio = doc.getString("nombreNegocio") ?: "Sin nombre",
                                nombreDueno = doc.getString("nombreDueno") ?: "Sin dueño",
                                telefono = doc.getString("telefono") ?: "",
                                correo = doc.getString("correo") ?: "",
                                tipoExhibidor = doc.getString("tipoExhibidor") ?: "",
                                ubicacionLat = doc.getGeoPoint("ubicacion")?.latitude ?: 0.0,
                                ubicacionLon = doc.getGeoPoint("ubicacion")?.longitude ?: 0.0,
                                fotografiaUrl = doc.getString("FotografiaCliente") ?: doc.getString("fotografiaUrl"),
                                activo = doc.getBoolean("activo") ?: true,
                                valorCliente = doc.getString("valorCliente") ?: "medio",
                                fechaDeCreacion = doc.getTimestamp("fechaDeCreacion")?.toDate()?.time ?: System.currentTimeMillis(),
                                syncStatus = true,
                                ownerUid = doc.getString("ownerUid") ?: "",
                                lastModified = remoteLastModified,
                                rutaId = when(val r = doc.get("rutaId")) {
                                    is String -> r
                                    is com.google.firebase.firestore.DocumentReference -> r.id
                                    else -> null
                                },
                                itinerarios = doc.get("itinerarios") as? List<String>
                            )

                            // ⚡ REACTIVIDAD TOTAL: 
                            // Si el documento está en el snapshot, lo actualizamos en Room.
                            // Esto garantiza que cualquier cambio (nombre, imagen, etc) se refleje.
                            dao.insert(remoteEntity)
                            
                            // 🔥 GESTIÓN DE FOTO:
                            // Si tiene URL remota, intentamos descargarla si cambió.
                            if (!remoteEntity.fotografiaUrl.isNullOrBlank()) {
                                // La lógica de si descargar o no se delega a procesarDescargaFotos
                                procesarDescargaFotos(context, listOf(remoteEntity))
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error iniciando listener", e)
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
        listenerRegistration?.remove()
        listenerRegistration = null
    }


    fun obtenerClientesLocal(): Flow<List<ClienteEntity>> {
        return dao.getAllClientesFlow()
    }

    suspend fun obtenerClientesLocalNoFlow(): List<ClienteEntity> = withContext(Dispatchers.IO) {
        dao.getAllClientes()
    }
}
