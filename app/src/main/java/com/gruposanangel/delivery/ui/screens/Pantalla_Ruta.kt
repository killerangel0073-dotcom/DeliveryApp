package com.gruposanangel.delivery.ui.screens

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.google.firebase.auth.FirebaseAuth
import com.gruposanangel.delivery.R
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.VentaRepository
import com.gruposanangel.delivery.data.*
import com.gruposanangel.delivery.ui.theme.*
import com.gruposanangel.delivery.utilidades.MedidorDeMetaPremium
import com.gruposanangel.delivery.utilidades.PreferenciasMetas
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*

data class TicketVenta(
    val id: String,
    val cliente: String,
    val total: Double,
    val fecha: Date,
    val sincronizado: Boolean,
    val fotoCliente: String = "",
    val estado: String = "pagada",
    val intentosSync: Int = 0,
    val ultimoError: String? = null
)

private fun abreviarNombreRutaDisplay(nombre: String, enMayusculas: Boolean = false): String {
    val abreviado = nombre.trim().replace(
        Regex("\\bsupervisor(?:a|es)?\\b", RegexOption.IGNORE_CASE),
        "Super"
    )
    return if (enMayusculas) abreviado.uppercase() else abreviado
}

@Composable
fun PaginaVentaScreen(
    navController: NavController,
    ventaRepository: VentaRepository,
    isAdminOverride: Boolean? = null
) {
    val context = LocalContext.current
    val db = AppDatabase.getDatabase(context)
    val repoUsuario = RepositoryUsuario(FirebaseDataSource(), db.usuarioDao())
    val viewModel: VentaViewModel = viewModel(
        factory = VentaViewModelFactory(
            repositoryInventario = RepositoryInventario(
                FirebaseDataSource(),
                db.productoDao(),
                db.VentaDao(),
                db.movimientoInventarioDao()
            ),
            ventaRepository = ventaRepository,
            repositoryUsuario = repoUsuario,
            clienteDao = db.clienteDao(),
            context = context
        )
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isDark = ThemeConfig.isActuallyDark

    // Solo conservar fecha/vendedor/pestaña al entrar a un detalle (ticket, cliente o venta) y regresar;
    // al cambiar a cualquier otra pantalla principal se reinicia a Hoy + TODAS + Faltan.
    var preservarAlSalir by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            if (!preservarAlSalir) {
                viewModel.resetearSeleccionCompleta()
            }
        }
    }

    // 🔥 SINCRONIZAR CON EL MODO (ADMIN/RUTA) DE LA PANTALLA PRINCIPAL
    LaunchedEffect(isAdminOverride) {
        if (isAdminOverride != null) {
            viewModel.sobreescribirAdmin(isAdminOverride)
            viewModel.sincronizarVentasDia(FirebaseAuth.getInstance().currentUser?.uid ?: "")
        }
    }

    DeliveryTheme(darkTheme = isDark) {
        PaginaVentaContent(
            uiState = uiState,
            onTicketClick = { ticketId ->
                preservarAlSalir = true
                navController.navigate("detalle_venta_admin/$ticketId")
            },
            onClienteDetalleClick = { clienteId ->
                if (clienteId.isNotBlank()) {
                    preservarAlSalir = true
                    navController.navigate("detalle_cliente/$clienteId?origen=Ruta")
                }
            },
            onVenderClienteClick = { clienteId ->
                if (clienteId.isNotBlank()) {
                    preservarAlSalir = true
                    val adminFlag = isAdminOverride ?: false
                    navController.navigate("pantalla_ventas/$clienteId?isAdminOverride=$adminFlag")
                }
            },
            onFiltroRutaChanged = { viewModel.cambiarFiltroRuta(it) },
            onFiltroEstadoChanged = { filtro, esManual -> viewModel.cambiarFiltroEstadoRuta(filtro, esManual) },
            onDateRangeSelected = { inicio, fin -> viewModel.actualizarRangoFechas(inicio, fin) }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PaginaVentaContent(
    uiState: VentaUiState,
    onTicketClick: (String) -> Unit,
    onClienteDetalleClick: (String) -> Unit = {},
    onVenderClienteClick: (String) -> Unit = {},
    onFiltroRutaChanged: (String) -> Unit,
    onFiltroEstadoChanged: (FiltroEstadoRuta, Boolean) -> Unit = { _, _ -> },
    onDateRangeSelected: (Long, Long) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val isDark = LocalIsDarkTheme.current
    val listState = rememberLazyListState()
    val fmtMoneda = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-MX")) }
    val fmtHora = remember { SimpleDateFormat("hh:mm a", Locale.forLanguageTag("es-MX")) }
    val prefs = remember { PreferenciasMetas(context) }
    val (_, cliTarget) = remember { prefs.obtenerValores(6500.0, 30) }

    val analisis = uiState.analisisRuta
    val totalPeriodo = uiState.totalVentaPeriodo
    val visitasPeriodo = uiState.visitasCount
    val filtroEstado = uiState.filtroEstadoRuta

    var showDatePicker by remember { mutableStateOf(false) }
    var mostrarBuscador by remember { mutableStateOf(false) }
    var busqueda by remember { mutableStateOf("") }

    // Scroll suave al inicio cuando cambia la ruta o el rango de fechas
    LaunchedEffect(uiState.filtroRutaAdmin, uiState.fechaInicio, uiState.fechaFin) {
        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
            listState.animateScrollToItem(0)
        }
    }

    // Si hoy no hay itinerario programado (ej. domingo) pero sí hay ventas/extras, mostrar TODOS automáticamente
    LaunchedEffect(analisis.cargando, analisis.programadosCount, analisis.clientes.size, uiState.usuarioSeleccionoFiltroEstado) {
        if (!uiState.usuarioSeleccionoFiltroEstado && !analisis.cargando) {
            if (analisis.programadosCount == 0 && analisis.clientes.isNotEmpty()) {
                onFiltroEstadoChanged(FiltroEstadoRuta.TODOS, false)
            } else if (analisis.faltanCount > 0 && filtroEstado != FiltroEstadoRuta.FALTAN) {
                onFiltroEstadoChanged(FiltroEstadoRuta.FALTAN, false)
            }
        }
    }

    // Si estaba en EXTRAS y al cambiar de ruta/fecha ya no hay extras, volver a FALTAN o TODOS
    LaunchedEffect(analisis.extrasCount, filtroEstado) {
        if (filtroEstado == FiltroEstadoRuta.EXTRAS && analisis.extrasCount == 0) {
            onFiltroEstadoChanged(
                if (analisis.faltanCount > 0) FiltroEstadoRuta.FALTAN else FiltroEstadoRuta.TODOS,
                false
            )
        }
    }

    val clientesFiltrados = remember(analisis.clientes, filtroEstado, busqueda) {
        val porEstado = when (filtroEstado) {
            FiltroEstadoRuta.FALTAN -> analisis.clientes.filter { it.estado == EstadoClienteRuta.PENDIENTE }
            FiltroEstadoRuta.VENDIDOS -> analisis.clientes.filter { it.estado == EstadoClienteRuta.VENDIDO }
            FiltroEstadoRuta.SIN_VENTA -> analisis.clientes.filter { it.estado == EstadoClienteRuta.SIN_VENTA }
            FiltroEstadoRuta.EXTRAS -> analisis.clientes.filter { it.estado == EstadoClienteRuta.EXTRA }
            FiltroEstadoRuta.TODOS -> analisis.clientes
        }
        val q = busqueda.trim()
        if (q.isEmpty()) porEstado
        else porEstado.filter {
            it.nombreNegocio.contains(q, ignoreCase = true) ||
                it.nombreDueno.contains(q, ignoreCase = true) ||
                it.rutaNombre.contains(q, ignoreCase = true)
        }
    }

    val esDiaPasado = remember(uiState.fechaFin) {
        val inicioHoy = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        uiState.fechaFin in 1L until inicioHoy
    }

    val routeAmbient = rememberInfiniteTransition(label = "rutaAmbientPulse")
    val livePulseAlpha by routeAmbient.animateFloat(
        initialValue = 0.40f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "rutaLivePulse"
    )

    com.gruposanangel.delivery.ui.components.DelisaDateRangePickerSheet(
        show = showDatePicker,
        onDismissRequest = { showDatePicker = false },
        initialStartDateMillis = uiState.fechaInicio,
        initialEndDateMillis = uiState.fechaFin,
        titulo = "FILTRAR POR FECHA",
        onDateRangeSelected = onDateRangeSelected
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // ✨ Selector de rutas para Admin: pista opaca + píldora deslizante acelerada por GPU
        if (uiState.mostrarFiltrosAdmin && uiState.rutasDisponibles.isNotEmpty()) {
            val totalRutas = uiState.rutasDisponibles.size
            val indexSeleccionado = uiState.rutasDisponibles
                .indexOf(uiState.filtroRutaAdmin ?: "TODAS")
                .coerceIn(0, (totalRutas - 1).coerceAtLeast(0))
            val indicatorFraction by animateFloatAsState(
                targetValue = indexSeleccionado.toFloat(),
                animationSpec = spring(
                    dampingRatio = 0.72f,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "routeIndicatorFraction"
            )
            val trackBg = if (isDark) Color(0xFF1E2026) else Color(0xFFECEEF2)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 6.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    shape = RoundedCornerShape(15.dp),
                    color = trackBg,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(3.dp)
                    ) {
                        // Píldora activa 100% opaca con desplazamiento GPU (sin artefacto rectangular ni relayout)
                        Surface(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(1f / totalRutas)
                                .graphicsLayer {
                                    translationX = indicatorFraction * size.width
                                }
                                .shadow(
                                    elevation = 5.dp,
                                    shape = RoundedCornerShape(12.dp),
                                    ambientColor = DelisaRed.copy(alpha = 0.50f),
                                    spotColor = DelisaRed.copy(alpha = 0.50f)
                                ),
                            shape = RoundedCornerShape(12.dp),
                            color = DelisaRed
                        ) {}

                        Row(modifier = Modifier.fillMaxSize()) {
                            uiState.rutasDisponibles.forEachIndexed { index, ruta ->
                                val isSelected = index == indexSeleccionado
                                val textColor by animateColorAsState(
                                    targetValue = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                    animationSpec = tween(200),
                                    label = "routeTextColor"
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = {
                                                if (!isSelected) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    onFiltroRutaChanged(ruta)
                                                }
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = abreviarNombreRutaDisplay(ruta, enMayusculas = true),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (isSelected) FontWeight.Black else FontWeight.Bold,
                                        color = textColor,
                                        fontSize = 9.5.sp,
                                        letterSpacing = 0.3.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(horizontal = 3.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 🎯 Meta Inteligente del día/periodo (sin caer a metas fijas antiguas)
        val metaInteligente = uiState.metaInteligentePeriodo?.takeIf { it > 0.0 }
        val metaCalculando = !uiState.metaInteligenteCargada
        val metaMostrar = when {
            metaCalculando -> 0.0
            metaInteligente != null -> metaInteligente
            else -> 0.0
        }

        val totalClientesReal = if (analisis.programadosCount > 0) {
            analisis.programadosCount
        } else {
            cliTarget * uiState.numDiasFiltro
        }
        val visitadosReal = if (analisis.programadosCount > 0) {
            analisis.visitadosDelDiaCount
        } else {
            visitasPeriodo
        }

        val cascadeContextKey = "${uiState.filtroRutaAdmin}_${uiState.fechaInicio}_${uiState.fechaFin}_${filtroEstado.name}"

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. Medidor de Meta Inteligente
            item(key = "medidor_meta") {
                MedidorDeMetaPremium(
                    metaDelDia = metaMostrar,
                    totalClientes = totalClientesReal,
                    clientesVisitados = visitadosReal,
                    avance = totalPeriodo,
                    numDias = uiState.numDiasFiltro,
                    isLoading = uiState.cargandoDashboard,
                    onUpdateMeta = null,
                    onUpdateClientes = null,
                    permitirEditarMeta = false,
                    onCalendarClick = { showDatePicker = true },
                    fechaInicio = uiState.fechaInicio,
                    fechaFin = uiState.fechaFin,
                    esMetaInteligente = metaInteligente != null,
                    metaCalculando = metaCalculando
                )
            }

            // 2. Franja de Itinerario + Botón buscar animado
            item(key = "franja_itinerario") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        shadowElevation = 1.dp
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(DelisaRed.copy(alpha = if (isDark) 0.18f else 0.10f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.AltRoute,
                                        contentDescription = null,
                                        tint = DelisaRed,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                val etiquetaTexto = abreviarNombreRutaDisplay(
                                    analisis.etiquetaItinerario.ifBlank {
                                        if (analisis.cargando) "Analizando ruta..." else "Ruta del día"
                                    }
                                )
                                AnimatedContent(
                                    targetState = etiquetaTexto,
                                    transitionSpec = {
                                        (fadeIn(tween(220)) + slideInVertically { it / 3 })
                                            .togetherWith(fadeOut(tween(150)) + slideOutVertically { -it / 3 })
                                    },
                                    modifier = Modifier.weight(1f, fill = false),
                                    label = "etiquetaItinerarioAnim"
                                ) { texto ->
                                    Text(
                                        text = texto,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (analisis.cargando) {
                                    Spacer(Modifier.width(6.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(DelisaRed.copy(alpha = livePulseAlpha))
                                    )
                                }
                            }

                            val searchBtnBg by animateColorAsState(
                                targetValue = if (mostrarBuscador) DelisaRed.copy(alpha = 0.14f) else Color.Transparent,
                                animationSpec = tween(200),
                                label = "searchBtnBg"
                            )
                            Surface(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    mostrarBuscador = !mostrarBuscador
                                    if (!mostrarBuscador) busqueda = ""
                                },
                                shape = CircleShape,
                                color = searchBtnBg,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    AnimatedContent(
                                        targetState = mostrarBuscador,
                                        transitionSpec = {
                                            (fadeIn(tween(180)) + scaleIn(initialScale = 0.7f))
                                                .togetherWith(fadeOut(tween(120)) + scaleOut(targetScale = 0.7f))
                                        },
                                        label = "searchIconToggle"
                                    ) { abierto ->
                                        Icon(
                                            imageVector = if (abierto) Icons.Default.Close else Icons.Default.Search,
                                            contentDescription = "Buscar tienda",
                                            tint = if (abierto) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = mostrarBuscador,
                        enter = expandVertically(spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(200)),
                        exit = shrinkVertically(tween(180)) + fadeOut(tween(150))
                    ) {
                        OutlinedTextField(
                            value = busqueda,
                            onValueChange = { busqueda = it },
                            placeholder = { Text("Buscar tienda, dueño o ruta...", fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Default.Search, null, tint = DelisaRed, modifier = Modifier.size(18.dp)) },
                            trailingIcon = {
                                AnimatedVisibility(
                                    visible = busqueda.isNotEmpty(),
                                    enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.7f),
                                    exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.7f)
                                ) {
                                    IconButton(onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        busqueda = ""
                                    }) {
                                        Icon(Icons.Default.Clear, null, modifier = Modifier.size(18.dp))
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surface,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                                focusedBorderColor = DelisaRed,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                cursorColor = DelisaRed
                            )
                        )
                    }
                }
            }

            // 3. Resumen rápido por ruta cuando Admin está en "TODAS"
            if (uiState.mostrarFiltrosAdmin && uiState.filtroRutaAdmin == null && analisis.resumenPorRuta.size > 1) {
                item(key = "resumen_por_ruta_admin") {
                    val cols = when {
                        analisis.resumenPorRuta.size <= 3 -> analisis.resumenPorRuta.size
                        analisis.resumenPorRuta.size == 4 -> 2
                        else -> 3
                    }
                    val filas = analisis.resumenPorRuta.chunked(cols)
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem()
                    ) {
                        filas.forEach { fila ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                fila.forEach { r ->
                                    ResumenRutaAdminMiniCard(
                                        resumen = r,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onFiltroRutaChanged(r.rutaNombre)
                                        }
                                    )
                                }
                                repeat(cols - fila.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            // 4. Barra sticky de filtros por estado (Default: FALTAN) distribuida en todo el ancho horizontal
            stickyHeader(key = "sticky_filtros_estado") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(vertical = 4.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        ChipFiltroRuta(
                            label = "Faltan",
                            count = analisis.faltanCount,
                            selected = filtroEstado == FiltroEstadoRuta.FALTAN,
                            accentColor = DelisaRed,
                            modifier = Modifier.weight(1f),
                            onClick = { onFiltroEstadoChanged(FiltroEstadoRuta.FALTAN, true) }
                        )
                        ChipFiltroRuta(
                            label = "Vendidos",
                            count = analisis.vendidosCount,
                            selected = filtroEstado == FiltroEstadoRuta.VENDIDOS,
                            accentColor = DelisaGreenDark,
                            modifier = Modifier.weight(1f),
                            onClick = { onFiltroEstadoChanged(FiltroEstadoRuta.VENDIDOS, true) }
                        )
                        ChipFiltroRuta(
                            label = "Sin venta",
                            count = analisis.sinVentaCount,
                            selected = filtroEstado == FiltroEstadoRuta.SIN_VENTA,
                            accentColor = WarningOrange,
                            modifier = Modifier.weight(1f),
                            onClick = { onFiltroEstadoChanged(FiltroEstadoRuta.SIN_VENTA, true) }
                        )
                        if (analisis.extrasCount > 0) {
                            ChipFiltroRuta(
                                label = "Extras",
                                count = analisis.extrasCount,
                                selected = filtroEstado == FiltroEstadoRuta.EXTRAS,
                                accentColor = Color(0xFF3949AB),
                                modifier = Modifier.weight(1f),
                                onClick = { onFiltroEstadoChanged(FiltroEstadoRuta.EXTRAS, true) }
                            )
                        }
                        ChipFiltroRuta(
                            label = "Todos",
                            count = analisis.clientes.size,
                            selected = filtroEstado == FiltroEstadoRuta.TODOS,
                            accentColor = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                            onClick = { onFiltroEstadoChanged(FiltroEstadoRuta.TODOS, true) }
                        )
                    }
                }
            }

            // 5. Estado de carga (Skeleton Shimmer + píldora luminosa) o lista de clientes
            if (uiState.cargandoDashboard || (analisis.cargando && analisis.clientes.isEmpty())) {
                item(key = "loading_ruta_pill") {
                    RutaSincronizandoPill()
                }
                items(4, key = { "skeleton_ruta_$it" }) { idx ->
                    SkeletonCardClienteRuta(
                        modifier = Modifier.animateItem(),
                        delayIndex = idx
                    )
                }
            } else if (clientesFiltrados.isEmpty()) {
                item(key = "empty_estado") {
                    EstadoVacioRutaCard(
                        filtroEstado = filtroEstado,
                        busqueda = busqueda,
                        programados = analisis.programadosCount,
                        vendidos = analisis.vendidosCount,
                        onVerTodos = {
                            busqueda = ""
                            onFiltroEstadoChanged(FiltroEstadoRuta.TODOS, true)
                        }
                    )
                }
            } else if (filtroEstado == FiltroEstadoRuta.TODOS) {
                val grupos = clientesFiltrados.groupBy { it.estado }
                val ordenEstados = listOf(
                    EstadoClienteRuta.PENDIENTE,
                    EstadoClienteRuta.SIN_VENTA,
                    EstadoClienteRuta.VENDIDO,
                    EstadoClienteRuta.EXTRA
                )
                var globalIndex = 0
                ordenEstados.forEach { est ->
                    val listaGrupo = grupos[est].orEmpty()
                    if (listaGrupo.isNotEmpty()) {
                        item(key = "sec_${est.name}") {
                            val (tituloSec, colorSec) = when (est) {
                                EstadoClienteRuta.PENDIENTE -> (if (esDiaPasado) "NO VISITADOS (${listaGrupo.size})" else "FALTAN POR VISITAR (${listaGrupo.size})") to DelisaRed
                                EstadoClienteRuta.SIN_VENTA -> "PASÓ SIN VENTA (${listaGrupo.size})" to WarningOrange
                                EstadoClienteRuta.VENDIDO -> "VENDIDOS (${listaGrupo.size})" to DelisaGreenDark
                                EstadoClienteRuta.EXTRA -> "FUERA DE ITINERARIO (${listaGrupo.size})" to Color(0xFF3949AB)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateItem()
                                    .padding(top = 6.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(colorSec)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = tituloSec,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = 0.9.sp,
                                    color = colorSec
                                )
                                Spacer(Modifier.width(8.dp))
                                HorizontalDivider(
                                    modifier = Modifier.weight(1f),
                                    color = colorSec.copy(alpha = 0.22f)
                                )
                            }
                        }
                        val baseIdx = globalIndex
                        globalIndex += listaGrupo.size
                        itemsIndexed(listaGrupo, key = { _, item -> "all_${item.keyUnica}" }) { idx, item ->
                            RutaCascadeWrapper(
                                key = "${cascadeContextKey}_${item.keyUnica}",
                                index = baseIdx + idx,
                                modifier = Modifier.animateItem()
                            ) {
                                CardClienteRutaAnalisis(
                                    item = item,
                                    mostrarRutaBadge = analisis.esVistaTodasRutas,
                                    esDiaPasado = esDiaPasado,
                                    fmtMoneda = fmtMoneda,
                                    fmtHora = fmtHora,
                                    onCardClick = {
                                        if (!item.ultimoTicketId.isNullOrBlank()) {
                                            onTicketClick(item.ultimoTicketId)
                                        } else {
                                            onClienteDetalleClick(item.clienteId)
                                        }
                                    },
                                    onVenderClick = { onVenderClienteClick(item.clienteId) }
                                )
                            }
                        }
                    }
                }
            } else {
                itemsIndexed(clientesFiltrados, key = { _, item -> item.keyUnica }) { idx, item ->
                    RutaCascadeWrapper(
                        key = "${cascadeContextKey}_${item.keyUnica}",
                        index = idx,
                        modifier = Modifier.animateItem()
                    ) {
                        CardClienteRutaAnalisis(
                            item = item,
                            mostrarRutaBadge = analisis.esVistaTodasRutas,
                            esDiaPasado = esDiaPasado,
                            fmtMoneda = fmtMoneda,
                            fmtHora = fmtHora,
                            onCardClick = {
                                if (!item.ultimoTicketId.isNullOrBlank()) {
                                    onTicketClick(item.ultimoTicketId)
                                } else {
                                    onClienteDetalleClick(item.clienteId)
                                }
                            },
                            onVenderClick = { onVenderClienteClick(item.clienteId) }
                        )
                    }
                }
            }
        }

        // Resumen inferior compacto con avance de ruta + recaudado (animado)
        AnimatedVisibility(
            visible = !uiState.cargandoDashboard,
            enter = slideInVertically(
                animationSpec = spring(dampingRatio = 0.80f, stiffness = Spring.StiffnessMediumLow),
                initialOffsetY = { it / 2 }
            ) + fadeIn(tween(240)),
            exit = slideOutVertically { it / 2 } + fadeOut(tween(180))
        ) {
            ResumenVentasCard(
                visitados = visitadosReal,
                programados = analisis.programadosCount,
                vendidos = analisis.vendidosCount + analisis.clientes.count { it.estado == EstadoClienteRuta.EXTRA && it.ventaPeriodo > 0.0 },
                faltan = analisis.faltanCount,
                total = totalPeriodo,
                fmt = fmtMoneda
            )
        }
    }
}

@Composable
private fun RutaCascadeWrapper(
    key: Any,
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val isPreview = LocalInspectionMode.current
    var visible by remember(key) { mutableStateOf(isPreview || index >= 9) }
    LaunchedEffect(key) {
        if (!visible) {
            delay((index * 28L).coerceAtMost(210L))
            visible = true
        }
    }
    val itemAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "rutaItemAlpha"
    )
    val itemOffsetY by animateFloatAsState(
        targetValue = if (visible) 0f else 18f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
        label = "rutaItemOffsetY"
    )

    Box(
        modifier = modifier.graphicsLayer {
            alpha = itemAlpha
            translationY = itemOffsetY
        }
    ) {
        content()
    }
}

@Composable
private fun ResumenRutaAdminMiniCard(
    resumen: ResumenRutaChipUi,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.95f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
        label = "miniRutaScale"
    )
    val completada = resumen.faltan == 0 && resumen.programados > 0
    val accentColor = if (completada) DelisaGreenDark else DelisaRed
    val progressTarget = if (resumen.programados > 0) {
        (resumen.visitados.toFloat() / resumen.programados.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val animatedProgress by animateFloatAsState(
        targetValue = progressTarget,
        animationSpec = tween(650, easing = FastOutSlowInEasing),
        label = "miniRutaProgress"
    )

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
        },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (completada) DelisaGreenDark.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        ),
        shadowElevation = if (isPressed) 4.dp else 1.5.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 11.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = abreviarNombreRutaDisplay(resumen.rutaNombre),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "${resumen.visitados}/${resumen.programados}",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = accentColor,
                    maxLines = 1
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatearMontoCortoPdf(resumen.ventaTotal),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Black,
                    color = DelisaRed,
                    maxLines = 1
                )
                Text(
                    text = if (completada) "Lista ✓" else "${resumen.faltan} faltan",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (completada) DelisaGreenDark else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            // Micro barra de avance por ruta
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedProgress)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(accentColor)
                )
            }
        }
    }
}

@Composable
private fun RutaSincronizandoPill() {
    val isDark = LocalIsDarkTheme.current
    val infinite = rememberInfiniteTransition(label = "rutaSyncPill")
    val beamAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rutaSyncBeam"
    )
    val beamColors = remember {
        listOf(
            Color.Transparent,
            DelisaRed.copy(alpha = 0.35f),
            DelisaRed,
            Color(0xFFFFB74D),
            Color.White.copy(alpha = 0.9f),
            DelisaRed,
            Color.Transparent,
            Color.Transparent
        )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(DelisaRed.copy(alpha = 0.25f))
        ) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        rotationZ = beamAngle
                        scaleX = 3.2f
                        scaleY = 3.2f
                    }
                    .background(Brush.sweepGradient(beamColors))
            )
            Surface(
                modifier = Modifier.padding(1.8.dp),
                shape = CircleShape,
                color = if (isDark) Color(0xFF181A20) else Color.White
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.AltRoute,
                        contentDescription = null,
                        tint = DelisaRed,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "Cargando itinerario de ruta...",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun SkeletonCardClienteRuta(
    modifier: Modifier = Modifier,
    delayIndex: Int = 0
) {
    val infinite = rememberInfiniteTransition(label = "rutaSkeleton_$delayIndex")
    val shimmerAlpha by infinite.animateFloat(
        initialValue = 0.22f,
        targetValue = 0.56f,
        animationSpec = infiniteRepeatable(
            animation = tween(850, delayMillis = (delayIndex * 90).coerceAtMost(270), easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "rutaSkeletonAlpha"
    )
    val barColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = shimmerAlpha)

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(barColor)
                )
                Spacer(Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.68f)
                            .height(14.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(barColor)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.45f)
                            .height(11.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(barColor)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.36f)
                            .height(10.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(barColor)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(barColor)
                )
            }

            HorizontalDivider(
                thickness = 0.75.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                repeat(6) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(22.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(barColor)
                    )
                }
            }
        }
    }
}

@Composable
private fun ChipFiltroRuta(
    label: String,
    count: Int,
    selected: Boolean,
    accentColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.93f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
        label = "chipScale"
    )
    val bgColor by animateColorAsState(
        targetValue = if (selected) accentColor else MaterialTheme.colorScheme.surface,
        animationSpec = tween(200),
        label = "chipBg"
    )
    val labelColor by animateColorAsState(
        targetValue = if (selected) Color.White.copy(alpha = 0.94f) else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(200),
        label = "chipLabel"
    )
    val countColor by animateColorAsState(
        targetValue = if (selected) Color.White else accentColor,
        animationSpec = tween(200),
        label = "chipCount"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) accentColor else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        animationSpec = tween(200),
        label = "chipBorder"
    )
    val elev by animateDpAsState(
        targetValue = if (selected) 5.dp else 0.dp,
        animationSpec = tween(200),
        label = "chipElev"
    )

    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        interactionSource = interactionSource,
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = elev,
                shape = RoundedCornerShape(14.dp),
                ambientColor = accentColor.copy(alpha = 0.45f),
                spotColor = accentColor.copy(alpha = 0.45f)
            ),
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            AnimatedContent(
                targetState = count,
                transitionSpec = {
                    val dir = if (targetState >= initialState) 1 else -1
                    (slideInVertically { dir * it / 2 } + fadeIn(tween(180)))
                        .togetherWith(slideOutVertically { -dir * it / 2 } + fadeOut(tween(140)))
                },
                label = "chipCountAnim"
            ) { c ->
                Text(
                    text = c.toString(),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Black,
                    color = countColor,
                    maxLines = 1,
                    softWrap = false
                )
            }
            Text(
                text = label,
                fontSize = 10.sp,
                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
                color = labelColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun EstadoVacioRutaCard(
    filtroEstado: FiltroEstadoRuta,
    busqueda: String,
    programados: Int,
    vendidos: Int,
    onVerTodos: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val isPreview = LocalInspectionMode.current
    var visible by remember(filtroEstado, busqueda) { mutableStateOf(isPreview) }
    LaunchedEffect(filtroEstado, busqueda) { visible = true }

    val cardScale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.94f,
        animationSpec = spring(dampingRatio = 0.70f, stiffness = Spring.StiffnessMediumLow),
        label = "emptyCardScale"
    )
    val cardAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(240),
        label = "emptyCardAlpha"
    )

    val rutaCompletada = filtroEstado == FiltroEstadoRuta.FALTAN && programados > 0 && busqueda.isBlank()
    val infinite = rememberInfiniteTransition(label = "emptyHalo")
    val haloScale by infinite.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "emptyHaloScale"
    )

    val (icono, titulo, subtitulo) = when {
        busqueda.isNotBlank() -> Triple(
            Icons.Default.SearchOff,
            "Sin coincidencias para \"$busqueda\"",
            "Prueba con otro nombre de negocio o limpia la búsqueda."
        )
        rutaCompletada -> Triple(
            Icons.Rounded.TaskAlt,
            "¡Ruta completada!",
            "Ya visitaste a todos los clientes programados ($vendidos con venta)."
        )
        filtroEstado == FiltroEstadoRuta.FALTAN -> Triple(
            Icons.Rounded.EventAvailable,
            "Sin clientes programados",
            "No hay itinerario asignado para esta fecha."
        )
        filtroEstado == FiltroEstadoRuta.VENDIDOS -> Triple(
            Icons.AutoMirrored.Filled.ReceiptLong,
            "Aún sin ventas registradas",
            "Cuando levantes tu primera venta aparecerá aquí con su comparativa."
        )
        filtroEstado == FiltroEstadoRuta.SIN_VENTA -> Triple(
            Icons.Rounded.ThumbUpOffAlt,
            "Sin visitas en $0",
            "Todos los clientes visitados hasta ahora han comprado."
        )
        else -> Triple(
            Icons.Default.Route,
            "Sin movimientos en este periodo",
            "Selecciona otro filtro o fecha en el calendario."
        )
    }

    val accentIcon = if (rutaCompletada) DelisaGreenDark else DelisaRed

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 20.dp)
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
                alpha = cardAlpha
            },
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (rutaCompletada) DelisaGreenDark.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .graphicsLayer {
                        scaleX = haloScale
                        scaleY = haloScale
                    }
                    .clip(CircleShape)
                    .background(accentIcon.copy(alpha = if (rutaCompletada) 0.14f else 0.08f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icono,
                    contentDescription = null,
                    tint = if (rutaCompletada) DelisaGreenDark else MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                    modifier = Modifier.size(38.dp)
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = titulo,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Black,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = subtitulo,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (filtroEstado != FiltroEstadoRuta.TODOS && (vendidos > 0 || busqueda.isNotBlank())) {
                Spacer(Modifier.height(14.dp))
                Surface(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onVerTodos()
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = DelisaRed.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = "VER TODOS",
                        fontWeight = FontWeight.Black,
                        fontSize = 12.sp,
                        color = DelisaRed,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp)
                    )
                }
            }
        }
    }
}

/**
 * Tarjeta integrada al lenguaje visual de Delisa (`RoundedCornerShape(24.dp)`, superficie limpia,
 * botón de carrito icónico sin texto y footer bancario con Prom. · Meta y tira de últimas 6 visitas).
 */
@Composable
private fun CardClienteRutaAnalisis(
    item: ClienteRutaItemUi,
    mostrarRutaBadge: Boolean,
    esDiaPasado: Boolean = false,
    fmtMoneda: NumberFormat,
    fmtHora: SimpleDateFormat,
    onCardClick: () -> Unit,
    onVenderClick: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.98f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow),
        label = "clienteRutaScale"
    )
    val elevationAnim by animateDpAsState(
        targetValue = if (isPressed) 8.dp else (if (item.estado == EstadoClienteRuta.PENDIENTE) 3.dp else 1.5.dp),
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "clienteRutaElevation"
    )

    val colorIndigoOtroDia = Color(0xFF3949AB)
    val colorMoradoOtraRuta = Color(0xFF7B1FA2)
    val colorTealRecuperado = Color(0xFF00897B)

    // Superficies opacas suaves consistentes con Pantalla_Clientes y PantallaDashboardVendedor
    val fondoCard = when (item.estado) {
        EstadoClienteRuta.PENDIENTE -> MaterialTheme.colorScheme.surface
        EstadoClienteRuta.VENDIDO -> if (isDark) Color(0xFF142119) else Color(0xFFF6FBF7)
        EstadoClienteRuta.SIN_VENTA -> if (isDark) Color(0xFF261E0E) else Color(0xFFFFFBF2)
        EstadoClienteRuta.EXTRA -> if (isDark) Color(0xFF171A29) else Color(0xFFF6F7FD)
    }

    val shadowTint = when (item.estado) {
        EstadoClienteRuta.VENDIDO -> DelisaGreenDark.copy(alpha = 0.25f)
        EstadoClienteRuta.SIN_VENTA -> WarningOrange.copy(alpha = 0.25f)
        EstadoClienteRuta.EXTRA -> colorIndigoOtroDia.copy(alpha = 0.25f)
        EstadoClienteRuta.PENDIENTE -> if (isPressed) DelisaRed.copy(alpha = 0.30f) else Color.Black.copy(alpha = 0.14f)
    }

    val comp = item.comportamiento
    val prom = comp?.promedioConCompra ?: 0.0
    val metaCli = item.metaInteligenteCliente

    // Etiqueta contextual limpia (cuando es PENDIENTE de hoy/futuro usamos el pill unificado de EstadoComercialCliente)
    val mostrarPillUnificado = item.estado == EstadoClienteRuta.PENDIENTE &&
        !esDiaPasado &&
        item.diasProgramadosFaltantes.isEmpty() &&
        item.estadoComercial != null

    val badgeInsight: Pair<String, Color>? = when {
        mostrarPillUnificado -> null
        item.estado == EstadoClienteRuta.SIN_VENTA -> {
            val txt = item.motivoSinVenta?.takeIf { it.isNotBlank() }?.let { "Sin venta · $it" } ?: "Sin venta"
            txt to WarningOrange
        }
        item.estado == EstadoClienteRuta.EXTRA -> {
            val txt = if (item.esDeOtraRuta) {
                "Otra ruta${item.clienteRutaOrigen?.let { " · $it" } ?: ""}"
            } else {
                "Otro día de ruta"
            }
            txt to (if (item.esDeOtraRuta) colorMoradoOtraRuta else colorIndigoOtroDia)
        }
        comp != null && comp.etiqueta.isNotBlank() -> {
            val c = when (comp.nivel) {
                NivelComportamientoPdf.ARRIBA -> DelisaGreenDark
                NivelComportamientoPdf.RECUPERADO -> colorTealRecuperado
                NivelComportamientoPdf.BAJO -> WarningOrange
                NivelComportamientoPdf.RIESGO -> DelisaRed
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            comp.etiqueta to c
        }
        else -> null
    }

    val colorBordeAvatar = if (mostrarPillUnificado) {
        coloresEstadoComercialUi(item.estadoComercial, isDark).accent
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(if (isPressed) 4f else 0f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = elevationAnim,
                shape = RoundedCornerShape(24.dp),
                ambientColor = shadowTint,
                spotColor = shadowTint
            )
            .clip(RoundedCornerShape(24.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = DelisaRed.copy(alpha = 0.10f)),
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onCardClick()
                }
            ),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = fondoCard),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.25f else 0.35f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // --- BLOQUE SUPERIOR: Foto + Identidad + Acción / Monto ---
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Foto redondeada estilo Pantalla_Clientes + número de orden discreto
                Box(modifier = Modifier.size(54.dp)) {
                    AsyncImage(
                        model = item.fotoUrl,
                        contentDescription = null,
                        placeholder = painterResource(R.drawable.repartidor),
                        error = painterResource(R.drawable.repartidor),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(16.dp))
                            .border(
                                width = if (mostrarPillUnificado) 1.8.dp else 1.dp,
                                color = colorBordeAvatar,
                                shape = RoundedCornerShape(16.dp)
                            )
                    )
                    if (item.ordenVisita in 1..998) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(2.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.Black.copy(alpha = 0.68f))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = "#${item.ordenVisita}",
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                }

                Spacer(Modifier.width(12.dp))

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    // Nombre + ícono discreto de estado (como en Pantalla_Clientes)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = item.nombreNegocio,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        when (item.estado) {
                            EstadoClienteRuta.VENDIDO -> {
                                Spacer(Modifier.width(5.dp))
                                Icon(Icons.Default.CheckCircle, null, tint = DelisaGreenDark, modifier = Modifier.size(15.dp))
                            }
                            EstadoClienteRuta.SIN_VENTA -> {
                                Spacer(Modifier.width(5.dp))
                                Icon(Icons.Default.Info, null, tint = WarningOrange, modifier = Modifier.size(15.dp))
                            }
                            else -> Unit
                        }
                    }

                    // Subtítulo limpio: Ruta (en Admin TODAS) · Dueño · Faltó (en multi-día)
                    val subtitulo = buildString {
                        if (mostrarRutaBadge && item.rutaNombre.isNotBlank()) {
                            append(abreviarNombreRutaDisplay(item.rutaNombre))
                        }
                        if (item.nombreDueno.isNotBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append(item.nombreDueno)
                        }
                    }
                    if (subtitulo.isNotEmpty()) {
                        Text(
                            text = subtitulo,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (item.diasProgramadosFaltantes.isNotEmpty()) {
                        Text(
                            text = "Faltó: ${item.diasProgramadosFaltantes.joinToString(", ")}",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = DelisaRed
                        )
                    } else if (mostrarPillUnificado) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 2.dp)
                        ) {
                            EstadoClientePill(
                                estado = item.estadoComercial,
                                texto = item.badgeEstadoComercial,
                                isDark = isDark,
                                compact = true
                            )
                            if (item.diagnosticoComercial.isNotBlank()) {
                                val colorDiag = coloresEstadoComercialUi(item.estadoComercial, isDark).accent
                                Text(
                                    text = item.diagnosticoComercial,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colorDiag,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                            }
                        }
                    } else if (badgeInsight != null) {
                        val (txt, col) = badgeInsight
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(top = 1.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(col)
                            )
                            Text(
                                text = txt,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = col,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(Modifier.width(10.dp))

                // Lado derecho: Botón carrito icónico (sin texto "Vender") o monto cobrado
                when (item.estado) {
                    EstadoClienteRuta.PENDIENTE, EstadoClienteRuta.SIN_VENTA -> {
                        if (item.clienteId.isNotBlank()) {
                            BotonCarritoIconoRuta(onClick = onVenderClick)
                        }
                    }
                    EstadoClienteRuta.VENDIDO, EstadoClienteRuta.EXTRA -> {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = fmtMoneda.format(item.ventaPeriodo),
                                fontSize = 16.5.sp,
                                fontWeight = FontWeight.Black,
                                color = if (item.estado == EstadoClienteRuta.VENDIDO) DelisaRed else colorIndigoOtroDia
                            )
                            Spacer(Modifier.height(2.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                val subHora = when {
                                    item.ticketsCount > 1 -> "${item.ticketsCount} tickets"
                                    item.horaUltimaVisitaMs > 0L -> fmtHora.format(Date(item.horaUltimaVisitaMs))
                                    else -> ""
                                }
                                if (subHora.isNotEmpty()) {
                                    Text(
                                        text = subHora,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                val syncColor = when {
                                    item.sincronizado -> DelisaGreenDark
                                    item.intentosSync > 0 -> WarningOrange
                                    else -> DelisaRed
                                }
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(syncColor)
                                )
                            }
                        }
                    }
                }
            }

            // --- BLOQUE INFERIOR: Intro Gomitas (protagonista) / Prom. · Meta + Tira de las Últimas 6 Visitas ---
            HorizontalDivider(
                thickness = 0.75.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            val notaIntroRuta = limpiarNotaIntroGomitasPdf(item.notaIntroGomitas)
            val esIntroGomitasRuta = item.estado == EstadoClienteRuta.PENDIENTE && notaIntroRuta.isNotBlank()

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (esIntroGomitasRuta) {
                    val introPurple = if (isDark) Color(0xFFCE93D8) else Color(0xFF6A1B9A)
                    val introPurpleSolid = if (isDark) Color(0xFF9C27B0) else Color(0xFF7B1FA2)
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF7B1FA2).copy(alpha = if (isDark) 0.22f else 0.10f),
                        border = BorderStroke(
                            width = 1.dp,
                            color = Color(0xFF7B1FA2).copy(alpha = if (isDark) 0.45f else 0.28f)
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "INTRO GOMITAS",
                                    color = introPurple,
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = 0.5.sp
                                )
                                Text(
                                    text = notaIntroRuta,
                                    color = if (isDark) Color(0xFFF3E5F5) else Color(0xFF4A148C),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (item.montoIntroGomitas > 0.0) {
                                Spacer(Modifier.width(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = introPurpleSolid
                                ) {
                                    Text(
                                        text = formatearMontoCortoPdf(item.montoIntroGomitas),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (esIntroGomitasRuta) {
                            if (metaCli > 0.0) {
                                Text(
                                    text = "Aporte a meta: ${formatearMontoCortoPdf(metaCli)}",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            if (prom > 0.0) {
                                Text(
                                    text = "Prom. ${formatearMontoCortoPdf(prom)}",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (prom > 0.0 && metaCli > 0.0) {
                                Text(
                                    text = "·",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Black,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                )
                            }
                            if (metaCli > 0.0) {
                                Text(
                                    text = "Meta ${formatearMontoCortoPdf(metaCli)}",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            if (prom <= 0.0 && metaCli <= 0.0) {
                                Text(
                                    text = "Sin historial previo",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                                )
                            }
                        }
                    }

                    val etiquetaDerecha = when {
                        esIntroGomitasRuta && comp != null && comp.ultimasVisitas.isNotEmpty() ->
                            "Últ. visitas"
                        esIntroGomitasRuta -> ""
                        item.estado == EstadoClienteRuta.PENDIENTE && item.probabilidadCompraPct != null ->
                            "${item.probabilidadCompraPct}% prob."
                        comp != null && comp.ultimasVisitas.isNotEmpty() ->
                            "Últ. visitas"
                        else -> ""
                    }
                    if (etiquetaDerecha.isNotEmpty()) {
                        Text(
                            text = etiquetaDerecha,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                        )
                    }
                }

                if (comp != null && comp.ultimasVisitas.isNotEmpty()) {
                    TiraVisitasUnificadaUi(
                        slots = comp.ultimasVisitas,
                        isDark = isDark,
                        mostrarPrefijoUlt = false
                    )
                }
            }
        }
    }
}

/**
 * Botón icónico de carrito sin texto, idéntico al lenguaje visual de Pantalla_Clientes.
 */
@Composable
private fun BotonCarritoIconoRuta(onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val cartInteraction = remember { MutableInteractionSource() }
    val isPressed by cartInteraction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.85f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioHighBouncy, stiffness = Spring.StiffnessMedium),
        label = "rutaCartBounce"
    )

    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        shape = RoundedCornerShape(14.dp),
        color = DelisaRed.copy(alpha = if (isPressed) 0.22f else 0.11f),
        border = BorderStroke(1.dp, DelisaRed.copy(alpha = if (isPressed) 0.35f else 0.18f)),
        interactionSource = cartInteraction,
        modifier = Modifier
            .size(44.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Default.ShoppingCart,
                contentDescription = "Levantar venta",
                tint = DelisaRed,
                modifier = Modifier.size(21.dp)
            )
        }
    }
}

@Composable
fun ResumenVentasCard(
    visitados: Int,
    programados: Int,
    vendidos: Int,
    faltan: Int,
    total: Double,
    fmt: NumberFormat
) {
    val sheenTransition = rememberInfiniteTransition(label = "resumenRutaSheen")
    val sheenOffset by sheenTransition.animateFloat(
        initialValue = -0.6f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(3200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "resumenRutaSheenOffset"
    )

    val progresoVisita = if (programados > 0) (visitados.toFloat() / programados.toFloat()).coerceIn(0f, 1f) else 0f
    val animatedVisitaProgress by animateFloatAsState(
        targetValue = progresoVisita,
        animationSpec = tween(700, easing = FastOutSlowInEasing),
        label = "dockProgressAnim"
    )
    val rutaCompleta = programados > 0 && faltan == 0
    val progressColor by animateColorAsState(
        targetValue = if (rutaCompleta) DelisaGreenDark else DelisaRed,
        animationSpec = tween(300),
        label = "dockProgressColor"
    )

    Card(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        modifier = Modifier
            .fillMaxWidth()
            .shadow(18.dp, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Línea superior animada de avance de ruta
            if (programados > 0) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedVisitaProgress)
                            .fillMaxHeight()
                            .background(
                                Brush.horizontalGradient(
                                    listOf(progressColor.copy(alpha = 0.75f), progressColor)
                                )
                            )
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        val sheenBrush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                DelisaRed.copy(alpha = 0.04f),
                                DelisaRed.copy(alpha = 0.10f),
                                DelisaRed.copy(alpha = 0.04f),
                                Color.Transparent
                            ),
                            startX = size.width * (sheenOffset - 0.35f),
                            endX = size.width * (sheenOffset + 0.35f)
                        )
                        drawRect(brush = sheenBrush)
                    }
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = if (programados > 0) "AVANCE DE RUTA" else "PRODUCTIVIDAD",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        )
                        AnimatedContent(
                            targetState = if (programados > 0) "$visitados / $programados" else "$visitados Visitas",
                            transitionSpec = {
                                (slideInVertically { height -> height } + fadeIn()).togetherWith(
                                    slideOutVertically { height -> -height } + fadeOut()
                                )
                            },
                            label = "odometerVisitasRuta"
                        ) { txt ->
                            Text(
                                text = txt,
                                fontWeight = FontWeight.Black,
                                fontSize = 18.sp,
                                color = if (rutaCompleta) DelisaGreenDark else MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (programados > 0) {
                            AnimatedContent(
                                targetState = "$vendidos vend. · $faltan faltan",
                                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                                label = "subAvanceRuta"
                            ) { subTxt ->
                                Text(
                                    text = subTxt,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "RECAUDADO",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        )
                        AnimatedContent(
                            targetState = total,
                            transitionSpec = {
                                if (targetState > initialState) {
                                    (slideInVertically { height -> height } + fadeIn()).togetherWith(
                                        slideOutVertically { height -> -height } + fadeOut()
                                    )
                                } else {
                                    (slideInVertically { height -> -height } + fadeIn()).togetherWith(
                                        slideOutVertically { height -> height } + fadeOut()
                                    )
                                }
                            },
                            label = "odometerRecaudadoRuta"
                        ) { t ->
                            Text(
                                text = fmt.format(t),
                                fontWeight = FontWeight.Black,
                                color = DelisaRed,
                                fontSize = 22.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
fun PaginaRutaPreview() {
    DeliveryTheme {
        PaginaVentaContent(
            uiState = VentaUiState(
                totalVentaPeriodo = 2450.0,
                visitasCount = 4,
                metaInteligentePeriodo = 5200.0,
                metaInteligenteCargada = true,
                analisisRuta = AnalisisRutaPeriodoUi(
                    cargando = false,
                    etiquetaItinerario = "Sábado • Sem. A • Ruta 1",
                    programadosCount = 12,
                    visitadosDelDiaCount = 4,
                    vendidosCount = 3,
                    sinVentaCount = 1,
                    faltanCount = 8,
                    potencialPendiente = 3650.0,
                    clientes = listOf(
                        ClienteRutaItemUi(
                            keyUnica = "r1_c1",
                            clienteId = "c1",
                            nombreNegocio = "Abarrotes Don Pepe",
                            nombreDueno = "José López",
                            rutaNombre = "Ruta 1",
                            ordenVisita = 1,
                            estado = EstadoClienteRuta.PENDIENTE,
                            metaInteligenteCliente = 450.0,
                            probabilidadCompraPct = 85,
                            comportamiento = ComportamientoClientePdf(
                                ultimasVisitas = listOf(
                                    VisitaHistorialSlotPdf(380.0, true, false),
                                    VisitaHistorialSlotPdf(420.0, true, false),
                                    VisitaHistorialSlotPdf(0.0, false, false),
                                    VisitaHistorialSlotPdf(450.0, true, true),
                                    VisitaHistorialSlotPdf(410.0, true, false),
                                    VisitaHistorialSlotPdf(415.0, true, false)
                                ),
                                promedioConCompra = 415.0,
                                visitasConCompraAnt = 5,
                                nivel = NivelComportamientoPdf.NORMAL,
                                etiqueta = "Cliente constante"
                            )
                        )
                    )
                )
            ),
            onTicketClick = {},
            onFiltroRutaChanged = {},
            onDateRangeSelected = { _, _ -> }
        )
    }
}
