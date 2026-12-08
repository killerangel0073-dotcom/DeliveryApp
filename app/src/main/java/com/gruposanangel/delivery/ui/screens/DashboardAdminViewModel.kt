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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.*

data class VariedadGomita(
    val nombre: String,
    val piezas: Int
)

data class GomitasBreakdown(
    val totalPiezas: Int,
    val totalMonto: Double,
    val variedades: List<VariedadGomita>
)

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
    val localPhotoPath: String? = null, // 🔥 Añadido al FINAL para no romper posición
    val gomitasBreakdown: GomitasBreakdown? = null, // 🔥 Desglose de Gomitas Enchiladas
    val rutaClaves: List<String> = emptyList(),      // 🎯 Alias de la ruta (id + nombre) para resolver la Meta Inteligente
    val almacenIdAsociado: String? = null,
    val metaPeriodo: Double = 0.0,                   // 🎯 Meta Inteligente sumada del día/periodo seleccionado
    val metaCargada: Boolean = false,                // 🎯 false = aún calculando
    val clientesProgramados: Int = 0,                // 📋 Total de clientes programados que tocan en el día/periodo
    val rutasItinerarioClaves: List<String> = emptyList() // 🧭 Ruta base (o espejo) para resolver itinerario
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
    val metaSemanalRuta1: Double = 30000.0,
    val metaSemanalRuta2: Double = 30000.0,
    val isRefreshing: Boolean = false,
    val fechaInicio: Date = Date(),
    val fechaFin: Date = Date()
)

class DashboardAdminViewModel(
    private val ventaRepository: VentaRepository,
    private val clienteDao: com.gruposanangel.delivery.data.ClienteDao? = null
) : ViewModel() {

    companion object {
        // Conserva el rango seleccionado si el usuario sale del Dashboard y vuelve a entrar en la misma sesión
        @Volatile private var ultimoInicioSesionMs: Long? = null
        @Volatile private var ultimoFinSesionMs: Long? = null
    }

    private val _uiState = MutableStateFlow(
        DashboardUiState(
            fechaInicio = ultimoInicioSesionMs?.let { Date(it) } ?: Date(),
            fechaFin = ultimoFinSesionMs?.let { Date(it) } ?: Date()
        )
    )
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    private val cacheFotosClientes = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val db = FirebaseFirestore.getInstance()
    private var ventasListener: ListenerRegistration? = null
    private var jornadasListener: ListenerRegistration? = null
    private var usersListener: ListenerRegistration? = null
    private var rankingListener: ListenerRegistration? = null
    private var metasListener: ListenerRegistration? = null
    private var rutasListener: ListenerRegistration? = null
    private var rtdbListener: com.google.firebase.database.ValueEventListener? = null

    private val _ventasFlow = MutableStateFlow<List<VentaEntity>>(emptyList())
    private val _usersFlow = MutableStateFlow<Map<String, UsuarioEntity>>(emptyMap())
    private val _rutasFlow = MutableStateFlow<List<com.google.firebase.firestore.DocumentSnapshot>>(emptyList())
    private val _jornadasFlow = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    private val _conectividadFlow = MutableStateFlow<Map<String, Triple<Long, Int, Boolean>>>(emptyMap()) // UID -> (Timestamp, Bateria, Cargando)
    private val _detallesFlow = MutableStateFlow<Map<String, List<com.gruposanangel.delivery.data.VentaDetalleEntity>>>(emptyMap())
    private val _catalogFlow = MutableStateFlow<Map<String, Pair<String, String>>>(emptyMap()) 
    // 🎯 Meta Inteligente + Clientes programados por vendedor (uid__ruta -> (meta, clientesProgramados)). null = calculando
    private val _metasFlow = MutableStateFlow<Map<String, Pair<Double, Int>>?>(null)
    private var metasJob: Job? = null
    private var metasKey: String = ""
    private var metasRangoKey: String = ""
    @Volatile private var itinerariosCacheAdmin: List<com.gruposanangel.delivery.Itinerario> = emptyList()
    @Volatile private var clientesActivosCacheAdmin: Map<String, Boolean>? = null

    init {
        cargarCatalogoMaestro()
        escucharUsuarios()
        escucharRutas()
        escucharJornadas()
        escucharConectividadRTDB()
        escucharRankingConfig()
        escucharMetasConfig()
        cargarDatosAdmin()
        
        // 🔥 MOTOR DE REACTIVIDAD: Combinar los flujos en tiempo real
        combine(_ventasFlow, _usersFlow, _rutasFlow, _jornadasFlow, _conectividadFlow, _detallesFlow, _catalogFlow, _metasFlow) { args ->
            val ventas = args[0] as List<VentaEntity>
            val users = args[1] as Map<String, UsuarioEntity>
            val rutas = args[2] as List<com.google.firebase.firestore.DocumentSnapshot>
            val jornadas = args[3] as Map<String, Boolean>
            val conectividad = args[4] as Map<String, Triple<Long, Int, Boolean>>
            val detallesMap = args[5] as Map<String, List<com.gruposanangel.delivery.data.VentaDetalleEntity>>
            val catalog = args[6] as Map<String, Pair<String, String>>
            val metas = args[7] as Map<String, Pair<Double, Int>>?

            procesarDatos(ventas, users, rutas, jornadas, conectividad, detallesMap, catalog, metas)
        }.onEach { nuevoEstado ->
            _uiState.update { nuevoEstado }
            asegurarMetasPeriodo(nuevoEstado)
        }.launchIn(viewModelScope)

        val inicioInicial = ultimoInicioSesionMs?.let { Date(it) } ?: Date()
        val finInicial = ultimoFinSesionMs?.let { Date(it) } ?: Date()
        cargarDatosDashboardRango(inicioInicial, finInicial)

        // 🔔 Refrescar automáticamente las Metas Inteligentes e itinerarios si cambian en Firestore
        metasInteligentesVersionFlow
            .drop(1)
            .onEach { asegurarMetasPeriodo(_uiState.value, forzar = true) }
            .launchIn(viewModelScope)

        com.gruposanangel.delivery.data.RepositoryRuta.itinerariosVersionFlow
            .drop(1)
            .onEach {
                itinerariosCacheAdmin = emptyList()
                asegurarMetasPeriodo(_uiState.value, forzar = true)
            }
            .launchIn(viewModelScope)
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
        rutasListener?.remove()
        rutasListener = db.collection("rutas").addSnapshotListener { snapshot, _ ->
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
                val rutaRaw = doc.get("rutaAsignada")
                val rId = when (rutaRaw) {
                    is DocumentReference -> rutaRaw.id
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
                    val now = System.currentTimeMillis()
                    val calNow = Calendar.getInstance().apply { timeInMillis = now }
                    _jornadasFlow.value = snapshot.documents.associate { doc ->
                        val activo = doc.getBoolean("activo") ?: false
                        val inicio = doc.getTimestamp("horaInicio")?.toDate()?.time
                        val esHoy = if (inicio != null) {
                            val calInicio = Calendar.getInstance().apply { timeInMillis = inicio }
                            calInicio.get(Calendar.YEAR) == calNow.get(Calendar.YEAR) &&
                            calInicio.get(Calendar.DAY_OF_YEAR) == calNow.get(Calendar.DAY_OF_YEAR)
                        } else false
                        doc.id to (activo && esHoy)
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

    private fun escucharMetasConfig() {
        metasListener?.remove()
        metasListener = db.collection("config").document("metas_rutas")
            .addSnapshotListener { snapshot, _ ->
                if (snapshot != null && snapshot.exists()) {
                    _uiState.update { it.copy(
                        metaSemanalRuta1 = snapshot.getDouble("ruta_1") ?: snapshot.getDouble("ruta1") ?: 30000.0,
                        metaSemanalRuta2 = snapshot.getDouble("ruta_2") ?: snapshot.getDouble("ruta2") ?: 30000.0
                    ) }
                }
            }
    }

    fun actualizarMetasRutas(m1: Double, m2: Double) {
        viewModelScope.launch {
            try {
                db.collection("config").document("metas_rutas").set(
                    mapOf("ruta_1" to m1, "ruta_2" to m2),
                    com.google.firebase.firestore.SetOptions.merge()
                ).await()
            } catch (e: Exception) {
                Log.e("AdminVM", "Error al guardar metas rutas: ${e.message}")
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

    /**
     * 🎯 Resuelve la Meta Inteligente (metas_proyectadas/{lunesIso}) de cada vendedor y la suma
     * para todos los días del rango seleccionado (un día = meta del día, rango = meta del periodo).
     * Solo recalcula cuando cambia el rango o la lista de vendedores/rutas.
     */
    private fun asegurarMetasPeriodo(estado: DashboardUiState, forzar: Boolean = false) {
        val vendedores = estado.resumenVendedores
        if (vendedores.isEmpty()) return

        val sdf = java.text.SimpleDateFormat("yyyyMMdd", Locale.US)
        val rangoKey = sdf.format(estado.fechaInicio) + "_" + sdf.format(estado.fechaFin)
        val key = rangoKey + "|" + vendedores.sortedBy { it.uid }.joinToString(",") { "${it.uid}:${it.rutaNombre}" }
        if (!forzar && key == metasKey) return

        // Si cambió el rango, mostramos "calculando" para no enseñar la meta del rango anterior
        if (rangoKey != metasRangoKey) _metasFlow.value = null
        metasKey = key
        metasRangoKey = rangoKey
        metasJob?.cancel()

        val inicio = estado.fechaInicio
        val fin = estado.fechaFin
        metasJob = viewModelScope.launch {
            try {
                val dias = diasDelRango(inicio, fin)
                if (dias.isEmpty()) {
                    _metasFlow.value = emptyMap()
                    return@launch
                }
                val semanas = dias.groupBy { calcularFechasIsoMxPdf(it).first }

                // Precalienta la caché: un solo read por semana aunque haya muchos vendedores
                val itinerariosDef = async(Dispatchers.IO) { obtenerItinerariosParaDashboard() }
                val clientesActivosDef = async(Dispatchers.IO) { obtenerMapaClientesActivosDashboard() }
                coroutineScope {
                    semanas.values.map { diasSemana ->
                        async { resolverMetaInteligenteSemanaYDia(fechaMs = diasSemana.first(), forzarFresco = forzar) }
                    }.awaitAll()
                }
                val itinerarios = itinerariosDef.await()
                val clientesActivos = clientesActivosDef.await()

                val resultado = coroutineScope {
                    vendedores.map { s ->
                        async {
                            var total = 0.0
                            val programadosUnicos = LinkedHashSet<String>()
                            val rutasPropias = s.rutaClaves.ifEmpty { listOf(s.rutaNombre) }
                            val rutasItinBase = s.rutasItinerarioClaves.ifEmpty { rutasPropias }

                            semanas.values.forEach { diasSemana ->
                                val diaRef = diasSemana.first()
                                val res = resolverMetaInteligenteSemanaYDia(
                                    fechaMs = diaRef,
                                    userId = s.uid,
                                    rutasPropias = rutasPropias,
                                    almacenesPropios = listOfNotNull(s.almacenIdAsociado),
                                    nombreVendedor = s.nombre
                                )
                                if (res.esMetaInteligente) {
                                    diasSemana.forEach { d ->
                                        val (_, diaIso, diaCorto) = calcularFechasIsoMxPdf(d)
                                        total += res.metaPorDiaIso[diaIso] ?: res.metaPorDiaCorto[diaCorto] ?: 0.0
                                    }
                                }

                                // 📋 Clientes programados respetando plan semanal personalizado (ciclo A/B y ruta espejo)
                                if (itinerarios.isNotEmpty()) {
                                    val planSemanal = resolverPlanSemanalUsuarioDesdeCache(
                                        fechaMs = diaRef,
                                        userId = s.uid,
                                        rutasPropias = rutasPropias
                                    )?.takeIf { it.tieneAjusteSemanal }
                                    val rutasItinSemana = planSemanal?.rutasCandidatas()
                                        ?.takeIf { it.isNotEmpty() }
                                        ?: rutasItinBase

                                    diasSemana.forEach { d ->
                                        val (diaNom, cicloCal) = calcularDiaYCicloParaMs(d)
                                        if (diaNom != "Dom") {
                                            val cicloEf = planSemanal?.cicloEfectivo ?: cicloCal
                                            val iti = resolverItinerarioDiaEnMemoriaPdf(
                                                todosItinerarios = itinerarios,
                                                rutasCandidatas = rutasItinSemana,
                                                dia = diaNom,
                                                ciclo = cicloEf
                                            )
                                            iti?.clientesOrdenados?.forEach { ord ->
                                                val cid = ord.clienteId.trim()
                                                if (cid.isNotEmpty() && (clientesActivos[cid] ?: true)) {
                                                    programadosUnicos.add(cid)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            "${s.uid}__${s.rutaNombre.trim().lowercase()}" to (total to programadosUnicos.size)
                        }
                    }.awaitAll().toMap()
                }
                _metasFlow.value = resultado
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("AdminVM", "Error resolviendo metas inteligentes: ${e.message}")
                _metasFlow.value = emptyMap()
            }
        }
    }

    private suspend fun obtenerItinerariosParaDashboard(): List<com.gruposanangel.delivery.Itinerario> {
        val enMem = com.gruposanangel.delivery.data.RepositoryRuta.obtenerItinerariosEnMemoria()
        if (enMem.isNotEmpty()) {
            itinerariosCacheAdmin = enMem
            return enMem
        }
        if (itinerariosCacheAdmin.isNotEmpty()) return itinerariosCacheAdmin
        return try {
            val snap = db.collection("itinerarios").get().await()
            val lista = snap.documents.mapNotNull { doc ->
                val activo = doc.getBoolean("activo") ?: true
                if (!activo) return@mapNotNull null
                @Suppress("UNCHECKED_CAST")
                val rawCli = doc.get("clientesOrdenados") as? List<Map<String, Any?>> ?: emptyList()
                val ordenados = rawCli.mapIndexedNotNull { idx, m ->
                    val cid = (m["clienteId"] as? String)?.trim().orEmpty()
                    if (cid.isEmpty()) return@mapIndexedNotNull null
                    val ord = (m["ordenVisita"] as? Number)?.toInt() ?: (idx + 1)
                    com.gruposanangel.delivery.ClienteOrdenado(cid, ord)
                }
                com.gruposanangel.delivery.Itinerario(
                    id = doc.id,
                    rutaId = doc.getString("rutaId") ?: "",
                    diaSemana = doc.getString("diaSemana") ?: "",
                    frecuencia = doc.getString("frecuencia") ?: "Todas",
                    activo = true,
                    clientesOrdenados = ordenados
                )
            }
            if (lista.isNotEmpty()) itinerariosCacheAdmin = lista
            lista
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun obtenerMapaClientesActivosDashboard(): Map<String, Boolean> {
        clientesActivosCacheAdmin?.let { return it }
        return try {
            val lista = clienteDao?.getAllClientes().orEmpty()
            val mapa = lista.associate { it.id to it.activo }
            if (mapa.isNotEmpty()) clientesActivosCacheAdmin = mapa
            mapa
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun calcularDiaYCicloParaMs(ms: Long): Pair<String, String> {
        val cal = Calendar.getInstance().apply { timeInMillis = ms }
        val diaNom = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> "Lun"
            Calendar.TUESDAY -> "Mar"
            Calendar.WEDNESDAY -> "Mie"
            Calendar.THURSDAY -> "Jue"
            Calendar.FRIDAY -> "Vie"
            Calendar.SATURDAY -> "Sab"
            else -> "Dom"
        }
        val refUtc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(2025, Calendar.JANUARY, 6, 0, 0, 0)
        }.timeInMillis
        val curUtc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
        }.timeInMillis
        val semanas = Math.floorDiv(Math.floorDiv(curUtc - refUtc, 86_400_000L), 7L)
        val ciclo = if (Math.floorMod(semanas, 2L) == 0L) "A" else "B"
        return diaNom to ciclo
    }

    /** Medianoches locales de cada día entre [inicio] y [fin] (inclusive). */
    private fun diasDelRango(inicio: Date, fin: Date): List<Long> {
        val cal = Calendar.getInstance().apply {
            time = inicio
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val calFin = Calendar.getInstance().apply {
            time = fin
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val dias = mutableListOf<Long>()
        while (!cal.after(calFin) && dias.size < 400) {
            dias.add(cal.timeInMillis)
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return dias
    }

    fun cargarDatosDashboard(fecha: Date) {
        cargarDatosDashboardRango(fecha, fecha)
    }

    fun cargarDatosDashboardRango(fechaInicio: Date, fechaFin: Date) {
        ultimoInicioSesionMs = fechaInicio.time
        ultimoFinSesionMs = fechaFin.time
        ventasListener?.remove()
        _uiState.update { it.copy(isLoading = true, fechaInicio = fechaInicio, fechaFin = fechaFin) }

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
                        val cId = doc.getString("clienteId") ?: ""
                        val fotoDoc = doc.getString("clienteImagenUrl") ?: doc.getString("FotografiaCliente") ?: doc.getString("fotoEvidenciaVisita")
                        val fotoFinal = fotoDoc?.takeIf { it.isNotBlank() } ?: cacheFotosClientes[cId]

                        val v = VentaEntity(
                            id = doc.id,
                            clienteId = cId,
                            clienteNombre = doc.getString("clienteNombre") ?: "Cliente",
                            clienteImagenUrl = fotoFinal,
                            total = (doc.get("total") as? Number)?.toDouble() ?: 0.0,
                            metodoPago = doc.getString("metodoPago") ?: "",
                            vendedorId = doc.getString("vendedorId") ?: "",
                            vendedorNombre = doc.getString("vendedorNombre"),
                            almacenId = doc.getString("almacenId"),
                            rutaId = doc.getString("rutaId"),
                            rutaNombre = doc.getString("rutaNombre"),
                            fecha = doc.getTimestamp("fecha")?.toDate()?.time ?: 0L,
                            horaDispositivo = doc.getLong("horaDispositivo") ?: 0L,
                            horaVerificada = doc.getLong("horaVerificada") ?: 0L,
                            alertaTiempo = doc.getBoolean("alertaTiempo") ?: false,
                            latitudVenta = doc.getDouble("latitudVenta") ?: 0.0,
                            longitudVenta = doc.getDouble("longitudVenta") ?: 0.0,
                            fueraDeRango = doc.getBoolean("fueraDeRango") ?: false,
                            fotoEvidenciaVisita = doc.getString("fotoEvidenciaVisita"),
                            distanciaAlClienteMetros = (doc.get("distanciaAlClienteMetros") as? Number)?.toFloat() ?: -1f,
                            precisionGpsMetros = (doc.get("precisionGpsMetros") as? Number)?.toFloat() ?: -1f,
                            tiempoPermanenciaSeg = (doc.get("tiempoPermanenciaSeg") as? Number)?.toLong() ?: 0L,
                            alertaMockGps = doc.getBoolean("alertaMockGps") ?: false,
                            sincronizado = true,
                            firestoreId = doc.id,
                            estado = doc.getString("estado") ?: "pagada",
                            motivoCancelacion = doc.getString("motivoCancelacion"),
                            canceladoPorNombre = doc.getString("canceladoPorNombre"),
                            fechaCancelacion = doc.getTimestamp("fechaCancelacion")?.toDate()?.time,
                            motivoVisita = doc.getString("motivoVisita")
                        )
                        cargarDetallesVentaAdmin(v.id)
                        v
                    }
                    _ventasFlow.value = ventasList
                    resolverFotosClientes(ventasList)
                }
            }
    }

    private fun resolverFotosClientes(ventas: List<VentaEntity>) {
        val idsFaltantes = ventas
            .map { it.clienteId }
            .filter { it.isNotBlank() && !cacheFotosClientes.containsKey(it) }
            .distinct()

        if (idsFaltantes.isEmpty()) return

        viewModelScope.launch(Dispatchers.IO) {
            var huboCambios = false

            // 1. Intentar resolver localmente desde Room (súper rápido)
            if (clienteDao != null) {
                try {
                    idsFaltantes.forEach { cId ->
                        val c = clienteDao.getClientePorId(cId)
                        val foto = c?.fotografiaUrl
                        if (!foto.isNullOrBlank()) {
                            cacheFotosClientes[cId] = foto
                            huboCambios = true
                        }
                    }
                } catch (e: Exception) {
                    Log.e("AdminVM", "Error buscando clientes locales: ${e.message}")
                }
            }

            // 2. Para los que sigan sin foto en caché, consultar Firestore collection("clientes")
            val aunSinFoto = idsFaltantes.filter { !cacheFotosClientes.containsKey(it) }
            if (aunSinFoto.isNotEmpty()) {
                aunSinFoto.forEach { cId ->
                    try {
                        val cDoc = db.collection("clientes").document(cId).get().await()
                        if (cDoc.exists()) {
                            val fotoRemota = cDoc.getString("FotografiaCliente")
                                ?: cDoc.getString("fotografiaUrl")
                                ?: cDoc.getString("clienteImagenUrl")
                                ?: ""
                            if (fotoRemota.isNotBlank()) {
                                cacheFotosClientes[cId] = fotoRemota
                                huboCambios = true
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("AdminVM", "Error buscando foto en Firestore para cliente $cId: ${e.message}")
                    }
                }
            }

            // 3. Si se encontraron fotos nuevas, actualizamos las ventas en el flujo
            if (huboCambios) {
                _ventasFlow.update { listaActual ->
                    listaActual.map { v ->
                        val foto = cacheFotosClientes[v.clienteId]
                        if (!foto.isNullOrBlank() && v.clienteImagenUrl.isNullOrBlank()) {
                            v.copy(clienteImagenUrl = foto)
                        } else {
                            v
                        }
                    }
                }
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
        catalog: Map<String, Pair<String, String>>,
        metas: Map<String, Pair<Double, Int>>? = null
    ): DashboardUiState {
        val almacenToVendedor = mutableMapOf<String, String>() 
        val rutaToAlmacen = mutableMapOf<String, String>()
        val rutaToVendedor = mutableMapOf<String, String>()
        val rutaAliases = mutableMapOf<String, List<String>>()
        val rutaEspejoPorRuta = mutableMapOf<String, String>()
        val rutaCanonicalByKey = mutableMapOf<String, String>()
        val rutasConVendedorActual = linkedSetOf<String>()

        rutasDocs.forEach { doc ->
            val rutaName = doc.getString("nombre") ?: doc.id
            val rutaId = doc.id
            val alias = listOf(rutaName, rutaId).distinct()
            rutaAliases[rutaName] = alias
            rutaAliases[rutaId] = alias
            rutaCanonicalByKey[rutaId.trim().lowercase()] = rutaName
            rutaCanonicalByKey[rutaName.trim().lowercase()] = rutaName
            val espejoRef = when (val e = doc.get("rutaClientesId") ?: doc.get("rutaEspejoId")) {
                is DocumentReference -> e.id
                is String -> e.trim().takeIf { it.isNotEmpty() }
                else -> null
            }
            if (!espejoRef.isNullOrBlank()) {
                rutaEspejoPorRuta[rutaName] = espejoRef
                rutaEspejoPorRuta[rutaId] = espejoRef
            }
            val almRef = when (val a = doc.get("almacenAsignado")) {
                is DocumentReference -> a.id
                is String -> a
                else -> null
            }
            val vendRef = when (val v = doc.get("vendedorAsignado")) {
                is DocumentReference -> v.id
                is String -> v
                else -> null
            }

            // Buscar si algún usuario tiene asignada esta ruta (asignación bidireccional)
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

            if (almRef != null) {
                rutaToAlmacen[rutaName] = almRef
                rutaToAlmacen[rutaId] = almRef
                if (finalVendorId != null) {
                    almacenToVendedor[almRef] = finalVendorId
                }
            }
            if (finalVendorId != null) {
                rutaToVendedor[rutaName] = finalVendorId
                rutaToVendedor[rutaId] = finalVendorId
                rutasConVendedorActual.add(rutaName)
            }
        }

        // Detectar si estamos consultando un día/rango pasado (para respetar quién trabajó cada ruta ese día)
        val ahoraRealMs = com.gruposanangel.delivery.utilidades.TimeManager.getHoraReal()
            .takeIf { it > 1704067200000L } ?: System.currentTimeMillis()
        val hoyMedianocheMs = Calendar.getInstance().apply {
            timeInMillis = ahoraRealMs
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val esConsultaPasada = _uiState.value.fechaFin.time < hoyMedianocheMs

        fun normalizarRutaVenta(v: VentaEntity): String {
            val rNom = v.rutaNombre?.trim().orEmpty()
            val rId = v.rutaId?.trim().orEmpty()
            if (rNom.isNotEmpty()) return rutaCanonicalByKey[rNom.lowercase()] ?: rNom
            if (rId.isNotEmpty()) return rutaCanonicalByKey[rId.lowercase()] ?: rId
            val porAlm = rutaToAlmacen.entries.find { it.value == v.almacenId }?.key
            if (!porAlm.isNullOrBlank()) return rutaCanonicalByKey[porAlm.lowercase()] ?: porAlm
            return v.almacenId?.takeIf { it.isNotBlank() } ?: "Sin Almacen"
        }

        // Mapeo de ventas agrupadas por nombre canónico de ruta
        val ventasPorRutaFinal = todasLasVentasRaw.groupBy { v -> normalizarRutaVenta(v) }

        // 🎯 Incluir rutas activas con vendedor asignado + cualquier ruta que tuvo ventas reales en el periodo
        // (así una ruta trabajada en un día pasado NO desaparece si hoy cambió de supervisor/vendedor).
        val todasLasUnidadesAMostrar = linkedSetOf<String>()
        todasLasUnidadesAMostrar.addAll(rutasConVendedorActual)
        ventasPorRutaFinal.forEach { (rutaKey, lista) ->
            if (rutaKey != "Sin Almacen" && lista.any { it.estado != "CANCELADA" }) {
                todasLasUnidadesAMostrar.add(rutaKey)
            }
        }

        val resumenRaw = todasLasUnidadesAMostrar.mapNotNull { identificadorRuta ->
            val ventasRuta = ventasPorRutaFinal[identificadorRuta] ?: emptyList()
            val ventasActivas = ventasRuta.filter { it.estado != "CANCELADA" }
            val almacenIdAsociado = rutaToAlmacen[identificadorRuta]
                ?: ventasActivas.firstOrNull { !it.almacenId.isNullOrBlank() }?.almacenId

            // En días pasados, respetar al vendedor/supervisor que REALMENTE levantó ventas en esta ruta ese día
            val vendedorHistoricoDeVentas = ventasActivas
                .mapNotNull { v -> v.vendedorId.trim().takeIf { it.isNotEmpty() && users.containsKey(it) } }
                .groupingBy { it }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key

            val vendedorActualRuta = rutaToVendedor[identificadorRuta]
                ?: (if (almacenIdAsociado != null) almacenToVendedor[almacenIdAsociado] else null)
                ?: users.values.find { it.ultimaRutaId == identificadorRuta || it.ultimaRutaNombre.equals(identificadorRuta, ignoreCase = true) }?.uid

            val vendedorUid = if (esConsultaPasada && vendedorHistoricoDeVentas != null) {
                vendedorHistoricoDeVentas
            } else {
                vendedorActualRuta ?: vendedorHistoricoDeVentas
            }
            val responsableActual = if (vendedorUid != null) users[vendedorUid] else null

            // 🛡️ REGLA QUIRÚRGICA: NO mostrar almacenes o rutas sin vendedor asignado (ni histórico)
            if (responsableActual == null) {
                return@mapNotNull null
            }

            val ventasConMonto = ventasActivas.filter { it.total > 0.0 }
            val totalVendido = ventasConMonto.sumOf { it.total }
            val clientesConVentaReal = ventasConMonto.map { it.clienteId }.distinct().size
            val promedio = if (ventasConMonto.isNotEmpty()) totalVendido / ventasConMonto.size else 0.0

            val perfiles = mutableListOf<com.gruposanangel.delivery.data.PerfilVenta>()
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

            val infoConex = conectividad[responsableActual.uid]

            // 🌶️ CÁLCULO GOMITAS ENCHILADAS (4 VARIEDADES)
            val tieneLineaGomitas = perfiles.any { p ->
                val nom = normalizarTexto(p.nombre)
                nom.contains("gomita") || p.filtros.any { f ->
                    f.categorias.any { normalizarTexto(it).contains("gomita") }
                }
            }

            val variedadesOficiales = listOf(
                "Manguitos",
                "Sandías",
                "Tiras",
                "Panditas"
            )

            fun esNombreEnchilado(normNombre: String): Boolean {
                if (normNombre.contains("sin chile") || normNombre.contains("no enchilad")) return false
                return normNombre.contains("enchilad") || normNombre.contains("con chile") || normNombre.contains("en chile")
            }

            fun clasificarVariedad(nombreProd: String, categoria: String): String? {
                val norm = normalizarTexto(nombreProd)
                val catNorm = normalizarTexto(categoria)
                val nombreEnchilado = esNombreEnchilado(norm)
                val catEnchilada = catNorm.contains("gomita") && catNorm.contains("enchilad")

                // Panditas/lombrices existen también en versión NO enchilada: exigir "enchilado" en el nombre
                // para evitar sumar panditas o lombrices dulces/normales.
                return when {
                    (norm.contains("pandit") || norm.contains("lombri")) && nombreEnchilado -> "Panditas"
                    norm.contains("manguit") && (nombreEnchilado || catEnchilada) -> "Manguitos"
                    norm.contains("sandi") && (nombreEnchilado || catEnchilada) -> "Sandías"
                    norm.contains("tira") && (nombreEnchilado || catEnchilada) -> "Tiras"
                    else -> null
                }
            }

            val detallesGomitas = todosLosDetallesAlmacen.mapNotNull { d ->
                val realCat = if (d.categoria.isBlank() || d.categoria.equals("General", ignoreCase = true)) {
                    catalog[d.productoId]?.second ?: d.categoria
                } else {
                    d.categoria
                }
                val variedad = clasificarVariedad(d.nombre, realCat)
                if (variedad != null) d to variedad else null
            }

            val gomitasCalculado = if (tieneLineaGomitas || detallesGomitas.isNotEmpty()) {
                val piezasPorVariedad = mutableMapOf<String, Int>().apply {
                    variedadesOficiales.forEach { put(it, 0) }
                }
                var totalPzas = 0
                var totalMonto = 0.0

                detallesGomitas.forEach { (d, variedad) ->
                    totalPzas += d.cantidad
                    totalMonto += d.precio * d.cantidad
                    piezasPorVariedad[variedad] = (piezasPorVariedad[variedad] ?: 0) + d.cantidad
                }

                GomitasBreakdown(
                    totalPiezas = totalPzas,
                    totalMonto = totalMonto,
                    variedades = variedadesOficiales.map { nom ->
                        VariedadGomita(nombre = nom, piezas = piezasPorVariedad[nom] ?: 0)
                    }
                )
            } else null

            val metaYProg = metas?.get("${responsableActual.uid}__${identificadorRuta.trim().lowercase()}")
                ?: metas?.get(responsableActual.uid)
            val espejoId = rutaEspejoPorRuta[identificadorRuta]
            val clavesItin = if (!espejoId.isNullOrBlank()) {
                val espejoCanon = rutaCanonicalByKey[espejoId.trim().lowercase()] ?: espejoId
                (rutaAliases[espejoCanon].orEmpty() + listOf(espejoCanon, espejoId)).distinct()
            } else {
                rutaAliases[identificadorRuta] ?: listOf(identificadorRuta)
            }

            SellerSummary(
                uid = responsableActual.uid,
                nombre = responsableActual.nombre,
                rutaNombre = identificadorRuta,
                photoUrl = responsableActual.photoUrl ?: "",
                totalVendido = totalVendido,
                clientesConVenta = clientesConVentaReal,
                ticketPromedio = promedio,
                ventas = ventasRuta,
                totalTicketsActivos = ventasConMonto.size,
                estaEnRuta = jornadas[responsableActual.uid] ?: false,
                lastSeen = infoConex?.first,
                bateria = infoConex?.second,
                estaCargando = infoConex?.third ?: false,
                perfilesVenta = perfiles,
                breakdown = breakdown,
                localPhotoPath = null,
                gomitasBreakdown = gomitasCalculado,
                rutaClaves = rutaAliases[identificadorRuta] ?: listOf(identificadorRuta),
                almacenIdAsociado = almacenIdAsociado,
                metaPeriodo = metaYProg?.first ?: 0.0,
                metaCargada = metas != null,
                clientesProgramados = metaYProg?.second ?: 0,
                rutasItinerarioClaves = clavesItin
            )
        }

        val uidsConActividadHistorica = if (esConsultaPasada) {
            resumenRaw.filter { it.ventas.any { v -> v.estado != "CANCELADA" } }.map { it.uid }.toSet()
        } else emptySet()

        val resumen = resumenRaw
            .filter { item ->
                // Si en un día pasado un supervisor ya tiene actividad real en su ruta histórica (ej. Ruta 2),
                // no mostrar una tarjeta fantasma en $0 de la ruta nueva a la que fue reasignado hoy.
                if (esConsultaPasada && item.ventas.none { v -> v.estado != "CANCELADA" } && item.uid in uidsConActividadHistorica) {
                    false
                } else {
                    true
                }
            }
            .distinctBy { "${it.uid}_${it.rutaNombre.trim().lowercase()}" }
            .sortedByDescending { it.totalVendido }

        val ventasActivasGlobal = todasLasVentasRaw.filter { it.estado != "CANCELADA" }
        val ventasConMontoGlobal = ventasActivasGlobal.filter { it.total > 0.0 }
        return _uiState.value.copy(
            isLoading = false,
            totalVentasDia = ventasConMontoGlobal.sumOf { it.total },
            totalTicketsDia = ventasConMontoGlobal.size,
            totalClientesDia = ventasConMontoGlobal.map { it.clienteId }.distinct().size,
            ticketPromedioGlobal = if (ventasConMontoGlobal.isNotEmpty()) ventasConMontoGlobal.sumOf { it.total } / ventasConMontoGlobal.size else 0.0,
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
        metasListener?.remove()
        rutasListener?.remove()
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
                asegurarMetasPeriodo(_uiState.value, forzar = true)
                delay(800)
            } catch (e: Exception) {
                Log.e("AdminVM", "Error en refresh: ${e.message}")
            } finally {
                _uiState.update { it.copy(isRefreshing = false) }
            }
        }
    }

    private fun normalizarTexto(texto: String): String {
        return java.text.Normalizer.normalize(texto, java.text.Normalizer.Form.NFD)
            .replace("\\p{InCombiningDiacriticalMarks}+".toRegex(), "")
            .lowercase()
            .trim()
    }
}

class DashboardAdminViewModelFactory(
    private val ventaRepository: VentaRepository,
    private val clienteDao: com.gruposanangel.delivery.data.ClienteDao? = null
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = DashboardAdminViewModel(ventaRepository, clienteDao) as T
}
