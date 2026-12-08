@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.gruposanangel.delivery.ui.screens

import android.util.Log
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.FlowRow as ComposeFlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.*
import com.google.maps.android.compose.*
import com.gruposanangel.delivery.R
import com.gruposanangel.delivery.data.*
import com.gruposanangel.delivery.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "MAPA_DEBUG"

private enum class EstadoListaItinerarios {
    CARGANDO,
    VACIO,
    LISTA
}

private fun nombreDiaCompleto(clave: String?): String = when (clave) {
    "Lun" -> "Lunes"
    "Mar" -> "Martes"
    "Mie" -> "Miércoles"
    "Jue" -> "Jueves"
    "Vie" -> "Viernes"
    "Sab" -> "Sábado"
    else -> clave ?: "Elegir"
}

private fun formatearItinerarioLegible(id: String): String {
    val parts = id.split("_")
    if (parts.size < 2) return id
    val rutaLimpia = parts[0].replace(Regex("^(Ruta)(\\d+)$", RegexOption.IGNORE_CASE), "$1 $2")
    val dia = nombreDiaCompleto(parts[1])
    val cicloRaw = parts.getOrNull(2)
    val ciclo = when (cicloRaw) {
        "Par" -> "Semana A"
        "Non" -> "Semana B"
        "A", "B" -> "Semana $cicloRaw"
        null, "" -> null
        else -> "Semana $cicloRaw"
    }
    return listOfNotNull(rutaLimpia, dia, ciclo).joinToString(" · ")
}

private fun normalizarCiclo(frecuencia: String): String = when (frecuencia) {
    "Par" -> "A"
    "Non" -> "B"
    else -> frecuencia
}

private fun normalizarRutaClave(ruta: String): String = ruta.replace(" ", "").lowercase()

private val DIAS_SEMANA_ITINERARIO = listOf(
    "Lun" to "Lunes",
    "Mar" to "Martes",
    "Mie" to "Miércoles",
    "Jue" to "Jueves",
    "Vie" to "Viernes",
    "Sab" to "Sábado"
)

private val RUTAS_PERMITIDAS_ITINERARIO = listOf(
    "Ruta 1 Delisa",
    "Ruta 2 Delisa"
)

private val RUTAS_PERMITIDAS_NORM = RUTAS_PERMITIDAS_ITINERARIO.map { normalizarRutaClave(it) }.toSet()

@Composable
fun Pantalla_Gestion_Rutas(navController: NavController) {
    val context = LocalContext.current
    val db = AppDatabase.getDatabase(context)
    val repoRuta = RepositoryRuta(db.rutaDao(), db.clienteDao(), db.itinerarioDao())
    val viewModel: GestionRutasViewModel = viewModel(
        factory = GestionRutasViewModelFactory(repoRuta, RepositoryCliente(db.clienteDao()))
    )
    val uiState by viewModel.uiState.collectAsState()

    val isPreview = LocalInspectionMode.current
    val isDark = !isPreview && ThemeConfig.isActuallyDark

    LaunchedEffect(uiState.successMessage) {
        uiState.successMessage?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            viewModel.clearMessages()
        }
    }

    LaunchedEffect(uiState.error) {
        uiState.error?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            viewModel.clearMessages()
        }
    }

    DeliveryTheme(darkTheme = isDark) {
        PantallaGestionRutasContent(
            uiState = uiState,
            onBack = { navController.popBackStack() },
            onRutaBaseSelect = { viewModel.setRutaBase(it) },
            onDaySelect = { viewModel.setDay(it) },
            onWeekSelect = { viewModel.setWeek(it) },
            onSelectItinerario = { r, d, w -> viewModel.seleccionarItinerario(r, d, w) },
            onToggleCliente = { viewModel.toggleSeleccionCliente(it) },
            onSearchQueryChanged = { viewModel.onSearchQueryChanged(it) },
            onSave = { viewModel.guardarConfiguracionRuta() },
            onRefreshResumen = { viewModel.cargarResumenItinerarios() },
            onMantenerClientes = { r, d, w -> viewModel.mantenerClientesCambiarParametros(r, d, w) },
            onClearAll = { viewModel.resetFiltros() }
        )
    }
}

@Composable
fun PantallaGestionRutasContent(
    uiState: GestionRutasUiState,
    onBack: () -> Unit,
    onRutaBaseSelect: (String) -> Unit,
    onDaySelect: (String) -> Unit,
    onWeekSelect: (String) -> Unit,
    onSelectItinerario: (String, String, String) -> Unit = { r, d, w ->
        onRutaBaseSelect(r)
        onDaySelect(d)
        onWeekSelect(w)
    },
    onToggleCliente: (String) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onSave: () -> Unit,
    onRefreshResumen: () -> Unit = {},
    onMantenerClientes: (String?, String?, String?) -> Unit = { _, _, _ -> },
    onClearAll: () -> Unit = {}
) {
    val haptic = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var vistaMapa by remember { mutableStateOf(false) }
    var expandRuta by remember { mutableStateOf(false) }
    var expandDia by remember { mutableStateOf(false) }
    var expandSemana by remember { mutableStateOf(false) }
    var showResumen by remember { mutableStateOf(false) }
    var showConfirmDialog by remember { mutableStateOf(false) }
    var showCopyDialog by remember { mutableStateOf<Pair<String, String>?>(null) }
    var filtroEnRuta by remember { mutableStateOf(false) }
    var filtroSinRuta by remember { mutableStateOf(false) }
    var recenterTrigger by remember { mutableIntStateOf(0) }

    // Autoridad local para el texto de búsqueda
    var textoBusqueda by remember { mutableStateOf("") }

    LaunchedEffect(uiState.searchResetTrigger) {
        if (uiState.searchResetTrigger > 0) {
            textoBusqueda = ""
            filtroEnRuta = false
            filtroSinRuta = false
        }
    }

    LaunchedEffect(uiState.selectedClientIds.size) {
        if (uiState.selectedClientIds.isEmpty() && filtroEnRuta) {
            filtroEnRuta = false
        }
    }

    val hasSelection = uiState.selectedRutaBase != null && uiState.selectedDay != null && uiState.selectedWeek != null
    val hayAlgunFiltro = uiState.selectedRutaBase != null ||
        uiState.selectedDay != null ||
        uiState.selectedWeek != null ||
        uiState.selectedClientIds.isNotEmpty() ||
        filtroEnRuta ||
        filtroSinRuta

    // Reloj maestro de brillo (compartido para máximo rendimiento)
    val infiniteTransition = rememberInfiniteTransition(label = "masterGlowTransition")
    val masterGlowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "masterGlowAlpha"
    )

    // Anti-spam para intento de guardado inválido
    var lastErrorTime by remember { mutableLongStateOf(0L) }
    val handleInvalidSave = {
        val now = System.currentTimeMillis()
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (now - lastErrorTime > 2000) {
            lastErrorTime = now
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar("Selecciona Ruta, Día y Ciclo para guardar")
            }
        }
    }

    val estadoCamaraMapa = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(LatLng(19.4768, -96.5897), 12f)
    }

    val clientesSinAsignarCount = uiState.clientesSinRuta.size

    val clientesFiltrados = remember(
        uiState.clientesDisponibles,
        uiState.clientesSinRuta,
        uiState.selectedClientIds,
        filtroEnRuta,
        filtroSinRuta
    ) {
        if (!filtroEnRuta && !filtroSinRuta) {
            uiState.clientesDisponibles
        } else {
            val resultado = LinkedHashMap<String, ClienteEntity>()
            if (filtroEnRuta) {
                val mapaClientes = (uiState.clientesDisponibles + uiState.clientesSinRuta).associateBy { it.id }
                uiState.selectedClientIds.forEach { id ->
                    mapaClientes[id]?.let { resultado[id] = it }
                }
            }
            if (filtroSinRuta) {
                uiState.clientesSinRuta.forEach { c ->
                    resultado.putIfAbsent(c.id, c)
                }
            }
            resultado.values.toList()
        }
    }

    val clientesConCoordenadas by remember(clientesFiltrados) {
        derivedStateOf {
            clientesFiltrados.filter { it.ubicacionLat != 0.0 && it.ubicacionLon != 0.0 }
        }
    }

    val clientesSeleccionadosConCoordenadas by remember(clientesFiltrados, uiState.selectedClientIds) {
        derivedStateOf {
            clientesFiltrados.filter {
                uiState.selectedClientIds.contains(it.id) && it.ubicacionLat != 0.0 && it.ubicacionLon != 0.0
            }
        }
    }

    val latestClientesConCoordenadas by rememberUpdatedState(clientesConCoordenadas)
    val latestClientesSeleccionadosConCoordenadas by rememberUpdatedState(clientesSeleccionadosConCoordenadas)
    val tieneClientesConCoordenadas = clientesConCoordenadas.isNotEmpty()

    // Encuadrar cámara SOLO al abrir el mapa, cambiar filtros/ruta/día/ciclo, cargar itinerario o pulsar centrar.
    // NO se dispara al agregar/quitar clientes manualmente en el mapa.
    LaunchedEffect(
        vistaMapa,
        tieneClientesConCoordenadas,
        filtroEnRuta,
        filtroSinRuta,
        uiState.selectedRutaBase,
        uiState.selectedDay,
        uiState.selectedWeek,
        uiState.itinerarioLoadVersion,
        recenterTrigger
    ) {
        if (vistaMapa && !uiState.isLoading) {
            val seleccionados = latestClientesSeleccionadosConCoordenadas
            val todos = latestClientesConCoordenadas
            val esSeleccion = !filtroSinRuta && seleccionados.isNotEmpty()
            val listaParaEncuadrar = if (esSeleccion) seleccionados else todos

            if (listaParaEncuadrar.isNotEmpty()) {
                try {
                    if (listaParaEncuadrar.size == 1) {
                        val c = listaParaEncuadrar.first()
                        estadoCamaraMapa.animate(
                            CameraUpdateFactory.newLatLngZoom(LatLng(c.ubicacionLat, c.ubicacionLon), 15f),
                            900
                        )
                    } else {
                        val bounds = withContext(Dispatchers.Default) {
                            val builder = LatLngBounds.Builder()
                            listaParaEncuadrar.forEach { builder.include(LatLng(it.ubicacionLat, it.ubicacionLon)) }
                            builder.build()
                        }
                        delay(300)
                        val paddingFinal = if (esSeleccion) 260 else 160
                        estadoCamaraMapa.animate(CameraUpdateFactory.newLatLngBounds(bounds, paddingFinal), 900)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error encuadre al abrir mapa", e)
                }
            }
        }
    }

    // Indicador de día y semana actual (sin duplicar la palabra "Semana")
    val calendarioHoy = remember {
        val cal = java.util.Calendar.getInstance()
        val (claveDia, nombreDia) = when (cal.get(java.util.Calendar.DAY_OF_WEEK)) {
            java.util.Calendar.MONDAY -> "Lun" to "Lunes"
            java.util.Calendar.TUESDAY -> "Mar" to "Martes"
            java.util.Calendar.WEDNESDAY -> "Mie" to "Miércoles"
            java.util.Calendar.THURSDAY -> "Jue" to "Jueves"
            java.util.Calendar.FRIDAY -> "Vie" to "Viernes"
            java.util.Calendar.SATURDAY -> "Sab" to "Sábado"
            java.util.Calendar.SUNDAY -> "Dom" to "Domingo"
            else -> "" to ""
        }
        val fechaRef = java.util.Calendar.getInstance().apply {
            set(2025, 0, 6, 0, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val semanas = ((System.currentTimeMillis() - fechaRef) / (1000L * 60 * 60 * 24 * 7)).toInt()
        val ciclo = if (semanas % 2 == 0) "A" else "B"
        Triple(claveDia, ciclo, "$nombreDia · Semana $ciclo")
    }
    val diaHoyClave = calendarioHoy.first
    val cicloHoy = calendarioHoy.second
    val infoHoy = calendarioHoy.third

    // Índice rápido de clientes por (rutaNormalizada, diaSemana, ciclo)
    val conteoPorSlot = remember(uiState.itinerariosResumen) {
        uiState.itinerariosResumen
            .groupBy { Triple(normalizarRutaClave(it.rutaId), it.diaSemana, normalizarCiclo(it.frecuencia)) }
            .mapValues { (_, list) -> list.maxByOrNull { it.lastUpdated }?.clientesOrdenados?.size ?: 0 }
    }

    val diasProgramadosCount = remember(conteoPorSlot, uiState.selectedRutaBase) {
        val rutaActiva = uiState.selectedRutaBase
        if (rutaActiva != null) {
            val rk = normalizarRutaClave(rutaActiva)
            conteoPorSlot.count { (key, count) -> key.first == rk && count > 0 }
        } else {
            conteoPorSlot.count { (key, count) -> key.first in RUTAS_PERMITIDAS_NORM && count > 0 }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            val count = uiState.selectedClientIds.size
            val fabInteraction = remember { MutableInteractionSource() }
            val fabPressed by fabInteraction.collectIsPressedAsState()
            val pressScale by animateFloatAsState(
                targetValue = if (fabPressed) 0.94f else 1f,
                animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
                label = "fabPressScale"
            )

            // Rebote real del contador cada vez que cambia el número de clientes
            val badgeBounce = remember { Animatable(1f) }
            LaunchedEffect(count) {
                if (count > 0) {
                    badgeBounce.snapTo(1.22f)
                    badgeBounce.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium
                        )
                    )
                }
            }

            val fabContainerColor by animateColorAsState(
                targetValue = if (hasSelection) DelisaRed else MaterialTheme.colorScheme.surfaceVariant,
                animationSpec = tween(220),
                label = "fabBgColor"
            )
            val fabContentColor by animateColorAsState(
                targetValue = if (hasSelection) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                animationSpec = tween(220),
                label = "fabContentColor"
            )
            val fabElevation by animateDpAsState(
                targetValue = when {
                    fabPressed -> 2.dp
                    hasSelection -> 8.dp
                    else -> 2.dp
                },
                animationSpec = tween(180),
                label = "fabElevation"
            )

            val sheenProgress by infiniteTransition.animateFloat(
                initialValue = -0.5f,
                targetValue = 1.6f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 2600, delayMillis = 1200, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "fabSheen"
            )

            Surface(
                onClick = {
                    if (uiState.isLoading) return@Surface
                    if (hasSelection) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        showConfirmDialog = true
                    } else {
                        handleInvalidSave()
                    }
                },
                interactionSource = fabInteraction,
                color = fabContainerColor,
                contentColor = fabContentColor,
                shape = RoundedCornerShape(18.dp),
                shadowElevation = fabElevation,
                border = if (hasSelection) {
                    null
                } else {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.24f))
                },
                modifier = Modifier
                    .height(54.dp)
                    .graphicsLayer {
                        scaleX = pressScale
                        scaleY = pressScale
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .drawWithContent {
                            drawContent()
                            if (hasSelection && !uiState.isLoading) {
                                val sheenWidth = size.width * 0.35f
                                val startX = size.width * sheenProgress
                                drawRect(
                                    brush = Brush.linearGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            Color.White.copy(alpha = 0.22f),
                                            Color.Transparent
                                        ),
                                        start = Offset(startX, 0f),
                                        end = Offset(startX + sheenWidth, size.height)
                                    )
                                )
                            }
                        }
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AnimatedVisibility(
                            visible = count > 0,
                            enter = fadeIn(tween(180)) + expandHorizontally(),
                            exit = fadeOut(tween(150)) + shrinkHorizontally()
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    color = if (hasSelection) {
                                        Color.White.copy(alpha = 0.22f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.14f)
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.graphicsLayer {
                                        scaleX = badgeBounce.value
                                        scaleY = badgeBounce.value
                                    }
                                ) {
                                    AnimatedContent(
                                        targetState = count,
                                        transitionSpec = {
                                            if (targetState > initialState) {
                                                (slideInVertically { -it } + fadeIn()).togetherWith(slideOutVertically { it } + fadeOut())
                                            } else {
                                                (slideInVertically { it } + fadeIn()).togetherWith(slideOutVertically { -it } + fadeOut())
                                            }.using(SizeTransform(clip = false))
                                        },
                                        label = "fabCountOdometer"
                                    ) { targetCount ->
                                        Text(
                                            text = "$targetCount",
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp),
                                            fontWeight = FontWeight.Black,
                                            fontSize = 15.sp,
                                            color = fabContentColor
                                        )
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                            }
                        }

                        Icon(
                            imageVector = if (uiState.esRutaExistente) Icons.Default.CheckCircle else Icons.Default.Save,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (uiState.esRutaExistente) "ACTUALIZAR RUTA" else "GUARDAR RUTA",
                            fontWeight = FontWeight.Black,
                            fontSize = 13.sp,
                            letterSpacing = 0.6.sp
                        )
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // 🔹 PANEL SUPERIOR UNIFICADO: ENCABEZADO + SELECTORES + BUSCADOR + CHIPS
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 3.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 10.dp)
                ) {
                    // Fila de título, calendario actual y acciones (Resumen + Toggle Lista/Mapa)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onBack()
                            }
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = DelisaRed)
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onRefreshResumen()
                                    showResumen = true
                                }
                                .padding(vertical = 2.dp)
                        ) {
                            Text(
                                text = "GESTIÓN DE ITINERARIOS",
                                fontWeight = FontWeight.Black,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(DelisaRed)
                                )
                                Text(
                                    text = "Hoy: $infoHoy",
                                    fontSize = 11.sp,
                                    color = DelisaRed,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        // Botón de Calendario Semanal (días con clientes y conteos)
                        Box(
                            contentAlignment = Alignment.TopEnd,
                            modifier = Modifier.padding(end = 6.dp)
                        ) {
                            Surface(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onRefreshResumen()
                                    showResumen = true
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = DelisaRed.copy(alpha = 0.1f),
                                border = BorderStroke(1.dp, DelisaRed.copy(alpha = 0.22f)),
                                modifier = Modifier.size(38.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Default.CalendarMonth,
                                        contentDescription = "Ver calendario de días",
                                        tint = DelisaRed,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            if (diasProgramadosCount > 0) {
                                Surface(
                                    color = DelisaRed,
                                    shape = CircleShape,
                                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.surface),
                                    modifier = Modifier
                                        .offset(x = 4.dp, y = (-4).dp)
                                        .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                                        Text(
                                            text = "$diasProgramadosCount",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Black,
                                            color = Color.White
                                        )
                                    }
                                }
                            }
                        }

                        // Toggle animado Lista / Mapa
                        val toggleBg by animateColorAsState(
                            targetValue = if (vistaMapa) DelisaRed else DelisaRed.copy(alpha = 0.1f),
                            animationSpec = tween(200),
                            label = "mapToggleBg"
                        )
                        val toggleContentColor by animateColorAsState(
                            targetValue = if (vistaMapa) Color.White else DelisaRed,
                            animationSpec = tween(200),
                            label = "mapToggleFg"
                        )

                        Surface(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                vistaMapa = !vistaMapa
                            },
                            shape = RoundedCornerShape(99.dp),
                            color = toggleBg,
                            border = BorderStroke(1.dp, DelisaRed.copy(alpha = 0.28f)),
                            modifier = Modifier.padding(end = 8.dp)
                        ) {
                            AnimatedContent(
                                targetState = vistaMapa,
                                transitionSpec = {
                                    (fadeIn(tween(180)) + scaleIn(initialScale = 0.9f))
                                        .togetherWith(fadeOut(tween(140)))
                                },
                                label = "mapToggleContent"
                            ) { enMapa ->
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = if (enMapa) Icons.AutoMirrored.Filled.ListAlt else Icons.Default.Map,
                                        contentDescription = null,
                                        tint = toggleContentColor,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (enMapa) "Lista" else "Mapa",
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 12.sp,
                                        color = toggleContentColor
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    // Selectores simétricos: RUTA · DÍA · CICLO
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                            .height(IntrinsicSize.Max),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val listaRutas = RUTAS_PERMITIDAS_ITINERARIO

                        // Selector RUTA
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            MenuSelectorFlotante(
                                label = "RUTA",
                                valor = uiState.selectedRutaBase ?: "Elegir",
                                seleccionado = uiState.selectedRutaBase != null,
                                activo = expandRuta,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    expandRuta = true
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                            DropdownMenu(
                                expanded = expandRuta,
                                onDismissRequest = { expandRuta = false },
                                modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                            ) {
                                listaRutas.forEach { id ->
                                    val rk = normalizarRutaClave(id)
                                    val diasActivosRuta = conteoPorSlot.count { (key, c) -> key.first == rk && c > 0 }
                                    DropdownMenuItem(
                                        text = {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    id,
                                                    fontWeight = if (uiState.selectedRutaBase == id) FontWeight.Black else FontWeight.Medium,
                                                    color = if (uiState.selectedRutaBase == id) DelisaRed else MaterialTheme.colorScheme.onSurface,
                                                    fontSize = 13.sp
                                                )
                                                Spacer(Modifier.width(10.dp))
                                                Surface(
                                                    color = if (diasActivosRuta > 0) DelisaGreen.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant,
                                                    shape = RoundedCornerShape(6.dp)
                                                ) {
                                                    Text(
                                                        text = "$diasActivosRuta/12 días",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = if (diasActivosRuta > 0) DelisaGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        },
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            val otherParamsSet = uiState.selectedDay != null && uiState.selectedWeek != null
                                            if (uiState.selectedClientIds.isNotEmpty() && otherParamsSet && uiState.selectedRutaBase != id) {
                                                showCopyDialog = "Ruta" to id
                                            } else {
                                                onRutaBaseSelect(id)
                                            }
                                            expandRuta = false
                                        }
                                    )
                                }
                            }
                        }

                        // Selector DÍA (con contadores de clientes por día)
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            val diaVisual = when (uiState.selectedDay) {
                                "Lun" -> "Lunes"
                                "Mar" -> "Martes"
                                "Mie" -> "Miércoles"
                                "Jue" -> "Jueves"
                                "Vie" -> "Viernes"
                                "Sab" -> "Sábado"
                                else -> uiState.selectedDay ?: "Elegir"
                            }
                            MenuSelectorFlotante(
                                label = "DÍA",
                                valor = diaVisual,
                                seleccionado = uiState.selectedDay != null,
                                activo = expandDia,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    expandDia = true
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                            DropdownMenu(
                                expanded = expandDia,
                                onDismissRequest = { expandDia = false },
                                modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                            ) {
                                DIAS_SEMANA_ITINERARIO.forEach { (clave, valor) ->
                                    val rutaSel = uiState.selectedRutaBase
                                    val weekSel = uiState.selectedWeek
                                    val rk = rutaSel?.let { normalizarRutaClave(it) }
                                    val countA = if (rk != null) conteoPorSlot[Triple(rk, clave, "A")] ?: 0 else 0
                                    val countB = if (rk != null) conteoPorSlot[Triple(rk, clave, "B")] ?: 0 else 0

                                    DropdownMenuItem(
                                        text = {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    valor,
                                                    fontWeight = if (uiState.selectedDay == clave) FontWeight.Black else FontWeight.Medium,
                                                    color = if (uiState.selectedDay == clave) DelisaRed else MaterialTheme.colorScheme.onSurface,
                                                    fontSize = 13.sp
                                                )
                                                if (rk != null) {
                                                    Spacer(Modifier.width(12.dp))
                                                    if (weekSel != null) {
                                                        val cnt = if (weekSel == "A") countA else countB
                                                        val badgeColor = if (cnt > 0) {
                                                            if (weekSel == "A") DelisaGreen else WarningOrange
                                                        } else {
                                                            MaterialTheme.colorScheme.onSurfaceVariant
                                                        }
                                                        Surface(
                                                            color = if (cnt > 0) badgeColor.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                                            shape = RoundedCornerShape(6.dp)
                                                        ) {
                                                            Text(
                                                                text = if (cnt > 0) "$cnt cli." else "0",
                                                                fontSize = 10.sp,
                                                                fontWeight = FontWeight.Black,
                                                                color = badgeColor,
                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                            )
                                                        }
                                                    } else {
                                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                            Surface(
                                                                color = if (countA > 0) DelisaGreen.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                                                shape = RoundedCornerShape(5.dp)
                                                            ) {
                                                                Text(
                                                                    text = "A:$countA",
                                                                    fontSize = 9.sp,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = if (countA > 0) DelisaGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                                                )
                                                            }
                                                            Surface(
                                                                color = if (countB > 0) WarningOrange.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                                                shape = RoundedCornerShape(5.dp)
                                                            ) {
                                                                Text(
                                                                    text = "B:$countB",
                                                                    fontSize = 9.sp,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = if (countB > 0) WarningOrange else MaterialTheme.colorScheme.onSurfaceVariant,
                                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        },
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            val otherParamsSet = uiState.selectedRutaBase != null && uiState.selectedWeek != null
                                            if (uiState.selectedClientIds.isNotEmpty() && otherParamsSet && uiState.selectedDay != clave) {
                                                showCopyDialog = "Dia" to clave
                                            } else {
                                                onDaySelect(clave)
                                            }
                                            expandDia = false
                                        }
                                    )
                                }
                            }
                        }

                        // Selector CICLO (con contador del día o total semanal)
                        Box(Modifier.weight(0.95f).fillMaxHeight()) {
                            MenuSelectorFlotante(
                                label = "CICLO",
                                valor = if (uiState.selectedWeek != null) "Semana ${uiState.selectedWeek}" else "Elegir",
                                seleccionado = uiState.selectedWeek != null,
                                activo = expandSemana,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    expandSemana = true
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                            DropdownMenu(
                                expanded = expandSemana,
                                onDismissRequest = { expandSemana = false },
                                modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                            ) {
                                listOf("A", "B").forEach { w ->
                                    val rk = uiState.selectedRutaBase?.let { normalizarRutaClave(it) }
                                    val diaSel = uiState.selectedDay
                                    val countCiclo = when {
                                        rk == null -> null
                                        diaSel != null -> conteoPorSlot[Triple(rk, diaSel, w)] ?: 0
                                        else -> DIAS_SEMANA_ITINERARIO.sumOf { (d, _) -> conteoPorSlot[Triple(rk, d, w)] ?: 0 }
                                    }
                                    val accent = if (w == "A") DelisaGreen else WarningOrange

                                    DropdownMenuItem(
                                        text = {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    "Semana $w",
                                                    fontWeight = if (uiState.selectedWeek == w) FontWeight.Black else FontWeight.Medium,
                                                    color = if (uiState.selectedWeek == w) DelisaRed else MaterialTheme.colorScheme.onSurface,
                                                    fontSize = 13.sp
                                                )
                                                if (countCiclo != null) {
                                                    Spacer(Modifier.width(10.dp))
                                                    Surface(
                                                        color = if (countCiclo > 0) accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                                        shape = RoundedCornerShape(6.dp)
                                                    ) {
                                                        Text(
                                                            text = if (countCiclo > 0) "$countCiclo cli." else "0",
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Black,
                                                            color = if (countCiclo > 0) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        },
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            val otherParamsSet = uiState.selectedRutaBase != null && uiState.selectedDay != null
                                            if (uiState.selectedClientIds.isNotEmpty() && otherParamsSet && uiState.selectedWeek != w) {
                                                showCopyDialog = "Semana" to w
                                            } else {
                                                onWeekSelect(w)
                                            }
                                            expandSemana = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // Buscador compacto con borde animado al enfocar
                    val searchInteraction = remember { MutableInteractionSource() }
                    val isSearchFocused by searchInteraction.collectIsFocusedAsState()
                    val searchBorderColor by animateColorAsState(
                        targetValue = if (isSearchFocused) DelisaRed.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.18f),
                        animationSpec = tween(180),
                        label = "itinerarioSearchBorder"
                    )
                    val searchIconColor by animateColorAsState(
                        targetValue = if (isSearchFocused) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        animationSpec = tween(180),
                        label = "itinerarioSearchIcon"
                    )

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        border = BorderStroke(1.dp, searchBorderColor)
                    ) {
                        TextField(
                            value = textoBusqueda,
                            onValueChange = {
                                textoBusqueda = it
                                onSearchQueryChanged(it)
                            },
                            interactionSource = searchInteraction,
                            placeholder = {
                                Text(
                                    "Buscar negocio o dueño...",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.Search,
                                    contentDescription = null,
                                    tint = searchIconColor,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            trailingIcon = {
                                AnimatedVisibility(
                                    visible = textoBusqueda.isNotEmpty(),
                                    enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.8f),
                                    exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.8f)
                                ) {
                                    IconButton(
                                        onClick = {
                                            textoBusqueda = ""
                                            onSearchQueryChanged("")
                                        }
                                    ) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = "Limpiar búsqueda",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            },
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                cursorColor = DelisaRed
                            ),
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Spacer(Modifier.height(8.dp))

                    // Chips de filtro rápido + botón Reiniciar
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        item(key = "chip_todos") {
                            ItinerarioFilterChip(
                                label = "Todos (${uiState.clientesDisponibles.size})",
                                selected = !filtroEnRuta && !filtroSinRuta,
                                accentColor = DelisaRed,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    filtroEnRuta = false
                                    filtroSinRuta = false
                                }
                            )
                        }

                        if (uiState.selectedClientIds.isNotEmpty()) {
                            item(key = "chip_seleccionados") {
                                ItinerarioFilterChip(
                                    label = "En ruta (${uiState.selectedClientIds.size})",
                                    selected = filtroEnRuta,
                                    accentColor = DelisaGreen,
                                    leadingIcon = Icons.Default.CheckCircle,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        filtroEnRuta = !filtroEnRuta
                                    }
                                )
                            }
                        }

                        item(key = "chip_sin_asignar") {
                            ItinerarioFilterChip(
                                label = "Sin ruta ($clientesSinAsignarCount)",
                                selected = filtroSinRuta,
                                accentColor = WarningOrange,
                                leadingIcon = Icons.Default.LocationOff,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    filtroSinRuta = !filtroSinRuta
                                }
                            )
                        }

                        if (hayAlgunFiltro) {
                            item(key = "chip_reiniciar") {
                                Surface(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        filtroEnRuta = false
                                        filtroSinRuta = false
                                        onClearAll()
                                    },
                                    shape = RoundedCornerShape(99.dp),
                                    color = DelisaRed.copy(alpha = 0.08f),
                                    border = BorderStroke(1.dp, DelisaRed.copy(alpha = 0.25f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.RestartAlt,
                                            contentDescription = "Reiniciar filtros",
                                            tint = DelisaRed,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "Reiniciar",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = DelisaRed
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 🔹 CONTENIDO PRINCIPAL: MAPA (SIEMPRE PRE-CALENTADO) + LISTA CON TRANSICIÓN SUAVE
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                VistaMapaRutas(
                    clientesValidos = clientesConCoordenadas,
                    selectedIds = uiState.selectedClientIds,
                    selectedRutaBase = uiState.selectedRutaBase,
                    selectedDay = uiState.selectedDay,
                    selectedWeek = uiState.selectedWeek,
                    cameraState = estadoCamaraMapa,
                    onToggle = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleCliente(it)
                    },
                    onRecenter = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        recenterTrigger++
                    },
                    isMapVisible = vistaMapa,
                    masterGlowAlpha = masterGlowAlpha,
                    modifier = Modifier.fillMaxSize()
                )

                androidx.compose.animation.AnimatedVisibility(
                    visible = !vistaMapa,
                    enter = fadeIn(tween(220)) + slideInVertically(tween(240)) { it / 20 },
                    exit = fadeOut(tween(180)),
                    modifier = Modifier.fillMaxSize()
                ) {
                    val estadoLista = when {
                        uiState.isLoading && uiState.clientesDisponibles.isEmpty() -> EstadoListaItinerarios.CARGANDO
                        clientesFiltrados.isEmpty() -> EstadoListaItinerarios.VACIO
                        else -> EstadoListaItinerarios.LISTA
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                    ) {
                        Crossfade(
                            targetState = estadoLista,
                            animationSpec = tween(240),
                            label = "itinerariosListaCrossfade"
                        ) { estado ->
                            when (estado) {
                                EstadoListaItinerarios.CARGANDO -> ItinerariosSkeleton()
                                EstadoListaItinerarios.VACIO -> EmptyItinerariosState(
                                    tieneFiltros = textoBusqueda.isNotBlank() || filtroEnRuta || filtroSinRuta,
                                    onLimpiar = {
                                        textoBusqueda = ""
                                        onSearchQueryChanged("")
                                        filtroEnRuta = false
                                        filtroSinRuta = false
                                    }
                                )
                                EstadoListaItinerarios.LISTA -> VistaListaRutas(
                                    clientes = clientesFiltrados,
                                    selectedIds = uiState.selectedClientIds,
                                    selectedRutaBase = uiState.selectedRutaBase,
                                    selectedDay = uiState.selectedDay,
                                    selectedWeek = uiState.selectedWeek,
                                    scrollResetKey = "${uiState.selectedRutaBase}_${uiState.selectedDay}_${uiState.selectedWeek}_${filtroEnRuta}_${filtroSinRuta}_$textoBusqueda",
                                    scrollResetVersion = uiState.itinerarioLoadVersion,
                                    onToggle = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onToggleCliente(it)
                                    },
                                    masterGlowAlpha = masterGlowAlpha,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }

                // 🔹 OVERLAY FLOTANTE DE CARGA / GUARDADO (sin tapar en blanco toda la pantalla)
                androidx.compose.animation.AnimatedVisibility(
                    visible = uiState.isLoading && uiState.clientesDisponibles.isNotEmpty(),
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(220)),
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(50f)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.35f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Card(
                            shape = RoundedCornerShape(22.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(defaultElevation = 10.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = DelisaRed,
                                    strokeWidth = 3.dp,
                                    modifier = Modifier.size(28.dp)
                                )
                                Text(
                                    text = "Actualizando itinerario...",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }

        // 🔹 DIÁLOGO DE CONFIRMACIÓN DE GUARDADO
        if (showConfirmDialog) {
            AlertDialog(
                onDismissRequest = { showConfirmDialog = false },
                containerColor = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(26.dp),
                icon = {
                    Surface(
                        color = DelisaRed.copy(alpha = 0.12f),
                        shape = CircleShape,
                        modifier = Modifier.size(52.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Save, null, tint = DelisaRed, modifier = Modifier.size(26.dp))
                        }
                    }
                },
                title = {
                    Text(
                        text = if (uiState.esRutaExistente) "¿Actualizar Itinerario?" else "¿Guardar Itinerario?",
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Confirma los datos de la programación:",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )

                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Ruta", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                                    Text(uiState.selectedRutaBase.orEmpty(), fontSize = 13.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurface)
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Programación", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${nombreDiaCompleto(uiState.selectedDay)} · Sem ${uiState.selectedWeek}",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Black,
                                        color = DelisaRed
                                    )
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Clientes asignados", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                                    Surface(
                                        color = if (uiState.selectedClientIds.isEmpty()) WarningOrange.copy(alpha = 0.14f) else DelisaGreen.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = "${uiState.selectedClientIds.size}",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Black,
                                            color = if (uiState.selectedClientIds.isEmpty()) WarningOrange else DelisaGreen,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (uiState.selectedClientIds.isEmpty()) {
                            Text(
                                text = "Nota: El itinerario se guardará sin clientes asignados.",
                                fontSize = 11.sp,
                                color = WarningOrange,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onSave()
                            showConfirmDialog = false
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = DelisaRed)
                    ) {
                        Text("CONFIRMAR", fontWeight = FontWeight.ExtraBold, color = Color.White)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showConfirmDialog = false }) {
                        Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                    }
                }
            )
        }

        // 🔹 DIÁLOGO DE COPIAR / CAMBIAR PARÁMETROS
        if (showCopyDialog != null) {
            val (tipoCambio, valorNuevo) = showCopyDialog!!
            val destinoLabel = when (tipoCambio) {
                "Dia" -> nombreDiaCompleto(valorNuevo)
                "Semana" -> "Semana $valorNuevo"
                else -> valorNuevo
            }

            AlertDialog(
                onDismissRequest = { showCopyDialog = null },
                containerColor = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(26.dp),
                icon = {
                    Surface(
                        color = DelisaRed.copy(alpha = 0.12f),
                        shape = CircleShape,
                        modifier = Modifier.size(52.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.ContentCopy, null, tint = DelisaRed, modifier = Modifier.size(26.dp))
                        }
                    }
                },
                title = {
                    Text(
                        text = "¿Copiar selección a $destinoLabel?",
                        fontWeight = FontWeight.Black,
                        fontSize = 18.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                text = {
                    Text(
                        text = "Tienes ${uiState.selectedClientIds.size} clientes seleccionados. ¿Deseas mantenerlos para copiarlos a $destinoLabel o prefieres cargar lo que ya esté guardado allí?",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            when (tipoCambio) {
                                "Ruta" -> onMantenerClientes(valorNuevo, null, null)
                                "Dia" -> onMantenerClientes(null, valorNuevo, null)
                                "Semana" -> onMantenerClientes(null, null, valorNuevo)
                            }
                            showCopyDialog = null
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = DelisaRed)
                    ) {
                        Text("MANTENER Y COPIAR", fontWeight = FontWeight.ExtraBold, color = Color.White)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            when (tipoCambio) {
                                "Ruta" -> onRutaBaseSelect(valorNuevo)
                                "Dia" -> onDaySelect(valorNuevo)
                                "Semana" -> onWeekSelect(valorNuevo)
                            }
                            showCopyDialog = null
                        }
                    ) {
                        Text("CARGAR GUARDADO", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                    }
                }
            )
        }

        // 🔹 DIÁLOGO DE CALENDARIO SEMANAL (MATRIZ LUNES–SÁBADO × SEMANA A / B)
        if (showResumen) {
            val rutasDisponiblesDialog = RUTAS_PERMITIDAS_ITINERARIO
            val rutaInicialDialog = uiState.selectedRutaBase
                ?.takeIf { normalizarRutaClave(it) in RUTAS_PERMITIDAS_NORM }
                ?: rutasDisponiblesDialog.first()

            CalendarioRutasDialog(
                rutas = rutasDisponiblesDialog,
                rutaInicial = rutaInicialDialog,
                selectedRutaActual = uiState.selectedRutaBase,
                selectedDayActual = uiState.selectedDay,
                selectedWeekActual = uiState.selectedWeek,
                diaHoyClave = diaHoyClave,
                cicloHoy = cicloHoy,
                conteoPorSlot = conteoPorSlot,
                onSelectSlot = { ruta, dia, ciclo ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSelectItinerario(ruta, dia, ciclo)
                    showResumen = false
                },
                onDismiss = { showResumen = false }
            )
        }
    }
}

@Composable
private fun CalendarioRutasDialog(
    rutas: List<String>,
    rutaInicial: String,
    selectedRutaActual: String?,
    selectedDayActual: String?,
    selectedWeekActual: String?,
    diaHoyClave: String,
    cicloHoy: String,
    conteoPorSlot: Map<Triple<String, String, String>, Int>,
    onSelectSlot: (String, String, String) -> Unit,
    onDismiss: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var rutaDialogo by remember(rutaInicial) { mutableStateOf(rutaInicial) }
    val rutaNorm = normalizarRutaClave(rutaDialogo)

    val diasConClientesRuta = remember(rutaNorm, conteoPorSlot) {
        DIAS_SEMANA_ITINERARIO.sumOf { (claveDia, _) ->
            val a = if ((conteoPorSlot[Triple(rutaNorm, claveDia, "A")] ?: 0) > 0) 1 else 0
            val b = if ((conteoPorSlot[Triple(rutaNorm, claveDia, "B")] ?: 0) > 0) 1 else 0
            a + b
        }
    }
    val totalSemA = remember(rutaNorm, conteoPorSlot) {
        DIAS_SEMANA_ITINERARIO.sumOf { (claveDia, _) -> conteoPorSlot[Triple(rutaNorm, claveDia, "A")] ?: 0 }
    }
    val totalSemB = remember(rutaNorm, conteoPorSlot) {
        DIAS_SEMANA_ITINERARIO.sumOf { (claveDia, _) -> conteoPorSlot[Triple(rutaNorm, claveDia, "B")] ?: 0 }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 660.dp),
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 16.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 18.dp)
            ) {
                // Encabezado del diálogo
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = DelisaRed.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.size(42.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.CalendarMonth, null, tint = DelisaRed, modifier = Modifier.size(22.dp))
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Calendario de Días",
                            fontWeight = FontWeight.Black,
                            fontSize = 18.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Toca cualquier día para abrirlo",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(32.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f), CircleShape)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Cerrar", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Selector de Rutas en chips horizontales
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(rutas, key = { it }) { r ->
                        val isSel = r == rutaDialogo
                        val bg by animateColorAsState(
                            targetValue = if (isSel) DelisaRed else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            animationSpec = tween(180),
                            label = "calRutaBg"
                        )
                        val fg by animateColorAsState(
                            targetValue = if (isSel) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                            animationSpec = tween(180),
                            label = "calRutaFg"
                        )
                        Surface(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                rutaDialogo = r
                            },
                            shape = RoundedCornerShape(99.dp),
                            color = bg,
                            border = BorderStroke(1.dp, if (isSel) DelisaRed else MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
                        ) {
                            Text(
                                text = r,
                                fontSize = 12.sp,
                                fontWeight = if (isSel) FontWeight.Black else FontWeight.SemiBold,
                                color = fg,
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Tarjeta de resumen rápido de la ruta seleccionada
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("DÍAS ACTIVOS", fontSize = 9.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = "$diasConClientesRuta / 12",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Black,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(26.dp)
                                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
                        )
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("SEMANA A", fontSize = 9.sp, fontWeight = FontWeight.Black, color = DelisaGreen)
                            Text(
                                text = "$totalSemA cli.",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Black,
                                color = DelisaGreen
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(26.dp)
                                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
                        )
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("SEMANA B", fontSize = 9.sp, fontWeight = FontWeight.Black, color = WarningOrange)
                            Text(
                                text = "$totalSemB cli.",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Black,
                                color = WarningOrange
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Encabezado de columnas de la matriz
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "DÍA",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        letterSpacing = 0.6.sp,
                        modifier = Modifier.weight(0.85f)
                    )
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(DelisaGreen))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "SEMANA A",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = DelisaGreen,
                            letterSpacing = 0.5.sp
                        )
                    }
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(WarningOrange))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "SEMANA B",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = WarningOrange,
                            letterSpacing = 0.5.sp
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Filas Lunes -> Sábado
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DIAS_SEMANA_ITINERARIO.forEach { (claveDia, nombreDia) ->
                        val countA = conteoPorSlot[Triple(rutaNorm, claveDia, "A")] ?: 0
                        val countB = conteoPorSlot[Triple(rutaNorm, claveDia, "B")] ?: 0
                        val esHoyDia = claveDia == diaHoyClave
                        val esActivoA = selectedRutaActual != null &&
                            normalizarRutaClave(selectedRutaActual) == rutaNorm &&
                            selectedDayActual == claveDia &&
                            selectedWeekActual == "A"
                        val esActivoB = selectedRutaActual != null &&
                            normalizarRutaClave(selectedRutaActual) == rutaNorm &&
                            selectedDayActual == claveDia &&
                            selectedWeekActual == "B"

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Max),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Columna nombre del día
                            Column(
                                modifier = Modifier
                                    .weight(0.85f)
                                    .padding(start = 4.dp),
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = nombreDia,
                                    fontSize = 13.sp,
                                    fontWeight = if (esHoyDia) FontWeight.Black else FontWeight.Bold,
                                    color = if (esHoyDia) DelisaRed else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (esHoyDia) {
                                    Surface(
                                        color = DelisaRed.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(4.dp),
                                        modifier = Modifier.padding(top = 2.dp)
                                    ) {
                                        Text(
                                            text = "HOY · $cicloHoy",
                                            fontSize = 8.sp,
                                            fontWeight = FontWeight.Black,
                                            color = DelisaRed,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }

                            // Celda Semana A
                            CalendarioSlotCell(
                                count = countA,
                                accentColor = DelisaGreen,
                                esActivo = esActivoA,
                                esHoySlot = esHoyDia && cicloHoy == "A",
                                onClick = { onSelectSlot(rutaDialogo, claveDia, "A") },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            )

                            // Celda Semana B
                            CalendarioSlotCell(
                                count = countB,
                                accentColor = WarningOrange,
                                esActivo = esActivoB,
                                esHoySlot = esHoyDia && cicloHoy == "B",
                                onClick = { onSelectSlot(rutaDialogo, claveDia, "B") },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Pie con botón cerrar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Incluye días vacíos para programar nuevos",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) {
                        Text("CERRAR", fontWeight = FontWeight.Black, color = DelisaRed)
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarioSlotCell(
    count: Int,
    accentColor: Color,
    esActivo: Boolean,
    esHoySlot: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tieneClientes = count > 0
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = spring(dampingRatio = 0.55f),
        label = "calCellPress"
    )

    val bgColor = when {
        esActivo -> DelisaRed.copy(alpha = 0.14f)
        tieneClientes -> accentColor.copy(alpha = 0.12f)
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    }
    val borderColor = when {
        esActivo -> DelisaRed
        tieneClientes -> accentColor.copy(alpha = 0.4f)
        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
    }
    val textColor = when {
        esActivo -> DelisaRed
        tieneClientes -> accentColor
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
    }

    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        border = BorderStroke(if (esActivo) 1.8.dp else 1.dp, borderColor),
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (esHoySlot) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(DelisaRed)
                    )
                }
                Text(
                    text = if (tieneClientes) "$count cli." else "Vacío",
                    fontSize = 12.sp,
                    fontWeight = if (tieneClientes || esActivo) FontWeight.Black else FontWeight.Medium,
                    color = textColor,
                    maxLines = 1
                )
            }
            if (esActivo) {
                Text(
                    text = "ACTIVO",
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Black,
                    color = DelisaRed,
                    letterSpacing = 0.5.sp
                )
            }
        }
    }
}

@Composable
private fun ItinerarioFilterChip(
    label: String,
    selected: Boolean,
    accentColor: Color,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit
) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) accentColor else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        animationSpec = tween(180),
        label = "filterChipBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(180),
        label = "filterChipFg"
    )

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(99.dp),
        color = bgColor,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) accentColor else MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = if (selected) Color.White else accentColor,
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Black else FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1
            )
        }
    }
}

@Composable
fun MenuSelectorFlotante(
    label: String,
    valor: String,
    activo: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    seleccionado: Boolean = valor != "Elegir"
) {
    val borderColor by animateColorAsState(
        targetValue = when {
            activo -> DelisaRed
            seleccionado -> DelisaRed.copy(alpha = 0.45f)
            else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)
        },
        animationSpec = tween(180),
        label = "selectorBorderColor"
    )
    val bgColor by animateColorAsState(
        targetValue = when {
            activo -> DelisaRed.copy(alpha = 0.08f)
            seleccionado -> DelisaRed.copy(alpha = 0.04f)
            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        },
        animationSpec = tween(180),
        label = "selectorBgColor"
    )
    val chevronRotation by animateFloatAsState(
        targetValue = if (activo) 180f else 0f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "selectorChevronRotation"
    )

    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        border = BorderStroke(if (activo || seleccionado) 1.3.dp else 1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    fontSize = 9.sp,
                    color = DelisaRed,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.5.sp
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = valor,
                    fontSize = 12.sp,
                    color = if (seleccionado) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (seleccionado) FontWeight.ExtraBold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Default.ExpandMore,
                contentDescription = null,
                tint = DelisaRed,
                modifier = Modifier
                    .size(16.dp)
                    .graphicsLayer { rotationZ = chevronRotation }
            )
        }
    }
}

private fun formatearItinerarioCorto(id: String, rutaActiva: String?): String {
    val parts = id.split("_")
    if (parts.size < 2) return id
    val rutaRaw = parts[0]
    val diaCorto = parts[1]
    val cicloRaw = parts.getOrNull(2)
    val ciclo = when (cicloRaw) {
        "Par" -> "Sem A"
        "Non" -> "Sem B"
        "A", "B" -> "Sem $cicloRaw"
        null, "" -> null
        else -> "Sem $cicloRaw"
    }
    val mismaRuta = rutaActiva != null && normalizarRutaClave(rutaRaw) == normalizarRutaClave(rutaActiva)
    val rutaLimpia = if (mismaRuta) null else rutaRaw.replace(Regex("^(Ruta)(\\d+)", RegexOption.IGNORE_CASE), "$1 $2")
    return listOfNotNull(rutaLimpia, diaCorto, ciclo).joinToString(" · ")
}

@Composable
fun VistaListaRutas(
    clientes: List<ClienteEntity>,
    selectedIds: Set<String>,
    selectedRutaBase: String? = null,
    selectedDay: String? = null,
    selectedWeek: String? = null,
    scrollResetKey: String = "",
    scrollResetVersion: Long = 0L,
    onToggle: (String) -> Unit,
    masterGlowAlpha: Float,
    modifier: Modifier = Modifier
) {
    val currentItiId = "${selectedRutaBase?.replace(" ", "")}_${selectedDay}_${selectedWeek}"

    // Separamos en 2 bloques limpios: seleccionados arriba y resto abajo (orden alfabético)
    val clientesEnRuta = remember(clientes, selectedIds) {
        clientes
            .filter { selectedIds.contains(it.id) }
            .sortedBy { it.nombreNegocio.trim().lowercase() }
    }
    val clientesResto = remember(clientes, selectedIds) {
        clientes
            .filter { !selectedIds.contains(it.id) }
            .sortedBy { it.nombreNegocio.trim().lowercase() }
    }

    val listState = rememberLazyListState()

    // Siempre subir al inicio al cambiar ruta/día/ciclo/búsqueda/filtro o terminar de cargar un itinerario
    LaunchedEffect(scrollResetKey, scrollResetVersion) {
        listState.scrollToItem(0, 0)
        withFrameNanos { }
        if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
            listState.scrollToItem(0, 0)
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (clientesEnRuta.isNotEmpty()) {
            item(key = "header_en_ruta_${selectedRutaBase}_${selectedDay}_${selectedWeek}") {
                ItinerarioSectionHeader(
                    titulo = "EN ESTA RUTA",
                    cantidad = clientesEnRuta.size,
                    accentColor = DelisaRed,
                    modifier = Modifier.animateItem()
                )
            }

            itemsIndexed(items = clientesEnRuta, key = { _, c -> c.id }) { index, cliente ->
                ItinerarioCascadeItem(
                    cliente = cliente,
                    index = index,
                    seleccionado = true,
                    selectedRutaBase = selectedRutaBase,
                    currentItiId = currentItiId,
                    masterGlowAlpha = masterGlowAlpha,
                    onToggle = { onToggle(cliente.id) },
                    modifier = Modifier.animateItem()
                )
            }
        }

        if (clientesResto.isNotEmpty()) {
            item(key = "header_disponibles_${selectedRutaBase}_${selectedDay}_${selectedWeek}_${clientesEnRuta.isNotEmpty()}") {
                ItinerarioSectionHeader(
                    titulo = if (clientesEnRuta.isNotEmpty()) "OTROS CLIENTES" else "CLIENTES DISPONIBLES",
                    cantidad = clientesResto.size,
                    accentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .animateItem()
                        .padding(top = if (clientesEnRuta.isNotEmpty()) 6.dp else 0.dp)
                )
            }

            val baseIndex = clientesEnRuta.size
            itemsIndexed(items = clientesResto, key = { _, c -> c.id }) { localIndex, cliente ->
                ItinerarioCascadeItem(
                    cliente = cliente,
                    index = baseIndex + localIndex,
                    seleccionado = false,
                    selectedRutaBase = selectedRutaBase,
                    currentItiId = currentItiId,
                    masterGlowAlpha = masterGlowAlpha,
                    onToggle = { onToggle(cliente.id) },
                    modifier = Modifier.animateItem()
                )
            }
        }
    }
}

@Composable
private fun ItinerarioSectionHeader(
    titulo: String,
    cantidad: Int,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = titulo,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
                color = accentColor,
                letterSpacing = 1.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Surface(
                color = accentColor.copy(alpha = 0.12f),
                shape = RoundedCornerShape(50)
            ) {
                Text(
                    text = if (cantidad == 1) "1 cliente" else "$cantidad clientes",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = accentColor,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun ItinerarioCascadeItem(
    cliente: ClienteEntity,
    index: Int,
    seleccionado: Boolean,
    selectedRutaBase: String?,
    currentItiId: String,
    masterGlowAlpha: Float,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    var visible by remember(cliente.id) { mutableStateOf(index >= 10) }
    LaunchedEffect(cliente.id) {
        if (!visible) {
            delay((index * 24L).coerceAtMost(210L))
            visible = true
        }
    }
    val itemAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(210, easing = FastOutSlowInEasing),
        label = "cliItiAlpha"
    )
    val itemOffsetY by animateFloatAsState(
        targetValue = if (visible) 0f else 16f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "cliItiOffsetY"
    )

    ItemClienteItinerarioCard(
        cliente = cliente,
        seleccionado = seleccionado,
        selectedRutaBase = selectedRutaBase,
        currentItiId = currentItiId,
        masterGlowAlpha = masterGlowAlpha,
        onToggle = onToggle,
        modifier = modifier.graphicsLayer {
            alpha = itemAlpha
            translationY = itemOffsetY
        }
    )
}

@Composable
private fun ItemClienteItinerarioCard(
    cliente: ClienteEntity,
    seleccionado: Boolean,
    selectedRutaBase: String?,
    currentItiId: String,
    masterGlowAlpha: Float,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val cardInteraction = remember { MutableInteractionSource() }
    val isPressed by cardInteraction.collectIsPressedAsState()

    val cardScale by animateFloatAsState(
        targetValue = if (isPressed) 1.012f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "cliCardPress"
    )
    val cardElevation by animateDpAsState(
        targetValue = when {
            isPressed -> 7.dp
            seleccionado -> 5.dp
            else -> 3.dp
        },
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        label = "cliCardElev"
    )
    val borderColor by animateColorAsState(
        targetValue = if (seleccionado) DelisaRed.copy(alpha = 0.72f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.08f),
        animationSpec = tween(200),
        label = "cliBorderColor"
    )
    val borderWidth by animateDpAsState(
        targetValue = if (seleccionado) 1.6.dp else 0.8.dp,
        animationSpec = tween(200),
        label = "cliBorderWidth"
    )
    val actionBg by animateColorAsState(
        targetValue = if (seleccionado) DelisaRed else DelisaRed.copy(alpha = 0.1f),
        animationSpec = tween(200),
        label = "cliActionBg"
    )
    val actionIconTint by animateColorAsState(
        targetValue = if (seleccionado) Color.White else DelisaRed,
        animationSpec = tween(200),
        label = "cliActionTint"
    )

    val colorValor = when (cliente.valorCliente.lowercase()) {
        "alto" -> DelisaGreen
        "medio" -> DelisaYellow
        "bajo" -> DelisaRed
        else -> Color.Gray
    }
    val shadowTint = if (seleccionado) DelisaRed else colorValor

    val otrosItinerarios = remember(cliente.itinerarios, currentItiId) {
        cliente.itinerarios?.filter { it.isNotBlank() && it != currentItiId }.orEmpty()
    }
    val mostrarRutaBase = selectedRutaBase == null ||
        cliente.rutaId.isNullOrBlank() ||
        normalizarRutaClave(cliente.rutaId) != normalizarRutaClave(selectedRutaBase)

    val cardShape = RoundedCornerShape(22.dp)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .zIndex(if (isPressed) 6f else 0f)
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
            }
            .shadow(
                elevation = cardElevation,
                shape = cardShape,
                ambientColor = shadowTint.copy(alpha = 0.22f),
                spotColor = shadowTint.copy(alpha = 0.30f)
            ),
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(borderWidth, borderColor),
        interactionSource = cardInteraction,
        onClick = onToggle
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Avatar 70.dp con aura Neon Glow estilo Pantalla_Clientes (badge fuera de SubcomposeAsyncImage)
            Box(
                modifier = Modifier.size(78.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(78.dp)
                        .drawBehind {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        colorValor.copy(alpha = masterGlowAlpha * 0.36f),
                                        Color.Transparent
                                    ),
                                    center = center,
                                    radius = size.width * 0.7f
                                ),
                                radius = size.width * 0.7f
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.size(70.dp),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            width = 1.5.dp,
                            brush = Brush.linearGradient(
                                0.0f to colorValor.copy(alpha = 0.85f),
                                0.5f to colorValor.copy(alpha = 0.22f),
                                1.0f to colorValor.copy(alpha = 0.85f)
                            )
                        ),
                        tonalElevation = 2.dp
                    ) {
                        ClienteThumbImage(
                            url = cliente.fotografiaUrl,
                            context = context,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                // Insignia de check animada fuera de SubcomposeAsyncImage
                androidx.compose.animation.AnimatedVisibility(
                    visible = seleccionado,
                    enter = scaleIn(
                        spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium
                        )
                    ) + fadeIn(tween(150)),
                    exit = scaleOut(tween(120)) + fadeOut(tween(120)),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(1.dp)
                ) {
                    Surface(
                        color = DelisaRed,
                        shape = CircleShape,
                        border = BorderStroke(2.dp, MaterialTheme.colorScheme.surface),
                        modifier = Modifier.size(23.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
                        }
                    }
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = cliente.nombreNegocio.ifBlank { "Sin nombre" },
                    fontWeight = FontWeight.Black,
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (cliente.nombreDueno.isNotBlank()) {
                    Text(
                        text = cliente.nombreDueno,
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (mostrarRutaBase) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = cliente.rutaId?.takeIf { it.isNotBlank() } ?: "Sin ruta asignada",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.height(6.dp))

                // Etiquetas limpias en FlowRow
                ComposeFlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (seleccionado) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = DelisaRed.copy(alpha = 0.12f)
                        ) {
                            Text(
                                text = "EN RUTA",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Black,
                                color = DelisaRed,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }

                    if (otrosItinerarios.isNotEmpty()) {
                        otrosItinerarios.forEach { id ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = WarningOrange.copy(alpha = 0.13f)
                            ) {
                                Text(
                                    text = formatearItinerarioCorto(id, selectedRutaBase),
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = WarningOrange,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    } else if (!seleccionado) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                        ) {
                            Text(
                                text = "Sin asignar",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.width(10.dp))

            // Botón de acción circular con contraste claro
            Surface(
                onClick = onToggle,
                shape = CircleShape,
                color = actionBg,
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    AnimatedContent(
                        targetState = seleccionado,
                        transitionSpec = {
                            (scaleIn(spring(dampingRatio = 0.55f)) + fadeIn(tween(140)))
                                .togetherWith(scaleOut(tween(110)) + fadeOut(tween(110)))
                        },
                        label = "toggleIconAnim"
                    ) { isSel ->
                        Icon(
                            imageVector = if (isSel) Icons.Default.Check else Icons.Default.Add,
                            contentDescription = if (isSel) "Quitar de ruta" else "Agregar a ruta",
                            tint = actionIconTint,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClienteThumbImage(
    url: String?,
    context: android.content.Context,
    modifier: Modifier = Modifier
) {
    if (url.isNullOrBlank()) {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Storefront,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(26.dp)
            )
        }
    } else {
        SubcomposeAsyncImage(
            model = ImageRequest.Builder(context)
                .data(url)
                .crossfade(true)
                .build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier,
            loading = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Storefront,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                        modifier = Modifier.size(22.dp)
                    )
                }
            },
            error = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Storefront,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        )
    }
}

@Composable
private fun ItinerariosSkeleton() {
    val transition = rememberInfiniteTransition(label = "itinerariosShimmer")
    val shimmerX by transition.animateFloat(
        initialValue = -300f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "itinerariosShimmerX"
    )
    val baseColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    val highlightColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
    val brush = Brush.linearGradient(
        colors = listOf(baseColor, highlightColor, baseColor),
        start = Offset(shimmerX, 0f),
        end = Offset(shimmerX + 280f, 120f)
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        userScrollEnabled = false
    ) {
        items(6) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(brush)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.65f)
                                .height(14.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(brush)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.42f)
                                .height(11.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(brush)
                        )
                        Box(
                            modifier = Modifier
                                .width(84.dp)
                                .height(16.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(brush)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(brush)
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyItinerariosState(
    tieneFiltros: Boolean,
    onLimpiar: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(
                color = DelisaRed.copy(alpha = 0.1f),
                shape = CircleShape,
                modifier = Modifier.size(72.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (tieneFiltros) Icons.Default.SearchOff else Icons.Default.Storefront,
                        contentDescription = null,
                        tint = DelisaRed,
                        modifier = Modifier.size(34.dp)
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = if (tieneFiltros) "Sin coincidencias" else "Sin clientes disponibles",
                fontWeight = FontWeight.Black,
                fontSize = 16.sp,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (tieneFiltros) {
                    "No encontramos clientes con los filtros actuales."
                } else {
                    "No hay clientes registrados para esta ruta."
                },
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (tieneFiltros) {
                Spacer(Modifier.height(14.dp))
                OutlinedButton(
                    onClick = onLimpiar,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DelisaRed.copy(alpha = 0.4f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DelisaRed)
                ) {
                    Icon(Icons.Default.FilterAltOff, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Limpiar filtros", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
fun VistaMapaRutas(
    clientesValidos: List<ClienteEntity>,
    selectedIds: Set<String>,
    selectedRutaBase: String?,
    selectedDay: String?,
    selectedWeek: String?,
    cameraState: CameraPositionState,
    onToggle: (String) -> Unit,
    onRecenter: () -> Unit,
    isMapVisible: Boolean,
    masterGlowAlpha: Float,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var selMap by remember { mutableStateOf<ClienteEntity?>(null) }

    val clienteSeleccionadoMapa = remember(selMap, clientesValidos) {
        selMap?.let { actual -> clientesValidos.find { it.id == actual.id } ?: actual }
    }

    val currentItiId = remember(selectedRutaBase, selectedDay, selectedWeek) {
        if (selectedRutaBase != null && selectedDay != null && selectedWeek != null) {
            "${selectedRutaBase.replace(" ", "")}_${selectedDay}_${selectedWeek}"
        } else {
            null
        }
    }

    var iconRojo by remember { mutableStateOf<BitmapDescriptor?>(null) }
    var iconVerde by remember { mutableStateOf<BitmapDescriptor?>(null) }
    var iconAmarillo by remember { mutableStateOf<BitmapDescriptor?>(null) }
    var iconSeleccionadoNegro by remember { mutableStateOf<BitmapDescriptor?>(null) }
    var iconEnRutaNaranja by remember { mutableStateOf<BitmapDescriptor?>(null) }

    val alfaMarcadores = remember { Animatable(0f) }
    var yaAnimado by remember { mutableStateOf(false) }

    LaunchedEffect(context) {
        try {
            withContext(Dispatchers.IO) {
                iconRojo = bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadorrojo, 100, 160)
                iconVerde = bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadorverde, 100, 160)
                iconAmarillo = bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadoramarillo, 100, 160)
                iconEnRutaNaranja = bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadornaranja, 130, 208)
                iconSeleccionadoNegro = bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadornegro, 130, 208)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error precargando marcadores", e)
        }
    }

    LaunchedEffect(isMapVisible) {
        if (isMapVisible && !yaAnimado) {
            delay(200)
            alfaMarcadores.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 550)
            )
            yaAnimado = true
        } else if (yaAnimado) {
            alfaMarcadores.snapTo(1f)
        }
    }

    Box(modifier = modifier) {
        GoogleMap(
            modifier = Modifier.fillMaxSize(),
            cameraPositionState = cameraState,
            onMapClick = { selMap = null },
            properties = MapProperties(isMyLocationEnabled = false),
            uiSettings = MapUiSettings(zoomControlsEnabled = false)
        ) {
            clientesValidos.forEach { c ->
                val isSelectedOnMap = c.id == (selMap?.id ?: "")
                val isIncludedInRoute = selectedIds.contains(c.id)

                val markerIcon = when {
                    isSelectedOnMap -> iconSeleccionadoNegro
                    isIncludedInRoute -> iconEnRutaNaranja
                    else -> when (c.valorCliente.lowercase()) {
                        "alto" -> iconVerde
                        "medio" -> iconAmarillo
                        "bajo" -> iconRojo
                        else -> iconRojo
                    }
                }

                key(c.id) {
                    Marker(
                        state = rememberMarkerState(position = LatLng(c.ubicacionLat, c.ubicacionLon)),
                        zIndex = if (isSelectedOnMap) 2f else if (isIncludedInRoute) 1.5f else 1f,
                        title = c.nombreNegocio,
                        icon = markerIcon ?: BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED),
                        alpha = alfaMarcadores.value,
                        onClick = {
                            selMap = c
                            true
                        }
                    )
                }
            }
        }

        // 🔹 BARRA SUPERIOR FLOTANTE DEL MAPA (CONTEO + RE-CENTRAR)
        AnimatedVisibility(
            visible = isMapVisible,
            enter = fadeIn(tween(240)) + slideInVertically { -it / 2 },
            exit = fadeOut(tween(150)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 10.dp, start = 14.dp, end = 14.dp)
                .zIndex(4f)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(99.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    shadowElevation = 4.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(WarningOrange)
                            )
                            Text(
                                text = "En ruta: ${selectedIds.size}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Text("·", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                        Text(
                            text = "${clientesValidos.size} en mapa",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    onClick = onRecenter,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    shadowElevation = 4.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.CenterFocusStrong,
                            contentDescription = "Centrar mapa",
                            tint = DelisaRed,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        // 🔹 TARJETA FLOTANTE DEL CLIENTE SELECCIONADO EN EL MAPA
        AnimatedVisibility(
            visible = clienteSeleccionadoMapa != null,
            enter = slideInVertically(
                animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium)
            ) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 86.dp, start = 14.dp, end = 14.dp)
                .zIndex(5f)
        ) {
            clienteSeleccionadoMapa?.let { clienteActual ->
                AnimatedContent(
                    targetState = clienteActual,
                    transitionSpec = {
                        fadeIn(tween(180)).togetherWith(fadeOut(tween(140)))
                    },
                    label = "mapSelectedClientCard"
                ) { c ->
                    val colorValor = when (c.valorCliente.lowercase()) {
                        "alto" -> DelisaGreen
                        "medio" -> DelisaYellow
                        "bajo" -> DelisaRed
                        else -> MaterialTheme.colorScheme.outline
                    }
                    val isSelected = selectedIds.contains(c.id)
                    val itinerariosGuardados = remember(c.itinerarios) {
                        c.itinerarios?.filter { it.isNotBlank() }.orEmpty()
                    }
                    val btnInteraction = remember { MutableInteractionSource() }
                    val btnPressed by btnInteraction.collectIsPressedAsState()
                    val btnScale by animateFloatAsState(
                        targetValue = if (btnPressed) 0.95f else 1f,
                        animationSpec = spring(dampingRatio = 0.55f),
                        label = "mapBtnScale"
                    )

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .shadow(12.dp, RoundedCornerShape(22.dp)),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isSelected) DelisaRed.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(66.dp)
                                        .drawBehind {
                                            drawCircle(
                                                brush = Brush.radialGradient(
                                                    colors = listOf(colorValor.copy(alpha = masterGlowAlpha * 0.35f), Color.Transparent),
                                                    center = center,
                                                    radius = size.width * 0.68f
                                                ),
                                                radius = size.width * 0.68f
                                            )
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Surface(
                                        modifier = Modifier.size(60.dp),
                                        shape = RoundedCornerShape(15.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                        border = BorderStroke(
                                            width = 1.5.dp,
                                            brush = Brush.linearGradient(
                                                0.0f to colorValor.copy(alpha = 0.85f),
                                                0.5f to colorValor.copy(alpha = 0.25f),
                                                1.0f to colorValor.copy(alpha = 0.85f)
                                            )
                                        )
                                    ) {
                                        ClienteThumbImage(
                                            url = c.fotografiaUrl,
                                            context = context,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }

                                Spacer(Modifier.width(12.dp))

                                Column(Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = c.nombreNegocio,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 15.sp,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (c.valorCliente.isNotBlank()) {
                                            Surface(
                                                color = colorValor.copy(alpha = 0.14f),
                                                shape = RoundedCornerShape(6.dp)
                                            ) {
                                                Text(
                                                    text = c.valorCliente.uppercase(),
                                                    fontSize = 8.sp,
                                                    fontWeight = FontWeight.Black,
                                                    color = colorValor,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (c.nombreDueno.isNotBlank()) {
                                        Text(
                                            text = c.nombreDueno,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = if (!c.rutaId.isNullOrBlank()) "Ruta base: ${c.rutaId}" else "Sin ruta base",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                IconButton(
                                    onClick = { selMap = null },
                                    modifier = Modifier
                                        .align(Alignment.Top)
                                        .size(28.dp)
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f), CircleShape)
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Cerrar",
                                        modifier = Modifier.size(15.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            // 🔹 ASIGNACIÓN ACTUAL (RUTA · DÍA · SEMANA O SIN ASIGNAR)
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    val esNuevoEnSeleccionActual = isSelected && (currentItiId == null || !itinerariosGuardados.contains(currentItiId))
                                    val sinNingunaAsignacion = itinerariosGuardados.isEmpty() && !isSelected

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (sinNingunaAsignacion) Icons.Default.EventBusy else Icons.Default.EventAvailable,
                                            contentDescription = null,
                                            tint = if (sinNingunaAsignacion) WarningOrange else DelisaRed,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = if (sinNingunaAsignacion) "ESTADO DE RUTA" else "ASIGNADO A",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Black,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            letterSpacing = 0.6.sp
                                        )
                                    }

                                    if (sinNingunaAsignacion) {
                                        Surface(
                                            color = WarningOrange.copy(alpha = 0.14f),
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Text(
                                                text = "No está asignado a ninguna ruta",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = WarningOrange,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    } else {
                                        ComposeFlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            itinerariosGuardados.forEach { itiId ->
                                                val esActual = itiId == currentItiId
                                                val pendienteQuitar = esActual && !isSelected
                                                val chipColor = when {
                                                    pendienteQuitar -> MaterialTheme.colorScheme.onSurfaceVariant
                                                    esActual -> DelisaRed
                                                    else -> WarningOrange
                                                }
                                                Surface(
                                                    color = chipColor.copy(alpha = 0.13f),
                                                    shape = RoundedCornerShape(8.dp)
                                                ) {
                                                    Text(
                                                        text = formatearItinerarioLegible(itiId) + if (pendienteQuitar) " (al guardar se quita)" else "",
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        color = chipColor,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                    )
                                                }
                                            }

                                            if (esNuevoEnSeleccionActual) {
                                                val textoPendiente = if (selectedRutaBase != null && selectedDay != null && selectedWeek != null) {
                                                    "Por asignar: $selectedRutaBase · ${nombreDiaCompleto(selectedDay)} · Semana $selectedWeek"
                                                } else {
                                                    "Seleccionado (elige Ruta, Día y Semana)"
                                                }
                                                Surface(
                                                    color = DelisaGreen.copy(alpha = 0.14f),
                                                    shape = RoundedCornerShape(8.dp)
                                                ) {
                                                    Text(
                                                        text = textoPendiente,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        color = DelisaGreen,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // 🔹 BOTÓN DE ACCIÓN
                            val btnColor by animateColorAsState(
                                targetValue = if (isSelected) DelisaRed.copy(alpha = 0.14f) else DelisaRed,
                                animationSpec = tween(180),
                                label = "mapToggleBtnBg"
                            )
                            val btnTextColor by animateColorAsState(
                                targetValue = if (isSelected) DelisaRed else Color.White,
                                animationSpec = tween(180),
                                label = "mapToggleBtnFg"
                            )

                            Button(
                                onClick = { onToggle(c.id) },
                                interactionSource = btnInteraction,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = btnColor,
                                    contentColor = btnTextColor
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(40.dp)
                                    .graphicsLayer {
                                        scaleX = btnScale
                                        scaleY = btnScale
                                    },
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
                            ) {
                                Icon(
                                    imageVector = if (isSelected) Icons.Default.RemoveCircleOutline else Icons.Default.AddCircleOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (isSelected) "QUITAR DE ESTA RUTA" else "AGREGAR A ESTA RUTA",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, showSystemUi = true, name = "Gestión Rutas - Lista")
@Composable
fun GestionRutasPreview() {
    val clientes = listOf(
        ClienteEntity("1", "Abarrotes Don Pepe", "Pepe", "", "", "", 19.47, -96.58, null, true, "medio", 0L, true, "", 0L, "Ruta 1", listOf("Ruta1_Lun_A"))
    )
    DeliveryTheme {
        PantallaGestionRutasContent(
            uiState = GestionRutasUiState(
                isLoading = false,
                clientesDisponibles = clientes,
                selectedClientIds = setOf("1"),
                selectedRutaBase = "Ruta 1",
                selectedDay = "Lun",
                selectedWeek = "A"
            ),
            onBack = {},
            onRutaBaseSelect = {},
            onDaySelect = {},
            onWeekSelect = {},
            onToggleCliente = {},
            onSearchQueryChanged = {},
            onSave = {}
        )
    }
}
