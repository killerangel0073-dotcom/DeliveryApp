package com.gruposanangel.delivery.ui.screens

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.VentaRepository
import com.gruposanangel.delivery.data.MovimientoInventarioDao
import com.gruposanangel.delivery.data.MovimientoInventarioEntity
import com.gruposanangel.delivery.data.OrdenTransferenciaDao
import com.gruposanangel.delivery.data.OrdenTransferenciaEntity
import com.gruposanangel.delivery.data.ProductoDao
import com.gruposanangel.delivery.data.RepositoryInventario
import com.gruposanangel.delivery.data.VentaDao
import com.gruposanangel.delivery.data.VentaDetalleEntity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.tasks.await
import java.util.*

data class ArqueoUiState(
    val isLoading: Boolean = false,
    val totalVentasSemana: Double = 0.0,
    val comision: Double = 0.0,
    val ingresoTotal: Double = 0.0,
    val ticketPromedio: Double = 0.0,
    val clientesVisitados: Int = 0,
    val stockInicial: Int = 0,
    val totalCargasSemana: Int = 0,
    val totalVentasUnidades: Int = 0,
    val totalDevoluciones: Int = 0,
    val saldoTeoricoCalculado: Int = 0,
    val valorStockInicial: Double = 0.0,
    val valorCargasSemana: Double = 0.0,
    val valorVentasSemana: Double = 0.0,
    val valorDevolucionesSemana: Double = 0.0,
    val saldoValorTeoricoCalculado: Double = 0.0,
    val productosArqueo: List<ProductoArqueo> = emptyList(),
    val error: String? = null,
    val errorAutorizacion: String? = null,
    val reporteGuardado: Boolean = false,
    val autorizadoPor: String? = null,
    val nombreVendedor: String = "",
    val fechaUltimoArqueo: Long = 0L,
    val almacenAuditado: String = ""
)

data class ProductoArqueo(
    val id: String,
    val nombre: String,
    val precio: Double,
    val stockTeorico: Int,
    val stockInicialBitacora: Int = 0,
    val cargasPorDia: List<Int> = listOf(0, 0, 0, 0, 0, 0, 0), // L, M, M, J, V, S, D
    var stockReal: String = "",
    val imagenUrl: String = "",
    val categoria: String = ""
) {
    val totalCargas: Int get() = cargasPorDia.sum()
    val stockArqueoMostrar: Int get() = stockReal.toIntOrNull() ?: stockTeorico
    val diferencia: Int get() = (stockReal.toIntOrNull() ?: stockTeorico) - stockTeorico
    val valorDiferencia: Double get() = (stockReal.toIntOrNull()?.minus(stockTeorico) ?: 0) * precio
    
    // Diferencia solicitada en Bitácora: Inicial + Cargas - Conteo Real (o Teórico)
    val difBitacora: Int get() = stockInicialBitacora + totalCargas - stockArqueoMostrar
}

data class ItemCargaArqueo(
    val productoId: String,
    val cantidad: Int,
    val timestamp: Long,
    val referenciaId: String? = null
)

class ArqueoViewModel(
    private val ventaDao: VentaDao,
    private val productoDao: ProductoDao,
    private val inventarioRepo: RepositoryInventario,
    private val usuarioRepo: RepositoryUsuario,
    private val ventaRepo: VentaRepository,
    private val vendedorId: String,
    private val ordenTransferenciaDao: OrdenTransferenciaDao? = null,
    private val movimientoInventarioDao: MovimientoInventarioDao? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(ArqueoUiState())
    val uiState: StateFlow<ArqueoUiState> = _uiState.asStateFlow()

    private val stockInicialRealMap = mutableMapOf<String, Int>()
    private var fechaUltimoArqueoTS = 0L
    private val remoteStockMap = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val remoteMovements = MutableStateFlow<List<MovimientoInventarioEntity>>(emptyList())

    init {
        inicializar()
    }

    fun inicializar() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val dbFirestore = FirebaseFirestore.getInstance()
                
                // 1. Obtener datos del Vendedor (para saber su Almacén) con fallback offline seguro
                var nombreVendedor = ""
                var almacenAuditado = ""
                
                try {
                    val userSnap = dbFirestore.collection("users").document(vendedorId).get().await()
                    if (userSnap.exists()) {
                        nombreVendedor = userSnap.getString("nombre") ?: ""
                        almacenAuditado = userSnap.getString("ultimoAlmacenNombre") ?: ""
                    }
                } catch (e: Exception) {
                    Log.w("ARQUEO", "Modo offline o error al leer usuario en Firestore: ${e.message}")
                }

                // Fallback local desde Room si userSnap falló offline o vino vacío
                if (almacenAuditado.isEmpty() || nombreVendedor.isEmpty()) {
                    val uLocal = usuarioRepo.obtenerUsuarioActual()
                    if (nombreVendedor.isEmpty()) nombreVendedor = uLocal?.nombre ?: "Vendedor"
                    if (almacenAuditado.isEmpty()) almacenAuditado = uLocal?.ultimoAlmacenNombre ?: uLocal?.ultimaRutaNombre ?: ""
                }

                _uiState.update { it.copy(nombreVendedor = nombreVendedor, almacenAuditado = almacenAuditado) }

                // 2. Obtener Checkpoint (Último Arqueo realizado por la encargada)
                buscarUltimoArqueo(almacenAuditado)
                
                val startPoint = if (fechaUltimoArqueoTS > 0) fechaUltimoArqueoTS else getInicioSemana()
                
                // 3. Sincronizar Ventas y Órdenes si hay conexión
                try {
                    ventaRepo.sincronizarVentasPeriodo(vendedorId, startPoint, System.currentTimeMillis())
                } catch (e: Exception) {
                    Log.e("ARQUEO", "Error sync ventas: ${e.message}")
                }

                try {
                    inventarioRepo.sincronizarOrdenesPeriodo(startPoint, System.currentTimeMillis())
                } catch (e: Exception) {
                    Log.e("ARQUEO", "Error sync órdenes: ${e.message}")
                }

                // 4. Descargar Stock Actual del Vendedor desde Firestore (Snapshot del sistema)
                descargarStockRemoto(almacenAuditado)

                // 5. Descargar Movimientos de ajustes remotos
                descargarMovimientosRemotos(vendedorId, startPoint)

                // 6. Iniciar observación combinada reactiva
                iniciarObservacionArqueo()
                
            } catch (e: Exception) {
                Log.e("ARQUEO", "Error en inicialización", e)
                _uiState.update { it.copy(isLoading = false, error = "Error: ${e.message}") }
            }
        }
    }

    private fun getInicioSemana(): Long {
        val cal = Calendar.getInstance(Locale.forLanguageTag("es-MX"))
        cal.firstDayOfWeek = Calendar.MONDAY
        cal.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        if (cal.timeInMillis > System.currentTimeMillis()) {
            cal.add(Calendar.DAY_OF_YEAR, -7)
        }
        return cal.timeInMillis
    }

    private suspend fun descargarStockRemoto(almacen: String) {
        if (almacen.isEmpty()) return
        try {
            val stock = inventarioRepo.obtenerStockAlmacen(almacen)
            remoteStockMap.value = stock
            Log.d("ARQUEO", "Stock remoto cargado para $almacen: ${stock.size} productos")
        } catch (e: Exception) {
            Log.e("ARQUEO", "Error cargando stock remoto", e)
        }
    }

    private suspend fun descargarMovimientosRemotos(vId: String, desde: Long) {
        try {
            val db = FirebaseFirestore.getInstance()
            val snap = db.collection("ajustes_inventario")
                .whereEqualTo("vendedorId", vId)
                .whereGreaterThanOrEqualTo("timestamp", desde)
                .get()
                .await()
            
            val movs = snap.documents.mapNotNull { d ->
                try {
                    MovimientoInventarioEntity(
                        id = d.id,
                        productoId = d.getString("productoId") ?: "",
                        nombreProducto = d.getString("nombreProducto") ?: "",
                        cantidad = d.getLong("cantidad")?.toInt() ?: 0,
                        tipo = d.getString("tipo") ?: "",
                        motivo = d.getString("motivo"),
                        vendedorId = d.getString("vendedorId") ?: "",
                        almacenNombre = d.getString("almacenNombre") ?: "",
                        clienteId = d.getString("clienteId"),
                        timestamp = d.getLong("timestamp") ?: 0L,
                        referenciaId = d.getString("referenciaId"),
                        sincronizado = true
                    )
                } catch (e: Exception) { null }
            }
            remoteMovements.value = movs
            Log.d("ARQUEO", "Movimientos remotos cargados: ${movs.size}")
        } catch (e: Exception) {
            Log.e("ARQUEO", "Error cargando movimientos remotos", e)
        }
    }

    private fun iniciarObservacionArqueo() {
        val inicioSemana = getInicioSemana()
        val startPoint = if (fechaUltimoArqueoTS > 0) fechaUltimoArqueoTS else inicioSemana

        val ordenesFlow = ordenTransferenciaDao?.obtenerOrdenesPorPeriodoFlow("Todos", startPoint, Long.MAX_VALUE)
            ?: flowOf(emptyList())
        val movsLocalesFlow = movimientoInventarioDao?.obtenerMovimientosDesdeFlow(vendedorId, startPoint)
            ?: flowOf(emptyList())

        // Consolidación reactiva de Cargas desde todas las fuentes (Órdenes de Transferencia + Movimientos Locales + Remotos)
        val cargasConsolidadasFlow = combine(ordenesFlow, movsLocalesFlow, remoteMovements) { ordenes, movsLocales, movsRemotos ->
            recopilarCargas(ordenes, movsLocales, movsRemotos, startPoint)
        }

        combine(
            productoDao.getAllProductosFlow(), // Catálogo local para nombres/precios
            ventaDao.obtenerVentasPorPeriodoFlow(vendedorId, startPoint, Long.MAX_VALUE),
            ventaDao.obtenerDetallesPorPeriodoFlow(vendedorId, startPoint, Long.MAX_VALUE),
            remoteStockMap,
            cargasConsolidadasFlow
        ) { catalogo, ventasRaw, detallesVentas, stockRemoto, listaCargas ->
            
            val ventas = ventasRaw.filter { it.estado != "CANCELADA" }
            
            // 🛡️ Auditoría de Unidades y Valor
            var totalVUnidades = 0
            var valorVSemana = 0.0
            detallesVentas.forEach { d ->
                totalVUnidades += d.cantidad
                valorVSemana += d.cantidad * d.precio
            }

            val totalCargasSemana = listaCargas.sumOf { it.cantidad }
            val totalDevoluciones = remoteMovements.value.filter { it.tipo == "ENTRADA_MALO_DEVOLUCION" }.sumOf { it.cantidad }
            
            // Valor de cargas basado en precios del catálogo
            val valorCargasSemana = listaCargas.sumOf { c ->
                val precio = catalogo.find { it.productoId == c.productoId || it.id.startsWith(c.productoId) }?.precio ?: 0.0
                precio * c.cantidad
            }

            // STOCK DEL SISTEMA
            val piezasSistema = if (stockRemoto.isNotEmpty()) {
                stockRemoto.values.sum()
            } else {
                catalogo.distinctBy { it.productoId }.sumOf { it.cantidadDisponible }
            }

            val valorSistema = catalogo.distinctBy { it.productoId }.sumOf { p ->
                val baseId = if (p.productoId.isNotBlank()) p.productoId else p.id.split("_")[0]
                val cant = stockRemoto[baseId] ?: p.cantidadDisponible
                p.precio * cant
            }

            // Obtener lista limpia de productos sin filtrar erróneamente por '_'
            val productosUnicos = catalogo
                .distinctBy { if (it.productoId.isNotBlank()) it.productoId else it.id.split("_")[0] }
                .filter { it.nombre.isNotBlank() }

            val almacen = _uiState.value.almacenAuditado

            // Mapeo detallado de Productos para Arqueo y Bitácora
            val lista = productosUnicos.map { p ->
                val baseId = if (p.productoId.isNotBlank()) p.productoId else p.id.split("_")[0]
                
                val cantRemota = stockRemoto[baseId]
                val stockLocal = catalogo.find { it.id == "${baseId}_$almacen" }?.cantidadDisponible
                    ?: catalogo.find { it.productoId == baseId }?.cantidadDisponible
                    ?: 0
                val stockTeoricoActual = cantRemota ?: stockLocal

                // Cargas de la semana para este producto desglosadas por día
                val cargasDelProducto = listaCargas.filter { it.productoId == baseId }
                val cargasDia = MutableList(7) { 0 }
                cargasDelProducto.forEach { c ->
                    val calMov = Calendar.getInstance().apply { timeInMillis = c.timestamp }
                    val index = when (calMov.get(Calendar.DAY_OF_WEEK)) {
                        Calendar.MONDAY -> 0
                        Calendar.TUESDAY -> 1
                        Calendar.WEDNESDAY -> 2
                        Calendar.THURSDAY -> 3
                        Calendar.FRIDAY -> 4
                        Calendar.SATURDAY -> 5
                        Calendar.SUNDAY -> 6
                        else -> -1
                    }
                    if (index != -1) cargasDia[index] += c.cantidad
                }

                val totalCargasProd = cargasDia.sum()
                val ventasProd = detallesVentas.filter {
                    val dId = if (it.productoId.contains("_")) it.productoId.split("_")[0] else it.productoId
                    dId == baseId
                }.sumOf { it.cantidad }

                // INICIAL: Del último arqueo registrado por la encargada, o calculado (Teórico - Cargas + Ventas)
                val inicialDesdeArqueo = stockInicialRealMap[baseId]
                val inicial = if (inicialDesdeArqueo != null) {
                    inicialDesdeArqueo
                } else {
                    maxOf(0, stockTeoricoActual - totalCargasProd + ventasProd)
                }

                val previo = _uiState.value.productosArqueo.find { it.id == baseId }?.stockReal ?: ""

                ProductoArqueo(
                    id = baseId,
                    nombre = p.nombre,
                    precio = p.precio,
                    stockTeorico = stockTeoricoActual,
                    stockInicialBitacora = inicial,
                    cargasPorDia = cargasDia,
                    stockReal = previo,
                    imagenUrl = p.imagenUrl ?: "",
                    categoria = p.categoria
                )
            }.sortedWith(compareBy({ it.categoria }, { it.nombre }))

            val stockInicialCalculado = if (stockInicialRealMap.isNotEmpty()) {
                stockInicialRealMap.values.sum()
            } else {
                lista.sumOf { it.stockInicialBitacora }
            }

            // Actualizar State
            val ventasConMonto = ventas.filter { it.total > 0.0 }
            val totalVentasCalc = ventasConMonto.sumOf { it.total }
            _uiState.update { current -> 
                current.copy(
                    isLoading = false,
                    totalVentasSemana = totalVentasCalc,
                    comision = totalVentasCalc * 0.03,
                    ingresoTotal = 1800.0 + (totalVentasCalc * 0.03),
                    ticketPromedio = if (ventasConMonto.isNotEmpty()) totalVentasCalc / ventasConMonto.size else 0.0,
                    clientesVisitados = ventas.map { it.clienteId }.distinct().size,
                    stockInicial = stockInicialCalculado,
                    totalCargasSemana = totalCargasSemana,
                    totalVentasUnidades = totalVUnidades,
                    totalDevoluciones = totalDevoluciones,
                    saldoTeoricoCalculado = piezasSistema,
                    valorStockInicial = lista.sumOf { it.stockInicialBitacora * it.precio },
                    valorCargasSemana = valorCargasSemana,
                    valorVentasSemana = valorVSemana,
                    valorDevolucionesSemana = remoteMovements.value.filter { it.tipo == "ENTRADA_MALO_DEVOLUCION" }
                        .sumOf { m -> (catalogo.find { it.productoId == m.productoId }?.precio ?: 0.0) * m.cantidad },
                    saldoValorTeoricoCalculado = valorSistema,
                    productosArqueo = lista
                )
            }
        }.launchIn(viewModelScope)
    }

    private suspend fun recopilarCargas(
        ordenes: List<OrdenTransferenciaEntity>,
        movsLocales: List<MovimientoInventarioEntity>,
        movsRemotos: List<MovimientoInventarioEntity>,
        startPoint: Long
    ): List<ItemCargaArqueo> {
        val resultado = mutableListOf<ItemCargaArqueo>()
        val idsProcesados = mutableSetOf<String>()
        val almacen = _uiState.value.almacenAuditado

        // 1. Cargas desde Órdenes de Transferencia (Aceptadas o Completadas)
        val ordenesVendedor = ordenes.filter { o ->
            val esParaVendedor = o.destino == vendedorId ||
                               (almacen.isNotEmpty() && (o.destino == almacen || o.destino.contains(almacen, ignoreCase = true)))
            val estaAceptada = o.estado.equals("ACEPTADA", ignoreCase = true) ||
                               o.estado.equals("COMPLETADA", ignoreCase = true)
            esParaVendedor && estaAceptada && o.timestamp >= startPoint
        }

        for (orden in ordenesVendedor) {
            val detalles = ordenTransferenciaDao?.obtenerDetallesPorOrden(orden.id) ?: emptyList()
            idsProcesados.add(orden.id)
            for (d in detalles) {
                val key = "${orden.id}_${d.productoId}"
                idsProcesados.add(key)
                val cleanId = if (d.productoId.contains("_")) d.productoId.split("_")[0] else d.productoId
                resultado.add(ItemCargaArqueo(
                    productoId = cleanId,
                    cantidad = d.cantidad,
                    timestamp = orden.timestamp,
                    referenciaId = orden.id
                ))
            }
        }

        // 2. Cargas desde Movimientos Locales (CARGA_INVENTARIO)
        for (m in movsLocales) {
            if (m.tipo == "CARGA_INVENTARIO" && m.timestamp >= startPoint) {
                val ref = m.referenciaId ?: m.id
                if (!idsProcesados.contains(ref) && !idsProcesados.contains(m.id)) {
                    idsProcesados.add(m.id)
                    val cleanId = if (m.productoId.contains("_")) m.productoId.split("_")[0] else m.productoId
                    resultado.add(ItemCargaArqueo(
                        productoId = cleanId,
                        cantidad = m.cantidad,
                        timestamp = m.timestamp,
                        referenciaId = ref
                    ))
                }
            }
        }

        // 3. Cargas desde Movimientos Remotos
        for (m in movsRemotos) {
            if (m.tipo == "CARGA_INVENTARIO" && m.timestamp >= startPoint) {
                val ref = m.referenciaId ?: m.id
                if (!idsProcesados.contains(ref) && !idsProcesados.contains(m.id)) {
                    idsProcesados.add(m.id)
                    val cleanId = if (m.productoId.contains("_")) m.productoId.split("_")[0] else m.productoId
                    resultado.add(ItemCargaArqueo(
                        productoId = cleanId,
                        cantidad = m.cantidad,
                        timestamp = m.timestamp,
                        referenciaId = ref
                    ))
                }
            }
        }

        return resultado
    }

    private suspend fun buscarUltimoArqueo(almacen: String) {
        try {
            val dbFirestore = FirebaseFirestore.getInstance()
            var docs = emptyList<com.google.firebase.firestore.DocumentSnapshot>()

            // 1. Buscar por vendedorId sin orderBy (evita error de índice compuesto FAILED_PRECONDITION)
            try {
                val q1 = dbFirestore.collection("reportes_arqueo")
                    .whereEqualTo("vendedorId", vendedorId)
                    .get()
                    .await()
                docs = q1.documents
            } catch (e: Exception) {
                Log.w("ARQUEO", "Error buscando reportes por vendedorId: ${e.message}")
            }

            // 2. Si no hay reportes por vendedorId, buscar por el nombre del almacén
            if (docs.isEmpty() && almacen.isNotEmpty()) {
                try {
                    val q2 = dbFirestore.collection("reportes_arqueo")
                        .whereEqualTo("almacen", almacen)
                        .get()
                        .await()
                    docs = q2.documents
                } catch (e: Exception) {
                    Log.w("ARQUEO", "Error buscando reportes por almacén: ${e.message}")
                }
            }

            // 3. Ordenar en memoria por fecha más reciente
            val docMasReciente = docs.maxByOrNull { d ->
                val f = d.get("fecha")
                when (f) {
                    is com.google.firebase.Timestamp -> f.toDate().time
                    is Date -> f.time
                    is Number -> f.toLong()
                    else -> 0L
                }
            }

            if (docMasReciente != null) {
                val f = docMasReciente.get("fecha")
                fechaUltimoArqueoTS = when (f) {
                    is com.google.firebase.Timestamp -> f.toDate().time
                    is Date -> f.time
                    is Number -> f.toLong()
                    else -> 0L
                }

                val detalle = docMasReciente.get("detalle") as? List<Map<String, Any>>
                stockInicialRealMap.clear()
                detalle?.forEach { item ->
                    val id = item["id"] as? String
                    val real = (item["r"] as? Number)?.toInt()
                        ?: (item["cantidadFisica"] as? Number)?.toInt()
                        ?: (item["t"] as? Number)?.toInt()
                        ?: 0
                    if (id != null) {
                        val cleanId = if (id.contains("_")) id.split("_")[0] else id
                        stockInicialRealMap[cleanId] = real
                    }
                }
                Log.d("ARQUEO", "Último arqueo cargado: fecha=$fechaUltimoArqueoTS, items=${stockInicialRealMap.size}")
            } else {
                Log.d("ARQUEO", "No se encontró reporte de arqueo previo en Firestore.")
            }

            _uiState.update { it.copy(fechaUltimoArqueo = fechaUltimoArqueoTS) }
        } catch (e: Exception) {
            Log.e("ARQUEO", "Error buscando último arqueo: ${e.message}", e)
        }
    }

    fun refrescarDatos() {
        inicializar()
    }

    fun actualizarStockReal(productoId: String, valor: String) {
        _uiState.update { state -> state.copy(productosArqueo = state.productosArqueo.map { if (it.id == productoId) it.copy(stockReal = valor) else it }) }
    }

    fun autorizarCierre(pass: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorAutorizacion = null) }
            try {
                val db = FirebaseFirestore.getInstance()
                val userQuery = db.collection("users")
                    .whereEqualTo("contraseña", pass.trim())
                    .whereEqualTo("activo", true)
                    .get()
                    .await()
                
                if (userQuery.isEmpty) {
                    _uiState.update { it.copy(isLoading = false, errorAutorizacion = "Contraseña incorrecta o usuario inactivo") }
                    return@launch
                }

                val autorizador = userQuery.documents.first().getString("nombre") ?: "Administrador"
                val arqueoId = "AUDIT_ARQUEO_${java.util.UUID.randomUUID()}"
                val ts = System.currentTimeMillis()

                // 1. GENERAR AJUSTES DE INVENTARIO (Delegar a Cloud Function)
                val batch = db.batch()
                val almacen = _uiState.value.almacenAuditado
                
                _uiState.value.productosArqueo.forEach { p ->
                    val fisico = p.stockReal.toIntOrNull() ?: p.stockTeorico
                    val teorico = p.stockTeorico
                    val diferencial = fisico - teorico

                    val tipoAjuste = when {
                        diferencial > 0 -> "AJUSTE_ARQUEO_SOBRANTE"
                        diferencial < 0 -> "AJUSTE_ARQUEO_FALTANTE"
                        else -> "AJUSTE_ARQUEO_OK"
                    }
                    
                    val movId = java.util.UUID.randomUUID().toString()
                    
                    val dataMov = mapOf(
                        "productoId" to p.id,
                        "nombreProducto" to p.nombre,
                        "cantidad" to Math.abs(diferencial),
                        "cantidadFisica" to fisico, // 🛡️ Verdad absoluta enviada al servidor
                        "cantidadTeorica" to teorico,
                        "tipo" to tipoAjuste,
                        "vendedorId" to vendedorId,
                        "almacenNombre" to almacen,
                        "timestamp" to ts,
                        "referenciaId" to arqueoId,
                        "metodoAuditoria" to "ARQUEO_SUPERVISOR"
                    )
                    batch.set(db.collection("ajustes_inventario").document(movId), dataMov)
                    
                    // Actualizar Room localmente para reflejar el cambio inmediato en la UI del supervisor
                    productoDao.updateCantidadDisponible("${p.id}_$almacen", fisico)
                }

                // 2. GUARDAR REPORTE EN FIREBASE
                val arqueoData = mapOf(
                    "vendedorId" to vendedorId,
                    "vendedorNombre" to _uiState.value.nombreVendedor,
                    "almacen" to almacen,
                    "fecha" to com.google.firebase.firestore.FieldValue.serverTimestamp(),
                    "referenciaId" to arqueoId,
                    "autorizadoPor" to autorizador,
                    "piezasTeoricas" to _uiState.value.saldoTeoricoCalculado,
                    "piezasReales" to _uiState.value.productosArqueo.sumOf { it.stockReal.toIntOrNull() ?: it.stockTeorico },
                    "valorStockInicial" to _uiState.value.valorStockInicial,
                    "valorCargasSemana" to _uiState.value.valorCargasSemana,
                    "valorVentasSemana" to _uiState.value.valorVentasSemana,
                    "valorTeoricoFinal" to _uiState.value.saldoValorTeoricoCalculado,
                    "valorRealContado" to _uiState.value.productosArqueo.sumOf { (it.stockReal.toIntOrNull() ?: it.stockTeorico) * it.precio },
                    "diferenciaMonetaria" to _uiState.value.productosArqueo.sumOf { it.valorDiferencia },
                    "detalle" to _uiState.value.productosArqueo.map { 
                        mapOf(
                            "id" to it.id, "nombre" to it.nombre, "t" to it.stockTeorico, 
                            "r" to (it.stockReal.toIntOrNull() ?: it.stockTeorico), "p" to it.precio, "d" to it.valorDiferencia
                        ) 
                    }
                )

                batch.set(db.collection("reportes_arqueo").document(), arqueoData)
                batch.commit().await()
                
                _uiState.update { it.copy(isLoading = false, reporteGuardado = true, autorizadoPor = autorizador) }
                
            } catch (e: Exception) { 
                Log.e("ARQUEO", "Error en autorizarCierre", e)
                _uiState.update { it.copy(isLoading = false, errorAutorizacion = "Error: ${e.message}") } 
            }
        }
    }
}

class ArqueoViewModelFactory(
    private val vDao: VentaDao, 
    private val pDao: ProductoDao,
    private val iRepo: RepositoryInventario, 
    private val uRepo: RepositoryUsuario,
    private val vRepo: VentaRepository,
    private val vId: String,
    private val otDao: OrdenTransferenciaDao? = null,
    private val movDao: MovimientoInventarioDao? = null
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = 
        ArqueoViewModel(vDao, pDao, iRepo, uRepo, vRepo, vId, otDao, movDao) as T
}
