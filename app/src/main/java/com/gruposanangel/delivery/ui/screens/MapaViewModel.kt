package com.gruposanangel.delivery.ui.screens

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.ViewModelProvider
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.MapType
import com.gruposanangel.delivery.Itinerario
import com.gruposanangel.delivery.data.RepositoryCliente
import com.gruposanangel.delivery.data.RepositoryRuta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

sealed class CameraEvent {
    object CenterOnAll : CameraEvent()
    object CenterOnItinerary : CameraEvent()
}

data class MapaUiState(
    val isLoading: Boolean = false,
    val vendedores: List<VendedorUbicacion> = emptyList(),
    val clientes: List<Cliente> = emptyList(),
    val markersVisible: Boolean = false,
    val mapType: MapType = MapType.NORMAL,
    val mapStyleJson: String? = null,
    val selectedCliente: Cliente? = null,
    val seguirVendedor: String? = null,
    val vendedorSeleccionadoRuta: String? = null,
    val error: String? = null,
    val puestoTrabajo: String? = null,
    val miRuta: String? = null,
    val filtroRuta: String = "Todas las Rutas",
    val listaRutas: List<String> = listOf("Todas las Rutas"),
    
    // 🔥 Visor de Hojas de Ruta
    val itinerarioActivo: Itinerario? = null,
    val modoHojaRuta: Boolean = false,
    val clientesRuta: List<Cliente> = emptyList(),
    val clientesVisitadosHoy: Map<String, Double> = emptyMap(), // 🔥 Cambiado de Set<String> a Map para tener montos
    val sinRutaParaHoy: Boolean = false,
    val diaHoy: String = "",
    val cicloHoy: String = "",
    val metaRuta: Double = 0.0
)

class MapaViewModel(
    private var repositoryCliente: RepositoryCliente? = null,
    private var repositoryRuta: RepositoryRuta? = null,
    private val repositoryVenta: com.gruposanangel.delivery.VentaRepository? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(MapaUiState())
    val uiState: StateFlow<MapaUiState> = _uiState.asStateFlow()

    private val _cameraEvents = MutableSharedFlow<CameraEvent>()
    val cameraEvents = _cameraEvents.asSharedFlow()

    val cameraPositionState = CameraPositionState(
        position = com.gruposanangel.delivery.SegundoPlano.LocationState.ultimaUbicacion.value?.let { loc ->
            CameraPosition.fromLatLngZoom(LatLng(loc.latitude, loc.longitude), 15f)
        } ?: CameraPosition.fromLatLngZoom(LatLng(19.4768, -96.5897), 12f)
    )

    private val RTDB_URL = "https://appventas--san-angel-default-rtdb.firebaseio.com/"
    private val db = FirebaseFirestore.getInstance()
    private val rtdb = FirebaseDatabase.getInstance(RTDB_URL).reference
    private var liveTrackingListener: ValueEventListener? = null
    
    // 🔥 CACHÉ ESTATICO: Para no leer Firestore cada 2 segundos (Ahorro de batería y datos)
    private var cacheUsuariosActivos: Map<String, com.google.firebase.firestore.DocumentSnapshot> = emptyMap()

    init {
        inicializarCalendario()
        cargarDatosUsuario()
        preCargarUsuarios()
    }

    private fun inicializarCalendario() {
        val cal = java.util.Calendar.getInstance()
        val diaNum = cal.get(java.util.Calendar.DAY_OF_WEEK)
        val diaNom = when(diaNum) {
            java.util.Calendar.MONDAY -> "Lun"
            java.util.Calendar.TUESDAY -> "Mar"
            java.util.Calendar.WEDNESDAY -> "Mie"
            java.util.Calendar.THURSDAY -> "Jue"
            java.util.Calendar.FRIDAY -> "Vie"
            java.util.Calendar.SATURDAY -> "Sab"
            else -> "Dom"
        }

        val fechaReferencia = java.util.Calendar.getInstance().apply {
            set(2025, java.util.Calendar.JANUARY, 6, 0, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        
        val hoy = System.currentTimeMillis()
        val diffMs = hoy - fechaReferencia
        val semanasTranscurridas = (diffMs / (1000L * 60 * 60 * 24 * 7)).toInt()
        val cicloVisual = if (semanasTranscurridas % 2 == 0) "A" else "B"

        _uiState.update { it.copy(diaHoy = diaNom, cicloHoy = cicloVisual) }
    }

    private var jobVentas: kotlinx.coroutines.Job? = null

    private fun escucharVentasHoy(vendedorId: String) {
        jobVentas?.cancel()
        val cal = java.util.Calendar.getInstance()
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        val inicio = cal.timeInMillis
        val fin = inicio + 86399999L

        jobVentas = viewModelScope.launch {
            repositoryVenta?.obtenerVentasPorPeriodoFlow(vendedorId, inicio, fin)?.collect { ventas ->
                // Agrupamos por cliente y sumamos el total de hoy
                val mapaVentas = ventas.groupBy { it.clienteId }
                    .mapValues { entry -> entry.value.sumOf { it.total } }
                _uiState.update { it.copy(clientesVisitadosHoy = mapaVentas) }
            }
        }
    }

    private fun preCargarUsuarios() {
        db.collection("users")
            .whereEqualTo("activo", true)
            .get()
            .addOnSuccessListener { snapshot ->
                cacheUsuariosActivos = snapshot.documents.associateBy { it.id }
            }
    }

    fun sobreescribirAdmin(esAdmin: Boolean) {
        val puestoFake = if (esAdmin) "Supervisor" else "Vendedor"
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        
        _uiState.update { it.copy(puestoTrabajo = puestoFake) }
        
        // 🚀 RE-SINCRONIZAR VENTAS: Si activamos modo admin, escuchamos todo el panorama
        escucharVentasHoy(if (esAdmin) "" else uid)
        
        cargarClientes(triggerCenter = false)
        escucharUbicacionesVendedores(uid, puestoFake, _uiState.value.miRuta)
    }

    private fun cargarDatosUsuario() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        viewModelScope.launch {
            try {
                val doc = db.collection("users").document(uid).get().await()
                val puesto = doc.getString("puestoTrabajo") ?: ""
                val pLimpio = puesto.trim().uppercase()
                val esAdmin = pLimpio == "CEO" || pLimpio.contains("GERENTE") || pLimpio.contains("SUPERVISOR") || pLimpio.contains("ADMIN") || pLimpio.contains("DIRECCION")
                
                // 🚀 ESCUCHA DE VENTAS INTELIGENTE: Si es admin, escucha todo (""), si no, solo lo suyo
                escucharVentasHoy(if (esAdmin) "" else uid)
                
                // 🔥 CARGA PROACTIVA PARA ADMIN: Aseguramos tener las ventas de todos en Room
                if (esAdmin) {
                    launch(Dispatchers.IO) {
                        repositoryVenta?.descargarVentasDia("", "")
                    }
                }

                val rRef = doc.getDocumentReference("rutaAsignada")
                val rNom = doc.getString("ultimaRutaNombre")
                val rutaNombre = rRef?.id ?: rNom

                _uiState.update { it.copy(
                    puestoTrabajo = puesto, 
                    miRuta = rutaNombre,
                    seguirVendedor = null // 📍 INICIO LIBRE: El usuario decide si seguir o no
                ) }
                
                val esVendedor = puesto.trim() in listOf("Vendedor de Ruta", "Suplente de Ruta")
                if (esVendedor && !rutaNombre.isNullOrEmpty()) {
                    autoCargarRutaDelDia(rutaNombre)
                }

                if (puesto.trim() in listOf("CEO", "Gerente General", "Supervisor", "Administración", "Gerente")) {
                    cargarListaRutas()
                }

                escucharUbicacionesVendedores(uid, puesto, rutaNombre)
            } catch (e: Exception) {
                Log.e("MapaVM", "Error cargando datos de usuario", e)
            }
        }
    }

    private fun autoCargarRutaDelDia(ruta: String) {
        val diaNom = _uiState.value.diaHoy
        val cicloVisual = _uiState.value.cicloHoy

        if (diaNom != "Dom") {
            cargarHojaRuta(ruta, diaNom, cicloVisual, esAutomatico = true)
        } else {
            _uiState.update { it.copy(sinRutaParaHoy = true) }
        }
    }

    private fun cargarListaRutas() {
        viewModelScope.launch {
            try {
                val snapshot = db.collection("rutas").get().await()
                val rutas = snapshot.documents.mapNotNull { it.getString("nombre") }.sorted()
                _uiState.update { it.copy(listaRutas = listOf("Todas las Rutas") + rutas) }
            } catch (e: Exception) { }
        }
    }

    fun actualizarFiltroRuta(ruta: String) {
        // Al seleccionar una ruta desde la lupa, activamos automáticamente la visibilidad
        _uiState.update { it.copy(filtroRuta = ruta, clientes = emptyList(), markersVisible = true) }
        cargarClientes(triggerCenter = true)
    }

    private fun escucharUbicacionesVendedores(uid: String, puesto: String, miRuta: String?) {
        liveTrackingListener?.let { rtdb.removeEventListener(it) }

        val p = puesto.trim().uppercase()
        val esAdmin = p == "CEO" || p.contains("GERENTE") || p.contains("SUPERVISOR") || p.contains("ADMIN") || p.contains("DIRECCION")
        val query = if (esAdmin) rtdb.child("vendedores_en_vivo") else rtdb.child("vendedores_en_vivo").child(uid)

        liveTrackingListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                viewModelScope.launch(Dispatchers.IO) {
                    try {
                        // 🚀 OPTIMIZACIÓN: Usar caché si está disponible, si no, cargar una vez.
                        if (cacheUsuariosActivos.isEmpty()) {
                            val usersSnap = db.collection("users").get().await()
                            cacheUsuariosActivos = usersSnap.documents.filter { it.getBoolean("activo") == true }.associateBy { it.id }
                        }
                        
                        val todosLosUsuarios = cacheUsuariosActivos

                        val liveMap = if (esAdmin) {
                            snapshot.children.associateBy { it.key }
                        } else {
                            mapOf(uid to snapshot)
                        }

                        val rutasAgrupadas = mutableMapOf<String, VendedorUbicacion>()
                        val uidsAMostrar = (liveMap.keys + todosLosUsuarios.keys).distinct()

                        uidsAMostrar.forEach { vUid ->
                            val userDoc = todosLosUsuarios[vUid]
                            val liveDoc = liveMap[vUid]
                            val rRefRaw = userDoc?.get("rutaAsignada")
                            val rRefId = when (rRefRaw) {
                                is com.google.firebase.firestore.DocumentReference -> rRefRaw.id
                                is String -> rRefRaw.split("/").last()
                                else -> null
                            }
                            
                            if (rRefId != null) {
                                val infoVendedor = mapearVendedor(rRefId, liveDoc)
                                val existente = rutasAgrupadas[rRefId]
                                if (existente == null || (infoVendedor.status == "ONLINE" && existente.status != "ONLINE")) {
                                    rutasAgrupadas[rRefId] = infoVendedor
                                }
                            }
                        }
                        val listaFinal = rutasAgrupadas.values.toList().sortedBy { it.ruta }
                        _uiState.update { it.copy(vendedores = listaFinal) }
                    } catch (e: Exception) { }
                }
            }
            override fun onCancelled(error: DatabaseError) { }
        }
        query.addValueEventListener(liveTrackingListener!!)
    }

    private fun mapearVendedor(nombreRuta: String, doc: DataSnapshot?): VendedorUbicacion {
        return if (doc != null && doc.exists()) {
            val lat = doc.child("latitude").getValue(Double::class.java) ?: 0.0
            val lng = doc.child("longitude").getValue(Double::class.java) ?: 0.0
            val acc = doc.child("accuracy").getValue(Double::class.java)?.toFloat() ?: 10f
            val speed = doc.child("speed").getValue(Double::class.java) ?: 0.0
            val bearing = doc.child("bearing").getValue(Float::class.java) ?: 0f
            val battery = doc.child("battery").getValue(Int::class.java) ?: 0
            val status = doc.child("status").getValue(String::class.java) ?: "ONLINE"
            val tsLong = doc.child("timestamp").getValue(Long::class.java) ?: System.currentTimeMillis()
            
            VendedorUbicacion(nombreRuta, lat, lng, acc, speed, battery, status, com.google.firebase.Timestamp(java.util.Date(tsLong)), bearing)
        } else {
            VendedorUbicacion(nombreRuta, 0.0, 0.0, 0f, 0.0, 0, "OFFLINE", com.google.firebase.Timestamp.now(), 0f)
        }
    }

    fun toggleMarkersVisible() {
        val currentVisible = _uiState.value.markersVisible
        val nextVisible = !currentVisible
        
        _uiState.update { it.copy(markersVisible = nextVisible) }
        
        if (nextVisible) {
            if (_uiState.value.clientes.isEmpty()) {
                cargarClientes(triggerCenter = true)
            } else {
                viewModelScope.launch {
                    kotlinx.coroutines.delay(100)
                    _cameraEvents.emit(CameraEvent.CenterOnAll)
                }
            }
        }
    }

    private fun cargarClientes(triggerCenter: Boolean = false) {
        _uiState.update { it.copy(isLoading = true) }
        val p = _uiState.value.puestoTrabajo?.trim() ?: ""
        val esAdmin = p in listOf("CEO", "Gerente General", "Supervisor", "Administración", "Gerente")
        val miRuta = _uiState.value.miRuta
        val filtroRuta = _uiState.value.filtroRuta

        viewModelScope.launch(Dispatchers.IO) {
            try {
                combine(
                    repositoryCliente?.obtenerClientesLocal() ?: flowOf(emptyList()),
                    _uiState.map { it.clientesVisitadosHoy.keys }.distinctUntilChanged(),
                    _uiState.map { it.markersVisible }.distinctUntilChanged()
                ) { entidades, visitadosHoyIds, visible ->
                    val filtrados = entidades.filter { ent ->
                        val cumpleActivo = ent.activo
                        
                        // Lógica de Visibilidad Híbrida:
                        // 1. Siempre mostrar si tiene venta hoy (independiente del filtro de ruta)
                        val tieneVentaHoy = visitadosHoyIds.contains(ent.id)
                        
                        // 2. Mostrar si cumple el filtro de ruta Y el botón "Ver Clientes" está activo
                        val cumpleFiltroRuta = if (esAdmin) {
                            filtroRuta == "Todas las Rutas" || ent.rutaId == filtroRuta
                        } else {
                            miRuta.isNullOrEmpty() || ent.rutaId == miRuta
                        }
                        
                        val visiblePorFiltro = visible && cumpleFiltroRuta
                        
                        cumpleActivo && (tieneVentaHoy || visiblePorFiltro)
                    }
                    filtrados
                }.collect { filtrados ->
                    val lista = filtrados.map { ent ->
                        Cliente(ent.id, ent.nombreNegocio, ent.ubicacionLat, ent.ubicacionLon, ent.valorCliente, ent.nombreDueno, ent.telefono, ent.fotografiaUrl)
                    }
                    _uiState.update { it.copy(clientes = lista, isLoading = false) }
                    if (triggerCenter && lista.isNotEmpty()) _cameraEvents.emit(CameraEvent.CenterOnAll)
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false, error = e.message) }
            }
        }
    }

    fun startRealtimeSync(context: android.content.Context) {
        repositoryCliente?.escucharCambiosFirebase(context)
    }

    fun setMapType(type: MapType, styleJson: String? = null) {
        _uiState.update { it.copy(mapType = type, mapStyleJson = styleJson) }
    }

    fun selectCliente(cliente: Cliente?) {
        _uiState.update { it.copy(selectedCliente = cliente, vendedorSeleccionadoRuta = null) }
    }

    fun selectVendedor(ruta: String?) {
        _uiState.update { it.copy(vendedorSeleccionadoRuta = ruta, seguirVendedor = ruta, selectedCliente = null) }
    }

    fun toggleSeguirVendedor(ruta: String) {
        val actual = _uiState.value.seguirVendedor
        if (actual == ruta) _uiState.update { it.copy(seguirVendedor = null, vendedorSeleccionadoRuta = null) }
        else _uiState.update { it.copy(seguirVendedor = ruta, vendedorSeleccionadoRuta = ruta, selectedCliente = null) }
    }

    // ---------------------------------------------------------
    // 🗺️ LÓGICA DE HOJAS DE RUTA
    // ---------------------------------------------------------

    private fun calcularMetaRuta(ids: Set<String>) {
        if (ids.isEmpty()) {
            _uiState.update { it.copy(metaRuta = 0.0) }
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Obtener ventas de los últimos 90 días para referencia
                val inicio = System.currentTimeMillis() - (90L * 24 * 60 * 60 * 1000)
                val fin = System.currentTimeMillis() + 86400000L
                val todasVentas = repositoryVenta?.obtenerVentasPorPeriodo("", inicio, fin) ?: emptyList()

                val cal = java.util.Calendar.getInstance()
                val validas = todasVentas.filter { it.total > 0 && it.estado.uppercase() != "CANCELADA" }
                
                val mapaUltimaVenta = validas.groupBy { it.clienteId }.mapValues { (_, ventasCliente) ->
                    val ventasPorDia = ventasCliente.groupBy { v ->
                        cal.timeInMillis = v.fecha
                        "${cal.get(java.util.Calendar.YEAR)}_${cal.get(java.util.Calendar.DAY_OF_YEAR)}"
                    }
                    val diaMasReciente = ventasPorDia.maxByOrNull { entry -> 
                        entry.value.maxOf { it.fecha } 
                    }
                    diaMasReciente?.value?.sumOf { it.total } ?: 0.0
                }

                var totalMeta = 0.0
                ids.forEach { id ->
                    totalMeta += mapaUltimaVenta[id] ?: 0.0
                }

                _uiState.update { it.copy(metaRuta = totalMeta) }
            } catch (e: Exception) {
                Log.e("MapaVM", "Error calculando meta ruta", e)
            }
        }
    }

    fun cargarHojaRuta(ruta: String, dia: String, ciclo: String, esAutomatico: Boolean = false) {
        val itinerarioId = "${ruta.replace(" ", "")}_${dia}_$ciclo"
        
        _uiState.update { it.copy(
            isLoading = true, 
            sinRutaParaHoy = false,
            // 🎯 Si es una carga MANUAL, apagamos el visor general para entrar en "Modo Enfoque"
            markersVisible = if (esAutomatico) it.markersVisible else false 
        ) }
        
        viewModelScope.launch {
            try {
                val itinerario = repositoryRuta?.obtenerItinerario(itinerarioId)
                if (itinerario != null && itinerario.clientesOrdenados.isNotEmpty()) {
                    // Obtener las entidades de los clientes para tener sus coordenadas
                    val todosLosClientes = repositoryCliente?.obtenerClientesLocal()?.first() ?: emptyList()
                    val idsEnHoja = itinerario.clientesOrdenados.map { it.clienteId }.toSet()
                    
                    val clientesEnHoja = todosLosClientes.filter { idsEnHoja.contains(it.id) }.map { ent ->
                        Cliente(ent.id, ent.nombreNegocio, ent.ubicacionLat, ent.ubicacionLon, ent.valorCliente, ent.nombreDueno, ent.telefono, ent.fotografiaUrl)
                    }

                    _uiState.update { it.copy(
                        itinerarioActivo = itinerario,
                        modoHojaRuta = true,
                        clientesRuta = clientesEnHoja,
                        isLoading = false
                    ) }
                    
                    // 🎯 Calcular meta histórica de la ruta
                    calcularMetaRuta(idsEnHoja)
                    
                    kotlinx.coroutines.delay(300)
                    _cameraEvents.emit(CameraEvent.CenterOnItinerary)
                } else {
                    _uiState.update { it.copy(
                        isLoading = false, 
                        sinRutaParaHoy = esAutomatico,
                        error = if (!esAutomatico) "⚠️ La ruta solicitada no tiene clientes asignados o no existe" else null
                    ) }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false, error = "Error al cargar ruta: ${e.message}") }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun limpiarHojaRuta() {
        _uiState.update { it.copy(
            itinerarioActivo = null, 
            modoHojaRuta = false, 
            clientesRuta = emptyList(),
            metaRuta = 0.0
            // 🛡️ Ya no forzamos markersVisible, el mapa respetará el estado previo del botón "CLIENTES"
        ) }
    }

    override fun onCleared() {
        super.onCleared()
        liveTrackingListener?.let { rtdb.child("vendedores_en_vivo").removeEventListener(it) }
        repositoryCliente?.stopEscuchaFirebase()
    }
}

class MapaViewModelFactory(
    private val repositoryCliente: RepositoryCliente,
    private val repositoryRuta: RepositoryRuta,
    private val repositoryVenta: com.gruposanangel.delivery.VentaRepository
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return MapaViewModel(repositoryCliente, repositoryRuta, repositoryVenta) as T
    }
}
