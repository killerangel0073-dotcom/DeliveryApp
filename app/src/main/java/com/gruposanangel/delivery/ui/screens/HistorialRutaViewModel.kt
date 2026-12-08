package com.gruposanangel.delivery.ui.screens

import android.location.Location
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.google.android.gms.maps.model.LatLng
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.gruposanangel.delivery.Itinerario
import com.gruposanangel.delivery.data.ClienteEntity
import com.gruposanangel.delivery.data.RepositoryRuta
import com.gruposanangel.delivery.data.RutaEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

enum class NivelRiesgoVenta {
    VERIFICADA,
    REVISAR,
    POSIBLE_FANTASMA
}

enum class CapaMapa(val etiqueta: String) {
    TODO("Todo"),
    VENTAS("Ventas"),
    FANTASMAS("Alertas"),
    CONDUCCION("Conducción"),
    PARADAS("Paradas"),
    OMITIDOS("Omitidos"),
    EXTRAS("Extras")
}

enum class FiltroAuditoriaVentas(val etiqueta: String) {
    TODAS("Todas"),
    SOSPECHOSAS("Sospechosas"),
    FUERA_RANGO("Fuera rango"),
    FUERA_ITINERARIO("Extras"),
    SIN_VENTA("Sin venta"),
    OMITIDOS("Omitidos")
}

enum class TipoEventoCronologia {
    INICIO_JORNADA,
    VENTA,
    VISITA_SIN_VENTA,
    VISITA_SOLO_PASO,
    PARADA_OCIOSA,
    EXCESO_VELOCIDAD,
    FRENON_BRUSCO,
    ACELERON_BRUSCO,
    BACHE_O_TOPE,
    GPS_SIMULADO,
    FIN_JORNADA
}

data class VentaMarker(
    val id: String,
    val clienteId: String = "",
    val clienteNombre: String,
    val total: Double,
    val latLng: LatLng,
    val tiendaLatLng: LatLng? = null,
    val fotoUrl: String?,
    val fotoEvidenciaUrl: String? = null,
    val fueraDeRango: Boolean,
    val sinGpsVenta: Boolean = false,
    val distanciaMetros: Float = -1f,
    val precisionGpsMetros: Float = -1f,
    val permanenciaSeg: Long = 0L,
    val horaLlegadaMs: Long = 0L,
    val fechaMs: Long = 0L,
    val origenValidacion: String = "NO_VERIFICADO",
    val alertaMockGps: Boolean = false,
    val alertaTiempo: Boolean = false,
    val estado: String = "pagada",
    val motivoVisita: String? = null,
    val velocidadAlCobrarKmh: Double = 0.0,
    val scoreRiesgo: Int = 0,
    val nivelRiesgo: NivelRiesgoVenta = NivelRiesgoVenta.VERIFICADA,
    val razonesRiesgo: List<String> = emptyList(),
    val fueraDeItinerario: Boolean = false,
    val clienteRutaId: String? = null,
    val clienteItinerarios: List<String> = emptyList(),
    val esDeOtraRuta: Boolean = false
)

data class VisitaAuditMarker(
    val id: String,
    val clienteId: String = "",
    val clienteNombre: String,
    val latLng: LatLng,
    val horaLlegadaMs: Long = 0L,
    val horaSalidaMs: Long = 0L,
    val tiempoPermanenciaSeg: Long,
    val distanciaMinimaMetros: Float,
    val estado: String,
    val tipoValidacion: String,
    val ventaIdAsociada: String? = null,
    val alertaMockGps: Boolean,
    val fueraDeItinerario: Boolean = false,
    val clienteRutaId: String? = null,
    val clienteItinerarios: List<String> = emptyList(),
    val esDeOtraRuta: Boolean = false
)

data class ClienteOmitidoMarker(
    val clienteId: String,
    val nombreNegocio: String,
    val nombreDueno: String,
    val ordenVisita: Int,
    val latLng: LatLng,
    val fotoUrl: String? = null
)

data class ParadaDetectada(
    val id: String,
    val latLng: LatLng,
    val inicioMs: Long,
    val finMs: Long,
    val duracionMin: Int,
    val esProductiva: Boolean,
    val clienteCercanoNombre: String? = null,
    val distanciaClienteMetros: Float? = null
)

data class EventoCronologia(
    val id: String,
    val tipo: TipoEventoCronologia,
    val titulo: String,
    val subtitulo: String,
    val detalleExtra: String? = null,
    val timestampMs: Long,
    val latLng: LatLng? = null,
    val colorHex: Long,
    val ventaId: String? = null,
    val nivelRiesgo: NivelRiesgoVenta? = null
)

data class PuntoHistorial(
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    val vel: Double = 0.0,
    val bat: Int = 0,
    val ts: Timestamp = Timestamp.now(),
    val acc: Float = 0f,
    val st: String = "",
    val isMock: Boolean = false
)

data class Incidencia(
    val tipo: String,
    val latLng: LatLng,
    val descripcion: String,
    val timestamp: Long
)

data class PolylineSegment(
    val points: List<LatLng>,
    val color: Long
)

data class ResumenConduccion(
    val scoreManejo: Int = 100,
    val limiteVelocidadKmh: Double = 70.0,
    val excesosCount: Int = 0,
    val frenonesCount: Int = 0,
    val aceleronesCount: Int = 0,
    val bachesTopesCount: Int = 0,
    val paradasOciosasCount: Int = 0,
    val paradasProductivasCount: Int = 0,
    val mockGpsCount: Int = 0,
    val tiempoMovimientoMin: Long = 0,
    val tiempoDetenidoMin: Long = 0,
    val bateriaInicio: Int = -1,
    val bateriaFin: Int = -1
)

data class ResumenComercial(
    val ventaTotalDinero: Double = 0.0,
    val ticketsCount: Int = 0,
    val ticketPromedio: Double = 0.0,
    val canceladasCount: Int = 0,
    val visitasSinVentaCount: Int = 0,
    val verificadasCount: Int = 0,
    val revisarCount: Int = 0,
    val fantasmasCount: Int = 0,
    val itinerarioDiaNombre: String = "",
    val programadosItinerarioCount: Int = 0,
    val atendidosItinerarioCount: Int = 0,
    val atendidosConVentaItinerarioCount: Int = 0,
    val atendidosSinVentaItinerarioCount: Int = 0,
    val omitidosCount: Int = 0,
    val fueraDeItinerarioCount: Int = 0,
    val fueraDeItinerarioClientesCount: Int = 0,
    val fueraDeOtraRutaCount: Int = 0,
    val fueraDeOtroDiaCount: Int = 0,
    val ventaItinerarioDinero: Double = 0.0,
    val ventaFueraItinerarioDinero: Double = 0.0,
    val tiempoPromedioPermanenciaSeg: Long = 0
)

data class HistorialUiState(
    val isLoading: Boolean = false,
    val rutas: List<RutaEntity> = emptyList(),
    val selectedRuta: String? = null,
    val selectedDate: Date = Date(),
    val consultaIniciada: Boolean = false,
    val enTiempoReal: Boolean = false,
    val ultimaActualizacionMs: Long = 0L,
    val cameraResetToken: Long = 0L,
    val puntos: List<PuntoHistorial> = emptyList(),
    val segments: List<PolylineSegment> = emptyList(),
    val incidencias: List<Incidencia> = emptyList(),
    val paradas: List<ParadaDetectada> = emptyList(),
    val ventas: List<VentaMarker> = emptyList(),
    val visitasAuditadas: List<VisitaAuditMarker> = emptyList(),
    val clientesOmitidos: List<ClienteOmitidoMarker> = emptyList(),
    val cronologia: List<EventoCronologia> = emptyList(),
    val resumenConduccion: ResumenConduccion = ResumenConduccion(),
    val resumenComercial: ResumenComercial = ResumenComercial(),
    val selectedVenta: VentaMarker? = null,
    val capaActiva: CapaMapa = CapaMapa.TODO,
    val filtroAuditoria: FiltroAuditoriaVentas = FiltroAuditoriaVentas.TODAS,
    val focusedPoint: LatLng? = null,
    val focusRequestId: Long = 0L,
    val replayActivo: Boolean = false,
    val replayIndex: Int = 0,
    val distanciaTotalKm: Double = 0.0,
    val velocidadMaxima: Double = 0.0,
    val tiempoTotalMinutos: Long = 0,
    val error: String? = null
)

class HistorialRutaViewModel(
    private val repositoryRuta: RepositoryRuta
) : ViewModel() {

    private data class ClienteRemotoInfo(
        val latLng: LatLng?,
        val fotoUrl: String?,
        val nombreNegocio: String?,
        val rutaId: String? = null,
        val itinerarios: List<String> = emptyList()
    )

    private class LiveAuditContext(
        val sessionToken: Long,
        val rutaNombre: String,
        val fecha: Date,
        val fechaStr: String,
        val docIdsCandidatos: List<String>,
        val start: Timestamp,
        val end: Timestamp,
        val limitSpeed: Double,
        val rIdDoc: String?,
        val aId: String?,
        val aNombre: String?,
        val vId: String?,
        val todosClientesLocal: List<ClienteEntity>,
        val mapaClientesLocal: Map<String, ClienteEntity>,
        val clientesDeEstaRuta: List<ClienteEntity>,
        val itinerarioDia: Itinerario?,
        val itinerarioDiaNombre: String,
        val clavesRutaAuditadaNorm: Set<String>,
        val mapaRutasPorClave: Map<String, String>,
        val itinerariosPorCliente: Map<String, List<Itinerario>>
    ) {
        val legacyByDocId = ConcurrentHashMap<String, List<Map<String, Any>>>()
        val segmentosByKey = ConcurrentHashMap<String, List<Map<String, Any>>>()
        @Volatile var salesDocs: List<DocumentSnapshot> = emptyList()
        @Volatile var visitasDocs: List<DocumentSnapshot> = emptyList()
        val clientesRemotosCache = ConcurrentHashMap<String, ClienteRemotoInfo>()
        @Volatile var haEncuadradoCamara: Boolean = false
    }

    private val _uiState = MutableStateFlow(HistorialUiState())
    val uiState: StateFlow<HistorialUiState> = _uiState.asStateFlow()

    private val db = FirebaseFirestore.getInstance()

    private var cargaJob: Job? = null
    private var liveRecalcJob: Job? = null
    private val liveListeners = mutableListOf<ListenerRegistration>()
    private var liveSessionToken: Long = 0L
    private var liveContext: LiveAuditContext? = null
    private var pantallaActiva: Boolean = true

    private fun getDateFormat() = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun esHoy(fecha: Date = _uiState.value.selectedDate): Boolean {
        val fmt = getDateFormat()
        return fmt.format(fecha) == fmt.format(Date())
    }

    init {
        sincronizarYLeerRutas()
    }

    private fun sincronizarYLeerRutas() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                repositoryRuta.descargarRutasDesdeFirebase()
            } catch (_: Exception) { }

            repositoryRuta.obtenerRutasLocal().take(1).collect { lista ->
                _uiState.update { it.copy(rutas = lista, isLoading = false) }
            }
        }
    }

    fun seleccionarRuta(nombre: String) {
        val yaIniciada = _uiState.value.consultaIniciada
        _uiState.update {
            it.copy(
                selectedRuta = nombre,
                selectedVenta = null,
                replayActivo = false,
                replayIndex = 0
            )
        }
        if (yaIniciada) {
            cargarHistorial()
        }
    }

    fun seleccionarFecha(fecha: Date) {
        val yaIniciada = _uiState.value.consultaIniciada
        val tieneRuta = !_uiState.value.selectedRuta.isNullOrBlank()
        _uiState.update {
            it.copy(
                selectedDate = fecha,
                selectedVenta = null,
                replayActivo = false,
                replayIndex = 0
            )
        }
        if (yaIniciada && tieneRuta) {
            cargarHistorial()
        }
    }

    fun iniciarAuditoria() {
        if (_uiState.value.selectedRuta.isNullOrBlank()) return
        _uiState.update { it.copy(consultaIniciada = true) }
        cargarHistorial()
    }

    fun setPantallaActiva(activa: Boolean) {
        pantallaActiva = activa
        if (!activa) {
            removerListenersTiempoReal()
            liveRecalcJob?.cancel()
            _uiState.update { it.copy(enTiempoReal = false) }
        } else {
            val st = _uiState.value
            if (st.consultaIniciada && !st.selectedRuta.isNullOrBlank() && esHoy(st.selectedDate) && liveListeners.isEmpty()) {
                val ctx = liveContext
                if (ctx != null && ctx.sessionToken == liveSessionToken) {
                    adjuntarListenersTiempoReal(ctx, ignorarPrimerEvento = false)
                } else {
                    cargarHistorial()
                }
            }
        }
    }

    private fun removerListenersTiempoReal() {
        liveListeners.forEach {
            try { it.remove() } catch (_: Exception) { }
        }
        liveListeners.clear()
    }

    private fun detenerTiempoReal() {
        removerListenersTiempoReal()
        liveRecalcJob?.cancel()
        liveRecalcJob = null
        liveContext = null
    }

    override fun onCleared() {
        super.onCleared()
        cargaJob?.cancel()
        detenerTiempoReal()
    }

    fun seleccionarVenta(venta: VentaMarker?) {
        _uiState.update { it.copy(selectedVenta = venta) }
    }

    fun seleccionarCapa(capa: CapaMapa) {
        _uiState.update { it.copy(capaActiva = capa) }
    }

    fun seleccionarFiltroAuditoria(filtro: FiltroAuditoriaVentas) {
        _uiState.update { it.copy(filtroAuditoria = filtro) }
    }

    fun enfocarCoordenada(latLng: LatLng, ventaId: String? = null) {
        val venta = if (ventaId != null) _uiState.value.ventas.find { it.id == ventaId } else null
        _uiState.update {
            it.copy(
                focusedPoint = latLng,
                focusRequestId = System.currentTimeMillis(),
                selectedVenta = venta ?: it.selectedVenta
            )
        }
    }

    fun toggleReplay(activar: Boolean? = null) {
        _uiState.update { state ->
            val nuevo = activar ?: !state.replayActivo
            if (nuevo && state.puntos.isEmpty()) return@update state
            state.copy(
                replayActivo = nuevo,
                replayIndex = if (nuevo) state.replayIndex.coerceIn(0, (state.puntos.size - 1).coerceAtLeast(0)) else 0
            )
        }
    }

    fun actualizarReplayIndex(index: Int) {
        _uiState.update { state ->
            if (state.puntos.isEmpty()) return@update state
            state.copy(replayIndex = index.coerceIn(0, state.puntos.size - 1))
        }
    }

    fun cargarDemoData() {
        cargaJob?.cancel()
        detenerTiempoReal()
        liveSessionToken++
        _uiState.update { it.copy(isLoading = true, consultaIniciada = true, enTiempoReal = false, error = null) }
        viewModelScope.launch(Dispatchers.Default) {
            val baseLat = 19.4768
            val baseLng = -96.5897
            val puntosDemo = mutableListOf<PuntoHistorial>()
            val ahora = System.currentTimeMillis() / 1000
            for (i in 0 until 60) {
                val vel = when {
                    i in 10..15 -> 84.0
                    i in 22..32 -> 0.5
                    i == 35 -> 58.0
                    i == 36 -> 18.0 // frenón demo
                    i == 42 -> 12.0
                    i == 43 -> 46.0 // acelerón demo
                    else -> 38.0
                }
                puntosDemo.add(
                    PuntoHistorial(
                        lat = baseLat + (0.0006 * i),
                        lng = baseLng + (0.0005 * i),
                        vel = vel,
                        bat = (98 - (i / 3)).coerceAtLeast(15),
                        ts = Timestamp(ahora + (i * 35), 0),
                        acc = 8f,
                        st = if (vel < 2.0) "ONLINE" else "MOVING"
                    )
                )
            }
            val analisis = analizarDatosCompletos(
                puntos = puntosDemo,
                ventasRaw = emptyList(),
                visitasAudit = emptyList(),
                clientesRuta = emptyList(),
                clientesOmitidos = emptyList(),
                totalProgramadosItinerario = 0,
                limitSpeed = 70.0
            )
            _uiState.update {
                it.copy(
                    isLoading = false,
                    cameraResetToken = it.cameraResetToken + 1L,
                    puntos = puntosDemo,
                    segments = analisis.segments,
                    incidencias = analisis.incidencias,
                    paradas = analisis.paradas,
                    ventas = analisis.ventasAuditadas,
                    cronologia = analisis.cronologia,
                    resumenConduccion = analisis.resumenConduccion,
                    resumenComercial = analisis.resumenComercial,
                    distanciaTotalKm = analisis.distTotalKm,
                    velocidadMaxima = analisis.vMax,
                    tiempoTotalMinutos = analisis.tTotalMin
                )
            }
        }
    }

    private fun cargarHistorial() {
        val state = _uiState.value
        val rutaNombre = state.selectedRuta ?: return
        val fechaSeleccionada = state.selectedDate
        val fechaStr = getDateFormat().format(fechaSeleccionada)
        val docId = "${rutaNombre}_$fechaStr"
        val esDiaActual = esHoy(fechaSeleccionada)

        cargaJob?.cancel()
        detenerTiempoReal()
        val sessionToken = ++liveSessionToken

        Log.d("HistorialRuta", "🚀 Iniciando auditoría integral para: $docId (enVivo=$esDiaActual)")
        _uiState.update {
            it.copy(
                isLoading = true,
                consultaIniciada = true,
                enTiempoReal = false,
                ultimaActualizacionMs = 0L,
                puntos = emptyList(),
                segments = emptyList(),
                incidencias = emptyList(),
                paradas = emptyList(),
                ventas = emptyList(),
                visitasAuditadas = emptyList(),
                clientesOmitidos = emptyList(),
                cronologia = emptyList(),
                resumenConduccion = ResumenConduccion(),
                resumenComercial = ResumenComercial(),
                selectedVenta = null,
                replayActivo = false,
                replayIndex = 0,
                error = null
            )
        }

        cargaJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                // 0. Límite de velocidad configurado
                val limitSnap = try { db.collection("config").document("gps").get().await() } catch (_: Exception) { null }
                val limitSpeed = limitSnap?.getDouble("limite_velocidad") ?: 70.0

                // 1. VENTANA TEMPORAL DEL DÍA
                val cal = Calendar.getInstance().apply {
                    time = fechaSeleccionada
                    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                }
                val start = Timestamp(cal.time)
                cal.set(Calendar.HOUR_OF_DAY, 23); cal.set(Calendar.MINUTE, 59); cal.set(Calendar.SECOND, 59); cal.set(Calendar.MILLISECOND, 999)
                val end = Timestamp(cal.time)

                // 2. IDS DE RUTA, ALMACÉN Y VENDEDOR (aislado en try/catch)
                val rDoc = try {
                    db.collection("rutas").whereEqualTo("nombre", rutaNombre).get().await().documents.firstOrNull()
                } catch (e: Exception) {
                    Log.w("HistorialVM", "Error buscando metadata de ruta $rutaNombre: ${e.message}")
                    null
                }
                val rIdDoc = rDoc?.id
                val aRaw = rDoc?.get("almacenAsignado")
                val aId = when (aRaw) {
                    is DocumentReference -> aRaw.id
                    is String -> aRaw.takeIf { it.isNotBlank() }
                    else -> rDoc?.getString("almacenId")
                }
                val aNombre = rDoc?.getString("almacenNombre")?.takeIf { it.isNotBlank() }
                val vRaw = rDoc?.get("vendedorAsignado")
                val vIdDirecto = when (vRaw) {
                    is DocumentReference -> vRaw.id
                    is String -> vRaw.takeIf { it.isNotBlank() }
                    else -> rDoc?.getString("vendedorId")
                }
                val vId = vIdDirecto ?: try {
                    rDoc?.reference?.let { ref ->
                        db.collection("users").whereEqualTo("rutaAsignada", ref).limit(1).get().await().documents.firstOrNull()?.id
                    } ?: db.collection("users").whereEqualTo("ultimaRutaNombre", rutaNombre).limit(1).get().await().documents.firstOrNull()?.id
                } catch (_: Exception) {
                    null
                }
                val rEspejo = when (val espRaw = rDoc?.get("rutaClientesId") ?: rDoc?.get("rutaEspejoId")) {
                    is DocumentReference -> espRaw.id.trim().takeIf { it.isNotEmpty() }
                    is String -> espRaw.trim().takeIf { it.isNotEmpty() }
                    else -> null
                }

                val docIdsCandidatos = listOfNotNull(rutaNombre, rutaNombre.trim(), rIdDoc)
                    .map { "${it}_$fechaStr" }
                    .distinct()

                // 3. CLIENTES DE LA RUTA, CATÁLOGO LOCAL, MAPA DE RUTAS E ITINERARIOS
                val todosClientesLocal = try { repositoryRuta.obtenerTodosLosClientesLocal() } catch (_: Exception) { emptyList() }
                val mapaClientesLocal = todosClientesLocal.associateBy { it.id }
                val idsRutaNorm = listOfNotNull(rutaNombre, rIdDoc, rEspejo).map { it.trim().lowercase() }.toSet()
                val clientesDeEstaRuta = todosClientesLocal.filter { c ->
                    c.activo && (c.rutaId?.trim()?.lowercase() in idsRutaNorm)
                }

                val mapaRutasPorClave = buildMap<String, String> {
                    _uiState.value.rutas.forEach { r ->
                        val nom = r.nombre.trim().ifBlank { r.id.trim() }
                        if (nom.isNotEmpty()) {
                            put(normalizarClaveRuta(r.id), nom)
                            put(normalizarClaveRuta(r.nombre), nom)
                        }
                    }
                    put(normalizarClaveRuta(rutaNombre), rutaNombre.trim())
                    if (!rIdDoc.isNullOrBlank()) put(normalizarClaveRuta(rIdDoc), rutaNombre.trim())
                }

                val todosItinerarios = try {
                    repositoryRuta.obtenerTodosLosItinerarios()
                } catch (_: Exception) {
                    emptyList()
                }
                val itinerariosPorCliente = mutableMapOf<String, MutableList<Itinerario>>()
                todosItinerarios.filter { it.activo }.forEach { iti ->
                    iti.clientesOrdenados.forEach { ord ->
                        if (ord.clienteId.isNotBlank()) {
                            itinerariosPorCliente.getOrPut(ord.clienteId) { mutableListOf() }.add(iti)
                        }
                    }
                }

                val (itinerarioDia, etiquetaDiaCiclo) = cargarItinerarioDelDia(
                    fecha = fechaSeleccionada,
                    rutaNombres = listOfNotNull(rEspejo, rutaNombre, rIdDoc),
                    vendedorUid = vId
                )

                val clavesRutaAuditadaNorm = listOfNotNull(
                    rutaNombre, rIdDoc, rEspejo, itinerarioDia?.rutaId
                ).map { normalizarClaveRuta(it) }.filter { it.isNotEmpty() }.toSet()

                val itinerarioDiaNombre = if (itinerarioDia != null) {
                    val rutaItiNombre = formatearNombreRutaLegible(
                        itinerarioDia.rutaId.ifBlank { rutaNombre },
                        mapaRutasPorClave
                    )
                    "$etiquetaDiaCiclo • $rutaItiNombre"
                } else {
                    "$etiquetaDiaCiclo (Sin itinerario)"
                }

                if (sessionToken != liveSessionToken) return@launch

                val ctx = LiveAuditContext(
                    sessionToken = sessionToken,
                    rutaNombre = rutaNombre,
                    fecha = fechaSeleccionada,
                    fechaStr = fechaStr,
                    docIdsCandidatos = docIdsCandidatos,
                    start = start,
                    end = end,
                    limitSpeed = limitSpeed,
                    rIdDoc = rIdDoc,
                    aId = aId,
                    aNombre = aNombre,
                    vId = vId,
                    todosClientesLocal = todosClientesLocal,
                    mapaClientesLocal = mapaClientesLocal,
                    clientesDeEstaRuta = clientesDeEstaRuta,
                    itinerarioDia = itinerarioDia,
                    itinerarioDiaNombre = itinerarioDiaNombre,
                    clavesRutaAuditadaNorm = clavesRutaAuditadaNorm,
                    mapaRutasPorClave = mapaRutasPorClave,
                    itinerariosPorCliente = itinerariosPorCliente
                )

                // 4. RASTRO GPS DUAL (Formato legacy + segmentos)
                for (candDocId in docIdsCandidatos) {
                    val parentRef = db.collection("historial_rutas").document(candDocId)
                    val docTask = try { parentRef.get().await() } catch (_: Exception) { null }
                    if (docTask != null && docTask.exists()) {
                        val legacyRaw = docTask.get("historialRecorrido") as? List<*>
                        val lista = legacyRaw?.mapNotNull { item ->
                            @Suppress("UNCHECKED_CAST")
                            item as? Map<String, Any>
                        }.orEmpty()
                        if (lista.isNotEmpty()) ctx.legacyByDocId[candDocId] = lista
                    }

                    val segSnap = try {
                        parentRef.collection("segmentos").orderBy("inicioTs").get().await()
                    } catch (_: Exception) {
                        try { parentRef.collection("segmentos").get().await() } catch (_: Exception) { null }
                    }
                    if (segSnap != null && !segSnap.isEmpty) {
                        segSnap.documents.forEach { segDoc ->
                            val ptsRaw = segDoc.get("puntos") as? List<*>
                            val lista = ptsRaw?.mapNotNull { item ->
                                @Suppress("UNCHECKED_CAST")
                                item as? Map<String, Any>
                            }.orEmpty()
                            if (lista.isNotEmpty()) ctx.segmentosByKey["${candDocId}::${segDoc.id}"] = lista
                        }
                    }

                    if (ctx.legacyByDocId.isNotEmpty() || ctx.segmentosByKey.isNotEmpty()) break
                }

                // 5. VENTAS DEL DÍA
                ctx.salesDocs = try {
                    db.collection("ventas")
                        .whereGreaterThanOrEqualTo("fecha", start)
                        .whereLessThanOrEqualTo("fecha", end)
                        .get().await().documents
                } catch (e: Exception) {
                    Log.w("HistorialVM", "Error consultando ventas del día: ${e.message}")
                    emptyList()
                }

                // 6. VISITAS AUDITADAS AUTOMÁTICAMENTE
                ctx.visitasDocs = try {
                    db.collection("visitas_auditoria")
                        .whereEqualTo("fechaDia", fechaStr)
                        .get().await().documents
                } catch (e: Exception) {
                    Log.w("HistorialVM", "Error cargando visitas_auditoria: ${e.message}")
                    emptyList()
                }

                if (sessionToken != liveSessionToken) return@launch
                liveContext = ctx

                procesarYPublicarContexto(ctx, enVivoActivo = esDiaActual && pantallaActiva)

                // 7. MODO EN VIVO (solo cuando la fecha consultada es HOY)
                if (esDiaActual && pantallaActiva && sessionToken == liveSessionToken) {
                    adjuntarListenersTiempoReal(ctx, ignorarPrimerEvento = true)
                }
            } catch (e: Exception) {
                Log.e("HistorialVM", "Fallo cargando auditoría de ruta", e)
                if (sessionToken == liveSessionToken) {
                    _uiState.update { it.copy(isLoading = false, error = "Sin datos para esta fecha.") }
                }
            }
        }
    }

    private fun adjuntarListenersTiempoReal(ctx: LiveAuditContext, ignorarPrimerEvento: Boolean) {
        if (ctx.sessionToken != liveSessionToken) return
        removerListenersTiempoReal()
        _uiState.update { it.copy(enTiempoReal = true) }

        ctx.docIdsCandidatos.forEach { candDocId ->
            val parentRef = db.collection("historial_rutas").document(candDocId)

            var primerLegacy = ignorarPrimerEvento
            liveListeners.add(
                parentRef.addSnapshotListener { snap, err ->
                    if (err != null || ctx.sessionToken != liveSessionToken) return@addSnapshotListener
                    if (primerLegacy) {
                        primerLegacy = false
                        return@addSnapshotListener
                    }
                    val legacyRaw = snap?.get("historialRecorrido") as? List<*>
                    val lista = legacyRaw?.mapNotNull { item ->
                        @Suppress("UNCHECKED_CAST")
                        item as? Map<String, Any>
                    }.orEmpty()
                    if (lista.isEmpty()) ctx.legacyByDocId.remove(candDocId) else ctx.legacyByDocId[candDocId] = lista
                    programarRecalculoEnVivo(ctx)
                }
            )

            var primerSeg = ignorarPrimerEvento
            liveListeners.add(
                parentRef.collection("segmentos").addSnapshotListener { snap, err ->
                    if (err != null || snap == null || ctx.sessionToken != liveSessionToken) return@addSnapshotListener
                    if (primerSeg) {
                        primerSeg = false
                        return@addSnapshotListener
                    }
                    val prefijo = "${candDocId}::"
                    val nuevasKeys = HashSet<String>()
                    snap.documents.forEach { segDoc ->
                        val key = "$prefijo${segDoc.id}"
                        nuevasKeys.add(key)
                        val ptsRaw = segDoc.get("puntos") as? List<*>
                        val lista = ptsRaw?.mapNotNull { item ->
                            @Suppress("UNCHECKED_CAST")
                            item as? Map<String, Any>
                        }.orEmpty()
                        if (lista.isEmpty()) ctx.segmentosByKey.remove(key) else ctx.segmentosByKey[key] = lista
                    }
                    ctx.segmentosByKey.keys.filter { it.startsWith(prefijo) && it !in nuevasKeys }
                        .forEach { ctx.segmentosByKey.remove(it) }
                    programarRecalculoEnVivo(ctx)
                }
            )
        }

        var primerVentas = ignorarPrimerEvento
        liveListeners.add(
            db.collection("ventas")
                .whereGreaterThanOrEqualTo("fecha", ctx.start)
                .whereLessThanOrEqualTo("fecha", ctx.end)
                .addSnapshotListener { snap, err ->
                    if (err != null || snap == null || ctx.sessionToken != liveSessionToken) return@addSnapshotListener
                    if (primerVentas) {
                        primerVentas = false
                        return@addSnapshotListener
                    }
                    ctx.salesDocs = snap.documents
                    programarRecalculoEnVivo(ctx)
                }
        )

        var primerVisitas = ignorarPrimerEvento
        liveListeners.add(
            db.collection("visitas_auditoria")
                .whereEqualTo("fechaDia", ctx.fechaStr)
                .addSnapshotListener { snap, err ->
                    if (err != null || snap == null || ctx.sessionToken != liveSessionToken) return@addSnapshotListener
                    if (primerVisitas) {
                        primerVisitas = false
                        return@addSnapshotListener
                    }
                    ctx.visitasDocs = snap.documents
                    programarRecalculoEnVivo(ctx)
                }
        )
    }

    private fun programarRecalculoEnVivo(ctx: LiveAuditContext) {
        if (ctx.sessionToken != liveSessionToken) return
        liveRecalcJob?.cancel()
        liveRecalcJob = viewModelScope.launch(Dispatchers.IO) {
            delay(1200L)
            if (ctx.sessionToken != liveSessionToken) return@launch
            try {
                procesarYPublicarContexto(ctx, enVivoActivo = pantallaActiva && esHoy(ctx.fecha))
            } catch (e: Exception) {
                Log.w("HistorialVM", "Error en actualización en vivo: ${e.message}")
            }
        }
    }

    private suspend fun procesarYPublicarContexto(ctx: LiveAuditContext, enVivoActivo: Boolean) = kotlinx.coroutines.coroutineScope {
        if (ctx.sessionToken != liveSessionToken) return@coroutineScope

        // 1. Consolidar puntos GPS
        val rawPoints = ArrayList<Map<String, Any>>()
        ctx.legacyByDocId.values.forEach { rawPoints.addAll(it) }
        ctx.segmentosByKey.values.forEach { rawPoints.addAll(it) }

        val puntos = rawPoints.map { map ->
            val tsParsed = when (val rawTs = map["ts"]) {
                is Timestamp -> rawTs
                is Date -> Timestamp(rawTs)
                is Number -> {
                    val v = rawTs.toLong()
                    if (v > 10_000_000_000L) Timestamp(Date(v)) else Timestamp(v, 0)
                }
                else -> Timestamp.now()
            }
            PuntoHistorial(
                lat = (map["lat"] as? Number)?.toDouble() ?: 0.0,
                lng = (map["lng"] as? Number)?.toDouble() ?: 0.0,
                vel = (map["vel"] as? Number)?.toDouble() ?: 0.0,
                bat = (map["bat"] as? Number)?.toInt() ?: 0,
                ts = tsParsed,
                acc = (map["acc"] as? Number)?.toFloat() ?: 0f,
                st = map["st"] as? String ?: "",
                isMock = map["mock"] as? Boolean ?: false
            )
        }.filter { it.lat != 0.0 }
            .distinctBy { "${it.ts.seconds}_${it.lat}_${it.lng}_${it.st}" }
            .sortedBy { it.ts.seconds }

        // 2. Filtrar ventas de la ruta
        val validAlmacenIds = listOfNotNull(ctx.aId, ctx.aNombre, ctx.rutaNombre, ctx.rIdDoc)
            .map { it.trim().lowercase() }.toSet()
        val validRutaIds = listOfNotNull(ctx.rutaNombre, ctx.rIdDoc)
            .map { it.trim().lowercase() }.toSet()

        val allSalesDocs = ctx.salesDocs.filter { d ->
            val dAlmacenRaw = d.get("almacenId")
            val dAlmacen = when (dAlmacenRaw) {
                is DocumentReference -> dAlmacenRaw.id
                else -> dAlmacenRaw?.toString()
            }?.trim()?.lowercase()

            val dVendRaw = d.get("vendedorId")
            val dVend = when (dVendRaw) {
                is DocumentReference -> dVendRaw.id
                else -> dVendRaw?.toString()
            }?.trim()

            val dRutaRaw = d.get("rutaId") ?: d.get("rutaAsignada")
            val dRuta = when (dRutaRaw) {
                is DocumentReference -> dRutaRaw.id
                else -> dRutaRaw?.toString()
            }?.trim()?.lowercase()

            val dRutaNombre = d.getString("rutaNombre")?.trim()?.lowercase()

            (dAlmacen != null && dAlmacen in validAlmacenIds) ||
                    (ctx.vId != null && dVend == ctx.vId) ||
                    (dRuta != null && dRuta in validRutaIds) ||
                    (dRutaNombre != null && dRutaNombre in validRutaIds)
        }

        // 3. Visitas auditadas filtradas a la ruta
        val idsRutaValidos = listOfNotNull(ctx.rutaNombre, ctx.rIdDoc, ctx.aId).map { it.trim().lowercase() }.toSet()
        val itinerarioDia = ctx.itinerarioDia
        val clientesProgramadosActivos = if (itinerarioDia != null && itinerarioDia.clientesOrdenados.isNotEmpty()) {
            itinerarioDia.clientesOrdenados
                .distinctBy { it.clienteId }
                .filter { ord ->
                    if (ord.clienteId.isBlank()) return@filter false
                    val c = ctx.mapaClientesLocal[ord.clienteId]
                    c == null || c.activo
                }
                .sortedBy { it.ordenVisita }
        } else emptyList()
        val idsProgramados = clientesProgramadosActivos.map { it.clienteId }.toSet()
        val totalProgramados = idsProgramados.size

        fun resolverOrigenCliente(
            cId: String,
            rutaRaw: String?,
            itinerariosRaw: List<String>
        ): Triple<String?, List<String>, Boolean> {
            val itisObj = ctx.itinerariosPorCliente[cId].orEmpty()
            val etiquetas = linkedSetOf<String>()
            val clavesRutasEnItinerarios = mutableSetOf<String>()

            itisObj.forEach { iti ->
                val lbl = formatearItinerarioObjeto(iti, ctx.mapaRutasPorClave)
                if (lbl.isNotBlank()) etiquetas.add(lbl)
                val rSrc = iti.rutaId.ifBlank { iti.id.substringBefore("_", "") }
                normalizarClaveRuta(rSrc).takeIf { it.isNotEmpty() }?.let { clavesRutasEnItinerarios.add(it) }
            }

            val idsExistentesNorm = itisObj.map { it.id.trim().lowercase() }.toSet()
            itinerariosRaw.forEach { rawId ->
                val limpio = rawId.trim()
                if (limpio.isNotEmpty() && limpio.lowercase() !in idsExistentesNorm) {
                    val lbl = formatearItinerarioDesdeId(limpio, ctx.mapaRutasPorClave)
                    if (lbl.isNotBlank()) etiquetas.add(lbl)
                    val parts = limpio.split("_").filter { it.isNotBlank() }
                    if (parts.size >= 3) {
                        val rPart = parts.dropLast(2).joinToString(" ")
                        normalizarClaveRuta(rPart).takeIf { it.isNotEmpty() }?.let { clavesRutasEnItinerarios.add(it) }
                    }
                }
            }

            val rutaInferida = rutaRaw?.takeIf { it.isNotBlank() }
                ?: itisObj.firstOrNull()?.let { it.rutaId.ifBlank { it.id.substringBefore("_", "") } }
                ?: itinerariosRaw.firstOrNull()?.let { rawId ->
                    val parts = rawId.trim().split("_").filter { it.isNotBlank() }
                    if (parts.size >= 3) parts.dropLast(2).joinToString(" ") else null
                }

            val rutaLegible = rutaInferida?.let { formatearNombreRutaLegible(it, ctx.mapaRutasPorClave) }
                ?.takeIf { it.isNotBlank() }

            val claveRutaCliente = normalizarClaveRuta(rutaRaw)
            val esDeOtraRuta = when {
                claveRutaCliente.isNotEmpty() -> claveRutaCliente !in ctx.clavesRutaAuditadaNorm
                clavesRutasEnItinerarios.isNotEmpty() -> clavesRutasEnItinerarios.none { it in ctx.clavesRutaAuditadaNorm }
                else -> false
            }

            return Triple(rutaLegible, etiquetas.toList(), esDeOtraRuta)
        }

        val visitasAudit = ctx.visitasDocs.mapNotNull { vd ->
            val vRuta = (vd.getString("rutaId") ?: "").trim().lowercase()
            val vVend = vd.getString("vendedorId") ?: ""
            val pertenece = (vRuta.isNotEmpty() && vRuta in idsRutaValidos) || (ctx.vId != null && vVend == ctx.vId)
            if (!pertenece) return@mapNotNull null
            val latL = (vd.get("latLlegada") as? Number)?.toDouble() ?: 0.0
            val lngL = (vd.get("lngLlegada") as? Number)?.toDouble() ?: 0.0
            if (latL == 0.0 && lngL == 0.0) return@mapNotNull null
            val vaCid = vd.getString("clienteId") ?: ""
            val vaLocal = ctx.mapaClientesLocal[vaCid]
            val (vaRutaLegible, vaItis, vaOtraRuta) = resolverOrigenCliente(
                cId = vaCid,
                rutaRaw = vaLocal?.rutaId,
                itinerariosRaw = vaLocal?.itinerarios.orEmpty()
            )
            val vaFuera = (idsProgramados.isNotEmpty() && vaCid.isNotBlank() && vaCid !in idsProgramados) || vaOtraRuta
            VisitaAuditMarker(
                id = vd.id,
                clienteId = vaCid,
                clienteNombre = vd.getString("clienteNombre") ?: "Cliente",
                latLng = LatLng(latL, lngL),
                horaLlegadaMs = vd.getTimestamp("horaLlegada")?.toDate()?.time ?: 0L,
                horaSalidaMs = vd.getTimestamp("horaSalida")?.toDate()?.time ?: 0L,
                tiempoPermanenciaSeg = (vd.get("tiempoPermanenciaSeg") as? Number)?.toLong() ?: 0L,
                distanciaMinimaMetros = (vd.get("distanciaMinimaMetros") as? Number)?.toFloat() ?: -1f,
                estado = vd.getString("estado") ?: "COMPLETADA",
                tipoValidacion = vd.getString("tipoValidacion") ?: "AUTO_PERMANENCIA",
                ventaIdAsociada = vd.getString("ventaIdAsociada"),
                alertaMockGps = vd.getBoolean("alertaMockGps") ?: false,
                fueraDeItinerario = vaFuera,
                clienteRutaId = vaRutaLegible,
                clienteItinerarios = vaItis,
                esDeOtraRuta = vaOtraRuta
            )
        }

        // 4. Ventas raw con coordenada de tienda y origen de ruta/itinerario (usando caché de clientes remotos)
        val ventasRaw = allSalesDocs.distinctBy { it.id }.map { d ->
            async {
                val cIdRaw = d.get("clienteId") ?: d.get("clienteRef")
                val cId = if (cIdRaw is DocumentReference) cIdRaw.id else cIdRaw?.toString() ?: ""

                val latVentaReal = (d.get("latitudVenta") as? Number)?.toDouble() ?: 0.0
                val lngVentaReal = (d.get("longitudVenta") as? Number)?.toDouble() ?: 0.0
                val sinGps = (latVentaReal == 0.0 || lngVentaReal == 0.0)

                var latPin = latVentaReal
                var lngPin = lngVentaReal
                var tiendaLatLng: LatLng? = null
                var nombreV = d.getString("clienteNombre") ?: "Cliente"
                var fotoCliente = d.getString("clienteImagenUrl")
                val fotoEvidencia = d.getString("fotoEvidenciaVisita")?.takeIf { it.isNotBlank() }
                var clienteRutaRaw: String? = null
                var clienteItinerariosRaw: List<String> = emptyList()

                val local = ctx.mapaClientesLocal[cId]
                if (local != null) {
                    if (local.ubicacionLat != 0.0 && local.ubicacionLon != 0.0) {
                        tiendaLatLng = LatLng(local.ubicacionLat, local.ubicacionLon)
                    }
                    if (latPin == 0.0) { latPin = local.ubicacionLat; lngPin = local.ubicacionLon }
                    if (fotoCliente.isNullOrBlank()) fotoCliente = local.fotografiaUrl
                    if (nombreV == "Cliente") nombreV = local.nombreNegocio
                    clienteRutaRaw = local.rutaId
                    clienteItinerariosRaw = local.itinerarios.orEmpty()
                } else if (cId.isNotEmpty()) {
                    val remoto = ctx.clientesRemotosCache[cId] ?: try {
                        val cDoc = db.collection("clientes").document(cId).get().await()
                        val info = if (cDoc.exists()) {
                            val geo = cDoc.getGeoPoint("ubicacion")
                            val rRaw = cDoc.get("rutaId") ?: cDoc.get("rutaRef") ?: cDoc.get("ruta")
                            val rStr = when (rRaw) {
                                is DocumentReference -> rRaw.id
                                is String -> rRaw.takeIf { it.isNotBlank() }
                                else -> null
                            }
                            val itisRaw = (cDoc.get("itinerarios") as? List<*>)
                                ?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }
                                .orEmpty()
                            ClienteRemotoInfo(
                                latLng = if (geo != null && geo.latitude != 0.0) LatLng(geo.latitude, geo.longitude) else null,
                                fotoUrl = cDoc.getString("FotografiaCliente"),
                                nombreNegocio = cDoc.getString("nombreNegocio"),
                                rutaId = rStr,
                                itinerarios = itisRaw
                            )
                        } else {
                            ClienteRemotoInfo(null, null, null)
                        }
                        ctx.clientesRemotosCache[cId] = info
                        info
                    } catch (_: Exception) {
                        null
                    }
                    if (remoto != null) {
                        if (remoto.latLng != null) {
                            tiendaLatLng = remoto.latLng
                            if (latPin == 0.0) {
                                latPin = remoto.latLng.latitude
                                lngPin = remoto.latLng.longitude
                            }
                        }
                        if (fotoCliente.isNullOrBlank()) fotoCliente = remoto.fotoUrl
                        if (nombreV == "Cliente" && !remoto.nombreNegocio.isNullOrBlank()) nombreV = remoto.nombreNegocio
                        clienteRutaRaw = remoto.rutaId
                        clienteItinerariosRaw = remoto.itinerarios
                    }
                }

                val (clienteRutaLegible, clienteItisLegibles, esDeOtraRuta) = resolverOrigenCliente(
                    cId = cId,
                    rutaRaw = clienteRutaRaw,
                    itinerariosRaw = clienteItinerariosRaw
                )

                val fechaMs = when (val f = d.get("fecha")) {
                    is Timestamp -> f.toDate().time
                    is Number -> f.toLong()
                    else -> 0L
                }

                VentaMarker(
                    id = d.id,
                    clienteId = cId,
                    clienteNombre = nombreV,
                    total = (d.get("total") as? Number)?.toDouble() ?: 0.0,
                    latLng = LatLng(latPin, lngPin),
                    tiendaLatLng = tiendaLatLng,
                    fotoUrl = (fotoEvidencia ?: fotoCliente)?.takeIf { it.isNotEmpty() },
                    fotoEvidenciaUrl = fotoEvidencia,
                    fueraDeRango = d.getBoolean("fueraDeRango") ?: false,
                    sinGpsVenta = sinGps,
                    distanciaMetros = (d.get("distanciaAlClienteMetros") as? Number)?.toFloat() ?: -1f,
                    precisionGpsMetros = (d.get("precisionGpsMetros") as? Number)?.toFloat() ?: -1f,
                    permanenciaSeg = (d.get("tiempoPermanenciaSeg") as? Number)?.toLong() ?: 0L,
                    horaLlegadaMs = (d.get("horaLlegadaLocal") as? Number)?.toLong() ?: 0L,
                    fechaMs = fechaMs,
                    origenValidacion = d.getString("origenValidacion") ?: if (sinGps) "SIN_GPS" else "NO_VERIFICADO",
                    alertaMockGps = d.getBoolean("alertaMockGps") ?: false,
                    alertaTiempo = d.getBoolean("alertaTiempo") ?: false,
                    estado = d.getString("estado") ?: "pagada",
                    motivoVisita = d.getString("motivoVisita"),
                    clienteRutaId = clienteRutaLegible,
                    clienteItinerarios = clienteItisLegibles,
                    esDeOtraRuta = esDeOtraRuta
                )
            }
        }.awaitAll()

        // 5. Cruce con itinerario programado (exacto: visitados + faltaron == programados activos)
        val idsAtendidos = (ventasRaw.filter { !it.estado.equals("CANCELADA", ignoreCase = true) }.map { it.clienteId } +
                visitasAudit.filter { it.estado == "COMPLETADA" }.map { it.clienteId })
            .filter { it.isNotBlank() }
            .toSet()

        val omitidos = clientesProgramadosActivos.mapNotNull { ord ->
            if (ord.clienteId in idsAtendidos) return@mapNotNull null
            val c = ctx.mapaClientesLocal[ord.clienteId]
            ClienteOmitidoMarker(
                clienteId = ord.clienteId,
                nombreNegocio = c?.nombreNegocio?.takeIf { it.isNotBlank() }
                    ?: ctx.clientesRemotosCache[ord.clienteId]?.nombreNegocio?.takeIf { it.isNotBlank() }
                    ?: "Cliente (${ord.clienteId.take(6)})",
                nombreDueno = c?.nombreDueno ?: "",
                ordenVisita = ord.ordenVisita,
                latLng = if (c != null) LatLng(c.ubicacionLat, c.ubicacionLon) else LatLng(0.0, 0.0),
                fotoUrl = c?.fotografiaUrl
            )
        }

        // 6. Análisis integral
        val analisis = analizarDatosCompletos(
            puntos = puntos,
            ventasRaw = ventasRaw,
            visitasAudit = visitasAudit,
            clientesRuta = ctx.clientesDeEstaRuta.ifEmpty { ctx.todosClientesLocal },
            clientesOmitidos = omitidos,
            totalProgramadosItinerario = totalProgramados,
            idsProgramadosItinerario = idsProgramados,
            itinerarioDiaNombre = ctx.itinerarioDiaNombre,
            limitSpeed = ctx.limitSpeed
        )

        if (ctx.sessionToken != liveSessionToken) return@coroutineScope

        val hayDatos = puntos.isNotEmpty() || analisis.ventasAuditadas.isNotEmpty() || visitasAudit.isNotEmpty()
        val errorMsg = when {
            hayDatos -> null
            enVivoActivo -> "Sin registros GPS ni ventas por ahora. Escuchando en tiempo real..."
            else -> "Sin registros GPS ni ventas para esta fecha."
        }

        val debeEncuadrar = !ctx.haEncuadradoCamara && (puntos.isNotEmpty() || analisis.ventasAuditadas.isNotEmpty() || omitidos.isNotEmpty())
        if (debeEncuadrar) ctx.haEncuadradoCamara = true

        _uiState.update { current ->
            val ventaSelActualizada = current.selectedVenta?.let { sel ->
                analisis.ventasAuditadas.find { it.id == sel.id } ?: sel
            }
            val replayIdxSeguro = if (puntos.isEmpty()) 0 else current.replayIndex.coerceIn(0, puntos.lastIndex)
            current.copy(
                isLoading = false,
                enTiempoReal = enVivoActivo,
                ultimaActualizacionMs = System.currentTimeMillis(),
                cameraResetToken = if (debeEncuadrar) current.cameraResetToken + 1L else current.cameraResetToken,
                puntos = puntos,
                segments = analisis.segments,
                incidencias = analisis.incidencias,
                paradas = analisis.paradas,
                ventas = analisis.ventasAuditadas,
                visitasAuditadas = visitasAudit,
                clientesOmitidos = omitidos,
                cronologia = analisis.cronologia,
                resumenConduccion = analisis.resumenConduccion,
                resumenComercial = analisis.resumenComercial,
                selectedVenta = ventaSelActualizada,
                replayIndex = replayIdxSeguro,
                distanciaTotalKm = analisis.distTotalKm,
                velocidadMaxima = analisis.vMax,
                tiempoTotalMinutos = analisis.tTotalMin,
                error = errorMsg
            )
        }
    }

    private suspend fun cargarItinerarioDelDia(
        fecha: Date,
        rutaNombres: List<String>,
        vendedorUid: String? = null
    ): Pair<Itinerario?, String> {
        val cal = Calendar.getInstance().apply { time = fecha }
        val (diaNomCal, diaLargoCal) = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> "Lun" to "Lunes"
            Calendar.TUESDAY -> "Mar" to "Martes"
            Calendar.WEDNESDAY -> "Mie" to "Miércoles"
            Calendar.THURSDAY -> "Jue" to "Jueves"
            Calendar.FRIDAY -> "Vie" to "Viernes"
            Calendar.SATURDAY -> "Sab" to "Sábado"
            else -> "Dom" to "Domingo"
        }
        val fechaRef = Calendar.getInstance().apply {
            set(2025, 0, 6, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val semanas = ((fecha.time - fechaRef) / (1000L * 60 * 60 * 24 * 7)).toInt()
        val cicloCal = if (semanas % 2 == 0) "A" else "B"

        // 🔄 Respetar cambio temporal de itinerario del día (Supervisor / CEO / Gerente en Modo Ruta)
        val overrideDia = if (!vendedorUid.isNullOrBlank()) {
            try {
                com.gruposanangel.delivery.data.ItinerarioDiaOverrideManager.obtenerOverrideParaFecha(
                    context = null,
                    uid = vendedorUid,
                    fechaMs = fecha.time
                )
            } catch (_: Exception) {
                null
            }
        } else null

        val diaNom = overrideDia?.dia?.ifBlank { diaNomCal } ?: diaNomCal
        val ciclo = overrideDia?.ciclo?.ifBlank { cicloCal } ?: cicloCal
        val diaLargo = when (diaNom) {
            "Lun" -> "Lunes"
            "Mar" -> "Martes"
            "Mie" -> "Miércoles"
            "Jue" -> "Jueves"
            "Vie" -> "Viernes"
            "Sab" -> "Sábado"
            "Dom" -> "Domingo"
            else -> diaLargoCal
        }
        val candidatasEfectivas = if (overrideDia != null && overrideDia.rutasCandidatas().isNotEmpty()) {
            overrideDia.rutasCandidatas()
        } else {
            rutaNombres
        }
        val etiqueta = "$diaLargo • Semana $ciclo"

        val iti = try {
            repositoryRuta.obtenerItinerarioParaDia(
                rutasCandidatas = candidatasEfectivas,
                dia = diaNom,
                ciclo = ciclo
            )
        } catch (_: Exception) {
            null
        }
        return iti to etiqueta
    }

    private fun normalizarClaveRuta(valor: String?): String {
        return valor?.trim()?.lowercase()?.replace(Regex("[^a-z0-9]"), "") ?: ""
    }

    private fun formatearNombreRutaLegible(raw: String, mapaRutasPorClave: Map<String, String>): String {
        val limpio = raw.trim()
        if (limpio.isEmpty()) return ""
        val clave = normalizarClaveRuta(limpio)
        mapaRutasPorClave[clave]?.let { return it }
        return limpio
            .replace("_", " ")
            .replace(Regex("([A-Za-zÁÉÍÓÚáéíóúÑñ])(\\d)"), "$1 $2")
            .replace(Regex("(\\d)([A-Za-zÁÉÍÓÚáéíóúÑñ])"), "$1 $2")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun formatearCicloLegible(frec: String): String = when (frec.trim().uppercase()) {
        "A", "PAR", "SEMANA A" -> "Sem A"
        "B", "NON", "SEMANA B" -> "Sem B"
        "TODAS", "SEMANAL" -> "Semanal"
        else -> frec.trim()
    }

    private fun formatearDiaCorto(dia: String): String = when (dia.trim().lowercase().take(3)) {
        "lun" -> "Lun"
        "mar" -> "Mar"
        "mie", "mié" -> "Mié"
        "jue" -> "Jue"
        "vie" -> "Vie"
        "sab", "sáb" -> "Sáb"
        "dom" -> "Dom"
        else -> dia.trim()
    }

    private fun formatearItinerarioObjeto(it: Itinerario, mapaRutasPorClave: Map<String, String>): String {
        val rutaSrc = it.rutaId.takeIf { r -> r.isNotBlank() }
            ?: it.id.substringBefore("_", "")
        val rutaLabel = formatearNombreRutaLegible(rutaSrc, mapaRutasPorClave)
        val diaLabel = formatearDiaCorto(
            it.diaSemana.ifBlank {
                val parts = it.id.split("_")
                if (parts.size >= 3) parts[parts.size - 2] else ""
            }
        )
        val cicloLabel = formatearCicloLegible(
            it.frecuencia.ifBlank { it.id.substringAfterLast("_", "") }
        )
        val parteDia = listOf(diaLabel, cicloLabel).filter { s -> s.isNotBlank() }.joinToString(" ")
        return listOf(rutaLabel, parteDia).filter { s -> s.isNotBlank() }.joinToString(" • ")
            .ifBlank { it.id }
    }

    private fun formatearItinerarioDesdeId(itiId: String, mapaRutasPorClave: Map<String, String>): String {
        val limpio = itiId.trim()
        if (limpio.isEmpty()) return ""
        val parts = limpio.split("_").filter { it.isNotBlank() }
        if (parts.size >= 3) {
            val ciclo = formatearCicloLegible(parts.last())
            val dia = formatearDiaCorto(parts[parts.size - 2])
            val rutaRaw = parts.dropLast(2).joinToString(" ")
            val ruta = formatearNombreRutaLegible(rutaRaw, mapaRutasPorClave)
            val parteDia = listOf(dia, ciclo).filter { it.isNotBlank() }.joinToString(" ")
            return listOf(ruta, parteDia).filter { it.isNotBlank() }.joinToString(" • ")
        }
        return limpio.replace("_", " ")
    }

    private data class ResultadoAnalisis(
        val segments: List<PolylineSegment>,
        val incidencias: List<Incidencia>,
        val paradas: List<ParadaDetectada>,
        val ventasAuditadas: List<VentaMarker>,
        val cronologia: List<EventoCronologia>,
        val resumenConduccion: ResumenConduccion,
        val resumenComercial: ResumenComercial,
        val distTotalKm: Double,
        val vMax: Double,
        val tTotalMin: Long
    )

    private fun analizarDatosCompletos(
        puntos: List<PuntoHistorial>,
        ventasRaw: List<VentaMarker>,
        visitasAudit: List<VisitaAuditMarker>,
        clientesRuta: List<ClienteEntity>,
        clientesOmitidos: List<ClienteOmitidoMarker>,
        totalProgramadosItinerario: Int,
        idsProgramadosItinerario: Set<String> = emptySet(),
        itinerarioDiaNombre: String = "",
        limitSpeed: Double
    ): ResultadoAnalisis {
        val incidencias = mutableListOf<Incidencia>()
        val segments = mutableListOf<PolylineSegment>()
        val cronologia = mutableListOf<EventoCronologia>()
        val paradas = mutableListOf<ParadaDetectada>()

        var currentPoints = mutableListOf<LatLng>()
        var lastColorValue: Long? = null
        var distTotalKm = 0.0
        var vMax = 0.0
        var tiempoMovimientoSeg = 0L
        var tiempoDetenidoSeg = 0L

        var excesosCount = 0
        var excesosSeveridadSum = 0.0
        var frenonesCount = 0
        var aceleronesCount = 0
        var bachesTopesCount = 0
        var bachesAltaVelCount = 0
        var mockGpsCount = 0

        // Variables para agrupar tramos continuos de exceso de velocidad
        var excesoInicioMs = 0L
        var excesoFinMs = 0L
        var excesoPicoVel = 0.0
        var excesoPicoLatLng: LatLng? = null

        var ultimoFrenonMs = 0L
        var ultimoAceleronMs = 0L
        var ultimoBacheMs = 0L
        var ultimoMockMs = 0L

        fun cerrarTramoExcesoSiAbierto() {
            if (excesoInicioMs > 0L && excesoPicoLatLng != null) {
                val durSeg = ((excesoFinMs - excesoInicioMs) / 1000L).coerceAtLeast(1L)
                val durTxt = formatearSegundos(durSeg)
                excesosCount++
                val sobreLimite = (excesoPicoVel - limitSpeed).coerceAtLeast(0.0)
                excesosSeveridadSum += when {
                    sobreLimite <= 10.0 -> 0.6
                    sobreLimite <= 20.0 -> 1.0
                    else -> 1.6
                }
                val desc = "Exceso pico ${excesoPicoVel.toInt()} km/h ($durTxt)"
                incidencias.add(Incidencia("EXCESO_VELOCIDAD", excesoPicoLatLng!!, desc, excesoInicioMs))
                cronologia.add(
                    EventoCronologia(
                        id = "exc_$excesoInicioMs",
                        tipo = TipoEventoCronologia.EXCESO_VELOCIDAD,
                        titulo = "Exceso de velocidad (${excesoPicoVel.toInt()} km/h)",
                        subtitulo = "Límite ${limitSpeed.toInt()} km/h • Duración $durTxt",
                        timestampMs = excesoInicioMs,
                        latLng = excesoPicoLatLng,
                        colorHex = 0xFFD32F2F
                    )
                )
            }
            excesoInicioMs = 0L
            excesoFinMs = 0L
            excesoPicoVel = 0.0
            excesoPicoLatLng = null
        }

        if (puntos.isNotEmpty()) {
            val first = puntos.first()
            cronologia.add(
                EventoCronologia(
                    id = "start_${first.ts.seconds}",
                    tipo = TipoEventoCronologia.INICIO_JORNADA,
                    titulo = "Inicio de rastreo en ruta",
                    subtitulo = "Batería inicial: ${first.bat}%",
                    timestampMs = first.ts.seconds * 1000L,
                    latLng = LatLng(first.lat, first.lng),
                    colorHex = 0xFF0077CC
                )
            )
        }

        val floatRes = FloatArray(1)
        for (i in puntos.indices) {
            val p = puntos[i]
            val pMs = p.ts.seconds * 1000L
            val pLatLng = LatLng(p.lat, p.lng)
            if (p.vel > vMax) vMax = p.vel

            // 1. Mock GPS
            if (p.isMock || p.st == "MOCK_DETECTED") {
                if (pMs - ultimoMockMs > 30_000L) {
                    ultimoMockMs = pMs
                    mockGpsCount++
                    incidencias.add(Incidencia("GPS_SIMULADO", pLatLng, "Ubicación simulada (Mock GPS)", pMs))
                    cronologia.add(
                        EventoCronologia(
                            id = "mock_$pMs",
                            tipo = TipoEventoCronologia.GPS_SIMULADO,
                            titulo = "GPS Simulado detectado",
                            subtitulo = "Bloqueo antifraude activado",
                            timestampMs = pMs,
                            latLng = pLatLng,
                            colorHex = 0xFF8E24AA
                        )
                    )
                }
            }

            // 2. Excesos de velocidad agrupados
            if (p.vel > limitSpeed) {
                if (excesoInicioMs == 0L) {
                    excesoInicioMs = pMs
                    excesoFinMs = pMs
                    excesoPicoVel = p.vel
                    excesoPicoLatLng = pLatLng
                } else {
                    excesoFinMs = pMs
                    if (p.vel > excesoPicoVel) {
                        excesoPicoVel = p.vel
                        excesoPicoLatLng = pLatLng
                    }
                }
            } else if (excesoInicioMs > 0L && (pMs - excesoFinMs) > 25_000L) {
                cerrarTramoExcesoSiAbierto()
            }

            // 3. Frenones, Acelerones y Baches/Topes (en vivo desde LocationService + retroactivo calibrado por Δv/Δt)
            if (p.st == "HARD_BRAKE" && pMs - ultimoFrenonMs > 10_000L) {
                ultimoFrenonMs = pMs
                frenonesCount++
                val desc = "Frenón brusco registrado (${p.vel.toInt()} km/h)"
                incidencias.add(Incidencia("FRENON_BRUSCO", pLatLng, desc, pMs))
                cronologia.add(
                    EventoCronologia(
                        id = "brake_$pMs",
                        tipo = TipoEventoCronologia.FRENON_BRUSCO,
                        titulo = "Frenón brusco",
                        subtitulo = "Velocidad de corte: ${p.vel.toInt()} km/h",
                        timestampMs = pMs,
                        latLng = pLatLng,
                        colorHex = 0xFFE65100
                    )
                )
            } else if (p.st == "HARD_ACCEL" && pMs - ultimoAceleronMs > 10_000L) {
                ultimoAceleronMs = pMs
                aceleronesCount++
                val desc = "Acelerón brusco registrado (${p.vel.toInt()} km/h)"
                incidencias.add(Incidencia("ACELERON_BRUSCO", pLatLng, desc, pMs))
                cronologia.add(
                    EventoCronologia(
                        id = "accel_$pMs",
                        tipo = TipoEventoCronologia.ACELERON_BRUSCO,
                        titulo = "Acelerón brusco",
                        subtitulo = "Velocidad alcanzada: ${p.vel.toInt()} km/h",
                        timestampMs = pMs,
                        latLng = pLatLng,
                        colorHex = 0xFFF57C00
                    )
                )
            } else if (p.st == "BUMP_DETECTED" && pMs - ultimoBacheMs > 10_000L) {
                ultimoBacheMs = pMs
                bachesTopesCount++
                if (p.vel >= 35.0) bachesAltaVelCount++
                val desc = "Impacto por bache o tope (${p.vel.toInt()} km/h)"
                incidencias.add(Incidencia("BACHE_O_TOPE", pLatLng, desc, pMs))
                cronologia.add(
                    EventoCronologia(
                        id = "bump_$pMs",
                        tipo = TipoEventoCronologia.BACHE_O_TOPE,
                        titulo = "Impacto por bache / tope",
                        subtitulo = "Velocidad al impacto: ${p.vel.toInt()} km/h",
                        timestampMs = pMs,
                        latLng = pLatLng,
                        colorHex = 0xFFF9A825
                    )
                )
            } else if (i > 0) {
                val prev = puntos[i - 1]
                val dtSeg = (p.ts.seconds - prev.ts.seconds).toDouble()
                val accOk = (p.acc in 0.1f..20f || p.acc == 0f) && (prev.acc in 0.1f..20f || prev.acc == 0f)
                if (accOk && dtSeg in 1.0..4.5) {
                    val dv = p.vel - prev.vel
                    val tasa = dv / dtSeg
                    if (dv <= -20.0 && tasa <= -12.5 && (pMs - ultimoFrenonMs) > 15_000L) {
                        ultimoFrenonMs = pMs
                        frenonesCount++
                        val desc = "Frenón: ${prev.vel.toInt()} → ${p.vel.toInt()} km/h en ${dtSeg.toInt()}s"
                        incidencias.add(Incidencia("FRENON_BRUSCO", pLatLng, desc, pMs))
                        cronologia.add(
                            EventoCronologia(
                                id = "brake_retro_$pMs",
                                tipo = TipoEventoCronologia.FRENON_BRUSCO,
                                titulo = "Frenón brusco",
                                subtitulo = "${prev.vel.toInt()} → ${p.vel.toInt()} km/h en ${dtSeg.toInt()}s",
                                timestampMs = pMs,
                                latLng = pLatLng,
                                colorHex = 0xFFE65100
                            )
                        )
                    } else if (dv >= 20.0 && tasa >= 11.5 && (pMs - ultimoAceleronMs) > 15_000L) {
                        ultimoAceleronMs = pMs
                        aceleronesCount++
                        val desc = "Acelerón: ${prev.vel.toInt()} → ${p.vel.toInt()} km/h en ${dtSeg.toInt()}s"
                        incidencias.add(Incidencia("ACELERON_BRUSCO", pLatLng, desc, pMs))
                        cronologia.add(
                            EventoCronologia(
                                id = "accel_retro_$pMs",
                                tipo = TipoEventoCronologia.ACELERON_BRUSCO,
                                titulo = "Acelerón brusco",
                                subtitulo = "${prev.vel.toInt()} → ${p.vel.toInt()} km/h en ${dtSeg.toInt()}s",
                                timestampMs = pMs,
                                latLng = pLatLng,
                                colorHex = 0xFFF57C00
                            )
                        )
                    }
                }
            }

            // 4. Segmentos de polilínea por velocidad (compactando vértices redundantes < 4.5m en parado)
            val color = when {
                p.vel > limitSpeed -> 0xFFFF1744.toInt().toLong()
                p.vel > 50.0 -> 0xFFFFD600.toInt().toLong()
                p.vel < 5.0 -> 0xFF9E9E9E.toInt().toLong()
                else -> 0xFF00E676.toInt().toLong()
            }

            if (lastColorValue == null) {
                lastColorValue = color
                currentPoints.add(pLatLng)
            } else if (color == lastColorValue) {
                val ultimoSeg = currentPoints.last()
                Location.distanceBetween(ultimoSeg.latitude, ultimoSeg.longitude, pLatLng.latitude, pLatLng.longitude, floatRes)
                if (floatRes[0] >= 4.5f || (i == puntos.lastIndex && floatRes[0] > 0.1f)) {
                    currentPoints.add(pLatLng)
                }
            } else {
                val puntoUnion = currentPoints.last()
                if (currentPoints.size >= 2) segments.add(PolylineSegment(currentPoints.toList(), lastColorValue))
                currentPoints = mutableListOf(puntoUnion, pLatLng)
                lastColorValue = color
            }

            // 5. Distancia y tiempo en movimiento vs detenido
            if (i > 0) {
                val prev = puntos[i - 1]
                Location.distanceBetween(prev.lat, prev.lng, p.lat, p.lng, floatRes)
                if (floatRes[0] < 5000f) distTotalKm += floatRes[0] / 1000.0
                val dt = (p.ts.seconds - prev.ts.seconds).coerceIn(0L, 1800L)
                if (p.vel >= 3.5 || prev.vel >= 3.5) tiempoMovimientoSeg += dt else tiempoDetenidoSeg += dt
            }
        }
        cerrarTramoExcesoSiAbierto()
        if (currentPoints.size >= 2 && lastColorValue != null) {
            segments.add(PolylineSegment(currentPoints.toList(), lastColorValue!!))
        }

        if (puntos.size >= 2) {
            val last = puntos.last()
            cronologia.add(
                EventoCronologia(
                    id = "end_${last.ts.seconds}",
                    tipo = TipoEventoCronologia.FIN_JORNADA,
                    titulo = "Última posición registrada",
                    subtitulo = "Batería final: ${last.bat}% • ${"%.1f".format(distTotalKm)} km",
                    timestampMs = last.ts.seconds * 1000L,
                    latLng = LatLng(last.lat, last.lng),
                    colorHex = 0xFF2E7D32
                )
            )
        }

        // 6. Clustering Espacial de Paradas Reales (Productivas vs Ociosas)
        val clusters = detectarClustersParadas(puntos)
        var paradasOciosasCount = 0
        var paradasProductivasCount = 0

        clusters.forEachIndexed { idx, cl ->
            var clienteCercano: ClienteEntity? = null
            var menorDist = Float.MAX_VALUE
            for (c in clientesRuta) {
                if (c.ubicacionLat == 0.0 && c.ubicacionLon == 0.0) continue
                Location.distanceBetween(cl.latLng.latitude, cl.latLng.longitude, c.ubicacionLat, c.ubicacionLon, floatRes)
                if (floatRes[0] < menorDist) {
                    menorDist = floatRes[0]
                    clienteCercano = c
                }
            }
            val tieneVentaOVentaCercana = ventasRaw.any { v ->
                abs(v.fechaMs - cl.inicioMs) <= 15 * 60_000L ||
                        (v.fechaMs in (cl.inicioMs - 300_000L)..(cl.finMs + 300_000L))
            } || visitasAudit.any { va ->
                va.horaLlegadaMs in (cl.inicioMs - 300_000L)..(cl.finMs + 300_000L)
            }

            val cercaCliente = clienteCercano != null && menorDist <= 75f
            val esProductiva = cercaCliente || tieneVentaOVentaCercana

            if (esProductiva && cl.duracionMin >= 2) {
                paradasProductivasCount++
                paradas.add(
                    ParadaDetectada(
                        id = "parada_prod_$idx",
                        latLng = cl.latLng,
                        inicioMs = cl.inicioMs,
                        finMs = cl.finMs,
                        duracionMin = cl.duracionMin,
                        esProductiva = true,
                        clienteCercanoNombre = clienteCercano?.nombreNegocio,
                        distanciaClienteMetros = if (menorDist < 10_000f) menorDist else null
                    )
                )
            } else if (!esProductiva && cl.duracionMin >= 8) {
                paradasOciosasCount++
                paradas.add(
                    ParadaDetectada(
                        id = "parada_ociosa_$idx",
                        latLng = cl.latLng,
                        inicioMs = cl.inicioMs,
                        finMs = cl.finMs,
                        duracionMin = cl.duracionMin,
                        esProductiva = false,
                        clienteCercanoNombre = clienteCercano?.nombreNegocio,
                        distanciaClienteMetros = if (menorDist < 10_000f) menorDist else null
                    )
                )
                val durParadaTxt = formatearMinutos(cl.duracionMin.toLong())
                val desc = "Parada ociosa de $durParadaTxt (a ${if (menorDist < 10_000f) "${menorDist.toInt()}m" else ">1km"} de clientes)"
                incidencias.add(Incidencia("PARADA_LARGA", cl.latLng, desc, cl.inicioMs))
                cronologia.add(
                    EventoCronologia(
                        id = "idle_$idx",
                        tipo = TipoEventoCronologia.PARADA_OCIOSA,
                        titulo = "Parada ociosa ($durParadaTxt)",
                        subtitulo = "Sin actividad comercial cercana",
                        timestampMs = cl.inicioMs,
                        latLng = cl.latLng,
                        colorHex = 0xFFFF9800
                    )
                )
            }
        }

        // 7. Auditoría de Ventas ("Detector de Ventas Fantasma")
        val ventasAuditadas = ventasRaw.map { v ->
            val visitaAsociada = visitasAudit.find {
                it.ventaIdAsociada == v.id || (it.clienteId.isNotEmpty() && it.clienteId == v.clienteId && abs(it.horaLlegadaMs - v.fechaMs) <= 20 * 60_000L)
            }
            val permanenciaEf = when {
                v.permanenciaSeg > 0L -> v.permanenciaSeg
                visitaAsociada != null && visitaAsociada.tiempoPermanenciaSeg > 0L -> visitaAsociada.tiempoPermanenciaSeg
                else -> estimarPermanenciaDesdeRastro(puntos, v.fechaMs, v.tiendaLatLng ?: v.latLng)
            }
            val velAlCobrar = buscarVelocidadCercana(puntos, v.fechaMs)
            val distReal = when {
                v.distanciaMetros >= 0f -> v.distanciaMetros
                !v.sinGpsVenta && v.tiendaLatLng != null -> {
                    Location.distanceBetween(v.latLng.latitude, v.latLng.longitude, v.tiendaLatLng.latitude, v.tiendaLatLng.longitude, floatRes)
                    floatRes[0]
                }
                else -> -1f
            }

            var riesgo = 0
            val razones = mutableListOf<String>()
            val esSinVenta = v.total == 0.0 && !v.motivoVisita.isNullOrBlank()
            val esTiendaCerrada = esSinVenta && v.motivoVisita.contains("cerrad", ignoreCase = true)

            if (v.alertaMockGps) {
                riesgo += 60
                razones.add("GPS simulado detectado")
            }
            if (distReal > 50f) {
                if (v.fotoEvidenciaUrl.isNullOrBlank()) {
                    riesgo += 40
                    razones.add(if (esSinVenta) "No venta a ${distReal.toInt()}m sin foto" else "Cobro a ${distReal.toInt()}m sin foto")
                } else {
                    riesgo += 15
                    razones.add("Fuera de rango (${distReal.toInt()}m) con foto")
                }
            } else if (v.fueraDeRango && distReal < 0f && !v.sinGpsVenta) {
                riesgo += 20
                razones.add("Marcada fuera de rango")
            }

            // En visitas sin venta, la fotografía es obligatoria en todos los motivos
            if (esSinVenta && v.fotoEvidenciaUrl.isNullOrBlank() && distReal <= 50f && !v.sinGpsVenta) {
                riesgo += 25
                razones.add("No venta sin fotografía de evidencia")
            }

            // Permanencia: en "Tienda cerrada" es normal detenerse pocos segundos para tomar foto e irse
            if (!esTiendaCerrada) {
                if (permanenciaEf in 1L..34L) {
                    if (esSinVenta && !v.fotoEvidenciaUrl.isNullOrBlank() && !v.fueraDeRango) {
                        riesgo += 10
                        razones.add("Estancia breve en no venta (${permanenciaEf}s)")
                    } else {
                        riesgo += 30
                        razones.add("Permanencia muy corta (${permanenciaEf}s)")
                    }
                } else if (permanenciaEf in 35L..59L) {
                    if (!esSinVenta) {
                        riesgo += 15
                        razones.add("Permanencia menor a 60s (${permanenciaEf}s)")
                    }
                } else if (permanenciaEf == 0L && visitaAsociada == null && v.estado != "CANCELADA") {
                    if (!(esSinVenta && !v.fotoEvidenciaUrl.isNullOrBlank() && !v.fueraDeRango)) {
                        riesgo += 20
                        razones.add("Sin estancia previa detectada")
                    }
                }
            }

            if (velAlCobrar > 12.0) {
                riesgo += 25
                razones.add(if (esSinVenta) "Registro en movimiento (${velAlCobrar.toInt()} km/h)" else "Cobro en movimiento (${velAlCobrar.toInt()} km/h)")
            }
            if (v.alertaTiempo) {
                riesgo += 25
                razones.add("Reloj del dispositivo alterado")
            }
            if (v.sinGpsVenta) {
                if (v.fotoEvidenciaUrl.isNullOrBlank() && visitaAsociada == null) {
                    riesgo += 30
                    razones.add(if (esSinVenta) "No venta sin GPS ni foto" else "Sin GPS al cobrar ni foto")
                } else {
                    riesgo += 15
                    razones.add("Sin señal GPS (con respaldo)")
                }
            }

            val scoreFinal = riesgo.coerceIn(0, 100)
            val nivel = when {
                scoreFinal >= 45 -> NivelRiesgoVenta.POSIBLE_FANTASMA
                scoreFinal >= 20 -> NivelRiesgoVenta.REVISAR
                else -> NivelRiesgoVenta.VERIFICADA
            }

            val esFueraDeItinerario = v.fueraDeItinerario || (
                if (idsProgramadosItinerario.isNotEmpty()) {
                    v.clienteId.isNotBlank() && v.clienteId !in idsProgramadosItinerario
                } else {
                    v.esDeOtraRuta
                }
            )

            val vAudit = v.copy(
                distanciaMetros = distReal,
                permanenciaSeg = permanenciaEf,
                velocidadAlCobrarKmh = velAlCobrar,
                scoreRiesgo = scoreFinal,
                nivelRiesgo = nivel,
                razonesRiesgo = razones,
                fueraDeItinerario = esFueraDeItinerario
            )

            // Agregar a cronología
            val colorEvt = when {
                vAudit.estado == "CANCELADA" -> 0xFF757575
                vAudit.nivelRiesgo == NivelRiesgoVenta.POSIBLE_FANTASMA -> 0xFFE30613
                vAudit.nivelRiesgo == NivelRiesgoVenta.REVISAR -> 0xFFFF9800
                else -> 0xFF2E7D32
            }
            val tituloEvt = when {
                vAudit.estado == "CANCELADA" -> "Anulada: ${vAudit.clienteNombre}"
                esSinVenta -> "Sin venta: ${vAudit.clienteNombre}"
                else -> "Venta ${"$"}${"%.0f".format(vAudit.total)} • ${vAudit.clienteNombre}"
            }
            val subEvt = buildString {
                if (esSinVenta) append("Motivo: ${vAudit.motivoVisita}")
                else append(if (vAudit.nivelRiesgo == NivelRiesgoVenta.POSIBLE_FANTASMA) "⚠️ Posible fantasma" else if (vAudit.nivelRiesgo == NivelRiesgoVenta.REVISAR) "Revisar" else "✓ Verificada")
                if (vAudit.fueraDeItinerario) {
                    val tagOrigen = if (vAudit.esDeOtraRuta) "Otra ruta" else "Otro día"
                    val destino = vAudit.clienteItinerarios.take(2).joinToString(", ")
                        .ifBlank { vAudit.clienteRutaId ?: "Sin itinerario" }
                    append(" • $tagOrigen ($destino)")
                }
                if (vAudit.permanenciaSeg > 0) append(" • ${formatearSegundos(vAudit.permanenciaSeg)}")
                if (vAudit.distanciaMetros >= 0f) append(" • ${vAudit.distanciaMetros.toInt()}m")
            }

            cronologia.add(
                EventoCronologia(
                    id = "venta_${vAudit.id}",
                    tipo = if (esSinVenta) TipoEventoCronologia.VISITA_SIN_VENTA else TipoEventoCronologia.VENTA,
                    titulo = tituloEvt,
                    subtitulo = subEvt,
                    detalleExtra = vAudit.razonesRiesgo.joinToString(" • ").ifBlank { null },
                    timestampMs = vAudit.fechaMs,
                    latLng = vAudit.latLng,
                    colorHex = colorEvt,
                    ventaId = vAudit.id,
                    nivelRiesgo = vAudit.nivelRiesgo
                )
            )

            vAudit
        }

        // Visitas de paso rápido o sin venta vinculada registradas por VisitDetectionEngine
        visitasAudit.forEach { va ->
            val yaTieneVenta = ventasAuditadas.any {
                it.id == va.ventaIdAsociada || (va.clienteId.isNotEmpty() && it.clienteId == va.clienteId && abs(it.fechaMs - va.horaLlegadaMs) <= 20 * 60_000L)
            }
            if (!yaTieneVenta) {
                val visitaFueraItin = idsProgramadosItinerario.isNotEmpty() &&
                    va.clienteId.isNotBlank() &&
                    va.clienteId !in idsProgramadosItinerario
                cronologia.add(
                    EventoCronologia(
                        id = "va_${va.id}",
                        tipo = TipoEventoCronologia.VISITA_SOLO_PASO,
                        titulo = if (va.estado == "COMPLETADA") "Visita sin ticket: ${va.clienteNombre}" else "Paso rápido: ${va.clienteNombre}",
                        subtitulo = buildString {
                            append("Estancia ${formatearSegundos(va.tiempoPermanenciaSeg)} • Dist ${va.distanciaMinimaMetros.toInt()}m • ${va.tipoValidacion}")
                            if (visitaFueraItin) append(" • No programado hoy")
                        },
                        timestampMs = va.horaLlegadaMs,
                        latLng = va.latLng,
                        colorHex = if (va.estado == "COMPLETADA") 0xFF0077CC else 0xFF9E9E9E
                    )
                )
            }
        }

        // 8. Score de Conducción (0..100) normalizado por distancia/jornada con tope por categoría
        //    Evita que rutas largas o picos en una sola categoría desplomen el score artificialmente a 0/100.
        val tTotalMin = if (puntos.size > 1) ((puntos.last().ts.seconds - puntos.first().ts.seconds) / 60L).coerceAtLeast(0L) else 0L
        val escalaPor50Km = (distTotalKm.coerceAtLeast(15.0) / 50.0)
        val escalaJornada8h = ((tTotalMin / 60.0).coerceAtLeast(4.0) / 8.0)

        fun descuentoCurva(conteo: Double, pesoMax: Double, escalaRef: Double, k: Double): Double {
            if (conteo <= 0.0) return 0.0
            val tasa = conteo / escalaRef.coerceAtLeast(0.3)
            return pesoMax * (1.0 - exp(-tasa / k))
        }

        val penVelocidad = descuentoCurva(excesosSeveridadSum, pesoMax = 35.0, escalaRef = escalaPor50Km, k = 6.0)
        val penFrenones = descuentoCurva(frenonesCount.toDouble(), pesoMax = 25.0, escalaRef = escalaPor50Km, k = 5.0)
        val penAcelerones = descuentoCurva(aceleronesCount.toDouble(), pesoMax = 15.0, escalaRef = escalaPor50Km, k = 6.0)
        val penParadas = descuentoCurva(paradasOciosasCount.toDouble(), pesoMax = 15.0, escalaRef = escalaJornada8h, k = 4.0)
        val penBaches = descuentoCurva(bachesAltaVelCount.toDouble(), pesoMax = 10.0, escalaRef = escalaPor50Km, k = 5.0)
        val penMock = when {
            mockGpsCount >= 2 -> 50.0
            mockGpsCount == 1 -> 35.0
            else -> 0.0
        }

        val penalizacionTotal = penVelocidad + penFrenones + penAcelerones + penParadas + penBaches + penMock
        val scoreManejo = (100.0 - penalizacionTotal).roundToInt().coerceIn(0, 100)
        val resConduccion = ResumenConduccion(
            scoreManejo = scoreManejo,
            limiteVelocidadKmh = limitSpeed,
            excesosCount = excesosCount,
            frenonesCount = frenonesCount,
            aceleronesCount = aceleronesCount,
            bachesTopesCount = bachesTopesCount,
            paradasOciosasCount = paradasOciosasCount,
            paradasProductivasCount = paradasProductivasCount,
            mockGpsCount = mockGpsCount,
            tiempoMovimientoMin = tiempoMovimientoSeg / 60L,
            tiempoDetenidoMin = tiempoDetenidoSeg / 60L,
            bateriaInicio = puntos.firstOrNull()?.bat ?: -1,
            bateriaFin = puntos.lastOrNull()?.bat ?: -1
        )

        val ventasValidas = ventasAuditadas.filter { !it.estado.equals("CANCELADA", ignoreCase = true) && it.total > 0.0 }
        val totalDinero = ventasValidas.sumOf { it.total }
        val promedioPerm = ventasAuditadas.map { it.permanenciaSeg }.filter { it > 0 }.let {
            if (it.isEmpty()) 0L else it.average().toLong()
        }

        val idsOmitidos = clientesOmitidos.map { it.clienteId }.toSet()
        val idsAtendidosProgramados = idsProgramadosItinerario - idsOmitidos
        val atendidosItinerario = idsAtendidosProgramados.size
        val atendidosConVentaItinerario = ventasValidas
            .map { it.clienteId }
            .filter { it.isNotBlank() && it in idsAtendidosProgramados }
            .toSet()
            .size
        val atendidosSinVentaItinerario = (atendidosItinerario - atendidosConVentaItinerario).coerceAtLeast(0)

        val ventasFuera = ventasAuditadas.filter { it.fueraDeItinerario && !it.estado.equals("CANCELADA", ignoreCase = true) }
        val ventaItinerarioDinero = ventasValidas.filter { !it.fueraDeItinerario }.sumOf { it.total }
        val ventaFueraItinerarioDinero = ventasValidas.filter { it.fueraDeItinerario }.sumOf { it.total }
        val clientesFueraPorClave = ventasFuera.groupBy { it.clienteId.ifBlank { it.clienteNombre } }
        val fueraClientesUnicos = clientesFueraPorClave.size
        val fueraOtraRutaUnicos = clientesFueraPorClave.values.count { lista -> lista.any { it.esDeOtraRuta } }
        val fueraOtroDiaUnicos = (fueraClientesUnicos - fueraOtraRutaUnicos).coerceAtLeast(0)

        val resComercial = ResumenComercial(
            ventaTotalDinero = totalDinero,
            ticketsCount = ventasValidas.size,
            ticketPromedio = if (ventasValidas.isNotEmpty()) totalDinero / ventasValidas.size else 0.0,
            canceladasCount = ventasAuditadas.count { it.estado.equals("CANCELADA", ignoreCase = true) },
            visitasSinVentaCount = ventasAuditadas.count { it.total == 0.0 && !it.motivoVisita.isNullOrBlank() },
            verificadasCount = ventasAuditadas.count { it.nivelRiesgo == NivelRiesgoVenta.VERIFICADA },
            revisarCount = ventasAuditadas.count { it.nivelRiesgo == NivelRiesgoVenta.REVISAR },
            fantasmasCount = ventasAuditadas.count { it.nivelRiesgo == NivelRiesgoVenta.POSIBLE_FANTASMA },
            itinerarioDiaNombre = itinerarioDiaNombre,
            programadosItinerarioCount = totalProgramadosItinerario,
            atendidosItinerarioCount = atendidosItinerario,
            atendidosConVentaItinerarioCount = atendidosConVentaItinerario,
            atendidosSinVentaItinerarioCount = atendidosSinVentaItinerario,
            omitidosCount = clientesOmitidos.size,
            fueraDeItinerarioCount = ventasAuditadas.count { it.fueraDeItinerario },
            fueraDeItinerarioClientesCount = fueraClientesUnicos,
            fueraDeOtraRutaCount = fueraOtraRutaUnicos,
            fueraDeOtroDiaCount = fueraOtroDiaUnicos,
            ventaItinerarioDinero = ventaItinerarioDinero,
            ventaFueraItinerarioDinero = ventaFueraItinerarioDinero,
            tiempoPromedioPermanenciaSeg = promedioPerm
        )

        val segmentosVisuales = compactarSegmentosVisuales(segments)

        return ResultadoAnalisis(
            segments = segmentosVisuales,
            incidencias = incidencias,
            paradas = paradas,
            ventasAuditadas = ventasAuditadas,
            cronologia = cronologia.sortedBy { it.timestampMs },
            resumenConduccion = resConduccion,
            resumenComercial = resComercial,
            distTotalKm = distTotalKm,
            vMax = vMax,
            tTotalMin = tTotalMin
        )
    }

    /**
     * Compacta únicamente los segmentos visuales para Google Maps (fusionando consecutivos del mismo color
     * y aplicando simplificación Douglas-Peucker suave de 3.5 m). No modifica uiState.puntos ni métricas.
     */
    private fun compactarSegmentosVisuales(rawSegments: List<PolylineSegment>): List<PolylineSegment> {
        if (rawSegments.isEmpty()) return emptyList()

        val fusionados = ArrayList<PolylineSegment>(rawSegments.size)
        for (seg in rawSegments) {
            if (seg.points.size < 2) continue
            val prev = fusionados.lastOrNull()
            if (prev != null && prev.color == seg.color) {
                val merged = ArrayList<LatLng>(prev.points.size + seg.points.size)
                merged.addAll(prev.points)
                val firstNew = seg.points.first()
                if (prev.points.last() == firstNew) {
                    merged.addAll(seg.points.subList(1, seg.points.size))
                } else {
                    merged.addAll(seg.points)
                }
                fusionados[fusionados.lastIndex] = PolylineSegment(merged, prev.color)
            } else {
                fusionados.add(seg)
            }
        }

        return fusionados.map { seg ->
            if (seg.points.size <= 4) seg
            else PolylineSegment(simplificarPuntosVisuales(seg.points, 3.5), seg.color)
        }
    }

    private fun simplificarPuntosVisuales(points: List<LatLng>, toleranceMeters: Double): List<LatLng> {
        val n = points.size
        if (n <= 2) return points

        val keep = BooleanArray(n)
        keep[0] = true
        keep[n - 1] = true

        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to (n - 1))

        while (stack.isNotEmpty()) {
            val (startIdx, endIdx) = stack.removeLast()
            var maxDist = -1.0
            var maxIdx = -1
            val a = points[startIdx]
            val b = points[endIdx]

            for (i in (startIdx + 1) until endIdx) {
                val d = distanciaPerpendicularMetros(points[i], a, b)
                if (d > maxDist) {
                    maxDist = d
                    maxIdx = i
                }
            }

            if (maxDist > toleranceMeters && maxIdx != -1) {
                keep[maxIdx] = true
                stack.addLast(startIdx to maxIdx)
                stack.addLast(maxIdx to endIdx)
            }
        }

        val result = ArrayList<LatLng>(n)
        for (i in 0 until n) {
            if (keep[i]) result.add(points[i])
        }
        return result
    }

    private fun distanciaPerpendicularMetros(p: LatLng, a: LatLng, b: LatLng): Double {
        val cosLat = kotlin.math.cos(Math.toRadians((a.latitude + b.latitude) * 0.5))
        val metersPerDegLat = 111_320.0
        val metersPerDegLng = 111_320.0 * cosLat

        val px = (p.longitude - a.longitude) * metersPerDegLng
        val py = (p.latitude - a.latitude) * metersPerDegLat
        val bx = (b.longitude - a.longitude) * metersPerDegLng
        val by = (b.latitude - a.latitude) * metersPerDegLat

        val lenSq = bx * bx + by * by
        if (lenSq <= 1e-6) return kotlin.math.hypot(px, py)
        val t = ((px * bx + py * by) / lenSq).coerceIn(0.0, 1.0)
        val projX = t * bx
        val projY = t * by
        return kotlin.math.hypot(px - projX, py - projY)
    }

    private data class ClusterParada(
        val latLng: LatLng,
        val inicioMs: Long,
        val finMs: Long,
        val duracionMin: Int
    )

    private fun detectarClustersParadas(puntos: List<PuntoHistorial>): List<ClusterParada> {
        if (puntos.size < 2) return emptyList()
        val result = mutableListOf<ClusterParada>()
        val dist = FloatArray(1)

        var anchor = puntos[0]
        var lastInCluster = puntos[0]
        var enCluster = anchor.vel < 3.5

        for (i in 1 until puntos.size) {
            val p = puntos[i]
            Location.distanceBetween(anchor.lat, anchor.lng, p.lat, p.lng, dist)
            val dtGapMin = ((p.ts.seconds - lastInCluster.ts.seconds) / 60).toInt()

            if (enCluster && dist[0] <= 40f && p.vel < 4.5) {
                lastInCluster = p
            } else if (dist[0] <= 55f && dtGapMin >= 5) {
                // Hubo pérdida de señal en el mismo lugar (ej. dentro de local)
                lastInCluster = p
                enCluster = true
            } else {
                if (enCluster) {
                    val durMin = ((lastInCluster.ts.seconds - anchor.ts.seconds) / 60).toInt()
                    if (durMin >= 3) {
                        result.add(
                            ClusterParada(
                                latLng = LatLng(anchor.lat, anchor.lng),
                                inicioMs = anchor.ts.seconds * 1000L,
                                finMs = lastInCluster.ts.seconds * 1000L,
                                duracionMin = durMin
                            )
                        )
                    }
                }
                anchor = p
                lastInCluster = p
                enCluster = p.vel < 3.5
            }
        }
        if (enCluster) {
            val durMin = ((lastInCluster.ts.seconds - anchor.ts.seconds) / 60).toInt()
            if (durMin >= 3) {
                result.add(
                    ClusterParada(
                        latLng = LatLng(anchor.lat, anchor.lng),
                        inicioMs = anchor.ts.seconds * 1000L,
                        finMs = lastInCluster.ts.seconds * 1000L,
                        duracionMin = durMin
                    )
                )
            }
        }
        return result
    }

    private fun buscarVelocidadCercana(puntos: List<PuntoHistorial>, fechaMs: Long): Double {
        if (puntos.isEmpty() || fechaMs <= 0L) return 0.0
        val targetSec = fechaMs / 1000L
        val masCercano = puntos.minByOrNull { abs(it.ts.seconds - targetSec) } ?: return 0.0
        return if (abs(masCercano.ts.seconds - targetSec) <= 90L) masCercano.vel else 0.0
    }

    private fun estimarPermanenciaDesdeRastro(puntos: List<PuntoHistorial>, fechaMs: Long, referencia: LatLng): Long {
        if (puntos.isEmpty() || fechaMs <= 0L || (referencia.latitude == 0.0 && referencia.longitude == 0.0)) return 0L
        val targetSec = fechaMs / 1000L
        val dist = FloatArray(1)
        val cercanos = puntos.filter { p ->
            if (abs(p.ts.seconds - targetSec) > 1800L) return@filter false
            Location.distanceBetween(p.lat, p.lng, referencia.latitude, referencia.longitude, dist)
            dist[0] <= 55f
        }
        if (cercanos.size < 2) return 0L
        return (cercanos.last().ts.seconds - cercanos.first().ts.seconds).coerceAtLeast(0L)
    }
}

fun formatearSegundos(seg: Long): String {
    val s = seg.coerceAtLeast(0L)
    if (s < 60L) return "${s}s"
    val totalMins = s / 60L
    val restSeg = s % 60L
    if (totalMins < 60L) {
        return if (restSeg > 0L) "${totalMins}m ${restSeg}s" else "${totalMins}m"
    }
    val horas = totalMins / 60L
    val restMin = totalMins % 60L
    return if (restMin > 0L) String.format(Locale.US, "%dh %02dm", horas, restMin) else "${horas}h"
}

fun formatearMinutos(minutos: Long): String {
    val m = minutos.coerceAtLeast(0L)
    if (m < 60L) return "$m min"
    val horas = m / 60L
    val restMin = m % 60L
    return if (restMin > 0L) String.format(Locale.US, "%dh %02dm", horas, restMin) else "${horas}h"
}

fun formatearMinutosCorto(minutos: Long): String {
    val m = minutos.coerceAtLeast(0L)
    if (m < 60L) return "${m}m"
    val horas = m / 60L
    val restMin = m % 60L
    return if (restMin > 0L) String.format(Locale.US, "%dh %02dm", horas, restMin) else "${horas}h"
}

class HistorialRutaViewModelFactory(private val repositoryRuta: RepositoryRuta) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return HistorialRutaViewModel(repositoryRuta) as T
    }
}
