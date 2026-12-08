@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.gruposanangel.delivery.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Environment
import android.text.TextPaint
import android.util.Log
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.VentaRepository
import com.gruposanangel.delivery.data.RepositoryInventario
import com.gruposanangel.delivery.data.RepositoryGasto
import com.gruposanangel.delivery.data.VentaEntity
import com.gruposanangel.delivery.data.VentaDetalleEntity
import com.gruposanangel.delivery.utilidades.ReporteAnaliticasPdf
import com.gruposanangel.delivery.ui.theme.*
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.tasks.await
import java.io.File
import java.io.FileOutputStream
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.isSystemInDarkTheme

data class DiaReporte(
    val nombre: String,
    val fecha: Long,
    val totalVenta: Double,
    val totalPiezas: Int,
    val clientesAtendidos: Int,
    val totalGastos: Double = 0.0,
    val ventas: List<VentaEntity> = emptyList(),
    val metaDia: Double = 0.0
)

data class ReporteSemanalUiState(
    val isLoading: Boolean = false,
    val error: String? = null,
    val totalVentaBrutaSemana: Double = 0.0,
    val totalGastosSemana: Double = 0.0,
    val totalSemanaNeta: Double = 0.0,
    val totalPiezasSemana: Int = 0,
    val dias: List<DiaReporte> = emptyList(),
    val todosLosGastosSemana: List<Gasto> = emptyList(),
    val nombreVendedor: String = "",
    val rutaNombre: String = "",
    val metaSemanal: Double = 0.0,
    val esMetaInteligente: Boolean = false,
    val fechaInicioSemana: Long = 0L,

    // 🔥 FILTROS DE PERFIL
    val perfilesDisponibles: List<com.gruposanangel.delivery.data.PerfilVenta> = emptyList(),
    val perfilSeleccionado: com.gruposanangel.delivery.data.PerfilVenta? = null
)

private data class IdentidadVendedorReporte(
    val uid: String,
    val nombre: String,
    val rutaId: String,
    val rutaNombre: String,
    val almacenId: String,
    val almacenNombre: String,
    val almacenesExtra: List<String> = emptyList()
)

class ReporteSemanalViewModel(
    private val ventaRepository: VentaRepository,
    private val usuarioRepository: RepositoryUsuario,
    private val inventarioRepository: RepositoryInventario,
    private val gastoRepository: RepositoryGasto,
    private val userId: String
) : ViewModel() {

    private val _uiState = MutableStateFlow(ReporteSemanalUiState(isLoading = true))
    val uiState: StateFlow<ReporteSemanalUiState> = _uiState.asStateFlow()

    private val _fechaFiltro = MutableStateFlow<Long?>(null)
    private val _perfilFiltro = MutableStateFlow<com.gruposanangel.delivery.data.PerfilVenta?>(null)
    private val _metaResuelta = MutableStateFlow(MetaInteligenteResueltaPdf())
    private val db = FirebaseFirestore.getInstance()
    private var metaJob: Job? = null
    private var identidadCache: IdentidadVendedorReporte? = null

    private fun extraerIdFirestore(raw: Any?): String {
        return when (raw) {
            is com.google.firebase.firestore.DocumentReference -> raw.id.trim()
            is String -> raw.trim()
            else -> ""
        }
    }

    private suspend fun resolverIdentidadVendedor(): IdentidadVendedorReporte {
        identidadCache?.let { return it }

        val uidActual = usuarioRepository.getUidActual()
        val esUsuarioActual = userId.isBlank() || (uidActual != null && userId == uidActual)

        // Solo usar Room como fuente primaria si estamos viendo al usuario logueado en este dispositivo.
        // Si un Supervisor/Admin abre las estadísticas de OTRO vendedor, NUNCA hacer fallback al usuario actual.
        val usuarioLocal = if (userId.isNotBlank()) usuarioRepository.obtenerUsuarioLocal(userId) else null
        if (esUsuarioActual) {
            val uPropio = usuarioLocal ?: usuarioRepository.obtenerUsuarioActual()
            if (uPropio != null) {
                val extras = uPropio.almacenesConfig
                    ?.split(",")
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    ?: emptyList()
                val res = IdentidadVendedorReporte(
                    uid = uPropio.uid,
                    nombre = uPropio.nombre,
                    rutaId = uPropio.ultimaRutaId.orEmpty(),
                    rutaNombre = uPropio.ultimaRutaNombre.orEmpty(),
                    almacenId = uPropio.ultimoAlmacenId.orEmpty(),
                    almacenNombre = uPropio.ultimoAlmacenNombre.orEmpty(),
                    almacenesExtra = extras
                )
                identidadCache = res
                return res
            }
        }

        // Resolver desde Firestore para el vendedor específico (userId) sin tocar usuarioDao local
        val resuelto = withContext(Dispatchers.IO) {
            var nombre = usuarioLocal?.nombre ?: "Vendedor"
            var rutaId = usuarioLocal?.ultimaRutaId.orEmpty()
            var rutaNombre = usuarioLocal?.ultimaRutaNombre.orEmpty()
            var almId = usuarioLocal?.ultimoAlmacenId.orEmpty()
            var almNombre = usuarioLocal?.ultimoAlmacenNombre.orEmpty()
            val extras = mutableListOf<String>()

            if (userId.isNotBlank()) {
                try {
                    val userDoc = db.collection("users").document(userId).get().await()
                    if (userDoc.exists()) {
                        userDoc.getString("nombre")?.takeIf { it.isNotBlank() }?.let { nombre = it }
                        userDoc.getString("ultimoAlmacenNombre")?.takeIf { it.isNotBlank() }?.let { almNombre = it }
                        @Suppress("UNCHECKED_CAST")
                        (userDoc.get("almacenesAdicionales") as? List<*>)?.forEach { item ->
                            val s = item?.toString()?.trim().orEmpty()
                            if (s.isNotEmpty()) extras.add(s)
                        }

                        var rutaRef: com.google.firebase.firestore.DocumentReference? = when (val raw = userDoc.get("rutaAsignada")) {
                            is com.google.firebase.firestore.DocumentReference -> raw
                            is String -> raw.trim().takeIf { it.isNotEmpty() }?.let { db.collection("rutas").document(it) }
                            else -> null
                        }

                        // Respetar cobertura activa si está vigente
                        @Suppress("UNCHECKED_CAST")
                        val cobertura = userDoc.get("coberturaActiva") as? Map<String, Any>
                        val expiracion = (cobertura?.get("expiracion") as? Timestamp)?.toDate()?.time ?: 0L
                        if (cobertura != null && System.currentTimeMillis() < expiracion) {
                            when (val cobRuta = cobertura["rutaId"]) {
                                is com.google.firebase.firestore.DocumentReference -> rutaRef = cobRuta
                                is String -> cobRuta.trim().takeIf { it.isNotEmpty() }?.let {
                                    rutaRef = db.collection("rutas").document(it)
                                }
                            }
                            @Suppress("UNCHECKED_CAST")
                            (cobertura["almacenes"] as? List<*>)?.forEach { item ->
                                val s = item?.toString()?.trim().orEmpty()
                                if (s.isNotEmpty()) extras.add(s)
                            }
                        }

                        var rutaSnap = try { rutaRef?.get()?.await() } catch (_: Exception) { null }

                        // Fallback: buscar en colección rutas si este vendedor está asignado en rutas/{doc}.vendedorAsignado
                        if (rutaSnap == null || !rutaSnap.exists()) {
                            val rutasSnap = try { db.collection("rutas").get().await() } catch (_: Exception) { null }
                            rutaSnap = rutasSnap?.documents?.firstOrNull { doc ->
                                extraerIdFirestore(doc.get("vendedorAsignado")) == userId
                            }
                        }

                        if (rutaSnap != null && rutaSnap.exists()) {
                            rutaId = rutaSnap.id
                            rutaNombre = rutaSnap.getString("nombre")?.takeIf { it.isNotBlank() } ?: rutaSnap.id

                            when (val almacenRaw = rutaSnap.get("almacenAsignado")) {
                                is com.google.firebase.firestore.DocumentReference -> {
                                    almId = almacenRaw.id
                                    val almSnap = try { almacenRaw.get().await() } catch (_: Exception) { null }
                                    almNombre = almSnap?.getString("nombre")?.takeIf { it.isNotBlank() } ?: almacenRaw.id
                                }
                                is String -> {
                                    if (almacenRaw.isNotBlank()) {
                                        almId = almacenRaw
                                        almNombre = rutaSnap.getString("almacenNombre")?.takeIf { it.isNotBlank() } ?: almacenRaw
                                    }
                                }
                                else -> {
                                    rutaSnap.getString("almacenNombre")?.takeIf { it.isNotBlank() }?.let {
                                        almId = it
                                        almNombre = it
                                    }
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.e("ReporteVM", "Error resolviendo identidad remota para $userId: ${e.message}")
                }
            }

            IdentidadVendedorReporte(
                uid = userId,
                nombre = nombre,
                rutaId = rutaId,
                rutaNombre = rutaNombre,
                almacenId = almId,
                almacenNombre = almNombre,
                almacenesExtra = extras.distinct()
            )
        }

        identidadCache = resuelto
        return resuelto
    }

    private fun perteneceAlVendedor(
        identidad: IdentidadVendedorReporte,
        vVendedorId: String,
        vAlmId: String,
        vRutaId: String,
        vRutaNombre: String
    ): Boolean {
        val targetUid = identidad.uid.trim()
        val vendClean = vVendedorId.trim()
        // 1. Cualquier venta registrada directamente por este vendedor siempre le pertenece
        if (targetUid.isNotEmpty() && vendClean == targetUid) return true

        val almacenesObjetivo = buildSet {
            identidad.almacenId.trim().lowercase().takeIf { it.isNotEmpty() }?.let { add(it) }
            identidad.almacenNombre.trim().lowercase().takeIf { it.isNotEmpty() }?.let { add(it) }
            identidad.almacenesExtra.forEach { it.trim().lowercase().takeIf { s -> s.isNotEmpty() }?.let { s -> add(s) } }
        }
        val almClean = vAlmId.trim().lowercase()
        // 2. Ventas realizadas desde la unidad/almacén asignado a este vendedor (ej. relevo/suplente en su camioneta)
        if (almClean.isNotEmpty() && almClean in almacenesObjetivo) return true

        // 3. Ventas legadas sin almacenId explícito pero etiquetadas con la ruta de este vendedor
        if (almClean.isEmpty()) {
            val rutasObjetivo = buildSet {
                identidad.rutaId.trim().lowercase().takeIf { it.isNotEmpty() }?.let { add(it) }
                identidad.rutaNombre.trim().lowercase().takeIf { it.isNotEmpty() }?.let { add(it) }
            }
            val rIdClean = vRutaId.trim().lowercase()
            val rNomClean = vRutaNombre.trim().lowercase()
            if ((rIdClean.isNotEmpty() && rIdClean in rutasObjetivo) ||
                (rNomClean.isNotEmpty() && rNomClean in rutasObjetivo)
            ) {
                return true
            }
        }
        return false
    }

    private fun lanzarCargaMetaInteligenteSemana(
        inicioMs: Long,
        identidad: IdentidadVendedorReporte,
        perfilActivo: com.gruposanangel.delivery.data.PerfilVenta?
    ) {
        metaJob?.cancel()
        _metaResuelta.value = MetaInteligenteResueltaPdf()
        metaJob = viewModelScope.launch(Dispatchers.IO) {
            val resuelta = resolverMetaInteligenteSemanaYDia(
                fechaMs = inicioMs,
                userId = identidad.uid,
                rutasPropias = listOf(identidad.rutaId, identidad.rutaNombre),
                almacenesPropios = listOf(identidad.almacenId, identidad.almacenNombre) + identidad.almacenesExtra,
                nombreVendedor = identidad.nombre,
                perfilId = perfilActivo?.id,
                perfilNombre = perfilActivo?.nombre,
                forzarFresco = true
            )
            _metaResuelta.value = resuelta
        }
    }

    init {
        // 🚀 LÓGICA LOCAL-FIRST: Resuelve la identidad REAL del vendedor consultado + Sync en segundo plano
        combine(_fechaFiltro.filterNotNull(), _perfilFiltro) { fecha, perfil ->
            fecha to perfil
        }.flatMapLatest { (inicioMs, perfilActivo) ->
            val finMs = inicioMs + (7L * 24 * 60 * 60 * 1000) - 1
            _uiState.update { it.copy(error = null, fechaInicioSemana = inicioMs) }

            // 1. Resolver identidad operativa del vendedor consultado (NUNCA mezclar con el Supervisor logueado)
            val identidad = resolverIdentidadVendedor()
            _uiState.update {
                it.copy(
                    nombreVendedor = identidad.nombre,
                    rutaNombre = identidad.rutaNombre
                )
            }
            // Cargar Meta Inteligente exacta (semanal y por día) de la semana seleccionada
            lanzarCargaMetaInteligenteSemana(inicioMs, identidad, perfilActivo)

            // 2. Lanzar sincronización en segundo plano para la semana de este vendedor
            lanzarSincronizacionFondoSemana(inicioMs, finMs, identidad)

            // 3. Filtrar ventas locales con precisión exacta (sin caer en coincidencias de cadenas vacías en SQL)
            combine(
                ventaRepository.obtenerVentasPorPeriodoFlow("", inicioMs, finMs),
                gastoRepository.obtenerGastosPorPeriodoFlow(userId, inicioMs, finMs),
                inventarioRepository.obtenerProductosLocal(),
                _metaResuelta
            ) { todasVentasSemana, gastos, catalog, metaRes ->
                val ventasVendedor = todasVentasSemana.filter { v ->
                    perteneceAlVendedor(
                        identidad = identidad,
                        vVendedorId = v.vendedorId,
                        vAlmId = v.almacenId.orEmpty(),
                        vRutaId = v.rutaId.orEmpty(),
                        vRutaNombre = v.rutaNombre.orEmpty()
                    )
                }
                val catalogMap = catalog.associate { it.productoId to (it.marca to it.categoria) }
                procesarDatosFinal(inicioMs, ventasVendedor, gastos, perfilActivo, catalogMap, metaRes)
            }
        }.onEach { nuevoEstado ->
            _uiState.update { nuevoEstado.copy(isLoading = false) }
            
            // 🔥 Deep Sync de detalles (Productos) para la semana actual si faltan
            if (!nuevoEstado.isLoading) {
                viewModelScope.launch {
                    val firestore = FirebaseFirestore.getInstance()
                    nuevoEstado.dias.flatMap { it.ventas }.forEach { v ->
                        val localDetalles = ventaRepository.obtenerDetallesDeVenta(v.id)
                        if (localDetalles.isEmpty()) {
                            try {
                                var pSnap = firestore.collection("ventas").document(v.id).collection("productos").get().await()
                                if (pSnap.isEmpty) pSnap = firestore.collection("ventas").document(v.id).collection("detalles").get().await()
                                
                                val detEntities = pSnap.documents.map { p ->
                                    VentaDetalleEntity(
                                        ventaId = v.id,
                                        productoId = p.id.split("_")[0],
                                        nombre = p.getString("nombre") ?: "Producto",
                                        precio = (p.get("precio") as? Number)?.toDouble() ?: 0.0,
                                        cantidad = (p.getLong("cantidad") ?: 0L).toInt(),
                                        marca = p.getString("marca") ?: "Delisa",
                                        categoria = p.getString("categoria") ?: "General"
                                    )
                                }
                                ventaRepository.insertarDetalles(detEntities)
                            } catch (_: Exception) { }
                        }
                    }
                }
            }
        }.launchIn(viewModelScope)

        cambiarSemana(System.currentTimeMillis())
    }

    private var syncFondoJob: Job? = null

    private fun lanzarSincronizacionFondoSemana(
        inicioMs: Long,
        finMs: Long,
        identidad: IdentidadVendedorReporte
    ) {
        syncFondoJob?.cancel()
        syncFondoJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val dbFs = FirebaseFirestore.getInstance()

                // 1. Sincronizar gastos de la semana para este vendedor
                try {
                    gastoRepository.descargarGastosPeriodo(userId, inicioMs, finMs)
                } catch (e: Exception) {
                    Log.d("ReporteVM", "Sync gastos omitido: ${e.message}")
                }

                // 2. Descarga de ventas de la semana en la nube para actualizar Room conservando los metadatos REALES
                val qVentas = dbFs.collection("ventas")
                    .whereGreaterThanOrEqualTo("fecha", Timestamp(Date(inicioMs)))
                    .whereLessThanOrEqualTo("fecha", Timestamp(Date(finMs)))
                    .get().await()

                if (qVentas.isEmpty) return@launch

                val entities = qVentas.documents.mapNotNull { doc ->
                    val vAlmId = extraerIdFirestore(doc.get("almacenId"))
                        .ifBlank { extraerIdFirestore(doc.get("almacenVendedorId")) }
                    val vRutaId = extraerIdFirestore(doc.get("rutaId"))
                    val vRutaNombre = doc.getString("rutaNombre")?.trim().orEmpty()
                    val vClienteId = extraerIdFirestore(doc.get("clienteId"))
                    val vVendedorId = extraerIdFirestore(doc.get("vendedorId"))
                        .ifBlank { extraerIdFirestore(doc.get("vendedorRef")) }

                    val corresponde = perteneceAlVendedor(
                        identidad = identidad,
                        vVendedorId = vVendedorId,
                        vAlmId = vAlmId,
                        vRutaId = vRutaId,
                        vRutaNombre = vRutaNombre
                    )

                    if (corresponde) {
                        VentaEntity(
                            id = doc.id,
                            clienteId = vClienteId,
                            clienteNombre = doc.getString("clienteNombre") ?: "Cliente",
                            total = (doc.get("total") as? Number)?.toDouble() ?: 0.0,
                            metodoPago = doc.getString("metodoPago") ?: "Efectivo",
                            vendedorId = vVendedorId,
                            vendedorNombre = doc.getString("vendedorNombre"),
                            almacenId = vAlmId.ifBlank { identidad.almacenNombre.ifBlank { identidad.almacenId } },
                            rutaId = vRutaId.ifBlank { identidad.rutaId.ifBlank { identidad.rutaNombre } },
                            rutaNombre = vRutaNombre.ifBlank { vRutaId.ifBlank { identidad.rutaNombre } },
                            fecha = doc.getTimestamp("fecha")?.toDate()?.time ?: 0L,
                            horaDispositivo = doc.getLong("horaDispositivo") ?: 0L,
                            horaVerificada = doc.getLong("horaVerificada") ?: 0L,
                            alertaTiempo = doc.getBoolean("alertaTiempo") ?: false,
                            estado = doc.getString("estado") ?: "pagada",
                            motivoVisita = doc.getString("motivoVisita"),
                            sincronizado = true
                        )
                    } else null
                }

                if (entities.isNotEmpty()) {
                    ventaRepository.insertarVentas(entities)
                }
            } catch (e: Exception) {
                Log.d("ReporteVM", "Sync de fondo completada o sin red: ${e.message}")
            }
        }
    }

    private suspend fun procesarDatosFinal(
        fechaLunes: Long,
        todasLasVentas: List<VentaEntity>,
        todosLosGastosLocal: List<com.gruposanangel.delivery.data.GastoEntity>,
        perfilActivo: com.gruposanangel.delivery.data.PerfilVenta?,
        catalogMap: Map<String, Pair<String, String>>,
        metaResuelta: MetaInteligenteResueltaPdf
    ): ReporteSemanalUiState {
        val nombresDias = listOf("Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado", "Domingo")
        val diasReporte = mutableListOf<DiaReporte>()
        var totalSemanaBruta = 0.0
        var totalGastosSemana = 0.0
        var totalPiezasSemana = 0

        val cal = Calendar.getInstance().apply { timeInMillis = fechaLunes }
        val gastosMapeados = todosLosGastosLocal.map { Gasto(it.id, it.monto, it.categoria, it.descripcion, it.fecha, it.vendedorId, it.rutaNombre) }

        for (i in 0..6) {
            val inicioDia = cal.timeInMillis
            cal.add(Calendar.DAY_OF_MONTH, 1)
            val finDia = cal.timeInMillis - 1

            val ventasDiaRaw = todasLasVentas.filter { it.fecha in inicioDia..finDia && it.estado != "CANCELADA" }
            var totalDiaFiltrado = 0.0
            var totalPiezasDiaFiltrado = 0
            val ventasDiaFiltradas = mutableListOf<VentaEntity>()

            for (v in ventasDiaRaw) {
                val detalles = ventaRepository.obtenerDetallesDeVenta(v.id)
                val detallesFiltrados = detalles.filter { d ->
                    if (perfilActivo == null || perfilActivo.id == "ALL") true
                    else {
                        val info = catalogMap[d.productoId]
                        val realM = if (d.marca == "Delisa" && d.categoria == "General") (info?.first ?: d.marca) else d.marca
                        val realC = if (d.marca == "Delisa" && d.categoria == "General") (info?.second ?: d.categoria) else d.categoria
                        perfilActivo.filtros.any { f ->
                            val mMatch = realM.trim().equals(f.marca.trim(), ignoreCase = true)
                            val cMatch = if (f.categorias.isNotEmpty()) f.categorias.any { it.trim().equals(realC.trim(), ignoreCase = true) } else true
                            mMatch && cMatch
                        }
                    }
                }

                if (detallesFiltrados.isNotEmpty() || (perfilActivo?.id == "ALL" || perfilActivo == null)) {
                    val montoTicket = if (perfilActivo == null || perfilActivo.id == "ALL") v.total else detallesFiltrados.sumOf { it.precio * it.cantidad }
                    val piezasTicket = detallesFiltrados.sumOf { it.cantidad }
                    totalDiaFiltrado += montoTicket
                    totalPiezasDiaFiltrado += piezasTicket
                    ventasDiaFiltradas.add(v)
                }
            }

            val gastosDia = gastosMapeados.filter { it.fecha in inicioDia..finDia }
            val ventasConMontoDia = ventasDiaFiltradas.filter { it.total > 0.0 }
            val (_, diaIso, diaCorto) = calcularFechasIsoMxPdf(inicioDia)
            val metaDiaValor = metaResuelta.metaPorDiaIso[diaIso]
                ?: metaResuelta.metaPorDiaCorto[diaCorto]
                ?: 0.0
            diasReporte.add(
                DiaReporte(
                    nombre = nombresDias[i],
                    fecha = inicioDia,
                    totalVenta = totalDiaFiltrado,
                    totalPiezas = totalPiezasDiaFiltrado,
                    clientesAtendidos = ventasConMontoDia.map { it.clienteId }.distinct().size,
                    totalGastos = gastosDia.sumOf { it.monto },
                    ventas = ventasDiaFiltradas,
                    metaDia = metaDiaValor
                )
            )
            totalSemanaBruta += totalDiaFiltrado
            totalGastosSemana += gastosDia.sumOf { it.monto }
            totalPiezasSemana += totalPiezasDiaFiltrado
        }

        val current = _uiState.value
        return current.copy(
            isLoading = false,
            totalVentaBrutaSemana = totalSemanaBruta,
            totalGastosSemana = totalGastosSemana,
            totalSemanaNeta = totalSemanaBruta - totalGastosSemana,
            totalPiezasSemana = totalPiezasSemana,
            dias = diasReporte,
            todosLosGastosSemana = gastosMapeados,
            fechaInicioSemana = fechaLunes,
            metaSemanal = metaResuelta.metaSemanal,
            esMetaInteligente = metaResuelta.esMetaInteligente
        )
    }

    fun seleccionarPerfil(perfil: com.gruposanangel.delivery.data.PerfilVenta) {
        _perfilFiltro.value = perfil
    }

    fun reintentar() {
        val inicio = _fechaFiltro.value
        if (inicio != null) {
            _fechaFiltro.value = null
            _fechaFiltro.value = inicio
        }
    }

    fun cambiarSemana(nuevaFecha: Long) {
        viewModelScope.launch {
            val calLocal = Calendar.getInstance().apply {
                timeInMillis = nuevaFecha
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            while (calLocal.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) {
                calLocal.add(Calendar.DAY_OF_MONTH, -1)
            }
            _fechaFiltro.value = calLocal.timeInMillis
        }
    }

    override fun onCleared() {
        super.onCleared()
        metaJob?.cancel()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PantallaReporteSemanal(
    navController: NavController,
    ventaRepository: VentaRepository,
    usuarioRepository: RepositoryUsuario,
    inventarioRepository: RepositoryInventario,
    gastoRepository: RepositoryGasto,
    userId: String
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val viewModel: ReporteSemanalViewModel = viewModel(
        key = "reporte_semanal_$userId",
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                ReporteSemanalViewModel(ventaRepository, usuarioRepository, inventarioRepository, gastoRepository, userId) as T
        }
    )
    val uiState by viewModel.uiState.collectAsState()
    val formatoMoneda = NumberFormat.getCurrencyInstance(Locale("es", "MX"))
    val dfRange = remember { SimpleDateFormat("dd MMM", Locale("es", "MX")) }
    val rangoFechas = remember(uiState.fechaInicioSemana) {
        val calEnd = Calendar.getInstance().apply { timeInMillis = uiState.fechaInicioSemana; add(Calendar.DAY_OF_YEAR, 6) }
        "${dfRange.format(Date(uiState.fechaInicioSemana))} - ${dfRange.format(calEnd.time)}".uppercase()
    }

    var showDatePicker by remember { mutableStateOf(false) }
    var generandoPdfDiaFecha by remember { mutableStateOf<Long?>(null) }
    var generandoPdfSemanal by remember { mutableStateOf(false) }

    com.gruposanangel.delivery.ui.components.DelisaDateRangePickerSheet(
        show = showDatePicker,
        onDismissRequest = { showDatePicker = false },
        initialStartDateMillis = uiState.fechaInicioSemana,
        initialEndDateMillis = uiState.fechaInicioSemana + (6L * 24 * 60 * 60 * 1000),
        titulo = "SELECCIONA LA SEMANA",
        soloSemanaCompleta = true,
        onDateRangeSelected = { startMs, _ ->
            viewModel.cambiarSemana(startMs)
        }
    )

    val subtituloHeader = remember(uiState.nombreVendedor, uiState.rutaNombre, rangoFechas) {
        val identidadTxt = listOf(uiState.nombreVendedor, uiState.rutaNombre)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .joinToString(" • ")
            .uppercase()
        if (identidadTxt.isNotEmpty()) "$identidadTxt | $rangoFechas" else rangoFechas
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("ESTADÍSTICAS", fontWeight = FontWeight.Black, fontSize = 18.sp)
                        Text(
                            subtituloHeader,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            letterSpacing = 0.8.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = { IconButton(onClick = { navController.popBackStack() }) { Icon(Icons.Rounded.ArrowBackIosNew, null, tint = DelisaRed) } },
                actions = {
                    IconButton(onClick = { showDatePicker = true }) { Icon(Icons.Rounded.CalendarMonth, null, tint = DelisaRed) }
                    IconButton(
                        enabled = !generandoPdfSemanal && !uiState.isLoading,
                        onClick = {
                            if (generandoPdfSemanal) return@IconButton
                            scope.launch {
                                generandoPdfSemanal = true
                                try {
                                    val ctxSemanal = construirContextoSemanalPdf(
                                        context = context,
                                        state = uiState,
                                        ventaRepository = ventaRepository,
                                        userId = userId
                                    )
                                    val file = withContext(Dispatchers.IO) {
                                        generarPdfReporteSemanal(
                                            context = context,
                                            state = uiState,
                                            contextoSemanal = ctxSemanal
                                        )
                                    }
                                    abrirPdfCierre(context, file)
                                } catch (e: Exception) {
                                    Log.e("ReporteSemanalPDF", "Error generando PDF semanal", e)
                                } finally {
                                    generandoPdfSemanal = false
                                }
                            }
                        }
                    ) {
                        if (generandoPdfSemanal) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = DelisaRed,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(Icons.Rounded.PictureAsPdf, null, tint = DelisaRed)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            // 1. CONTENIDO PRINCIPAL (Siempre visible si no hay error)
            if (uiState.error == null) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
                    item { PerfilVentaSelector(perfiles = uiState.perfilesDisponibles, seleccionado = uiState.perfilSeleccionado, onSeleccionar = { viewModel.seleccionarPerfil(it) }) }
                    item { BalanceCardPremium(bruta = uiState.totalVentaBrutaSemana, gastos = uiState.totalGastosSemana, neta = uiState.totalSemanaNeta, meta = uiState.metaSemanal, esMetaInteligente = uiState.esMetaInteligente, formato = formatoMoneda) }
                    item { PerformanceChartPremium(dias = uiState.dias, maxVenta = (uiState.dias.maxOfOrNull { it.totalVenta } ?: 0.0).coerceAtLeast(1000.0)) }
                    item { Text("DETALLE POR DÍA", Modifier.padding(horizontal = 24.dp, vertical = 16.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.5.sp) }
                    items(uiState.dias) { dia ->
                        TransactionItemPremium(
                            dia = dia,
                            formato = formatoMoneda,
                            isLoadingPdf = generandoPdfDiaFecha == dia.fecha
                        ) {
                            if (generandoPdfDiaFecha != null) return@TransactionItemPremium
                            scope.launch {
                                generandoPdfDiaFecha = dia.fecha
                                try {
                                    val (ventasItems, ctxItin) = construirContextoItinerarioDia(
                                        context = context,
                                        rutaNombre = uiState.rutaNombre,
                                        fechaMs = dia.fecha,
                                        ventasEntities = dia.ventas,
                                        ventaRepository = ventaRepository,
                                        userId = userId
                                    )
                                    val inicioDia = dia.fecha
                                    val finDia = inicioDia + (24L * 60 * 60 * 1000) - 1
                                    val gastosDelDia = uiState.todosLosGastosSemana.filter { it.fecha in inicioDia..finDia }
                                    val stateFake = DashboardVendedorUiState(
                                        nombreVendedor = uiState.nombreVendedor,
                                        rutaNombre = uiState.rutaNombre,
                                        ventaDia = dia.totalVenta,
                                        totalGastosHoy = dia.totalGastos,
                                        gastosHoy = gastosDelDia
                                    )
                                    val file = withContext(Dispatchers.IO) {
                                        GenerarPDFCierreCarta(
                                            context = context,
                                            state = stateFake,
                                            ventas = ventasItems,
                                            esDemo = false,
                                            fechaManual = dia.fecha,
                                            contextoItinerario = ctxItin
                                        )
                                    }
                                    abrirPdfCierre(context, file)
                                } finally {
                                    generandoPdfDiaFecha = null
                                }
                            }
                        }
                    }

                    // 🔥 NUEVA SECCIÓN: DESGLOSE DE GASTOS
                    if (uiState.todosLosGastosSemana.isNotEmpty()) {
                        item { 
                            Text(
                                "DETALLE DE GASTOS", 
                                Modifier.padding(horizontal = 24.dp, vertical = 16.dp), 
                                style = MaterialTheme.typography.labelMedium, 
                                fontWeight = FontWeight.Black, 
                                color = MaterialTheme.colorScheme.onSurfaceVariant, 
                                letterSpacing = 1.5.sp
                            ) 
                        }
                        items(uiState.todosLosGastosSemana.sortedByDescending { it.fecha }) { gasto ->
                            GastoItemPremium(gasto, formatoMoneda)
                        }
                    }
                }
            }

            // 2. VISTA DE ERROR (Si falla la conexión)
            if (uiState.error != null) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(32.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.CloudOff, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(16.dp))
                        Text(uiState.error!!, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.height(24.dp))
                        Button(onClick = { viewModel.reintentar() }, colors = ButtonDefaults.buttonColors(containerColor = DelisaRed)) {
                            Icon(Icons.Rounded.Refresh, null); Spacer(Modifier.width(8.dp)); Text("REINTENTAR")
                        }
                    }
                }
            }

            // 3. CAPA DE CARGA (Solo si la base local está completamente vacía y calculando)
            AnimatedVisibility(
                visible = uiState.isLoading && uiState.dias.isEmpty(),
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Box(
                    Modifier.fillMaxSize(), 
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = DelisaRed, modifier = Modifier.size(40.dp), strokeWidth = 4.dp)
                }
            }
        }
    }
}

@Composable
fun BalanceCardPremium(
    bruta: Double,
    gastos: Double,
    neta: Double,
    meta: Double,
    esMetaInteligente: Boolean = true,
    formato: NumberFormat
) {
    val pctReal = if (meta > 0.0) ((bruta / meta) * 100.0).toInt().coerceAtLeast(0) else 0
    val progreso = if (meta > 0.0) (bruta / meta).coerceIn(0.0, 1.0).toFloat() else 0f
    Card(Modifier.fillMaxWidth().padding(20.dp).shadow(15.dp, RoundedCornerShape(32.dp), ambientColor = DelisaRed.copy(0.4f)), shape = RoundedCornerShape(32.dp)) {
        Box(Modifier.background(Brush.verticalGradient(listOf(DelisaRed, DelisaRedDark)))) {
            Column(Modifier.padding(24.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text("VENTA BRUTA SEMANAL", color = Color.White.copy(0.7f), fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.2.sp)
                        Text(formato.format(bruta), color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Black, lineHeight = 44.sp)
                    }
                }
                Spacer(Modifier.height(20.dp))
                HorizontalDivider(color = Color.White.copy(alpha = 0.2f), thickness = 1.dp)
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column { Text("GASTOS TOTALES", color = Color.White.copy(0.6f), fontSize = 10.sp, fontWeight = FontWeight.Bold); Text("-${formato.format(gastos)}", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Black) }
                    Column(horizontalAlignment = Alignment.End) { Text("EFECTIVO NETO", color = Color.White.copy(0.6f), fontSize = 10.sp, fontWeight = FontWeight.Bold); Text(formato.format(neta), color = DelisaGreenLight, fontSize = 18.sp, fontWeight = FontWeight.Black) }
                }
                Spacer(Modifier.height(24.dp))
                if (meta > 0.0) {
                    val etiquetaMeta = if (esMetaInteligente) "Meta Inteligente" else "Objetivo semanal"
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("$etiquetaMeta: ${formato.format(meta)}", color = Color.White.copy(0.85f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text("$pctReal%", color = if (pctReal >= 100) DelisaGreenLight else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Black)
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { progreso }, modifier = Modifier.fillMaxWidth().height(10.dp).clip(CircleShape), color = if (pctReal >= 100) DelisaGreenLight else Color.White, trackColor = Color.White.copy(0.2f))
                } else {
                    Text("Sin meta inteligente proyectada para esta semana", color = Color.White.copy(0.7f), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
fun PerformanceChartPremium(dias: List<DiaReporte>, maxVenta: Double) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 20.dp).shadow(2.dp, RoundedCornerShape(28.dp)), shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(20.dp)) {
            Text("RENDIMIENTO POR DÍA", fontSize = 10.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.sp)
            Spacer(Modifier.height(28.dp))
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                val iniciales = listOf("L", "M", "M", "J", "V", "S", "D")
                dias.forEachIndexed { i, dia ->
                    val hFactor = (dia.totalVenta / maxVenta).toFloat().coerceIn(0.01f, 1f)
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        Box(Modifier.height(20.dp), contentAlignment = Alignment.BottomCenter) { if (dia.totalVenta > 0) { Text("${if (dia.totalVenta >= 1000) "%.1fk".format(dia.totalVenta / 1000.0) else dia.totalVenta.toInt()}", fontSize = 9.sp, fontWeight = FontWeight.Black, color = DelisaRed, maxLines = 1) } }
                        Spacer(Modifier.height(4.dp))
                        Box(Modifier.width(24.dp).height(110.dp), contentAlignment = Alignment.BottomCenter) { Box(Modifier.fillMaxWidth().fillMaxHeight(hFactor).clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)).background(Brush.verticalGradient(listOf(DelisaRed, DelisaRed.copy(0.6f))))) }
                        Spacer(Modifier.height(8.dp))
                        Text(iniciales[i], fontSize = 10.sp, fontWeight = FontWeight.Black, color = if(dia.totalVenta > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionItemPremium(
    dia: DiaReporte,
    formato: NumberFormat,
    isLoadingPdf: Boolean = false,
    onPdfClick: () -> Unit
) {
    val esHoy = SimpleDateFormat("ddMM", Locale.US).format(Date()) == SimpleDateFormat("ddMM", Locale.US).format(Date(dia.fecha))
    Card(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp).shadow(if(esHoy) 4.dp else 1.dp, RoundedCornerShape(20.dp)), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(Modifier.size(44.dp), shape = CircleShape, color = if (dia.totalVenta > 0) DelisaGreen.copy(0.1f) else MaterialTheme.colorScheme.surfaceVariant) { Icon(imageVector = if (dia.totalVenta > 0) Icons.AutoMirrored.Rounded.TrendingUp else Icons.Rounded.Block, contentDescription = null, tint = if (dia.totalVenta > 0) DelisaGreenDark else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp)) }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text(dia.nombre.uppercase(), fontWeight = FontWeight.Black, fontSize = 15.sp); if (esHoy) { Spacer(Modifier.width(8.dp)); Box(Modifier.background(DelisaRed, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp)) { Text("HOY", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Black) } } }
                val subDia = if (dia.metaDia > 0.0) {
                    val pctDia = ((dia.totalVenta / dia.metaDia) * 100.0).toInt().coerceAtLeast(0)
                    "${dia.clientesAtendidos} ventas • Meta: ${formatearMontoCortoPdf(dia.metaDia)} ($pctDia%)"
                } else {
                    "${dia.clientesAtendidos} ventas"
                }
                Text(subDia, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(formato.format(dia.totalVenta), fontWeight = FontWeight.Black, fontSize = 18.sp, color = if (dia.totalVenta > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                if (dia.totalVenta > 0 || dia.ventas.isNotEmpty()) {
                    Surface(
                        onClick = onPdfClick,
                        enabled = !isLoadingPdf,
                        color = DelisaRed.copy(alpha = 0.1f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.padding(top = 6.dp)
                    ) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (isLoadingPdf) {
                                CircularProgressIndicator(color = DelisaRed, modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(6.dp))
                                Text("CARGANDO...", fontSize = 10.sp, fontWeight = FontWeight.Black, color = DelisaRed, letterSpacing = 0.5.sp)
                            } else {
                                Icon(Icons.Rounded.PictureAsPdf, null, tint = DelisaRed, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("VER PDF", fontSize = 10.sp, fontWeight = FontWeight.Black, color = DelisaRed, letterSpacing = 0.5.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun GastoItemPremium(gasto: Gasto, formato: NumberFormat) {
    val dfGasto = remember { SimpleDateFormat("dd/MM", Locale.US) }
    Card(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .shadow(1.dp, RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            val icon = when {
                gasto.categoria.contains("Gasolina", true) -> Icons.Rounded.LocalGasStation
                gasto.categoria.contains("Comida", true) -> Icons.Rounded.Restaurant
                gasto.categoria.contains("Reparación", true) -> Icons.Rounded.Build
                else -> Icons.Rounded.Payments
            }
            
            Surface(
                Modifier.size(44.dp), 
                shape = CircleShape, 
                color = DelisaRed.copy(0.1f)
            ) { 
                Icon(
                    imageVector = icon, 
                    contentDescription = null, 
                    tint = DelisaRed, 
                    modifier = Modifier.padding(12.dp)
                ) 
            }
            
            Spacer(Modifier.width(16.dp))
            
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        gasto.categoria.uppercase(), 
                        fontWeight = FontWeight.Black, 
                        fontSize = 12.sp,
                        color = DelisaRed
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        dfGasto.format(Date(gasto.fecha)), 
                        fontSize = 11.sp, 
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    gasto.descripcion, 
                    fontSize = 13.sp, 
                    color = MaterialTheme.colorScheme.onSurface, 
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            
            Text(
                "-${formato.format(gasto.monto)}", 
                fontWeight = FontWeight.Black, 
                fontSize = 16.sp, 
                color = DelisaRed
            )
        }
    }
}

data class DiaResumenSemanalPdf(
    val dia: DiaReporte,
    val diaCorto: String,
    val esFuturo: Boolean,
    val contexto: ContextoItinerarioDiaPdf? = null,
    val ventasItems: List<VentaReporteItem> = emptyList()
)

data class FaltanteSemanalPdf(
    val diaCorto: String,
    val fechaMs: Long,
    val faltante: ClienteFaltantePdf
)

data class AlertaClienteSemanalPdf(
    val diaCorto: String,
    val item: VentaReporteItem
)

data class ExtraSemanalPdf(
    val diaCorto: String,
    val item: VentaReporteItem
)

data class ContextoSemanalPdf(
    val cicloSemana: String = "A",
    val esSemanaEnCurso: Boolean = false,
    val diasEvaluadosCount: Int = 0,
    val diasConItinerarioCount: Int = 0,
    val diasResumen: List<DiaResumenSemanalPdf> = emptyList(),
    val totalProgramados: Int = 0,
    val totalVisitados: Int = 0,
    val totalVisitadosConVenta: Int = 0,
    val totalVisitadosSinVenta: Int = 0,
    val ventaItinerarioTotal: Double = 0.0,
    val ventaFueraItinerarioTotal: Double = 0.0,
    val fueraClientesUnicosCount: Int = 0,
    val fueraOtraRutaCount: Int = 0,
    val fueraOtroDiaCount: Int = 0,
    val potencialPerdidoTotal: Double = 0.0,
    val clientesArribaCount: Int = 0,
    val clientesNormalCount: Int = 0,
    val clientesBajoCount: Int = 0,
    val clientesRiesgoCount: Int = 0,
    val clientesRecuperadosCount: Int = 0,
    val faltantesSemana: List<FaltanteSemanalPdf> = emptyList(),
    val alertasBajaRiesgo: List<AlertaClienteSemanalPdf> = emptyList(),
    val recuperadosSemana: List<AlertaClienteSemanalPdf> = emptyList(),
    val fueraItinerarioSemana: List<ExtraSemanalPdf> = emptyList(),
    val metaSemanalResuelta: Double = 0.0,
    val esMetaInteligenteResuelta: Boolean = false
)

private fun cicloSemanaABDesdeMs(ms: Long): String {
    val refUtc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(2025, Calendar.JANUARY, 6, 0, 0, 0)
    }.timeInMillis
    val cLoc = Calendar.getInstance().apply { timeInMillis = ms }
    val cUtc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(cLoc.get(Calendar.YEAR), cLoc.get(Calendar.MONTH), cLoc.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
    }.timeInMillis
    val dias = Math.floorDiv(cUtc - refUtc, 86_400_000L)
    val sem = Math.floorDiv(dias, 7L)
    return if (Math.floorMod(sem, 2L) == 0L) "A" else "B"
}

private fun diaCortoSemanalDeMs(ms: Long): String {
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    return when (c.get(Calendar.DAY_OF_WEEK)) {
        Calendar.MONDAY -> "Lun"
        Calendar.TUESDAY -> "Mar"
        Calendar.WEDNESDAY -> "Mié"
        Calendar.THURSDAY -> "Jue"
        Calendar.FRIDAY -> "Vie"
        Calendar.SATURDAY -> "Sáb"
        else -> "Dom"
    }
}

/**
 * Construye el contexto ejecutivo semanal completo (cumplimiento de itinerario día por día,
 * análisis de últimas 6 visitas, faltantes reales vs repuestos en la misma semana y extras),
 * reutilizando el motor 100% Local-First desde Room de [construirContextoItinerarioDia].
 */
suspend fun construirContextoSemanalPdf(
    context: Context,
    state: ReporteSemanalUiState,
    ventaRepository: VentaRepository,
    userId: String
): ContextoSemanalPdf = withContext(Dispatchers.IO) {
    val finHoyMs = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 23)
        set(Calendar.MINUTE, 59)
        set(Calendar.SECOND, 59)
        set(Calendar.MILLISECOND, 999)
    }.timeInMillis

    val fechaBaseCiclo = state.dias.firstOrNull()?.fecha ?: state.fechaInicioSemana
    val cicloSemana = if (fechaBaseCiclo > 0L) cicloSemanaABDesdeMs(fechaBaseCiclo) else "A"
    var hayDiasFuturos = false

    val diasResumen = state.dias.map { dia ->
        val diaCorto = diaCortoSemanalDeMs(dia.fecha)
        val esFuturo = dia.fecha > finHoyMs && dia.ventas.isEmpty()
        if (esFuturo) {
            hayDiasFuturos = true
            DiaResumenSemanalPdf(dia = dia, diaCorto = diaCorto, esFuturo = true)
        } else {
            val (ventasItems, ctxDia) = construirContextoItinerarioDia(
                context = context,
                rutaNombre = state.rutaNombre,
                fechaMs = dia.fecha,
                ventasEntities = dia.ventas,
                ventaRepository = ventaRepository,
                userId = userId
            )
            DiaResumenSemanalPdf(
                dia = dia,
                diaCorto = diaCorto,
                esFuturo = false,
                contexto = ctxDia,
                ventasItems = ventasItems
            )
        }
    }

    // Mapa de clientes atendidos FUERA de su día programado en ESTA MISMA SEMANA
    // (solo fueraDeItinerario para no confundir una visita regular de un cliente 2x/sem con una reposición)
    val comprasSemanaPorCliente = mutableMapOf<String, MutableList<Pair<String, Double>>>()
    diasResumen.forEach { dr ->
        dr.ventasItems.filter { it.estado != "ANULADA" && it.fueraDeItinerario && it.monto > 0.0 && it.clienteId.isNotBlank() }
            .groupBy { it.clienteId }
            .forEach { (cid, list) ->
                comprasSemanaPorCliente.getOrPut(cid) { mutableListOf() }
                    .add(dr.diaCorto to list.sumOf { it.monto })
            }
    }

    val evaluados = diasResumen.filter { !it.esFuturo && it.contexto != null }
    val diasConItin = evaluados.count { (it.contexto?.programadosCount ?: 0) > 0 }
    val totalProg = evaluados.sumOf { it.contexto?.programadosCount ?: 0 }
    val totalVis = evaluados.sumOf { it.contexto?.visitadosDelDiaCount ?: 0 }
    val totalVisConVta = evaluados.sumOf { it.contexto?.visitadosConVentaCount ?: 0 }
    val totalVisSinVta = evaluados.sumOf { it.contexto?.visitadosSinVentaCount ?: 0 }
    val ventaItin = evaluados.sumOf { it.contexto?.ventaItinerarioDinero ?: 0.0 }
    val ventaFuera = evaluados.sumOf { it.contexto?.ventaFueraItinerarioDinero ?: 0.0 }

    // Faltantes de toda la semana, cruzando si el cliente compró otro día de esta misma semana
    val faltantesSemanaRaw = mutableListOf<FaltanteSemanalPdf>()
    evaluados.forEach { dr ->
        dr.contexto?.clientesFaltantes.orEmpty().forEach { f ->
            var comp = f.comportamiento
            if (comp != null && !comp.atendidoOtroDiaCercano && f.clienteId.isNotBlank()) {
                val otroDiaCompra = comprasSemanaPorCliente[f.clienteId]
                    ?.firstOrNull { it.first != dr.diaCorto }
                if (otroDiaCompra != null) {
                    comp = comp.copy(
                        atendidoOtroDiaCercano = true,
                        cerosConsecutivosRecientes = 0,
                        nivel = NivelComportamientoPdf.RECUPERADO,
                        etiqueta = "✓ Atendido el ${otroDiaCompra.first} (${formatearMontoCortoPdf(otroDiaCompra.second)})"
                    )
                }
            }
            faltantesSemanaRaw.add(
                FaltanteSemanalPdf(
                    diaCorto = dr.diaCorto,
                    fechaMs = dr.dia.fecha,
                    faltante = f.copy(comportamiento = comp)
                )
            )
        }
    }

    val faltantesOrdenados = faltantesSemanaRaw.sortedWith(
        compareBy<FaltanteSemanalPdf> { it.faltante.comportamiento?.atendidoOtroDiaCercano == true }
            .thenByDescending { it.faltante.comportamiento?.promedioConCompra ?: 0.0 }
            .thenBy { it.fechaMs }
            .thenBy { it.faltante.ordenVisita }
    )

    val potencialPerdidoTotal = faltantesOrdenados
        .filter { it.faltante.comportamiento?.atendidoOtroDiaCercano != true }
        .sumOf { it.faltante.comportamiento?.promedioConCompra ?: 0.0 }

    // Extras fuera de itinerario en la semana
    val extrasLista = mutableListOf<ExtraSemanalPdf>()
    val extrasUnicosMap = linkedMapOf<String, MutableList<VentaReporteItem>>()
    evaluados.forEach { dr ->
        dr.ventasItems.filter { it.estado != "ANULADA" && it.fueraDeItinerario }.forEach { v ->
            extrasLista.add(ExtraSemanalPdf(dr.diaCorto, v))
            val k = v.clienteId.ifBlank { v.cliente }
            extrasUnicosMap.getOrPut(k) { mutableListOf() }.add(v)
        }
    }
    val fueraOtraRutaCnt = extrasUnicosMap.values.count { list -> list.any { it.esDeOtraRuta } }
    val fueraOtroDiaCnt = (extrasUnicosMap.size - fueraOtraRutaCnt).coerceAtLeast(0)

    // Consolidado de comportamiento de clientes atendidos + faltantes de la semana
    var arribaCnt = 0
    var normalCnt = 0
    var bajoCnt = 0
    var riesgoCnt = 0
    var recupCnt = 0

    val alertasBajaRiesgo = mutableListOf<AlertaClienteSemanalPdf>()
    val recuperadosLista = mutableListOf<AlertaClienteSemanalPdf>()
    val vistosVisitaDia = mutableSetOf<String>()

    evaluados.forEach { dr ->
        dr.ventasItems.filter { it.estado != "ANULADA" }.forEach { v ->
            val claveDiaCli = "${dr.diaCorto}|${v.clienteId.ifBlank { v.cliente }}"
            if (!vistosVisitaDia.add(claveDiaCli)) return@forEach
            val comp = v.comportamiento ?: return@forEach
            when (comp.nivel) {
                NivelComportamientoPdf.ARRIBA -> arribaCnt++
                NivelComportamientoPdf.NORMAL -> normalCnt++
                NivelComportamientoPdf.BAJO -> {
                    bajoCnt++
                    alertasBajaRiesgo.add(AlertaClienteSemanalPdf(dr.diaCorto, v))
                }
                NivelComportamientoPdf.RIESGO -> {
                    riesgoCnt++
                    alertasBajaRiesgo.add(AlertaClienteSemanalPdf(dr.diaCorto, v))
                }
                NivelComportamientoPdf.RECUPERADO -> {
                    recupCnt++
                    if (!comp.atendidoOtroDiaCercano) {
                        recuperadosLista.add(AlertaClienteSemanalPdf(dr.diaCorto, v))
                    }
                }
                NivelComportamientoPdf.NUEVO -> Unit
            }
        }
    }
    faltantesOrdenados.forEach { f ->
        when (f.faltante.comportamiento?.nivel) {
            NivelComportamientoPdf.RIESGO -> riesgoCnt++
            NivelComportamientoPdf.RECUPERADO -> recupCnt++
            else -> Unit
        }
    }

    val alertasOrdenadas = alertasBajaRiesgo.sortedWith(
        compareBy<AlertaClienteSemanalPdf> { it.item.comportamiento?.nivel != NivelComportamientoPdf.RIESGO }
            .thenByDescending { it.item.comportamiento?.promedioConCompra ?: 0.0 }
    )

    val metaSemResuelta = if (state.metaSemanal > 0.0 && state.esMetaInteligente) {
        MetaInteligenteResueltaPdf(
            metaSemanal = state.metaSemanal,
            esMetaInteligente = true
        )
    } else {
        val fechaRefMeta = state.dias.firstOrNull()?.fecha ?: state.fechaInicioSemana
        if (fechaRefMeta > 0L) {
            resolverMetaInteligenteSemanaYDia(
                fechaMs = fechaRefMeta,
                userId = userId,
                rutasPropias = listOf(state.rutaNombre),
                nombreVendedor = state.nombreVendedor,
                perfilId = state.perfilSeleccionado?.id,
                perfilNombre = state.perfilSeleccionado?.nombre
            )
        } else {
            MetaInteligenteResueltaPdf()
        }
    }

    ContextoSemanalPdf(
        cicloSemana = cicloSemana,
        esSemanaEnCurso = hayDiasFuturos,
        diasEvaluadosCount = evaluados.size,
        diasConItinerarioCount = diasConItin,
        diasResumen = diasResumen,
        totalProgramados = totalProg,
        totalVisitados = totalVis,
        totalVisitadosConVenta = totalVisConVta,
        totalVisitadosSinVenta = totalVisSinVta,
        ventaItinerarioTotal = ventaItin,
        ventaFueraItinerarioTotal = ventaFuera,
        fueraClientesUnicosCount = extrasUnicosMap.size,
        fueraOtraRutaCount = fueraOtraRutaCnt,
        fueraOtroDiaCount = fueraOtroDiaCnt,
        potencialPerdidoTotal = potencialPerdidoTotal,
        clientesArribaCount = arribaCnt,
        clientesNormalCount = normalCnt,
        clientesBajoCount = bajoCnt,
        clientesRiesgoCount = riesgoCnt,
        clientesRecuperadosCount = recupCnt,
        faltantesSemana = faltantesOrdenados,
        alertasBajaRiesgo = alertasOrdenadas,
        recuperadosSemana = recuperadosLista,
        fueraItinerarioSemana = extrasLista,
        metaSemanalResuelta = metaSemResuelta.metaSemanal,
        esMetaInteligenteResuelta = metaSemResuelta.esMetaInteligente
    )
}

fun generarPdfReporteSemanal(
    context: Context,
    state: ReporteSemanalUiState,
    esDemo: Boolean = false,
    contextoSemanal: ContextoSemanalPdf? = null
): File {
    val pdfDocument = PdfDocument()
    val pageWidth = 612
    val pageHeight = 792
    val margin = 36f
    val contentW = pageWidth - (margin * 2f) // 540f
    val contentBottomY = 720f
    val nf = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-MX"))
    val dfCorto = SimpleDateFormat("dd MMM", Locale.forLanguageTag("es-MX"))
    val dfLargo = SimpleDateFormat("dd MMM yyyy", Locale.forLanguageTag("es-MX"))
    val dfDiaFecha = SimpleDateFormat("dd/MM", Locale.US)
    val dfGenerado = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.forLanguageTag("es-MX"))

    // Paleta corporativa unificada con el PDF diario (Azul exclusivo [OTRO DÍA], Esmeralda exclusivo Recuperado/Adelantó)
    val cRed = android.graphics.Color.rgb(227, 6, 19)
    val cRedDark = android.graphics.Color.rgb(150, 0, 10)
    val cRedLight = android.graphics.Color.rgb(255, 235, 238)
    val cGreen = android.graphics.Color.rgb(46, 125, 50)
    val cGreenLight = android.graphics.Color.rgb(232, 245, 233)
    val cEmerald = android.graphics.Color.rgb(13, 138, 78)
    val cOrange = android.graphics.Color.rgb(239, 108, 0)
    val cBlue = android.graphics.Color.rgb(0, 119, 204)
    val cBlueLight = android.graphics.Color.rgb(227, 242, 253)
    val cPurple = android.graphics.Color.rgb(106, 27, 154)
    val cPurpleLight = android.graphics.Color.rgb(243, 229, 245)
    val cInk = android.graphics.Color.rgb(26, 28, 30)
    val cMuted = android.graphics.Color.rgb(95, 99, 104)
    val cBorder = android.graphics.Color.rgb(220, 224, 228)
    val cCardBg = android.graphics.Color.rgb(246, 247, 249)

    val pTitle = TextPaint().apply { textSize = 18f; color = android.graphics.Color.WHITE; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true }
    val pHeaderSub = TextPaint().apply { textSize = 8.6f; color = android.graphics.Color.rgb(245, 245, 245); typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL); isAntiAlias = true }
    val pSection = TextPaint().apply { textSize = 10.2f; color = cInk; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true }
    val pText = TextPaint().apply { textSize = 8.4f; color = cInk; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL); isAntiAlias = true }
    val pBold = TextPaint().apply { textSize = 8.4f; color = cInk; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true }
    val pMuted = TextPaint().apply { textSize = 7.4f; color = cMuted; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL); isAntiAlias = true }
    val pLine = Paint().apply { color = cBorder; strokeWidth = 0.6f; style = Paint.Style.STROKE; isAntiAlias = true }

    val ctx = contextoSemanal ?: ContextoSemanalPdf(
        cicloSemana = if (state.fechaInicioSemana > 0L) cicloSemanaABDesdeMs(state.fechaInicioSemana) else "A",
        diasResumen = state.dias.map { DiaResumenSemanalPdf(dia = it, diaCorto = diaCortoSemanalDeMs(it.fecha), esFuturo = false) }
    )

    val totalTickets = state.dias.sumOf { dia ->
        dia.ventas.count { !it.estado.equals("CANCELADA", ignoreCase = true) && it.total > 0.0 }
    }
    val totalPiezas = state.totalPiezasSemana
    val ticketPromedio = if (totalTickets > 0) state.totalVentaBrutaSemana / totalTickets else 0.0
    val hasItinerary = ctx.totalProgramados > 0
    val pctCobertura = if (hasItinerary) {
        ((ctx.totalVisitados.toFloat() / ctx.totalProgramados) * 100f).toInt().coerceIn(0, 100)
    } else 0
    val efectividadVentaPct = if (hasItinerary) {
        (ctx.totalVisitadosConVenta.toFloat() / ctx.totalProgramados) * 100f
    } else {
        val totalVisAll = state.dias.sumOf { d -> d.ventas.count { !it.estado.equals("CANCELADA", ignoreCase = true) } }
        if (totalVisAll > 0) (totalTickets.toFloat() / totalVisAll) * 100f else 0f
    }
    val metaSemPdf = if (state.metaSemanal > 0.0) state.metaSemanal else ctx.metaSemanalResuelta
    val esMetaIntPdf = state.esMetaInteligente || ctx.esMetaInteligenteResuelta
    val pctMeta = if (metaSemPdf > 0.0) {
        ((state.totalVentaBrutaSemana / metaSemPdf) * 100.0).toInt().coerceAtLeast(0)
    } else 0

    val inicioMs = state.dias.firstOrNull()?.fecha ?: state.fechaInicioSemana
    val finMs = state.dias.lastOrNull()?.fecha ?: (inicioMs + 6L * 86_400_000L)
    val rangoTexto = if (inicioMs > 0L) {
        "Del ${dfCorto.format(Date(inicioMs))} al ${dfLargo.format(Date(finMs))}".uppercase()
    } else ""
    val perfilActivo = state.perfilSeleccionado?.takeIf { it.id != "ALL" }
    val tituloPdf = if (perfilActivo != null) {
        "REPORTE SEMANAL • ${perfilActivo.nombre.uppercase()}"
    } else {
        "REPORTE EJECUTIVO SEMANAL"
    }

    var currentPageNumber = 1
    var page = pdfDocument.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, currentPageNumber).create())
    var canvas = page.canvas
    var y = 0f

    fun drawFooter(canv: Canvas, pNum: Int, includeQr: Boolean) {
        val footerY = 732f
        canv.drawLine(margin, footerY, pageWidth - margin, footerY, Paint().apply { color = cRed; strokeWidth = 1f })
        if (includeQr) {
            try {
                val qrContent = "DELISA_SEMANAL|${state.nombreVendedor}|RUTA:${state.rutaNombre}|SEM:${ctx.cicloSemana}|VENTA:${state.totalVentaBrutaSemana}|NETO:${state.totalSemanaNeta}|COB:${ctx.totalVisitados}/${ctx.totalProgramados}"
                val bitMatrix = QRCodeWriter().encode(qrContent, BarcodeFormat.QR_CODE, 96, 96)
                val qrBitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.RGB_565)
                for (i in 0 until 96) for (j in 0 until 96) {
                    qrBitmap.setPixel(i, j, if (bitMatrix.get(i, j)) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                }
                canv.drawBitmap(qrBitmap, null, RectF(margin, footerY + 7f, margin + 42f, footerY + 49f), null)
            } catch (_: Exception) { }
        }
        val leftX = if (includeQr) margin + 50f else margin
        canv.drawText("DELISA BOTANAS • GRUPO SAN ÁNGEL", leftX, footerY + 18f, TextPaint(pBold).apply { textSize = 7.6f; color = cInk })
        canv.drawText(
            "Reporte ejecutivo semanal • Generado: ${dfGenerado.format(Date())}",
            leftX,
            footerY + 30f,
            TextPaint(pMuted).apply { textSize = 7.2f }
        )
        canv.drawText(
            "Página $pNum",
            pageWidth - margin,
            footerY + 24f,
            TextPaint(pBold).apply { textSize = 8f; color = cMuted; textAlign = Paint.Align.RIGHT }
        )
    }

    fun drawHeader(canv: Canvas, pNum: Int) {
        if (pNum == 1) {
            val headerH = 92f
            val headerGradient = LinearGradient(0f, 0f, pageWidth.toFloat(), headerH, cRed, cRedDark, Shader.TileMode.CLAMP)
            canv.drawRect(0f, 0f, pageWidth.toFloat(), headerH, Paint().apply { shader = headerGradient; isAntiAlias = true })
            canv.drawRect(0f, headerH - 3f, pageWidth.toFloat(), headerH, Paint().apply { color = android.graphics.Color.rgb(110, 0, 8) })

            try {
                val logo = context.getDrawable(com.gruposanangel.delivery.R.drawable.logo)
                logo?.let { it.setBounds(pageWidth - 134, 16, pageWidth - 36, 76); it.draw(canv) }
            } catch (_: Exception) { }

            drawEllipsizedCierre(canv, tituloPdf, margin, 30f, pageWidth - margin - 144f, pTitle)
            drawEllipsizedCierre(
                canv,
                "Vendedor: ${state.nombreVendedor.uppercase()}   •   Ruta: ${state.rutaNombre.uppercase()}",
                margin,
                48f,
                pageWidth - margin - 144f,
                pHeaderSub
            )
            val estadoSem = if (ctx.esSemanaEnCurso) "Semana en curso (corte al día de hoy)" else "Semana completada"
            drawEllipsizedCierre(
                canv,
                "Ciclo: SEMANA ${ctx.cicloSemana}   •   $estadoSem",
                margin,
                64f,
                pageWidth - margin - 144f,
                pHeaderSub
            )
            canv.drawText(
                rangoTexto,
                margin,
                79f,
                TextPaint(pHeaderSub).apply { textSize = 7.8f; color = android.graphics.Color.rgb(255, 220, 220) }
            )
        } else {
            val headerH = 42f
            canv.drawRect(0f, 0f, pageWidth.toFloat(), headerH, Paint().apply { color = cInk })
            canv.drawRect(0f, headerH - 2.5f, pageWidth.toFloat(), headerH, Paint().apply { color = cRed })
            drawEllipsizedCierre(
                canv,
                "REPORTE SEMANAL • ${state.rutaNombre.uppercase()} • ${state.nombreVendedor.uppercase()} • $rangoTexto",
                margin,
                26f,
                contentW - 44f,
                TextPaint(pHeaderSub).apply {
                    textSize = 8.6f
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    color = android.graphics.Color.WHITE
                }
            )
            canv.drawText(
                "Pág. $pNum",
                pageWidth - margin,
                26f,
                TextPaint(pHeaderSub).apply { textSize = 8.4f; textAlign = Paint.Align.RIGHT }
            )
        }
    }

    fun nextPage() {
        drawFooter(canvas, currentPageNumber, includeQr = currentPageNumber == 1)
        pdfDocument.finishPage(page)
        currentPageNumber++
        page = pdfDocument.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, currentPageNumber).create())
        canvas = page.canvas
        drawHeader(canvas, currentPageNumber)
        y = 58f
    }

    fun ensureSpace(needed: Float): Boolean {
        return if (y + needed > contentBottomY) {
            nextPage()
            true
        } else false
    }

    fun drawSectionBanner(title: String, accent: Int = cRed) {
        ensureSpace(34f)
        canvas.drawRoundRect(margin, y, margin + contentW, y + 20f, 5f, 5f, Paint().apply { color = cCardBg })
        canvas.drawRoundRect(margin, y, margin + 4f, y + 20f, 2f, 2f, Paint().apply { color = accent })
        drawEllipsizedCierre(canvas, title, margin + 10f, y + 13.5f, contentW - 18f, pSection)
        y += 24f
    }

    fun drawTableHeader(bgColor: Int, cols: List<Triple<String, Float, Float>>) {
        canvas.drawRect(margin, y, margin + contentW, y + 19f, Paint().apply { color = bgColor; isAntiAlias = true })
        val hPaint = TextPaint().apply {
            textSize = 7.3f
            color = android.graphics.Color.WHITE
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            isAntiAlias = true
        }
        cols.forEach { (title, cx, cw) ->
            drawEllipsizedCierre(canvas, title, cx, y + 12.5f, cw - 3f, hPaint)
        }
        y += 19f
    }

    fun colorComportamientoSem(comp: ComportamientoClientePdf?): Int {
        return when (comp?.nivel) {
            NivelComportamientoPdf.ARRIBA -> cGreen
            NivelComportamientoPdf.NORMAL -> cMuted
            NivelComportamientoPdf.BAJO -> cOrange
            NivelComportamientoPdf.RIESGO -> cRed
            NivelComportamientoPdf.RECUPERADO -> cEmerald
            else -> cMuted
        }
    }

    // ==================== PÁGINA 1 ====================
    drawHeader(canvas, currentPageNumber)
    y = 104f

    // 1. TARJETA PRINCIPAL: CUMPLIMIENTO DE ITINERARIO Y META SEMANAL
    run {
        val barColor = when {
            !hasItinerary -> cBlue
            pctCobertura >= 85 -> cGreen
            pctCobertura >= 60 -> cOrange
            else -> cRed
        }
        val showMetaBar = metaSemPdf > 0.0
        val cardH = when {
            hasItinerary && showMetaBar -> 124f
            hasItinerary || showMetaBar -> 106f
            else -> 90f
        }
        val rect = RectF(margin, y, margin + contentW, y + cardH)
        canvas.drawRoundRect(rect, 9f, 9f, Paint().apply { color = android.graphics.Color.WHITE; isAntiAlias = true })
        canvas.drawRoundRect(rect, 9f, 9f, Paint().apply { color = cBorder; style = Paint.Style.STROKE; strokeWidth = 0.9f; isAntiAlias = true })
        canvas.drawRoundRect(margin, y, margin + contentW, y + 4f, 4f, 4f, Paint().apply { color = barColor })

        canvas.drawText(
            "RESUMEN DE CUMPLIMIENTO SEMANAL",
            margin + 10f,
            y + 16f,
            TextPaint().apply { textSize = 7.4f; color = cMuted; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true }
        )
        canvas.drawText(
            "SEMANA ${ctx.cicloSemana} • ${ctx.diasConItinerarioCount} DÍA(S) CON ITINERARIO",
            margin + contentW - 10f,
            y + 16f,
            TextPaint().apply { textSize = 7.2f; color = cInk; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); textAlign = Paint.Align.RIGHT; isAntiAlias = true }
        )

        val faltaronSem = ctx.faltantesSemana.size
        val headline = if (hasItinerary) {
            "De ${ctx.totalProgramados} visitas programadas: se visitaron ${ctx.totalVisitados} ($pctCobertura%)  •  Faltaron $faltaronSem"
        } else {
            val totAtendidos = state.dias.sumOf { it.clientesAtendidos }
            "Sin itinerario asignado en esta semana  •  Se atendieron $totAtendidos visita(s)"
        }
        drawEllipsizedCierre(
            canvas,
            headline,
            margin + 10f,
            y + 30.5f,
            contentW - 20f,
            TextPaint().apply { textSize = 10.4f; color = cInk; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true }
        )

        var curBarY = y + 37.5f
        val barL = margin + 138f
        val barR = margin + contentW - 44f
        if (hasItinerary) {
            canvas.drawText("Cobertura ruta:", margin + 10f, curBarY + 6.5f, TextPaint(pBold).apply { textSize = 7.2f; color = cMuted })
            canvas.drawRoundRect(barL, curBarY, barR, curBarY + 7f, 3.5f, 3.5f, Paint().apply { color = android.graphics.Color.rgb(232, 236, 240); isAntiAlias = true })
            val fillW = (barR - barL) * (pctCobertura / 100f)
            if (fillW > 2f) {
                canvas.drawRoundRect(barL, curBarY, barL + fillW, curBarY + 7f, 3.5f, 3.5f, Paint().apply { color = barColor; isAntiAlias = true })
            }
            canvas.drawText(
                "$pctCobertura%",
                margin + contentW - 10f,
                curBarY + 6.5f,
                TextPaint().apply { textSize = 8.0f; color = barColor; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); textAlign = Paint.Align.RIGHT; isAntiAlias = true }
            )
            curBarY += 15f
        }
        if (showMetaBar) {
            val metaColor = when {
                pctMeta >= 100 -> cGreen
                pctMeta >= 70 -> cOrange
                else -> cRed
            }
            val metaPref = if (esMetaIntPdf) "Meta Inteligente" else "Meta ref."
            drawEllipsizedCierre(
                canvas,
                "$metaPref (${formatearMontoCortoPdf(metaSemPdf)}):",
                margin + 10f,
                curBarY + 6.5f,
                124f,
                TextPaint(pBold).apply { textSize = 7.1f; color = cMuted }
            )
            canvas.drawRoundRect(barL, curBarY, barR, curBarY + 7f, 3.5f, 3.5f, Paint().apply { color = android.graphics.Color.rgb(232, 236, 240); isAntiAlias = true })
            val fillW = (barR - barL) * (pctMeta.coerceAtMost(100) / 100f)
            if (fillW > 2f) {
                canvas.drawRoundRect(barL, curBarY, barL + fillW, curBarY + 7f, 3.5f, 3.5f, Paint().apply { color = metaColor; isAntiAlias = true })
            }
            canvas.drawText(
                "$pctMeta%",
                margin + contentW - 10f,
                curBarY + 6.5f,
                TextPaint().apply { textSize = 8.0f; color = metaColor; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); textAlign = Paint.Align.RIGHT; isAntiAlias = true }
            )
            curBarY += 15f
        }

        val boxesTopY = curBarY + 2f
        val boxGap = 6f
        val boxW = (contentW - 20f - boxGap * 3f) / 4f
        val boxH = (y + cardH - 7f) - boxesTopY

        fun drawMiniBox(idx: Int, title: String, bigVal: String, sub1: String, sub2: String, accent: Int, bg: Int) {
            val bx = margin + 10f + idx * (boxW + boxGap)
            canvas.drawRoundRect(bx, boxesTopY, bx + boxW, boxesTopY + boxH, 6f, 6f, Paint().apply { color = bg; isAntiAlias = true })
            canvas.drawRoundRect(bx, boxesTopY, bx + 3f, boxesTopY + boxH, 2f, 2f, Paint().apply { color = accent })
            drawEllipsizedCierre(canvas, title, bx + 7f, boxesTopY + 10.5f, boxW - 10f, TextPaint().apply { textSize = 6.3f; color = cMuted; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true })
            drawEllipsizedCierre(canvas, bigVal, bx + 7f, boxesTopY + 23.5f, boxW - 10f, TextPaint().apply { textSize = 11.4f; color = accent; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true })
            drawEllipsizedCierre(canvas, sub1, bx + 7f, boxesTopY + 33f, boxW - 10f, TextPaint().apply { textSize = 6.4f; color = cInk; isAntiAlias = true })
            if (sub2.isNotBlank()) {
                drawEllipsizedCierre(canvas, sub2, bx + 7f, boxesTopY + 41.5f, boxW - 10f, TextPaint().apply { textSize = 6.2f; color = cMuted; isAntiAlias = true })
            }
        }

        drawMiniBox(
            0, "PROGRAMADOS SEM.", "${ctx.totalProgramados}",
            if (hasItinerary) "${ctx.diasEvaluadosCount} días evaluados" else "Sin hoja asignada",
            if (ctx.esSemanaEnCurso) "Solo hasta hoy" else "Semana completa",
            cInk, cCardBg
        )
        drawMiniBox(
            1, "VISITADOS ITIN.", "${ctx.totalVisitados}",
            "${ctx.totalVisitadosConVenta} c/venta • ${ctx.totalVisitadosSinVenta} s/venta",
            "Venta: ${nf.format(ctx.ventaItinerarioTotal)}",
            cGreen, cGreenLight
        )
        val faltaronReales = ctx.faltantesSemana.count { it.faltante.comportamiento?.atendidoOtroDiaCercano != true }
        val subFalt2 = when {
            faltaronSem == 0 -> "Cobertura completa"
            ctx.potencialPerdidoTotal > 0.0 -> "Potencial: ~${nf.format(ctx.potencialPerdidoTotal)}"
            else -> "$faltaronReales sin reposición"
        }
        drawMiniBox(
            2, "FALTARON (OMITIDOS)", "$faltaronSem",
            if (faltaronSem > 0) "${100 - pctCobertura}% sin visita en día" else "Ningún cliente faltó",
            subFalt2,
            if (faltaronReales > 0) cRed else cGreen,
            if (faltaronReales > 0) cRedLight else cGreenLight
        )
        val extraAccent = when {
            ctx.fueraOtraRutaCount > 0 -> cPurple
            ctx.fueraClientesUnicosCount > 0 -> cBlue
            else -> cMuted
        }
        val extraBg = when {
            ctx.fueraOtraRutaCount > 0 -> cPurpleLight
            ctx.fueraClientesUnicosCount > 0 -> cBlueLight
            else -> cCardBg
        }
        drawMiniBox(
            3, "OTRA RUTA / EXTRA", "${ctx.fueraClientesUnicosCount}",
            if (ctx.fueraClientesUnicosCount > 0) "${ctx.fueraOtraRutaCount} otra ruta • ${ctx.fueraOtroDiaCount} otro día" else "Solo clientes de ruta",
            if (ctx.fueraClientesUnicosCount > 0) "Venta: ${nf.format(ctx.ventaFueraItinerarioTotal)}" else "$0.00 extra",
            extraAccent, extraBg
        )

        y += cardH + 10f
    }

    // 2. KPIs FINANCIEROS SEMANALES (2 filas x 3)
    run {
        val finGap = 8f
        val finW = (contentW - finGap * 2f) / 3f
        val finH = 44f
        fun drawFinCard(x: Float, label: String, value: String, sub: String, bg: Int, accent: Int) {
            val r = RectF(x, y, x + finW, y + finH)
            canvas.drawRoundRect(r, 7f, 7f, Paint().apply { color = bg; isAntiAlias = true })
            canvas.drawRoundRect(r, 7f, 7f, Paint().apply { color = cBorder; style = Paint.Style.STROKE; strokeWidth = 0.6f; isAntiAlias = true })
            drawEllipsizedCierre(canvas, label.uppercase(), x + 8f, y + 13f, finW - 16f, TextPaint().apply { textSize = 6.7f; color = cMuted; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true })
            drawEllipsizedCierre(canvas, value, x + 8f, y + 28f, finW - 16f, TextPaint().apply { textSize = 11.6f; color = accent; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true })
            drawEllipsizedCierre(canvas, sub, x + 8f, y + 39f, finW - 16f, TextPaint().apply { textSize = 6.6f; color = cMuted; isAntiAlias = true })
        }

        val subBruta = if (ctx.ventaFueraItinerarioTotal > 0.0) {
            "Itin: ${nf.format(ctx.ventaItinerarioTotal)} • Extra: ${nf.format(ctx.ventaFueraItinerarioTotal)}"
        } else {
            "$totalTickets ticket(s) con venta"
        }
        drawFinCard(margin, "Venta Bruta Semanal", nf.format(state.totalVentaBrutaSemana), subBruta, cCardBg, cInk)
        drawFinCard(margin + finW + finGap, "Gastos Semanales", "-${nf.format(state.totalGastosSemana)}", "${state.todosLosGastosSemana.size} gasto(s) registrado(s)", cRedLight, cRed)
        drawFinCard(margin + 2 * (finW + finGap), "Efectivo Neto", nf.format(state.totalSemanaNeta), "A liquidar en caja", cGreenLight, cGreen)
        y += finH + 6f

        val diasConVenta = state.dias.count { it.totalVenta > 0.0 }.coerceAtLeast(1)
        val promPiezasDia = totalPiezas / diasConVenta
        drawFinCard(margin, "Ticket Promedio", nf.format(ticketPromedio), "Sobre $totalTickets venta(s)", cCardBg, cBlue)
        drawFinCard(
            margin + finW + finGap,
            "Efectividad de Venta",
            "${"%.1f".format(efectividadVentaPct)}%",
            if (hasItinerary) "${ctx.totalVisitadosConVenta} de ${ctx.totalProgramados} compraron" else "$totalTickets con compra",
            cCardBg,
            if (efectividadVentaPct >= 75f) cGreen else if (efectividadVentaPct >= 50f) cOrange else cRed
        )
        drawFinCard(margin + 2 * (finW + finGap), "Piezas Vendidas", "$totalPiezas pzas", "Prom. ~$promPiezasDia pzas/día activo", cCardBg, cInk)
        y += finH + 12f
    }

    // 3. GRÁFICA DE BARRAS COMPACTA + TABLA DESGLOSE DÍA POR DÍA
    drawSectionBanner("DESEMPEÑO Y CUMPLIMIENTO DÍA POR DÍA", cRed)

    // 3A. Gráfica visual limpia con montos exactos arriba de cada barra
    if (ctx.diasResumen.isNotEmpty()) {
        val chartH = 98f
        ensureSpace(chartH + 10f)
        val chartRect = RectF(margin, y, margin + contentW, y + chartH)
        canvas.drawRoundRect(chartRect, 7f, 7f, Paint().apply { color = cCardBg; isAntiAlias = true })
        canvas.drawRoundRect(chartRect, 7f, 7f, Paint().apply { color = cBorder; style = Paint.Style.STROKE; strokeWidth = 0.6f; isAntiAlias = true })

        val maxV = (ctx.diasResumen.maxOfOrNull { it.dia.totalVenta } ?: 1.0).coerceAtLeast(1.0)
        val diasActivosVenta = ctx.diasResumen.filter { !it.esFuturo && it.dia.totalVenta > 0.0 }
        val promDiaVenta = if (diasActivosVenta.isNotEmpty()) diasActivosVenta.map { it.dia.totalVenta }.average() else 0.0

        val barAreaTop = y + 20f
        val barAreaBottom = y + chartH - 22f
        val barMaxH = barAreaBottom - barAreaTop
        val countDias = ctx.diasResumen.size.coerceAtLeast(1)
        val slotW = (contentW - 24f) / countDias
        val barW = (slotW * 0.44f).coerceIn(20f, 34f)

        // Línea de promedio diario punteada sutil
        if (promDiaVenta > 0.0) {
            val avgY = barAreaBottom - ((promDiaVenta / maxV) * barMaxH).toFloat()
            val dashPaint = Paint().apply {
                color = android.graphics.Color.argb(110, 95, 99, 104)
                strokeWidth = 0.7f
                pathEffect = android.graphics.DashPathEffect(floatArrayOf(4f, 3f), 0f)
            }
            canvas.drawLine(margin + 12f, avgY, margin + contentW - 12f, avgY, dashPaint)
            canvas.drawText(
                "Prom: ${formatearMontoCortoPdf(promDiaVenta)}",
                margin + contentW - 12f,
                avgY - 2.5f,
                TextPaint(pMuted).apply { textSize = 6.2f; textAlign = Paint.Align.RIGHT }
            )
        }

        ctx.diasResumen.forEachIndexed { idx, dr ->
            val cx = margin + 12f + idx * slotW + slotW / 2f
            val h = if (dr.dia.totalVenta > 0.0) ((dr.dia.totalVenta / maxV) * barMaxH).toFloat().coerceAtLeast(3f) else 2f
            val barColorDia = when {
                dr.esFuturo -> android.graphics.Color.rgb(212, 216, 220)
                dr.dia.totalVenta <= 0.0 -> android.graphics.Color.rgb(225, 228, 232)
                else -> cRed
            }
            canvas.drawRoundRect(
                cx - barW / 2f,
                barAreaBottom - h,
                cx + barW / 2f,
                barAreaBottom,
                4f,
                4f,
                Paint().apply { color = barColorDia; isAntiAlias = true }
            )
            if (dr.dia.totalVenta > 0.0) {
                val lblMonto = if (dr.dia.totalVenta >= 1000.0) {
                    "$${"%.1f".format(Locale.US, dr.dia.totalVenta / 1000.0)}k"
                } else {
                    formatearMontoCortoPdf(dr.dia.totalVenta)
                }
                canvas.drawText(
                    lblMonto,
                    cx,
                    barAreaBottom - h - 3.5f,
                    TextPaint(pBold).apply { textSize = 6.8f; color = cInk; textAlign = Paint.Align.CENTER }
                )
            }
            canvas.drawText(
                dr.diaCorto.uppercase(),
                cx,
                barAreaBottom + 11f,
                TextPaint(pBold).apply { textSize = 7.3f; color = if (dr.esFuturo) cMuted else cInk; textAlign = Paint.Align.CENTER }
            )
            canvas.drawText(
                dfDiaFecha.format(Date(dr.dia.fecha)),
                cx,
                barAreaBottom + 19f,
                TextPaint(pMuted).apply { textSize = 6.1f; textAlign = Paint.Align.CENTER }
            )
        }
        y += chartH + 8f
    }

    // 3B. Tabla día por día (Lunes -> Domingo + Total Semana) incluyendo Meta Inteligente diaria
    val dayCols = listOf(
        Triple("DÍA / FECHA", margin + 5f, 74f),
        Triple("PROG.", margin + 79f, 34f),
        Triple("VIS.", margin + 113f, 34f),
        Triple("FALT.", margin + 147f, 34f),
        Triple("EXT.", margin + 181f, 34f),
        Triple("COB.%", margin + 215f, 38f),
        Triple("META", margin + 253f, 68f),
        Triple("VENTA", margin + 321f, 74f),
        Triple("GASTOS", margin + 395f, 70f),
        Triple("NETO", margin + 465f, 75f)
    )
    fun drawDaysHead() = drawTableHeader(cInk, dayCols)
    ensureSpace(44f)
    drawDaysHead()

    ctx.diasResumen.forEachIndexed { idx, dr ->
        val rowH = 18.5f
        if (ensureSpace(rowH + 3f)) drawDaysHead()
        val bg = when {
            dr.esFuturo -> android.graphics.Color.rgb(249, 250, 251)
            idx % 2 == 0 -> android.graphics.Color.WHITE
            else -> cCardBg
        }
        canvas.drawRect(margin, y, margin + contentW, y + rowH, Paint().apply { color = bg })
        val ty = y + 12.8f
        val lblDia = "${dr.diaCorto} ${dfDiaFecha.format(Date(dr.dia.fecha))}"
        val metaDiaRow = dr.dia.metaDia.takeIf { it > 0.0 } ?: dr.contexto?.metaDia ?: 0.0
        drawEllipsizedCierre(canvas, lblDia, dayCols[0].second, ty, dayCols[0].third - 3f, TextPaint(pBold).apply { color = if (dr.esFuturo) cMuted else cInk })

        if (dr.esFuturo) {
            canvas.drawText("Pend.", dayCols[1].second, ty, TextPaint(pMuted).apply { textSize = 7.2f })
            drawEllipsizedCierre(canvas, if (metaDiaRow > 0.0) formatearMontoCortoPdf(metaDiaRow) else "—", dayCols[6].second, ty, dayCols[6].third - 3f, pMuted)
            canvas.drawText("—", dayCols[7].second, ty, pMuted)
            canvas.drawText("—", dayCols[8].second, ty, pMuted)
            canvas.drawText("—", dayCols[9].second, ty, pMuted)
        } else {
            val cDia = dr.contexto
            val prog = cDia?.programadosCount ?: 0
            val vis = cDia?.visitadosDelDiaCount ?: dr.dia.clientesAtendidos
            val falt = cDia?.clientesFaltantes?.size ?: 0
            val ext = cDia?.fueraClientesUnicosCount ?: 0
            val cobPct = if (prog > 0) ((vis.toFloat() / prog) * 100f).toInt().coerceIn(0, 100) else -1
            val cobColor = when {
                cobPct < 0 -> cMuted
                cobPct >= 85 -> cGreen
                cobPct >= 60 -> cOrange
                else -> cRed
            }
            val netoDia = dr.dia.totalVenta - dr.dia.totalGastos
            val ventaColor = when {
                metaDiaRow <= 0.0 -> cInk
                dr.dia.totalVenta >= metaDiaRow -> cGreen
                dr.dia.totalVenta >= metaDiaRow * 0.7 -> cOrange
                else -> cRed
            }

            canvas.drawText(if (prog > 0) "$prog" else "—", dayCols[1].second, ty, pText)
            canvas.drawText("$vis", dayCols[2].second, ty, TextPaint(pBold).apply { color = if (vis > 0) cGreen else cMuted })
            canvas.drawText(if (prog > 0) "$falt" else "—", dayCols[3].second, ty, TextPaint(pBold).apply { color = if (falt > 0) cRed else cMuted })
            canvas.drawText(if (ext > 0) "$ext" else "0", dayCols[4].second, ty, TextPaint(pBold).apply { color = if (ext > 0) cBlue else cMuted })
            canvas.drawText(if (cobPct >= 0) "$cobPct%" else "—", dayCols[5].second, ty, TextPaint(pBold).apply { color = cobColor })
            drawEllipsizedCierre(
                canvas,
                if (metaDiaRow > 0.0) formatearMontoCortoPdf(metaDiaRow) else "—",
                dayCols[6].second,
                ty,
                dayCols[6].third - 3f,
                TextPaint(pText).apply { color = cMuted }
            )
            drawEllipsizedCierre(
                canvas,
                nf.format(dr.dia.totalVenta),
                dayCols[7].second,
                ty,
                dayCols[7].third - 3f,
                TextPaint(pBold).apply { color = ventaColor }
            )
            drawEllipsizedCierre(
                canvas,
                if (dr.dia.totalGastos > 0.0) "-${nf.format(dr.dia.totalGastos)}" else "$0.00",
                dayCols[8].second,
                ty,
                dayCols[8].third - 3f,
                TextPaint(pText).apply { color = if (dr.dia.totalGastos > 0.0) cRed else cMuted }
            )
            drawEllipsizedCierre(
                canvas,
                nf.format(netoDia),
                dayCols[9].second,
                ty,
                dayCols[9].third - 3f,
                TextPaint(pBold).apply { color = if (netoDia >= 0.0) cGreen else cRed }
            )
        }
        y += rowH
        canvas.drawLine(margin, y, margin + contentW, y, pLine)
    }

    // Fila Total Semana
    ensureSpace(24f)
    canvas.drawRect(margin, y, margin + contentW, y + 21f, Paint().apply { color = android.graphics.Color.rgb(238, 240, 244) })
    val tyTot = y + 14f
    canvas.drawText("TOTAL SEM.", dayCols[0].second, tyTot, pBold)
    canvas.drawText(if (hasItinerary) "${ctx.totalProgramados}" else "—", dayCols[1].second, tyTot, pBold)
    canvas.drawText("${ctx.totalVisitados}", dayCols[2].second, tyTot, TextPaint(pBold).apply { color = cGreen })
    canvas.drawText(if (hasItinerary) "${ctx.faltantesSemana.size}" else "—", dayCols[3].second, tyTot, TextPaint(pBold).apply { color = if (ctx.faltantesSemana.isNotEmpty()) cRed else cGreen })
    canvas.drawText("${ctx.fueraClientesUnicosCount}", dayCols[4].second, tyTot, TextPaint(pBold).apply { color = if (ctx.fueraClientesUnicosCount > 0) cBlue else cMuted })
    canvas.drawText(if (hasItinerary) "$pctCobertura%" else "—", dayCols[5].second, tyTot, TextPaint(pBold).apply { color = if (pctCobertura >= 85) cGreen else if (pctCobertura >= 60) cOrange else cRed })
    drawEllipsizedCierre(canvas, if (metaSemPdf > 0.0) formatearMontoCortoPdf(metaSemPdf) else "—", dayCols[6].second, tyTot, dayCols[6].third - 3f, pBold)
    drawEllipsizedCierre(canvas, nf.format(state.totalVentaBrutaSemana), dayCols[7].second, tyTot, dayCols[7].third - 3f, pBold)
    drawEllipsizedCierre(canvas, "-${nf.format(state.totalGastosSemana)}", dayCols[8].second, tyTot, dayCols[8].third - 3f, TextPaint(pBold).apply { color = cRed })
    drawEllipsizedCierre(canvas, nf.format(state.totalSemanaNeta), dayCols[9].second, tyTot, dayCols[9].third - 3f, TextPaint(pBold).apply { color = cGreen })
    y += 21f
    canvas.drawLine(margin, y, margin + contentW, y, Paint().apply { color = cInk; strokeWidth = 0.8f })
    y += 12f

    // 4. RESUMEN EJECUTIVO DE CARTERA Y MENCIONES (SOLO CIFRAS Y DESTACADOS, SIN SATURAR CON LISTAS LARGAS)
    val totalConComp = ctx.clientesArribaCount + ctx.clientesNormalCount + ctx.clientesBajoCount + ctx.clientesRiesgoCount + ctx.clientesRecuperadosCount
    val tieneAnalisis = totalConComp > 0 || ctx.faltantesSemana.isNotEmpty() || ctx.fueraItinerarioSemana.isNotEmpty()

    // Clasificar lo realmente prioritario vs menciones (SIN LÍMITES ARTIFICIALES: salen TODOS los casos que requieren atención)
    val faltantesAtendidosOtroDia = ctx.faltantesSemana.filter { it.faltante.comportamiento?.atendidoOtroDiaCercano == true }
    val faltantesSinHistorialCompra = ctx.faltantesSemana.filter {
        it.faltante.comportamiento?.atendidoOtroDiaCercano != true &&
            (it.faltante.comportamiento?.promedioConCompra ?: 0.0) <= 0.0
    }
    val faltantesPrioritariosTodos = ctx.faltantesSemana.filter {
        it.faltante.comportamiento?.atendidoOtroDiaCercano != true &&
            (it.faltante.comportamiento?.promedioConCompra ?: 0.0) > 0.0
    }

    val alertasCriticasTodas = ctx.alertasBajaRiesgo.filter { al ->
        val comp = al.item.comportamiento
        comp?.nivel == NivelComportamientoPdf.RIESGO ||
            (comp?.nivel == NivelComportamientoPdf.BAJO && (comp.variacionPct ?: 0) <= -25)
    }
    val bajasModeradasCount = (ctx.alertasBajaRiesgo.size - alertasCriticasTodas.size).coerceAtLeast(0)

    if (tieneAnalisis) {
        drawSectionBanner("RESUMEN EJECUTIVO DE CARTERA (ÚLT. 6 VISITAS)", cRed)

        // Construir líneas limpias de menciones (todo lo que NO necesita tabla completa)
        val mencionesLayouts = mutableListOf<Pair<Int, android.text.StaticLayout>>()
        val boxTextW = (contentW - 24f).toInt()

        if (totalConComp > 0) {
            val segs = mutableListOf<String>()
            if (ctx.clientesArribaCount > 0) segs.add("▲ ${ctx.clientesArribaCount} subieron")
            if (ctx.clientesNormalCount > 0) segs.add("● ${ctx.clientesNormalCount} normales")
            if (ctx.clientesRecuperadosCount > 0) segs.add("★ ${ctx.clientesRecuperadosCount} recuperados")
            if (ctx.clientesBajoCount > 0) segs.add("▼ ${ctx.clientesBajoCount} bajaron")
            if (ctx.clientesRiesgoCount > 0) segs.add("⚠ ${ctx.clientesRiesgoCount} en riesgo/faltó")
            val txt = "Comportamiento general:   ${segs.joinToString("   •   ")}"
            mencionesLayouts.add(
                cInk to buildStaticLayoutCierre(txt, TextPaint(pBold).apply { textSize = 7.7f; color = cInk }, boxTextW)
            )
        }

        if (ctx.recuperadosSemana.isNotEmpty()) {
            val listaRecup = ctx.recuperadosSemana
                .sortedByDescending { it.item.monto }
                .distinctBy { it.item.clienteId.ifBlank { it.item.cliente } }
                .joinToString(", ") { "${it.item.cliente} (${formatearMontoCortoPdf(it.item.monto)})" }
            val txt = "★ Tiendas recuperadas (${ctx.recuperadosSemana.size}): $listaRecup."
            mencionesLayouts.add(
                cEmerald to buildStaticLayoutCierre(txt, TextPaint(pBold).apply { textSize = 7.5f; color = cEmerald }, boxTextW)
            )
        }

        if (faltantesAtendidosOtroDia.isNotEmpty()) {
            val txt = "✓ Faltantes sin pérdida (${faltantesAtendidosOtroDia.size}): no se visitaron su día, pero ya habían adelantado o fueron repuestos otro día."
            mencionesLayouts.add(
                cEmerald to buildStaticLayoutCierre(txt, TextPaint(pText).apply { textSize = 7.4f; color = cEmerald }, boxTextW)
            )
        }

        if (ctx.fueraItinerarioSemana.isNotEmpty()) {
            val ventaOtraRuta = ctx.fueraItinerarioSemana.filter { it.item.esDeOtraRuta }.sumOf { it.item.monto }
            val ventaOtroDia = ctx.fueraItinerarioSemana.filter { !it.item.esDeOtraRuta }.sumOf { it.item.monto }
            val partesExtra = mutableListOf<String>()
            if (ctx.fueraOtraRutaCount > 0) partesExtra.add("${ctx.fueraOtraRutaCount} de otra ruta (${nf.format(ventaOtraRuta)})")
            if (ctx.fueraOtroDiaCount > 0) partesExtra.add("${ctx.fueraOtroDiaCount} de otro día de esta ruta (${nf.format(ventaOtroDia)})")
            val txt = "Fuera de itinerario: ${ctx.fueraClientesUnicosCount} cliente(s) (${nf.format(ctx.ventaFueraItinerarioTotal)}) — ${partesExtra.joinToString(" • ")}."
            val colExtra = if (ctx.fueraOtraRutaCount > 0) cPurple else cBlue
            mencionesLayouts.add(
                colExtra to buildStaticLayoutCierre(txt, TextPaint(pBold).apply { textSize = 7.5f; color = colExtra }, boxTextW)
            )
            // Si hubo clientes de OTRA RUTA, listar TODOS para visibilidad completa del supervisor
            val otraRutaUnicos = ctx.fueraItinerarioSemana
                .filter { it.item.esDeOtraRuta }
                .distinctBy { it.item.clienteId.ifBlank { it.item.cliente } }
            if (otraRutaUnicos.isNotEmpty()) {
                val detalleOtra = otraRutaUnicos.joinToString(", ") { ex ->
                    val rNom = ex.item.clienteRutaNombre?.takeIf { it.isNotBlank() }?.let { " [$it]" } ?: ""
                    "${ex.item.cliente}$rNom (${formatearMontoCortoPdf(ex.item.monto)})"
                }
                mencionesLayouts.add(
                    cPurple to buildStaticLayoutCierre(
                        "   ↳ Otra ruta (${otraRutaUnicos.size}): $detalleOtra.",
                        TextPaint(pMuted).apply { textSize = 7.2f; color = cPurple },
                        boxTextW
                    )
                )
            }
        }

        if (mencionesLayouts.isNotEmpty()) {
            val totalBoxH = 16f + mencionesLayouts.sumOf { it.second.height + 5 }.toFloat()
            ensureSpace(totalBoxH + 10f)
            val cardRect = RectF(margin, y, margin + contentW, y + totalBoxH)
            canvas.drawRoundRect(cardRect, 7f, 7f, Paint().apply { color = android.graphics.Color.WHITE; isAntiAlias = true })
            canvas.drawRoundRect(cardRect, 7f, 7f, Paint().apply { color = cBorder; style = Paint.Style.STROKE; strokeWidth = 0.7f; isAntiAlias = true })
            var curY = y + 9f
            mencionesLayouts.forEach { (_, lay) ->
                canvas.save()
                canvas.translate(margin + 12f, curY)
                lay.draw(canvas)
                canvas.restore()
                curY += lay.height + 5f
            }
            y += totalBoxH + 12f
        }

        // 5. TODOS LOS CLIENTES QUE REQUIEREN ATENCIÓN (SIN TOPE, CON HISTORIAL DE ÚLTIMAS 6 VISITAS)
        val hayAtencionPrioritaria = faltantesPrioritariosTodos.isNotEmpty() || alertasCriticasTodas.isNotEmpty()
        drawSectionBanner("CLIENTES QUE REQUIEREN ATENCIÓN PRIORITARIA", cRed)

        if (!hayAtencionPrioritaria) {
            ensureSpace(28f)
            canvas.drawRoundRect(margin, y, margin + contentW, y + 22f, 5f, 5f, Paint().apply { color = cGreenLight })
            canvas.drawText(
                "✓ Sin alertas críticas esta semana: no hubo clientes compradores sin visita ni caídas fuertes (≥25%).",
                margin + 10f,
                y + 14.2f,
                TextPaint(pBold).apply { color = cGreen; textSize = 7.8f }
            )
            y += 30f
        } else {
            // Leyenda breve de la línea de historial (Últ. 6)
            run {
                val notaHistLayout = buildStaticLayoutCierre(
                    "Referencia Últ. 6 visitas previas (Ant→Rec): * atendido otro día  •  \$0(v) visitado s/venta  •  \$0 no visitado  •  Prom (x/6) = prom. solo de visitas con compra",
                    TextPaint(pMuted).apply { textSize = 6.9f },
                    (contentW - 8f).toInt()
                )
                ensureSpace(notaHistLayout.height + 8f)
                canvas.save()
                canvas.translate(margin + 4f, y)
                notaHistLayout.draw(canvas)
                canvas.restore()
                y += notaHistLayout.height + 7f
            }

            // 5A. TODOS LOS FALTANTES COMPRADORES (NO VISITADOS QUE SÍ COMPRAN)
            if (faltantesPrioritariosTodos.isNotEmpty()) {
                val faltCols = listOf(
                    Triple("DÍA", margin + 6f, 44f),
                    Triple("CLIENTE / ESTABLECIMIENTO", margin + 50f, 300f),
                    Triple("ESTATUS", margin + 350f, 110f),
                    Triple("PROM. PERDIDO", margin + 460f, 80f)
                )
                fun drawFaltHead() {
                    canvas.drawRect(margin, y, margin + contentW, y + 18f, Paint().apply { color = cRedLight })
                    val titFalt = buildString {
                        append("NO VISITADOS QUE SÍ COMPRAN (${faltantesPrioritariosTodos.size})")
                        if (ctx.potencialPerdidoTotal > 0.0) {
                            append("   •   Potencial estimado perdido: ~${nf.format(ctx.potencialPerdidoTotal)}")
                        }
                    }
                    drawEllipsizedCierre(canvas, titFalt, margin + 8f, y + 12.2f, contentW - 16f, TextPaint(pBold).apply { textSize = 7.5f; color = cRedDark })
                    y += 18f
                    drawTableHeader(cInk, faltCols)
                }
                ensureSpace(60f)
                drawFaltHead()

                faltantesPrioritariosTodos.forEachIndexed { idx, item ->
                    val om = item.faltante
                    val subHist = buildComportamientoTextoPdf(om.comportamiento)
                    val subLayout = subHist?.let {
                        buildStaticLayoutCierre(
                            it,
                            TextPaint(pMuted).apply {
                                textSize = 7.1f
                                color = cRed
                                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                            },
                            (contentW - 32f).toInt()
                        )
                    }
                    val baseH = 18.5f
                    val totalH = baseH + (subLayout?.let { it.height + 5.5f } ?: 0f)
                    if (ensureSpace(totalH + 3f)) drawFaltHead()

                    val bgRow = if (idx % 2 == 0) android.graphics.Color.rgb(255, 244, 245) else android.graphics.Color.rgb(255, 250, 250)
                    canvas.drawRect(margin, y, margin + contentW, y + totalH, Paint().apply { color = bgRow })

                    val ty = y + 12.8f
                    canvas.drawText(item.diaCorto.uppercase(), faltCols[0].second, ty, TextPaint(pBold).apply { textSize = 7.6f; color = cRed })
                    val cliTxt = if (om.nombreDueno.isNotBlank() && !om.nombreDueno.equals(om.nombreNegocio, ignoreCase = true)) {
                        "${om.nombreNegocio} • ${om.nombreDueno}"
                    } else om.nombreNegocio
                    drawEllipsizedCierre(canvas, cliTxt, faltCols[1].second, ty, faltCols[1].third - 6f, pBold)
                    drawEllipsizedCierre(canvas, "FALTÓ (SIN VISITA)", faltCols[2].second, ty, faltCols[2].third - 4f, TextPaint(pBold).apply { textSize = 7.3f; color = cRed })
                    val promVal = om.comportamiento?.promedioConCompra ?: 0.0
                    drawEllipsizedCierre(canvas, "~${nf.format(promVal)}", faltCols[3].second, ty, faltCols[3].third - 4f, TextPaint(pBold).apply { color = cRed })

                    if (subLayout != null) {
                        canvas.save()
                        canvas.translate(margin + 24f, y + baseH)
                        subLayout.draw(canvas)
                        canvas.restore()
                    }
                    y += totalH
                    canvas.drawLine(margin, y, margin + contentW, y, pLine)
                }

                // Nota resumen de faltantes sin pérdida (atendidos otro día o sin compras previas)
                val notasFalt = mutableListOf<String>()
                if (faltantesSinHistorialCompra.isNotEmpty()) notasFalt.add("${faltantesSinHistorialCompra.size} sin compras recientes (\$0)")
                if (faltantesAtendidosOtroDia.isNotEmpty()) notasFalt.add("${faltantesAtendidosOtroDia.size} atendido(s) otro día sin pérdida")
                if (notasFalt.isNotEmpty()) {
                    val notaTxt = "Otros faltantes sin impacto comercial: ${notasFalt.joinToString(" • ")}."
                    val notaLay = buildStaticLayoutCierre(notaTxt, TextPaint(pMuted).apply { textSize = 7.0f }, (contentW - 16f).toInt())
                    ensureSpace(notaLay.height + 10f)
                    canvas.drawRect(margin, y, margin + contentW, y + notaLay.height + 7f, Paint().apply { color = cCardBg })
                    canvas.save()
                    canvas.translate(margin + 8f, y + 3.5f)
                    notaLay.draw(canvas)
                    canvas.restore()
                    y += notaLay.height + 7f
                }
                y += 12f
            } else if (ctx.faltantesSemana.isNotEmpty()) {
                val notasFalt = mutableListOf<String>()
                if (faltantesAtendidosOtroDia.isNotEmpty()) notasFalt.add("${faltantesAtendidosOtroDia.size} atendido(s) otro día")
                if (faltantesSinHistorialCompra.isNotEmpty()) notasFalt.add("${faltantesSinHistorialCompra.size} sin compras recientes (\$0)")
                ensureSpace(24f)
                canvas.drawRoundRect(margin, y, margin + contentW, y + 20f, 4f, 4f, Paint().apply { color = cGreenLight })
                drawEllipsizedCierre(
                    canvas,
                    "✓ Sin faltantes compradores críticos (${notasFalt.joinToString(" • ")}).",
                    margin + 10f,
                    y + 13f,
                    contentW - 20f,
                    TextPaint(pBold).apply { color = cGreen; textSize = 7.6f }
                )
                y += 28f
            }

            // 5B. TODOS LOS CLIENTES VISITADOS EN RIESGO O CAÍDA FUERTE (≥25% O SIN COMPRA SIENDO COMPRADORES)
            if (alertasCriticasTodas.isNotEmpty()) {
                val segCols = listOf(
                    Triple("DÍA", margin + 6f, 44f),
                    Triple("CLIENTE / ESTABLECIMIENTO", margin + 50f, 276f),
                    Triple("ESTADO", margin + 326f, 114f),
                    Triple("VENTA DÍA", margin + 440f, 100f)
                )
                fun drawSegHead() {
                    val titSeg = "VISITADOS EN RIESGO O CAÍDA FUERTE ≥25% (${alertasCriticasTodas.size})"
                    canvas.drawRect(margin, y, margin + contentW, y + 18f, Paint().apply { color = android.graphics.Color.rgb(255, 243, 224) })
                    drawEllipsizedCierre(canvas, titSeg, margin + 8f, y + 12.2f, contentW - 16f, TextPaint(pBold).apply { textSize = 7.5f; color = cOrange })
                    y += 18f
                    drawTableHeader(cInk, segCols)
                }
                ensureSpace(60f)
                drawSegHead()

                alertasCriticasTodas.forEachIndexed { idx, al ->
                    val v = al.item
                    val subHist = buildComportamientoTextoPdf(v.comportamiento)
                    val histColor = colorComportamientoSem(v.comportamiento)
                    val subLayout = subHist?.let {
                        buildStaticLayoutCierre(
                            it,
                            TextPaint(pMuted).apply {
                                textSize = 7.1f
                                color = histColor
                                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                            },
                            (contentW - 32f).toInt()
                        )
                    }
                    val baseH = 18.5f
                    val totalH = baseH + (subLayout?.let { it.height + 5.5f } ?: 0f)
                    if (ensureSpace(totalH + 3f)) drawSegHead()

                    val bgRow = when (v.comportamiento?.nivel) {
                        NivelComportamientoPdf.RIESGO -> android.graphics.Color.rgb(255, 245, 245)
                        else -> if (idx % 2 == 0) android.graphics.Color.rgb(255, 249, 240) else android.graphics.Color.WHITE
                    }
                    canvas.drawRect(margin, y, margin + contentW, y + totalH, Paint().apply { color = bgRow })

                    val ty = y + 12.8f
                    canvas.drawText(al.diaCorto.uppercase(), segCols[0].second, ty, TextPaint(pBold).apply { textSize = 7.6f; color = histColor })
                    drawEllipsizedCierre(canvas, v.cliente, segCols[1].second, ty, segCols[1].third - 6f, pBold)
                    val estColor = if (v.estado == "VENTA") cOrange else cRed
                    drawEllipsizedCierre(canvas, v.estado, segCols[2].second, ty, segCols[2].third - 4f, TextPaint(pBold).apply { textSize = 7.4f; color = estColor })
                    drawEllipsizedCierre(canvas, nf.format(v.monto), segCols[3].second, ty, segCols[3].third - 4f, pBold)

                    if (subLayout != null) {
                        canvas.save()
                        canvas.translate(margin + 24f, y + baseH)
                        subLayout.draw(canvas)
                        canvas.restore()
                    }
                    y += totalH
                    canvas.drawLine(margin, y, margin + contentW, y, pLine)
                }

                if (bajasModeradasCount > 0) {
                    val notaTxt = "Además: $bajasModeradasCount cliente(s) con baja moderada (-15% a -24%) — ver detalle en el PDF de cada día."
                    val notaLay = buildStaticLayoutCierre(notaTxt, TextPaint(pMuted).apply { textSize = 7.0f }, (contentW - 16f).toInt())
                    ensureSpace(notaLay.height + 10f)
                    canvas.drawRect(margin, y, margin + contentW, y + notaLay.height + 7f, Paint().apply { color = cCardBg })
                    canvas.save()
                    canvas.translate(margin + 8f, y + 3.5f)
                    notaLay.draw(canvas)
                    canvas.restore()
                    y += notaLay.height + 7f
                }
                y += 12f
            }
        }
    }

    // 5. DESGLOSE DE GASTOS SEMANALES
    if (state.todosLosGastosSemana.isNotEmpty()) {
        drawSectionBanner("DESGLOSE DE GASTOS SEMANALES (${state.todosLosGastosSemana.size})", cRed)
        val gastoCols = listOf(
            Triple("FECHA", margin + 6f, 64f),
            Triple("CATEGORÍA", margin + 70f, 126f),
            Triple("DESCRIPCIÓN", margin + 196f, 254f),
            Triple("MONTO", margin + 450f, 90f)
        )
        fun drawGastosHead() = drawTableHeader(cInk, gastoCols)
        ensureSpace(44f)
        drawGastosHead()

        state.todosLosGastosSemana.sortedBy { it.fecha }.forEachIndexed { idx, gasto ->
            val descLayout = buildStaticLayoutCierre(
                gasto.descripcion.ifBlank { "Sin descripción" },
                TextPaint(pText).apply { textSize = 8.0f },
                (gastoCols[2].third - 8f).toInt()
            )
            val rowH = kotlin.math.max(19f, descLayout.height + 8f)
            if (ensureSpace(rowH + 3f)) drawGastosHead()

            val bg = if (idx % 2 == 0) android.graphics.Color.WHITE else cCardBg
            canvas.drawRect(margin, y, margin + contentW, y + rowH, Paint().apply { color = bg })
            val ty = y + 12.5f
            canvas.drawText(dfDiaFecha.format(Date(gasto.fecha)), gastoCols[0].second, ty, pText)
            drawEllipsizedCierre(canvas, gasto.categoria.uppercase(), gastoCols[1].second, ty, gastoCols[1].third - 6f, TextPaint(pBold).apply { textSize = 7.6f; color = cRedDark })
            canvas.save()
            canvas.translate(gastoCols[2].second, y + 4.5f)
            descLayout.draw(canvas)
            canvas.restore()
            drawEllipsizedCierre(canvas, "-${nf.format(gasto.monto)}", gastoCols[3].second, ty, gastoCols[3].third - 4f, TextPaint(pBold).apply { color = cRed })
            y += rowH
            canvas.drawLine(margin, y, margin + contentW, y, pLine)
        }

        ensureSpace(22f)
        canvas.drawRect(margin, y, margin + contentW, y + 20f, Paint().apply { color = cRedLight })
        canvas.drawText("TOTAL GASTOS DE LA SEMANA", gastoCols[0].second, y + 13.2f, TextPaint(pBold).apply { color = cRedDark })
        drawEllipsizedCierre(canvas, "-${nf.format(state.totalGastosSemana)}", gastoCols[3].second, y + 13.2f, gastoCols[3].third - 4f, TextPaint(pBold).apply { color = cRed })
        y += 22f
    }

    drawFooter(canvas, currentPageNumber, includeQr = currentPageNumber == 1)
    pdfDocument.finishPage(page)

    val safeRuta = state.rutaNombre.replace(Regex("[^A-Za-z0-9_-]"), "").ifBlank { "Ruta" }
    val file = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "Estadisticas_${safeRuta}.pdf")
    FileOutputStream(file).use { pdfDocument.writeTo(it) }
    pdfDocument.close()
    return file
}
