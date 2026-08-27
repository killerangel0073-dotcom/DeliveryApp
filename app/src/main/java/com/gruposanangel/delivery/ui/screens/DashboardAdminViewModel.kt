package com.gruposanangel.delivery.ui.screens

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.gruposanangel.delivery.data.VentaEntity
import com.gruposanangel.delivery.data.UsuarioEntity
import com.gruposanangel.delivery.VentaRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.*

data class SellerSummary(
    val uid: String,
    val nombre: String,
    val rutaNombre: String,
    val photoUrl: String,
    val totalVendido: Double,
    val clientesConVenta: Int,
    val ticketPromedio: Double,
    val ventas: List<VentaEntity> = emptyList(),
    val totalTicketsActivos: Int = 0,
    val estaEnRuta: Boolean = false,
    val lastSeen: Long? = null, // 🔥 Nuevo: Último pulso de señal
    val bateria: Int? = null,   // 🔥 Nuevo: Nivel de batería real
    val estaCargando: Boolean = false, // 🔥 Nuevo: Estado de carga
    val perfilesVenta: List<com.gruposanangel.delivery.data.PerfilVenta> = emptyList(),
    val breakdown: List<PerfilBreakdown> = emptyList(),
    val localPhotoPath: String? = null // 🔥 Añadido al FINAL para no romper posición
)

data class DashboardUiState(
    val isLoading: Boolean = true,
    val isMigrating: Boolean = false,
    val migrationProgress: String = "",
    val migrationMessage: String? = null,
    val totalVentasDia: Double = 0.0,
    val totalTicketsDia: Int = 0,
    val totalClientesDia: Int = 0,
    val ticketPromedioGlobal: Double = 0.0,
    val resumenVendedores: List<SellerSummary> = emptyList(),
    val todasLasVentasHoy: List<VentaEntity> = emptyList(),
    val nombreAdmin: String = "",
    val photoUrlAdmin: String = "",
    val puestoAdmin: String = "",
    val contraseñaAdmin: String? = null, 
    val error: String? = null,
    val rankingAlto: Double = 0.0,
    val rankingMedio: Double = 0.0,
    val rankingBajo: Double = 0.0,
    val isRefreshing: Boolean = false
)

class DashboardAdminViewModel(
    private val ventaRepository: VentaRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(DashboardUiState())
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    private val db = FirebaseFirestore.getInstance()
    private var ventasListener: ListenerRegistration? = null
    private var jornadasListener: ListenerRegistration? = null
    private var usersListener: ListenerRegistration? = null
    private var rankingListener: ListenerRegistration? = null
    private var rtdbListener: com.google.firebase.database.ValueEventListener? = null

    private val _ventasFlow = MutableStateFlow<List<VentaEntity>>(emptyList())
    private val _usersFlow = MutableStateFlow<Map<String, UsuarioEntity>>(emptyMap())
    private val _rutasFlow = MutableStateFlow<List<com.google.firebase.firestore.DocumentSnapshot>>(emptyList())
    private val _jornadasFlow = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    private val _conectividadFlow = MutableStateFlow<Map<String, Triple<Long, Int, Boolean>>>(emptyMap()) // UID -> (Timestamp, Bateria, Cargando)
    private val _detallesFlow = MutableStateFlow<Map<String, List<com.gruposanangel.delivery.data.VentaDetalleEntity>>>(emptyMap())
    private val _catalogFlow = MutableStateFlow<Map<String, Pair<String, String>>>(emptyMap()) 

    init {
        cargarCatalogoMaestro()
        escucharUsuarios()
        escucharRutas()
        escucharJornadas()
        escucharConectividadRTDB()
        escucharRankingConfig()
        cargarDatosAdmin()
        
        // 🔥 MOTOR DE REACTIVIDAD: Combinar los flujos en tiempo real
        combine(_ventasFlow, _usersFlow, _rutasFlow, _jornadasFlow, _conectividadFlow, _detallesFlow, _catalogFlow) { args ->
            val ventas = args[0] as List<VentaEntity>
            val users = args[1] as Map<String, UsuarioEntity>
            val rutas = args[2] as List<com.google.firebase.firestore.DocumentSnapshot>
            val jornadas = args[3] as Map<String, Boolean>
            val conectividad = args[4] as Map<String, Triple<Long, Int, Boolean>>
            val detallesMap = args[5] as Map<String, List<com.gruposanangel.delivery.data.VentaDetalleEntity>>
            val catalog = args[6] as Map<String, Pair<String, String>>

            procesarDatos(ventas, users, rutas, jornadas, conectividad, detallesMap, catalog)
        }.onEach { nuevoEstado ->
            _uiState.update { nuevoEstado }
        }.launchIn(viewModelScope)

        cargarDatosDashboard(Date())
    }

    private fun cargarCatalogoMaestro() {
        viewModelScope.launch {
            try {
                val snapshot = db.collection("producto").get().await()
                val map = snapshot.documents.associate { 
                    it.id to ( (it.getString("marca") ?: "Delisa") to (it.getString("categoria") ?: "General") )
                }
                _catalogFlow.value = map
            } catch (e: Exception) { }
        }
    }

    private fun escucharRutas() {
        db.collection("rutas").addSnapshotListener { snapshot, _ ->
            if (snapshot != null) {
                _rutasFlow.value = snapshot.documents
            }
        }
    }

    private fun escucharUsuarios() {
        usersListener?.remove()
        usersListener = db.collection("users").addSnapshotListener { snapshot, error ->
            if (error != null || snapshot == null) return@addSnapshotListener
            
            val usersMap = snapshot.documents.associate { doc ->
                val rutaRef = doc.get("rutaAsignada") as? DocumentReference
                val rId = rutaRef?.id
                
                doc.id to UsuarioEntity(
                    uid = doc.id,
                    nombre = doc.getString("nombre") ?: "Sin Nombre",
                    photoUrl = doc.getString("photo_url") ?: "",
                    email = doc.getString("email"),
                    puestoTrabajo = doc.getString("puestoTrabajo"),
                    ultimaRutaId = rId,
                    ultimaRutaNombre = rId ?: "Sin Ruta",
                    ultimoAlmacenNombre = doc.getString("ultimoAlmacenNombre"),
                    perfilesVentaJson = if (doc.get("perfilesVenta") != null) {
                        val raw = doc.get("perfilesVenta") as? List<*>
                        org.json.JSONArray(raw).toString()
                    } else null
                )
            }
            _usersFlow.value = usersMap
        }
    }

    private fun escucharJornadas() {
        jornadasListener?.remove()
        jornadasListener = db.collection("jornadas")
            .addSnapshotListener { snapshot, _ ->
                if (snapshot != null) {
                    _jornadasFlow.value = snapshot.documents.associate { 
                        it.id to (it.getBoolean("activo") ?: false)
                    }
                }
            }
    }

    private fun escucharConectividadRTDB() {
        val rtdb = com.google.firebase.database.FirebaseDatabase.getInstance("https://appventas--san-angel-default-rtdb.firebaseio.com/").reference
        rtdbListener = rtdb.child("vendedores_en_vivo").addValueEventListener(object : com.google.firebase.database.ValueEventListener {
            override fun onDataChange(snapshot: com.google.firebase.database.DataSnapshot) {
                val map = mutableMapOf<String, Triple<Long, Int, Boolean>>()
                snapshot.children.forEach { child ->
                    val uid = child.key ?: return@forEach
                    val ts = child.child("timestamp").getValue(Long::class.java) ?: 0L
                    val bat = child.child("battery").getValue(Int::class.java) ?: 0
                    val charging = child.child("isCharging").getValue(Boolean::class.java) ?: false
                    map[uid] = Triple(ts, bat, charging)
                }
                _conectividadFlow.value = map
            }
            override fun onCancelled(error: com.google.firebase.database.DatabaseError) {}
        })
    }

    private fun escucharRankingConfig() {
        rankingListener?.remove()
        rankingListener = db.collection("config").document("valor_clientes")
            .addSnapshotListener { snapshot, _ ->
                if (snapshot != null && snapshot.exists()) {
                    _uiState.update { it.copy(
                        rankingAlto = snapshot.getDouble("alto") ?: 500.0,
                        rankingMedio = snapshot.getDouble("medio") ?: 300.0,
                        rankingBajo = snapshot.getDouble("bajo") ?: 150.0
                    ) }
                }
            }
    }

    private fun cargarDatosAdmin() {
        val uid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid ?: return
        viewModelScope.launch {
            try {
                val doc = db.collection("users").document(uid).get().await()
                if (doc.exists()) {
                    _uiState.update { it.copy(
                        nombreAdmin = doc.getString("nombre") ?: "",
                        photoUrlAdmin = doc.getString("photo_url") ?: "",
                        puestoAdmin = doc.getString("puestoTrabajo") ?: "Administrador",
                        contraseñaAdmin = doc.getString("contraseña") 
                    ) }
                }
            } catch (e: Exception) { }
        }
    }

    fun cargarDatosDashboard(fecha: Date) {
        cargarDatosDashboardRango(fecha, fecha)
    }

    fun cargarDatosDashboardRango(fechaInicio: Date, fechaFin: Date) {
        ventasListener?.remove()
        _uiState.update { it.copy(isLoading = true) }

        val cal = Calendar.getInstance()
        cal.time = fechaInicio
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        val inicioTs = Timestamp(cal.time)
        
        cal.time = fechaFin
        cal.set(Calendar.HOUR_OF_DAY, 23); cal.set(Calendar.MINUTE, 59); cal.set(Calendar.SECOND, 59); cal.set(Calendar.MILLISECOND, 999)
        val finTs = Timestamp(cal.time)

        ventasListener = db.collection("ventas")
            .whereGreaterThanOrEqualTo("fecha", inicioTs)
            .whereLessThanOrEqualTo("fecha", finTs)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    _uiState.update { it.copy(isLoading = false, error = error.message) }
                    return@addSnapshotListener
                }

                snapshot?.let { snap ->
                    val ventasList = snap.documents.map { doc ->
                        val v = VentaEntity(
                            id = doc.id,
                            clienteId = doc.getString("clienteId") ?: "",
                            clienteNombre = doc.getString("clienteNombre") ?: "Cliente",
                            clienteImagenUrl = doc.getString("clienteImagenUrl"),
                            total = (doc.get("total") as? Number)?.toDouble() ?: 0.0,
                            metodoPago = doc.getString("metodoPago") ?: "",
                            vendedorId = doc.getString("vendedorId") ?: "",
                            vendedorNombre = doc.getString("vendedorNombre"),
                            almacenId = doc.getString("almacenId"),
                            fecha = doc.getTimestamp("fecha")?.toDate()?.time ?: 0L,
                            horaDispositivo = doc.getLong("horaDispositivo") ?: 0L,
                            horaVerificada = doc.getLong("horaVerificada") ?: 0L,
                            alertaTiempo = doc.getBoolean("alertaTiempo") ?: false,
                            latitudVenta = doc.getDouble("latitudVenta") ?: 0.0,
                            longitudVenta = doc.getDouble("longitudVenta") ?: 0.0,
                            fueraDeRango = doc.getBoolean("fueraDeRango") ?: false,
                            fotoEvidenciaVisita = doc.getString("fotoEvidenciaVisita"),
                            sincronizado = true,
                            firestoreId = doc.id,
                            estado = doc.getString("estado") ?: "pagada",
                            motivoCancelacion = doc.getString("motivoCancelacion"),
                            canceladoPorNombre = doc.getString("canceladoPorNombre"),
                            fechaCancelacion = doc.getTimestamp("fechaCancelacion")?.toDate()?.time
                        )
                        cargarDetallesVentaAdmin(v.id)
                        v
                    }
                    _ventasFlow.value = ventasList
                }
            }
    }

    private fun cargarDetallesVentaAdmin(ventaId: String) {
        if (_detallesFlow.value.containsKey(ventaId)) return
        viewModelScope.launch {
            try {
                var prodsSnap = db.collection("ventas").document(ventaId).collection("productos").get().await()
                if (prodsSnap.isEmpty) {
                    prodsSnap = db.collection("ventas").document(ventaId).collection("detalles").get().await()
                }
                val detalles = prodsSnap.documents.map { d ->
                    val pId = d.id
                    val baseId = pId.split("_")[0]
                    com.gruposanangel.delivery.data.VentaDetalleEntity(
                        ventaId = ventaId,
                        productoId = baseId,
                        nombre = d.getString("nombre") ?: "Producto",
                        precio = (d.get("precio") as? Number)?.toDouble() ?: 0.0,
                        cantidad = (d.getLong("cantidad") ?: 0L).toInt(),
                        marca = d.getString("marca") ?: "Delisa",
                        categoria = d.getString("categoria") ?: "General",
                        stockId = pId
                    )
                }
                val current = _detallesFlow.value.toMutableMap()
                current[ventaId] = detalles
                _detallesFlow.value = current
            } catch (e: Exception) { }
        }
    }

    private fun procesarDatos(
        todasLasVentasRaw: List<VentaEntity>,
        users: Map<String, UsuarioEntity>,
        rutasDocs: List<com.google.firebase.firestore.DocumentSnapshot>,
        jornadas: Map<String, Boolean>,
        conectividad: Map<String, Triple<Long, Int, Boolean>>,
        detallesMap: Map<String, List<com.gruposanangel.delivery.data.VentaDetalleEntity>>,
        catalog: Map<String, Pair<String, String>>
    ): DashboardUiState {
        val almacenToVendedor = mutableMapOf<String, String>() 
        val rutaToAlmacen = mutableMapOf<String, String>()    
        rutasDocs.forEach { doc ->
            val rutaName = doc.getString("nombre") ?: doc.id
            val almRef = doc.getDocumentReference("almacenAsignado")
            val vendRef = doc.getDocumentReference("vendedorAsignado")
            if (almRef != null) {
                rutaToAlmacen[rutaName] = almRef.id
                if (vendRef != null) almacenToVendedor[almRef.id] = vendRef.id
            }
        }
        val todasLasUnidadesAMostrar = rutaToAlmacen.keys.toMutableSet()
        val ventasPorRutaFinal = todasLasVentasRaw.groupBy { v ->
            v.rutaNombre ?: rutaToAlmacen.entries.find { it.value == v.almacenId }?.key ?: (v.almacenId ?: "Sin Almacen")
        }
        ventasPorRutaFinal.keys.forEach { if (it != "Sin Almacen") todasLasUnidadesAMostrar.add(it) }

        val resumen = todasLasUnidadesAMostrar.map { identificadorRuta ->
            val ventasRuta = ventasPorRutaFinal[identificadorRuta] ?: emptyList()
            val almacenIdAsociado = rutaToAlmacen[identificadorRuta]
            val vendedorUid = almacenToVendedor[almacenIdAsociado]
            val responsableActual = if (vendedorUid != null) users[vendedorUid] else null
            
            val ventasActivas = ventasRuta.filter { it.estado != "CANCELADA" }
            val totalVendido = ventasActivas.sumOf { it.total }
            val clientesConVentaReal = ventasActivas.map { it.clienteId }.distinct().size
            val promedio = if (ventasActivas.isNotEmpty()) totalVendido / ventasActivas.size else 0.0

            val perfiles = mutableListOf<com.gruposanangel.delivery.data.PerfilVenta>()
            if (responsableActual != null) {
                try {
                    val json = responsableActual.perfilesVentaJson
                    if (!json.isNullOrBlank()) {
                        val array = org.json.JSONArray(json)
                        for (i in 0 until array.length()) {
                            val obj = array.getJSONObject(i)
                            val filtrosArr = obj.getJSONArray("filtros")
                            val filtros = (0 until filtrosArr.length()).map { j ->
                                val fObj = filtrosArr.getJSONObject(j)
                                val catsArr = fObj.optJSONArray("categorias")
                                val cats = if (catsArr != null) (0 until catsArr.length()).map { catsArr.getString(it) } else emptyList()
                                com.gruposanangel.delivery.data.FiltroPerfil(fObj.getString("marca"), cats)
                            }
                            perfiles.add(com.gruposanangel.delivery.data.PerfilVenta(obj.getString("id"), obj.getString("nombre"), filtros))
                        }
                    }
                } catch (e: Exception) { }
            }

            val todosLosDetallesAlmacen = ventasActivas.flatMap { detallesMap[it.id] ?: emptyList() }
            val breakdown = perfiles.map { perfil ->
                val detPerfil = todosLosDetallesAlmacen.filter { d ->
                    val realMarca = if (d.marca == "Delisa" && d.categoria == "General") catalog[d.productoId]?.first ?: d.marca else d.marca
                    val realCat = if (d.marca == "Delisa" && d.categoria == "General") catalog[d.productoId]?.second ?: d.categoria else d.categoria
                    perfil.filtros.any { f ->
                        val mMatch = realMarca.trim().equals(f.marca.trim(), ignoreCase = true)
                        val cMatch = if (f.categorias.isNotEmpty()) f.categorias.any { it.trim().equals(realCat.trim(), ignoreCase = true) } else true
                        mMatch && cMatch
                    }
                }
                PerfilBreakdown(perfil.id, perfil.nombre, detPerfil.sumOf { it.precio * it.cantidad }, detPerfil.sumOf { it.cantidad })
            }

            val infoConex = if (responsableActual != null) conectividad[responsableActual.uid] else null

            SellerSummary(
                uid = responsableActual?.uid ?: (almacenIdAsociado ?: identificadorRuta),
                nombre = responsableActual?.nombre ?: identificadorRuta.replace("Vendedor ", ""),
                rutaNombre = identificadorRuta,
                photoUrl = responsableActual?.photoUrl ?: "",
                totalVendido = totalVendido,
                clientesConVenta = clientesConVentaReal,
                ticketPromedio = promedio,
                ventas = ventasRuta,
                totalTicketsActivos = ventasActivas.size,
                estaEnRuta = jornadas[responsableActual?.uid] ?: false,
                lastSeen = infoConex?.first,
                bateria = infoConex?.second,
                estaCargando = infoConex?.third ?: false,
                perfilesVenta = perfiles,
                breakdown = breakdown,
                localPhotoPath = null // Se poblará bajo demanda si es necesario o en una versión futura híbrida
            )
        }.sortedByDescending { it.totalVendido }

        val ventasActivasGlobal = todasLasVentasRaw.filter { it.estado != "CANCELADA" }
        return _uiState.value.copy(
            isLoading = false,
            totalVentasDia = ventasActivasGlobal.sumOf { it.total },
            totalTicketsDia = ventasActivasGlobal.size,
            totalClientesDia = ventasActivasGlobal.map { it.clienteId }.distinct().size,
            ticketPromedioGlobal = if (ventasActivasGlobal.isNotEmpty()) ventasActivasGlobal.sumOf { it.total } / ventasActivasGlobal.size else 0.0,
            resumenVendedores = resumen,
            todasLasVentasHoy = todasLasVentasRaw
        )
    }

    fun resetMigrationMessage() {
        _uiState.update { it.copy(migrationMessage = null) }
    }

    fun sanearPorAlmacen() {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isMigrating = true, migrationProgress = "Escaneando...", migrationMessage = null) }
            try {
                val rutasSnap = db.collection("rutas").get().await()
                val mapAlmARuta = rutasSnap.documents.mapNotNull { doc ->
                    val rNom = doc.getString("nombre") ?: doc.id
                    val aRef = doc.getDocumentReference("almacenAsignado")
                    if (aRef != null) aRef.id to rNom else null
                }.toMap()
                val ventasSnap = db.collection("ventas").get().await()
                val paraCorregir = ventasSnap.documents.filter { doc ->
                    val rId = doc.getString("rutaId")
                    val aId = doc.getString("almacenId") ?: doc.getString("almacenVendedorId")
                    rId.isNullOrEmpty() && !aId.isNullOrEmpty() && mapAlmARuta.containsKey(aId)
                }
                var count = 0
                paraCorregir.chunked(500).forEach { batchDocs ->
                    val batch = db.batch()
                    batchDocs.forEach { doc ->
                        val ruta = mapAlmARuta[doc.getString("almacenId") ?: doc.getString("almacenVendedorId")]
                        batch.update(doc.reference, mapOf("rutaId" to ruta, "rutaNombre" to ruta))
                    }
                    batch.commit().await()
                    count += batchDocs.size
                }
                _uiState.update { it.copy(isMigrating = false, migrationMessage = "✅ Saneado: $count ventas.") }
            } catch (e: Exception) { _uiState.update { it.copy(isMigrating = false, migrationMessage = "❌ Error: ${e.message}") } }
        }
    }

    fun sanearPorCliente() {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isMigrating = true, migrationProgress = "Mapeando...", migrationMessage = null) }
            try {
                val rutasSnap = db.collection("rutas").get().await()
                val mapRutaAAlm = rutasSnap.documents.mapNotNull { doc ->
                    val rNom = doc.getString("nombre") ?: doc.id
                    val aRef = doc.getDocumentReference("almacenAsignado")
                    if (aRef != null) rNom to aRef.id else null
                }.toMap()
                val clientesSnap = db.collection("clientes").get().await()
                val mapCliARuta = clientesSnap.documents.associate { it.id to (it.getString("rutaId") ?: it.getString("id_ruta") ?: "") }
                val ventasSnap = db.collection("ventas").get().await()
                val paraCorregir = ventasSnap.documents.filter { doc ->
                    val rId = doc.getString("rutaId")
                    val cId = doc.getString("clienteId") ?: ""
                    rId.isNullOrEmpty() && mapCliARuta.containsKey(cId) && mapCliARuta[cId]!!.isNotEmpty()
                }
                var count = 0
                paraCorregir.chunked(500).forEach { batchDocs ->
                    val batch = db.batch()
                    batchDocs.forEach { doc ->
                        val ruta = mapCliARuta[doc.getString("clienteId")]
                        if (!ruta.isNullOrEmpty()) {
                            val updates = mutableMapOf<String, Any>("rutaId" to ruta, "rutaNombre" to ruta)
                            val alm = mapRutaAAlm[ruta]
                            if (doc.getString("almacenId").isNullOrEmpty() && alm != null) updates["almacenId"] = alm
                            batch.update(doc.reference, updates)
                        }
                    }
                    batch.commit().await()
                    count += batchDocs.size
                }
                _uiState.update { it.copy(isMigrating = false, migrationMessage = "✅ Saneado: $count ventas.") }
            } catch (e: Exception) { _uiState.update { it.copy(isMigrating = false, migrationMessage = "❌ Error: ${e.message}") } }
        }
    }

    override fun onCleared() {
        super.onCleared()
        ventasListener?.remove()
        jornadasListener?.remove()
        usersListener?.remove()
        rankingListener?.remove()
        rtdbListener?.let {
            com.google.firebase.database.FirebaseDatabase.getInstance("https://appventas--san-angel-default-rtdb.firebaseio.com/").reference
                .child("vendedores_en_vivo").removeEventListener(it)
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true) }
            try {
                // Para el admin, refrescamos las ventas de hoy de forma global
                ventaRepository.descargarVentasDia("", "")
                delay(800)
            } catch (e: Exception) {
                Log.e("AdminVM", "Error en refresh: ${e.message}")
            } finally {
                _uiState.update { it.copy(isRefreshing = false) }
            }
        }
    }
}

class DashboardAdminViewModelFactory(private val ventaRepository: VentaRepository) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = DashboardAdminViewModel(ventaRepository) as T
}
