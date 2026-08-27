package com.gruposanangel.delivery.ui.screens

import android.location.Location
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gruposanangel.delivery.data.RepositoryCliente
import com.gruposanangel.delivery.Plantilla_Cliente
import com.gruposanangel.delivery.SegundoPlano.LocationState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import com.gruposanangel.delivery.data.UsuarioEntity
import org.json.JSONArray
import java.util.Locale
import com.gruposanangel.delivery.data.VentaDetalleEntity

// 🔥 Estructura para agrupar datos del plan del día y evitar múltiples disparos
data class PlanHoy(
    val dia: String = "",
    val ciclo: String = "",
    val idsProgramados: Set<String> = emptySet(),
    val itinerarioId: String = ""
)

data class ClienteUiState(
    val clientes: List<Plantilla_Cliente> = emptyList(),
    val searchQuery: String = "",
    val isLoading: Boolean = true,
    val totalClientes: Int = 0,
    val isAdmin: Boolean = false,
    val rutaAsignada: String? = null,
    val idsVisitadosCicloAnterior: Set<String> = emptySet(),
    val metaVentaPasada: Double = 0.0,
    val ventaHoyPerfil: Double = 0.0,      // 🔥 Nuevo: Venta del día filtrada por perfil
    val nombrePerfilActivo: String = "",   // 🔥 Nuevo: Nombre del perfil (Delisa, Frituras, etc)
    val visitasPasadasCount: Int = 0,
    val filtrandoSoloCicloAnterior: Boolean = false,
    val fechaCicloAnterior: Long? = 0L,
    val cicloHoy: String = "",
    val diaHoy: String = "",
    val esRutaVacia: Boolean = false,
    val clientesVisitadosHoy: Map<String, Pair<Double, Long>> = emptyMap(),
    val isSyncing: Boolean = false,
    val lastSyncTime: Long? = null,
    val isRealtimeActive: Boolean = false
)

class ClienteViewModel(
    private val repository: RepositoryCliente,
    private val repositoryRuta: com.gruposanangel.delivery.data.RepositoryRuta? = null,
    private val usuarioRepo: com.gruposanangel.delivery.RepositoryUsuario? = null,
    private val ventaRepo: com.gruposanangel.delivery.VentaRepository? = null
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    private val _isAdminOverride = MutableStateFlow<Boolean?>(null)
    private val _filtrandoSoloCicloAnterior = MutableStateFlow(true)
    private val _clientesVisitadosHoy = MutableStateFlow<Map<String, Pair<Double, Long>>>(emptyMap())
    private val _planHoy = MutableStateFlow(PlanHoy())
    private val _detallesHoyFlow = MutableStateFlow<List<VentaDetalleEntity>>(emptyList())
    private val _isSyncing = MutableStateFlow(false)
    private val _lastSyncTime = MutableStateFlow<Long?>(null)
    private val _isRealtimeActive = MutableStateFlow(false)
    
    // 🔥 Canal de eventos para la UI (Snackbar, Vibración, etc)
    private val _syncEvents = MutableSharedFlow<SyncEvent>()
    val syncEvents = _syncEvents.asSharedFlow()

    private val _usuarioActual = usuarioRepo?.getUsuarioActual() ?: flowOf(null)

    private val _perfilActivo = _usuarioActual.map { u ->
        try {
            val json = u?.perfilesVentaJson
            if (!json.isNullOrBlank()) {
                val array = JSONArray(json)
                if (array.length() > 0) {
                    val obj = array.getJSONObject(0) // Tomamos el primer perfil por ahora
                    val filtrosArr = obj.getJSONArray("filtros")
                    val filtros = (0 until filtrosArr.length()).map { j ->
                        val fObj = filtrosArr.getJSONObject(j)
                        val catsArr = fObj.optJSONArray("categorias")
                        val cats = if (catsArr != null) (0 until catsArr.length()).map { catsArr.getString(it) } else emptyList()
                        com.gruposanangel.delivery.data.FiltroPerfil(fObj.getString("marca"), cats)
                    }
                    com.gruposanangel.delivery.data.PerfilVenta(obj.getString("id"), obj.getString("nombre"), filtros)
                } else null
            } else null
        } catch (e: Exception) {
            null
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    
    @OptIn(ExperimentalCoroutinesApi::class)
    private val _metasHistoricasFlow: Flow<Map<String, Double>> = combine(_planHoy, _perfilActivo) { plan, perfil ->
        plan.idsProgramados to perfil
    }.distinctUntilChanged().flatMapLatest { (ids, perfil) ->
        val uid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid ?: ""
        // Obtenemos ventas y sus detalles de los últimos 90 días filtradas por el vendedor actual
        val inicio = System.currentTimeMillis() - (90L * 24 * 60 * 60 * 1000)
        val fin = System.currentTimeMillis() + 86400000L
        
        val ventasFlow = ventaRepo?.obtenerVentasPorPeriodoFlow(uid, inicio, fin) ?: flowOf(emptyList())
        val detallesFlow = ventaRepo?.obtenerDetallesPorPeriodoFlow(uid, inicio, fin) ?: flowOf(emptyList())
        
        combine(ventasFlow, detallesFlow) { ventas, detalles ->
            val cal = java.util.Calendar.getInstance()
            val detallesPorVenta = detalles.groupBy { it.ventaId }
            
            ventas.filter { it.total > 0 && it.estado.uppercase() != "CANCELADA" }
                .groupBy { it.clienteId }
                .mapValues { (_, ventasCliente) ->
                    // Agrupar ventas de este cliente por día calendario
                    val ventasPorDia = ventasCliente.groupBy { v ->
                        cal.timeInMillis = v.fecha
                        "${cal.get(java.util.Calendar.YEAR)}_${cal.get(java.util.Calendar.DAY_OF_YEAR)}"
                    }
                    
                    // Encontrar el día más reciente con actividad
                    val diaMasReciente = ventasPorDia.maxByOrNull { entry -> 
                        entry.value.maxOf { it.fecha } 
                    }
                    
                    // Sumar solo los productos que coinciden con el perfil del día más reciente
                    val ticketsDia = diaMasReciente?.value ?: emptyList()
                    var totalFiltrado = 0.0
                    
                    ticketsDia.forEach { ticket ->
                        val productos = detallesPorVenta[ticket.id] ?: emptyList()
                        productos.forEach { p ->
                            if (perfil == null || cumplePerfil(p, perfil)) {
                                totalFiltrado += (p.precio * p.cantidad)
                            }
                        }
                    }
                    totalFiltrado
                }
        }
    }

    private fun cumplePerfil(p: VentaDetalleEntity, perfil: com.gruposanangel.delivery.data.PerfilVenta): Boolean {
        if (perfil.filtros.isEmpty()) return true
        return perfil.filtros.any { filtro ->
            val marcaCoincide = p.marca.equals(filtro.marca, ignoreCase = true)
            val categoriaCoincide = filtro.categorias.isEmpty() || filtro.categorias.any { it.equals(p.categoria, ignoreCase = true) }
            marcaCoincide && categoriaCoincide
        }
    }

    private val _ventaHoyFiltradaFlow = combine(_detallesHoyFlow, _perfilActivo) { detalles, perfil ->
        detalles.sumOf { p ->
            if (perfil == null || cumplePerfil(p, perfil)) {
                p.precio * p.cantidad
            } else 0.0
        }
    }

    init {
        escucharVentasHoy()
        cargarPlanYHistorial()
        observarEstadoConexion()
    }

    private fun observarEstadoConexion() {
        repository.isListenerActive
            .onEach { activo -> _isRealtimeActive.value = activo }
            .launchIn(viewModelScope)
    }

    private fun cargarPlanYHistorial() {
        viewModelScope.launch {
            val usuarioFlow = usuarioRepo?.getUsuarioActual() ?: flowOf(null)
            usuarioFlow.collectLatest { usuario ->
                if (usuario == null) return@collectLatest
                
                withContext(Dispatchers.IO) {
                    try {
                        val cal = java.util.Calendar.getInstance()
                        val diaNom = when(cal.get(java.util.Calendar.DAY_OF_WEEK)) {
                            java.util.Calendar.MONDAY -> "Lun"
                            java.util.Calendar.TUESDAY -> "Mar"
                            java.util.Calendar.WEDNESDAY -> "Mie"
                            java.util.Calendar.THURSDAY -> "Jue"
                            java.util.Calendar.FRIDAY -> "Vie"
                            java.util.Calendar.SATURDAY -> "Sab"
                            else -> "Dom"
                        }
                        val fechaRef = java.util.Calendar.getInstance().apply { set(2025, 0, 6, 0, 0, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis
                        val semanas = ((System.currentTimeMillis() - fechaRef) / (1000L * 60 * 60 * 24 * 7)).toInt()
                        val cicloVisual = if (semanas % 2 == 0) "A" else "B"

                        val rNom = usuario.ultimaRutaNombre ?: ""
                        val rEsp = usuario.rutaEspejoId
                        val rId = usuario.ultimaRutaId ?: ""
                        
                        // 🔥 Para consulta de itinerarios, priorizamos el Espejo
                        val idRutaParaConsulta = (rEsp ?: rNom).ifEmpty { rId }
                        val itinerarioId = "${idRutaParaConsulta.replace(" ", "")}_${diaNom}_$cicloVisual"

                        val itinerario = repositoryRuta?.obtenerItinerario(itinerarioId)
                        val ids = itinerario?.clientesOrdenados?.map { it.clienteId }?.toSet() ?: emptySet()

                        val rutaSync = rId.ifEmpty { rNom }
                        val almSync = usuario.ultimoAlmacenId ?: usuario.ultimoAlmacenNombre ?: ""
                        
                        if (rutaSync.isNotEmpty()) {
                            ventaRepo?.sincronizarRuta90Dias(rutaSync, almSync)
                        }
                        
                        _planHoy.value = PlanHoy(diaNom, cicloVisual, ids, itinerarioId)

                        if (ids.isNotEmpty()) {
                            ids.forEach { cId -> launch { ventaRepo?.descargarHistorialCliente90Dias(cId) } }
                        }
                    } catch (e: Exception) {
                        Log.e("ClienteVM", "Error en cargarPlanYHistorial", e)
                    }
                }
            }
        }
    }

    private fun escucharVentasHoy() {
        val uid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid ?: return
        val cal = java.util.Calendar.getInstance()
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0); cal.set(java.util.Calendar.MINUTE, 0); cal.set(java.util.Calendar.SECOND, 0)
        val inicio = cal.timeInMillis
        val fin = inicio + 86399999L
        
        viewModelScope.launch {
            // 🔥 Filtro personal para el mapa de visitas (check rojo)
            ventaRepo?.obtenerVentasPorPeriodoFlow(uid, inicio, fin)?.collect { ventas ->
                val mapa = ventas.groupBy { it.clienteId }.mapValues { it.value.sumOf { v -> v.total } to (it.value.maxOfOrNull { v -> v.fecha } ?: 0L) }
                _clientesVisitadosHoy.value = mapa
            }
        }

        viewModelScope.launch {
            // 🔥 Filtro personal para el monto vendido hoy (cabecera)
            ventaRepo?.obtenerDetallesPorPeriodoFlow(uid, inicio, fin)?.collect { detalles ->
                _detallesHoyFlow.value = detalles
            }
        }
    }

    fun configurarModo(esAdmin: Boolean) { _isAdminOverride.value = esAdmin }
    fun onSearchQueryChanged(query: String) { _searchQuery.value = query }
    fun toggleFiltroCicloAnterior() { _filtrandoSoloCicloAnterior.value = !_filtrandoSoloCicloAnterior.value }

    private val _ventaHoyFiltradaPorCliente = combine(
        ventaRepo?.obtenerVentasPorPeriodoFlow(com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid ?: "", 
            java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0) }.timeInMillis,
            java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 23); set(java.util.Calendar.MINUTE, 59); set(java.util.Calendar.SECOND, 59) }.timeInMillis
        ) ?: flowOf(emptyList()),
        _detallesHoyFlow,
        _perfilActivo
    ) { ventas, detalles, perfil ->
        val detallesPorVenta = detalles.groupBy { it.ventaId }
        ventas.groupBy { it.clienteId }.mapValues { (_, ventasCliente) ->
            ventasCliente.sumOf { v ->
                val prods = detallesPorVenta[v.id] ?: emptyList()
                prods.sumOf { p ->
                    if (perfil == null || cumplePerfil(p, perfil)) p.precio * p.cantidad else 0.0
                }
            }
        }
    }

    private val _clientesBase = repository.obtenerClientesLocal()
    private val _ubicacionVendedor = LocationState.ultimaUbicacion

    val uiState: StateFlow<ClienteUiState> = combine(
        _clientesBase, _searchQuery, _ubicacionVendedor, _isAdminOverride, _usuarioActual, 
        _filtrandoSoloCicloAnterior, _clientesVisitadosHoy, _planHoy, _metasHistoricasFlow,
        _ventaHoyFiltradaFlow, _perfilActivo, _ventaHoyFiltradaPorCliente, _isSyncing,
        _lastSyncTime, _isRealtimeActive
    ) { args ->
        try {
            @Suppress("UNCHECKED_CAST")
            val clientes = args[0] as List<com.gruposanangel.delivery.data.ClienteEntity>
            val query = args[1] as String
            val miUbi = args[2] as Location?
            val overAdmin = args[3] as Boolean?
            val user = args[4] as UsuarioEntity?
            val filterPlan = args[5] as Boolean
            @Suppress("UNCHECKED_CAST")
            val visitToday = args[6] as Map<String, Pair<Double, Long>>
            val plan = args[7] as PlanHoy
            @Suppress("UNCHECKED_CAST")
            val mapaUltimaVenta = args[8] as Map<String, Double>
            val ventaHoyPerf = args[9] as Double
            val perfilAct = args[10] as com.gruposanangel.delivery.data.PerfilVenta?
            @Suppress("UNCHECKED_CAST")
            val mapaVentaHoyFiltrada = args[11] as Map<String, Double>
            val isSync = args[12] as Boolean
            val lastSync = args[13] as Long?
            val isRealtime = args[14] as Boolean

            val puesto = (user?.puestoTrabajo ?: "").uppercase()
            val esAdminReal = puesto.contains("CEO") || puesto.contains("GERENTE") || puesto.contains("SUPERVISOR") || puesto.contains("ADMIN")
            val modoVendedor = (esAdminReal && overAdmin == false) || (!esAdminReal)

            val rNom = user?.ultimaRutaNombre?.trim() ?: ""
            val rId = user?.ultimaRutaId?.trim() ?: ""
            val rEsp = user?.rutaEspejoId?.trim() ?: ""

            val listRuta = if (modoVendedor && (rNom.isNotEmpty() || rId.isNotEmpty() || rEsp.isNotEmpty())) {
                clientes.filter { c ->
                    val cR = c.rutaId?.trim() ?: ""
                    // 🔥 VISIBILIDAD AMPLIADA: 
                    // Incluimos clientes de la ruta actual, la ruta espejo, el plan del día 
                    // o cualquier cliente que hayamos visitado nosotros.
                    cR.equals(rNom, true) || 
                    cR.equals(rId, true) || 
                    cR.equals(rEsp, true) || 
                    plan.idsProgramados.contains(c.id) || 
                    visitToday.containsKey(c.id)
                }
            } else clientes

            val listPlan = if (filterPlan && modoVendedor) {
                listRuta.filter { cliente ->
                    // 🔥 FILTRO DE PLAN: 
                    // Solo mostramos los programados para hoy o los que ya atendimos.
                    val estaEnPlan = if (plan.idsProgramados.isNotEmpty()) {
                        plan.idsProgramados.contains(cliente.id)
                    } else {
                        cliente.itinerarios?.contains(plan.itinerarioId) == true
                    }
                    estaEnPlan || visitToday.containsKey(cliente.id)
                }
            } else {
                // MODO "VER TODOS": 
                // Si no estamos filtrando por plan, mostramos la ruta completa (incluyendo espejo).
                listRuta 
            }

            val listSearch = if (query.isBlank()) listPlan 
                             else listPlan.filter { it.nombreNegocio.contains(query, true) || it.nombreDueno.contains(query, true) }

            var metaTotal = 0.0
            val mapped = listSearch.map { item ->
                val loc = Location("").apply { latitude = item.ubicacionLat; longitude = item.ubicacionLon }
                val dist = miUbi?.distanceTo(loc) ?: -1f
                val distTxt = if (dist == -1f) "" else if (dist < 1000) "${dist.toInt()} m" else String.format(Locale.US, "%.1f km", dist / 1000f)

                val meta = mapaUltimaVenta[item.id] ?: 0.0
                
                val estaEnPlan = if (plan.idsProgramados.isNotEmpty()) {
                    plan.idsProgramados.contains(item.id)
                } else {
                    item.itinerarios?.contains(plan.itinerarioId) == true
                }
                
                if (estaEnPlan) metaTotal += meta

                Plantilla_Cliente(
                    id = item.id, nombreNegocio = item.nombreNegocio, nombreDueno = item.nombreDueno,
                    fotografiaCliente = item.fotografiaUrl ?: "", activo = item.activo,
                    distanciaMetros = dist, distanciaTexto = distTxt, rutaId = item.rutaId,
                    visitadoAnteriormente = estaEnPlan,
                    montoCompraPasada = meta, valor = item.valorCliente,
                    yaVisitadoHoy = visitToday.containsKey(item.id),
                    montoCompraHoy = mapaVentaHoyFiltrada[item.id] ?: 0.0,
                    horaUltimaVenta = visitToday[item.id]?.second ?: 0L
                )
            }

            val final = if (query.isBlank()) {
                mapped.sortedWith(compareBy<Plantilla_Cliente> { 
                    when {
                        it.visitadoAnteriormente && !it.yaVisitadoHoy -> 0
                        it.yaVisitadoHoy -> 1
                        else -> 2
                    }
                }.thenBy { if (it.distanciaMetros == -1f) Float.MAX_VALUE else it.distanciaMetros }.thenBy { it.horaUltimaVenta })
            } else mapped.sortedBy { if (it.distanciaMetros == -1f) Float.MAX_VALUE else it.distanciaMetros }

            // 🔥 Corregir esRutaVacia para que use el fallback también
            val rutaRealmenteVacia = if (plan.idsProgramados.isNotEmpty()) false 
                                     else !listRuta.any { it.itinerarios?.contains(plan.itinerarioId) == true }

            ClienteUiState(
                clientes = final, searchQuery = query, isLoading = false, totalClientes = final.size,
                isAdmin = esAdminReal && (overAdmin != false),
                rutaAsignada = if (modoVendedor) (user?.ultimaRutaNombre ?: "Ruta") else "VISTA GLOBAL",
                idsVisitadosCicloAnterior = plan.idsProgramados, metaVentaPasada = metaTotal,
                ventaHoyPerfil = ventaHoyPerf,
                nombrePerfilActivo = perfilAct?.nombre ?: "Venta Total",
                visitasPasadasCount = if (plan.idsProgramados.isNotEmpty()) plan.idsProgramados.size else final.count { it.visitadoAnteriormente }, 
                filtrandoSoloCicloAnterior = filterPlan,
                diaHoy = plan.dia, cicloHoy = plan.ciclo, 
                esRutaVacia = rutaRealmenteVacia,
                clientesVisitadosHoy = visitToday,
                isSyncing = isSync,
                lastSyncTime = lastSync,
                isRealtimeActive = isRealtime
            )
        } catch (e: Exception) {
            Log.e("ClienteVM", "Crash en combine", e)
            ClienteUiState(isLoading = false, searchQuery = "ERROR")
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ClienteUiState())

    fun syncData(context: android.content.Context, forceManual: Boolean = false) {
        val now = System.currentTimeMillis()
        val lastSync = _lastSyncTime.value ?: 0L
        val cooldown = 5 * 60 * 1000L // 5 minutos (300,000 ms)

        // 🔥 LÓGICA DE COOLDOWN: Evita descargas redundantes al navegar.
        if (!forceManual && lastSync != 0L && now - lastSync < cooldown) {
            Log.d("ClienteVM", "⚡ Sincronización automática omitida (Cooldown activo).")
            _isRealtimeActive.value = true // Aseguramos que el badge diga que estamos al día
            return
        }

        viewModelScope.launch { 
            try {
                // Sincronización silenciosa si es automática de fondo
                if (forceManual || lastSync == 0L) {
                    _isSyncing.value = true
                }
                
                // 🔥 OPTIMIZACIÓN: Solo forzamos descarga completa si el usuario picó el botón (forceManual)
                val syncClientesDeferred = async { repository.descargarClientesFirebase(context, forceFullSync = forceManual) }
                
                val usuario = usuarioRepo?.obtenerUsuarioActual()
                val rId = usuario?.ultimaRutaId ?: ""
                val rNom = usuario?.ultimaRutaNombre ?: ""
                val almSync = usuario?.ultimoAlmacenId ?: usuario?.ultimoAlmacenNombre ?: ""
                val rutaParaSync = rId.ifEmpty { rNom }
                
                // Lanzamos la sincronización de ventas de la ruta en paralelo
                val syncVentasJob = launch {
                    if (rutaParaSync.isNotEmpty()) {
                        ventaRepo?.sincronizarRuta90Dias(rutaParaSync, almSync)
                    }
                }

                // Esperamos a que los clientes bajen primero para tener los IDs del plan
                val count = syncClientesDeferred.await()
                
                // Lanzamos descargas individuales de historial en paralelo (Solo para lo que no cubrió la ruta)
                val syncHistorialJob = launch {
                    val ids = _planHoy.value.idsProgramados
                    if (ids.isNotEmpty()) {
                        coroutineScope {
                            ids.forEach { cId ->
                                // 🔥 Pasamos la ruta actual para que el Repo decida si saltarse la descarga redundante
                                launch { ventaRepo?.descargarHistorialCliente90Dias(cId, rutaIdPadre = rutaParaSync) }
                            }
                        }
                    }
                }

                // Esperamos a que todo lo demás termine
                syncVentasJob.join()
                syncHistorialJob.join()
                
                _isSyncing.value = false
                _lastSyncTime.value = System.currentTimeMillis()
                _isRealtimeActive.value = true
                
                // 🔥 SILENCIO PROFESIONAL: Solo avisamos si realmente hubo cambios importantes
                if (count > 0) {
                    _syncEvents.emit(SyncEvent.Success("Sincronización completa: $count clientes actualizados."))
                } else if (forceManual) {
                    _syncEvents.emit(SyncEvent.Success("Datos verificados: Todo al día."))
                }
                
            } catch (e: Exception) {
                Log.e("ClienteVM", "Error en syncData", e)
                _isSyncing.value = false
                if (forceManual) {
                    _syncEvents.emit(SyncEvent.Error("Error de conexión: Los datos podrían no estar actualizados."))
                }
            }
        }
    }
}

// 🔥 Sellado para eventos de sincronización profesional
sealed class SyncEvent {
    data class Success(val message: String) : SyncEvent()
    data class Error(val message: String) : SyncEvent()
}
