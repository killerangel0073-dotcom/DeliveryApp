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
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

sealed class CameraEvent {
    object CenterOnAll : CameraEvent()
    object CenterOnItinerary : CameraEvent()
    data class FocusCliente(val cliente: Cliente) : CameraEvent()
}

data class MapaUiState(
    val isLoading: Boolean = false,
    val vendedores: List<VendedorUbicacion> = emptyList(),
    val clientes: List<Cliente> = emptyList(),
    val todosClientesBuscador: List<Cliente> = emptyList(),
    val markersVisible: Boolean = false,
    val soloPendientesEnMapa: Boolean = false,
    val mapType: MapType = MapType.NORMAL,
    val mapStyleJson: String? = null,
    val selectedCliente: Cliente? = null,
    val seguirVendedor: String? = null,
    val vendedorSeleccionadoRuta: String? = null,
    val error: String? = null,
    val puestoTrabajo: String? = null,
    val puestoReal: String? = null,
    val esDirectivoEnModoRuta: Boolean = false,
    val esItinerarioPersonalizado: Boolean = false,
    val miRuta: String? = null,
    val miRutaNombre: String? = null,
    val rutaEspejo: String? = null,
    val filtroRuta: String = "Todas las Rutas",
    val listaRutas: List<String> = listOf("Todas las Rutas"),
    val listaRutasItinerario: List<String> = emptyList(),
    val opcionesRutasItinerario: List<RutaOpcionItinerario> = emptyList(),
    val opcionesRutasItinerarioAdmin: List<RutaOpcionItinerario> = emptyList(),
    val unidadesMonitoreo: List<UnidadMapaAdmin> = emptyList(),
    val unidadMonitoreoActiva: UnidadMapaAdmin? = null,
    
    // 🔥 Visor de Hojas de Ruta
    val itinerarioActivo: Itinerario? = null,
    val modoHojaRuta: Boolean = false,
    val clientesRuta: List<Cliente> = emptyList(),
    val clientesVisitadosHoy: Map<String, Double> = emptyMap(), // 🔥 Monto vendido hoy por clienteId
    val motivosSinVentaHoy: Map<String, String> = emptyMap(),   // 🔥 Motivo cuando se registró visita en $0
    val ticketsHoyPorCliente: Map<String, String> = emptyMap(), // 🔥 Último ticketId del día por cliente
    val vendidoHoyTotal: Double = 0.0,                          // 🔥 Total vendido hoy para avance vs Meta IA
    val inteligenciaMapa: Map<String, MapaClienteInteligencia> = emptyMap(),
    val sinRutaParaHoy: Boolean = false,
    val diaHoy: String = "",
    val cicloHoy: String = "",
    val metaRuta: Double = 0.0,
    val esMetaInteligente: Boolean = false
)

class MapaViewModel(
    private var repositoryCliente: RepositoryCliente? = null,
    private var repositoryRuta: RepositoryRuta? = null,
    private val repositoryVenta: com.gruposanangel.delivery.VentaRepository? = null,
    private val repositoryUsuario: com.gruposanangel.delivery.RepositoryUsuario? = null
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
    private var liveTrackingQuery: com.google.firebase.database.Query? = null
    
    // 🔥 CACHÉ ESTÁTICO: Para no leer Firestore cada 2 segundos (Ahorro de batería y datos)
    private var cacheUsuariosActivos: Map<String, com.google.firebase.firestore.DocumentSnapshot> = emptyMap()
    private var mapaRutaAEspejo: Map<String, String> = emptyMap()
    private var mapaRutaNombreAId: Map<String, String> = emptyMap()
    private var adminOverrideState: Boolean? = null
    private var usuarioNombreActual: String? = null
    private var usuarioAlmacenActual: String? = null
    private var usuarioEnCoberturaActual: Boolean = false
    private data class UltimaMetaRutaReq(
        val ids: Set<String>,
        val ruta: String,
        val dia: String,
        val ciclo: String,
        val esOverrideOSeleccionManual: Boolean,
        val unidadMonitor: UnidadMapaAdmin? = null
    )
    private var ultimaMetaReq: UltimaMetaRutaReq? = null
    private var jobMetaRuta: kotlinx.coroutines.Job? = null
    private var jobUnidadesAdmin: kotlinx.coroutines.Job? = null
    private var jobSeleccionUnidad: kotlinx.coroutines.Job? = null

    private val _inteligenciaLocalMapa = MutableStateFlow<Map<String, MapaClienteInteligencia>>(emptyMap())
    private val _metasClientesIaMapa = MutableStateFlow<Map<String, MetaClienteProyectadoRuta>>(emptyMap())
    private var mapaRutaIdANombre: Map<String, String> = emptyMap()

    init {
        inicializarCalendario()
        cargarDatosUsuario()
        preCargarUsuarios()
        observarOverrideItinerario()
        observarOverridesRemotosAdmin()
        observarCambiosMetaInteligente()
        observarInteligenciaLocalClientes()
        observarInteligenciaMapaCombinada()
    }

    private fun observarInteligenciaMapaCombinada() {
        viewModelScope.launch {
            combine(_inteligenciaLocalMapa, _metasClientesIaMapa) { localMap, iaMap ->
                val todosIds = LinkedHashSet<String>(localMap.size + iaMap.size).apply {
                    addAll(localMap.keys)
                    addAll(iaMap.keys)
                }
                val merged = HashMap<String, MapaClienteInteligencia>(todosIds.size)
                todosIds.forEach { cid ->
                    val local = localMap[cid]
                    val ia = iaMap[cid]
                    val notaIntro = ia?.notaIntro.orEmpty()
                    val visitas = local?.ultimasVisitas.orEmpty()
                    val esIntro = notaIntro.isNotBlank() &&
                        visitas.none { it.monto > 0.0 } &&
                        local?.estadoComercial != EstadoComercialCliente.YA_COMPRO
                    merged[cid] = MapaClienteInteligencia(
                        metaObjetivo = ia?.metaObjetivo ?: 0.0,
                        probabilidadPct = ia?.probabilidadPct?.takeIf { it > 0 },
                        promedioCompra = local?.promedioCompra ?: 0.0,
                        ultimasVisitas = visitas,
                        notaIntro = notaIntro,
                        ticketSiCompraTotal = ia?.ticketSiCompraTotal ?: 0.0,
                        estadoComercial = if (esIntro) EstadoComercialCliente.NUEVO else local?.estadoComercial,
                        badgeEstado = if (esIntro) "★ INTRO" else local?.badgeEstado.orEmpty(),
                        diagnosticoEstado = if (esIntro) "Sin historial en esta línea" else local?.diagnosticoEstado.orEmpty()
                    )
                }
                merged
            }
                .flowOn(Dispatchers.Default)
                .collect { merged ->
                    _uiState.update { it.copy(inteligenciaMapa = merged) }
                }
        }
    }

    /**
     * 🛡️ Asignación ESTRICTA y EXCLUSIVA de cada venta a UNA sola unidad operativa:
     * NUNCA usa `rutaEspejoId` ni `cliente.rutaId` para atribuir ventas, evitando mezclar
     * o sumar doble entre una ruta base (ej. Ruta 1) y su ruta espejo (ej. Supervisor / Gomitas).
     */
    private fun asignarVentaAUnidad(
        v: com.gruposanangel.delivery.data.VentaEntity,
        unidades: List<UnidadMapaAdmin>
    ): UnidadMapaAdmin? {
        if (unidades.isEmpty()) return null
        val vRutaNom = normalizarClaveRuta(v.rutaNombre.orEmpty())
        val vRutaId = normalizarClaveRuta(v.rutaId.orEmpty())
        val vAlm = normalizarClaveRuta(v.almacenId.orEmpty())
        val vVend = v.vendedorId.trim()

        // 1) Prioridad máxima: rutaNombre / rutaId explícitos de la venta
        if (vRutaNom.isNotEmpty() || vRutaId.isNotEmpty()) {
            unidades.firstOrNull { u ->
                val r = u.rutasPropiasNorm()
                (vRutaNom.isNotEmpty() && vRutaNom in r) || (vRutaId.isNotEmpty() && vRutaId in r)
            }?.let { return it }
        }
        // 2) Segunda prioridad: almacenId propio de la unidad (nunca espejo)
        if (vAlm.isNotEmpty()) {
            unidades.firstOrNull { u -> vAlm in u.almacenesPropiosNorm() }?.let { return it }
        }
        // 3) Respaldo por vendedorId si la venta no coincidió por ruta/almacén
        if (vVend.isNotEmpty()) {
            unidades.firstOrNull { u -> u.vendedorUid.isNotEmpty() && u.vendedorUid == vVend }?.let { return it }
        }
        return null
    }

    private fun ventaPerteneceAUnidad(
        v: com.gruposanangel.delivery.data.VentaEntity,
        unidad: UnidadMapaAdmin,
        todasUnidades: List<UnidadMapaAdmin>
    ): Boolean {
        val pool = if (todasUnidades.any { it.id == unidad.id }) todasUnidades else (todasUnidades + unidad)
        val asignada = asignarVentaAUnidad(v, pool)
        if (asignada != null) return asignada.id == unidad.id
        // Fallback si ninguna unidad en pool coincidió (ej. venta antigua sin ruta/almacén)
        val vRutaNom = normalizarClaveRuta(v.rutaNombre.orEmpty())
        val vRutaId = normalizarClaveRuta(v.rutaId.orEmpty())
        val vAlm = normalizarClaveRuta(v.almacenId.orEmpty())
        val vVend = v.vendedorId.trim()
        if (vRutaNom.isEmpty() && vRutaId.isEmpty() && vAlm.isEmpty() && vVend.isEmpty()) {
            return !unidad.esEspejo
        }
        return false
    }

    private data class ScopeInteligenciaMapa(
        val esAdmin: Boolean,
        val unidadActiva: UnidadMapaAdmin?,
        val unidades: List<UnidadMapaAdmin>,
        val miRuta: String?,
        val miRutaNombre: String?,
        val rutaEspejo: String?
    )

    private fun observarInteligenciaLocalClientes() {
        val fin = System.currentTimeMillis() + 86_400_000L
        val ventasFlow = repositoryVenta?.obtenerVentasPorPeriodoFlow("", 0L, fin) ?: return
        val itinFlow = repositoryRuta?.observarItinerariosLocal() ?: flowOf(RepositoryRuta.obtenerItinerariosEnMemoria())
        val clientesFlow = repositoryCliente?.obtenerClientesLocal() ?: flowOf(emptyList())
        val scopeFlow = _uiState.map { s ->
            ScopeInteligenciaMapa(
                esAdmin = esPuestoAdmin(s.puestoTrabajo),
                unidadActiva = s.unidadMonitoreoActiva,
                unidades = s.unidadesMonitoreo,
                miRuta = s.miRuta,
                miRutaNombre = s.miRutaNombre,
                rutaEspejo = s.rutaEspejo
            )
        }.distinctUntilChanged()

        viewModelScope.launch {
            combine(ventasFlow, itinFlow, clientesFlow, scopeFlow) { ventasHist, itinerarios, clientesLocal, scope ->
                val ventasFiltradas = when {
                    scope.esAdmin && scope.unidadActiva != null -> {
                        val uSel = scope.unidadActiva
                        if (uSel.esEspejo) {
                            // Ruta espejo: SOLO ventas de esta línea/unidad espejo (nunca mezclar con la ruta base)
                            ventasHist.filter { v -> ventaPerteneceAUnidad(v, uSel, scope.unidades) }
                        } else {
                            // Ruta base: excluir ventas de cualquier unidad espejo para no distorsionar promedio/visitas
                            val espejos = scope.unidades.filter { it.esEspejo }
                            if (espejos.isEmpty()) ventasHist
                            else ventasHist.filter { v ->
                                val dest = asignarVentaAUnidad(v, scope.unidades)
                                dest == null || !dest.esEspejo
                            }
                        }
                    }
                    !scope.esAdmin && !scope.rutaEspejo.isNullOrBlank() -> {
                        // Usuario en ruta espejo (ej. Supervisor): aislar historial a su propia línea
                        val uidPropio = FirebaseAuth.getInstance().currentUser?.uid?.trim().orEmpty()
                        val clavesPropias = listOfNotNull(scope.miRuta, scope.miRutaNombre)
                            .map { normalizarClaveRuta(it) }
                            .filter { it.isNotEmpty() }
                            .toSet()
                        ventasHist.filter { v ->
                            val matchUid = uidPropio.isNotEmpty() && v.vendedorId.trim() == uidPropio
                            val matchRuta = clavesPropias.isNotEmpty() && (
                                normalizarClaveRuta(v.rutaId.orEmpty()) in clavesPropias ||
                                    normalizarClaveRuta(v.rutaNombre.orEmpty()) in clavesPropias
                                )
                            matchUid || matchRuta
                        }
                    }
                    else -> ventasHist
                }
                calcularInteligenciaMapaLocal(ventasFiltradas, itinerarios, clientesLocal)
            }
                .flowOn(Dispatchers.Default)
                .collect { mapa ->
                    _inteligenciaLocalMapa.value = mapa
                }
        }
    }

    private fun calcularInteligenciaMapaLocal(
        ventasHist: List<com.gruposanangel.delivery.data.VentaEntity>,
        itinerarios: List<Itinerario>,
        clientesLocal: List<com.gruposanangel.delivery.data.ClienteEntity>
    ): Map<String, MapaClienteInteligencia> {
        if (ventasHist.isEmpty()) return emptyMap()
        val calTmp = java.util.Calendar.getInstance()
        fun medianoche(ms: Long): Long {
            calTmp.timeInMillis = ms
            calTmp.set(java.util.Calendar.HOUR_OF_DAY, 0)
            calTmp.set(java.util.Calendar.MINUTE, 0)
            calTmp.set(java.util.Calendar.SECOND, 0)
            calTmp.set(java.util.Calendar.MILLISECOND, 0)
            return calTmp.timeInMillis
        }
        val ahoraMs = System.currentTimeMillis()
        val hoyMed = medianoche(ahoraMs)
        val ventasActivasAntesHoy = ventasHist.filter {
            it.clienteId.isNotBlank() &&
                !it.estado.equals("CANCELADA", ignoreCase = true) &&
                medianoche(it.fecha) < hoyMed
        }
        if (ventasActivasAntesHoy.isEmpty()) return emptyMap()

        val itisPorCliente = HashMap<String, MutableList<Itinerario>>()
        itinerarios.forEach { iti ->
            if (iti.activo) {
                iti.clientesOrdenados.forEach { ord ->
                    if (ord.clienteId.isNotBlank()) {
                        itisPorCliente.getOrPut(ord.clienteId) { mutableListOf() }.add(iti)
                    }
                }
            }
        }

        val refUtc = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(2025, java.util.Calendar.JANUARY, 6, 0, 0, 0)
        }.timeInMillis

        fun cicloDeMs(ms: Long): String {
            calTmp.timeInMillis = ms
            val cUtc = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
                clear()
                set(calTmp.get(java.util.Calendar.YEAR), calTmp.get(java.util.Calendar.MONTH), calTmp.get(java.util.Calendar.DAY_OF_MONTH), 0, 0, 0)
            }
            val sem = Math.floorDiv(Math.floorDiv(cUtc.timeInMillis - refUtc, 86_400_000L), 7L)
            return if (Math.floorMod(sem, 2L) == 0L) "A" else "B"
        }

        fun diaNomDeMs(ms: Long): String {
            calTmp.timeInMillis = ms
            return when (calTmp.get(java.util.Calendar.DAY_OF_WEEK)) {
                java.util.Calendar.MONDAY -> "Lun"
                java.util.Calendar.TUESDAY -> "Mar"
                java.util.Calendar.WEDNESDAY -> "Mie"
                java.util.Calendar.THURSDAY -> "Jue"
                java.util.Calendar.FRIDAY -> "Vie"
                java.util.Calendar.SATURDAY -> "Sab"
                else -> "Dom"
            }
        }

        val conteoBucketCreacion = clientesLocal
            .filter { it.fechaDeCreacion > 0L }
            .groupingBy { it.fechaDeCreacion / 120_000L }
            .eachCount()
        val mapaClientes = clientesLocal.associateBy { it.id }

        val porCliente = ventasActivasAntesHoy.groupBy { it.clienteId }
        val todosIds = LinkedHashSet<String>(porCliente.size + clientesLocal.size).apply {
            addAll(porCliente.keys)
            clientesLocal.forEach { if (it.id.isNotBlank()) add(it.id) }
        }
        val resultado = HashMap<String, MapaClienteInteligencia>(todosIds.size)
        val maxVisitas = EvaluadorEstadoCliente.MAX_VISITAS_HISTORIAL

        todosIds.forEach { cid ->
            val listaVentas = porCliente[cid].orEmpty()
            val porDia = HashMap<Long, Pair<Double, Boolean>>()
            listaVentas.forEach { v ->
                val dMed = medianoche(v.fecha)
                val prev = porDia[dMed]
                porDia[dMed] = ((prev?.first ?: 0.0) + v.total.coerceAtLeast(0.0)) to true
            }
            val diasConCompra = porDia.entries.filter { it.value.first > 0.0 }.sortedByDescending { it.key }
            val ultimaCompraHist = diasConCompra.firstOrNull()?.let { it.key to it.value.first }
            val primeraActHist = porDia.keys.minOrNull()
            val compraCercana = diasConCompra
                .firstOrNull { (d, _) -> val diff = (hoyMed - d) / 86_400_000L; diff in 1L..5L }
                ?.let { it.key to it.value.first }

            val itisCli = itisPorCliente[cid].orEmpty()
            val slots: List<VisitaHistorialSlotPdf> = if (listaVentas.isEmpty()) {
                emptyList()
            } else if (itisCli.isNotEmpty()) {
                val fechasProg = mutableListOf<Long>()
                var cursor = hoyMed - 86_400_000L
                var pasos = 0
                while (fechasProg.size < maxVisitas && pasos < 150) {
                    val dNom = diaNomDeMs(cursor)
                    if (dNom != "Dom") {
                        val cic = cicloDeMs(cursor)
                        val toca = itisCli.any { iti ->
                            iti.diaSemana.equals(dNom, ignoreCase = true) &&
                                (iti.frecuencia.equals("Todas", ignoreCase = true) ||
                                    iti.frecuencia.equals("Semanal", ignoreCase = true) ||
                                    iti.frecuencia.isBlank() ||
                                    iti.frecuencia.equals(cic, ignoreCase = true))
                        }
                        if (toca) fechasProg.add(cursor)
                    }
                    cursor -= 86_400_000L
                    pasos++
                }
                fechasProg.reverse()
                if (fechasProg.isNotEmpty()) {
                    val primeraFecha = fechasProg.first()
                    val diasUsados = HashSet<Long>()
                    fechasProg.mapIndexed { idx, fechaSlot ->
                        val directo = porDia[fechaSlot]
                        if (directo != null && directo.first > 0.0) {
                            diasUsados.add(fechaSlot)
                            VisitaHistorialSlotPdf(monto = directo.first, huboRegistroVisita = true, fueOtroDia = false)
                        } else {
                            val limIni = if (idx == 0) primeraFecha - 3 * 86_400_000L else fechasProg[idx - 1] + 86_400_000L
                            val limFin = if (idx == fechasProg.lastIndex) hoyMed - 86_400_000L else fechasProg[idx + 1] - 86_400_000L
                            val otroDia = porDia.entries
                                .filter { it.value.first > 0.0 && it.key !in diasUsados && it.key in limIni..limFin && it.key != fechaSlot }
                                .minByOrNull { kotlin.math.abs(it.key - fechaSlot) }
                            if (otroDia != null) {
                                diasUsados.add(otroDia.key)
                                VisitaHistorialSlotPdf(monto = otroDia.value.first, huboRegistroVisita = true, fueOtroDia = true)
                            } else {
                                VisitaHistorialSlotPdf(monto = 0.0, huboRegistroVisita = (directo != null), fueOtroDia = false)
                            }
                        }
                    }
                } else emptyList()
            } else {
                porDia.entries.sortedBy { it.key }.takeLast(maxVisitas).map {
                    VisitaHistorialSlotPdf(monto = it.value.first, huboRegistroVisita = true, fueOtroDia = false)
                }
            }

            val comprasEnSlots = slots.filter { it.monto > 0.0 }
            val promedio = when {
                comprasEnSlots.isNotEmpty() -> comprasEnSlots.map { it.monto }.average()
                diasConCompra.isNotEmpty() -> diasConCompra.take(maxVisitas).map { it.value.first }.average()
                else -> 0.0
            }

            val cliLocal = mapaClientes[cid]
            val fc = cliLocal?.fechaDeCreacion ?: 0L
            val esLote = fc > 0L && (conteoBucketCreacion[fc / 120_000L] ?: 0) >= 5
            val eval = EvaluadorEstadoCliente.evaluar(
                slots = slots,
                fechaReferenciaMs = ahoraMs,
                fechaCreacionMs = fc,
                esLoteSyncCreacion = esLote,
                ultimaCompraHistorica = ultimaCompraHist,
                primeraActividadHistoricaMs = primeraActHist,
                totalComprasHistoricas = diasConCompra.size,
                compraAnticipada = compraCercana,
                clienteLocalExiste = cliLocal != null
            )

            resultado[cid] = MapaClienteInteligencia(
                promedioCompra = promedio,
                ultimasVisitas = slots,
                estadoComercial = eval.estado,
                badgeEstado = eval.badgeTexto,
                diagnosticoEstado = eval.diagnosticoCorto
            )
        }
        return resultado
    }

    private fun observarCambiosMetaInteligente() {
        viewModelScope.launch {
            metasInteligentesVersionFlow.drop(1).collect {
                val state = _uiState.value
                val esAdmin = esPuestoAdmin(state.puestoTrabajo)
                if (esAdmin && state.unidadMonitoreoActiva != null && state.modoHojaRuta && !(ultimaMetaReq?.esOverrideOSeleccionManual ?: false)) {
                    cargarHojaRutaUnidadAdminHoy(state.unidadMonitoreoActiva)
                    return@collect
                }
                // Si está en su ruta automática semanal (sin override manual del día), re-evaluar por si cambió su plan semanal
                if (!esAdmin && state.modoHojaRuta && !state.esItinerarioPersonalizado && !(ultimaMetaReq?.esOverrideOSeleccionManual ?: false)) {
                    val rutaFallback = state.rutaEspejo?.takeIf { it.isNotBlank() }
                        ?: state.miRutaNombre?.takeIf { it.isNotBlank() }
                        ?: state.miRuta
                    if (!rutaFallback.isNullOrEmpty()) {
                        autoCargarRutaDelDia(rutaFallback)
                        return@collect
                    }
                }
                val req = ultimaMetaReq ?: return@collect
                if (state.modoHojaRuta) {
                    calcularMetaRuta(req.ids, req.ruta, req.dia, req.ciclo, req.esOverrideOSeleccionManual, req.unidadMonitor)
                }
            }
        }
    }

    private fun observarOverridesRemotosAdmin() {
        viewModelScope.launch {
            com.gruposanangel.delivery.data.ItinerarioDiaOverrideManager.overridesHoyVersionFlow
                .drop(1)
                .collect {
                    val state = _uiState.value
                    val esAdmin = esPuestoAdmin(state.puestoTrabajo)
                    val unidad = state.unidadMonitoreoActiva
                    if (esAdmin && unidad != null && !(ultimaMetaReq?.esOverrideOSeleccionManual ?: false)) {
                        cargarHojaRutaUnidadAdminHoy(unidad)
                    }
                }
        }
    }

    fun contarClientesItinerario(ruta: RutaOpcionItinerario, dia: String, ciclo: String): Int {
        val todos = RepositoryRuta.obtenerItinerariosEnMemoria()
        val iti = RepositoryRuta.resolverItinerarioEnLista(
            lista = todos,
            rutasCandidatas = ruta.candidatas(),
            dia = dia,
            ciclo = ciclo
        )
        return iti?.clientesOrdenados?.map { it.clienteId }?.filter { it.isNotBlank() }?.distinct()?.size ?: 0
    }

    private fun observarOverrideItinerario() {
        viewModelScope.launch {
            com.gruposanangel.delivery.data.ItinerarioDiaOverrideManager.overrideFlow.collect { override ->
                val state = _uiState.value
                if (!state.esDirectivoEnModoRuta) return@collect
                val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return@collect
                val hoy = com.gruposanangel.delivery.data.ItinerarioDiaOverrideManager.fechaHoyClave()
                val overrideValido = override?.takeIf { it.uid == uid && it.fechaClave == hoy }
                if (overrideValido != null) {
                    _uiState.update { it.copy(esItinerarioPersonalizado = true) }
                    cargarHojaRuta(overrideValido.rutaNombre, overrideValido.dia, overrideValido.ciclo, esAutomatico = true)
                } else if (state.esItinerarioPersonalizado) {
                    _uiState.update { it.copy(esItinerarioPersonalizado = false) }
                    val rutaParaMapa = state.rutaEspejo?.takeIf { it.isNotBlank() }
                        ?: state.miRutaNombre?.takeIf { it.isNotBlank() }
                        ?: state.miRuta
                    if (!rutaParaMapa.isNullOrEmpty()) {
                        autoCargarRutaDelDia(rutaParaMapa)
                    } else {
                        limpiarHojaRuta()
                    }
                }
            }
        }
    }

    private fun esPuestoAdmin(puesto: String?): Boolean {
        val p = puesto?.trim()?.uppercase() ?: ""
        return p == "CEO" || p.contains("GERENTE") || p.contains("SUPERVISOR") ||
            p.contains("ADMIN") || p.contains("DIRECCION")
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
    private var jobClientes: kotlinx.coroutines.Job? = null
    private var jobHojaRuta: kotlinx.coroutines.Job? = null

    private fun escucharVentasHoy(vendedorId: String) {
        jobVentas?.cancel()
        val cal = java.util.Calendar.getInstance()
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        val inicio = cal.timeInMillis
        val fin = inicio + 86399999L

        val baseFlow = repositoryVenta?.obtenerVentasPorPeriodoFlow(vendedorId, inicio, fin) ?: return
        val filtroUnidadFlow = _uiState
            .map { it.unidadMonitoreoActiva to it.unidadesMonitoreo }
            .distinctUntilChanged()

        jobVentas = viewModelScope.launch {
            combine(baseFlow, filtroUnidadFlow) { ventas, (unidadActiva, todasUnidades) ->
                val activasTodas = ventas.filter { !it.estado.equals("CANCELADA", ignoreCase = true) }
                // 🛡️ En modo Admin:
                // - Sin ruta seleccionada en "VER RUTA HOY" (`unidadActiva == null`): no mezclar ni pintar ventas globales.
                // - Con unidad seleccionada (Ruta 1, Ruta 2, Ruta 1 Espejo): aislar estrictamente ventas de ESA unidad.
                val activas = when {
                    vendedorId.isEmpty() && unidadActiva == null -> emptyList()
                    vendedorId.isEmpty() && unidadActiva != null ->
                        activasTodas.filter { v -> ventaPerteneceAUnidad(v, unidadActiva, todasUnidades) }
                    else -> activasTodas
                }

                val porCliente = activas.groupBy { it.clienteId }
                val mapaVentas = HashMap<String, Double>(porCliente.size)
                val mapaMotivos = HashMap<String, String>()
                val mapaTickets = HashMap<String, String>(porCliente.size)

                porCliente.forEach { (cid, lista) ->
                    val tot = lista.sumOf { it.total }
                    mapaVentas[cid] = tot

                    if (tot <= 0.0) {
                        val mot = lista.filter { it.total <= 0.0 && !it.motivoVisita.isNullOrBlank() }
                            .maxByOrNull { it.fecha }
                            ?.motivoVisita
                        if (!mot.isNullOrBlank()) {
                            mapaMotivos[cid] = mot
                        }
                    }

                    val tid = lista.maxByOrNull { it.fecha }?.id?.takeIf { it.isNotBlank() }
                    if (tid != null) {
                        mapaTickets[cid] = tid
                    }
                }

                val totalHoy = activas.sumOf { it.total }
                Triple(mapaVentas, mapaMotivos, mapaTickets to totalHoy)
            }
                .flowOn(Dispatchers.Default)
                .collect { (mapaVentas, mapaMotivos, ticketsYTotal) ->
                    val (mapaTickets, totalHoy) = ticketsYTotal
                    _uiState.update {
                        it.copy(
                            clientesVisitadosHoy = mapaVentas,
                            motivosSinVentaHoy = mapaMotivos,
                            ticketsHoyPorCliente = mapaTickets,
                            vendidoHoyTotal = totalHoy
                        )
                    }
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
        adminOverrideState = esAdmin
        val puestoFake = if (esAdmin) "Supervisor" else "Vendedor"
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val esDirectivoReal = esPuestoAdmin(_uiState.value.puestoReal)
        val esDirectivoRuta = esDirectivoReal && !esAdmin
        val rutaPropiaDefault = _uiState.value.miRutaNombre?.takeIf { it.isNotBlank() }
            ?: _uiState.value.miRuta?.takeIf { it.isNotBlank() }
        val hoy = com.gruposanangel.delivery.data.ItinerarioDiaOverrideManager.fechaHoyClave()
        val overrideHoy = if (esDirectivoRuta) {
            com.gruposanangel.delivery.data.ItinerarioDiaOverrideManager.overrideFlow.value
                ?.takeIf { it.uid == uid && it.fechaClave == hoy }
        } else null
        
        _metasClientesIaMapa.value = emptyMap()
        _uiState.update { current ->
            current.copy(
                puestoTrabajo = puestoFake,
                esDirectivoEnModoRuta = esDirectivoRuta,
                esItinerarioPersonalizado = overrideHoy != null,
                unidadMonitoreoActiva = null,
                filtroRuta = if (esDirectivoRuta && current.filtroRuta == "Todas las Rutas" && !rutaPropiaDefault.isNullOrBlank()) {
                    rutaPropiaDefault
                } else if (esAdmin) {
                    "Todas las Rutas"
                } else {
                    current.filtroRuta
                }
            )
        }
        
        // 🚀 RE-SINCRONIZAR VENTAS: Si activamos modo admin, escuchamos todo el panorama (aislable por unidad)
        escucharVentasHoy(if (esAdmin) "" else uid)

        if (esAdmin || esDirectivoRuta) {
            if (_uiState.value.listaRutas.size <= 1 || _uiState.value.unidadesMonitoreo.isEmpty()) {
                cargarListaRutas()
            }
        }

        if (esAdmin) {
            if (_uiState.value.modoHojaRuta) {
                limpiarHojaRuta()
            }
        } else {
            if (overrideHoy != null) {
                cargarHojaRuta(overrideHoy.rutaNombre, overrideHoy.dia, overrideHoy.ciclo, esAutomatico = true)
            } else {
                val rutaParaMapa = _uiState.value.rutaEspejo?.takeIf { it.isNotBlank() }
                    ?: _uiState.value.miRutaNombre?.takeIf { it.isNotBlank() }
                    ?: _uiState.value.miRuta
                if (!rutaParaMapa.isNullOrEmpty() && !_uiState.value.modoHojaRuta) {
                    autoCargarRutaDelDia(rutaParaMapa)
                }
            }
        }
        
        cargarClientes(triggerCenter = false)
        escucharUbicacionesVendedores(uid, puestoFake, _uiState.value.miRuta)
    }

    private fun cargarDatosUsuario() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        viewModelScope.launch {
            var puesto = ""
            var rutaId: String? = null
            var rutaNombreReal: String? = null
            var rutaEspejo: String? = null

            try {
                val doc = db.collection("users").document(uid).get().await()
                puesto = doc.getString("puestoTrabajo") ?: ""
                usuarioNombreActual = doc.getString("nombre")?.trim()?.takeIf { it.isNotEmpty() }
                usuarioAlmacenActual = (doc.getString("ultimoAlmacenNombre") ?: doc.getString("almacen"))?.trim()?.takeIf { it.isNotEmpty() }

                // 1. Verificar cobertura de emergencia activa antes de rutaAsignada
                @Suppress("UNCHECKED_CAST")
                val cobertura = doc.get("coberturaActiva") as? Map<String, Any>
                val expiracion = (cobertura?.get("expiracion") as? com.google.firebase.Timestamp)?.toDate()?.time ?: 0L
                val esCoberturaValida = cobertura != null && System.currentTimeMillis() < expiracion
                usuarioEnCoberturaActual = esCoberturaValida

                val rRef = if (esCoberturaValida) {
                    when (val rawCob = cobertura["rutaId"]) {
                        is com.google.firebase.firestore.DocumentReference -> rawCob
                        is String -> rawCob.trim().takeIf { it.isNotEmpty() }?.let { db.collection("rutas").document(it) }
                        else -> doc.getDocumentReference("rutaAsignada")
                    }
                } else {
                    when (val rawAsig = doc.get("rutaAsignada")) {
                        is com.google.firebase.firestore.DocumentReference -> rawAsig
                        is String -> rawAsig.trim().takeIf { it.isNotEmpty() }?.let { db.collection("rutas").document(it) }
                        else -> null
                    }
                }

                val rNom = doc.getString("ultimaRutaNombre")
                val rutaSnap = try { rRef?.get()?.await() } catch (_: Exception) { null }
                rutaId = rRef?.id ?: rNom
                rutaNombreReal = rutaSnap?.getString("nombre") ?: rNom ?: rRef?.id
                rutaEspejo = when (val espRaw = rutaSnap?.get("rutaClientesId") ?: rutaSnap?.get("rutaEspejoId")) {
                    is String -> espRaw.trim().takeIf { it.isNotEmpty() }
                    is com.google.firebase.firestore.DocumentReference -> espRaw.id.trim().takeIf { it.isNotEmpty() }
                    else -> null
                }
            } catch (e: Exception) {
                Log.w("MapaVM", "Sin red leyendo perfil en Firestore, usando respaldo Room: ${e.message}")
                val localUser = try { repositoryUsuario?.obtenerUsuarioActual() } catch (_: Exception) { null }
                if (localUser != null) {
                    puesto = localUser.puestoTrabajo ?: ""
                    usuarioNombreActual = localUser.nombre.trim().takeIf { it.isNotEmpty() }
                    usuarioAlmacenActual = (localUser.ultimoAlmacenNombre ?: localUser.ultimoAlmacenId)?.trim()?.takeIf { it.isNotEmpty() }
                    usuarioEnCoberturaActual = localUser.enCobertura
                    rutaId = localUser.ultimaRutaId
                    rutaNombreReal = localUser.ultimaRutaNombre
                    rutaEspejo = localUser.rutaEspejoId?.trim()?.takeIf { it.isNotEmpty() }
                }
            }

            val esAdminFirestore = esPuestoAdmin(puesto)
            val esAdminEfectivo = adminOverrideState ?: esAdminFirestore
            val esDirectivoRuta = esAdminFirestore && !esAdminEfectivo
            val puestoEfectivo = when (adminOverrideState) {
                true -> "Supervisor"
                false -> "Vendedor"
                null -> puesto
            }

            // 🚀 ESCUCHA DE VENTAS INTELIGENTE: Si es admin, escucha todo (""), si no, solo lo suyo
            escucharVentasHoy(if (esAdminEfectivo) "" else uid)

            // 🔥 CARGA PROACTIVA PARA ADMIN: Aseguramos tener las ventas de todos en Room
            if (esAdminEfectivo) {
                launch(Dispatchers.IO) {
                    repositoryVenta?.descargarVentasDia("", "")
                }
            }

            val hoy = com.gruposanangel.delivery.data.ItinerarioDiaOverrideManager.fechaHoyClave()
            val overrideHoy = if (esDirectivoRuta) {
                com.gruposanangel.delivery.data.ItinerarioDiaOverrideManager.overrideFlow.value
                    ?.takeIf { it.uid == uid && it.fechaClave == hoy }
            } else null

            val rutaInicialFiltro = if (esDirectivoRuta && !rutaNombreReal.isNullOrBlank()) {
                rutaNombreReal
            } else {
                _uiState.value.filtroRuta
            }

            _uiState.update { it.copy(
                puestoTrabajo = puestoEfectivo,
                puestoReal = puesto,
                esDirectivoEnModoRuta = esDirectivoRuta,
                esItinerarioPersonalizado = overrideHoy != null,
                miRuta = rutaId,
                miRutaNombre = rutaNombreReal,
                rutaEspejo = rutaEspejo,
                filtroRuta = rutaInicialFiltro,
                seguirVendedor = null // 📍 INICIO LIBRE: El usuario decide si seguir o no
            ) }

            val pLimpio = puesto.trim().uppercase()
            val esVendedor = (adminOverrideState == false) ||
                (!esAdminEfectivo && (pLimpio.contains("VENDEDOR") || pLimpio.contains("SUPLENTE")))
            if (esVendedor) {
                if (overrideHoy != null) {
                    cargarHojaRuta(overrideHoy.rutaNombre, overrideHoy.dia, overrideHoy.ciclo, esAutomatico = true)
                } else {
                    val rutaParaMapa = rutaEspejo ?: rutaNombreReal ?: rutaId
                    if (!rutaParaMapa.isNullOrEmpty()) {
                        autoCargarRutaDelDia(rutaParaMapa)
                    }
                }
            }

            if (esAdminEfectivo || esAdminFirestore) {
                cargarListaRutas()
            }

            cargarClientes(triggerCenter = false)
            escucharUbicacionesVendedores(uid, puestoEfectivo, rutaId)
        }
    }

    private fun autoCargarRutaDelDia(ruta: String) {
        val diaNom = _uiState.value.diaHoy
        val cicloCal = _uiState.value.cicloHoy

        if (diaNom == "Dom") {
            _uiState.update { it.copy(sinRutaParaHoy = true) }
            return
        }

        val uid = FirebaseAuth.getInstance().currentUser?.uid
        val state = _uiState.value
        val rutasPropias = listOfNotNull(state.miRutaNombre, state.miRuta).filter { it.isNotBlank() }

        viewModelScope.launch {
            val planSemanal = resolverPlanSemanalUsuario(
                fechaMs = System.currentTimeMillis(),
                userId = uid,
                rutasPropias = rutasPropias
            )?.takeIf { it.tieneAjusteSemanal }

            val rutaEfectiva = planSemanal?.rutaItinerarioNombre?.takeIf { it.isNotBlank() } ?: ruta
            val cicloEfectivo = planSemanal?.cicloEfectivo?.takeIf { it.isNotBlank() } ?: cicloCal
            cargarHojaRuta(rutaEfectiva, diaNom, cicloEfectivo, esAutomatico = true)
        }
    }

    fun fijarItinerarioDelDia(context: android.content.Context, ruta: String, dia: String, ciclo: String) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        viewModelScope.launch {
            val rId = mapaRutaNombreAId[ruta] ?: ruta
            val rEsp = mapaRutaAEspejo[ruta] ?: mapaRutaAEspejo[rId] ?: ""
            com.gruposanangel.delivery.data.ItinerarioDiaOverrideManager.guardarOverride(
                context = context,
                uid = uid,
                rutaNombre = ruta,
                rutaId = rId,
                rutaEspejoId = rEsp,
                dia = dia,
                ciclo = ciclo
            )
            _uiState.update { it.copy(esItinerarioPersonalizado = true) }
            cargarHojaRuta(ruta, dia, ciclo, esAutomatico = false)
        }
    }

    fun restaurarItinerarioDelDia(context: android.content.Context) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        viewModelScope.launch {
            com.gruposanangel.delivery.data.ItinerarioDiaOverrideManager.limpiarOverride(context, uid)
            _uiState.update { it.copy(esItinerarioPersonalizado = false) }
            val state = _uiState.value
            val rutaParaMapa = state.rutaEspejo?.takeIf { it.isNotBlank() }
                ?: state.miRutaNombre?.takeIf { it.isNotBlank() }
                ?: state.miRuta
            if (!rutaParaMapa.isNullOrEmpty()) {
                autoCargarRutaDelDia(rutaParaMapa)
            } else {
                limpiarHojaRuta()
            }
        }
    }

    private fun normalizarClaveRuta(raw: String): String =
        raw.trim().replace(" ", "").lowercase()

    private fun cargarListaRutas() {
        repositoryRuta?.iniciarEscuchaTiempoReal()
        com.gruposanangel.delivery.data.ItinerarioDiaOverrideManager.iniciarEscuchaOverridesHoy()
        observarUnidadesMonitoreoAdmin()

        viewModelScope.launch(Dispatchers.IO) {
            val itinerariosActivos = try {
                repositoryRuta?.obtenerTodosLosItinerariosLocal()
                    ?.filter { it.activo && it.clientesOrdenados.isNotEmpty() }
                    ?: emptyList()
            } catch (_: Exception) {
                emptyList()
            }
            val rutasConItinNorm = itinerariosActivos
                .map { normalizarClaveRuta(it.rutaId) }
                .filter { it.isNotEmpty() }
                .toSet()

            // 1. Lectura inmediata 100% local / tiempo real en RAM (0 ms, sin esperar red)
            val rutasMeta = RepositoryRuta.rutasMetaFlow.value
            if (rutasMeta.isNotEmpty()) {
                val espejoMap = mutableMapOf<String, String>()
                val nombreAIdMap = mutableMapOf<String, String>()
                val idANombreMap = mutableMapOf<String, String>()
                val rutasBase = mutableListOf<String>()
                rutasMeta.filter { it.activo }.forEach { meta ->
                    nombreAIdMap[meta.nombre] = meta.id
                    idANombreMap[meta.id] = meta.nombre
                    if (meta.rutaEspejoId.isNotEmpty()) {
                        espejoMap[meta.id] = meta.rutaEspejoId
                        espejoMap[meta.nombre] = meta.rutaEspejoId
                    }
                    if (!meta.esEspejo) {
                        rutasBase.add(meta.nombre)
                    }
                }
                mapaRutaAEspejo = espejoMap
                mapaRutaNombreAId = nombreAIdMap
                mapaRutaIdANombre = idANombreMap
                val rutasBaseFiltradas = if (rutasConItinNorm.isNotEmpty()) {
                    val conItin = rutasBase.filter { r ->
                        normalizarClaveRuta(r) in rutasConItinNorm ||
                            normalizarClaveRuta(nombreAIdMap[r] ?: "") in rutasConItinNorm
                    }
                    conItin.ifEmpty { rutasBase }
                } else {
                    rutasBase
                }.distinctBy { normalizarClaveRuta(it) }.sorted()

                val opcionesItin = rutasBaseFiltradas.map { nom ->
                    val rId = nombreAIdMap[nom] ?: nom
                    RutaOpcionItinerario(id = rId, nombre = nom, rutaEspejoId = espejoMap[nom] ?: espejoMap[rId] ?: "")
                }

                _uiState.update {
                    it.copy(
                        listaRutas = listOf("Todas las Rutas") + rutasBaseFiltradas,
                        listaRutasItinerario = rutasBaseFiltradas,
                        opcionesRutasItinerario = opcionesItin
                    )
                }
                return@launch
            }

            // 2. Respaldo inmediato desde Room (offline-first)
            try {
                val rutasRoom = repositoryRuta?.obtenerRutasLocal()?.firstOrNull().orEmpty()
                    .filter { it.activo }
                    .mapNotNull { it.nombre.trim().takeIf { n -> n.isNotEmpty() } }
                    .distinct()
                    .sorted()
                val rutasItinLocal = if (rutasConItinNorm.isNotEmpty()) {
                    val match = rutasRoom.filter { normalizarClaveRuta(it) in rutasConItinNorm }
                    match.ifEmpty { itinerariosActivos.map { it.rutaId.trim() }.filter { it.isNotEmpty() }.distinct().sorted() }
                } else {
                    rutasRoom
                }
                val opcionesLocal = rutasItinLocal.map { RutaOpcionItinerario(id = it, nombre = it) }
                _uiState.update { state ->
                    state.copy(
                        listaRutas = if (state.listaRutas.size <= 1 && rutasItinLocal.isNotEmpty()) listOf("Todas las Rutas") + rutasItinLocal else state.listaRutas,
                        listaRutasItinerario = if (state.listaRutasItinerario.isEmpty() && rutasItinLocal.isNotEmpty()) rutasItinLocal else state.listaRutasItinerario,
                        opcionesRutasItinerario = if (state.opcionesRutasItinerario.isEmpty() && opcionesLocal.isNotEmpty()) opcionesLocal else state.opcionesRutasItinerario
                    )
                }
            } catch (_: Exception) { }
        }
    }

    /**
     * 🧭 Construye la lista completa de unidades operativas monitoreables para Admin:
     * Incluye TODAS las rutas base activas Y las rutas espejo activas (ej. Supervisor / Gomitas)
     * con su vendedor asignado, almacén propio y ruta espejo de clientes (igual que Pantalla_Ruta).
     */
    private fun observarUnidadesMonitoreoAdmin() {
        if (jobUnidadesAdmin?.isActive == true) return
        jobUnidadesAdmin = viewModelScope.launch(Dispatchers.IO) {
            try {
                val usersRoomFlow = repositoryUsuario?.obtenerTodosVendedoresFlow() ?: flowOf(emptyList())
                val rutasFsFlow = callbackFlow<List<com.google.firebase.firestore.DocumentSnapshot>> {
                    val reg = db.collection("rutas").addSnapshotListener { snap, err ->
                        if (err != null) {
                            Log.w("MapaVM", "Listener rutas admin offline/error: ${err.message}")
                            return@addSnapshotListener
                        }
                        if (snap != null) trySend(snap.documents)
                    }
                    awaitClose { reg.remove() }
                }

                // Semilla inmediata offline desde RepositoryRuta.rutasMetaFlow + Room users
                launch {
                    combine(RepositoryRuta.rutasMetaFlow, usersRoomFlow) { metas, usersLocal ->
                        metas to usersLocal
                    }.collect { (metas, usersLocal) ->
                        if (_uiState.value.unidadesMonitoreo.isNotEmpty() || metas.isEmpty()) return@collect
                        val idToNom = metas.associate { it.id to it.nombre }
                        val unidadesSeed = metas.filter { it.activo }.mapNotNull { meta ->
                            val userMatch = usersLocal.filter { u ->
                                u.ultimaRutaId == meta.id ||
                                    u.ultimaRutaId == meta.nombre ||
                                    u.ultimaRutaNombre.equals(meta.nombre, ignoreCase = true)
                            }.sortedByDescending { u ->
                                val p = u.puestoTrabajo.orEmpty()
                                p.contains("Vendedor", ignoreCase = true) || p.contains("Suplente", ignoreCase = true)
                            }.firstOrNull()

                            if (meta.esEspejo && userMatch == null) return@mapNotNull null
                            val espNom = meta.rutaEspejoId.takeIf { it.isNotBlank() }?.let { idToNom[it] ?: it }.orEmpty()
                            UnidadMapaAdmin(
                                id = meta.id,
                                nombre = meta.nombre,
                                vendedorUid = userMatch?.uid.orEmpty(),
                                vendedorNombre = userMatch?.nombre.orEmpty(),
                                almacenId = userMatch?.ultimoAlmacenId.orEmpty(),
                                almacenNombre = userMatch?.ultimoAlmacenNombre.orEmpty(),
                                rutaEspejoId = meta.rutaEspejoId,
                                rutaEspejoNombre = espNom,
                                esEspejo = meta.esEspejo
                            )
                        }.sortedWith(compareBy<UnidadMapaAdmin> { it.esEspejo }.thenBy { it.nombre.lowercase() })

                        if (unidadesSeed.isNotEmpty()) {
                            aplicarUnidadesMonitoreo(unidadesSeed)
                        }
                    }
                }

                combine(rutasFsFlow, usersRoomFlow) { rutasDocs, usersLocal ->
                    // Asegurar también snapshot de usuarios activos de Firestore para leer `rutaAsignada` y `coberturaActiva`
                    if (cacheUsuariosActivos.isEmpty()) {
                        try {
                            val usersSnap = db.collection("users").whereEqualTo("activo", true).get().await()
                            cacheUsuariosActivos = usersSnap.documents.associateBy { it.id }
                        } catch (_: Exception) { }
                    }
                    val usersFs = cacheUsuariosActivos
                    val usersLocalById = usersLocal.associateBy { it.uid }
                    val idToName = rutasDocs.associate { it.id to (it.getString("nombre")?.trim()?.takeIf { n -> n.isNotEmpty() } ?: it.id) }

                    val espejoMap = mutableMapOf<String, String>()
                    val nombreAIdMap = mutableMapOf<String, String>()
                    val idANombreMap = mutableMapOf<String, String>()
                    val rutasBase = mutableListOf<String>()
                    val unidades = mutableListOf<UnidadMapaAdmin>()

                    val itinerariosActivos = RepositoryRuta.obtenerItinerariosEnMemoria()
                        .filter { it.activo && it.clientesOrdenados.isNotEmpty() }
                    val rutasConItinNorm = itinerariosActivos.map { normalizarClaveRuta(it.rutaId) }.toSet()

                    rutasDocs.forEach { doc ->
                        if (doc.getBoolean("activo") == false) return@forEach
                        val rutaId = doc.id
                        val rutaName = doc.getString("nombre")?.trim()?.takeIf { it.isNotEmpty() } ?: doc.id
                        nombreAIdMap[rutaName] = rutaId
                        idANombreMap[rutaId] = rutaName

                        val almRef = when (val a = doc.get("almacenAsignado")) {
                            is com.google.firebase.firestore.DocumentReference -> a.id.trim()
                            is String -> a.trim()
                            else -> ""
                        }
                        val vendRef = when (val v = doc.get("vendedorAsignado")) {
                            is com.google.firebase.firestore.DocumentReference -> v.id.trim()
                            is String -> v.trim()
                            else -> ""
                        }.takeIf { it.isNotEmpty() }

                        val espejoRaw = when (val e = doc.get("rutaClientesId") ?: doc.get("rutaEspejoId")) {
                            is com.google.firebase.firestore.DocumentReference -> e.id.trim()
                            is String -> e.trim()
                            else -> ""
                        }.takeIf { it.isNotEmpty() }

                        val espejoNombre = espejoRaw?.let { idToName[it] ?: it }.orEmpty()
                        val esEspejo = espejoRaw != null &&
                            normalizarClaveRuta(espejoRaw) != normalizarClaveRuta(rutaId) &&
                            normalizarClaveRuta(espejoRaw) != normalizarClaveRuta(rutaName)

                        if (espejoRaw != null) {
                            val destinoEspejo = espejoNombre.ifBlank { espejoRaw }
                            espejoMap[rutaId] = destinoEspejo
                            espejoMap[rutaName] = destinoEspejo
                        }
                        if (!esEspejo) {
                            rutasBase.add(rutaName)
                        }

                        // Buscar usuario asignado (Regla de oro igual a VentaViewModel / Dashboard Admin)
                        val vendorFromFs = usersFs.values.filter { uDoc ->
                            val rAsig = when (val raw = uDoc.get("rutaAsignada")) {
                                is com.google.firebase.firestore.DocumentReference -> raw.id
                                is String -> raw.split("/").last()
                                else -> ""
                            }
                            val rNom = uDoc.getString("ultimaRutaNombre").orEmpty()
                            val rUltId = uDoc.getString("ultimaRutaId").orEmpty()
                            rAsig.equals(rutaId, ignoreCase = true) ||
                                rAsig.equals(rutaName, ignoreCase = true) ||
                                rUltId.equals(rutaId, ignoreCase = true) ||
                                rUltId.equals(rutaName, ignoreCase = true) ||
                                rNom.equals(rutaName, ignoreCase = true)
                        }.sortedByDescending { uDoc ->
                            val p = uDoc.getString("puestoTrabajo").orEmpty()
                            p.contains("Vendedor", ignoreCase = true) || p.contains("Suplente", ignoreCase = true)
                        }.firstOrNull { uDoc ->
                            val p = uDoc.getString("puestoTrabajo").orEmpty()
                            p.contains("Vendedor", ignoreCase = true) ||
                                p.contains("Suplente", ignoreCase = true) ||
                                p.contains("Supervisor", ignoreCase = true)
                        }?.id

                        val vendorFromLocal = usersLocal.filter { u ->
                            u.ultimaRutaId == rutaId ||
                                u.ultimaRutaId == rutaName ||
                                u.ultimaRutaNombre.equals(rutaName, ignoreCase = true)
                        }.sortedByDescending { u ->
                            val p = u.puestoTrabajo.orEmpty()
                            p.contains("Vendedor", ignoreCase = true) || p.contains("Suplente", ignoreCase = true)
                        }.firstOrNull { u ->
                            val p = u.puestoTrabajo.orEmpty()
                            p.contains("Vendedor", ignoreCase = true) ||
                                p.contains("Suplente", ignoreCase = true) ||
                                p.contains("Supervisor", ignoreCase = true)
                        }?.uid

                        val finalVendorUid = vendRef ?: vendorFromFs ?: vendorFromLocal ?: ""
                        val uFs = if (finalVendorUid.isNotEmpty()) usersFs[finalVendorUid] else null
                        val uLoc = if (finalVendorUid.isNotEmpty()) usersLocalById[finalVendorUid] else null
                        val vendorName = uFs?.getString("nombre")?.trim()?.takeIf { it.isNotEmpty() }
                            ?: uLoc?.nombre?.trim().orEmpty()
                        val almNombre = uFs?.getString("ultimoAlmacenNombre")?.trim()?.takeIf { it.isNotEmpty() }
                            ?: uLoc?.ultimoAlmacenNombre?.trim().orEmpty()

                        val tieneItinerario = rutasConItinNorm.isEmpty() ||
                            normalizarClaveRuta(rutaName) in rutasConItinNorm ||
                            normalizarClaveRuta(rutaId) in rutasConItinNorm

                        if (finalVendorUid.isNotEmpty() || (!esEspejo && tieneItinerario)) {
                            unidades.add(
                                UnidadMapaAdmin(
                                    id = rutaId,
                                    nombre = rutaName,
                                    vendedorUid = finalVendorUid,
                                    vendedorNombre = vendorName,
                                    almacenId = almRef.ifEmpty { uLoc?.ultimoAlmacenId.orEmpty() },
                                    almacenNombre = almNombre.ifEmpty { almRef },
                                    rutaEspejoId = espejoRaw.orEmpty(),
                                    rutaEspejoNombre = espejoNombre,
                                    esEspejo = esEspejo
                                )
                            )
                        }
                    }

                    mapaRutaAEspejo = espejoMap
                    mapaRutaNombreAId = nombreAIdMap
                    mapaRutaIdANombre = idANombreMap

                    val rutasBaseFiltradas = if (rutasConItinNorm.isNotEmpty()) {
                        val conItin = rutasBase.filter { r ->
                            normalizarClaveRuta(r) in rutasConItinNorm ||
                                normalizarClaveRuta(nombreAIdMap[r] ?: "") in rutasConItinNorm
                        }
                        conItin.ifEmpty { rutasBase }
                    } else {
                        rutasBase
                    }.distinctBy { normalizarClaveRuta(it) }.sorted()

                    val opcionesBase = rutasBaseFiltradas.map { nom ->
                        val rId = nombreAIdMap[nom] ?: nom
                        RutaOpcionItinerario(id = rId, nombre = nom, rutaEspejoId = espejoMap[nom] ?: espejoMap[rId] ?: "")
                    }

                    val unidadesOrdenadas = unidades
                        .distinctBy { normalizarClaveRuta(it.nombre) }
                        .sortedWith(compareBy<UnidadMapaAdmin> { it.esEspejo }.thenBy { it.nombre.lowercase() })

                    Triple(unidadesOrdenadas, rutasBaseFiltradas, opcionesBase)
                }.collect { (unidadesOrdenadas, rutasBaseFiltradas, opcionesBase) ->
                    aplicarUnidadesMonitoreo(unidadesOrdenadas, rutasBaseFiltradas, opcionesBase)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("MapaVM", "Error observando unidades admin: ${e.message}")
            }
        }
    }

    private fun aplicarUnidadesMonitoreo(
        unidades: List<UnidadMapaAdmin>,
        rutasBaseFiltradas: List<String>? = null,
        opcionesBase: List<RutaOpcionItinerario>? = null
    ) {
        val opcionesAdmin = unidades.map { u ->
            RutaOpcionItinerario(
                id = u.id,
                nombre = u.nombre,
                rutaEspejoId = u.rutaEspejoNombre.ifBlank { u.rutaEspejoId }
            )
        }
        _uiState.update { state ->
            val activaActualizada = state.unidadMonitoreoActiva?.let { prev ->
                unidades.firstOrNull {
                    it.id.equals(prev.id, ignoreCase = true) ||
                        normalizarClaveRuta(it.nombre) == normalizarClaveRuta(prev.nombre)
                } ?: prev
            }
            state.copy(
                unidadesMonitoreo = unidades,
                unidadMonitoreoActiva = activaActualizada,
                opcionesRutasItinerarioAdmin = opcionesAdmin,
                listaRutas = if (!rutasBaseFiltradas.isNullOrEmpty()) listOf("Todas las Rutas") + rutasBaseFiltradas else state.listaRutas,
                listaRutasItinerario = if (!rutasBaseFiltradas.isNullOrEmpty()) rutasBaseFiltradas else state.listaRutasItinerario,
                opcionesRutasItinerario = if (!opcionesBase.isNullOrEmpty()) opcionesBase else state.opcionesRutasItinerario
            )
        }
    }

    /**
     * 🎯 Monitoreo en vivo de HOY para Admin (independiente del visor de cobertura `CLIENTES | 🔍`):
     * - `null` -> "Todas las Rutas" (cierra hoja de ruta y regresa a vista general, respetando `filtroRuta` de cobertura)
     * - `unidad` (ej. Ruta 1, Ruta 2, Ruta 1 Espejo) -> aísla ventas hoy, metas IA, historial local y carga
     *   automáticamente el itinerario real de hoy de esa unidad.
     */
    fun seleccionarUnidadAdmin(unidad: UnidadMapaAdmin?) {
        jobSeleccionUnidad?.cancel()
        _metasClientesIaMapa.value = emptyMap()

        if (unidad == null) {
            _uiState.update {
                it.copy(
                    unidadMonitoreoActiva = null,
                    selectedCliente = null,
                    vendedorSeleccionadoRuta = null,
                    seguirVendedor = null,
                    soloPendientesEnMapa = false
                )
            }
            limpiarHojaRuta()
            cargarClientes(triggerCenter = false)
            return
        }

        _uiState.update {
            it.copy(
                unidadMonitoreoActiva = unidad,
                selectedCliente = null,
                vendedorSeleccionadoRuta = null,
                seguirVendedor = null,
                soloPendientesEnMapa = false,
                sinRutaParaHoy = false
            )
        }
        cargarClientes(triggerCenter = false)
        cargarHojaRutaUnidadAdminHoy(unidad)
    }

    private fun cargarHojaRutaUnidadAdminHoy(unidad: UnidadMapaAdmin) {
        jobSeleccionUnidad?.cancel()
        jobSeleccionUnidad = viewModelScope.launch {
            val ahoraMs = com.gruposanangel.delivery.utilidades.TimeManager.getHoraReal()
                .takeIf { it > 1704067200000L } ?: System.currentTimeMillis()
            val diaCal = _uiState.value.diaHoy
            val cicloCal = _uiState.value.cicloHoy.ifBlank { "A" }

            // 1) Respetar override manual de hoy del vendedor/supervisor (ej. Supervisor apoyando Ruta 2 hoy)
            val overrideHoy = if (unidad.vendedorUid.isNotBlank()) {
                try {
                    com.gruposanangel.delivery.data.ItinerarioDiaOverrideManager.obtenerOverrideParaFecha(
                        context = null,
                        uid = unidad.vendedorUid,
                        fechaMs = ahoraMs
                    )
                } catch (_: Exception) {
                    null
                }
            } else null

            if (overrideHoy != null) {
                val rutaOv = overrideHoy.rutaEspejoId.takeIf { it.isNotBlank() } ?: overrideHoy.rutaNombre
                cargarHojaRuta(
                    ruta = rutaOv,
                    dia = overrideHoy.dia,
                    ciclo = overrideHoy.ciclo,
                    esAutomatico = true,
                    unidadMonitor = unidad,
                    esOverrideUnidad = true
                )
                return@launch
            }

            if (diaCal == "Dom") {
                limpiarHojaRuta()
                val rutaBaseDom = unidad.rutaEspejoNombre.ifBlank { unidad.nombre }
                _uiState.update { it.copy(sinRutaParaHoy = true, markersVisible = true, filtroRuta = rutaBaseDom) }
                cargarClientes(triggerCenter = true)
                return@launch
            }

            // 2) Respetar plan semanal personalizado desde Metas Inteligentes (si existe para este vendedor/ruta)
            val planSem = try {
                resolverPlanSemanalUsuario(
                    fechaMs = ahoraMs,
                    userId = unidad.vendedorUid.takeIf { it.isNotBlank() },
                    rutasPropias = listOf(unidad.nombre, unidad.id).filter { it.isNotBlank() }
                )?.takeIf { it.tieneAjusteSemanal }
            } catch (_: Exception) {
                null
            }

            val rutaEfectiva = planSem?.rutaItinerarioNombre?.takeIf { it.isNotBlank() }
                ?: unidad.rutaEspejoNombre.takeIf { it.isNotBlank() }
                ?: unidad.rutaEspejoId.takeIf { it.isNotBlank() }
                ?: unidad.nombre
            val cicloEfectivo = planSem?.cicloEfectivo?.takeIf { it.isNotBlank() } ?: cicloCal

            cargarHojaRuta(
                ruta = rutaEfectiva,
                dia = diaCal,
                ciclo = cicloEfectivo,
                esAutomatico = true,
                unidadMonitor = unidad,
                esOverrideUnidad = false
            )
        }
    }

    /**
     * 📋 Cuando Admin consulta manualmente una ruta + día + ciclo desde el diálogo de Hoja de Ruta:
     * sincroniza también `unidadMonitoreoActiva` para aislar ventas, metas IA e historial de esa unidad.
     */
    fun cargarHojaRutaAdmin(rutaOpcion: RutaOpcionItinerario, dia: String, ciclo: String) {
        jobSeleccionUnidad?.cancel()
        _metasClientesIaMapa.value = emptyMap()
        val unidadMatch = _uiState.value.unidadesMonitoreo.firstOrNull { u ->
            u.id.equals(rutaOpcion.id, ignoreCase = true) ||
                normalizarClaveRuta(u.nombre) == normalizarClaveRuta(rutaOpcion.nombre)
        }
        _uiState.update {
            it.copy(
                unidadMonitoreoActiva = unidadMatch,
                selectedCliente = null,
                vendedorSeleccionadoRuta = null,
                seguirVendedor = null
            )
        }
        cargarClientes(triggerCenter = false)
        val rutaItin = rutaOpcion.rutaEspejoId.takeIf { it.isNotBlank() } ?: rutaOpcion.nombre
        cargarHojaRuta(
            ruta = rutaItin,
            dia = dia,
            ciclo = ciclo,
            esAutomatico = false,
            unidadMonitor = unidadMatch,
            esOverrideUnidad = true
        )
    }

    /**
     * 🔍 Filtro de cobertura física (tiendas fuera de itinerario: Todas, Ruta 1, Ruta 2...).
     * Convive de forma independiente con el monitoreo en vivo de hoy (`unidadMonitoreoActiva`).
     */
    fun actualizarFiltroRuta(ruta: String) {
        _uiState.update { it.copy(filtroRuta = ruta, clientes = emptyList(), markersVisible = true) }
        cargarClientes(triggerCenter = true)
    }

    private fun escucharUbicacionesVendedores(uid: String, puesto: String, miRuta: String?) {
        liveTrackingQuery?.let { q -> liveTrackingListener?.let { l -> q.removeEventListener(l) } }

        val p = puesto.trim().uppercase()
        val esAdmin = p == "CEO" || p.contains("GERENTE") || p.contains("SUPERVISOR") || p.contains("ADMIN") || p.contains("DIRECCION")
        val query = if (esAdmin) rtdb.child("vendedores_en_vivo") else rtdb.child("vendedores_en_vivo").child(uid)
        liveTrackingQuery = query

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
                            if (vUid.isNullOrBlank()) return@forEach
                            val userDoc = todosLosUsuarios[vUid]
                            val liveDoc = liveMap[vUid]
                            val rRefRaw = userDoc?.get("rutaAsignada")
                            val rRefId = when (rRefRaw) {
                                is com.google.firebase.firestore.DocumentReference -> rRefRaw.id
                                is String -> rRefRaw.split("/").last()
                                else -> null
                            }
                            
                            if (rRefId != null) {
                                val displayNom = userDoc?.getString("ultimaRutaNombre")?.trim()?.takeIf { it.isNotEmpty() }
                                    ?: mapaRutaIdANombre[rRefId]
                                    ?: rRefId
                                val infoVendedor = mapearVendedor(rRefId, liveDoc, vUid, displayNom)
                                val existente = rutasAgrupadas[rRefId]
                                if (existente == null || (infoVendedor.status == "ONLINE" && existente.status != "ONLINE")) {
                                    rutasAgrupadas[rRefId] = infoVendedor
                                }
                            }
                        }
                        val listaFinal = rutasAgrupadas.values.toList().sortedBy { it.nombreRutaDisplay.ifBlank { it.ruta } }
                        _uiState.update { it.copy(vendedores = listaFinal) }
                    } catch (e: Exception) { }
                }
            }
            override fun onCancelled(error: DatabaseError) { }
        }
        query.addValueEventListener(liveTrackingListener!!)
    }

    private fun mapearVendedor(
        nombreRuta: String,
        doc: DataSnapshot?,
        vendedorUid: String = "",
        nombreRutaDisplay: String = ""
    ): VendedorUbicacion {
        val display = nombreRutaDisplay.ifBlank { nombreRuta }
        return if (doc != null && doc.exists()) {
            val lat = doc.child("latitude").getValue(Double::class.java) ?: 0.0
            val lng = doc.child("longitude").getValue(Double::class.java) ?: 0.0
            val acc = doc.child("accuracy").getValue(Double::class.java)?.toFloat() ?: 10f
            val speed = doc.child("speed").getValue(Double::class.java) ?: 0.0
            val bearing = doc.child("bearing").getValue(Float::class.java) ?: 0f
            val battery = doc.child("battery").getValue(Int::class.java) ?: 0
            val status = doc.child("status").getValue(String::class.java) ?: "ONLINE"
            val tsLong = doc.child("timestamp").getValue(Long::class.java) ?: System.currentTimeMillis()
            
            VendedorUbicacion(
                ruta = nombreRuta,
                lat = lat,
                lng = lng,
                accuracy = acc,
                speed = speed,
                battery = battery,
                status = status,
                timestamp = com.google.firebase.Timestamp(java.util.Date(tsLong)),
                bearing = bearing,
                vendedorUid = vendedorUid,
                nombreRutaDisplay = display
            )
        } else {
            VendedorUbicacion(
                ruta = nombreRuta,
                lat = 0.0,
                lng = 0.0,
                accuracy = 0f,
                speed = 0.0,
                battery = 0,
                status = "OFFLINE",
                timestamp = com.google.firebase.Timestamp.now(),
                bearing = 0f,
                vendedorUid = vendedorUid,
                nombreRutaDisplay = display
            )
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
        jobClientes?.cancel()
        _uiState.update { it.copy(isLoading = true) }
        val stateSnap = _uiState.value
        val esAdmin = esPuestoAdmin(stateSnap.puestoTrabajo)
        val puedeFiltrarTodas = esAdmin || stateSnap.esDirectivoEnModoRuta
        val miRuta = stateSnap.miRuta?.trim()
        val miRutaNombre = stateSnap.miRutaNombre?.trim()
        val rutaEspejo = stateSnap.rutaEspejo?.trim()
        val filtroRuta = stateSnap.filtroRuta
        val unidadActiva = if (esAdmin) stateSnap.unidadMonitoreoActiva else null
        val filtroRutaEspejo = mapaRutaAEspejo[filtroRuta]?.trim()
        val filtroRutaId = mapaRutaNombreAId[filtroRuta]?.trim()
        val clavesFiltroCobertura: Set<String> = listOfNotNull(filtroRuta, filtroRutaId, filtroRutaEspejo)
            .map { normalizarClaveRuta(it) }
            .filter { it.isNotEmpty() }
            .toSet()

        jobClientes = viewModelScope.launch(Dispatchers.IO) {
            try {
                combine(
                    repositoryCliente?.obtenerClientesLocal() ?: flowOf(emptyList()),
                    _uiState.map { it.clientesVisitadosHoy.keys }.distinctUntilChanged(),
                    _uiState.map { it.markersVisible }.distinctUntilChanged()
                ) { entidades, visitadosHoyIds, visible ->
                    val filtrados = entidades.filter { ent ->
                        val cumpleActivo = ent.activo

                        val cRuta = ent.rutaId?.trim() ?: ""
                        val cRutaNorm = normalizarClaveRuta(cRuta)
                        val cumpleFiltroRuta = if (puedeFiltrarTodas) {
                            filtroRuta == "Todas las Rutas" ||
                                (cRutaNorm.isNotEmpty() && cRutaNorm in clavesFiltroCobertura)
                        } else {
                            val sinRestriccion = miRuta.isNullOrEmpty() && miRutaNombre.isNullOrEmpty() && rutaEspejo.isNullOrEmpty()
                            sinRestriccion ||
                                (!rutaEspejo.isNullOrEmpty() && cRuta.equals(rutaEspejo, ignoreCase = true)) ||
                                (!miRutaNombre.isNullOrEmpty() && cRuta.equals(miRutaNombre, ignoreCase = true)) ||
                                (!miRuta.isNullOrEmpty() && cRuta.equals(miRuta, ignoreCase = true))
                        }

                        // Lógica de Visibilidad Híbrida:
                        // - Si hay unidad monitoreada (o es vendedor): mostrar también sus visitas de hoy (incluso extras).
                        // - Si es Admin sin unidad monitoreada ("VER RUTA HOY" inactivo): modo cobertura pura (solo tiendas del filtro).
                        val tieneVentaHoy = visitadosHoyIds.contains(ent.id) && (!esAdmin || unidadActiva != null)

                        val visiblePorFiltro = visible && cumpleFiltroRuta

                        cumpleActivo && (tieneVentaHoy || visiblePorFiltro)
                    }
                    filtrados to entidades.filter { it.activo }
                }.collect { (filtrados, todosActivos) ->
                    val lista = filtrados.map { ent ->
                        Cliente(ent.id, ent.nombreNegocio, ent.ubicacionLat, ent.ubicacionLngCompat(), ent.valorCliente, ent.nombreDueno, ent.telefono, ent.fotografiaUrl)
                    }
                    val buscador = todosActivos.map { ent ->
                        Cliente(ent.id, ent.nombreNegocio, ent.ubicacionLat, ent.ubicacionLngCompat(), ent.valorCliente, ent.nombreDueno, ent.telefono, ent.fotografiaUrl)
                    }.sortedBy { it.nombreNegocio.lowercase() }
                    _uiState.update { it.copy(clientes = lista, todosClientesBuscador = buscador, isLoading = false) }
                    if (triggerCenter && lista.isNotEmpty()) _cameraEvents.emit(CameraEvent.CenterOnAll)
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    _uiState.update { it.copy(isLoading = false, error = e.message) }
                }
            }
        }
    }

    private fun com.gruposanangel.delivery.data.ClienteEntity.ubicacionLngCompat(): Double = this.ubicacionLon

    fun toggleSoloPendientesEnMapa() {
        _uiState.update { it.copy(soloPendientesEnMapa = !it.soloPendientesEnMapa) }
    }

    fun centrarEnItinerario() {
        viewModelScope.launch {
            _cameraEvents.emit(CameraEvent.CenterOnItinerary)
        }
    }

    fun enfocarCliente(cliente: Cliente) {
        _uiState.update { it.copy(selectedCliente = cliente, vendedorSeleccionadoRuta = null) }
        viewModelScope.launch {
            _cameraEvents.emit(CameraEvent.FocusCliente(cliente))
        }
    }

    fun irAlSiguientePendiente(miUbi: LatLng?): Cliente? {
        val state = _uiState.value
        val pendientes = state.clientesRuta.filter { !state.clientesVisitadosHoy.containsKey(it.id) }
        if (pendientes.isEmpty()) return null
        val elegido = if (miUbi != null) {
            pendientes.minByOrNull { c ->
                if (c.ubicacionLat == 0.0 && c.ubicacionLng == 0.0) Double.MAX_VALUE
                else {
                    val res = FloatArray(1)
                    android.location.Location.distanceBetween(miUbi.latitude, miUbi.longitude, c.ubicacionLat, c.ubicacionLng, res)
                    res[0].toDouble()
                }
            }
        } else {
            pendientes.minByOrNull { if (it.ordenVisita > 0) it.ordenVisita else Int.MAX_VALUE }
        } ?: pendientes.first()
        enfocarCliente(elegido)
        return elegido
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

    private fun resolverFechaMetaHoja(dia: String, ciclo: String): Long {
        val ahoraMs = com.gruposanangel.delivery.utilidades.TimeManager.getHoraReal()
            .takeIf { it > 1704067200000L } ?: System.currentTimeMillis()
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = ahoraMs }
        val targetDow = when (dia.trim()) {
            "Lun" -> java.util.Calendar.MONDAY
            "Mar" -> java.util.Calendar.TUESDAY
            "Mie" -> java.util.Calendar.WEDNESDAY
            "Jue" -> java.util.Calendar.THURSDAY
            "Vie" -> java.util.Calendar.FRIDAY
            "Sab" -> java.util.Calendar.SATURDAY
            else -> return ahoraMs
        }
        val dowActual = cal.get(java.util.Calendar.DAY_OF_WEEK)
        val offsetLunes = if (dowActual == java.util.Calendar.SUNDAY) -6 else java.util.Calendar.MONDAY - dowActual
        cal.add(java.util.Calendar.DAY_OF_YEAR, offsetLunes)
        val cicloCal = _uiState.value.cicloHoy.ifBlank { "A" }
        if (ciclo.isNotBlank() && !ciclo.equals(cicloCal, ignoreCase = true)) {
            cal.add(java.util.Calendar.DAY_OF_YEAR, 7)
        }
        val offsetTarget = when (targetDow) {
            java.util.Calendar.MONDAY -> 0
            java.util.Calendar.TUESDAY -> 1
            java.util.Calendar.WEDNESDAY -> 2
            java.util.Calendar.THURSDAY -> 3
            java.util.Calendar.FRIDAY -> 4
            java.util.Calendar.SATURDAY -> 5
            else -> 0
        }
        cal.add(java.util.Calendar.DAY_OF_YEAR, offsetTarget)
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun calcularMetaRuta(
        ids: Set<String>,
        ruta: String,
        dia: String,
        ciclo: String,
        esOverrideOSeleccionManual: Boolean,
        unidadMonitor: UnidadMapaAdmin? = null
    ) {
        val stateNow = _uiState.value
        val unidadEf = unidadMonitor ?: if (esPuestoAdmin(stateNow.puestoTrabajo)) stateNow.unidadMonitoreoActiva else null
        ultimaMetaReq = UltimaMetaRutaReq(ids, ruta, dia, ciclo, esOverrideOSeleccionManual, unidadEf)
        jobMetaRuta?.cancel()
        if (ids.isEmpty()) {
            _metasClientesIaMapa.value = emptyMap()
            _uiState.update { it.copy(metaRuta = 0.0, esMetaInteligente = false) }
            return
        }

        jobMetaRuta = viewModelScope.launch(Dispatchers.IO) {
            try {
                // 1️⃣ Primero: Meta Inteligente real desde metas_proyectadas/{lunesIso} (100% offline-first)
                val state = _uiState.value
                val uidActual = FirebaseAuth.getInstance().currentUser?.uid
                val rIdMapa = mapaRutaNombreAId[ruta]
                val esAdminMonitor = esPuestoAdmin(state.puestoTrabajo) && unidadEf != null

                val uidConsulta = if (esAdminMonitor) {
                    unidadEf.vendedorUid.takeIf { it.isNotBlank() }
                } else {
                    uidActual
                }
                val nombreConsulta = if (esAdminMonitor) {
                    unidadEf.vendedorNombre.takeIf { it.isNotBlank() }
                } else {
                    usuarioNombreActual
                }
                val rutasPropias = if (esAdminMonitor) {
                    listOf(unidadEf.nombre, unidadEf.id).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                } else {
                    val propias = listOfNotNull(state.miRutaNombre, state.miRuta)
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                    propias.ifEmpty {
                        listOfNotNull(rIdMapa, ruta).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                    }
                }
                val almsPropios = if (esAdminMonitor) {
                    listOf(unidadEf.almacenNombre, unidadEf.almacenId)
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                } else {
                    listOfNotNull(usuarioAlmacenActual)
                }
                val rutaOverrideReq = if (esOverrideOSeleccionManual) {
                    listOfNotNull(rIdMapa, ruta).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                } else {
                    emptyList()
                }
                val priorizarRuta = if (esAdminMonitor) {
                    unidadEf.vendedorUid.isBlank()
                } else {
                    usuarioEnCoberturaActual
                }

                val ahoraMs = com.gruposanangel.delivery.utilidades.TimeManager.getHoraReal()
                    .takeIf { it > 1704067200000L } ?: System.currentTimeMillis()
                val fechaMetaMs = if (esOverrideOSeleccionManual) {
                    resolverFechaMetaHoja(dia, ciclo)
                } else {
                    ahoraMs
                }

                fun calcularFechaDiaMapa(baseMs: Long, diaNom: String, offsetSemanas: Int): Long {
                    val cal = java.util.Calendar.getInstance().apply {
                        timeInMillis = baseMs
                        set(java.util.Calendar.HOUR_OF_DAY, 0)
                        set(java.util.Calendar.MINUTE, 0)
                        set(java.util.Calendar.SECOND, 0)
                        set(java.util.Calendar.MILLISECOND, 0)
                    }
                    val dowActual = cal.get(java.util.Calendar.DAY_OF_WEEK)
                    val offsetLunes = if (dowActual == java.util.Calendar.SUNDAY) -6 else java.util.Calendar.MONDAY - dowActual
                    cal.add(java.util.Calendar.DAY_OF_YEAR, offsetLunes + (offsetSemanas * 7))
                    val offsetTarget = when (diaNom.trim()) {
                        "Lun" -> 0
                        "Mar" -> 1
                        "Mie" -> 2
                        "Jue" -> 3
                        "Vie" -> 4
                        "Sab" -> 5
                        else -> return baseMs
                    }
                    cal.add(java.util.Calendar.DAY_OF_YEAR, offsetTarget)
                    return cal.timeInMillis
                }

                // ⚡ Pre-carga inmediata desde caché RAM para metas individuales por cliente
                obtenerMetasDetalleClientesDiaDesdeCache(
                    fechaMs = fechaMetaMs,
                    userId = uidConsulta,
                    rutasPropias = rutasPropias,
                    almacenesPropios = almsPropios,
                    nombreVendedor = nombreConsulta,
                    priorizarRutaSobreUsuario = priorizarRuta,
                    rutaItinerarioRequerida = rutaOverrideReq
                )?.let { metasRam ->
                    _metasClientesIaMapa.value = metasRam
                }

                val planSemActual = try {
                    resolverPlanSemanalUsuario(
                        fechaMs = ahoraMs,
                        userId = uidConsulta,
                        rutasPropias = rutasPropias
                    )
                } catch (_: Exception) { null }
                val cicloActualEf = planSemActual?.cicloEfectivo?.takeIf { it.isNotBlank() }
                    ?: state.cicloHoy.ifBlank { "A" }
                val offsetPrimario = if (esOverrideOSeleccionManual && ciclo.isNotBlank() && !ciclo.equals(cicloActualEf, ignoreCase = true)) 1 else 0
                val offsetAlterno = if (offsetPrimario == 0) 1 else 0

                val fechaPrimaria = if (!esOverrideOSeleccionManual) {
                    ahoraMs
                } else {
                    calcularFechaDiaMapa(ahoraMs, dia, offsetPrimario)
                }
                val fechaAlterna = calcularFechaDiaMapa(ahoraMs, dia, offsetAlterno)

                var fechaGanadora = fechaPrimaria
                var resMetaIA = try {
                    resolverMetaInteligenteSemanaYDia(
                        fechaMs = fechaPrimaria,
                        userId = uidConsulta,
                        rutasPropias = rutasPropias,
                        almacenesPropios = almsPropios,
                        nombreVendedor = nombreConsulta,
                        forzarFresco = false,
                        priorizarRutaSobreUsuario = priorizarRuta,
                        rutaItinerarioRequerida = rutaOverrideReq
                    )
                } catch (_: Exception) {
                    null
                }

                if (resMetaIA == null || !resMetaIA.esMetaInteligente || resMetaIA.metaDia <= 0.0) {
                    val planSemAlt = try {
                        resolverPlanSemanalUsuario(
                            fechaMs = fechaAlterna,
                            userId = uidConsulta,
                            rutasPropias = rutasPropias
                        )
                    } catch (_: Exception) { null }
                    val cicloAltOk = ciclo.isBlank() ||
                        planSemAlt == null ||
                        planSemAlt.cicloEfectivo.equals(ciclo, ignoreCase = true)
                    if (cicloAltOk) {
                        val resAlt = try {
                            resolverMetaInteligenteSemanaYDia(
                                fechaMs = fechaAlterna,
                                userId = uidConsulta,
                                rutasPropias = rutasPropias,
                                almacenesPropios = almsPropios,
                                nombreVendedor = nombreConsulta,
                                forzarFresco = false,
                                priorizarRutaSobreUsuario = priorizarRuta,
                                rutaItinerarioRequerida = rutaOverrideReq
                            )
                        } catch (_: Exception) { null }
                        if (resAlt != null && resAlt.esMetaInteligente && resAlt.metaDia > 0.0) {
                            resMetaIA = resAlt
                            fechaGanadora = fechaAlterna
                        }
                    }
                }

                val detClientesIA = if (resMetaIA != null && resMetaIA.esMetaInteligente && resMetaIA.metaDia > 0.0) {
                    try {
                        obtenerMetasDetalleClientesDia(
                            fechaMs = fechaGanadora,
                            userId = uidConsulta,
                            rutasPropias = rutasPropias,
                            almacenesPropios = almsPropios,
                            nombreVendedor = nombreConsulta,
                            priorizarRutaSobreUsuario = priorizarRuta,
                            rutaItinerarioRequerida = rutaOverrideReq
                        )
                    } catch (_: Exception) {
                        emptyMap()
                    }
                } else emptyMap()

                if (resMetaIA != null && resMetaIA.esMetaInteligente && resMetaIA.metaDia > 0.0) {
                    _metasClientesIaMapa.value = detClientesIA
                    _uiState.update { s ->
                        s.copy(
                            metaRuta = resMetaIA.metaDia,
                            esMetaInteligente = true
                        )
                    }
                    return@launch
                }

                // 2️⃣ Fallback histórico (solo si no existe proyección para esa semana/ruta)
                val inicio = System.currentTimeMillis() - (90L * 24 * 60 * 60 * 1000)
                val fin = System.currentTimeMillis() + 86400000L
                val todasVentasRaw = repositoryVenta?.obtenerVentasPorPeriodo("", inicio, fin) ?: emptyList()
                val todasVentas = if (esAdminMonitor) {
                    val u = unidadEf!!
                    if (u.esEspejo) {
                        todasVentasRaw.filter { v -> ventaPerteneceAUnidad(v, u, state.unidadesMonitoreo) }
                    } else {
                        todasVentasRaw.filter { v ->
                            val d = asignarVentaAUnidad(v, state.unidadesMonitoreo)
                            d == null || !d.esEspejo
                        }
                    }
                } else todasVentasRaw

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

                _metasClientesIaMapa.value = emptyMap()
                _uiState.update { it.copy(metaRuta = totalMeta, esMetaInteligente = false) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("MapaVM", "Error calculando meta ruta", e)
            }
        }
    }

    fun cargarHojaRuta(
        ruta: String,
        dia: String,
        ciclo: String,
        esAutomatico: Boolean = false,
        unidadMonitor: UnidadMapaAdmin? = null,
        esOverrideUnidad: Boolean = false
    ) {
        jobHojaRuta?.cancel()
        _uiState.update { it.copy(
            isLoading = true, 
            sinRutaParaHoy = false,
            // 🎯 Si es Admin monitoreando una unidad o carga automática, respetamos `markersVisible` para que ambos modos convivan
            markersVisible = if (esAutomatico || unidadMonitor != null) it.markersVisible else false 
        ) }
        
        jobHojaRuta = viewModelScope.launch {
            try {
                // Resolver si la ruta seleccionada es una ruta espejo (priorizando su rutaClientesId)
                val rutaEspejoSel = mapaRutaAEspejo[ruta]?.trim()?.takeIf { it.isNotEmpty() }
                val candidatas = buildList {
                    if (rutaEspejoSel != null) add(rutaEspejoSel)
                    add(ruta)
                    if (unidadMonitor != null && !esOverrideUnidad) {
                        addAll(unidadMonitor.rutasItinerarioCandidatas())
                    }
                    if (esAutomatico && unidadMonitor == null) {
                        _uiState.value.rutaEspejo?.let { add(it) }
                        _uiState.value.miRutaNombre?.let { add(it) }
                        _uiState.value.miRuta?.let { add(it) }
                    }
                }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

                val itinerario = repositoryRuta?.obtenerItinerarioParaDia(candidatas, dia, ciclo)
                if (itinerario != null && itinerario.clientesOrdenados.isNotEmpty()) {
                    val ordenPorId = itinerario.clientesOrdenados
                        .filter { it.clienteId.isNotBlank() }
                        .sortedBy { it.ordenVisita }
                        .distinctBy { it.clienteId }
                        .mapIndexed { idx, item -> item.clienteId to (if (item.ordenVisita > 0) item.ordenVisita else idx + 1) }
                        .toMap()
                    val idsEnHoja = ordenPorId.keys

                    // 🎯 Calcular Meta Inteligente de la ruta/día/ciclo (fallback histórico si no hay proyección)
                    val esOverrideOSeleccion = !esAutomatico || esOverrideUnidad || _uiState.value.esItinerarioPersonalizado
                    calcularMetaRuta(idsEnHoja, ruta, dia, ciclo, esOverrideOSeleccion, unidadMonitor)

                    // 🔄 Observación REACTIVA de Room: si los clientes terminan de sincronizar después, aparecen solos
                    var yaCentro = false
                    combine(
                        repositoryCliente?.obtenerClientesLocal() ?: flowOf(emptyList()),
                        _uiState.map { it.clientesVisitadosHoy.keys }.distinctUntilChanged()
                    ) { todosLosClientes, visitadosHoyIds ->
                        todosLosClientes
                            .filter { idsEnHoja.contains(it.id) && (it.activo || visitadosHoyIds.contains(it.id)) }
                            .sortedBy { ordenPorId[it.id] ?: Int.MAX_VALUE }
                            .map { ent ->
                                Cliente(
                                    id = ent.id,
                                    nombreNegocio = ent.nombreNegocio,
                                    ubicacionLat = ent.ubicacionLat,
                                    ubicacionLng = ent.ubicacionLon,
                                    valor = ent.valorCliente,
                                    nombreDueno = ent.nombreDueno,
                                    telefono = ent.telefono,
                                    fotoUrl = ent.fotografiaUrl,
                                    ordenVisita = ordenPorId[ent.id] ?: 0
                                )
                            }
                    }.collect { clientesEnHoja ->
                        _uiState.update { it.copy(
                            itinerarioActivo = itinerario,
                            modoHojaRuta = true,
                            clientesRuta = clientesEnHoja,
                            isLoading = false
                        ) }
                        if (!yaCentro && clientesEnHoja.isNotEmpty()) {
                            yaCentro = true
                            kotlinx.coroutines.delay(300)
                            _cameraEvents.emit(CameraEvent.CenterOnItinerary)
                        }
                    }
                } else {
                    _uiState.update { it.copy(
                        isLoading = false, 
                        sinRutaParaHoy = esAutomatico,
                        modoHojaRuta = false,
                        itinerarioActivo = null,
                        clientesRuta = emptyList(),
                        metaRuta = 0.0,
                        esMetaInteligente = false,
                        error = if (!esAutomatico) "⚠️ La ruta solicitada no tiene clientes asignados o no existe" else null
                    ) }
                    if (esAutomatico && unidadMonitor != null) {
                        _uiState.update { it.copy(markersVisible = true) }
                        cargarClientes(triggerCenter = true)
                    }
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    _uiState.update { it.copy(isLoading = false, error = "Error al cargar ruta: ${e.message}") }
                }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun limpiarHojaRuta() {
        jobHojaRuta?.cancel()
        jobMetaRuta?.cancel()
        ultimaMetaReq = null
        _metasClientesIaMapa.value = emptyMap()
        _uiState.update { it.copy(
            itinerarioActivo = null, 
            modoHojaRuta = false, 
            clientesRuta = emptyList(),
            metaRuta = 0.0,
            esMetaInteligente = false
            // 🛡️ Ya no forzamos markersVisible, el mapa respetará el estado previo del botón "CLIENTES"
        ) }
    }

    override fun onCleared() {
        super.onCleared()
        jobClientes?.cancel()
        jobVentas?.cancel()
        jobHojaRuta?.cancel()
        jobMetaRuta?.cancel()
        jobUnidadesAdmin?.cancel()
        jobSeleccionUnidad?.cancel()
        liveTrackingListener?.let { l -> liveTrackingQuery?.removeEventListener(l) }
        // 🛡️ No detener repositoryCliente aquí: es instancia compartida controlada por MainActivity
    }
}

class MapaViewModelFactory(
    private val repositoryCliente: RepositoryCliente,
    private val repositoryRuta: RepositoryRuta,
    private val repositoryVenta: com.gruposanangel.delivery.VentaRepository,
    private val repositoryUsuario: com.gruposanangel.delivery.RepositoryUsuario? = null
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return MapaViewModel(repositoryCliente, repositoryRuta, repositoryVenta, repositoryUsuario) as T
    }
}
