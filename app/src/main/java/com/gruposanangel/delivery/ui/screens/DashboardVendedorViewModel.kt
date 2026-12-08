package com.gruposanangel.delivery.ui.screens

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.gruposanangel.delivery.data.RepositoryInventario
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.VentaRepository
import com.gruposanangel.delivery.data.GastoEntity
import com.gruposanangel.delivery.data.RepositoryGasto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

data class DashboardVendedorUiState(
    val isLoading: Boolean = false,
    val enRuta: Boolean = false,
    val horaInicioRuta: Long? = null,
    val tiempoTranscurrido: String = "00:00:00",
    val ventaDia: Double = 0.0,
    val clientesDia: Int = 0,
    val totalVisitasDia: Int = 0,
    val efectividadDia: Double = 0.0,
    val ticketPromedioDia: Double = 0.0,
    val ventaSemana: Double = 0.0,
    val ventaBloque: Double = 0.0,
    val ventasPorDiaSemana: List<Double> = listOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0), // L, M, M, J, V, S
    val metaSemanalRuta: Double = 30000.0,
    val metaDia: Double = 5000.0,
    val metaPiezasFrituras: Int = 200, // 🔥 Nueva: Meta de piezas para Frituras
    val nombreVendedor: String = "",
    val photoUrl: String = "",
    val puestoTrabajo: String? = null,
    val rutaNombre: String = "Ruta General",
    val valorInventario: Double = 0.0,
    val ventasHoy: List<com.gruposanangel.delivery.data.VentaEntity> = emptyList(),
    val gastosHoy: List<Gasto> = emptyList(),
    val totalGastosHoy: Double = 0.0,
    val sueldoBaseConfig: Double = 300.0,
    val comisionPctConfig: Double = 3.0,
    val perfilesVenta: List<com.gruposanangel.delivery.data.PerfilVenta> = emptyList(),
    val ventasPorPerfil: List<PerfilBreakdown> = emptyList(),
    val fechaInicio: Long = 0L, // 🔥 Inicializar en 0 para disparar carga por defecto
    val fechaFin: Long = 0L,
    val numDiasFiltro: Int = 1,
    val error: String? = null,
    val isRefreshing: Boolean = false,
    // 🎯 META INTELIGENTE (metas_proyectadas). null = no hay meta inteligente proyectada
    val metaPeriodoInteligente: Double? = null,           // Suma del día/periodo seleccionado
    val metasDiaSemanaInteligente: List<Double>? = null,  // Lun..Sáb de la semana actual
    val metaSemanaInteligente: Double? = null,            // Meta semanal de la semana actual
    val metaInteligenteCargada: Boolean = false
)

data class PerfilBreakdown(
    val id: String,
    val nombre: String,
    val total: Double,
    val totalPiezas: Int = 0 // 🔥 Nuevo: Conteo de unidades físicas
)

data class Gasto(
    val id: String = "",
    val monto: Double = 0.0,
    val categoria: String = "",
    val descripcion: String = "",
    val fecha: Long = 0L,
    val vendedorId: String = "",
    val rutaNombre: String = ""
)

class DashboardVendedorViewModel(
    context: Context? = null,
    private val ventaRepository: VentaRepository,
    private val usuarioRepository: RepositoryUsuario,
    private val inventarioRepository: RepositoryInventario,
    private val gastoRepository: RepositoryGasto,
    private val userId: String
) : ViewModel() {

    // Constructor secundario para compatibilidad
    constructor(
        ventaRepository: VentaRepository,
        usuarioRepository: RepositoryUsuario,
        inventarioRepository: RepositoryInventario,
        gastoRepository: RepositoryGasto,
        userId: String
    ) : this(null, ventaRepository, usuarioRepository, inventarioRepository, gastoRepository, userId)

    @android.annotation.SuppressLint("StaticFieldLeak")
    private val appCtx: Context? = context?.applicationContext
    private val prefs = appCtx?.getSharedPreferences("jornada_vendedor_$userId", Context.MODE_PRIVATE)

    companion object {
        private val sesionUltimaSyncHistorial = java.util.concurrent.ConcurrentHashMap<String, Long>()
        private const val COOLDOWN_HISTORIAL_MS = 15 * 60 * 1000L // 15 min si la base 90d ya está cubierta

        fun limpiarCacheSesion() {
            sesionUltimaSyncHistorial.clear()
        }
    }

    private fun obtenerAhora(): Long {
        val hora = com.gruposanangel.delivery.utilidades.TimeManager.getHoraReal()
        return if (hora > 1704067200000L) hora else System.currentTimeMillis()
    }

    private fun esMismoDia(timeMs1: Long, timeMs2: Long): Boolean {
        if (timeMs1 < 1704067200000L || timeMs2 < 1704067200000L) return false
        val cal1 = Calendar.getInstance().apply { timeInMillis = timeMs1 }
        val cal2 = Calendar.getInstance().apply { timeInMillis = timeMs2 }
        return cal1.get(Calendar.YEAR) == cal2.get(Calendar.YEAR) &&
               cal1.get(Calendar.DAY_OF_YEAR) == cal2.get(Calendar.DAY_OF_YEAR)
    }

    private val _uiState: MutableStateFlow<DashboardVendedorUiState> = run {
        val horaReal = com.gruposanangel.delivery.utilidades.TimeManager.getHoraReal()
        val now = if (horaReal > 1704067200000L) horaReal else System.currentTimeMillis()
        val rawEnRuta = prefs?.getBoolean("enRuta", false) ?: false
        val savedHoraInicio = if (prefs?.contains("horaInicioRuta") == true) {
            prefs.getLong("horaInicioRuta", 0L).takeIf { it > 1704067200000L }
        } else null
        
        val calNow = Calendar.getInstance().apply { timeInMillis = now }
        val esHoy = if (savedHoraInicio != null) {
            val calInicio = Calendar.getInstance().apply { timeInMillis = savedHoraInicio }
            calInicio.get(Calendar.YEAR) == calNow.get(Calendar.YEAR) &&
            calInicio.get(Calendar.DAY_OF_YEAR) == calNow.get(Calendar.DAY_OF_YEAR)
        } else false

        val savedEnRuta = rawEnRuta && esHoy

        val initialElapsed = if (savedEnRuta && savedHoraInicio != null) {
            val diff = (now - savedHoraInicio).coerceAtLeast(0L)
            val horas = diff / 3600000
            val minutos = (diff % 3600000) / 60000
            val segundos = (diff % 60000) / 1000
            String.format(Locale.US, "%02d:%02d:%02d", horas, minutos, segundos)
        } else {
            "00:00:00"
        }

        val calHoy = Calendar.getInstance().apply { timeInMillis = now }
        calHoy.set(Calendar.HOUR_OF_DAY, 0); calHoy.set(Calendar.MINUTE, 0); calHoy.set(Calendar.SECOND, 0); calHoy.set(Calendar.MILLISECOND, 0)
        val inicioHoy = calHoy.timeInMillis
        calHoy.set(Calendar.HOUR_OF_DAY, 23); calHoy.set(Calendar.MINUTE, 59); calHoy.set(Calendar.SECOND, 59); calHoy.set(Calendar.MILLISECOND, 999)
        val finHoy = calHoy.timeInMillis

        MutableStateFlow(
            DashboardVendedorUiState(
                enRuta = savedEnRuta,
                horaInicioRuta = if (savedEnRuta) savedHoraInicio else null,
                tiempoTranscurrido = initialElapsed,
                fechaInicio = inicioHoy,
                fechaFin = finHoy,
                numDiasFiltro = 1
            )
        )
    }
    val uiState: StateFlow<DashboardVendedorUiState> = _uiState.asStateFlow()

    private val db = FirebaseFirestore.getInstance()
    private var salesListener: ListenerRegistration? = null
    private var expensesListener: ListenerRegistration? = null
    private var configPagosListener: ListenerRegistration? = null
    private var metaFriturasListener: ListenerRegistration? = null
    private var metasRutasListener: ListenerRegistration? = null
    private var jornadaListener: ListenerRegistration? = null
    private var metaRuta1Cache: Double = 30000.0
    private var metaRuta2Cache: Double = 30000.0
    private val _metaRefreshTick = MutableStateFlow(0)

    init {
        // 🔥 VALIDACIÓN DE CAMBIO DE DÍA AL INICIAR
        val ahora = obtenerAhora()
        val rawEnRuta = prefs?.getBoolean("enRuta", false) ?: false
        val savedHoraInicio = if (prefs?.contains("horaInicioRuta") == true) {
            prefs.getLong("horaInicioRuta", 0L).takeIf { it > 1704067200000L }
        } else null
        if (rawEnRuta && (savedHoraInicio == null || !esMismoDia(savedHoraInicio, ahora))) {
            cerrarJornadaPorCambioDeDia("Cierre automático por cambio de día detectado al iniciar app")
        }

        cargarEstadoJornada()
        iniciarContadorTiempo()
        observarVentasReactivo()
        escucharVentasNube()
        observarGastosLocal() // 🔥 CAMBIO: Observamos Room, no Firestore directo
        cargarDatosPerfil()
        observarInventario()
        escucharConfigPagos()
        escucharMetaFrituras()
        escucharMetasRutas()
        observarMetaInteligente()
        
        // 🔥 Sincronización inteligente del historial (90d si falta base o cambió contexto; incremental 3d si ya está cubierto)
        viewModelScope.launch {
            try {
                gastoRepository.sincronizarPendientes() // Siempre subir gastos pendientes primero (offline-first)

                val hoy = System.currentTimeMillis()
                val cal = Calendar.getInstance().apply {
                    timeInMillis = hoy
                    add(Calendar.DAY_OF_YEAR, -90)
                    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                }
                val inicio90d = cal.timeInMillis

                val usuario = usuarioRepository.obtenerUsuarioLocal(userId) ?: usuarioRepository.obtenerUsuarioActual()
                val puesto = usuario?.puestoTrabajo?.trim()?.uppercase() ?: ""
                val esAdminReal = puesto.contains("CEO") || puesto.contains("GERENTE") ||
                    puesto.contains("SUPERVISOR") || puesto.contains("ADMIN")
                val adminModoVendedor = appCtx
                    ?.getSharedPreferences("admin_prefs", Context.MODE_PRIVATE)
                    ?.getBoolean("admin_modo_vendedor", false) ?: false
                val esAdminEfectivo = esAdminReal && !adminModoVendedor

                val rutaId = usuario?.ultimaRutaId?.takeIf { it.isNotBlank() }
                    ?: usuario?.ultimaRutaNombre.orEmpty()
                val almacenId = usuario?.ultimoAlmacenId?.takeIf { it.isNotBlank() }
                    ?: usuario?.ultimoAlmacenNombre.orEmpty()
                val claveRutaAlmacen = VentaRepository.claveRutaAlmacen(rutaId, almacenId)
                val huellaActual = com.gruposanangel.delivery.SyncManager.construirHuellaContexto(esAdminEfectivo, usuario)
                val claveDashboard = "$userId|$huellaActual|$claveRutaAlmacen"

                val roomTieneVentas = ventaRepository.obtenerVentasPorPeriodo("", inicio90d, hoy + 86_400_000L).isNotEmpty()
                val ctx = appCtx
                val baseMasterCubierta = ctx != null &&
                    usuario != null &&
                    com.gruposanangel.delivery.SyncManager.tieneBase90DiasCubierta(ctx, userId, huellaActual)
                val ultimaSyncMaster = if (baseMasterCubierta && ctx != null) {
                    com.gruposanangel.delivery.SyncManager.obtenerTimestampUltimaSync(ctx, userId)
                } else 0L
                val ultimaSyncSesion = sesionUltimaSyncHistorial[claveDashboard] ?: 0L
                val ultimaRefMs = maxOf(ultimaSyncMaster, ultimaSyncSesion)
                val baseCubierta = roomTieneVentas && (baseMasterCubierta || ultimaSyncSesion > 0L)

                if (baseCubierta && (hoy - ultimaRefMs) < COOLDOWN_HISTORIAL_MS) {
                    Log.d("DashboardVM", "⚡ Base 90d ya cubierta para $claveRutaAlmacen (sin re-descarga redundante)")
                    return@launch
                }

                val inicioSync = if (baseCubierta && ultimaRefMs > 0L) {
                    maxOf(inicio90d, ultimaRefMs - com.gruposanangel.delivery.SyncManager.OVERLAP_MILLIS)
                } else {
                    inicio90d
                }

                ventaRepository.sincronizarVentasPeriodo(userId, inicioSync, hoy)
                gastoRepository.descargarGastosPeriodo(userId, inicioSync, hoy)

                val tieneRed = ctx?.let { c ->
                    runCatching {
                        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                        val net = cm?.activeNetwork
                        val caps = cm?.getNetworkCapabilities(net)
                        caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                    }.getOrDefault(true)
                } ?: true
                if (tieneRed) {
                    sesionUltimaSyncHistorial[claveDashboard] = hoy
                }

                Log.d(
                    "DashboardVM",
                    "Historial de ruta sincronizado (${if (inicioSync > inicio90d) "INC 3d" else "FULL 90d"}) para $claveRutaAlmacen"
                )
            } catch (e: Exception) {
                Log.e("DashboardVM", "Error sync inicial historial", e)
            }
        }
    }

    private fun escucharConfigPagos() {
        configPagosListener?.remove()
        configPagosListener = db.collection("config").document("pagos")
            .addSnapshotListener { snapshot, _ ->
                if (snapshot != null && snapshot.exists()) {
                    val sueldo = snapshot.getDouble("sueldo_base") ?: 300.0
                    val comision = snapshot.getDouble("comision_porcentaje") ?: 3.0
                    _uiState.update { it.copy(
                        sueldoBaseConfig = sueldo,
                        comisionPctConfig = comision
                    ) }
                }
            }
    }

    private fun escucharMetaFrituras() {
        metaFriturasListener?.remove()
        metaFriturasListener = db.collection("config").document("metas")
            .addSnapshotListener { snapshot, _ ->
                if (snapshot != null && snapshot.exists()) {
                    val meta = snapshot.getLong("frituras_piezas")?.toInt() ?: 200
                    _uiState.update { it.copy(metaPiezasFrituras = meta) }
                }
            }
    }

    private fun escucharMetasRutas() {
        metasRutasListener?.remove()
        metasRutasListener = db.collection("config").document("metas_rutas")
            .addSnapshotListener { snapshot, _ ->
                if (snapshot != null && snapshot.exists()) {
                    metaRuta1Cache = snapshot.getDouble("ruta_1") ?: snapshot.getDouble("ruta1") ?: 30000.0
                    metaRuta2Cache = snapshot.getDouble("ruta_2") ?: snapshot.getDouble("ruta2") ?: 30000.0
                    recalcularMetaSegunRuta(_uiState.value.rutaNombre)
                }
            }
    }

    private fun recalcularMetaSegunRuta(nombreRuta: String) {
        val clean = nombreRuta.lowercase()
        val metaSemanal = when {
            clean.contains("2") -> metaRuta2Cache
            else -> metaRuta1Cache
        }
        val metaDia = metaSemanal / 6.0
        _uiState.update { it.copy(
            metaSemanalRuta = metaSemanal,
            metaDia = metaDia
        ) }
    }

    /**
     * 🎯 Observa usuario (ruta/almacén) + rango seleccionado y resuelve la Meta Inteligente
     * desde `metas_proyectadas/{lunesIso}` con el mismo resolver que Cierre del Día y Reporte Semanal.
     */
    private fun observarMetaInteligente() {
        viewModelScope.launch {
            combine(
                usuarioRepository.getUsuarioActual()
                    .filterNotNull()
                    .map { u ->
                        listOf(
                            userId.ifBlank { u.uid },
                            u.nombre,
                            u.ultimaRutaNombre.orEmpty(),
                            u.ultimaRutaId.orEmpty(),
                            u.ultimoAlmacenNombre.orEmpty()
                        )
                    }
                    .distinctUntilChanged(),
                _uiState.map { it.fechaInicio to it.fechaFin }.distinctUntilChanged(),
                _metaRefreshTick,
                metasInteligentesVersionFlow
            ) { datos, rango, tick, metaVer -> Triple(datos, rango, tick + metaVer) }
                .collectLatest { (datos, rango, tick) ->
                    _uiState.update { it.copy(metaInteligenteCargada = false) }
                    try {
                        val rutas = listOf(datos[2], datos[3]).filter { it.isNotBlank() }
                        val almacenes = listOf(datos[4]).filter { it.isNotBlank() }
                        calcularMetaInteligente(
                            uid = datos[0],
                            nombre = datos[1],
                            rutas = rutas,
                            almacenes = almacenes,
                            inicio = rango.first,
                            fin = rango.second,
                            forzar = tick > 0
                        )
                        // 📦 Pre-cachear en disco el detalle por cliente de hoy para que Pantalla Ruta funcione 100% offline
                        viewModelScope.launch(Dispatchers.IO) {
                            try {
                                obtenerMetasDetalleClientesDia(
                                    fechaMs = obtenerAhora(),
                                    userId = datos[0],
                                    rutasPropias = rutas,
                                    almacenesPropios = almacenes,
                                    nombreVendedor = datos[1]
                                )
                            } catch (_: Exception) { }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e("DashboardVM", "Error resolviendo meta inteligente", e)
                        _uiState.update { it.copy(metaInteligenteCargada = true) }
                    }
                }
        }
    }

    private suspend fun calcularMetaInteligente(
        uid: String,
        nombre: String,
        rutas: List<String>,
        almacenes: List<String>,
        inicio: Long,
        fin: Long,
        forzar: Boolean
    ) {
        fun medianoche(ms: Long): Long = Calendar.getInstance().apply {
            timeInMillis = ms
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val hoy = medianoche(obtenerAhora())
        val calHoy = Calendar.getInstance().apply { timeInMillis = hoy }
        val esDomingoHoy = calHoy.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY

        suspend fun resolver(fechaMs: Long, fresco: Boolean, permitirHistoricoDomingo: Boolean = false): MetaInteligenteResueltaPdf {
            val esPasado = fechaMs < hoy
            val (rutasUsar, almsUsar) = if ((esPasado || (permitirHistoricoDomingo && esDomingoHoy)) && uid.isNotBlank()) {
                val hist = resolverRutaHistoricaVendedorEnFecha(
                    context = appCtx,
                    uid = uid,
                    fechaMs = fechaMs,
                    permitirEnDomingoSemanaActual = permitirHistoricoDomingo
                )
                if (hist != null) {
                    listOf(hist.rutaNombre, hist.rutaId).filter { it.isNotBlank() }.distinct() to
                        listOfNotNull(hist.almacenId.takeIf { it.isNotBlank() })
                } else {
                    emptyList<String>() to emptyList<String>()
                }
            } else {
                rutas to almacenes
            }
            return resolverMetaInteligenteSemanaYDia(
                fechaMs = fechaMs,
                userId = uid,
                rutasPropias = rutasUsar,
                almacenesPropios = almsUsar,
                nombreVendedor = nombre,
                forzarFresco = fresco
            )
        }

        fun metaDelDia(res: MetaInteligenteResueltaPdf, diaMs: Long): Double {
            val (_, diaIso, diaCorto) = calcularFechasIsoMxPdf(diaMs)
            return res.metaPorDiaIso[diaIso] ?: res.metaPorDiaCorto[diaCorto] ?: 0.0
        }

        // 1. Semana actual (gráfica semanal y tarjeta "ESTA SEMANA"; en domingo respeta la ruta congelada que acaba de cerrar)
        val resSemana = resolver(hoy, forzar, permitirHistoricoDomingo = true)
        val calLunes = Calendar.getInstance().apply { timeInMillis = hoy }
        while (calLunes.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) calLunes.add(Calendar.DAY_OF_YEAR, -1)
        val metasDiaSemana = if (resSemana.esMetaInteligente) {
            (0..5).map { i ->
                val dia = (calLunes.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, i) }.timeInMillis
                metaDelDia(resSemana, dia)
            }
        } else null
        val metaSemana = if (resSemana.esMetaInteligente) {
            resSemana.metaSemanal.takeIf { it > 0.0 } ?: metasDiaSemana?.sum()
        } else null

        // 2. Día / periodo seleccionado (tarjeta principal)
        val iniRango = medianoche(if (inicio > 0L) inicio else hoy)
        val finRango = medianoche(if (fin > 0L) fin else hoy)
        val dias = mutableListOf<Long>()
        val cal = Calendar.getInstance().apply { timeInMillis = iniRango }
        while (cal.timeInMillis <= finRango && dias.size < 400) {
            dias.add(cal.timeInMillis)
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        var totalPeriodo = 0.0
        var hayMeta = false
        dias.groupBy { calcularFechasIsoMxPdf(it).first }.forEach { (lunesIso, diasSemana) ->
            val res = if (lunesIso == resSemana.lunesIso) resSemana else resolver(diasSemana.first(), forzar)
            if (res.esMetaInteligente) {
                hayMeta = true
                diasSemana.forEach { totalPeriodo += metaDelDia(res, it) }
            }
        }

        _uiState.update {
            it.copy(
                metaPeriodoInteligente = if (hayMeta) totalPeriodo else null,
                metasDiaSemanaInteligente = metasDiaSemana,
                metaSemanaInteligente = metaSemana,
                metaInteligenteCargada = true
            )
        }
    }

    fun actualizarMetaFrituras(nuevaMeta: Int) {
        viewModelScope.launch {
            try {
                db.collection("config").document("metas")
                    .set(mapOf("frituras_piezas" to nuevaMeta), com.google.firebase.firestore.SetOptions.merge())
                    .await()
            } catch (e: Exception) {
                Log.e("DashboardVM", "Error actualizando meta frituras", e)
            }
        }
    }

    fun actualizarRangoFechas(inicio: Long, fin: Long) {
        if (_uiState.value.fechaInicio == inicio && _uiState.value.fechaFin == fin) return
        
        val calStart = Calendar.getInstance().apply { timeInMillis = inicio; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val calEnd = Calendar.getInstance().apply { timeInMillis = fin; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        var dias = 0
        while (!calStart.after(calEnd)) { dias++; calStart.add(Calendar.DAY_OF_YEAR, 1) }
        
        _uiState.update { it.copy(
            fechaInicio = inicio, 
            fechaFin = fin, 
            numDiasFiltro = if (dias <= 0) 1 else dias,
            isLoading = true 
        ) }
    }

    fun resetFiltro() {
        val ahoraReal = obtenerAhora()
        val cal = Calendar.getInstance().apply { timeInMillis = ahoraReal; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val inicio = cal.timeInMillis
        cal.set(Calendar.HOUR_OF_DAY, 23); cal.set(Calendar.MINUTE, 59); cal.set(Calendar.SECOND, 59); cal.set(Calendar.MILLISECOND, 999)
        val fin = cal.timeInMillis
        
        val yaEsHoy = _uiState.value.fechaInicio == inicio && _uiState.value.fechaFin == fin
        if (yaEsHoy) return
        
        _uiState.update { it.copy(
            fechaInicio = inicio, 
            fechaFin = fin, 
            numDiasFiltro = 1,
            isLoading = true
        ) }
    }

    private fun cargarDatosPerfil() {
        usuarioRepository.getUsuarioActual()
            .onEach { user ->
                if (user != null) {
                    val rutaRes = user.ultimaRutaNombre ?: user.ultimoAlmacenNombre ?: "Ruta General"
                    _uiState.update { it.copy(
                        nombreVendedor = user.nombre,
                        photoUrl = user.photoUrl ?: "",
                        puestoTrabajo = user.puestoTrabajo,
                        rutaNombre = rutaRes
                    ) }
                    recalcularMetaSegunRuta(rutaRes)
                }
            }
            .launchIn(viewModelScope)
    }

    private fun observarInventario() {
        inventarioRepository.obtenerProductosLocal()
            .onEach { productos ->
                val valorTotal = productos.filter { it.id.contains("_") }
                    .sumOf { it.cantidadDisponible * it.precio }
                _uiState.update { it.copy(valorInventario = valorTotal) }
            }
            .launchIn(viewModelScope)
    }

    private fun cargarEstadoJornada() {
        if (userId.isBlank()) return
        jornadaListener?.remove()
        jornadaListener = db.collection("jornadas").document(userId)
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) return@addSnapshotListener
                if (snapshot.exists()) {
                    val activo = snapshot.getBoolean("activo") ?: false
                    val inicio = snapshot.getTimestamp("horaInicio")?.toDate()?.time
                    val now = obtenerAhora()

                    // 🔥 VALIDACIÓN DE CAMBIO DE DÍA EN FIRESTORE
                    if (activo && inicio != null && !esMismoDia(inicio, now)) {
                        cerrarJornadaPorCambioDeDia("Cierre automático por cambio de día detectado en la nube")
                        return@addSnapshotListener
                    }

                    // Actualizar persistencia local
                    prefs?.edit()?.apply {
                        putBoolean("enRuta", activo)
                        if (activo && inicio != null) putLong("horaInicioRuta", inicio)
                        else remove("horaInicioRuta")
                        apply()
                    }

                    _uiState.update { it.copy(enRuta = activo, horaInicioRuta = if (activo) inicio else null) }
                }
            }
    }

    private fun iniciarContadorTiempo() {
        viewModelScope.launch {
            while (true) {
                val inicio = _uiState.value.horaInicioRuta
                val now = obtenerAhora()
                if (_uiState.value.enRuta && inicio != null) {
                    if (!esMismoDia(inicio, now)) {
                        // ⏰ Medianoche alcanzada en vivo: auto-cierre inmediato
                        cerrarJornadaPorCambioDeDia("Cierre automático por cambio de día a medianoche")
                    } else {
                        val diff = (now - inicio).coerceAtLeast(0L)
                        val horas = diff / 3600000
                        val minutos = (diff % 3600000) / 60000
                        val segundos = (diff % 60000) / 1000
                        val timeStr = String.format(Locale.US, "%02d:%02d:%02d", horas, minutos, segundos)
                        _uiState.update { it.copy(tiempoTranscurrido = timeStr) }
                    }
                } else {
                    _uiState.update { it.copy(tiempoTranscurrido = "00:00:00") }
                }
                delay(1000)
            }
        }
    }

    fun cerrarJornadaPorCambioDeDia(motivo: String = "Cierre automático por cambio de día") {
        viewModelScope.launch(Dispatchers.IO) {
            val nowMs = obtenerAhora()
            val now = Date(nowMs)
            
            // 1. Limpiar persistencia local de inmediato (0ms)
            prefs?.edit()?.apply {
                putBoolean("enRuta", false)
                remove("horaInicioRuta")
                apply()
            }

            _uiState.update { it.copy(enRuta = false, horaInicioRuta = null, tiempoTranscurrido = "00:00:00") }

            // 2. Cerrar en Firestore
            if (userId.isNotBlank()) {
                try {
                    val data = mapOf(
                        "activo" to false,
                        "horaFin" to Timestamp(now),
                        "vendedorId" to userId,
                        "ultimaActualizacion" to Timestamp(now),
                        "cierreAutomatico" to true,
                        "motivoCierre" to motivo
                    )
                    db.collection("jornadas").document(userId).set(data, com.google.firebase.firestore.SetOptions.merge()).await()

                    // 3. Notificar a directivos
                    try {
                        val vendedorDoc = db.collection("users").document(userId).get().await()
                        val nombreVendedor = vendedorDoc.getString("nombre") ?: _uiState.value.nombreVendedor.ifBlank { "Vendedor" }
                        val fmtHora = SimpleDateFormat("hh:mm a", Locale.forLanguageTag("es-MX"))
                        val horaStr = fmtHora.format(now)

                        val dataNotif = mapOf(
                            "titulo" to "🌙 Fin Jornada Automático [$horaStr]",
                            "mensaje" to "La jornada de $nombreVendedor se cerró automáticamente por cambio de día (no fue finalizada manualmente).",
                            "fecha" to Timestamp(now),
                            "tipo" to "RUTA_FIN_AUTOMATICO",
                            "vendedorId" to userId,
                            "leido" to false
                        )
                        db.collection("notificaciones_gerencia").add(dataNotif)
                    } catch (e: Exception) {
                        Log.w("DashboardVM", "No se pudo notificar cierre automático a gerencia", e)
                    }

                    Log.i("DashboardVM", "✅ Jornada cerrada automáticamente: $motivo")
                } catch (e: Exception) {
                    Log.e("DashboardVM", "Error al cerrar jornada automáticamente en Firestore", e)
                }
            }
        }
    }

    fun toggleRuta(activar: Boolean) {
        viewModelScope.launch {
            val nowMs = obtenerAhora()
            val now = Date(nowMs)
            val prevEnRuta = _uiState.value.enRuta
            val prevInicio = _uiState.value.horaInicioRuta
            
            // Actualizar persistencia local inmediatamente en 0ms
            prefs?.edit()?.apply {
                putBoolean("enRuta", activar)
                if (activar) putLong("horaInicioRuta", nowMs)
                else remove("horaInicioRuta")
                apply()
            }

            _uiState.update { it.copy(enRuta = activar, horaInicioRuta = if (activar) nowMs else null) }
            
            if (userId.isNotBlank()) {
                try {
                    val data = mapOf(
                        "activo" to activar,
                        "horaInicio" to if (activar) Timestamp(now) else null,
                        "vendedorId" to userId,
                        "ultimaActualizacion" to Timestamp(now)
                    )
                    db.collection("jornadas").document(userId).set(data).await()
                    
                    // 🔔 Enviar notificación a directivos
                    notificarEstadoRuta(activar, now)
                    
                } catch (e: Exception) {
                    Log.e("DashboardVM", "Error en toggleRuta al guardar en Firestore", e)
                    prefs?.edit()?.apply {
                        putBoolean("enRuta", prevEnRuta)
                        if (prevInicio != null) putLong("horaInicioRuta", prevInicio)
                        else remove("horaInicioRuta")
                        apply()
                    }
                    _uiState.update { it.copy(enRuta = prevEnRuta, horaInicioRuta = prevInicio, error = "Error al sincronizar con el servidor: ${e.message}") }
                }
            }
        }
    }

    fun finalizarJornadaYLiquidar(
        ventaTotal: Double,
        efectivoContado: Double,
        diferencia: Double,
        desgloseEfectivo: Map<Int, Int>,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            try {
                _uiState.update { it.copy(isLoading = true) }
                val now = Date()
                
                // 1. Crear registro de Liquidación en Firestore
                val liquidacionData = mapOf(
                    "vendedorId" to userId,
                    "vendedorNombre" to _uiState.value.nombreVendedor,
                    "fecha" to Timestamp(now),
                    "ventaTotal" to ventaTotal,
                    "efectivoContado" to efectivoContado,
                    "diferencia" to diferencia,
                    "desgloseEfectivo" to desgloseEfectivo.mapKeys { it.key.toString() },
                    "almacen" to _uiState.value.rutaNombre,
                    "clientesAtendidos" to _uiState.value.clientesDia,
                    "tipo" to "LIQUIDACION_DIARIA"
                )
                
                db.collection("liquidaciones_diarias").add(liquidacionData).await()
                
                // 2. Finalizar Jornada Oficialmente
                toggleRuta(false)
                
                _uiState.update { it.copy(isLoading = false) }
                onSuccess()
            } catch (e: Exception) {
                Log.e("DashboardVM", "Error en liquidación", e)
                _uiState.update { it.copy(isLoading = false, error = "Error al guardar liquidación: ${e.message}") }
            }
        }
    }

    private fun notificarEstadoRuta(activar: Boolean, fecha: Date) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // 1. Obtener datos del vendedor directamente de Firestore
                val vendedorDoc = db.collection("users").document(userId).get().await()
                val nombreVendedor = vendedorDoc.getString("nombre") ?: "Vendedor"

                // Seguridad: Asegurar que nunca viaje un "" vacío en la imagen
                val fotoDoc = vendedorDoc.getString("photo_url")
                val fotoVendedor = if (!fotoDoc.isNullOrEmpty()) {
                    fotoDoc
                } else {

                    "https://intercar.com.mx/wp-content/uploads/2021/06/rutas-de-distribucion-logistica.png"

                }

                // 2. Formatear la hora de forma limpia (Ejemplo: 07:45 am)
                val fmtHora = SimpleDateFormat("hh:mm a", Locale.forLanguageTag("es-MX"))
                val horaStr = fmtHora.format(fecha)

                // 🚀 ACOMODO DE TEXTO: La hora se incrusta en el título para que Android no la recorte
                val titulo = if (activar) "🚀 Inicio Ruta  $horaStr" else "🏁 Fin Jornada [$horaStr]"
                val mensaje = if (activar) {
                    "El colaborador $nombreVendedor ya se encuentra activo en su ruta de distribución."
                } else {
                    "El colaborador $nombreVendedor ha finalizado su jornada de trabajo exitosamente."
                }

                // 3. Obtener tokens de directivos
                val tokens = usuarioRepository.obtenerTokensDirectivos()
                if (tokens.isEmpty()) {
                    Log.w("DashboardVM", "No hay directivos para notificar")
                    return@launch
                }

                // 4. Enviar la petición POST a tu Cloud Function
                val client = OkHttpClient()
                val json = JSONObject().apply {
                    put("tokens", JSONArray(tokens))
                    put("titulo", titulo)
                    put("mensaje", mensaje)
                    put("imagen", fotoVendedor)
                    put("tipo", "JORNADA")
                    put("ventaId", "")
                }

                val request = Request.Builder()
                    .url("https://us-central1-appventas--san-angel.cloudfunctions.net/enviarNotificacion")
                    .post(json.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        Log.d("DashboardVM", "✅ Notificación masiva de jornada enviada con éxito")
                    } else {
                        Log.e("DashboardVM", "❌ Error en Cloud Function: ${response.code}")
                    }
                }
            } catch (e: Exception) {
                Log.e("DashboardVM", "❌ Error crítico notificacion jornada", e)
            }
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun observarVentasReactivo() {
        _uiState.update { it.copy(isLoading = true) }
        
        viewModelScope.launch(Dispatchers.Default) {
            val ahoraReal = com.gruposanangel.delivery.utilidades.TimeManager.getHoraReal()
            
            // Definimos el inicio del bloque (4 semanas atrás) basado SIEMPRE en ahoraReal
            val calBloque = Calendar.getInstance().apply { timeInMillis = ahoraReal }
            calBloque.add(Calendar.WEEK_OF_YEAR, -4)
            while (calBloque.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) {
                calBloque.add(Calendar.DAY_OF_MONTH, -1)
            }
            calBloque.set(Calendar.HOUR_OF_DAY, 0); calBloque.set(Calendar.MINUTE, 0); calBloque.set(Calendar.SECOND, 0); calBloque.set(Calendar.MILLISECOND, 0)
            val inicioBloque = calBloque.timeInMillis

            // Lógica de SEMANA exacta (Lunes a las 00:00) basado SIEMPRE en ahoraReal
            val calSem = Calendar.getInstance().apply { timeInMillis = ahoraReal }
            while (calSem.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) {
                calSem.add(Calendar.DAY_OF_MONTH, -1)
            }
            calSem.set(Calendar.HOUR_OF_DAY, 0); calSem.set(Calendar.MINUTE, 0); calSem.set(Calendar.SECOND, 0); calSem.set(Calendar.MILLISECOND, 0)
            val iniSemanaReal = calSem.timeInMillis

            usuarioRepository.getUsuarioActual()
                .distinctUntilChanged { old, new -> 
                    old?.uid == new?.uid && 
                    old?.ultimoAlmacenNombre == new?.ultimoAlmacenNombre &&
                    old?.ultimaRutaNombre == new?.ultimaRutaNombre &&
                    old?.perfilesVentaJson == new?.perfilesVentaJson
                }
                .flatMapLatest { usuario ->
                val almid = usuario?.ultimoAlmacenNombre ?: ""
                val rNom = usuario?.ultimaRutaNombre ?: ""
                val rId = usuario?.ultimaRutaId ?: ""
                
                val hoyMed = Calendar.getInstance().apply {
                    timeInMillis = ahoraReal
                    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                }.timeInMillis

                // 🕰️ Combinar ventas de la unidad actual + ventas propias históricas del vendedor por día
                // (si un supervisor cambió de ruta el domingo, conserva sus ventas reales de Lun–Sáb de la ruta anterior).
                val ventasCombinadasFlow = if (almid.isNotEmpty() && userId.isNotBlank()) {
                    combine(
                        ventaRepository.obtenerVentasPorUnidadPeriodoFlow(almid, rNom, rId, inicioBloque, ahoraReal + 86400000),
                        ventaRepository.obtenerVentasPorPeriodoFlow(userId, inicioBloque, ahoraReal + 86400000)
                    ) { porUnidad, porVendedor ->
                        fun diaKey(ms: Long): Long = Calendar.getInstance().apply {
                            timeInMillis = ms
                            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                        }.timeInMillis
                        val vendPorDia = porVendedor.groupBy { diaKey(it.fecha) }
                        val unidadPorDia = porUnidad.groupBy { diaKey(it.fecha) }
                        val todosDias = (vendPorDia.keys + unidadPorDia.keys).distinct()
                        todosDias.flatMap { dKey ->
                            val vPropias = vendPorDia[dKey].orEmpty()
                            val vUnidad = unidadPorDia[dKey].orEmpty()
                            if (dKey < hoyMed && vPropias.isNotEmpty()) {
                                vPropias
                            } else if (dKey >= hoyMed) {
                                (vUnidad + vPropias).distinctBy { it.id }
                            } else {
                                vUnidad
                            }
                        }.sortedByDescending { it.fecha }
                    }
                } else if (almid.isNotEmpty()) {
                    ventaRepository.obtenerVentasPorUnidadPeriodoFlow(almid, rNom, rId, inicioBloque, ahoraReal + 86400000)
                } else {
                    ventaRepository.obtenerVentasPorPeriodoFlow(userId, inicioBloque, ahoraReal + 86400000)
                }

                val detallesCombinadosFlow = if (almid.isNotEmpty() && userId.isNotBlank()) {
                    combine(
                        ventaRepository.obtenerDetallesPorUnidadPeriodoFlow(almid, rNom, rId, inicioBloque, ahoraReal + 86400000),
                        ventaRepository.obtenerDetallesPorPeriodoFlow(userId, inicioBloque, ahoraReal + 86400000)
                    ) { dUnidad, dVendedor ->
                        (dUnidad + dVendedor).distinctBy { "${it.ventaId}_${it.id}_${it.productoId}_${it.stockId}" }
                    }
                } else if (almid.isNotEmpty()) {
                    ventaRepository.obtenerDetallesPorUnidadPeriodoFlow(almid, rNom, rId, inicioBloque, ahoraReal + 86400000)
                } else {
                    ventaRepository.obtenerDetallesPorPeriodoFlow(userId, inicioBloque, ahoraReal + 86400000)
                }

                // 🔥 Combinamos con el cambio de la fecha de filtro diario
                combine(
                    ventasCombinadasFlow,
                    gastoRepository.obtenerGastosPorPeriodoFlow(userId, inicioBloque, ahoraReal + 86400000),
                    detallesCombinadosFlow,
                    inventarioRepository.obtenerProductosLocal(),
                    _uiState.map { it.fechaInicio to it.fechaFin }.distinctUntilChanged()
                ) { todasLasVentas, todosLosGastos, detallesBloque, catalog, rango ->
                    
                    val iniDiaFiltrado: Long
                    val finDiaFiltrado: Long

                    if (rango.first == 0L || rango.second == 0L) {
                        // 📅 Lógica por defecto para "Hoy" si no hay filtro establecido
                        val calFiltro = Calendar.getInstance().apply { timeInMillis = ahoraReal }
                        calFiltro.set(Calendar.HOUR_OF_DAY, 0); calFiltro.set(Calendar.MINUTE, 0); calFiltro.set(Calendar.SECOND, 0); calFiltro.set(Calendar.MILLISECOND, 0)
                        iniDiaFiltrado = calFiltro.timeInMillis
                        calFiltro.set(Calendar.HOUR_OF_DAY, 23); calFiltro.set(Calendar.MINUTE, 59); calFiltro.set(Calendar.SECOND, 59); calFiltro.set(Calendar.MILLISECOND, 999)
                        finDiaFiltrado = calFiltro.timeInMillis
                    } else {
                        iniDiaFiltrado = rango.first
                        finDiaFiltrado = rango.second
                    }

                    val catalogMap = catalog.associate { it.productoId to (it.marca to it.categoria) }

                    // Parsear perfiles
                    val perfiles = mutableListOf<com.gruposanangel.delivery.data.PerfilVenta>()
                    try {
                        val json = usuario?.perfilesVentaJson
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

                    // 1. Filtrado de Ventas (Filtrado para el día, Semana Real para el resto)
                    val ventasDiaFiltrado = todasLasVentas.filter { it.fecha in iniDiaFiltrado..finDiaFiltrado && it.estado != "CANCELADA" }
                    val ventasSemanaReal = todasLasVentas.filter { it.fecha >= iniSemanaReal && it.estado != "CANCELADA" }
                    val totalVentaBloqueReal = todasLasVentas.filter { it.estado != "CANCELADA" }.sumOf { it.total }

                    // 2. Mapeo de Detalles para el día filtrado
                    val ventasDiaIds = ventasDiaFiltrado.map { it.id }.toSet()
                    val detallesDiaFiltrado = detallesBloque.filter { ventasDiaIds.contains(it.ventaId) }

                    // 3. Calcular Desglose por Perfil (Sobre el día filtrado)
                    val breakdown = perfiles.map { perfil ->
                        val detallesPerfil = detallesDiaFiltrado.filter { detalle ->
                            val info = catalogMap[detalle.productoId]
                            val realMarca = if (detalle.marca.equals("Delisa", true) && 
                                               (detalle.categoria.equals("General", true) || detalle.categoria.isEmpty())) {
                                info?.first ?: detalle.marca
                            } else {
                                detalle.marca
                            }
                            val realCat = if (detalle.marca.equals("Delisa", true) && 
                                             (detalle.categoria.equals("General", true) || detalle.categoria.isEmpty())) {
                                info?.second ?: detalle.categoria
                            } else {
                                detalle.categoria
                            }
                            perfil.filtros.any { filtro ->
                                val marcaMatch = realMarca.trim().equals(filtro.marca.trim(), ignoreCase = true)
                                val catMatch = if (filtro.categorias.isNotEmpty()) {
                                    filtro.categorias.any { it.trim().equals(realCat.trim(), ignoreCase = true) }
                                } else true
                                marcaMatch && catMatch
                            }
                        }
                        val totalVenta = detallesPerfil.sumOf { it.precio * it.cantidad }
                        val totalUnidades = detallesPerfil.sumOf { it.cantidad }
                        PerfilBreakdown(perfil.id, perfil.nombre, totalVenta, totalUnidades)
                    }

                    // 4. Filtrado de Gastos (Día filtrado)
                    val gastosDiaFiltrado = todosLosGastos.filter { it.fecha in iniDiaFiltrado..finDiaFiltrado }
                    val totalGastoDiaFiltrado = gastosDiaFiltrado.sumOf { it.monto }

                    // 5. Gráfico de Barras (SIEMPRE Lunes a Sábado de la SEMANA REAL)
                    val ventasPorDia = MutableList(6) { 0.0 }
                    val calDia = Calendar.getInstance()
                    ventasSemanaReal.forEach { venta ->
                        calDia.timeInMillis = venta.fecha
                        val dayOfWeek = calDia.get(Calendar.DAY_OF_WEEK)
                        val index = when (dayOfWeek) {
                            Calendar.MONDAY -> 0; Calendar.TUESDAY -> 1; Calendar.WEDNESDAY -> 2
                            Calendar.THURSDAY -> 3; Calendar.FRIDAY -> 4; Calendar.SATURDAY -> 5
                            else -> -1
                        }
                        if (index != -1) ventasPorDia[index] += venta.total
                    }

                    val totalDiaFiltrado = ventasDiaFiltrado.sumOf { it.total }
                    val totalVisitas = ventasDiaFiltrado.size
                    val visitasConVenta = ventasDiaFiltrado.count { it.total > 0.0 }
                    val efectividadCalc = if (totalVisitas > 0) (visitasConVenta.toDouble() / totalVisitas.toDouble()) * 100.0 else 0.0
                    val ticketPromedioFiltrado = if (visitasConVenta > 0) totalDiaFiltrado / visitasConVenta else if (totalVisitas > 0) totalDiaFiltrado / totalVisitas else 0.0

                    _uiState.update { it.copy(
                        isLoading = false,
                        ventaDia = totalDiaFiltrado,
                        clientesDia = totalVisitas,
                        totalVisitasDia = totalVisitas,
                        efectividadDia = efectividadCalc,
                        ticketPromedioDia = ticketPromedioFiltrado,
                        ventaSemana = ventasSemanaReal.sumOf { it.total },
                        ventaBloque = totalVentaBloqueReal,
                        ventasPorDiaSemana = ventasPorDia,
                        ventasHoy = ventasDiaFiltrado,
                        gastosHoy = gastosDiaFiltrado.map { 
                            Gasto(it.id, it.monto, it.categoria, it.descripcion, it.fecha, it.vendedorId, it.rutaNombre)
                        },
                        totalGastosHoy = totalGastoDiaFiltrado,
                        perfilesVenta = perfiles,
                        ventasPorPerfil = breakdown
                    ) }
                }
            }.collect()
        }
    }

    private fun escucharVentasNube() {
        usuarioRepository.getUsuarioActual()
            .onEach { user ->
                if (user == null) return@onEach
                
                val puesto = user.puestoTrabajo?.trim() ?: ""
                val esVendedor = puesto == "Vendedor de Ruta" || puesto == "Suplente de Ruta"
                val idParaSync = if (esVendedor) userId else ""
                val almid = user.ultimoAlmacenNombre ?: ""

                val cal = Calendar.getInstance()
                cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0)
                val inicio = cal.time

                salesListener?.remove()
                
                var query: com.google.firebase.firestore.Query = db.collection("ventas")
                    .whereGreaterThanOrEqualTo("fecha", inicio)
                
                if (esVendedor) {
                    query = query.whereEqualTo("almacenId", almid)
                }

                salesListener = query.addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null) return@addSnapshotListener
                    viewModelScope.launch(Dispatchers.IO) {
                        for (change in snapshot.documentChanges) {
                            if (change.type == com.google.firebase.firestore.DocumentChange.Type.ADDED ||
                                change.type == com.google.firebase.firestore.DocumentChange.Type.MODIFIED) {
                                ventaRepository.procesarDocumentoVenta(change.document, db, idParaSync)
                            }
                        }
                    }
                }
            }
            .launchIn(viewModelScope)
    }

    private fun observarGastosLocal() {
        gastoRepository.obtenerGastosHoy(userId)
            .onEach { entidades ->
                val lista = entidades.map { 
                    Gasto(
                        id = it.id,
                        monto = it.monto,
                        categoria = it.categoria,
                        descripcion = it.descripcion,
                        fecha = it.fecha,
                        vendedorId = it.vendedorId,
                        rutaNombre = it.rutaNombre
                    )
                }
                _uiState.update { it.copy(
                    gastosHoy = lista,
                    totalGastosHoy = lista.sumOf { g -> g.monto }
                ) }
            }
            .launchIn(viewModelScope)
    }

    fun registrarGasto(monto: Double, categoria: String, descripcion: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            try {
                _uiState.update { it.copy(isLoading = true) }
                val ahoraReal = com.gruposanangel.delivery.utilidades.TimeManager.getHoraReal()
                
                val gastoEntity = GastoEntity(
                    id = UUID.randomUUID().toString(),
                    monto = monto,
                    categoria = categoria,
                    descripcion = descripcion,
                    fecha = ahoraReal,
                    vendedorId = userId,
                    vendedorNombre = _uiState.value.nombreVendedor,
                    rutaNombre = _uiState.value.rutaNombre,
                    sincronizado = false
                )

                // 1. Guardar localmente de inmediato (UI se actualizará por el Flow)
                gastoRepository.guardarGastoLocal(gastoEntity)
                
                _uiState.update { it.copy(isLoading = false) }
                onSuccess()

                // 2. Intentar sincronizar en segundo plano
                viewModelScope.launch(Dispatchers.IO) {
                    gastoRepository.sincronizarPendientes()
                }

            } catch (e: Exception) {
                Log.e("DashboardVM", "Error registrando gasto", e)
                _uiState.update { it.copy(isLoading = false, error = "Error al guardar gasto: ${e.message}") }
            }
        }
    }

    /**
     * Fuerza una sincronización manual completa (Pull-to-refresh)
     */
    fun refresh(context: android.content.Context) {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true) }
            
            try {
                // 1. Lanzar Blindaje Maestro (90 días)
                val usuario = usuarioRepository.obtenerUsuarioActual()
                val uid = usuario?.uid ?: userId
                val puesto = usuario?.puestoTrabajo?.trim() ?: ""
                val esAdmin = puesto.contains("CEO") || puesto.contains("GERENTE") || puesto.contains("SUPERVISOR") || puesto.contains("ADMIN")
                
                val syncManager = com.gruposanangel.delivery.SyncManager(
                    ventaRepository = ventaRepository,
                    gastoRepository = gastoRepository,
                    clienteRepository = com.gruposanangel.delivery.data.RepositoryCliente(com.gruposanangel.delivery.data.AppDatabase.getDatabase(context).clienteDao()),
                    inventarioRepository = inventarioRepository,
                    usuarioRepository = usuarioRepository,
                    context = context
                )
                
                // Re-lanzar Worker para asegurar persistencia (ignorar cooldown en pull-to-refresh)
                syncManager.lanzarSincronizacionMaestraWorker(uid, esAdmin, forzarManual = true)

                // 2. Forzar descarga inmediata de ventas del día
                val almid = usuario?.ultimoAlmacenNombre ?: ""
                ventaRepository.descargarVentasDia(if (esAdmin) "" else uid, almid)
                
                // 3. Forzar descarga de inventario
                inventarioRepository.descargarProductosFirebase(uid)

                // 4. Releer Meta Inteligente fresca desde Firestore
                _metaRefreshTick.update { it + 1 }

                // Simular un tiempo mínimo de carga para UX
                delay(800)
            } catch (e: Exception) {
                Log.e("DashboardVM", "Error en refresh manual: ${e.message}")
            } finally {
                _uiState.update { it.copy(isRefreshing = false) }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        jornadaListener?.remove()
        salesListener?.remove()
        expensesListener?.remove()
        configPagosListener?.remove()
        metaFriturasListener?.remove()
        metasRutasListener?.remove()
    }
}
