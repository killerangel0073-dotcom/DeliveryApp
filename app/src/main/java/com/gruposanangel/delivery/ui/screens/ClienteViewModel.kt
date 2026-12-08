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
import com.gruposanangel.delivery.data.ItinerarioDiaOverrideManager
import com.gruposanangel.delivery.data.VentaDetalleEntity

data class RutaOpcionItinerario(
    val id: String,
    val nombre: String,
    val rutaEspejoId: String = ""
) {
    fun candidatas(): List<String> = listOf(rutaEspejoId, nombre, id)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
}

// 🔥 Estructura para agrupar datos del plan del día y evitar múltiples disparos
data class PlanHoy(
    val dia: String = "",
    val ciclo: String = "",
    val diaCalendario: String = "",
    val cicloCalendario: String = "",
    val idsProgramados: Set<String> = emptySet(),
    val ordenPorCliente: Map<String, Int> = emptyMap(),
    val itinerarioId: String = "",
    val itinerarioIdsPosibles: Set<String> = emptySet(),
    val rutaId: String = "",
    val rutaNombre: String = "",
    val esOverride: Boolean = false
)

internal data class InteligenciaClienteResumen(
    val promedioCompra: Double = 0.0,
    val visitasConCompra: Int = 0,
    val cerosSeguidos: Int = 0,
    val adelantoReciente: Boolean = false,
    val etiquetaAdelanto: String = "",
    val ultimasVisitas: List<VisitaHistorialSlotPdf> = emptyList(),
    val ultimaCompraHistorica: Pair<Long, Double>? = null,
    val primeraActividadHistoricaMs: Long? = null,
    val totalComprasHistoricas: Int = 0,
    val compraAnticipada: Pair<Long, Double>? = null
)

internal data class MetaInteligenteClientesPack(
    val metaDia: Double? = null,
    val esMetaInteligente: Boolean = false,
    val cargando: Boolean = false,
    val metasPorCliente: Map<String, MetaClienteProyectadoRuta> = emptyMap()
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
    val metaInteligenteDia: Double? = null,
    val esMetaInteligente: Boolean = false,
    val metaInteligenteCargando: Boolean = false,
    val ventaHoyPerfil: Double = 0.0,      // 🔥 Venta del día filtrada por perfil
    val nombrePerfilActivo: String = "",   // 🔥 Nombre del perfil (Delisa, Frituras, etc)
    val visitasPasadasCount: Int = 0,
    val filtrandoSoloCicloAnterior: Boolean = false,
    val fechaCicloAnterior: Long? = 0L,
    val cicloHoy: String = "",
    val diaHoy: String = "",
    val diaCalendarioHoy: String = "",
    val cicloCalendarioHoy: String = "",
    val esRutaVacia: Boolean = false,
    val clientesVisitadosHoy: Map<String, Pair<Double, Long>> = emptyMap(),
    val isSyncing: Boolean = false,
    val lastSyncTime: Long? = null,
    val isRealtimeActive: Boolean = false,
    val puedeGestionarItinerarioYTodasRutas: Boolean = false,
    val esItinerarioPersonalizado: Boolean = false,
    val rutaItinerarioNombre: String = "",
    val viendoTodasLasRutas: Boolean = false,
    val rutasDisponibles: List<RutaOpcionItinerario> = emptyList()
)

class ClienteViewModel(
    private val repository: RepositoryCliente,
    private val repositoryRuta: com.gruposanangel.delivery.data.RepositoryRuta? = null,
    private val usuarioRepo: com.gruposanangel.delivery.RepositoryUsuario? = null,
    private val ventaRepo: com.gruposanangel.delivery.VentaRepository? = null,
    productoDao: com.gruposanangel.delivery.data.ProductoDao? = null
) : ViewModel() {

    companion object {
        @Volatile private var sesionPlanHoy: PlanHoy? = null
        @Volatile private var sesionRutasDisponibles: List<RutaOpcionItinerario> = emptyList()
        @Volatile private var sesionUltimoUiState: ClienteUiState? = null
        @Volatile private var sesionUltimoMetaPack: MetaInteligenteClientesPack? = null
        @Volatile private var sesionLastSyncTime: Long? = null
        @Volatile private var sesionUltimaSyncRuta90d: Pair<String, Long>? = null
    }

    private val _searchQuery = MutableStateFlow("")
    private val _isAdminOverride = MutableStateFlow<Boolean?>(null)
    private val _filtrandoSoloCicloAnterior = MutableStateFlow<Boolean?>(null)
    private val _viendoTodasLasRutas = MutableStateFlow(false)
    private val _rutasDisponibles = MutableStateFlow<List<RutaOpcionItinerario>>(sesionRutasDisponibles)
    private val _clientesVisitadosHoy = MutableStateFlow<Map<String, Pair<Double, Long>>>(emptyMap())
    private val _motivosNoVentaHoy = MutableStateFlow<Map<String, String>>(emptyMap())
    private val _planHoy = MutableStateFlow(sesionPlanHoy ?: PlanHoy())
    private val _planRefreshTrigger = MutableStateFlow(0)
    private val _ventasHoyActivasFlow = MutableStateFlow<List<com.gruposanangel.delivery.data.VentaEntity>>(emptyList())
    private val _detallesHoyFlow = MutableStateFlow<List<VentaDetalleEntity>>(emptyList())
    private val _isSyncing = MutableStateFlow(false)
    private val _lastSyncTime = MutableStateFlow<Long?>(sesionLastSyncTime)
    private val _isRealtimeActive = MutableStateFlow(false)
    private val _metaInteligentePack = MutableStateFlow(
        sesionUltimoMetaPack ?: MetaInteligenteClientesPack(cargando = true)
    )

    // ⚡ Itinerarios locales en tiempo real (Room + SnapshotListener de Firebase en segundo plano)
    private val _itinerariosLocalFlow: StateFlow<List<com.gruposanangel.delivery.Itinerario>> =
        (repositoryRuta?.observarItinerariosLocal() ?: flowOf(emptyList()))
            .stateIn(
                viewModelScope,
                SharingStarted.Eagerly,
                com.gruposanangel.delivery.data.RepositoryRuta.obtenerItinerariosEnMemoria()
            )
    
    // 🔥 Canal de eventos para la UI (Snackbar, Vibración, etc)
    private val _syncEvents = MutableSharedFlow<SyncEvent>()
    val syncEvents = _syncEvents.asSharedFlow()

    private val _usuarioActual: StateFlow<UsuarioEntity?> =
        (usuarioRepo?.getUsuarioActual() ?: flowOf(null))
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private fun normalizarTexto(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .trim()
            .lowercase()
    }

    private fun esPerfilGomitas(perfil: com.gruposanangel.delivery.data.PerfilVenta): Boolean {
        if (normalizarTexto(perfil.nombre).contains("gomita")) return true
        return perfil.filtros.any { f ->
            f.categorias.any { normalizarTexto(it).contains("gomita") }
        }
    }

    private fun clasificarVariedadGomitaEnchilada(nombreProd: String, categoria: String): String? {
        val norm = normalizarTexto(nombreProd)
        val catNorm = normalizarTexto(categoria)
        if (norm.contains("sin chile") || norm.contains("no enchilad")) return null
        val nombreEnchilado = norm.contains("enchilad") || norm.contains("con chile") || norm.contains("en chile")
        val catEnchilada = catNorm.contains("gomita") && catNorm.contains("enchilad")
        if ((norm.includesOrContains("pandit") || norm.includesOrContains("lombri")) && nombreEnchilado) return "Panditas"
        if (norm.contains("manguit") && (nombreEnchilado || catEnchilada)) return "Manguitos"
        if (norm.contains("sandi") && (nombreEnchilado || catEnchilada)) return "Sandías"
        if (norm.contains("tira") && (nombreEnchilado || catEnchilada)) return "Tiras"
        return null
    }

    private fun String.includesOrContains(s: String): Boolean = this.contains(s)

    private fun estimarIntroGomitasCliente(valorCliente: String?, sumaPrecio4Variedades: Double): Double {
        if (sumaPrecio4Variedades <= 0.0) return 0.0
        val norm = normalizarTexto(valorCliente)
        val (piezasPorVar, tasaColoc) = when (norm) {
            "alto", "buena", "bueno" -> 6 to 0.78
            "medio", "regular" -> 4 to 0.62
            else -> 2 to 0.42
        }
        return kotlin.math.round(piezasPorVar * sumaPrecio4Variedades * tasaColoc * 100.0) / 100.0
    }

    private fun estimarNotaIntroGomitasOffline(valorCliente: String?): String {
        return when (normalizarTexto(valorCliente)) {
            "alto", "buena", "bueno" -> "Tienda Buena • Dejar 6 c/u (24 pzas)"
            "medio", "regular" -> "Tienda Regular • Dejar 4 c/u (16 pzas)"
            else -> "Tienda Chica • Dejar 2 c/u (8 pzas)"
        }
    }

    private fun estimarTicketIntroGomitasOffline(valorCliente: String?, sumaPrecio4Variedades: Double): Double {
        if (sumaPrecio4Variedades <= 0.0) return 0.0
        val piezasPorVar = when (normalizarTexto(valorCliente)) {
            "alto", "buena", "bueno" -> 6
            "medio", "regular" -> 4
            else -> 2
        }
        return kotlin.math.round(piezasPorVar * sumaPrecio4Variedades * 100.0) / 100.0
    }

    // 🔥 Soporta TODOS los perfiles de venta asignados al usuario (ej. Botanas + Gomitas Enchiladas)
    private val _perfilesActivos: StateFlow<List<com.gruposanangel.delivery.data.PerfilVenta>> = _usuarioActual.map { u ->
        try {
            val json = u?.perfilesVentaJson
            if (!json.isNullOrBlank()) {
                val array = JSONArray(json)
                (0 until array.length()).map { i ->
                    val obj = array.getJSONObject(i)
                    val filtrosArr = obj.optJSONArray("filtros") ?: JSONArray()
                    val filtros = (0 until filtrosArr.length()).map { j ->
                        val fObj = filtrosArr.getJSONObject(j)
                        val catsArr = fObj.optJSONArray("categorias")
                        val cats = if (catsArr != null) (0 until catsArr.length()).map { catsArr.getString(it) } else emptyList()
                        com.gruposanangel.delivery.data.FiltroPerfil(fObj.optString("marca", ""), cats)
                    }
                    com.gruposanangel.delivery.data.PerfilVenta(
                        obj.optString("id", "perfil_$i"),
                        obj.optString("nombre", "General"),
                        filtros
                    )
                }
            } else emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _productosLocalFlow: StateFlow<List<com.gruposanangel.delivery.data.ProductoEntity>> =
        (productoDao?.getAllProductosFlow() ?: flowOf(emptyList()))
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // 📚 Catálogo local (productoId -> (marca, categoria)) para enriquecer detalles cuya marca/categoría venga por defecto
    private val _catalogoProductosMapFlow: StateFlow<Map<String, Pair<String, String>>> =
        _productosLocalFlow
            .map { productos ->
                val mapa = HashMap<String, Pair<String, String>>(productos.size * 2)
                productos.forEach { p ->
                    val pair = p.marca to p.categoria
                    if (p.productoId.isNotBlank()) mapa[p.productoId] = pair
                    if (p.id.isNotBlank()) mapa[p.id] = pair
                }
                mapa
            }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    // 🌶️ Suma de precios unitarios de las 4 variedades oficiales de Gomitas Enchiladas (100% offline desde Room)
    private val _sumaPrecio4GomitasFlow: StateFlow<Double> =
        _productosLocalFlow
            .map { productos ->
                val porVariedad = mutableMapOf<String, Double>()
                productos.forEach { p ->
                    val variedad = clasificarVariedadGomitaEnchilada(p.nombre, p.categoria)
                    if (variedad != null && p.precio > 0.0) {
                        val prev = porVariedad[variedad]
                        if (prev == null || prev <= 0.0) {
                            porVariedad[variedad] = p.precio
                        }
                    }
                }
                if (porVariedad.isEmpty()) {
                    0.0
                } else {
                    val promedio = porVariedad.values.average()
                    val faltantes = (4 - porVariedad.size).coerceAtLeast(0)
                    porVariedad.values.sum() + (faltantes * promedio)
                }
            }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.Eagerly, 0.0)

    // Pair(histPerfilesNormales, histGomitasEnchiladas) por clienteId
    @OptIn(ExperimentalCoroutinesApi::class)
    private val _metasHistoricasFlow: Flow<Map<String, Pair<Double, Double>>> = combine(_planHoy, _perfilesActivos) { plan, perfiles ->
        Triple(plan.idsProgramados, perfiles, plan.esOverride)
    }.distinctUntilChanged().flatMapLatest { (_, perfiles, esOverride) ->
        val uid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid ?: ""
        // Si es un itinerario elegido de otra ruta/día, consultamos ventas globales en Room para mostrar el objetivo real
        val vendedorFiltro = if (esOverride) "" else uid
        val inicio = System.currentTimeMillis() - (90L * 24 * 60 * 60 * 1000)
        val fin = System.currentTimeMillis() + 86400000L

        val ventasFlow = ventaRepo?.obtenerVentasPorPeriodoFlow(vendedorFiltro, inicio, fin) ?: flowOf(emptyList())
        val detallesFlow = ventaRepo?.obtenerDetallesPorPeriodoFlow(vendedorFiltro, inicio, fin) ?: flowOf(emptyList())

        val perfilesGomitas = perfiles.filter { esPerfilGomitas(it) }
        val perfilesNormales = perfiles.filter { !esPerfilGomitas(it) }
        val tieneGomitas = perfilesGomitas.isNotEmpty()
        val soloGomitas = tieneGomitas && perfilesNormales.isEmpty()

        combine(ventasFlow, detallesFlow) { ventas, detalles ->
            val cal = java.util.Calendar.getInstance()
            val detallesPorVenta = detalles.groupBy { it.ventaId }

            ventas.filter { it.total > 0 && it.estado.uppercase() != "CANCELADA" }
                .groupBy { it.clienteId }
                .mapValues { (_, ventasCliente) ->
                    val ventasPorDia = ventasCliente.groupBy { v ->
                        cal.timeInMillis = v.fecha
                        "${cal.get(java.util.Calendar.YEAR)}_${cal.get(java.util.Calendar.DAY_OF_YEAR)}"
                    }
                    val diasOrdenadosDesc = ventasPorDia.values.sortedByDescending { tickets ->
                        tickets.maxOfOrNull { it.fecha } ?: 0L
                    }

                    // 1) Compra más reciente de perfiles normales (o general si no hay perfiles configurados)
                    var histNormal = 0.0
                    if (!soloGomitas) {
                        for (ticketsDia in diasOrdenadosDesc) {
                            var sumaDia = 0.0
                            ticketsDia.forEach { ticket ->
                                val productos = detallesPorVenta[ticket.id] ?: emptyList()
                                productos.forEach { p ->
                                    val esGom = clasificarVariedadGomitaEnchilada(p.nombre, p.categoria) != null ||
                                        normalizarTexto(p.categoria).contains("gomita")
                                    if (tieneGomitas && esGom) return@forEach
                                    if (perfilesNormales.isEmpty() || perfilesNormales.any { cumplePerfil(p, it) }) {
                                        sumaDia += (p.precio * p.cantidad)
                                    }
                                }
                            }
                            if (sumaDia > 0.0) {
                                histNormal = sumaDia
                                break
                            }
                        }
                    }

                    // 2) Compra más reciente de Gomitas Enchiladas (si el usuario maneja esta línea)
                    var histGomitas = 0.0
                    if (tieneGomitas) {
                        for (ticketsDia in diasOrdenadosDesc) {
                            var sumaGom = 0.0
                            ticketsDia.forEach { ticket ->
                                val productos = detallesPorVenta[ticket.id] ?: emptyList()
                                productos.forEach { p ->
                                    val cumpleGom = perfilesGomitas.any { cumplePerfil(p, it) } ||
                                        clasificarVariedadGomitaEnchilada(p.nombre, p.categoria) != null
                                    if (cumpleGom) {
                                        sumaGom += (p.precio * p.cantidad)
                                    }
                                }
                            }
                            if (sumaGom > 0.0) {
                                histGomitas = sumaGom
                                break
                            }
                        }
                    }

                    histNormal to histGomitas
                }
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyMap())

    private fun cumplePerfil(
        p: VentaDetalleEntity,
        perfil: com.gruposanangel.delivery.data.PerfilVenta,
        catalogMap: Map<String, Pair<String, String>> = _catalogoProductosMapFlow.value
    ): Boolean {
        if (perfil.filtros.isEmpty()) return true
        val infoCat = catalogMap[p.productoId]
            ?: p.stockId?.let { catalogMap[it] ?: catalogMap[it.substringBefore("_")] }
        val usaCatalogo = (p.marca.isBlank() || p.marca.equals("Delisa", ignoreCase = true)) &&
            (p.categoria.isBlank() || p.categoria.equals("General", ignoreCase = true))
        val realMarca = if (usaCatalogo) (infoCat?.first ?: p.marca) else p.marca
        val realCat = if (usaCatalogo) (infoCat?.second ?: p.categoria) else p.categoria

        if (esPerfilGomitas(perfil) && clasificarVariedadGomitaEnchilada(p.nombre, realCat) != null) {
            return true
        }

        val marcaProdNorm = normalizarTexto(realMarca)
        val catProdNorm = normalizarTexto(realCat)
        return perfil.filtros.any { filtro ->
            val fMarca = normalizarTexto(filtro.marca)
            val marcaCoincide = fMarca.isEmpty() || marcaProdNorm == fMarca
            val categoriaCoincide = filtro.categorias.isEmpty() || filtro.categorias.any {
                normalizarTexto(it) == catProdNorm
            }
            marcaCoincide && categoriaCoincide
        }
    }

    private fun cumpleAlgunPerfil(
        p: VentaDetalleEntity,
        perfiles: List<com.gruposanangel.delivery.data.PerfilVenta>,
        catalogMap: Map<String, Pair<String, String>> = _catalogoProductosMapFlow.value
    ): Boolean {
        if (perfiles.isEmpty()) return true
        return perfiles.any { cumplePerfil(p, it, catalogMap) }
    }

    private val _ventaHoyFiltradaFlow = combine(
        _ventasHoyActivasFlow,
        _detallesHoyFlow,
        _perfilesActivos,
        _catalogoProductosMapFlow
    ) { ventasActivas, detalles, perfiles, catalogMap ->
        if (perfiles.isEmpty()) {
            ventasActivas.sumOf { it.total }
        } else {
            val detallesPorVenta = detalles.groupBy { it.ventaId }
            ventasActivas.sumOf { v ->
                if (v.total <= 0.0) 0.0
                else {
                    val prods = detallesPorVenta[v.id].orEmpty()
                    if (prods.isEmpty()) v.total
                    else prods.sumOf { p ->
                        if (cumpleAlgunPerfil(p, perfiles, catalogMap)) p.precio * p.cantidad else 0.0
                    }
                }
            }
        }
    }

    // ⚡ Inteligencia local 1-pass (100% Room) para tira de hasta 8 visitas, historial completo y estado comercial unificado.
    // Para usuarios en ruta espejo (ej. Supervisor con Gomitas Enchiladas) filtramos únicamente sus propias ventas
    // para que nunca se mezclen el promedio ni las visitas del vendedor de la ruta base.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val _inteligenciaClientesFlow: StateFlow<Map<String, InteligenciaClienteResumen>> = combine(
        ventaRepo?.obtenerVentasPorPeriodoFlow(
            "",
            0L,
            System.currentTimeMillis() + 86_400_000L
        ) ?: flowOf(emptyList()),
        _itinerariosLocalFlow,
        _usuarioActual
    ) { ventasHist, itinerarios, user ->
        val esUsuarioEspejo = user != null && !user.rutaEspejoId.isNullOrBlank()
        val ventasFiltradas = if (esUsuarioEspejo) {
            val uidPropio = user.uid.trim()
            val clavesRutaPropia = listOfNotNull(user.ultimaRutaId, user.ultimaRutaNombre)
                .map { normalizarClaveRuta(it) }
                .filter { it.isNotEmpty() }
                .toSet()
            ventasHist.filter { v ->
                val matchUid = uidPropio.isNotEmpty() && v.vendedorId.trim() == uidPropio
                val matchRutaPropia = clavesRutaPropia.isNotEmpty() && (
                    normalizarClaveRuta(v.rutaId.orEmpty()) in clavesRutaPropia ||
                        normalizarClaveRuta(v.rutaNombre.orEmpty()) in clavesRutaPropia
                    )
                matchUid || matchRutaPropia
            }
        } else {
            ventasHist
        }
        calcularInteligenciaClientesLocal(ventasFiltradas, itinerarios)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyMap())

    private fun calcularInteligenciaClientesLocal(
        ventasHist: List<com.gruposanangel.delivery.data.VentaEntity>,
        itinerarios: List<com.gruposanangel.delivery.Itinerario>
    ): Map<String, InteligenciaClienteResumen> {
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
        val hoyMed = medianoche(System.currentTimeMillis())

        val ventasActivasAntesHoy = ventasHist.filter {
            it.clienteId.isNotBlank() &&
                !it.estado.equals("CANCELADA", ignoreCase = true) &&
                medianoche(it.fecha) < hoyMed
        }
        if (ventasActivasAntesHoy.isEmpty()) return emptyMap()

        // Indexar itinerarios activos por cliente
        val itisPorCliente = HashMap<String, MutableList<com.gruposanangel.delivery.Itinerario>>()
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

        fun diaCortoLegible(ms: Long): String {
            calTmp.timeInMillis = ms
            return when (calTmp.get(java.util.Calendar.DAY_OF_WEEK)) {
                java.util.Calendar.MONDAY -> "Lun"
                java.util.Calendar.TUESDAY -> "Mar"
                java.util.Calendar.WEDNESDAY -> "Mié"
                java.util.Calendar.THURSDAY -> "Jue"
                java.util.Calendar.FRIDAY -> "Vie"
                java.util.Calendar.SATURDAY -> "Sáb"
                else -> "Dom"
            }
        }

        val porCliente = ventasActivasAntesHoy.groupBy { it.clienteId }
        val resultado = HashMap<String, InteligenciaClienteResumen>(porCliente.size)
        val maxVisitas = EvaluadorEstadoCliente.MAX_VISITAS_HISTORIAL

        porCliente.forEach { (cid, listaVentas) ->
            val porDia = HashMap<Long, Pair<Double, Boolean>>() // diaMed -> (monto, tuvoRegistro)
            listaVentas.forEach { v ->
                val d = medianoche(v.fecha)
                val prev = porDia[d]
                val monto = (prev?.first ?: 0.0) + if (v.total > 0.0) v.total else 0.0
                porDia[d] = monto to true
            }
            val diasConCompra = porDia.entries.filter { it.value.first > 0.0 }
            val ultimaCompraHist = diasConCompra.maxByOrNull { it.key }?.let { it.key to it.value.first }
            val primeraActividadHist = porDia.keys.minOrNull()

            // Revisar si adelantó compra en los últimos 5 días
            val compraCercana = diasConCompra
                .filter { (d, _) -> val diff = (hoyMed - d) / 86_400_000L; diff in 1L..5L }
                .maxByOrNull { it.key }
            val adelanto = compraCercana != null
            val etiqAdelanto = if (compraCercana != null) {
                "✓ Adelantó (${diaCortoLegible(compraCercana.key)})"
            } else ""

            val itisCli = itisPorCliente[cid].orEmpty()
            val slots: List<VisitaHistorialSlotPdf> = if (itisCli.isNotEmpty()) {
                // Encontrar hasta las últimas 8 fechas programadas antes de hoy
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
                            // Buscar compra cercana en otro día dentro de la ventana de este slot
                            val limIni = if (idx == 0) primeraFecha - 3 * 86_400_000L else fechasProg[idx - 1] + 86_400_000L
                            val limFin = if (idx == fechasProg.lastIndex) hoyMed - 86_400_000L else fechasProg[idx + 1] - 86_400_000L
                            val otroDia = porDia.entries
                                .filter { (d, p) -> d in limIni..limFin && d != fechaSlot && d !in diasUsados && p.first > 0.0 }
                                .minByOrNull { kotlin.math.abs(it.key - fechaSlot) }
                            if (otroDia != null) {
                                diasUsados.add(otroDia.key)
                                VisitaHistorialSlotPdf(monto = otroDia.value.first, huboRegistroVisita = true, fueOtroDia = true)
                            } else {
                                val registroCero = directo != null || porDia.entries.any { (d, p) ->
                                    d in limIni..limFin && d !in diasUsados && p.second && p.first <= 0.0
                                }
                                VisitaHistorialSlotPdf(monto = 0.0, huboRegistroVisita = registroCero, fueOtroDia = false)
                            }
                        }
                    }
                } else {
                    porDia.entries.sortedBy { it.key }.takeLast(maxVisitas).map { (_, p) ->
                        VisitaHistorialSlotPdf(monto = p.first, huboRegistroVisita = p.second, fueOtroDia = false)
                    }
                }
            } else {
                porDia.entries.sortedBy { it.key }.takeLast(maxVisitas).map { (_, p) ->
                    VisitaHistorialSlotPdf(monto = p.first, huboRegistroVisita = p.second, fueOtroDia = false)
                }
            }

            val comprasEnSlots = slots.filter { it.monto > 0.0 }
            val promCompra = when {
                comprasEnSlots.isNotEmpty() -> comprasEnSlots.map { it.monto }.average()
                diasConCompra.isNotEmpty() -> diasConCompra.sumOf { it.value.first } / diasConCompra.size
                else -> 0.0
            }
            val cerosSeguidos = slots.reversed().takeWhile { it.monto <= 0.0 }.size
            resultado[cid] = InteligenciaClienteResumen(
                promedioCompra = promCompra,
                visitasConCompra = diasConCompra.size,
                cerosSeguidos = cerosSeguidos,
                adelantoReciente = adelanto,
                etiquetaAdelanto = etiqAdelanto,
                ultimasVisitas = slots,
                ultimaCompraHistorica = ultimaCompraHist,
                primeraActividadHistoricaMs = primeraActividadHist,
                totalComprasHistoricas = diasConCompra.size,
                compraAnticipada = compraCercana?.let { it.key to it.value.first }
            )
        }
        return resultado
    }

    init {
        repositoryRuta?.iniciarEscuchaTiempoReal()
        escucharVentasHoy()
        cargarPlanYHistorial()
        cargarRutasDisponibles()
        observarEstadoConexion()
        observarMetaInteligenteHoy()
    }

    /**
     * 🎯 Observa y resuelve la Meta Inteligente del día (global + por cliente) en modo 100% offline-first
     * y reactivo a `metasInteligentesVersionFlow` (se actualiza sola al recalcular metas o cambiar reto).
     */
    private fun observarMetaInteligenteHoy() {
        viewModelScope.launch {
            combine(
                _usuarioActual,
                _planHoy,
                metasInteligentesVersionFlow
            ) { user, plan, metaVer ->
                Triple(user, plan, metaVer)
            }
                .distinctUntilChanged()
                .collectLatest { (user, plan, _) ->
                    if (user == null) {
                        _metaInteligentePack.value = MetaInteligenteClientesPack(cargando = false)
                        return@collectLatest
                    }

                    val propiasUsuario = listOfNotNull(user.ultimaRutaNombre, user.ultimaRutaId)
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                    val rutaOverrideReq = if (plan.esOverride) {
                        listOf(plan.rutaId, plan.rutaNombre)
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .distinct()
                    } else {
                        emptyList()
                    }
                    val rutasPropias = propiasUsuario.ifEmpty {
                        if (plan.esOverride) rutaOverrideReq
                        else listOf(plan.rutaNombre).map { it.trim() }.filter { it.isNotEmpty() }
                    }
                    val almsPropios = listOfNotNull(user.ultimoAlmacenNombre, user.ultimoAlmacenId)
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                    // Siempre enviamos el UID del usuario logueado: si el Supervisor tiene su propia unidad
                    // en metas_proyectadas (ej. ruta espejo con Gomitas Enchiladas), usa SU meta y jamás
                    // la del vendedor de la ruta base; si es CEO/Admin sin unidad propia, cae a la ruta elegida.
                    val uidBuscar = user.uid.takeIf { it.isNotBlank() }
                    val nombreBuscar = user.nombre.takeIf { it.isNotBlank() }
                    val priorizarRuta = user.enCobertura

                    val ahoraMs = com.gruposanangel.delivery.utilidades.TimeManager.getHoraReal()
                        .takeIf { it > 1704067200000L } ?: System.currentTimeMillis()

                    fun calcularFechaDiaSemana(baseMs: Long, diaNom: String, offsetSemanas: Int): Long {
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
                        val offsetTarget = when (diaNom) {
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

                    val diaObjetivo = plan.dia.ifBlank { plan.diaCalendario }
                    if (diaObjetivo.equals("Dom", ignoreCase = true)) {
                        _metaInteligentePack.value = MetaInteligenteClientesPack(cargando = false)
                        return@collectLatest
                    }

                    // ⚡ Fase 1 (0 ms RAM): pre-cargar detalle de clientes si ya está en caché para semana actual
                    val fechaRamRapida = if (plan.esOverride && diaObjetivo.isNotBlank()) {
                        calcularFechaDiaSemana(ahoraMs, diaObjetivo, 0)
                    } else {
                        ahoraMs
                    }
                    val cacheClientes = obtenerMetasDetalleClientesDiaDesdeCache(
                        fechaMs = fechaRamRapida,
                        userId = uidBuscar,
                        rutasPropias = rutasPropias,
                        almacenesPropios = almsPropios,
                        nombreVendedor = nombreBuscar,
                        priorizarRutaSobreUsuario = priorizarRuta,
                        rutaItinerarioRequerida = rutaOverrideReq
                    )
                    if (cacheClientes != null) {
                        _metaInteligentePack.update { it.copy(metasPorCliente = cacheClientes) }
                    }

                    try {
                        // Consultamos offline-first el plan semanal real de Semana Actual (funciona incluso en arranque en frío)
                        val planSemActual = resolverPlanSemanalUsuario(
                            fechaMs = ahoraMs,
                            userId = uidBuscar,
                            rutasPropias = rutasPropias
                        )
                        val cicloSemActual = planSemActual?.cicloEfectivo?.takeIf { it.isNotBlank() }
                            ?: plan.cicloCalendario
                        val cicloCoincideActual = plan.ciclo.isBlank() ||
                            cicloSemActual.isBlank() ||
                            cicloSemActual.equals(plan.ciclo, ignoreCase = true)

                        val offsetPrimario = if (plan.esOverride && !cicloCoincideActual) 1 else 0
                        val offsetAlterno = if (offsetPrimario == 0) 1 else 0

                        val fechaPrimariaMs = if (!plan.esOverride) {
                            ahoraMs
                        } else {
                            calcularFechaDiaSemana(ahoraMs, diaObjetivo, offsetPrimario)
                        }
                        val fechaAlternaMs = calcularFechaDiaSemana(ahoraMs, diaObjetivo, offsetAlterno)

                        // Sin perfilId: la unidad comercial en metas_proyectadas ya incluye TODAS las líneas
                        // del vendedor/ruta (incluyendo Gomitas Enchiladas en etapa de introducción).
                        var fechaGanadoraMs = fechaPrimariaMs
                        var res = resolverMetaInteligenteSemanaYDia(
                            fechaMs = fechaPrimariaMs,
                            userId = uidBuscar,
                            rutasPropias = rutasPropias,
                            almacenesPropios = almsPropios,
                            nombreVendedor = nombreBuscar,
                            forzarFresco = false,
                            priorizarRutaSobreUsuario = priorizarRuta,
                            rutaItinerarioRequerida = rutaOverrideReq
                        )

                        // Si no existió proyección válida en la semana primaria (ej. Semana Actual congelada sin
                        // esta ruta/ciclo del supervisor mientras Semana Siguiente sí la tiene, o viceversa), probamos la alterna.
                        if (!res.esMetaInteligente || res.metaDia <= 0.0) {
                            val planSemAlterno = resolverPlanSemanalUsuario(
                                fechaMs = fechaAlternaMs,
                                userId = uidBuscar,
                                rutasPropias = rutasPropias
                            )
                            val cicloAlternoOk = plan.ciclo.isBlank() ||
                                planSemAlterno == null ||
                                planSemAlterno.cicloEfectivo.equals(plan.ciclo, ignoreCase = true)
                            if (cicloAlternoOk) {
                                val resAlt = resolverMetaInteligenteSemanaYDia(
                                    fechaMs = fechaAlternaMs,
                                    userId = uidBuscar,
                                    rutasPropias = rutasPropias,
                                    almacenesPropios = almsPropios,
                                    nombreVendedor = nombreBuscar,
                                    forzarFresco = false,
                                    priorizarRutaSobreUsuario = priorizarRuta,
                                    rutaItinerarioRequerida = rutaOverrideReq
                                )
                                if (resAlt.esMetaInteligente && resAlt.metaDia > 0.0) {
                                    res = resAlt
                                    fechaGanadoraMs = fechaAlternaMs
                                }
                            }
                        }

                        val detClientes = if (res.esMetaInteligente && res.metaDia > 0.0) {
                            obtenerMetasDetalleClientesDia(
                                fechaMs = fechaGanadoraMs,
                                userId = uidBuscar,
                                rutasPropias = rutasPropias,
                                almacenesPropios = almsPropios,
                                nombreVendedor = nombreBuscar,
                                priorizarRutaSobreUsuario = priorizarRuta,
                                rutaItinerarioRequerida = rutaOverrideReq
                            )
                        } else emptyMap()

                        val nuevoPack = MetaInteligenteClientesPack(
                            metaDia = if (res.esMetaInteligente && res.metaDia > 0.0) res.metaDia else null,
                            esMetaInteligente = res.esMetaInteligente && res.metaDia > 0.0,
                            cargando = false,
                            metasPorCliente = detClientes.ifEmpty {
                                if (fechaGanadoraMs == fechaRamRapida) cacheClientes.orEmpty() else emptyMap()
                            }
                        )
                        sesionUltimoMetaPack = nuevoPack
                        _metaInteligentePack.value = nuevoPack
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e("ClienteVM", "Error resolviendo Meta Inteligente hoy", e)
                        _metaInteligentePack.update { it.copy(cargando = false) }
                    }
                }
        }
    }

    private fun observarEstadoConexion() {
        repository.isListenerActive
            .onEach { activo -> _isRealtimeActive.value = activo }
            .launchIn(viewModelScope)
    }

    private fun normalizarClaveRuta(raw: String): String =
        raw.trim().replace(" ", "").lowercase()

    private fun cargarRutasDisponibles() {
        val rutasLocalFlow = repositoryRuta?.obtenerRutasLocal() ?: flowOf(emptyList())
        combine(
            _itinerariosLocalFlow,
            rutasLocalFlow,
            com.gruposanangel.delivery.data.RepositoryRuta.rutasMetaFlow
        ) { itinerarios, rutasRoom, rutasMeta ->
            val itinerariosActivos = itinerarios.filter { it.activo && it.clientesOrdenados.isNotEmpty() }
            val rutasConItinerarioPorNorm = linkedMapOf<String, String>()
            itinerariosActivos.forEach { iti ->
                val raw = iti.rutaId.trim()
                if (raw.isNotEmpty()) {
                    rutasConItinerarioPorNorm.putIfAbsent(normalizarClaveRuta(raw), raw)
                }
            }

            // 1. Si tenemos metadata en tiempo real de `rutas`, excluimos espejos con precisión total
            val rutasBase = if (rutasMeta.isNotEmpty()) {
                rutasMeta
                    .filter { it.activo && !it.esEspejo }
                    .map { RutaOpcionItinerario(id = it.id, nombre = it.nombre) }
            } else {
                rutasRoom
                    .filter { it.activo }
                    .map { RutaOpcionItinerario(id = it.id, nombre = it.nombre.trim().ifEmpty { it.id }) }
            }

            val filtradas = if (rutasConItinerarioPorNorm.isNotEmpty()) {
                val conItin = rutasBase.filter { r ->
                    normalizarClaveRuta(r.nombre) in rutasConItinerarioPorNorm ||
                        normalizarClaveRuta(r.id) in rutasConItinerarioPorNorm
                }
                if (conItin.isNotEmpty()) {
                    conItin
                } else {
                    rutasConItinerarioPorNorm.values.map { RutaOpcionItinerario(id = it, nombre = it) }
                }
            } else {
                rutasBase
            }.distinctBy { normalizarClaveRuta(it.nombre) }.sortedBy { it.nombre }

            filtradas
        }
            .distinctUntilChanged()
            .onEach { lista ->
                if (lista.isNotEmpty()) {
                    sesionRutasDisponibles = lista
                    _rutasDisponibles.value = lista
                }
            }
            .launchIn(viewModelScope)
    }

    private fun cargarPlanYHistorial() {
        val usuarioFlow = usuarioRepo?.getUsuarioActual() ?: flowOf(null)
        combine(
            usuarioFlow,
            _itinerariosLocalFlow,
            ItinerarioDiaOverrideManager.overrideFlow,
            metasInteligentesVersionFlow,
            _planRefreshTrigger
        ) { usuario, itinerarios, override, _, _ ->
            Triple(usuario, itinerarios, override)
        }
            .onEach { (usuario, itinerarios, override) ->
                if (usuario == null) return@onEach
                try {
                    val cal = java.util.Calendar.getInstance()
                    val diaCal = when (cal.get(java.util.Calendar.DAY_OF_WEEK)) {
                        java.util.Calendar.MONDAY -> "Lun"
                        java.util.Calendar.TUESDAY -> "Mar"
                        java.util.Calendar.WEDNESDAY -> "Mie"
                        java.util.Calendar.THURSDAY -> "Jue"
                        java.util.Calendar.FRIDAY -> "Vie"
                        java.util.Calendar.SATURDAY -> "Sab"
                        else -> "Dom"
                    }
                    val fechaRef = java.util.Calendar.getInstance().apply {
                        set(2025, 0, 6, 0, 0, 0)
                        set(java.util.Calendar.MILLISECOND, 0)
                    }.timeInMillis
                    val semanas = ((System.currentTimeMillis() - fechaRef) / (1000L * 60 * 60 * 24 * 7)).toInt()
                    val cicloCal = if (semanas % 2 == 0) "A" else "B"

                    val esDirectivo = ItinerarioDiaOverrideManager.esPuestoDirectivo(usuario.puestoTrabajo)
                    val overrideActivo = override?.takeIf {
                        esDirectivo &&
                            it.uid == usuario.uid &&
                            it.fechaClave == ItinerarioDiaOverrideManager.fechaHoyClave()
                    }

                    val rEsp = usuario.rutaEspejoId?.trim()?.takeIf { it.isNotEmpty() }
                    val rNom = usuario.ultimaRutaNombre?.trim()?.takeIf { it.isNotEmpty() }
                    val rId = usuario.ultimaRutaId?.trim()?.takeIf { it.isNotEmpty() }

                    // 🧭 Plan semanal automático desde Metas Inteligentes (ej. Supervisor asignado a Ciclo B toda esta semana)
                    // Prioridad: 1) Override manual del día -> 2) Plan semanal personalizado -> 3) Calendario normal
                    // ⚡ Primero RAM (0 ms) para evitar latencia al regresar de Ventas; solo si falta en caché lee offline-first.
                    val planSemanalMeta = if (overrideActivo == null) {
                        val rutasUsr = listOfNotNull(rNom, rId)
                        val ahoraPlanMs = System.currentTimeMillis()
                        val desdeRam = resolverPlanSemanalUsuarioDesdeCache(
                            fechaMs = ahoraPlanMs,
                            userId = usuario.uid,
                            rutasPropias = rutasUsr
                        )
                        val resuelto = desdeRam ?: resolverPlanSemanalUsuario(
                            fechaMs = ahoraPlanMs,
                            userId = usuario.uid,
                            rutasPropias = rutasUsr
                        )
                        resuelto?.takeIf { it.tieneAjusteSemanal }
                    } else null

                    val diaEfectivo = overrideActivo?.dia ?: diaCal
                    val cicloEfectivo = overrideActivo?.ciclo
                        ?: planSemanalMeta?.cicloEfectivo
                        ?: cicloCal

                    val candidatas = when {
                        overrideActivo != null -> overrideActivo.rutasCandidatas()
                        planSemanalMeta != null && planSemanalMeta.rutasCandidatas().isNotEmpty() -> planSemanalMeta.rutasCandidatas()
                        else -> listOfNotNull(rEsp, rNom, rId).distinct()
                    }

                    val idRutaPrincipal = candidatas.firstOrNull() ?: ""
                    val itinerarioIdDefault = if (idRutaPrincipal.isNotEmpty()) {
                        "${idRutaPrincipal.replace(" ", "")}_${diaEfectivo}_$cicloEfectivo"
                    } else ""

                    val posiblesIdsFallback = candidatas.flatMap { base ->
                        val limpia = base.replace(" ", "")
                        listOf("${limpia}_${diaEfectivo}_$cicloEfectivo", "${limpia}_${diaEfectivo}_Todas")
                    }.toSet()

                    // ⚡ RESOLUCIÓN 100% EN MEMORIA (0 ms, sin esperar red)
                    val itinerario = if (diaEfectivo != "Dom" && candidatas.isNotEmpty()) {
                        com.gruposanangel.delivery.data.RepositoryRuta.resolverItinerarioEnLista(
                            lista = itinerarios,
                            rutasCandidatas = candidatas,
                            dia = diaEfectivo,
                            ciclo = cicloEfectivo
                        )
                    } else null

                    val rutaNombrePlan = overrideActivo?.rutaNombre
                        ?: planSemanalMeta?.rutaItinerarioNombre?.takeIf { it.isNotEmpty() }
                        ?: itinerario?.rutaId?.trim()?.takeIf { it.isNotEmpty() }
                        ?: rEsp
                        ?: rNom
                        ?: rId
                        ?: ""

                    val ordenadosValidos = itinerario?.clientesOrdenados
                        ?.filter { it.clienteId.isNotBlank() }
                        ?.sortedBy { it.ordenVisita }
                        .orEmpty()

                    val ids = ordenadosValidos.map { it.clienteId }.toSet()
                    val ordenMap = ordenadosValidos
                        .distinctBy { it.clienteId }
                        .mapIndexed { idx, item -> item.clienteId to (if (item.ordenVisita > 0) item.ordenVisita else idx + 1) }
                        .toMap()

                    val nuevoPlan = PlanHoy(
                        dia = diaEfectivo,
                        ciclo = cicloEfectivo,
                        diaCalendario = diaCal,
                        cicloCalendario = cicloCal,
                        idsProgramados = ids,
                        ordenPorCliente = ordenMap,
                        itinerarioId = itinerario?.id?.ifBlank { itinerarioIdDefault } ?: itinerarioIdDefault,
                        itinerarioIdsPosibles = posiblesIdsFallback,
                        rutaId = overrideActivo?.rutaId ?: rId ?: "",
                        rutaNombre = rutaNombrePlan,
                        esOverride = overrideActivo != null
                    )
                    sesionPlanHoy = nuevoPlan
                    _planHoy.value = nuevoPlan

                    // Sincronización de historial de ventas 90d en segundo plano con clave compuesta "rutaId|almacenId"
                    val rutaSync = rId ?: rNom ?: ""
                    val almSync = usuario.ultimoAlmacenId ?: usuario.ultimoAlmacenNombre ?: ""
                    val claveSync = com.gruposanangel.delivery.VentaRepository.claveRutaAlmacen(rutaSync, almSync)
                    if (rutaSync.isNotEmpty() || almSync.isNotEmpty()) {
                        val ahora = System.currentTimeMillis()
                        val prev = sesionUltimaSyncRuta90d
                        if (prev == null || prev.first != claveSync || (ahora - prev.second) > 5 * 60 * 1000L) {
                            sesionUltimaSyncRuta90d = claveSync to ahora
                            viewModelScope.launch(Dispatchers.IO) {
                                try {
                                    ventaRepo?.sincronizarRuta90Dias(rutaSync, almSync)
                                } catch (_: Exception) { }
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.e("ClienteVM", "Error en cargarPlanYHistorial", e)
                }
            }
            .launchIn(viewModelScope)
    }

    private fun escucharVentasHoy() {
        val uid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid ?: return
        val cal = java.util.Calendar.getInstance()
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        val inicio = cal.timeInMillis
        val fin = inicio + 86399999L
        
        viewModelScope.launch {
            // 🔥 Filtro personal para el mapa de visitas (check rojo / ámbar para no venta)
            ventaRepo?.obtenerVentasPorPeriodoFlow(uid, inicio, fin)?.collect { ventas ->
                val activas = ventas.filter { !it.estado.equals("CANCELADA", ignoreCase = true) }
                _ventasHoyActivasFlow.value = activas
                val mapa = activas.groupBy { it.clienteId }.mapValues { entry ->
                    entry.value.sumOf { v -> v.total } to (entry.value.maxOfOrNull { v -> v.fecha } ?: 0L)
                }
                val mapaMotivos = activas
                    .groupBy { it.clienteId }
                    .mapNotNull { (cId, lista) ->
                        val totalCliente = lista.sumOf { it.total }
                        val motivoReciente = lista
                            .filter { it.total <= 0.0 && !it.motivoVisita.isNullOrBlank() }
                            .maxByOrNull { it.fecha }
                            ?.motivoVisita
                        if (totalCliente <= 0.0 && !motivoReciente.isNullOrBlank()) cId to motivoReciente else null
                    }
                    .toMap()
                _motivosNoVentaHoy.value = mapaMotivos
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
    fun toggleFiltroCicloAnterior() {
        if (uiState.value.puedeGestionarItinerarioYTodasRutas) {
            _viendoTodasLasRutas.value = !_viendoTodasLasRutas.value
        } else {
            val actual = uiState.value.filtrandoSoloCicloAnterior
            _filtrandoSoloCicloAnterior.value = !actual
        }
    }

    fun cambiarItinerarioDia(
        context: android.content.Context,
        ruta: RutaOpcionItinerario,
        dia: String,
        ciclo: String
    ) {
        val uid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid ?: return
        viewModelScope.launch {
            try {
                ItinerarioDiaOverrideManager.guardarOverride(
                    context = context,
                    uid = uid,
                    rutaNombre = ruta.nombre,
                    rutaId = ruta.id,
                    rutaEspejoId = ruta.rutaEspejoId,
                    dia = dia,
                    ciclo = ciclo
                )
                // Al elegir itinerario, regresamos al enfoque del itinerario activo
                _viendoTodasLasRutas.value = false
                _planRefreshTrigger.value += 1
                _syncEvents.emit(SyncEvent.Success("Itinerario de hoy cambiado a ${ruta.nombre} ($dia · Semana $ciclo)"))
            } catch (e: Exception) {
                Log.e("ClienteVM", "Error cambiando itinerario del día", e)
                _syncEvents.emit(SyncEvent.Error("No se pudo cambiar el itinerario"))
            }
        }
    }

    fun restaurarItinerarioDefault(context: android.content.Context) {
        val uid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid ?: return
        viewModelScope.launch {
            try {
                ItinerarioDiaOverrideManager.limpiarOverride(context, uid)
                _viendoTodasLasRutas.value = false
                _planRefreshTrigger.value += 1
                _syncEvents.emit(SyncEvent.Success("Itinerario restaurado a tu programación normal de hoy"))
            } catch (e: Exception) {
                Log.e("ClienteVM", "Error restaurando itinerario", e)
                _syncEvents.emit(SyncEvent.Error("No se pudo restaurar el itinerario"))
            }
        }
    }

    /**
     * Conteo instantáneo 100% en memoria (0 ms, sin llamadas a red ni suspensión)
     * para el selector de itinerario en PantallaClientes.
     */
    fun contarClientesItinerarioSync(
        ruta: RutaOpcionItinerario,
        dia: String,
        ciclo: String
    ): Int {
        val lista = _itinerariosLocalFlow.value
            .ifEmpty { com.gruposanangel.delivery.data.RepositoryRuta.obtenerItinerariosEnMemoria() }
        val iti = com.gruposanangel.delivery.data.RepositoryRuta.resolverItinerarioEnLista(
            lista = lista,
            rutasCandidatas = ruta.candidatas(),
            dia = dia,
            ciclo = ciclo
        )
        return iti?.clientesOrdenados
            ?.map { it.clienteId }
            ?.filter { it.isNotBlank() }
            ?.distinct()
            ?.size ?: 0
    }

    private val _directivoControlsFlow = combine(_viendoTodasLasRutas, _rutasDisponibles) { todas, rutas ->
        todas to rutas
    }

    private val _ventaHoyFiltradaPorCliente = combine(
        _ventasHoyActivasFlow,
        _detallesHoyFlow,
        _perfilesActivos,
        _catalogoProductosMapFlow
    ) { ventasActivas, detalles, perfiles, catalogMap ->
        val detallesPorVenta = detalles.groupBy { it.ventaId }
        ventasActivas.groupBy { it.clienteId }.mapValues { (_, ventasCliente) ->
            if (perfiles.isEmpty()) {
                ventasCliente.sumOf { it.total }
            } else {
                ventasCliente.sumOf { v ->
                    if (v.total <= 0.0) 0.0
                    else {
                        val prods = detallesPorVenta[v.id].orEmpty()
                        if (prods.isEmpty()) v.total
                        else prods.sumOf { p ->
                            if (cumpleAlgunPerfil(p, perfiles, catalogMap)) p.precio * p.cantidad else 0.0
                        }
                    }
                }
            }
        }
    }

    private val _clientesBase: StateFlow<List<com.gruposanangel.delivery.data.ClienteEntity>> =
        repository.obtenerClientesLocal()
            .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    private val _ubicacionVendedor = LocationState.ultimaUbicacion

    private val _syncMetaFlow = combine(_isSyncing, _lastSyncTime, _isRealtimeActive) { s, l, r ->
        Triple(s, l, r)
    }

    private val _inteligenciaPackFlow = combine(
        _metaInteligentePack,
        _inteligenciaClientesFlow,
        _sumaPrecio4GomitasFlow
    ) { metaPack, intMap, sumaGom ->
        Triple(metaPack, intMap, sumaGom)
    }

    val uiState: StateFlow<ClienteUiState> = combine(
        _clientesBase, _searchQuery, _ubicacionVendedor, _isAdminOverride, _usuarioActual, 
        _filtrandoSoloCicloAnterior, _clientesVisitadosHoy, _planHoy, _metasHistoricasFlow,
        _ventaHoyFiltradaFlow, _perfilesActivos, _ventaHoyFiltradaPorCliente, _syncMetaFlow,
        _directivoControlsFlow, _inteligenciaPackFlow
    ) { args ->
        try {
            @Suppress("UNCHECKED_CAST")
            val clientes = args[0] as List<com.gruposanangel.delivery.data.ClienteEntity>
            val query = args[1] as String
            val miUbi = args[2] as Location?
            val overAdmin = args[3] as Boolean?
            val user = args[4] as UsuarioEntity?
            val filterPlanManual = args[5] as Boolean?
            @Suppress("UNCHECKED_CAST")
            val visitToday = args[6] as Map<String, Pair<Double, Long>>
            val plan = args[7] as PlanHoy
            @Suppress("UNCHECKED_CAST")
            val mapaUltimaVenta = args[8] as Map<String, Pair<Double, Double>>
            val ventaHoyPerf = args[9] as Double
            @Suppress("UNCHECKED_CAST")
            val perfilesAct = args[10] as List<com.gruposanangel.delivery.data.PerfilVenta>
            @Suppress("UNCHECKED_CAST")
            val mapaVentaHoyFiltrada = args[11] as Map<String, Double>
            @Suppress("UNCHECKED_CAST")
            val syncMeta = args[12] as Triple<Boolean, Long?, Boolean>
            val (isSync, lastSync, isRealtime) = syncMeta
            @Suppress("UNCHECKED_CAST")
            val directivoControls = args[13] as Pair<Boolean, List<RutaOpcionItinerario>>
            val (viendoTodasLasRutas, rutasDisponibles) = directivoControls
            @Suppress("UNCHECKED_CAST")
            val inteligenciaPack = args[14] as Triple<MetaInteligenteClientesPack, Map<String, InteligenciaClienteResumen>, Double>
            val (metaPack, mapaInteligencia, sumaPrecio4Gomitas) = inteligenciaPack
            val tieneLineaGomitas = perfilesAct.any { esPerfilGomitas(it) }

            val esAdminReal = ItinerarioDiaOverrideManager.esPuestoDirectivo(user?.puestoTrabajo)
            val modoVendedor = (esAdminReal && overAdmin == false) || (!esAdminReal)
            val esDirectivoEnModoRuta = esAdminReal && modoVendedor

            val rNom = user?.ultimaRutaNombre?.trim() ?: ""
            val rId = user?.ultimaRutaId?.trim() ?: ""
            val rEsp = user?.rutaEspejoId?.trim() ?: ""

            fun clientePerteneceAPlan(c: com.gruposanangel.delivery.data.ClienteEntity): Boolean {
                if (plan.idsProgramados.isNotEmpty()) {
                    return plan.idsProgramados.contains(c.id)
                }
                val its = c.itinerarios ?: return false
                return if (plan.itinerarioIdsPosibles.isNotEmpty()) {
                    its.any { plan.itinerarioIdsPosibles.contains(it) }
                } else {
                    plan.itinerarioId.isNotEmpty() && its.contains(plan.itinerarioId)
                }
            }

            val listRuta = if (esDirectivoEnModoRuta) {
                if (viendoTodasLasRutas) {
                    // 🌐 Directivo (Supervisor / CEO / Gerente) con filtro "TODAS LAS RUTAS" activo
                    clientes.filter { it.activo || visitToday.containsKey(it.id) }
                } else {
                    // 🎯 Directivo en Modo Ruta sin filtro global: solo su itinerario activo del día + visitados hoy
                    clientes.filter { c ->
                        val visitadoHoy = visitToday.containsKey(c.id)
                        (c.activo || visitadoHoy) && (clientePerteneceAPlan(c) || visitadoHoy)
                    }
                }
            } else if (modoVendedor && (rNom.isNotEmpty() || rId.isNotEmpty() || rEsp.isNotEmpty())) {
                clientes.filter { c ->
                    val visitadoHoy = visitToday.containsKey(c.id)
                    val activoOVisitado = c.activo || visitadoHoy
                    val cR = c.rutaId?.trim() ?: ""
                    val coincideRuta = cR.equals(rNom, true) ||
                        cR.equals(rId, true) ||
                        (rEsp.isNotEmpty() && cR.equals(rEsp, true))
                    // 🔥 VISIBILIDAD AMPLIADA: clientes activos de la ruta, ruta espejo, plan del día o visitados hoy
                    activoOVisitado && (coincideRuta || clientePerteneceAPlan(c) || visitadoHoy)
                }
            } else if (modoVendedor) {
                clientes.filter { it.activo || visitToday.containsKey(it.id) }
            } else clientes

            val totalClientesEnPlanActivos = if (modoVendedor) listRuta.count { clientePerteneceAPlan(it) } else 0

            // 🔥 Corregir esRutaVacia para reflejar clientes reales activos del plan
            val rutaRealmenteVacia = totalClientesEnPlanActivos == 0

            // 🎯 Para directivo en Modo Ruta: solo mostramos clientes fuera del plan cuando activa explícitamente "TODAS LAS RUTAS".
            // Para vendedor normal: si no hay ruta programada, por defecto mostramos todos los de su ruta.
            val filterPlanEfectivo = if (esDirectivoEnModoRuta) {
                !viendoTodasLasRutas
            } else if (filterPlanManual != null) {
                filterPlanManual
            } else {
                !rutaRealmenteVacia
            }

            val listPlan = if (filterPlanEfectivo && modoVendedor) {
                listRuta.filter { cliente ->
                    // 🔥 FILTRO DE PLAN: 
                    // Solo mostramos los programados para hoy o los que ya atendimos.
                    clientePerteneceAPlan(cliente) || visitToday.containsKey(cliente.id)
                }
            } else {
                // MODO "VER TODOS" / "TODAS LAS RUTAS"
                listRuta 
            }

            val listSearch = if (query.isBlank()) listPlan 
                             else listPlan.filter { it.nombreNegocio.contains(query, true) || it.nombreDueno.contains(query, true) }

            val conteoPorBucketCreacion = clientes
                .filter { it.fechaDeCreacion > 0L }
                .groupingBy { it.fechaDeCreacion / 120_000L }
                .eachCount()
            val hayDatosHistorial = mapaInteligencia.isNotEmpty() || metaPack.metasPorCliente.isNotEmpty()
            val ahoraMs = System.currentTimeMillis()

            var metaTotal = 0.0
            val mapped = listSearch.map { item ->
                val loc = Location("").apply { latitude = item.ubicacionLat; longitude = item.ubicacionLon }
                val dist = miUbi?.distanceTo(loc) ?: -1f
                val distTxt = if (dist == -1f) "" else if (dist < 1000) "${dist.toInt()} m" else String.format(Locale.US, "%.1f km", dist / 1000f)

                val estaEnPlan = if (modoVendedor) clientePerteneceAPlan(item) else false
                val (histNorm, histGom) = mapaUltimaVenta[item.id] ?: (0.0 to 0.0)
                val meta = if (modoVendedor) {
                    val objGom = when {
                        !tieneLineaGomitas -> 0.0
                        histGom > 0.0 -> histGom
                        estaEnPlan -> estimarIntroGomitasCliente(item.valorCliente, sumaPrecio4Gomitas)
                        else -> 0.0
                    }
                    histNorm + objGom
                } else 0.0
                if (estaEnPlan) metaTotal += meta

                val visitadoHoyCliente = if (modoVendedor) visitToday.containsKey(item.id) else false
                val motivoNoVentaCliente = if (modoVendedor) _motivosNoVentaHoy.value[item.id] else null
                val montoHoy = if (modoVendedor) {
                    mapaVentaHoyFiltrada[item.id]
                        ?: if (perfilesAct.isEmpty()) (visitToday[item.id]?.first ?: 0.0) else 0.0
                } else 0.0

                val intel = mapaInteligencia[item.id]
                val metaProyCli = if (modoVendedor) metaPack.metasPorCliente[item.id] else null
                val metaCliVal = metaProyCli?.metaObjetivo?.takeIf { it > 0.0 } ?: 0.0
                val probCli = metaProyCli?.probabilidadPct?.takeIf { it > 0 }
                val promCli = intel?.promedioCompra ?: 0.0
                val ordenCli = if (estaEnPlan) (plan.ordenPorCliente[item.id] ?: 0) else 0

                val esSinVentaHoy = visitadoHoyCliente && montoHoy <= 0.0 && !motivoNoVentaCliente.isNullOrBlank()
                val notaIntroCli = when {
                    !modoVendedor || visitadoHoyCliente || esSinVentaHoy -> ""
                    metaProyCli != null -> limpiarNotaIntroGomitasPdf(metaProyCli.notaIntro)
                    tieneLineaGomitas && estaEnPlan && histGom <= 0.0 -> estimarNotaIntroGomitasOffline(item.valorCliente)
                    else -> ""
                }
                val montoIntroCli = if (notaIntroCli.isNotBlank()) {
                    metaProyCli?.ticketSiCompraTotal?.takeIf { it > 0.0 }
                        ?: estimarTicketIntroGomitasOffline(item.valorCliente, sumaPrecio4Gomitas)
                } else 0.0

                val esLoteCreacion = item.fechaDeCreacion > 0L &&
                    (conteoPorBucketCreacion[item.fechaDeCreacion / 120_000L] ?: 0) >= 5
                val evalEstado = if (hayDatosHistorial) {
                    EvaluadorEstadoCliente.evaluar(
                        slots = intel?.ultimasVisitas.orEmpty(),
                        fechaReferenciaMs = ahoraMs,
                        fechaCreacionMs = item.fechaDeCreacion,
                        esLoteSyncCreacion = esLoteCreacion,
                        ultimaCompraHistorica = intel?.ultimaCompraHistorica,
                        primeraActividadHistoricaMs = intel?.primeraActividadHistoricaMs,
                        totalComprasHistoricas = intel?.totalComprasHistoricas ?: 0,
                        compraAnticipada = intel?.compraAnticipada,
                        estadoMetaRemoto = metaProyCli?.estado,
                        esIntroLinea = notaIntroCli.isNotBlank(),
                        clienteLocalExiste = true
                    )
                } else null

                val (etiquetaAccion, nivelEtiqueta) = when {
                    esSinVentaHoy -> "" to 0
                    visitadoHoyCliente && montoHoy > 0.0 -> {
                        val baseComp = if (promCli > 0.0) promCli else metaCliVal
                        when {
                            (intel?.cerosSeguidos ?: 0) >= 2 -> "★ Recuperado" to 2
                            baseComp > 0.0 -> {
                                val diffPct = (((montoHoy - baseComp) / baseComp) * 100.0).toInt()
                                when {
                                    diffPct >= 15 -> "▲ +$diffPct%" to 1
                                    diffPct <= -20 -> "▼ $diffPct%" to 3
                                    else -> "En línea" to 2
                                }
                            }
                            else -> "" to 0
                        }
                    }
                    evalEstado != null -> evalEstado.badgeTexto to 0
                    else -> "" to 0
                }
                val diagnosticoCli = if (!visitadoHoyCliente && !esSinVentaHoy && evalEstado != null &&
                    (evalEstado.estado == EstadoComercialCliente.URGENTE ||
                        evalEstado.estado == EstadoComercialCliente.EN_RIESGO ||
                        evalEstado.estado == EstadoComercialCliente.NUEVO ||
                        evalEstado.estado == EstadoComercialCliente.YA_COMPRO ||
                        evalEstado.estado == EstadoComercialCliente.ATENCION)
                ) {
                    evalEstado.diagnosticoCorto
                } else ""

                Plantilla_Cliente(
                    id = item.id, nombreNegocio = item.nombreNegocio, nombreDueno = item.nombreDueno,
                    fotografiaCliente = item.fotografiaUrl ?: "", activo = item.activo,
                    distanciaMetros = dist, distanciaTexto = distTxt, rutaId = item.rutaId,
                    visitadoAnteriormente = estaEnPlan,
                    montoCompraPasada = meta, valor = item.valorCliente,
                    yaVisitadoHoy = visitadoHoyCliente,
                    montoCompraHoy = montoHoy,
                    horaUltimaVenta = if (modoVendedor) (visitToday[item.id]?.second ?: 0L) else 0L,
                    motivoNoVentaHoy = motivoNoVentaCliente,
                    ordenVisita = ordenCli,
                    metaInteligenteCliente = metaCliVal,
                    probabilidadCompraPct = probCli,
                    promedioCompra = promCli,
                    etiquetaInteligente = etiquetaAccion,
                    nivelEtiqueta = nivelEtiqueta,
                    ultimasVisitas = intel?.ultimasVisitas.orEmpty(),
                    notaIntroGomitas = notaIntroCli,
                    montoIntroGomitas = montoIntroCli,
                    estadoComercial = evalEstado?.estado,
                    diagnosticoEstado = diagnosticoCli
                )
            }

            val final = if (!modoVendedor) {
                mapped.sortedBy { it.nombreNegocio.lowercase() }
            } else if (query.isBlank()) {
                mapped.sortedWith(compareBy<Plantilla_Cliente> { 
                    when {
                        it.visitadoAnteriormente && !it.yaVisitadoHoy -> 0
                        it.yaVisitadoHoy -> 1
                        else -> 2
                    }
                }.thenBy { if (it.distanciaMetros == -1f) Float.MAX_VALUE else it.distanciaMetros }.thenBy { it.horaUltimaVenta })
            } else mapped.sortedBy { if (it.distanciaMetros == -1f) Float.MAX_VALUE else it.distanciaMetros }

            val ventaHoyFinal = if (modoVendedor) {
                if (perfilesAct.isEmpty() && ventaHoyPerf <= 0.0) visitToday.values.sumOf { it.first } else ventaHoyPerf
            } else 0.0

            val nombrePerfilMostrar = when {
                perfilesAct.isEmpty() -> "Venta Total"
                perfilesAct.size == 1 -> perfilesAct[0].nombre
                else -> perfilesAct.joinToString(" + ") { it.nombre }
            }

            ClienteUiState(
                clientes = final, searchQuery = query, isLoading = false, totalClientes = final.size,
                isAdmin = esAdminReal && (overAdmin != false),
                rutaAsignada = if (modoVendedor) (user?.ultimaRutaNombre ?: "Ruta") else "VISTA GLOBAL",
                idsVisitadosCicloAnterior = if (modoVendedor) plan.idsProgramados else emptySet(),
                metaVentaPasada = metaTotal,
                metaInteligenteDia = if (modoVendedor) metaPack.metaDia else null,
                esMetaInteligente = modoVendedor && metaPack.esMetaInteligente,
                metaInteligenteCargando = modoVendedor && metaPack.cargando,
                ventaHoyPerfil = ventaHoyFinal,
                nombrePerfilActivo = nombrePerfilMostrar,
                visitasPasadasCount = totalClientesEnPlanActivos, 
                filtrandoSoloCicloAnterior = if (modoVendedor) filterPlanEfectivo else false,
                diaHoy = plan.dia, cicloHoy = plan.ciclo,
                diaCalendarioHoy = plan.diaCalendario,
                cicloCalendarioHoy = plan.cicloCalendario,
                esRutaVacia = if (modoVendedor) rutaRealmenteVacia else true,
                clientesVisitadosHoy = if (modoVendedor) visitToday else emptyMap(),
                isSyncing = isSync,
                lastSyncTime = lastSync,
                isRealtimeActive = isRealtime,
                puedeGestionarItinerarioYTodasRutas = esDirectivoEnModoRuta,
                esItinerarioPersonalizado = esDirectivoEnModoRuta && plan.esOverride,
                rutaItinerarioNombre = plan.rutaNombre.ifBlank { user?.ultimaRutaNombre ?: "" },
                viendoTodasLasRutas = esDirectivoEnModoRuta && viendoTodasLasRutas,
                rutasDisponibles = rutasDisponibles
            )
        } catch (e: Exception) {
            Log.e("ClienteVM", "Crash en combine", e)
            ClienteUiState(isLoading = false, searchQuery = "ERROR")
        }
    }.flowOn(Dispatchers.Default).onEach { estado ->
        if (!estado.isLoading) {
            sesionUltimoUiState = estado
        }
    }.stateIn(viewModelScope, SharingStarted.Lazily, sesionUltimoUiState ?: ClienteUiState())

    fun syncData(context: android.content.Context, forceManual: Boolean = false) {
        val now = System.currentTimeMillis()
        val lastSync = _lastSyncTime.value ?: sesionLastSyncTime ?: 0L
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
                
                // 🔥 Refrescar perfil de usuario (detecta cambios de ruta espejo / cobertura sin reiniciar app)
                val uid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
                if (!uid.isNullOrBlank()) {
                    try {
                        usuarioRepo?.syncUsuario(context, uid)
                    } catch (_: Exception) {}
                    if (ItinerarioDiaOverrideManager.esPuestoDirectivo(usuarioRepo?.obtenerUsuarioActual()?.puestoTrabajo)) {
                        try {
                            ItinerarioDiaOverrideManager.sincronizarDesdeFirestore(context, uid)
                        } catch (_: Exception) {}
                    }
                }

                // 🔥 Subir clientes pendientes antes de descargar cambios
                repository.sincronizarConFirebase(context)
                // 🔥 OPTIMIZACIÓN: Solo forzamos descarga completa si el usuario picó el botón (forceManual)
                val syncClientesDeferred = async { repository.descargarClientesFirebase(context, forceFullSync = forceManual) }
                if (forceManual) {
                    invalidarCacheMetasInteligentes()
                    launch(Dispatchers.IO) {
                        try {
                            repositoryRuta?.descargarRutasDesdeFirebase()
                            repositoryRuta?.obtenerTodosLosItinerarios(forzarNube = true)
                        } catch (_: Exception) {}
                    }
                }
                
                val usuario = usuarioRepo?.obtenerUsuarioActual()
                val rId = usuario?.ultimaRutaId ?: ""
                val rNom = usuario?.ultimaRutaNombre ?: ""
                val almSync = usuario?.ultimoAlmacenId ?: usuario?.ultimoAlmacenNombre ?: ""
                val rutaParaSync = rId.ifEmpty { rNom }
                val claveSync = com.gruposanangel.delivery.VentaRepository.claveRutaAlmacen(rutaParaSync, almSync)

                val puestoUsuario = usuario?.puestoTrabajo?.trim()?.uppercase() ?: ""
                val esAdminReal = puestoUsuario == "CEO" || puestoUsuario.contains("GERENTE") ||
                    puestoUsuario.contains("SUPERVISOR") || puestoUsuario.contains("ADMIN")
                val esAdminEfectivo = _isAdminOverride.value ?: esAdminReal
                val huellaActual = com.gruposanangel.delivery.SyncManager.construirHuellaContexto(esAdminEfectivo, usuario)
                val uidActual = usuario?.uid.orEmpty()
                val baseCubierta = !forceManual && uidActual.isNotEmpty() &&
                    com.gruposanangel.delivery.SyncManager.tieneBase90DiasCubierta(context, uidActual, huellaActual)
                val ultimaSyncMaster = if (baseCubierta) {
                    com.gruposanangel.delivery.SyncManager.obtenerTimestampUltimaSync(context, uidActual)
                } else 0L

                // Lanzamos la sincronización de ventas de la ruta en paralelo
                val syncVentasJob = launch {
                    if (rutaParaSync.isNotEmpty() || almSync.isNotEmpty()) {
                        sesionUltimaSyncRuta90d = claveSync to System.currentTimeMillis()
                        ventaRepo?.sincronizarRuta90Dias(
                            rutaId = rutaParaSync,
                            almacenId = almSync,
                            forzar = forceManual,
                            base90DiasCubierta = baseCubierta,
                            ultimaSyncMs = ultimaSyncMaster
                        )
                    }
                }

                // Esperamos a que los clientes bajen primero para tener los IDs del plan
                val count = syncClientesDeferred.await()

                // 🔄 Recargar el itinerario del día (por si se editó en Gestión de Rutas o cambió la ruta espejo)
                _planRefreshTrigger.value += 1
                
                // Esperamos a que la sincronización consolidada de ventas de la ruta termine
                syncVentasJob.join()
                
                _isSyncing.value = false
                val ts = System.currentTimeMillis()
                sesionLastSyncTime = ts
                _lastSyncTime.value = ts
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
