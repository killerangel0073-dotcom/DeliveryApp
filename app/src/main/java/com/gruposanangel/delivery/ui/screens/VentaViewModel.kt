package com.gruposanangel.delivery.ui.screens

import android.annotation.SuppressLint
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.VentaRepository
import com.gruposanangel.delivery.SegundoPlano.LocationState
import com.gruposanangel.delivery.data.*
import com.gruposanangel.delivery.data.PerfilVenta
import com.gruposanangel.delivery.model.Plantilla_Producto
import com.gruposanangel.delivery.utilidades.TimeManager
import TicketVentaCompleto
import android.content.Context
import android.os.SystemClock
import androidx.core.location.LocationCompat
import com.google.firebase.Timestamp
import com.gruposanangel.delivery.SegundoPlano.LocationSyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.min

enum class EstadoGeocerca {
    VALIDANDO,
    DENTRO_RANGO,
    FUERA_RANGO,
    SIN_GPS,
    UBICACION_SIMULADA
}

sealed class EstadoRuta {
    object Cargando : EstadoRuta()
    object SinRuta : EstadoRuta()
    data class Error(val mensaje: String) : EstadoRuta()
    data class ConRuta(val nombreAlmacen: String, val almacenId: String) : EstadoRuta()
}

data class VentaUiState(
    val productosEnCarrito: List<Plantilla_Producto> = emptyList(),
    val catalogoCompleto: List<Plantilla_Producto> = emptyList(), 
    val estaProcesando: Boolean = false,
    val totalVenta: Double = 0.0,
    val estadoRuta: EstadoRuta = EstadoRuta.Cargando,
    val isLoadingInventario: Boolean = true,
    
    // 🔥 PERFILES DE VENTA DINÁMICOS
    val perfilesDisponibles: List<PerfilVenta> = emptyList(),
    val perfilSeleccionado: PerfilVenta? = null,

    // 🔥 BÚSQUEDA Y CARRITO
    val searchQuery: String = "",
    val cantidades: Map<String, Int> = emptyMap(),

    // 🔥 AUDITORÍA GEOGRÁFICA
    val distanciaAlClienteMetros: Float = -1f,
    val precisionGpsMetros: Float = -1f,
    val estadoGeocerca: EstadoGeocerca = EstadoGeocerca.VALIDANDO,
    val estaEnRango: Boolean = false,
    val requiereFotoEvidencia: Boolean = true,
    val alertaMockGps: Boolean = false,
    val tiempoPermanenciaSeg: Long = 0L,
    val enRuta: Boolean = false,

    // 🔥 FILTROS DE RUTA PARA ADMINISTRADOR
    val filtroRutaAdmin: String? = null,
    val rutasDisponibles: List<String> = emptyList(),
    val mostrarFiltrosAdmin: Boolean = false,

    // 🔥 FILTROS DE FECHA
    val fechaInicio: Long = 0L,
    val fechaFin: Long = 0L,
    val numDiasFiltro: Int = 1,
    val totalVentaPeriodo: Double = 0.0,
    val visitasCount: Int = 0,
    val cargandoDashboard: Boolean = false,

    // 🔥 MODO CONSOLIDADO
    val modoConsolidado: Boolean = false,
    val subtotalesPorPerfil: Map<String, Double> = emptyMap(),

    // 🔥 METAS DE RUTA (CONFIGURACIÓN NUBE)
    val metaSemanalRuta: Double = 30000.0,
    val metaDia: Double = 5000.0,

    // 🎯 META INTELIGENTE (metas_proyectadas). null = no hay meta inteligente proyectada
    val metaInteligentePeriodo: Double? = null,
    val metaInteligenteCargada: Boolean = false,

    // 🧭 ANÁLISIS EN VIVO DE LA RUTA (Itinerario, faltantes, vendidos, sin venta, 6 ventas, pronóstico)
    val analisisRuta: AnalisisRutaPeriodoUi = VentaViewModel.sesionUltimoAnalisis ?: AnalisisRutaPeriodoUi(cargando = true),
    val filtroEstadoRuta: FiltroEstadoRuta = VentaViewModel.sesionFiltroEstado,
    val usuarioSeleccionoFiltroEstado: Boolean = VentaViewModel.sesionUsuarioSeleccionoFiltro
)

class VentaViewModel(
    private val repositoryInventario: RepositoryInventario,
    private val ventaRepository: VentaRepository,
    private val repositoryUsuario: RepositoryUsuario,
    private val clienteDao: ClienteDao? = null,
    context: Context? = null,
    private val modoLigero: Boolean = false,
    private val escucharJornada: Boolean = true
) : ViewModel() {

    companion object {
        // Conserva fecha, ruta admin, pestaña de estado y caché al entrar/salir de clientes o tickets
        @Volatile var sesionFechaInicioMs: Long? = null
        @Volatile var sesionFechaFinMs: Long? = null
        @Volatile var sesionFiltroRutaAdmin: String? = null
        @Volatile var sesionFiltroEstado: FiltroEstadoRuta = FiltroEstadoRuta.FALTAN
        @Volatile var sesionUsuarioSeleccionoFiltro: Boolean = false
        @Volatile var sesionRutasDisponibles: List<String> = emptyList()
        @Volatile var sesionRutaToAlmacenMap: Map<String, String> = emptyMap()
        @Volatile var sesionRutaInfoMap: Map<String, Triple<String, String, String?>> = emptyMap()
        @Volatile var sesionRutaEspejoMap: Map<String, String> = emptyMap()
        @Volatile var sesionUsersMap: Map<String, UsuarioEntity> = emptyMap()
        @Volatile var sesionUltimoAnalisisKey: String? = null
        @Volatile var sesionUltimoAnalisis: AnalisisRutaPeriodoUi? = null
        // Caché multi-vista por (rangoFechas|ruta) y por clave exacta para cambiar entre TODAS y cada vendedor en 0 ms
        val sesionCacheAnalisisPorVista = java.util.concurrent.ConcurrentHashMap<String, AnalisisRutaPeriodoUi>()
        val sesionCacheAnalisisExacto = java.util.concurrent.ConcurrentHashMap<String, AnalisisRutaPeriodoUi>()
    }

    private val appContext = context?.applicationContext
    private val visitaDao: VisitaDao? by lazy {
        appContext?.let { AppDatabase.getDatabase(it).visitaDao() }
    }
    private val _uiState = MutableStateFlow(
        VentaUiState(
            filtroRutaAdmin = sesionFiltroRutaAdmin,
            rutasDisponibles = sesionRutasDisponibles,
            analisisRuta = sesionUltimoAnalisis ?: AnalisisRutaPeriodoUi(cargando = true),
            filtroEstadoRuta = sesionFiltroEstado,
            usuarioSeleccionoFiltroEstado = sesionUsuarioSeleccionoFiltro
        )
    )
    val uiState: StateFlow<VentaUiState> = _uiState.asStateFlow()

    private val db = FirebaseFirestore.getInstance()
    private var salesListener: ListenerRegistration? = null
    private var rutasListener: ListenerRegistration? = null
    private var usersListener: ListenerRegistration? = null
    private var jornadaListener: ListenerRegistration? = null
    private var metasRutasListener: ListenerRegistration? = null
    private var metaRuta1Cache: Double = 30000.0
    private var metaRuta2Cache: Double = 30000.0
    
    // 🔥 FILTROS DE FECHA REACTIVOS (restauran última selección de sesión)
    private val _fechaInicioFiltro = MutableStateFlow(sesionFechaInicioMs)
    private val _fechaFinFiltro = MutableStateFlow(sesionFechaFinMs)

    // 🔥 CAPACIDAD DE SOBREESCRITURA DE ROL
    private val _isAdminOverride = MutableStateFlow<Boolean?>(null)
    private val _filtroRutaAdmin = MutableStateFlow(sesionFiltroRutaAdmin)
    private val _rutaToAlmacenMap = MutableStateFlow(sesionRutaToAlmacenMap)
    private val _usersMapFlow = MutableStateFlow(sesionUsersMap)
    // 🎯 rutaNombre -> (vendedorUid, rutaId, almacenId) para resolver la Meta Inteligente en modo admin
    private val _rutaInfoMap = MutableStateFlow(sesionRutaInfoMap)
    private val _rutaEspejoMap = MutableStateFlow(sesionRutaEspejoMap)
    private val _rutasListasFlow = MutableStateFlow(sesionRutaInfoMap.isNotEmpty())
    private val _analisisRefreshTrigger = MutableStateFlow(0)

    private var jobGeocerca: Job? = null
    @Volatile private var ultimoGeoLat: Double = 0.0
    @Volatile private var ultimoGeoLng: Double = 0.0
    @Volatile private var ultimoOrigenValidacion: String = "SIN_GPS_CON_FOTO"
    @Volatile private var ultimaHoraLlegadaLocal: Long = 0L
    @Volatile private var ultimoVisitaIdDetectado: String? = null

    // 🔥 Soporte para Pantalla_Ventas_Periodo
    private val _ventasPeriodo = MutableStateFlow<List<VentaEntity>>(emptyList())
    val ventasPeriodo: StateFlow<List<VentaEntity>> = _ventasPeriodo.asStateFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val ventasHoyFlow: StateFlow<List<VentaEntity>> = combine(
        repositoryUsuario.getUsuarioActual(),
        _isAdminOverride,
        _filtroRutaAdmin,
        _rutaToAlmacenMap,
        _fechaInicioFiltro,
        _fechaFinFiltro
    ) { args ->
        val usuario = args[0] as? UsuarioEntity
        val override = args[1] as? Boolean
        val filtro = args[2] as? String
        @Suppress("UNCHECKED_CAST")
        val mapaRutas = args[3] as? Map<String, String> ?: emptyMap()
        val startFiltro = args[4] as? Long
        val endFiltro = args[5] as? Long

        val uid = usuario?.uid ?: ""
        val puesto = usuario?.puestoTrabajo?.trim() ?: ""
        val almid = usuario?.ultimoAlmacenNombre ?: ""
        val rNom = usuario?.ultimaRutaNombre ?: ""
        val rId = usuario?.ultimaRutaId ?: ""
        
        val puestoLimpio = puesto.uppercase()
        val esAdminReal = puestoLimpio == "CEO" || puestoLimpio.contains("GERENTE") || 
                         puestoLimpio.contains("SUPERVISOR") || puestoLimpio.contains("ADMIN")
        
        val esVendedorReal = puestoLimpio.contains("VENDEDOR") || puestoLimpio.contains("SUPLENTE")
        
        val modoVendedorActivo = if (esAdminReal) override == false else if (esVendedorReal) override != true else false
        val idParaQuery = if (modoVendedorActivo) uid else ""
            
        val ahoraReal = obtenerAhora()
        val cal = Calendar.getInstance().apply { timeInMillis = ahoraReal }
        
        val inicio: Long
        val fin: Long
        
        if (startFiltro != null && endFiltro != null) {
            inicio = startFiltro
            fin = endFiltro
        } else {
            cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
            inicio = cal.timeInMillis
            cal.set(Calendar.HOUR_OF_DAY, 23); cal.set(Calendar.MINUTE, 59); cal.set(Calendar.SECOND, 59); cal.set(Calendar.MILLISECOND, 999)
            fin = cal.timeInMillis
        }
        
        val calHoyMed = Calendar.getInstance().apply {
            timeInMillis = ahoraReal
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val esConsultaPasada = fin < calHoyMed.timeInMillis

        if (modoVendedorActivo && esConsultaPasada && uid.isNotEmpty()) {
            // 🕰️ En días pasados (ej. cambió de ruta hoy domingo), priorizar las ventas reales del propio vendedor ese día
            if (almid.isNotEmpty() || rNom.isNotEmpty() || rId.isNotEmpty()) {
                combine(
                    ventaRepository.obtenerVentasPorPeriodoFlow(uid, inicio, fin),
                    ventaRepository.obtenerVentasPorUnidadPeriodoFlow(almid, rNom, rId, inicio, fin)
                ) { ventasVend, ventasUnidad ->
                    if (ventasVend.isNotEmpty()) ventasVend else ventasUnidad
                }
            } else {
                ventaRepository.obtenerVentasPorPeriodoFlow(uid, inicio, fin)
            }
        } else if (modoVendedorActivo && (almid.isNotEmpty() || rNom.isNotEmpty() || rId.isNotEmpty())) {
            ventaRepository.obtenerVentasPorUnidadPeriodoFlow(almid, rNom, rId, inicio, fin)
        } else if (filtro != null && !modoVendedorActivo) {
            val almacenAsociado = mapaRutas[filtro] ?: filtro
            val rutaIdReal = _rutaInfoMap.value[filtro]?.second ?: filtro
            ventaRepository.obtenerVentasPorUnidadPeriodoFlow(almacenAsociado, filtro, rutaIdReal, inicio, fin)
        } else {
            ventaRepository.obtenerVentasPorPeriodoFlow(idParaQuery, inicio, fin)
        }
    }.flatMapLatest { it }
    .onEach { lista -> 
        _uiState.update { state -> 
            state.copy(
                estaProcesando = false,
                cargandoDashboard = false,
                totalVentaPeriodo = lista.filter { it.estado != "CANCELADA" }.sumOf { it.total },
                visitasCount = lista.count { it.estado != "CANCELADA" }
            ) 
        } 
    }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val ticketsHoyFlow: StateFlow<List<TicketVenta>> = ventasHoyFlow.flatMapLatest { ventas ->
        flow {
            val lista = if (clienteDao != null) {
                val clientes = clienteDao.getAllClientes()
                val mapFotos = clientes.associate { it.id to (it.fotografiaUrl ?: "") }
                ventas.map { v ->
                    TicketVenta(
                        id = v.id, cliente = v.clienteNombre, total = v.total,
                        fecha = Date(v.fecha), sincronizado = v.sincronizado,
                        fotoCliente = v.clienteImagenUrl?.takeIf { it.isNotEmpty() } ?: mapFotos[v.clienteId] ?: "",
                        estado = v.estado, intentosSync = v.intentosSync, ultimoError = v.ultimoError
                    )
                }
            } else {
                ventas.map { v ->
                    TicketVenta(
                        id = v.id, cliente = v.clienteNombre, total = v.total,
                        fecha = Date(v.fecha), sincronizado = v.sincronizado,
                        fotoCliente = v.clienteImagenUrl ?: "", estado = v.estado,
                        intentosSync = v.intentosSync, ultimoError = v.ultimoError
                    )
                }
            }
            emit(lista)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private fun escucharUsuarios() {
        usersListener?.remove()
        usersListener = db.collection("users").addSnapshotListener { snapshot, error ->
            if (error != null || snapshot == null) return@addSnapshotListener
            val usersMap = snapshot.documents.associate { doc ->
                val rutaRaw = doc.get("rutaAsignada")
                val rId = when (rutaRaw) {
                    is com.google.firebase.firestore.DocumentReference -> rutaRaw.id
                    is String -> rutaRaw
                    else -> null
                }
                doc.id to UsuarioEntity(
                    uid = doc.id,
                    nombre = doc.getString("nombre") ?: "Sin Nombre",
                    photoUrl = doc.getString("photo_url") ?: "",
                    email = doc.getString("email"),
                    puestoTrabajo = doc.getString("puestoTrabajo"),
                    ultimaRutaId = rId,
                    ultimaRutaNombre = rId ?: "Sin Ruta",
                    ultimoAlmacenNombre = doc.getString("ultimoAlmacenNombre")
                )
            }
            sesionUsersMap = usersMap
            _usersMapFlow.value = usersMap
        }
    }

    private fun escucharRutas() {
        rutasListener?.remove()

        // 🛡️ Respaldo anti-bloqueo: si el dispositivo está sin señal y Firestore no responde en 2.5s,
        // marcamos rutas listas para que Pantalla_Ruta nunca quede atrapada en "Cargando ruta..."
        viewModelScope.launch {
            delay(2500L)
            if (!_rutasListasFlow.value) {
                _rutasListasFlow.value = true
            }
        }

        combine(
            callbackFlow {
                val registration = db.collection("rutas").addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w("VentaViewModel", "Listener rutas con error/offline: ${error.message}")
                        _rutasListasFlow.value = true
                        return@addSnapshotListener
                    }
                    if (snapshot != null) trySend(snapshot.documents)
                }
                awaitClose { registration.remove() }
            },
            _usersMapFlow
        ) { rutasDocs, users ->
            val names = mutableListOf<String>()
            val map = mutableMapOf<String, String>()
            val infoMap = mutableMapOf<String, Triple<String, String, String?>>()
            val espejoMap = mutableMapOf<String, String>()

            val idToRutaName = rutasDocs.associate { it.id to (it.getString("nombre") ?: it.id) }
            rutasDocs.forEach { doc ->
                val rutaName = doc.getString("nombre") ?: doc.id
                val rutaId = doc.id
                val almRef = when (val a = doc.get("almacenAsignado")) {
                    is com.google.firebase.firestore.DocumentReference -> a.id
                    is String -> a
                    else -> null
                }
                val vendRef = when (val v = doc.get("vendedorAsignado")) {
                    is com.google.firebase.firestore.DocumentReference -> v.id
                    is String -> v
                    else -> null
                }
                val espejoRaw = when (val e = doc.get("rutaClientesId") ?: doc.get("rutaEspejoId")) {
                    is com.google.firebase.firestore.DocumentReference -> e.id
                    is String -> e.trim().takeIf { it.isNotEmpty() }
                    else -> null
                }
                val espejoRef = espejoRaw?.let { idToRutaName[it] ?: it }

                // 🎯 REGLA DE ORO (Igual que en Dashboard Admin):
                // Buscar si algún usuario activo tiene asignada esta ruta o vendedor asignado directo
                val vendorFromUser = users.values.filter { user ->
                    user.ultimaRutaId == rutaId || user.ultimaRutaId == rutaName || user.ultimaRutaNombre.equals(rutaName, ignoreCase = true)
                }.sortedByDescending { user ->
                    val puesto = user.puestoTrabajo ?: ""
                    puesto.contains("Vendedor", ignoreCase = true) || puesto.contains("Suplente", ignoreCase = true)
                }.firstOrNull { user ->
                    val puesto = user.puestoTrabajo ?: ""
                    puesto.contains("Vendedor", ignoreCase = true) ||
                        puesto.contains("Suplente", ignoreCase = true) ||
                        puesto.contains("Supervisor", ignoreCase = true)
                }?.uid

                val finalVendorId = vendRef ?: vendorFromUser

                // 🛡️ Solo mostramos rutas que tengan un vendedor asignado
                if (finalVendorId != null) {
                    names.add(rutaName)
                    infoMap[rutaName] = Triple(finalVendorId, rutaId, almRef ?: doc.getString("almacenAsignado"))
                    if (espejoRef != null) espejoMap[rutaName] = espejoRef
                    if (almRef != null) {
                        map[rutaName] = almRef
                    } else {
                        doc.getString("almacenAsignado")?.let { map[rutaName] = it }
                    }
                }
            }

            val finalRutas = listOf("TODAS") + names.distinct().sorted()
            sesionRutasDisponibles = finalRutas
            sesionRutaToAlmacenMap = map
            sesionRutaInfoMap = infoMap
            sesionRutaEspejoMap = espejoMap
            _uiState.update { it.copy(rutasDisponibles = finalRutas) }
            _rutaToAlmacenMap.value = map
            _rutaInfoMap.value = infoMap
            _rutaEspejoMap.value = espejoMap
            _rutasListasFlow.value = true
        }.launchIn(viewModelScope)
    }

    private data class ObjetivoMeta(
        val uid: String,
        val nombre: String,
        val rutas: List<String>,
        val almacenes: List<String>
    )

    /**
     * 🎯 Resuelve la Meta Inteligente (metas_proyectadas) del día/periodo seleccionado:
     * - Modo vendedor: su propia meta.
     * - Modo admin con ruta filtrada: la meta del vendedor de esa ruta.
     * - Modo admin "TODAS": suma de las metas de todos los vendedores con ruta asignada.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun observarMetaInteligente() {
        viewModelScope.launch {
            val metaSignalsFlow = combine(
                metasInteligentesVersionFlow,
                ItinerarioDiaOverrideManager.overrideFlow,
                ItinerarioDiaOverrideManager.overridesHoyVersionFlow
            ) { metaVer, itinOv, ovVer ->
                val ovSig = itinOv?.let { "${it.uid}_${it.fechaClave}_${it.rutaId}_${it.rutaNombre}_${it.dia}_${it.ciclo}_${it.updatedAt}" } ?: ""
                Triple(metaVer, ovSig, ovVer)
            }

            combine(
                repositoryUsuario.getUsuarioActual(),
                _isAdminOverride,
                _filtroRutaAdmin,
                _rutaInfoMap,
                _usersMapFlow,
                _fechaInicioFiltro,
                _fechaFinFiltro,
                metaSignalsFlow
            ) { args ->
                val usuario = args[0] as? UsuarioEntity
                val override = args[1] as? Boolean
                val filtro = args[2] as? String
                @Suppress("UNCHECKED_CAST")
                val info = args[3] as? Map<String, Triple<String, String, String?>> ?: emptyMap()
                @Suppress("UNCHECKED_CAST")
                val users = args[4] as? Map<String, UsuarioEntity> ?: emptyMap()
                val ini = args[5] as? Long
                val fin = args[6] as? Long
                @Suppress("UNCHECKED_CAST")
                val signals = args[7] as Triple<Long, String, Long>

                val puesto = usuario?.puestoTrabajo?.trim()?.uppercase() ?: ""
                val esAdminReal = puesto == "CEO" || puesto.contains("GERENTE") ||
                    puesto.contains("SUPERVISOR") || puesto.contains("ADMIN")
                val esVendedorReal = puesto.contains("VENDEDOR") || puesto.contains("SUPLENTE")
                val modoVendedor = if (esAdminReal) override == false else if (esVendedorReal) override != true else false

                fun objetivoDeRuta(rutaNombre: String, t: Triple<String, String, String?>) = ObjetivoMeta(
                    uid = t.first,
                    nombre = users[t.first]?.nombre.orEmpty(),
                    rutas = listOf(rutaNombre, t.second).filter { it.isNotBlank() }.distinct(),
                    almacenes = listOfNotNull(t.third?.takeIf { it.isNotBlank() })
                )

                val objetivos: List<ObjetivoMeta>? = when {
                    usuario == null -> null
                    modoVendedor -> listOf(
                        ObjetivoMeta(
                            uid = usuario.uid,
                            nombre = usuario.nombre,
                            rutas = listOfNotNull(usuario.ultimaRutaNombre, usuario.ultimaRutaId).filter { it.isNotBlank() },
                            almacenes = listOfNotNull(usuario.ultimoAlmacenNombre).filter { it.isNotBlank() }
                        )
                    )
                    info.isEmpty() -> null // aún cargando rutas
                    filtro != null -> info[filtro]?.let { listOf(objetivoDeRuta(filtro, it)) } ?: emptyList()
                    else -> info.entries.map { (nom, t) -> objetivoDeRuta(nom, t) }.distinctBy { it.uid }
                }
                Pair(Triple(objetivos, ini, fin), Pair(signals, modoVendedor))
            }
                .distinctUntilChanged()
                .collectLatest { (datos, extra) ->
                    val (objetivos, ini, fin) = datos
                    val modoVendedor = extra.second
                    if (objetivos == null) {
                        _uiState.update { it.copy(metaInteligenteCargada = false) }
                        return@collectLatest
                    }
                    _uiState.update { it.copy(metaInteligenteCargada = false) }
                    try {
                        val meta = calcularMetaInteligentePeriodo(objetivos, ini, fin, modoVendedor)
                        _uiState.update { it.copy(metaInteligentePeriodo = meta, metaInteligenteCargada = true) }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e("VentaViewModel", "Error resolviendo meta inteligente", e)
                        _uiState.update { it.copy(metaInteligentePeriodo = null, metaInteligenteCargada = true) }
                    }
                }
        }
    }

    /** Suma la Meta Inteligente de cada día del rango para todos los objetivos. null si ninguno tiene meta. */
    private suspend fun calcularMetaInteligentePeriodo(
        objetivos: List<ObjetivoMeta>,
        ini: Long?,
        fin: Long?,
        esModoVendedor: Boolean = false
    ): Double? {
        if (objetivos.isEmpty()) return null
        fun medianoche(ms: Long): Long = Calendar.getInstance().apply {
            timeInMillis = ms
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val hoy = medianoche(obtenerAhora())
        val iniDia = medianoche(ini ?: hoy)
        val finDia = medianoche(fin ?: hoy)
        val dias = mutableListOf<Long>()
        val cal = Calendar.getInstance().apply { timeInMillis = iniDia }
        while (cal.timeInMillis <= finDia && dias.size < 400) {
            dias.add(cal.timeInMillis)
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }

        val ctx = appContext
        var total = 0.0
        var hayMeta = false
        objetivos.forEach { obj ->
            // Separar días con override temporal (ej. "Otra ruta" elegida en Pantalla Clientes) de los días normales
            val diasSinOverride = mutableListOf<Long>()
            dias.forEach { d ->
                val overrideDia = if (ctx != null && obj.uid.isNotBlank()) {
                    ItinerarioDiaOverrideManager.obtenerOverrideLocalOCache(
                        context = ctx,
                        uid = obj.uid,
                        fechaMs = d
                    )
                } else null

                if (overrideDia != null && overrideDia.rutasCandidatas().isNotEmpty()) {
                    val uidObj = obj.uid.takeIf { it.isNotBlank() }
                    val nomObj = obj.nombre.takeIf { it.isNotBlank() }
                    val rutasUso = obj.rutas.ifEmpty { overrideDia.rutasCandidatas() }
                    val itinReq = overrideDia.rutasCandidatas()
                    val fechaMetaEf = resolverFechaMetaConOverride(d, overrideDia, uidObj, rutasUso)
                    var res = resolverMetaInteligenteSemanaYDia(
                        fechaMs = fechaMetaEf,
                        userId = uidObj,
                        rutasPropias = rutasUso,
                        almacenesPropios = obj.almacenes,
                        nombreVendedor = nomObj,
                        rutaItinerarioRequerida = itinReq
                    )
                    var metaDiaEf = if (res.esMetaInteligente) {
                        val (_, diaIsoEf, diaCortoEf) = calcularFechasIsoMxPdf(fechaMetaEf)
                        res.metaPorDiaIso[diaIsoEf] ?: res.metaPorDiaCorto[diaCortoEf] ?: 0.0
                    } else 0.0

                    if (!res.esMetaInteligente || metaDiaEf <= 0.0) {
                        val lunesOrig = calcularFechasIsoMxPdf(d).first
                        val lunesMeta = calcularFechasIsoMxPdf(fechaMetaEf).first
                        val deltaDias = if (lunesMeta == lunesOrig) 7 else -7
                        val fechaAlt = Calendar.getInstance().apply {
                            timeInMillis = fechaMetaEf
                            add(Calendar.DAY_OF_YEAR, deltaDias)
                        }.timeInMillis
                        val planAlt = resolverPlanSemanalUsuario(
                            fechaMs = fechaAlt,
                            userId = uidObj,
                            rutasPropias = rutasUso
                        )
                        val cicloOk = overrideDia.ciclo.isBlank() ||
                            planAlt == null ||
                            planAlt.cicloEfectivo.equals(overrideDia.ciclo, ignoreCase = true)
                        if (cicloOk) {
                            val resAlt = resolverMetaInteligenteSemanaYDia(
                                fechaMs = fechaAlt,
                                userId = uidObj,
                                rutasPropias = rutasUso,
                                almacenesPropios = obj.almacenes,
                                nombreVendedor = nomObj,
                                rutaItinerarioRequerida = itinReq
                            )
                            val (_, diaIsoAlt, diaCortoAlt) = calcularFechasIsoMxPdf(fechaAlt)
                            val metaAlt = if (resAlt.esMetaInteligente) {
                                resAlt.metaPorDiaIso[diaIsoAlt] ?: resAlt.metaPorDiaCorto[diaCortoAlt] ?: 0.0
                            } else 0.0
                            if (resAlt.esMetaInteligente && metaAlt > 0.0) {
                                res = resAlt
                                metaDiaEf = metaAlt
                            }
                        }
                    }

                    if (res.esMetaInteligente && metaDiaEf > 0.0) {
                        hayMeta = true
                        total += metaDiaEf
                    }
                } else {
                    diasSinOverride.add(d)
                }
            }

            val semanas = diasSinOverride.groupBy { calcularFechasIsoMxPdf(it).first }
            semanas.values.forEach { diasSemana ->
                val diaRef = diasSemana.first()
                val esSemanaPasada = diasSemana.all { it < hoy }
                val (rutasUsar, almsUsar) = if (esModoVendedor && esSemanaPasada && obj.uid.isNotBlank()) {
                    val hist = resolverRutaHistoricaVendedorEnFecha(
                        context = appContext,
                        uid = obj.uid,
                        fechaMs = diaRef
                    )
                    if (hist != null) {
                        listOf(hist.rutaNombre, hist.rutaId).filter { it.isNotBlank() }.distinct() to
                            listOfNotNull(hist.almacenId.takeIf { it.isNotBlank() })
                    } else {
                        // Evitar empatar con la ruta NUEVA del vendedor si ya cambió de ruta
                        emptyList<String>() to emptyList<String>()
                    }
                } else {
                    obj.rutas to obj.almacenes
                }

                val res = resolverMetaInteligenteSemanaYDia(
                    fechaMs = diaRef,
                    userId = obj.uid,
                    rutasPropias = rutasUsar,
                    almacenesPropios = almsUsar,
                    nombreVendedor = obj.nombre
                )
                if (res.esMetaInteligente) {
                    hayMeta = true
                    diasSemana.forEach { d ->
                        val (_, diaIso, diaCorto) = calcularFechasIsoMxPdf(d)
                        total += res.metaPorDiaIso[diaIso] ?: res.metaPorDiaCorto[diaCorto] ?: 0.0
                    }
                }
            }
        }
        return if (hayMeta) total else null
    }

    /**
     * 🧭 Calcula en vivo el estado operativo de la ruta en 2 fases progresivas:
     * - Fase 1 (~15-40 ms, 100% Room + caché RAM): pinta al instante itinerario, faltantes,
     *   vendidos, sin venta, extras y las últimas 6 ventas sin esperar red.
     * - Fase 2 (asíncrona, sin spinner): enriquece silenciosamente las metas por cliente desde Firestore.
     */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun observarAnalisisRuta() {
        val ctx = appContext ?: return
        viewModelScope.launch {
            data class SyncSignalsRuta(
                val rutasListas: Boolean,
                val refreshTrigger: Int,
                val itinVer: Long,
                val ovVer: Long
            )
            data class ParamAnalisisRuta(
                val objetivos: List<ObjetivoRutaAnalisis>?,
                val esTodas: Boolean,
                val ini: Long?,
                val fin: Long?,
                val ventas: List<VentaEntity>,
                val metaVersion: Long,
                val overrideSig: String,
                val refreshTrigger: Int,
                val itinVer: Long,
                val ovVer: Long
            )

            val syncSignalsFlow = combine(
                _rutasListasFlow,
                _analisisRefreshTrigger,
                RepositoryRuta.itinerariosVersionFlow,
                ItinerarioDiaOverrideManager.overridesHoyVersionFlow
            ) { listas, trig, itinVer, ovVer ->
                SyncSignalsRuta(listas, trig, itinVer, ovVer)
            }

            combine(
                repositoryUsuario.getUsuarioActual(),
                _isAdminOverride,
                _filtroRutaAdmin,
                _rutaInfoMap,
                _rutaEspejoMap,
                _usersMapFlow,
                _fechaInicioFiltro,
                _fechaFinFiltro,
                ventasHoyFlow,
                metasInteligentesVersionFlow,
                ItinerarioDiaOverrideManager.overrideFlow,
                syncSignalsFlow
            ) { args ->
                val usuario = args[0] as? UsuarioEntity
                val override = args[1] as? Boolean
                val filtro = args[2] as? String
                @Suppress("UNCHECKED_CAST")
                val info = args[3] as? Map<String, Triple<String, String, String?>> ?: emptyMap()
                @Suppress("UNCHECKED_CAST")
                val espejos = args[4] as? Map<String, String> ?: emptyMap()
                @Suppress("UNCHECKED_CAST")
                val users = args[5] as? Map<String, UsuarioEntity> ?: emptyMap()
                val ini = args[6] as? Long
                val fin = args[7] as? Long
                @Suppress("UNCHECKED_CAST")
                val ventas = args[8] as? List<VentaEntity> ?: emptyList()
                val metaVer = args[9] as? Long ?: 0L
                val itinOverride = args[10] as? ItinerarioDiaOverride
                val signals = args[11] as SyncSignalsRuta
                val overrideSig = itinOverride?.let { "${it.uid}_${it.fechaClave}_${it.rutaNombre}_${it.dia}_${it.ciclo}_${it.updatedAt}" } ?: ""

                val puesto = usuario?.puestoTrabajo?.trim()?.uppercase() ?: ""
                val esAdminReal = puesto == "CEO" || puesto.contains("GERENTE") ||
                    puesto.contains("SUPERVISOR") || puesto.contains("ADMIN")
                val esVendedorReal = puesto.contains("VENDEDOR") || puesto.contains("SUPLENTE")
                val modoVendedor = if (esAdminReal) override == false else if (esVendedorReal) override != true else false

                fun objetivoDeRuta(rutaNom: String, t: Triple<String, String, String?>): ObjetivoRutaAnalisis {
                    val u = users[t.first]
                    val alms = buildList {
                        t.third?.takeIf { it.isNotBlank() }?.let { add(it) }
                        if (u != null && (u.ultimaRutaId == t.second || u.ultimaRutaNombre.equals(rutaNom, ignoreCase = true))) {
                            u.ultimoAlmacenNombre?.takeIf { it.isNotBlank() }?.let { add(it) }
                            u.ultimoAlmacenId?.takeIf { it.isNotBlank() }?.let { add(it) }
                        }
                    }.distinct()
                    return ObjetivoRutaAnalisis(
                        uid = t.first,
                        nombre = u?.nombre.orEmpty(),
                        rutaNombre = rutaNom,
                        rutas = listOf(rutaNom, t.second).filter { it.isNotBlank() }.distinct(),
                        almacenes = alms,
                        rutaEspejoId = espejos[rutaNom]
                    )
                }

                val esTodas = !modoVendedor && filtro == null
                val objetivos: List<ObjetivoRutaAnalisis>? = when {
                    usuario == null -> null
                    modoVendedor -> listOf(
                        ObjetivoRutaAnalisis(
                            uid = usuario.uid,
                            nombre = usuario.nombre,
                            rutaNombre = usuario.ultimaRutaNombre?.takeIf { it.isNotBlank() }
                                ?: usuario.ultimaRutaId?.takeIf { it.isNotBlank() }
                                ?: "Ruta",
                            rutas = listOfNotNull(usuario.ultimaRutaNombre, usuario.ultimaRutaId).filter { it.isNotBlank() },
                            almacenes = listOfNotNull(usuario.ultimoAlmacenNombre, usuario.ultimoAlmacenId).filter { it.isNotBlank() },
                            rutaEspejoId = usuario.rutaEspejoId?.takeIf { it.isNotBlank() }
                        )
                    )
                    info.isEmpty() && !signals.rutasListas -> null
                    info.isEmpty() -> emptyList()
                    filtro != null -> info[filtro]?.let { listOf(objetivoDeRuta(filtro, it)) } ?: emptyList()
                    else -> info.entries
                        .map { (nom, t) -> objetivoDeRuta(nom, t) }
                        .distinctBy { "${it.uid}_${it.rutaNombre.lowercase()}" }
                }

                ParamAnalisisRuta(
                    objetivos = objetivos,
                    esTodas = esTodas,
                    ini = ini,
                    fin = fin,
                    ventas = ventas,
                    metaVersion = metaVer,
                    overrideSig = overrideSig,
                    refreshTrigger = signals.refreshTrigger,
                    itinVer = signals.itinVer,
                    ovVer = signals.ovVer
                )
            }
                .debounce(30L)
                .distinctUntilChanged()
                .collectLatest { param ->
                    val objetivos = param.objetivos
                    if (objetivos == null) {
                        if (_uiState.value.analisisRuta.clientes.isEmpty()) {
                            _uiState.update { it.copy(analisisRuta = it.analisisRuta.copy(cargando = true)) }
                        }
                        return@collectLatest
                    }

                    try {
                        val (iniMs, finMs) = resolverRangoAnalisisMs(param.ini, param.fin)
                        val hoyMedianocheMs = Calendar.getInstance().apply {
                            timeInMillis = obtenerAhora()
                            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                        }.timeInMillis
                        val esConsultaPasada = finMs < hoyMedianocheMs

                        // 🕰️ Respetar la ruta REAL que se trabajó en días pasados (aunque hoy domingo ya se haya reasignado)
                        val objetivosEfectivos: List<ObjetivoRutaAnalisis> = if (esConsultaPasada) {
                            val espejosActuales = _rutaEspejoMap.value
                            val usersActuales = _usersMapFlow.value
                            if (!param.esTodas && objetivos.size == 1 && _filtroRutaAdmin.value == null) {
                                // Modo vendedor: resolver ruta histórica real de ese día para este vendedor/supervisor
                                val baseObj = objetivos.first()
                                val hist = resolverRutaHistoricaVendedorEnFecha(
                                    context = ctx,
                                    uid = baseObj.uid,
                                    fechaMs = iniMs,
                                    ventasPreCargadas = param.ventas
                                )
                                if (hist != null && (hist.rutaNombre.isNotBlank() || hist.rutaId.isNotBlank())) {
                                    val nomHist = hist.rutaNombre.ifBlank { hist.rutaId }
                                    val espejoHist = hist.rutaEspejoId?.takeIf { it.isNotBlank() }
                                        ?: espejosActuales.entries.firstOrNull { it.key.equals(nomHist, ignoreCase = true) }?.value
                                    listOf(
                                        baseObj.copy(
                                            rutaNombre = nomHist,
                                            rutas = listOf(nomHist, hist.rutaId).filter { it.isNotBlank() }.distinct(),
                                            almacenes = listOfNotNull(hist.almacenId.takeIf { it.isNotBlank() }),
                                            rutaEspejoId = espejoHist
                                        )
                                    )
                                } else objetivos
                            } else {
                                // Modo admin: ajustar vendedor histórico por ventas reales del día e incluir rutas pasadas con actividad
                                val ventasActivas = param.ventas.filter { !it.estado.equals("CANCELADA", ignoreCase = true) }
                                val ajustados = objetivos.map { obj ->
                                    val clavesR = (obj.rutas + obj.rutaNombre).map { normMetaKeyPdf(it) }.filter { it.isNotEmpty() }.toSet()
                                    val ventasEstaRuta = ventasActivas.filter { v ->
                                        normMetaKeyPdf(v.rutaNombre) in clavesR || normMetaKeyPdf(v.rutaId) in clavesR
                                    }
                                    val vendHist = ventasEstaRuta
                                        .mapNotNull { v -> v.vendedorId.trim().takeIf { it.isNotEmpty() } }
                                        .groupingBy { it }
                                        .eachCount()
                                        .maxByOrNull { it.value }
                                        ?.key
                                    if (vendHist != null && vendHist != obj.uid) {
                                        obj.copy(
                                            uid = vendHist,
                                            nombre = usersActuales[vendHist]?.nombre ?: obj.nombre
                                        )
                                    } else obj
                                }.toMutableList()

                                if (param.esTodas) {
                                    val clavesCubiertas = ajustados
                                        .flatMap { it.rutas + it.rutaNombre }
                                        .map { normMetaKeyPdf(it) }
                                        .filter { it.isNotEmpty() }
                                        .toSet()
                                    ventasActivas
                                        .filter { !it.rutaNombre.isNullOrBlank() || !it.rutaId.isNullOrBlank() }
                                        .groupBy { normMetaKeyPdf(it.rutaNombre?.ifBlank { it.rutaId }) }
                                        .forEach { (clave, lista) ->
                                            if (clave.isNotEmpty() && clave !in clavesCubiertas) {
                                                val sample = lista.first()
                                                val nomR = sample.rutaNombre?.takeIf { it.isNotBlank() }
                                                    ?: sample.rutaId?.takeIf { it.isNotBlank() }
                                                    ?: return@forEach
                                                val idR = sample.rutaId?.takeIf { it.isNotBlank() } ?: nomR
                                                val vendHist = lista
                                                    .mapNotNull { v -> v.vendedorId.trim().takeIf { it.isNotEmpty() } }
                                                    .groupingBy { it }
                                                    .eachCount()
                                                    .maxByOrNull { it.value }
                                                    ?.key
                                                    .orEmpty()
                                                val espejoHist = espejosActuales.entries
                                                    .firstOrNull { it.key.equals(nomR, ignoreCase = true) }?.value
                                                ajustados.add(
                                                    ObjetivoRutaAnalisis(
                                                        uid = vendHist,
                                                        nombre = usersActuales[vendHist]?.nombre.orEmpty(),
                                                        rutaNombre = nomR,
                                                        rutas = listOf(nomR, idR).filter { it.isNotBlank() }.distinct(),
                                                        almacenes = listOfNotNull(sample.almacenId?.takeIf { it.isNotBlank() }),
                                                        rutaEspejoId = espejoHist
                                                    )
                                                )
                                            }
                                        }
                                }
                                ajustados
                            }
                        } else objetivos

                        val vistaKey = claveVistaAnalisis(iniMs, finMs, if (param.esTodas) null else objetivosEfectivos.firstOrNull()?.rutaNombre)

                        val ventasSig = param.ventas.joinToString("|") { "${it.id}:${it.total}:${it.estado}:${it.sincronizado}" }
                        val cacheKey = "${objetivosEfectivos.joinToString(",") { "${it.uid}_${it.rutaNombre}_${it.rutaEspejoId.orEmpty()}_${it.almacenes.joinToString("+")}" }}#${param.esTodas}#$iniMs#$finMs#${ventasSig.hashCode()}#mv${param.metaVersion}#ov${param.overrideSig.hashCode()}#it${param.itinVer}#ovv${param.ovVer}"

                        // ⚡ Hit de caché exacto (0 ms al regresar de cliente/ticket o alternar TODAS ↔ Ruta)
                        val cachedExacto = sesionCacheAnalisisExacto[cacheKey]
                            ?: if (cacheKey == sesionUltimoAnalisisKey) sesionUltimoAnalisis else null
                        if (cachedExacto != null) {
                            sesionUltimoAnalisisKey = cacheKey
                            sesionUltimoAnalisis = cachedExacto
                            sesionCacheAnalisisPorVista[vistaKey] = cachedExacto
                            _uiState.update { it.copy(analisisRuta = cachedExacto, cargandoDashboard = false) }
                            return@collectLatest
                        }

                        // FASE 1: Lectura local en 1 sola pasada (~10–25 ms) sin bloquear por red
                        val resultadoLocal = construirAnalisisRutaLocalRapido(
                            context = ctx,
                            objetivos = objetivosEfectivos,
                            ventasPeriodo = param.ventas,
                            inicioMs = iniMs,
                            finMs = finMs,
                            esVistaTodasRutas = param.esTodas
                        )
                        guardarEnCacheAnalisis(cacheKey, vistaKey, resultadoLocal)
                        _uiState.update { it.copy(analisisRuta = resultadoLocal, cargandoDashboard = false) }

                        // FASE 2: Enriquecimiento silencioso con Metas Inteligentes por cliente (no bloquea UI)
                        val enriquecido = enriquecerAnalisisConMetasInteligentes(
                            base = resultadoLocal,
                            objetivos = objetivosEfectivos,
                            ventasPeriodo = param.ventas,
                            inicioMs = iniMs,
                            finMs = finMs,
                            context = ctx
                        )
                        if (enriquecido !== resultadoLocal) {
                            guardarEnCacheAnalisis(cacheKey, vistaKey, enriquecido)
                            _uiState.update { it.copy(analisisRuta = enriquecido, cargandoDashboard = false) }
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e("VentaViewModel", "Error construyendo análisis de ruta", e)
                        _uiState.update { it.copy(analisisRuta = it.analisisRuta.copy(cargando = false), cargandoDashboard = false) }
                    }
                }
        }
    }

    private fun resolverRangoAnalisisMs(ini: Long?, fin: Long?): Pair<Long, Long> {
        val ahora = obtenerAhora()
        val calHoy = Calendar.getInstance().apply { timeInMillis = ahora }
        calHoy.set(Calendar.HOUR_OF_DAY, 0); calHoy.set(Calendar.MINUTE, 0); calHoy.set(Calendar.SECOND, 0); calHoy.set(Calendar.MILLISECOND, 0)
        val iniMs = ini ?: calHoy.timeInMillis
        calHoy.set(Calendar.HOUR_OF_DAY, 23); calHoy.set(Calendar.MINUTE, 59); calHoy.set(Calendar.SECOND, 59); calHoy.set(Calendar.MILLISECOND, 999)
        val finMs = fin ?: calHoy.timeInMillis
        return iniMs to finMs
    }

    private fun claveVistaAnalisis(
        iniMs: Long,
        finMs: Long,
        rutaFiltro: String?,
        metaVer: Long = metasInteligentesVersionFlow.value
    ): String = "${iniMs}_${finMs}|${rutaFiltro ?: "TODAS"}|mv$metaVer"

    private fun guardarEnCacheAnalisis(cacheKey: String, vistaKey: String, data: AnalisisRutaPeriodoUi) {
        if (sesionCacheAnalisisExacto.size > 24) sesionCacheAnalisisExacto.clear()
        if (sesionCacheAnalisisPorVista.size > 24) sesionCacheAnalisisPorVista.clear()
        sesionUltimoAnalisisKey = cacheKey
        sesionUltimoAnalisis = data
        sesionCacheAnalisisExacto[cacheKey] = data
        sesionCacheAnalisisPorVista[vistaKey] = data
    }

    private fun derivarVistaRutaDesdeTodas(todas: AnalisisRutaPeriodoUi, rutaNombre: String): AnalisisRutaPeriodoUi? {
        val resumen = todas.resumenPorRuta.firstOrNull { it.rutaNombre.equals(rutaNombre, ignoreCase = true) }
        val clientesRuta = todas.clientes.filter { it.rutaNombre.equals(rutaNombre, ignoreCase = true) }
        if (resumen == null && clientesRuta.isEmpty()) return null
        return AnalisisRutaPeriodoUi(
            cargando = false,
            esRangoMultiDia = todas.esRangoMultiDia,
            esVistaTodasRutas = false,
            etiquetaItinerario = rutaNombre,
            programadosCount = resumen?.programados ?: clientesRuta.count { it.estado != EstadoClienteRuta.EXTRA },
            visitadosDelDiaCount = resumen?.visitados ?: clientesRuta.count { it.estado == EstadoClienteRuta.VENDIDO || it.estado == EstadoClienteRuta.SIN_VENTA },
            vendidosCount = clientesRuta.count { it.estado == EstadoClienteRuta.VENDIDO },
            sinVentaCount = clientesRuta.count { it.estado == EstadoClienteRuta.SIN_VENTA },
            faltanCount = clientesRuta.count { it.estado == EstadoClienteRuta.PENDIENTE },
            extrasCount = clientesRuta.count { it.estado == EstadoClienteRuta.EXTRA },
            potencialPendiente = 0.0,
            clientes = clientesRuta,
            resumenPorRuta = resumen?.let { listOf(it) } ?: emptyList()
        )
    }

    fun cambiarFiltroEstadoRuta(filtro: FiltroEstadoRuta, esManual: Boolean = true) {
        sesionFiltroEstado = filtro
        if (esManual) sesionUsuarioSeleccionoFiltro = true
        _uiState.update {
            it.copy(
                filtroEstadoRuta = filtro,
                usuarioSeleccionoFiltroEstado = if (esManual) true else it.usuarioSeleccionoFiltroEstado
            )
        }
    }

    fun cambiarFiltroRuta(ruta: String) {
        val filtro = if (ruta == "TODAS") null else ruta
        sesionFiltroRutaAdmin = filtro
        _filtroRutaAdmin.value = filtro

        // ⚡ Actualización instantánea (0 ms) desde caché o derivando de TODAS en memoria
        val (iniMs, finMs) = resolverRangoAnalisisMs(_fechaInicioFiltro.value, _fechaFinFiltro.value)
        val vistaKey = claveVistaAnalisis(iniMs, finMs, filtro)
        val analisisInstantaneo = sesionCacheAnalisisPorVista[vistaKey]
            ?: if (filtro != null) {
                sesionCacheAnalisisPorVista[claveVistaAnalisis(iniMs, finMs, null)]
                    ?.let { derivarVistaRutaDesdeTodas(it, filtro) }
            } else null

        _uiState.update { st ->
            st.copy(
                filtroRutaAdmin = filtro,
                analisisRuta = analisisInstantaneo ?: st.analisisRuta.copy(
                    esVistaTodasRutas = (filtro == null),
                    resumenPorRuta = if (filtro == null) st.analisisRuta.resumenPorRuta else emptyList()
                )
            )
        }
        recalcularMetaSegunRuta()
    }

    private fun escucharMetasRutas() {
        metasRutasListener?.remove()
        metasRutasListener = db.collection("config").document("metas_rutas")
            .addSnapshotListener { snapshot, _ ->
                if (snapshot != null && snapshot.exists()) {
                    metaRuta1Cache = snapshot.getDouble("ruta_1") ?: snapshot.getDouble("ruta1") ?: 30000.0
                    metaRuta2Cache = snapshot.getDouble("ruta_2") ?: snapshot.getDouble("ruta2") ?: 30000.0
                    recalcularMetaSegunRuta()
                }
            }
    }

    private fun recalcularMetaSegunRuta() {
        viewModelScope.launch {
            val user = repositoryUsuario.obtenerUsuarioActual()
            val rutaUser = user?.ultimaRutaNombre ?: user?.ultimoAlmacenNombre ?: ""
            val rutaAdmin = _filtroRutaAdmin.value ?: ""
            val rutaEfectiva = if (rutaAdmin.isNotBlank()) rutaAdmin else rutaUser

            val clean = rutaEfectiva.lowercase()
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
    }

    fun actualizarRangoFechas(inicio: Long, fin: Long) {
        if (_fechaInicioFiltro.value == inicio && _fechaFinFiltro.value == fin) return

        sesionFechaInicioMs = inicio
        sesionFechaFinMs = fin
        _uiState.update { it.copy(cargandoDashboard = true) }
        _fechaInicioFiltro.value = inicio
        _fechaFinFiltro.value = fin

        val calStart = Calendar.getInstance().apply { timeInMillis = inicio; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val calEnd = Calendar.getInstance().apply { timeInMillis = fin; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        var dias = 0
        while (!calStart.after(calEnd)) { dias++; calStart.add(Calendar.DAY_OF_YEAR, 1) }
        _uiState.update { it.copy(fechaInicio = inicio, fechaFin = fin, numDiasFiltro = if (dias <= 0) 1 else dias) }
    }

    private fun inicializarFiltroSesion() {
        val savedIni = sesionFechaInicioMs
        val savedFin = sesionFechaFinMs
        if (savedIni != null && savedFin != null) {
            val calStart = Calendar.getInstance().apply { timeInMillis = savedIni; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
            val calEnd = Calendar.getInstance().apply { timeInMillis = savedFin; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
            var dias = 0
            while (!calStart.after(calEnd)) { dias++; calStart.add(Calendar.DAY_OF_YEAR, 1) }
            _fechaInicioFiltro.value = savedIni
            _fechaFinFiltro.value = savedFin
            _uiState.update {
                it.copy(
                    fechaInicio = savedIni,
                    fechaFin = savedFin,
                    numDiasFiltro = if (dias <= 0) 1 else dias,
                    filtroRutaAdmin = sesionFiltroRutaAdmin
                )
            }
        } else {
            resetFiltro()
        }
    }

    fun resetFiltro() {
        val ahoraReal = obtenerAhora()
        val cal = Calendar.getInstance().apply { timeInMillis = ahoraReal }
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        val inicio = cal.timeInMillis
        cal.set(Calendar.HOUR_OF_DAY, 23); cal.set(Calendar.MINUTE, 59); cal.set(Calendar.SECOND, 59); cal.set(Calendar.MILLISECOND, 999)
        val fin = cal.timeInMillis

        sesionFechaInicioMs = null
        sesionFechaFinMs = null
        val yaEsHoy = _fechaInicioFiltro.value == null && _fechaFinFiltro.value == null
        _uiState.update { it.copy(
            cargandoDashboard = !yaEsHoy, numDiasFiltro = 1,
            fechaInicio = inicio, fechaFin = fin,
            totalVentaPeriodo = if (yaEsHoy) it.totalVentaPeriodo else 0.0,
            visitasCount = if (yaEsHoy) it.visitasCount else 0
        ) }
        if (!yaEsHoy) {
            _fechaInicioFiltro.value = null
            _fechaFinFiltro.value = null
        }
    }

    /**
     * Reinicia fecha (Hoy), ruta/vendedor ("TODAS") y pestaña ("Faltan") al salir de Ruta hacia otra pantalla principal.
     */
    fun resetearSeleccionCompleta() {
        val (inicioHoy, finHoy) = resolverRangoAnalisisMs(null, null)

        sesionFechaInicioMs = null
        sesionFechaFinMs = null
        sesionFiltroRutaAdmin = null
        sesionFiltroEstado = FiltroEstadoRuta.FALTAN
        sesionUsuarioSeleccionoFiltro = false
        sesionUltimoAnalisisKey = null
        sesionUltimoAnalisis = null

        val yaEsHoyYMuchas = _fechaInicioFiltro.value == null &&
            _fechaFinFiltro.value == null &&
            _filtroRutaAdmin.value == null

        val cachedHoyTodas = sesionCacheAnalisisPorVista[claveVistaAnalisis(inicioHoy, finHoy, null)]

        // Actualizar UI ANTES de mutar filtros y sin trabar `cargandoDashboard` en true
        _uiState.update { st ->
            st.copy(
                cargandoDashboard = false,
                numDiasFiltro = 1,
                fechaInicio = inicioHoy,
                fechaFin = finHoy,
                filtroRutaAdmin = null,
                filtroEstadoRuta = FiltroEstadoRuta.FALTAN,
                usuarioSeleccionoFiltroEstado = false,
                totalVentaPeriodo = if (yaEsHoyYMuchas) st.totalVentaPeriodo else 0.0,
                visitasCount = if (yaEsHoyYMuchas) st.visitasCount else 0,
                analisisRuta = cachedHoyTodas ?: st.analisisRuta.copy(cargando = false)
            )
        }

        _fechaInicioFiltro.value = null
        _fechaFinFiltro.value = null
        _filtroRutaAdmin.value = null
        _analisisRefreshTrigger.value += 1
        recalcularMetaSegunRuta()
    }

    fun cargarVentasPorPeriodo(inicio: Date, fin: Date) {
        viewModelScope.launch(Dispatchers.IO) {
            val u = repositoryUsuario.obtenerUsuarioActual()
            val uid = u?.uid ?: ""
            
            val cal = Calendar.getInstance()
            cal.time = inicio
            cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
            val tInicio = cal.timeInMillis

            cal.time = fin
            cal.set(Calendar.HOUR_OF_DAY, 23); cal.set(Calendar.MINUTE, 59); cal.set(Calendar.SECOND, 59); cal.set(Calendar.MILLISECOND, 999)
            val tFin = cal.timeInMillis

            val ventas = ventaRepository.obtenerVentasPorPeriodo(uid, tInicio, tFin)
            _ventasPeriodo.value = ventas
        }
    }

    fun sobreescribirAdmin(esAdmin: Boolean) {
        _isAdminOverride.value = esAdmin
        _uiState.update { 
            it.copy(
                mostrarFiltrosAdmin = esAdmin,
                enRuta = if (esAdmin) true else it.enRuta
            ) 
        }
    }

    fun verificarRutaAsignadaLocal(uid: String) {
        viewModelScope.launch {
            val usuario = repositoryUsuario.obtenerUsuarioActual()
            val nuevoEstado = if (usuario?.ultimaRutaId != null && usuario.ultimoAlmacenId != null) {
                EstadoRuta.ConRuta(
                    nombreAlmacen = usuario.ultimoAlmacenNombre ?: "Almacén",
                    almacenId = usuario.ultimoAlmacenId
                )
            } else {
                EstadoRuta.SinRuta
            }
            _uiState.update { it.copy(estadoRuta = nuevoEstado) }
        }
    }

    private fun observarEstadoRutaReactivo() {
        repositoryUsuario.getUsuarioActual().onEach { usuario ->
            val nuevoEstado = if (usuario?.ultimaRutaId != null && usuario.ultimoAlmacenId != null) {
                EstadoRuta.ConRuta(usuario.ultimoAlmacenNombre ?: "Almacén", usuario.ultimoAlmacenId)
            } else EstadoRuta.SinRuta
            _uiState.update { it.copy(estadoRuta = nuevoEstado) }
            recalcularMetaSegunRuta()
        }.launchIn(viewModelScope)
    }

    private fun observarEstadoJornada() {
        combine(
            repositoryUsuario.getUsuarioActual(),
            _isAdminOverride
        ) { user, adminOverride -> user to adminOverride }
            .onEach { (user, adminOverride) ->
            if (user == null) return@onEach
            val puesto = user.puestoTrabajo?.trim()?.uppercase() ?: ""
            val esAdminReal = puesto == "CEO" || puesto.contains("GERENTE") || 
                             puesto.contains("SUPERVISOR") || puesto.contains("ADMIN")
            val esAdmin = adminOverride ?: esAdminReal
            
            if (esAdmin) {
                jornadaListener?.remove()
                _uiState.update { it.copy(enRuta = true) }
                return@onEach
            }

            val uid = user.uid
            val now = obtenerAhora()
            // Cargar de SharedPreferences local inmediatamente (0 ms)
            appContext?.let { ctx ->
                val prefs = ctx.getSharedPreferences("jornada_vendedor_$uid", Context.MODE_PRIVATE)
                val enRutaLocal = prefs.getBoolean("enRuta", false)
                val horaInicio = if (prefs.contains("horaInicioRuta")) {
                    prefs.getLong("horaInicioRuta", 0L).takeIf { it > 1704067200000L }
                } else null
                val esHoy = horaInicio != null && esMismoDia(horaInicio, now)
                val enRutaValida = enRutaLocal && esHoy
                if (enRutaLocal && !esHoy) {
                    prefs.edit().putBoolean("enRuta", false).remove("horaInicioRuta").apply()
                }
                _uiState.update { it.copy(enRuta = enRutaValida) }
            }

            // Escuchar Firestore de la jornada en tiempo real
            jornadaListener?.remove()
            jornadaListener = db.collection("jornadas").document(uid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null) return@addSnapshotListener
                    val activo = if (snapshot.exists()) {
                        snapshot.getBoolean("activo") ?: false
                    } else false
                    val inicio = snapshot.getTimestamp("horaInicio")?.toDate()?.time
                    val ahora = obtenerAhora()
                    val esHoy = inicio != null && esMismoDia(inicio, ahora)
                    val activoValido = activo && esHoy

                    if (activo && !esHoy) {
                        cerrarJornadaVencidaEnNube(uid, ahora)
                    }

                    val estadoFinal = if (_isAdminOverride.value == true) true else activoValido

                    appContext?.getSharedPreferences("jornada_vendedor_$uid", Context.MODE_PRIVATE)
                        ?.edit()?.apply {
                            putBoolean("enRuta", activoValido)
                            if (!activoValido) remove("horaInicioRuta")
                            apply()
                        }

                    _uiState.update { it.copy(enRuta = estadoFinal) }
                }
        }.launchIn(viewModelScope)
    }

    private fun cerrarJornadaVencidaEnNube(uid: String, nowMs: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val now = Date(nowMs)
                val data = mapOf(
                    "activo" to false,
                    "horaFin" to Timestamp(now),
                    "vendedorId" to uid,
                    "ultimaActualizacion" to Timestamp(now),
                    "cierreAutomatico" to true,
                    "motivoCierre" to "CAMBIO_DE_DIA"
                )
                db.collection("jornadas").document(uid).set(data, com.google.firebase.firestore.SetOptions.merge()).await()
            } catch (e: Exception) {
                Log.e("VentaViewModel", "Error cerrando jornada vencida en Firestore", e)
            }
        }
    }

    fun iniciarJornadaDirecta(onResultado: (Boolean, String) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val user = repositoryUsuario.obtenerUsuarioActual()
                val uid = user?.uid ?: FirebaseAuth.getInstance().currentUser?.uid ?: ""
                if (uid.isBlank()) {
                    withContext(Dispatchers.Main) { onResultado(false, "No se identificó al usuario.") }
                    return@launch
                }
                val now = Date()
                
                // Actualizar almacenamiento local de inmediato
                appContext?.getSharedPreferences("jornada_vendedor_$uid", Context.MODE_PRIVATE)
                    ?.edit()?.apply {
                        putBoolean("enRuta", true)
                        putLong("horaInicioRuta", now.time)
                        apply()
                    }
                
                _uiState.update { it.copy(enRuta = true) }

                val data = mapOf(
                    "activo" to true,
                    "horaInicio" to Timestamp(now),
                    "vendedorId" to uid,
                    "ultimaActualizacion" to Timestamp(now)
                )
                db.collection("jornadas").document(uid).set(data).await()

                try {
                    val vendedorDoc = db.collection("users").document(uid).get().await()
                    val nombreVendedor = vendedorDoc.getString("nombre") ?: user?.nombre ?: "Vendedor"
                    val fmtHora = java.text.SimpleDateFormat("hh:mm a", Locale.forLanguageTag("es-MX"))
                    val horaStr = fmtHora.format(now)
                    val dataNotif = mapOf(
                        "titulo" to "🚀 Inicio Ruta  $horaStr",
                        "mensaje" to "El colaborador $nombreVendedor ha iniciado su ruta de distribución desde ventas.",
                        "fecha" to Timestamp(now),
                        "tipo" to "RUTA_INICIO",
                        "vendedorId" to uid,
                        "leido" to false
                    )
                    db.collection("notificaciones_gerencia").add(dataNotif)
                } catch (e: Exception) {
                    Log.w("VentaViewModel", "No se pudo registrar notificación directiva", e)
                }

                withContext(Dispatchers.Main) {
                    onResultado(true, "¡Ruta iniciada con éxito! Ya puedes registrar ventas.")
                }
            } catch (e: Exception) {
                Log.e("VentaViewModel", "Error iniciando jornada directa", e)
                withContext(Dispatchers.Main) {
                    onResultado(false, "Error al iniciar ruta: ${e.message}")
                }
            }
        }
    }

    fun escucharVentasNube() {
        repositoryUsuario.getUsuarioActual()
            .onEach { user ->
                if (user == null) return@onEach
                
                val uid = FirebaseAuth.getInstance().currentUser?.uid ?: ""
                val puesto = user.puestoTrabajo?.trim() ?: ""
                val esVendedor = puesto.contains("VENDEDOR", ignoreCase = true) || puesto.contains("SUPLENTE", ignoreCase = true)
                val idParaSync = if (esVendedor) uid else ""
                val almid = user.ultimoAlmacenNombre ?: ""

                val cal = Calendar.getInstance()
                cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
                val inicio = cal.time

                salesListener?.remove()
                
                var query: Query = db.collection("ventas")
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

    fun sincronizarVentasDia(uid: String) {
        viewModelScope.launch {
            try {
                val u = repositoryUsuario.obtenerUsuarioActual()
                val almid = u?.ultimoAlmacenNombre ?: ""
                val puesto = u?.puestoTrabajo?.trim() ?: ""
                val esVendedor = puesto.contains("VENDEDOR", ignoreCase = true) || puesto.contains("SUPLENTE", ignoreCase = true)
                val idParaSync = if (esVendedor) uid else ""
                
                ventaRepository.descargarVentasDia(idParaSync, almid)
            } catch (e: Exception) {
                Log.e("VentaViewModel", "Error sync manual", e)
            }
        }
    }

    private val _searchQuery = MutableStateFlow("")
    private val _cantidades = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val _perfilSeleccionado = MutableStateFlow<PerfilVenta?>(null)
    private val _modoConsolidado = MutableStateFlow(false)
    private val _perfilesCache = MutableStateFlow<List<PerfilVenta>>(emptyList())
    private val _productosAlmacenCache = MutableStateFlow<List<ProductoEntity>>(emptyList())

    private fun observarUsuarioYPerfiles() {
        repositoryUsuario.getUsuarioActual().onEach { u ->
            val perfiles = try {
                val json = u?.perfilesVentaJson
                if (!json.isNullOrBlank()) {
                    val array = JSONArray(json)
                    (0 until array.length()).map { i ->
                        val obj = array.getJSONObject(i)
                        val filtrosArr = obj.getJSONArray("filtros")
                        val filtros = (0 until filtrosArr.length()).map { j ->
                            val fObj = filtrosArr.getJSONObject(j)
                            val catsArr = fObj.optJSONArray("categorias")
                            val cats = if (catsArr != null) (0 until catsArr.length()).map { catsArr.getString(it) } else emptyList()
                            FiltroPerfil(fObj.getString("marca"), cats)
                        }
                        PerfilVenta(obj.getString("id"), obj.getString("nombre"), filtros)
                    }
                } else emptyList()
            } catch (e: Exception) {
                emptyList()
            }
            
            // 🔥 Actualizar cache y estado de forma atómica para evitar saltos
            val selected = _perfilSeleccionado.value ?: perfiles.firstOrNull()
            
            _perfilesCache.value = perfiles
            _perfilSeleccionado.value = selected
            
            val puesto = u?.puestoTrabajo?.trim()?.uppercase() ?: ""
            val esAdminReal = puesto == "CEO" || puesto.contains("GERENTE") || 
                             puesto.contains("SUPERVISOR") || puesto.contains("ADMIN")

            _uiState.update { it.copy(
                perfilesDisponibles = perfiles, 
                perfilSeleccionado = selected,
                mostrarFiltrosAdmin = _isAdminOverride.value ?: esAdminReal
            ) }
        }.launchIn(viewModelScope)
    }

    private fun observarBaseInventario() {
        // 🔥 Refuerzo de carga: Observamos el cambio de almacén y cargamos solo lo que pertenece a ese almacén
        _uiState.map { it.estadoRuta }.distinctUntilChanged().flatMapLatest { estado ->
            val almacenId = (estado as? EstadoRuta.ConRuta)?.almacenId
            if (!almacenId.isNullOrEmpty()) {
                repositoryInventario.obtenerProductosLocal().map { lista ->
                    // Filtro estricto por almacén ID para evitar ver inventario de otros
                    lista.filter { it.id.contains(almacenId, ignoreCase = true) }
                }
            } else {
                flowOf(emptyList())
            }
        }.onEach { filtrados ->
            Log.d("VentaViewModel", "Inventario filtrado por almacén cargado: ${filtrados.size} productos")
            _productosAlmacenCache.value = filtrados 
        }.launchIn(viewModelScope)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun observarInventarioOptimizado() {
        combine(
            _productosAlmacenCache, 
            _perfilSeleccionado, 
            _searchQuery, 
            _cantidades, 
            _modoConsolidado
        ) { productos: List<ProductoEntity>, perfil: PerfilVenta?, query: String, cants: Map<String, Int>, consolidado: Boolean ->
            
            val perfiles = _perfilesCache.value
            val subtotales = mutableMapOf<String, Double>()
            
            // 1. Calcular subtotales por perfil (Analizando todo el catálogo local)
            perfiles.forEach { pVenta ->
                val suma = productos.filter { p ->
                    val c = cants[p.productoId] ?: cants[p.id] ?: 0
                    if (c > 0) {
                        pVenta.filtros.any { f ->
                            val mMatch = p.marca.trim().equals(f.marca.trim(), ignoreCase = true)
                            val cMatch = if (f.categorias.isNotEmpty()) f.categorias.any { it.trim().equals(p.categoria?.trim() ?: "", ignoreCase = true) } else true
                            mMatch && cMatch
                        }
                    } else false
                }.sumOf { (cants[it.productoId] ?: cants[it.id] ?: 0) * it.precio }
                if (suma > 0) subtotales[pVenta.nombre] = suma
            }

            val filtros = perfil?.filtros ?: emptyList()
            
            // 2. Filtrar por perfil y búsqueda
            val filtrados = productos.filter { p ->
                val matchesProfile = if (filtros.isEmpty()) true 
                else filtros.any { f -> 
                    (f.marca.isEmpty() || p.marca.equals(f.marca, ignoreCase = true)) &&
                    (f.categorias.isEmpty() || f.categorias.any { it.equals(p.categoria, ignoreCase = true) })
                }
                matchesProfile && p.nombre.contains(query, ignoreCase = true)
            }

            // 3. DE-DUPLICACIÓN
            val unicos = filtrados.groupBy { it.productoId.ifEmpty { it.nombre } }
                .map { entry -> 
                    entry.value.maxByOrNull { it.cantidadDisponible } ?: entry.value.first() 
                }

            // 4. Mapear a Plantilla_Producto
            val listaMapeada = unicos.map { p ->
                val cantidad = cants[p.productoId] ?: cants[p.id] ?: 0
                
                Plantilla_Producto(
                    id = p.id,
                    nombre = p.nombre,
                    precio = p.precio,
                    cantidad = cantidad,
                    cantidadDisponible = p.cantidadDisponible,
                    imagenUrl = p.imagenUrl ?: "",
                    cantidadUnitario = p.cantidadUnitario,
                    unidadesPorDisplay = p.unidadesPorDisplay,
                    gramosVenta = p.gramosVenta,
                    precioCompra = p.precioCompra,
                    marca = p.marca,
                    categoria = p.categoria ?: "General"
                )
            }.sortedWith(compareBy({ it.categoria }, { it.nombre }))

            DataSnapshot(listaMapeada, subtotales, consolidado)
        }.onEach { result ->
            val totalVenta = if (result.consolidado) result.subtotales.values.sum() else result.lista.sumOf { it.cantidad * it.precio }
            
            _uiState.update { it.copy(
                catalogoCompleto = result.lista, 
                productosEnCarrito = result.lista, 
                totalVenta = totalVenta,
                subtotalesPorPerfil = result.subtotales,
                modoConsolidado = result.consolidado,
                isLoadingInventario = false
            ) }
        }.launchIn(viewModelScope)
    }

    private data class DataSnapshot(
        val lista: List<Plantilla_Producto>,
        val subtotales: Map<String, Double>,
        val consolidado: Boolean
    )

    fun toggleModoConsolidado() {
        _modoConsolidado.value = !_modoConsolidado.value
    }

    fun seleccionarPerfil(perfil: PerfilVenta) {
        _perfilSeleccionado.value = perfil
        _uiState.update { it.copy(perfilSeleccionado = perfil) }
    }

    fun onSearchQueryChanged(q: String) {
        _searchQuery.value = q
        _uiState.update { it.copy(searchQuery = q) }
    }

    fun actualizarCantidad(id: String, nueva: Int) {
        // Encontrar el producto en el cache para obtener su productoId base (sin warehouse)
        val producto = _productosAlmacenCache.value.find { it.id == id }
        val idMapa = producto?.productoId ?: id.split("_")[0]

        val current = _cantidades.value.toMutableMap()
        if (nueva <= 0) {
            current.remove(idMapa)
            current.remove(id) // Por seguridad borrar ambos
        } else {
            current[idMapa] = nueva
        }
        _cantidades.value = current
        _uiState.update { it.copy(cantidades = current) }
    }

    fun limpiarCarrito() {
        _cantidades.value = emptyMap()
        _uiState.update { it.copy(
            cantidades = emptyMap(),
            totalVenta = 0.0,
            productosEnCarrito = _uiState.value.catalogoCompleto.map { it.copy(cantidad = 0) }
        ) }
    }

    private var clientePrecargadoId: String? = null

    fun precargarUltimaVenta(clienteId: String) {
        // 🔥 Si ya se precargó para este cliente en esta sesión activa, o el usuario ya tiene productos en el carrito, NO sobreescribir
        if (clientePrecargadoId == clienteId || _cantidades.value.isNotEmpty()) {
            Log.d("VentaViewModel", "ℹ️ Precarga omitida: sesión activa o carrito no vacío para cliente: $clienteId")
            return
        }
        clientePrecargadoId = clienteId

        viewModelScope.launch {
            try {
                Log.d("VentaViewModel", "🔍 Iniciando precarga inteligente Offline-First para: $clienteId")
                
                // 1. INTENTO INSTANTÁNEO (ROOM)
                ejecutarAnalisisPrecargaLocal(clienteId)

                // 2. REFRESCO EN SEGUNDO PLANO (FIRESTORE) - No bloquea la UI
                viewModelScope.launch(Dispatchers.IO) {
                    try {
                        ventaRepository.descargarHistorialCliente90Dias(clienteId)
                        // Si la descarga trajo algo nuevo y el carrito sigue vacío, volvemos a analizar
                        if (_cantidades.value.isEmpty()) {
                            withContext(Dispatchers.Main) {
                                ejecutarAnalisisPrecargaLocal(clienteId)
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("VentaViewModel", "Error sync background", e)
                    }
                }
            } catch (e: Exception) {
                Log.e("VentaViewModel", "Error en flujo precarga", e)
            }
        }
    }

    private suspend fun ejecutarAnalisisPrecargaLocal(clienteId: String) {
        try {
            // 🔥 Protección: Si el usuario ya modificó cantidades mientras corría la corrutina, no sobreescribir su trabajo
            if (_cantidades.value.isNotEmpty()) {
                Log.d("VentaViewModel", "ℹ️ Omitiendo aplicar precarga porque el usuario ya tiene productos en el carrito.")
                return
            }

            // Obtener todo el historial local
            val historial = ventaRepository.obtenerTodoHistorialCliente(clienteId)
            if (historial.isEmpty()) return

            // Agrupar tickets por DÍA
            val ticketsPorDia = historial.groupBy { v ->
                val cal = Calendar.getInstance().apply { timeInMillis = v.fecha }
                "${cal.get(Calendar.YEAR)}_${cal.get(Calendar.DAY_OF_YEAR)}"
            }.toList().sortedByDescending { it.second.maxOf { v -> v.fecha } }

            // Buscar hacia atrás el primer día con ventas reales
            for (diaEntry in ticketsPorDia) {
                val ticketsDelDia = diaEntry.second
                val mapaConsolidado = mutableMapOf<String, Int>()
                var algunaVentaConDetalles = false

                for (ticket in ticketsDelDia) {
                    if (ticket.estado == "CANCELADA") continue
                    val detalles = ventaRepository.obtenerDetallesDeVenta(ticket.id)
                    
                    if (detalles.isEmpty() && ticket.total > 0) {
                        // Si no hay detalles locales, intentar descarga rápida (solo si hay internet)
                        val ticketNube = withContext(Dispatchers.IO) { 
                            try { ventaRepository.obtenerTicketCompletoFirestore(ticket.id) } catch(e: Exception) { null }
                        }
                        ticketNube?.productos?.forEach { p ->
                            val prodLocal = _uiState.value.catalogoCompleto.find { it.nombre == p.nombre }
                            val idFinal = prodLocal?.id?.split("_")?.get(0) ?: p.nombre 
                            mapaConsolidado[idFinal] = (mapaConsolidado[idFinal] ?: 0) + p.cantidad
                            algunaVentaConDetalles = true
                        }
                    } else {
                        detalles.forEach { d ->
                            val idProd = d.productoId 
                            mapaConsolidado[idProd] = (mapaConsolidado[idProd] ?: 0) + d.cantidad
                            algunaVentaConDetalles = true
                        }
                    }
                }

                if (algunaVentaConDetalles && mapaConsolidado.values.any { it > 0 }) {
                    if (_cantidades.value.isNotEmpty()) return
                    _cantidades.value = mapaConsolidado
                    val catalogo = _uiState.value.catalogoCompleto
                    if (catalogo.isNotEmpty()) {
                        val total = catalogo.sumOf { p -> 
                            val idBase = p.id.split("_")[0]
                            (mapaConsolidado[idBase] ?: 0) * p.precio 
                        }
                        _uiState.update { it.copy(cantidades = mapaConsolidado, totalVenta = total) }
                    } else {
                        _uiState.update { it.copy(cantidades = mapaConsolidado) }
                    }
                    Log.i("VentaViewModel", "✅ Precarga Local exitosa: ${Date(ticketsDelDia.first().fecha)}")
                    return
                }
            }
        } catch (e: Exception) {
            Log.e("VentaViewModel", "Error en analisis local", e)
        }
    }

    fun monitorearGeocerca(lat: Double, lng: Double, clienteId: String = "") {
        jobGeocerca?.cancel()
        val inicioMonitoreoMs = SystemClock.elapsedRealtime()
        ultimoGeoLat = 0.0
        ultimoGeoLng = 0.0
        ultimoOrigenValidacion = "SIN_GPS_CON_FOTO"
        ultimaHoraLlegadaLocal = 0L
        ultimoVisitaIdDetectado = null

        _uiState.update {
            it.copy(
                distanciaAlClienteMetros = -1f,
                precisionGpsMetros = -1f,
                estadoGeocerca = if (lat == 0.0 && lng == 0.0) EstadoGeocerca.SIN_GPS else EstadoGeocerca.VALIDANDO,
                estaEnRango = false,
                requiereFotoEvidencia = true,
                alertaMockGps = false,
                tiempoPermanenciaSeg = 0L
            )
        }

        val tickerFlow = flow {
            while (true) {
                emit(Unit)
                delay(5000)
            }
        }

        jobGeocerca = viewModelScope.launch {
            combine(
                LocationState.ultimaUbicacion,
                LocationState.ultimoFixFino,
                LocationState.alertaMockGps,
                LocationState.visitaActiva,
                tickerFlow
            ) { ultima, fixFino, alertaMock, visitaActiva, _ ->
                Triple(Pair(ultima, fixFino), Pair(alertaMock, visitaActiva), SystemClock.elapsedRealtime())
            }.collect { (locs, flags, elapsedAhoraMs) ->
                val (ultima, fixFino) = locs
                val (alertaMock, visitaActiva) = flags
                val results = FloatArray(1)

                val esMockActual = alertaMock || (ultima != null && LocationCompat.isMock(ultima))
                if (esMockActual) {
                    ultimoGeoLat = ultima?.latitude ?: 0.0
                    ultimoGeoLng = ultima?.longitude ?: 0.0
                    ultimoOrigenValidacion = "MOCK_GPS_BLOQUEADO"
                    val dist = if (ultima != null && (lat != 0.0 || lng != 0.0)) {
                        android.location.Location.distanceBetween(ultima.latitude, ultima.longitude, lat, lng, results)
                        results[0]
                    } else -1f
                    _uiState.update {
                        it.copy(
                            distanciaAlClienteMetros = dist,
                            precisionGpsMetros = ultima?.accuracy ?: -1f,
                            estadoGeocerca = EstadoGeocerca.UBICACION_SIMULADA,
                            estaEnRango = false,
                            requiereFotoEvidencia = true,
                            alertaMockGps = true,
                            tiempoPermanenciaSeg = 0L
                        )
                    }
                    return@collect
                }

                if (lat == 0.0 && lng == 0.0) {
                    ultimoGeoLat = ultima?.latitude ?: 0.0
                    ultimoGeoLng = ultima?.longitude ?: 0.0
                    ultimoOrigenValidacion = "SIN_COORDENADAS_CLIENTE"
                    _uiState.update {
                        it.copy(
                            distanciaAlClienteMetros = -1f,
                            precisionGpsMetros = ultima?.accuracy ?: -1f,
                            estadoGeocerca = EstadoGeocerca.SIN_GPS,
                            estaEnRango = false,
                            requiereFotoEvidencia = true,
                            alertaMockGps = false,
                            tiempoPermanenciaSeg = 0L
                        )
                    }
                    return@collect
                }

                val nowReal = obtenerAhora()
                val visitaClienteActiva = if (visitaActiva != null && clienteId.isNotEmpty() && visitaActiva.clienteId == clienteId) visitaActiva else null
                var permanenciaSeg = if (visitaClienteActiva != null) {
                    ((nowReal - visitaClienteActiva.horaLlegadaMs) / 1000L).coerceAtLeast(0L)
                } else 0L

                if (visitaClienteActiva != null) {
                    ultimaHoraLlegadaLocal = visitaClienteActiva.horaLlegadaMs
                    ultimoVisitaIdDetectado = visitaClienteActiva.visitaId
                }

                val edadUltimaMs = if (ultima != null) {
                    (SystemClock.elapsedRealtimeNanos() - ultima.elapsedRealtimeNanos) / 1_000_000L
                } else Long.MAX_VALUE

                if (ultima != null && edadUltimaMs in 0L..120_000L) {
                    android.location.Location.distanceBetween(ultima.latitude, ultima.longitude, lat, lng, results)
                    val distancia = results[0]
                    val acc = if (ultima.hasAccuracy()) ultima.accuracy else 999f
                    val radioEfectivo = 25f + min(acc, 15f)

                    ultimoGeoLat = ultima.latitude
                    ultimoGeoLng = ultima.longitude

                    val enRangoDirecto = acc <= 35f && distancia <= radioEfectivo
                    val enRangoConVisita = visitaClienteActiva != null && distancia <= 50f

                    if (enRangoDirecto || enRangoConVisita) {
                        ultimoOrigenValidacion = if (enRangoConVisita) "VISITA_ACTIVA_EN_RANGO" else "GPS_DIRECTO_EN_RANGO"
                        if (ultimaHoraLlegadaLocal == 0L) ultimaHoraLlegadaLocal = nowReal
                        _uiState.update {
                            it.copy(
                                distanciaAlClienteMetros = distancia,
                                precisionGpsMetros = acc,
                                estadoGeocerca = EstadoGeocerca.DENTRO_RANGO,
                                estaEnRango = true,
                                requiereFotoEvidencia = false,
                                alertaMockGps = false,
                                tiempoPermanenciaSeg = permanenciaSeg
                            )
                        }
                        return@collect
                    }

                    // Si la precisión es muy pobre (> 50m), revisamos ventana de gracia bajo techo
                    if (acc > 50f) {
                        val gracia = evaluarVentanaGraciaBajoTecho(lat, lng, clienteId, fixFino, visitaClienteActiva, nowReal)
                        if (gracia != null) {
                            ultimoGeoLat = gracia.first
                            ultimoGeoLng = gracia.second
                            ultimoOrigenValidacion = "VENTANA_GRACIA_BAJO_TECHO"
                            permanenciaSeg = maxOf(permanenciaSeg, gracia.fifth)
                            _uiState.update {
                                it.copy(
                                    distanciaAlClienteMetros = gracia.third,
                                    precisionGpsMetros = gracia.fourth,
                                    estadoGeocerca = EstadoGeocerca.DENTRO_RANGO,
                                    estaEnRango = true,
                                    requiereFotoEvidencia = false,
                                    alertaMockGps = false,
                                    tiempoPermanenciaSeg = permanenciaSeg
                                )
                            }
                        } else {
                            ultimoOrigenValidacion = "GPS_BAJA_PRECISION_CON_FOTO"
                            _uiState.update {
                                it.copy(
                                    distanciaAlClienteMetros = distancia,
                                    precisionGpsMetros = acc,
                                    estadoGeocerca = EstadoGeocerca.SIN_GPS,
                                    estaEnRango = false,
                                    requiereFotoEvidencia = true,
                                    alertaMockGps = false,
                                    tiempoPermanenciaSeg = permanenciaSeg
                                )
                            }
                        }
                        return@collect
                    }

                    // GPS preciso pero fuera de rango
                    ultimoOrigenValidacion = "FUERA_DE_RANGO_CON_FOTO"
                    _uiState.update {
                        it.copy(
                            distanciaAlClienteMetros = distancia,
                            precisionGpsMetros = acc,
                            estadoGeocerca = EstadoGeocerca.FUERA_RANGO,
                            estaEnRango = false,
                            requiereFotoEvidencia = true,
                            alertaMockGps = false,
                            tiempoPermanenciaSeg = permanenciaSeg
                        )
                    }
                } else {
                    // Sin señal GPS o fix obsoleto (>120s): revisar ventana de gracia bajo techo (últimos 5 min)
                    val gracia = evaluarVentanaGraciaBajoTecho(lat, lng, clienteId, fixFino, visitaClienteActiva, nowReal)
                    if (gracia != null) {
                        ultimoGeoLat = gracia.first
                        ultimoGeoLng = gracia.second
                        ultimoOrigenValidacion = "VENTANA_GRACIA_BAJO_TECHO"
                        permanenciaSeg = maxOf(permanenciaSeg, gracia.fifth)
                        _uiState.update {
                            it.copy(
                                distanciaAlClienteMetros = gracia.third,
                                precisionGpsMetros = gracia.fourth,
                                estadoGeocerca = EstadoGeocerca.DENTRO_RANGO,
                                estaEnRango = true,
                                requiereFotoEvidencia = false,
                                alertaMockGps = false,
                                tiempoPermanenciaSeg = permanenciaSeg
                            )
                        }
                    } else {
                        val estadoSinGps = if (ultima == null && (elapsedAhoraMs - inicioMonitoreoMs) < 8_000L) {
                            EstadoGeocerca.VALIDANDO
                        } else {
                            EstadoGeocerca.SIN_GPS
                        }
                        ultimoGeoLat = 0.0
                        ultimoGeoLng = 0.0
                        ultimoOrigenValidacion = "SIN_GPS_CON_FOTO"
                        _uiState.update {
                            it.copy(
                                distanciaAlClienteMetros = -1f,
                                precisionGpsMetros = -1f,
                                estadoGeocerca = estadoSinGps,
                                estaEnRango = false,
                                requiereFotoEvidencia = true,
                                alertaMockGps = false,
                                tiempoPermanenciaSeg = 0L
                            )
                        }
                    }
                }
            }
        }
    }

    private data class GraciaResult(
        val first: Double,
        val second: Double,
        val third: Float,
        val fourth: Float,
        val fifth: Long
    )

    private suspend fun evaluarVentanaGraciaBajoTecho(
        latTienda: Double,
        lngTienda: Double,
        clienteId: String,
        fixFino: android.location.Location?,
        visitaActiva: com.gruposanangel.delivery.SegundoPlano.VisitaActivaInfo?,
        nowReal: Long
    ): GraciaResult? {
        if (visitaActiva != null) {
            val perm = ((nowReal - visitaActiva.horaLlegadaMs) / 1000L).coerceAtLeast(0L)
            return GraciaResult(
                visitaActiva.latLlegada,
                visitaActiva.lngLlegada,
                visitaActiva.distanciaMinimaMetros,
                visitaActiva.mejorPrecisionMetros,
                perm
            )
        }

        if (fixFino != null) {
            val edadFinoMs = (SystemClock.elapsedRealtimeNanos() - fixFino.elapsedRealtimeNanos) / 1_000_000L
            if (edadFinoMs in 0L..300_000L && !LocationCompat.isMock(fixFino)) {
                val results = FloatArray(1)
                android.location.Location.distanceBetween(fixFino.latitude, fixFino.longitude, latTienda, lngTienda, results)
                val distFino = results[0]
                val radioFino = 25f + min(fixFino.accuracy, 15f)
                if (distFino <= radioFino) {
                    if (ultimaHoraLlegadaLocal == 0L) ultimaHoraLlegadaLocal = fixFino.time
                    return GraciaResult(fixFino.latitude, fixFino.longitude, distFino, fixFino.accuracy, 0L)
                }
            }
        }

        if (visitaDao != null && clienteId.isNotEmpty()) {
            val reciente = withContext(Dispatchers.IO) {
                visitaDao?.obtenerVisitaReciente(clienteId, nowReal - 300_000L)
            }
            if (reciente != null && !reciente.alertaMockGps && reciente.distanciaMinimaMetros <= 40f) {
                ultimaHoraLlegadaLocal = reciente.horaLlegada
                ultimoVisitaIdDetectado = reciente.id
                return GraciaResult(
                    reciente.latLlegada,
                    reciente.lngLlegada,
                    reciente.distanciaMinimaMetros,
                    reciente.mejorPrecisionMetros,
                    reciente.tiempoPermanenciaSeg
                )
            }
        }

        return null
    }

    fun registrarAjusteDoble(
        ticketId: String,
        clienteId: String?,
        productoEntra: Plantilla_Producto,
        productoSale: Plantilla_Producto,
        cantidad: Int,
        tipoOperacion: String,
        motivo: String?,
        onSuccess: () -> Unit
    ) {
        Log.i("VentaViewModel", "Registrando ajuste doble: $tipoOperacion")
        viewModelScope.launch {
            try {
                val u = repositoryUsuario.obtenerUsuarioActual()
                val uid = u?.uid ?: ""
                val almacen = u?.ultimoAlmacenNombre ?: ""
                
                repositoryInventario.registrarDobleMovimiento(
                    tipoOperacion = tipoOperacion,
                    productoEntra = productoEntra,
                    productoSale = productoSale,
                    cantidad = cantidad,
                    vendedorId = uid,
                    almacenNombre = almacen,
                    clienteId = clienteId,
                    ticketId = ticketId,
                    motivo = motivo
                )
                withContext(Dispatchers.Main) {
                    onSuccess()
                }
            } catch (e: Exception) {
                Log.e("VentaViewModel", "Error en ajuste doble", e)
            }
        }
    }

    fun procesarVenta(
        clienteId: String, clienteNombre: String, clienteFotoUrl: String?,
        metodoPago: String, rutaId: String? = null, rutaNombre: String? = null,
        fotoEvidenciaUrl: String? = null, motivoVisita: String? = null,
        onResultado: (Boolean, String, String) -> Unit
    ) {
        if (_uiState.value.estaProcesando) return
        if (!_uiState.value.enRuta) {
            onResultado(false, "Debes iniciar jornada", "")
            return
        }
        val stateSnapshot = _uiState.value
        val esNoVenta = !motivoVisita.isNullOrBlank()
        // Fotografía obligatoria en TODOS los motivos de No Venta (incluyendo Admin)
        // y en ventas con productos cuando están fuera de rango/sin GPS (salvo Admin override)
        val requiereFotoObligatoria = esNoVenta || (stateSnapshot.requiereFotoEvidencia && _isAdminOverride.value != true)
        if (requiereFotoObligatoria && fotoEvidenciaUrl.isNullOrBlank()) {
            val mensajeFoto = if (esNoVenta) {
                "Evidencia fotográfica obligatoria para registrar un motivo de no venta."
            } else {
                "Evidencia fotográfica obligatoria: estás fuera de rango o sin señal GPS."
            }
            onResultado(false, mensajeFoto, "")
            return
        }

        _uiState.update { it.copy(estaProcesando = true) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val u = repositoryUsuario.obtenerUsuarioActual()
                val uid = u?.uid ?: ""
                val nom = u?.nombre ?: "Vendedor"
                val almId = (_uiState.value.estadoRuta as? EstadoRuta.ConRuta)?.almacenId
                    ?: u?.ultimoAlmacenId?.takeIf { it.isNotBlank() }
                    ?: u?.ultimoAlmacenNombre?.takeIf { it.isNotBlank() }
                
                // 🔥 SI ESTAMOS EN MODO CONSOLIDADO, TOMAMOS TODOS LOS PRODUCTOS CON CANTIDAD > 0 DE TODO EL CATÁLOGO LOCAL
                val prods = if (esNoVenta) {
                    emptyList()
                } else if (_uiState.value.modoConsolidado) {
                    val allCants = _cantidades.value
                    _productosAlmacenCache.value.filter { p -> 
                        (allCants[p.productoId] ?: allCants[p.id] ?: 0) > 0 
                    }.map { p ->
                        Plantilla_Producto(
                            id = p.id,
                            nombre = p.nombre,
                            precio = p.precio,
                            cantidad = allCants[p.productoId] ?: allCants[p.id] ?: 0
                        )
                    }
                } else {
                    _uiState.value.catalogoCompleto.filter { it.cantidad > 0 }
                }

                val nowReal = obtenerAhora()
                val horaLlegada = if (ultimaHoraLlegadaLocal > 0L) ultimaHoraLlegadaLocal else nowReal
                val permanenciaFinal = if (stateSnapshot.tiempoPermanenciaSeg > 0L) {
                    stateSnapshot.tiempoPermanenciaSeg
                } else {
                    ((nowReal - horaLlegada) / 1000L).coerceAtLeast(0L)
                }
                val latReal = ultimoGeoLat
                val lngReal = ultimoGeoLng
                val visitaIdFinal = ultimoVisitaIdDetectado ?: UUID.randomUUID().toString()
                val origenFinal = if (!esNoVenta && _isAdminOverride.value == true && fotoEvidenciaUrl.isNullOrBlank() && !stateSnapshot.estaEnRango) {
                    "ADMIN_OVERRIDE"
                } else {
                    ultimoOrigenValidacion
                }

                val vId = ventaRepository.guardarVentaLocal(
                    clienteId, clienteNombre, clienteFotoUrl, prods, 0.0, metodoPago,
                    uid, nom, almId, 
                    // 🔥 ATRIBUCIÓN REAL: Usamos la ruta operativa del vendedor (ej: R1C) 
                    rutaId = u?.ultimaRutaId ?: rutaId, 
                    rutaNombre = u?.ultimaRutaNombre ?: rutaNombre, 
                    latitud = latReal, longitud = lngReal,
                    fueraDeRango = !stateSnapshot.estaEnRango, 
                    fotoEvidencia = fotoEvidenciaUrl, 
                    motivoVisita = motivoVisita,
                    distanciaAlClienteMetros = stateSnapshot.distanciaAlClienteMetros,
                    precisionGpsMetros = stateSnapshot.precisionGpsMetros,
                    tiempoPermanenciaSeg = permanenciaFinal,
                    horaLlegadaLocal = horaLlegada,
                    origenValidacion = origenFinal,
                    alertaMockGps = stateSnapshot.alertaMockGps,
                    visitaId = visitaIdFinal
                )

                // Vincular o registrar la visita en Room para trazabilidad completa
                try {
                    val prefijoTipo = if (esNoVenta) "NO_VENTA" else "VENTA"
                    val tipoVisita = when {
                        stateSnapshot.alertaMockGps -> "${prefijoTipo}_MOCK_GPS"
                        stateSnapshot.estaEnRango -> "${prefijoTipo}_EN_RANGO"
                        stateSnapshot.estadoGeocerca == EstadoGeocerca.SIN_GPS -> "${prefijoTipo}_SIN_GPS"
                        else -> "${prefijoTipo}_FUERA_RANGO"
                    }
                    if (ultimoVisitaIdDetectado != null) {
                        visitaDao?.vincularVenta(ultimoVisitaIdDetectado!!, vId, tipoVisita)
                    } else {
                        val fechaDia = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowReal))
                        visitaDao?.insertarOActualizar(
                            VisitaEntity(
                                id = visitaIdFinal,
                                clienteId = clienteId,
                                clienteNombre = clienteNombre,
                                vendedorId = uid,
                                rutaId = u?.ultimaRutaId ?: u?.ultimaRutaNombre ?: rutaId ?: "",
                                fechaDia = fechaDia,
                                horaLlegada = horaLlegada,
                                horaSalida = nowReal,
                                tiempoPermanenciaSeg = permanenciaFinal,
                                distanciaMinimaMetros = stateSnapshot.distanciaAlClienteMetros,
                                mejorPrecisionMetros = stateSnapshot.precisionGpsMetros,
                                latLlegada = latReal,
                                lngLlegada = lngReal,
                                latSalida = latReal,
                                lngSalida = lngReal,
                                estado = "COMPLETADA",
                                tipoValidacion = tipoVisita,
                                ventaIdAsociada = vId,
                                alertaMockGps = stateSnapshot.alertaMockGps,
                                sincronizado = false
                            )
                        )
                    }
                    appContext?.let {
                        com.gruposanangel.delivery.SegundoPlano.scheduleSyncWorkers(it)
                    }
                } catch (e: Exception) {
                    Log.w("VentaViewModel", "No se pudo registrar visita vinculada: ${e.message}")
                }

                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(estaProcesando = false) }
                    onResultado(true, "Venta guardada", vId)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(estaProcesando = false) }
                    onResultado(false, "Error: ${e.message}", "")
                }
            }
        }
    }

    fun anularVenta(vId: String, motivo: String, onRes: (Boolean, String) -> Unit) {
        _uiState.update { it.copy(estaProcesando = true) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val u = repositoryUsuario.obtenerUsuarioActual()
                val adminUid = u?.uid ?: ""
                val adminNombre = u?.nombre ?: "Admin"
                val result = ventaRepository.anularVenta(vId, motivo, adminUid, adminNombre)
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(estaProcesando = false) }
                    onRes(result.first, result.second)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(estaProcesando = false) }
                    onRes(false, e.message ?: "Error al anular venta")
                }
            }
        }
    }

    // 🔥 MÉTODOS DE CONSULTA PARA DETALLES DE VENTA
    suspend fun obtenerTicketCompleto(ticketId: String): TicketVentaCompleto? {
        return withContext(Dispatchers.IO) {
            ventaRepository.obtenerTicketCompleto(ticketId)
        }
    }

    suspend fun obtenerVentaPorId(ventaId: String): VentaEntity? {
        return withContext(Dispatchers.IO) {
            ventaRepository.obtenerVentaPorId(ventaId)
        }
    }

    suspend fun obtenerDetallesDeVenta(ventaId: String): List<VentaDetalleEntity> {
        return withContext(Dispatchers.IO) {
            ventaRepository.obtenerDetallesDeVenta(ventaId)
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

    init {
        if (escucharJornada) {
            val currentUid = FirebaseAuth.getInstance().currentUser?.uid
            if (appContext != null && currentUid != null) {
                val prefs = appContext.getSharedPreferences("jornada_vendedor_$currentUid", Context.MODE_PRIVATE)
                val enRutaLocal = prefs.getBoolean("enRuta", false)
                val horaInicioLocal = if (prefs.contains("horaInicioRuta")) {
                    prefs.getLong("horaInicioRuta", 0L).takeIf { it > 1704067200000L }
                } else null
                val now = obtenerAhora()
                val esHoy = horaInicioLocal != null && esMismoDia(horaInicioLocal, now)
                val enRutaValida = enRutaLocal && esHoy
                if (enRutaLocal && !esHoy) {
                    prefs.edit().putBoolean("enRuta", false).remove("horaInicioRuta").apply()
                }
                _uiState.update { it.copy(enRuta = enRutaValida) }
            }
        }
        observarUsuarioYPerfiles()
        observarBaseInventario()
        observarInventarioOptimizado()
        observarEstadoRutaReactivo()
        if (escucharJornada) {
            observarEstadoJornada()
        }
        if (!modoLigero) {
            appContext?.let { ctxApp ->
                val dbRoom = AppDatabase.getDatabase(ctxApp)
                RepositoryRuta.iniciarSincronizacionTiempoReal(dbRoom.itinerarioDao(), dbRoom.rutaDao())
            }
            ItinerarioDiaOverrideManager.iniciarEscuchaOverridesHoy()
            inicializarFiltroSesion()
            escucharVentasNube()
            escucharUsuarios()
            escucharRutas()
            escucharMetasRutas()
            observarMetaInteligente()
            observarAnalisisRuta()
        }
    }

    override fun onCleared() {
        super.onCleared()
        salesListener?.remove()
        rutasListener?.remove()
        usersListener?.remove()
        jornadaListener?.remove()
        metasRutasListener?.remove()
        jobGeocerca?.cancel()
    }
}

class VentaViewModelFactory(
    private val repositoryInventario: RepositoryInventario,
    private val ventaRepository: VentaRepository,
    private val repositoryUsuario: RepositoryUsuario,
    private val clienteDao: com.gruposanangel.delivery.data.ClienteDao? = null,
    private val context: Context? = null,
    private val modoLigero: Boolean = false,
    private val escucharJornada: Boolean = true
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return VentaViewModel(
            repositoryInventario = repositoryInventario,
            ventaRepository = ventaRepository,
            repositoryUsuario = repositoryUsuario,
            clienteDao = clienteDao,
            context = context,
            modoLigero = modoLigero,
            escucharJornada = escucharJornada
        ) as T
    }
}
