package com.gruposanangel.delivery.ui.screens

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.gruposanangel.delivery.data.RutaEntity
import com.gruposanangel.delivery.ui.theme.*
import kotlinx.coroutines.delay

private fun formatearTipoAlmacen(tipo: String?): String = when (tipo?.uppercase()) {
    "BODEGA_REGIONAL" -> "Bodega Regional"
    "ALMACEN VEHICULAR" -> "Almacén Vehicular"
    null, "" -> "Sin tipo"
    else -> tipo.replace("_", " ").lowercase().replaceFirstChar { it.uppercase() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Pantalla_Gestion_Almacenes(navController: NavController) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val viewModel: AlmacenViewModel = viewModel()
    val uiState by viewModel.uiState.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }

    var showAddAlmacenDialog by remember { mutableStateOf(false) }
    var showAddRutaDialog by remember { mutableStateOf(false) }

    var showEditAlmacenDialog by remember { mutableStateOf<AlmacenEntity?>(null) }
    var showDeleteAlmacenDialog by remember { mutableStateOf<String?>(null) }

    var showEditRutaDialog by remember { mutableStateOf<RutaEntity?>(null) }
    var showDeleteRutaDialog by remember { mutableStateOf<String?>(null) }

    // Mostrar errores de Firestore
    LaunchedEffect(uiState.error) {
        uiState.error?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            viewModel.clearError()
        }
    }

    // Conteo de rutas vinculadas por almacén
    val rutasPorAlmacen = remember(uiState.rutaToAlmacen) {
        uiState.rutaToAlmacen.values.groupingBy { it }.eachCount()
    }

    val almacenesFiltrados = remember(uiState.almacenes, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) uiState.almacenes
        else uiState.almacenes.filter {
            it.nombre.lowercase().contains(q) ||
                formatearTipoAlmacen(it.tipo).lowercase().contains(q)
        }
    }

    val rutasFiltradas = remember(uiState.rutas, uiState.rutaToAlmacen, uiState.rutaToClientesId, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) uiState.rutas
        else uiState.rutas.filter { ruta ->
            val alm = uiState.rutaToAlmacen[ruta.id].orEmpty()
            val hereda = uiState.rutaToClientesId[ruta.id].orEmpty()
            ruta.nombre.lowercase().contains(q) ||
                alm.lowercase().contains(q) ||
                hereda.lowercase().contains(q)
        }
    }

    // Animación compartida para brillo del FAB y rotación del botón recargar
    val infiniteTransition = rememberInfiniteTransition(label = "almacenesPulse")
    val sheenProgress by infiniteTransition.animateFloat(
        initialValue = -0.5f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, delayMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "fabSheen"
    )
    val refreshRotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "refreshSpin"
    )

    val almacenesListState = rememberLazyListState()
    val rutasListState = rememberLazyListState()

    LaunchedEffect(searchQuery) {
        if (selectedTab == 0) almacenesListState.scrollToItem(0)
        else rutasListState.scrollToItem(0)
    }

    val isInitialLoading = uiState.isLoading && uiState.almacenes.isEmpty() && uiState.rutas.isEmpty()

    Scaffold(
        topBar = {
            // 🔹 PANEL SUPERIOR UNIFICADO (HEADER + SEGMENTED TABS + BUSCADOR)
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 4.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(bottom = 12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            IconButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    navController.popBackStack()
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Atrás",
                                    tint = DelisaRed
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                AnimatedContent(
                                    targetState = selectedTab,
                                    transitionSpec = {
                                        (fadeIn(tween(180)) + slideInVertically { -it / 3 })
                                            .togetherWith(fadeOut(tween(140)) + slideOutVertically { it / 3 })
                                    },
                                    label = "almacenesHeaderTitle"
                                ) { tab ->
                                    Text(
                                        text = if (tab == 0) "GESTIÓN DE ALMACENES" else "GESTIÓN DE RUTAS BASE",
                                        fontWeight = FontWeight.Black,
                                        fontSize = 15.sp,
                                        letterSpacing = 0.6.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = if (isInitialLoading) {
                                        "Sincronizando almacenes y rutas..."
                                    } else {
                                        "${uiState.almacenes.size} almacenes · ${uiState.rutas.size} rutas base"
                                    },
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        IconButton(
                            onClick = {
                                if (!uiState.isLoading) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.cargarTodo()
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Actualizar",
                                tint = if (uiState.isLoading) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.rotate(if (uiState.isLoading) refreshRotation else 0f)
                            )
                        }
                    }

                    // 🔹 SELECTOR SEGMENTADO MODERNO CON PÍLDORA DESLIZANTE OPACA (ALMACENES | RUTAS BASE)
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(4.dp)
                                .height(40.dp)
                        ) {
                            val indicatorFraction by animateFloatAsState(
                                targetValue = if (selectedTab == 0) 0f else 1f,
                                animationSpec = spring(
                                    dampingRatio = 0.78f,
                                    stiffness = Spring.StiffnessMediumLow
                                ),
                                label = "segIndicatorFraction"
                            )

                            // Píldora activa 100% opaca que se desliza suavemente en fase de dibujo sin artefactos de sombra
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth(0.5f)
                                    .fillMaxHeight()
                                    .graphicsLayer {
                                        translationX = indicatorFraction * size.width
                                    },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, DelisaRed.copy(alpha = 0.20f)),
                                shadowElevation = 2.dp
                            ) {}

                            Row(modifier = Modifier.fillMaxSize()) {
                                AlmacenSegmentTab(
                                    label = "Almacenes",
                                    count = uiState.almacenes.size,
                                    icon = Icons.Default.Warehouse,
                                    selected = selectedTab == 0,
                                    onClick = {
                                        if (selectedTab != 0) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            selectedTab = 0
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                                AlmacenSegmentTab(
                                    label = "Rutas Base",
                                    count = uiState.rutas.size,
                                    icon = Icons.AutoMirrored.Filled.AltRoute,
                                    selected = selectedTab == 1,
                                    onClick = {
                                        if (selectedTab != 1) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            selectedTab = 1
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // 🔹 BUSCADOR CON ANIMACIÓN DE FOCO
                    val searchInteraction = remember { MutableInteractionSource() }
                    val searchFocused by searchInteraction.collectIsFocusedAsState()
                    val searchBorderColor by animateColorAsState(
                        targetValue = if (searchFocused) DelisaRed else MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
                        animationSpec = tween(200),
                        label = "searchBorderColor"
                    )

                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = {
                            Text(
                                text = if (selectedTab == 0) "Buscar almacén o tipo..." else "Buscar ruta o almacén...",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = if (searchFocused) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        trailingIcon = {
                            AnimatedVisibility(
                                visible = searchQuery.isNotEmpty(),
                                enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.7f),
                                exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.7f)
                            ) {
                                IconButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        searchQuery = ""
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Limpiar búsqueda",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        interactionSource = searchInteraction,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = searchBorderColor,
                            unfocusedBorderColor = searchBorderColor,
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
                            cursorColor = DelisaRed
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .height(50.dp)
                    )
                }
            }
        },
        floatingActionButton = {
            val fabInteraction = remember { MutableInteractionSource() }
            val fabPressed by fabInteraction.collectIsPressedAsState()
            val fabScale by animateFloatAsState(
                targetValue = if (fabPressed) 0.94f else 1f,
                animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
                label = "almacenFabScale"
            )
            val fabElevation by animateDpAsState(
                targetValue = if (fabPressed) 2.dp else 8.dp,
                animationSpec = tween(160),
                label = "almacenFabElevation"
            )

            Surface(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (selectedTab == 0) showAddAlmacenDialog = true
                    else showAddRutaDialog = true
                },
                interactionSource = fabInteraction,
                shape = RoundedCornerShape(18.dp),
                color = DelisaRed,
                contentColor = Color.White,
                modifier = Modifier
                    .height(54.dp)
                    .graphicsLayer {
                        scaleX = fabScale
                        scaleY = fabScale
                    }
                    .shadow(
                        elevation = fabElevation,
                        shape = RoundedCornerShape(18.dp),
                        ambientColor = DelisaRed.copy(alpha = 0.45f),
                        spotColor = DelisaRed.copy(alpha = 0.45f)
                    )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .drawWithContent {
                            drawContent()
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
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Añadir",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                        AnimatedContent(
                            targetState = selectedTab,
                            transitionSpec = {
                                (fadeIn(tween(180)) + slideInVertically { -it / 2 })
                                    .togetherWith(fadeOut(tween(140)) + slideOutVertically { it / 2 })
                            },
                            label = "fabLabelAnim"
                        ) { tab ->
                            Text(
                                text = if (tab == 0) "NUEVO ALMACÉN" else "NUEVA RUTA",
                                fontWeight = FontWeight.Black,
                                fontSize = 13.sp,
                                letterSpacing = 0.6.sp,
                                color = Color.White
                            )
                        }
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Crossfade(
                targetState = isInitialLoading,
                animationSpec = tween(250),
                label = "almacenesLoadingCrossfade"
            ) { loadingInicial ->
                if (loadingInicial) {
                    AlmacenesSkeleton()
                } else {
                    AnimatedContent(
                        targetState = selectedTab,
                        transitionSpec = {
                            val dir = if (targetState > initialState) 1 else -1
                            (slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { dir * it / 4 } + fadeIn(tween(220)))
                                .togetherWith(
                                    slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) { -dir * it / 4 } + fadeOut(tween(160))
                                )
                        },
                        label = "almacenesTabContent"
                    ) { tab ->
                        if (tab == 0) {
                            LazyColumn(
                                state = almacenesListState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 104.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                item(key = "header_almacenes") {
                                    AlmacenSectionHeader(
                                        titulo = "ALMACENES REGISTRADOS",
                                        cantidad = almacenesFiltrados.size,
                                        accentColor = DelisaRed
                                    )
                                }

                                if (almacenesFiltrados.isEmpty()) {
                                    item(key = "empty_almacenes") {
                                        EmptyStateMessage(
                                            message = if (searchQuery.isNotBlank()) {
                                                "No se encontraron almacenes para \"$searchQuery\""
                                            } else {
                                                "No hay almacenes registrados todavía"
                                            },
                                            icon = Icons.Default.Warehouse,
                                            actionLabel = if (searchQuery.isNotBlank()) "Limpiar búsqueda" else "Crear almacén",
                                            onAction = {
                                                if (searchQuery.isNotBlank()) searchQuery = ""
                                                else showAddAlmacenDialog = true
                                            }
                                        )
                                    }
                                } else {
                                    itemsIndexed(
                                        items = almacenesFiltrados,
                                        key = { _, a -> a.id }
                                    ) { index, almacen ->
                                        AlmacenCascadeWrapper(key = almacen.id, index = index, modifier = Modifier.animateItem()) {
                                            AlmacenCard(
                                                nombre = almacen.nombre,
                                                tipo = almacen.tipo ?: "Sin tipo",
                                                rutasVinculadas = rutasPorAlmacen[almacen.nombre]
                                                    ?: rutasPorAlmacen[almacen.id]
                                                    ?: 0,
                                                onEdit = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    showEditAlmacenDialog = almacen
                                                },
                                                onDelete = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    showDeleteAlmacenDialog = almacen.nombre
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            LazyColumn(
                                state = rutasListState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 104.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                item(key = "header_rutas") {
                                    AlmacenSectionHeader(
                                        titulo = "RUTAS COMERCIALES",
                                        cantidad = rutasFiltradas.size,
                                        accentColor = DelisaRed
                                    )
                                }

                                if (rutasFiltradas.isEmpty()) {
                                    item(key = "empty_rutas") {
                                        EmptyStateMessage(
                                            message = if (searchQuery.isNotBlank()) {
                                                "No se encontraron rutas para \"$searchQuery\""
                                            } else {
                                                "No hay rutas base registradas todavía"
                                            },
                                            icon = Icons.AutoMirrored.Filled.AltRoute,
                                            actionLabel = if (searchQuery.isNotBlank()) "Limpiar búsqueda" else "Crear ruta",
                                            onAction = {
                                                if (searchQuery.isNotBlank()) searchQuery = ""
                                                else showAddRutaDialog = true
                                            }
                                        )
                                    }
                                } else {
                                    itemsIndexed(
                                        items = rutasFiltradas,
                                        key = { _, r -> r.id }
                                    ) { index, ruta ->
                                        val almacenVinculado = uiState.rutaToAlmacen[ruta.id] ?: "Sin almacén"
                                        val heredaDe = uiState.rutaToClientesId[ruta.id]
                                        AlmacenCascadeWrapper(key = ruta.id, index = index, modifier = Modifier.animateItem()) {
                                            RutaBaseCard(
                                                nombre = ruta.nombre,
                                                almacen = almacenVinculado,
                                                heredaDe = heredaDe,
                                                onEdit = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    showEditRutaDialog = ruta
                                                },
                                                onDelete = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    showDeleteRutaDialog = ruta.id
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 🔹 PÍLDORA FLOTANTE DE SINCRONIZACIÓN (SIN BLANQUEAR LA LISTA)
            androidx.compose.animation.AnimatedVisibility(
                visible = uiState.isLoading && !isInitialLoading,
                enter = fadeIn(tween(180)) + slideInVertically { -it },
                exit = fadeOut(tween(180)) + slideOutVertically { -it },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp)
                    .zIndex(10f)
            ) {
                Surface(
                    shape = RoundedCornerShape(99.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, DelisaRed.copy(alpha = 0.25f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            color = DelisaRed,
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = "Actualizando...",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }

    // --- DIÁLOGOS DE ALMACÉN ---
    if (showAddAlmacenDialog) {
        var nombre by remember { mutableStateOf("") }
        var tipoSeleccionado by remember { mutableStateOf(uiState.tiposDisponibles.firstOrNull() ?: "ALMACEN VEHICULAR") }
        var expandedTipo by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showAddAlmacenDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            icon = {
                DialogHeaderBadge(icon = Icons.Default.Warehouse, accent = DelisaRed)
            },
            title = {
                Text(
                    text = "Nuevo Almacén",
                    fontWeight = FontWeight.Black,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    OutlinedTextField(
                        value = nombre,
                        onValueChange = { nombre = it },
                        label = { Text("Nombre del Almacén") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = DelisaRed,
                            focusedLabelColor = DelisaRed,
                            cursorColor = DelisaRed
                        )
                    )

                    Text("Tipo de Almacén", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = DelisaRed)

                    AlmacenDropdownField(
                        valor = formatearTipoAlmacen(tipoSeleccionado),
                        expanded = expandedTipo,
                        onToggle = { expandedTipo = it },
                        opciones = uiState.tiposDisponibles,
                        labelOpcion = { formatearTipoAlmacen(it) },
                        opcionSeleccionada = tipoSeleccionado,
                        onSelect = {
                            tipoSeleccionado = it
                            expandedTipo = false
                        }
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (nombre.isNotBlank()) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.crearAlmacen(nombre.trim(), tipoSeleccionado) {
                                showAddAlmacenDialog = false
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("CREAR", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddAlmacenDialog = false }) {
                    Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    showEditAlmacenDialog?.let { entity ->
        var nombre by remember(entity.id) { mutableStateOf(entity.nombre) }
        var tipoSeleccionado by remember(entity.id) {
            mutableStateOf(entity.tipo ?: uiState.tiposDisponibles.firstOrNull() ?: "ALMACEN VEHICULAR")
        }
        var expandedTipo by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showEditAlmacenDialog = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            icon = {
                DialogHeaderBadge(icon = Icons.Default.Edit, accent = DelisaGreen)
            },
            title = {
                Text(
                    text = "Editar Almacén",
                    fontWeight = FontWeight.Black,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    OutlinedTextField(
                        value = nombre,
                        onValueChange = { nombre = it },
                        label = { Text("Nombre del Almacén") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = DelisaGreen,
                            focusedLabelColor = DelisaGreen,
                            cursorColor = DelisaGreen
                        )
                    )

                    Text("Tipo de Almacén", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = DelisaGreen)

                    AlmacenDropdownField(
                        valor = formatearTipoAlmacen(tipoSeleccionado),
                        expanded = expandedTipo,
                        onToggle = { expandedTipo = it },
                        opciones = uiState.tiposDisponibles,
                        labelOpcion = { formatearTipoAlmacen(it) },
                        opcionSeleccionada = tipoSeleccionado,
                        accent = DelisaGreen,
                        onSelect = {
                            tipoSeleccionado = it
                            expandedTipo = false
                        }
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val limpio = nombre.trim()
                        if (limpio.isNotBlank() && (limpio != entity.nombre || tipoSeleccionado != entity.tipo)) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.editarAlmacen(entity.nombre, limpio, tipoSeleccionado) {
                                showEditAlmacenDialog = null
                            }
                        } else {
                            showEditAlmacenDialog = null
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaGreen),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("GUARDAR", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditAlmacenDialog = null }) {
                    Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    showDeleteAlmacenDialog?.let { nombre ->
        AlertDialog(
            onDismissRequest = { showDeleteAlmacenDialog = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            icon = {
                DialogHeaderBadge(icon = Icons.Default.DeleteForever, accent = DelisaRed)
            },
            title = {
                Text(
                    text = "¿Eliminar Almacén?",
                    fontWeight = FontWeight.Black,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            text = {
                Text(
                    text = "¿Estás seguro de que deseas eliminar el almacén '$nombre'? Esta acción no se puede deshacer.",
                    textAlign = TextAlign.Center,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        viewModel.eliminarAlmacen(nombre)
                        showDeleteAlmacenDialog = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("ELIMINAR", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAlmacenDialog = null }, modifier = Modifier.fillMaxWidth()) {
                    Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    // --- DIÁLOGOS DE RUTA ---
    if (showAddRutaDialog) {
        var nombreRuta by remember { mutableStateOf("") }
        var almacenSeleccionado by remember { mutableStateOf(uiState.almacenes.firstOrNull()?.nombre ?: "") }
        var isComplementaria by remember { mutableStateOf(false) }
        var rutaReferencia by remember { mutableStateOf(uiState.rutas.firstOrNull()?.nombre ?: "") }

        var expandedAlmacen by remember { mutableStateOf(false) }
        var expandedRutaRef by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showAddRutaDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            icon = {
                DialogHeaderBadge(icon = Icons.AutoMirrored.Filled.AltRoute, accent = DelisaRed)
            },
            title = {
                Text(
                    text = "Nueva Ruta Base",
                    fontWeight = FontWeight.Black,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    OutlinedTextField(
                        value = nombreRuta,
                        onValueChange = { nombreRuta = it },
                        label = { Text("Nombre de la Ruta (ej: Ruta 1C)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = DelisaRed,
                            focusedLabelColor = DelisaRed,
                            cursorColor = DelisaRed
                        )
                    )

                    Text("Suministro de Inventario", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = DelisaRed)

                    AlmacenDropdownField(
                        valor = almacenSeleccionado.ifBlank { "Seleccionar almacén" },
                        expanded = expandedAlmacen,
                        onToggle = { expandedAlmacen = it },
                        opciones = uiState.almacenes.map { it.nombre },
                        labelOpcion = { it },
                        opcionSeleccionada = almacenSeleccionado,
                        onSelect = {
                            almacenSeleccionado = it
                            expandedAlmacen = false
                        }
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))

                    Surface(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            isComplementaria = !isComplementaria
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = if (isComplementaria) DelisaRed.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Checkbox(
                                checked = isComplementaria,
                                onCheckedChange = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    isComplementaria = it
                                },
                                colors = CheckboxDefaults.colors(checkedColor = DelisaRed)
                            )
                            Text("¿Es ruta complementaria?", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    AnimatedVisibility(
                        visible = isComplementaria,
                        enter = fadeIn(tween(180)) + expandVertically(),
                        exit = fadeOut(tween(140)) + shrinkVertically()
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Heredar Clientes de:", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = DelisaRed)

                            AlmacenDropdownField(
                                valor = rutaReferencia.ifBlank { "Seleccionar ruta principal" },
                                expanded = expandedRutaRef,
                                onToggle = { expandedRutaRef = it },
                                opciones = uiState.rutas.map { it.nombre },
                                labelOpcion = { it },
                                opcionSeleccionada = rutaReferencia,
                                onSelect = {
                                    rutaReferencia = it
                                    expandedRutaRef = false
                                }
                            )

                            Text(
                                text = "Los clientes asignados a '$rutaReferencia' se verán también en esta nueva ruta.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 14.sp
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (nombreRuta.isNotBlank() && almacenSeleccionado.isNotBlank()) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val finalRutaClientesId = if (isComplementaria) rutaReferencia else null
                            viewModel.crearRuta(nombreRuta.trim(), almacenSeleccionado, finalRutaClientesId) {
                                showAddRutaDialog = false
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("CREAR RUTA", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddRutaDialog = false }) {
                    Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    // Diálogo para Editar Ruta
    showEditRutaDialog?.let { ruta ->
        val currentRefId = uiState.rutaToClientesId[ruta.id]
        var nombreRuta by remember(ruta.id) { mutableStateOf(ruta.nombre) }
        var almacenSeleccionado by remember(ruta.id) {
            mutableStateOf(uiState.rutaToAlmacen[ruta.id] ?: uiState.almacenes.firstOrNull()?.nombre ?: "")
        }
        var isComplementaria by remember(ruta.id) { mutableStateOf(!currentRefId.isNullOrBlank()) }
        var rutaReferencia by remember(ruta.id) {
            mutableStateOf(currentRefId ?: uiState.rutas.firstOrNull { it.id != ruta.id }?.nombre ?: "")
        }

        var expandedAlmacen by remember { mutableStateOf(false) }
        var expandedRutaRef by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showEditRutaDialog = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            icon = {
                DialogHeaderBadge(icon = Icons.Default.Edit, accent = DelisaGreen)
            },
            title = {
                Text(
                    text = "Editar Ruta Base",
                    fontWeight = FontWeight.Black,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    OutlinedTextField(
                        value = nombreRuta,
                        onValueChange = { nombreRuta = it },
                        label = { Text("Nombre de la Ruta") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = DelisaGreen,
                            focusedLabelColor = DelisaGreen,
                            cursorColor = DelisaGreen
                        )
                    )

                    Text("Suministro de Inventario", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = DelisaGreen)

                    AlmacenDropdownField(
                        valor = almacenSeleccionado.ifBlank { "Seleccionar almacén" },
                        expanded = expandedAlmacen,
                        onToggle = { expandedAlmacen = it },
                        opciones = uiState.almacenes.map { it.nombre },
                        labelOpcion = { it },
                        opcionSeleccionada = almacenSeleccionado,
                        accent = DelisaGreen,
                        onSelect = {
                            almacenSeleccionado = it
                            expandedAlmacen = false
                        }
                    )

                    Surface(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            isComplementaria = !isComplementaria
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = if (isComplementaria) DelisaRed.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Checkbox(
                                checked = isComplementaria,
                                onCheckedChange = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    isComplementaria = it
                                },
                                colors = CheckboxDefaults.colors(checkedColor = DelisaRed)
                            )
                            Text("¿Es ruta complementaria?", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    AnimatedVisibility(
                        visible = isComplementaria,
                        enter = fadeIn(tween(180)) + expandVertically(),
                        exit = fadeOut(tween(140)) + shrinkVertically()
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Heredar Clientes de:", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = DelisaRed)

                            AlmacenDropdownField(
                                valor = rutaReferencia.ifBlank { "Seleccionar ruta principal" },
                                expanded = expandedRutaRef,
                                onToggle = { expandedRutaRef = it },
                                opciones = uiState.rutas.filter { it.id != ruta.id }.map { it.nombre },
                                labelOpcion = { it },
                                opcionSeleccionada = rutaReferencia,
                                onSelect = {
                                    rutaReferencia = it
                                    expandedRutaRef = false
                                }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (nombreRuta.isNotBlank()) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val finalRef = if (isComplementaria) rutaReferencia else null
                            viewModel.editarRuta(ruta.id, nombreRuta.trim(), almacenSeleccionado, finalRef) {
                                showEditRutaDialog = null
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaGreen),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("GUARDAR CAMBIOS", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditRutaDialog = null }) {
                    Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    showDeleteRutaDialog?.let { id ->
        AlertDialog(
            onDismissRequest = { showDeleteRutaDialog = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            icon = {
                DialogHeaderBadge(icon = Icons.Default.DeleteForever, accent = DelisaRed)
            },
            title = {
                Text(
                    text = "¿Eliminar Ruta Base?",
                    fontWeight = FontWeight.Black,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            text = {
                Text(
                    text = "¿Estás seguro de eliminar la ruta '$id'? Esta acción desvinculará a cualquier vendedor asignado.",
                    textAlign = TextAlign.Center,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        viewModel.eliminarRuta(id)
                        showDeleteRutaDialog = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("ELIMINAR", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteRutaDialog = null }, modifier = Modifier.fillMaxWidth()) {
                    Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}

@Composable
private fun AlmacenSegmentTab(
    label: String,
    count: Int,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val contentColor by animateColorAsState(
        targetValue = if (selected) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(220),
        label = "segContentColor"
    )
    val badgeBgColor by animateColorAsState(
        targetValue = if (selected) DelisaRed.copy(alpha = 0.14f) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f),
        animationSpec = tween(220),
        label = "segBadgeBgColor"
    )

    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Black else FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(badgeBgColor)
                    .padding(horizontal = 6.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = count.toString(),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                    color = contentColor
                )
            }
        }
    }
}

@Composable
private fun AlmacenSectionHeader(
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
                shape = RoundedCornerShape(99.dp)
            ) {
                Text(
                    text = if (cantidad == 1) "1 registro" else "$cantidad registros",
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
private fun AlmacenCascadeWrapper(
    key: String,
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    var visible by remember(key) { mutableStateOf(index >= 10) }
    LaunchedEffect(key) {
        if (!visible) {
            delay((index * 28L).coerceAtMost(210L))
            visible = true
        }
    }
    val itemAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "almItemAlpha"
    )
    val itemOffsetY by animateFloatAsState(
        targetValue = if (visible) 0f else 18f,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "almItemOffsetY"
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
private fun AlmacenesSkeleton() {
    val infinite = rememberInfiniteTransition(label = "almacenesShimmer")
    val shimmerAlpha by infinite.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.62f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "almShimmerAlpha"
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = shimmerAlpha))
            )
        }
        items(6) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = shimmerAlpha))
            )
        }
    }
}

@Composable
private fun DialogHeaderBadge(
    icon: ImageVector,
    accent: Color
) {
    Surface(
        color = accent.copy(alpha = 0.12f),
        shape = CircleShape,
        modifier = Modifier.size(48.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@Composable
private fun AlmacenDropdownField(
    valor: String,
    expanded: Boolean,
    onToggle: (Boolean) -> Unit,
    opciones: List<String>,
    labelOpcion: (String) -> String,
    opcionSeleccionada: String,
    accent: Color = DelisaRed,
    onSelect: (String) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(200),
        label = "dropdownChevron"
    )

    Box(modifier = Modifier.fillMaxWidth()) {
        Surface(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onToggle(!expanded)
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
            border = BorderStroke(
                width = if (expanded) 1.5.dp else 1.dp,
                color = if (expanded) accent else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = valor,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = if (expanded) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.rotate(chevronRot)
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onToggle(false) },
            modifier = Modifier.background(MaterialTheme.colorScheme.surface)
        ) {
            opciones.forEach { opcion ->
                val esActual = opcion == opcionSeleccionada
                DropdownMenuItem(
                    text = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = labelOpcion(opcion),
                                fontWeight = if (esActual) FontWeight.Black else FontWeight.Medium,
                                color = if (esActual) accent else MaterialTheme.colorScheme.onSurface
                            )
                            if (esActual) {
                                Icon(Icons.Default.Check, null, tint = accent, modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(opcion)
                    }
                )
            }
        }
    }
}

@Composable
fun EmptyStateMessage(
    message: String,
    icon: ImageVector = Icons.Default.Inventory2,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                color = DelisaRed.copy(alpha = 0.10f),
                shape = CircleShape,
                modifier = Modifier.size(60.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = DelisaRed,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            Text(
                text = message,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (actionLabel != null && onAction != null) {
                Button(
                    onClick = onAction,
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(actionLabel, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
fun RutaBaseCard(
    nombre: String,
    almacen: String,
    heredaDe: String? = null,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.985f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium),
        label = "rutaCardScale"
    )
    val elevation by animateDpAsState(
        targetValue = if (isPressed) 6.dp else 3.dp,
        animationSpec = tween(160),
        label = "rutaCardElev"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = elevation,
                shape = RoundedCornerShape(22.dp),
                ambientColor = DelisaRed.copy(alpha = 0.16f),
                spotColor = DelisaRed.copy(alpha = 0.16f)
            )
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = DelisaRed.copy(alpha = 0.08f)),
                onClick = onEdit
            ),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 14.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    color = DelisaRed.copy(alpha = 0.10f),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, DelisaRed.copy(alpha = 0.22f)),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.AltRoute,
                            contentDescription = null,
                            tint = DelisaRed,
                            modifier = Modifier.size(23.dp)
                        )
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = nombre,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warehouse,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = almacen,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (!heredaDe.isNullOrBlank()) {
                        Surface(
                            color = DelisaRed.copy(alpha = 0.10f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(0.8.dp, DelisaRed.copy(alpha = 0.22f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Default.Group, null, tint = DelisaRed, modifier = Modifier.size(12.dp))
                                Text(
                                    text = "Clientes de: $heredaDe",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black,
                                    color = DelisaRed,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.width(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(
                    onClick = onEdit,
                    shape = CircleShape,
                    color = DelisaGreen.copy(alpha = 0.12f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = "Editar",
                            tint = DelisaGreen,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Surface(
                    onClick = onDelete,
                    shape = CircleShape,
                    color = DelisaRed.copy(alpha = 0.10f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Eliminar",
                            tint = DelisaRed,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AlmacenCard(
    nombre: String,
    tipo: String,
    rutasVinculadas: Int = 0,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val esBodega = tipo.equals("BODEGA_REGIONAL", ignoreCase = true)
    val accentColor = if (esBodega) DelisaBlue else DelisaRed
    val iconVector = if (esBodega) Icons.Default.Warehouse else Icons.Default.LocalShipping

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.985f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium),
        label = "almacenCardScale"
    )
    val elevation by animateDpAsState(
        targetValue = if (isPressed) 6.dp else 3.dp,
        animationSpec = tween(160),
        label = "almacenCardElev"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = elevation,
                shape = RoundedCornerShape(22.dp),
                ambientColor = accentColor.copy(alpha = 0.18f),
                spotColor = accentColor.copy(alpha = 0.18f)
            )
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = accentColor.copy(alpha = 0.08f)),
                onClick = onEdit
            ),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 14.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    color = accentColor.copy(alpha = 0.10f),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.22f)),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = iconVector,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(23.dp)
                        )
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = nombre,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = accentColor.copy(alpha = 0.10f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = formatearTipoAlmacen(tipo),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = accentColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                        if (rutasVinculadas > 0) {
                            Surface(
                                color = DelisaGreen.copy(alpha = 0.12f),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = if (rutasVinculadas == 1) "1 ruta" else "$rutasVinculadas rutas",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = DelisaGreen,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.width(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(
                    onClick = onEdit,
                    shape = CircleShape,
                    color = DelisaGreen.copy(alpha = 0.12f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = "Editar",
                            tint = DelisaGreen,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Surface(
                    onClick = onDelete,
                    shape = CircleShape,
                    color = DelisaRed.copy(alpha = 0.10f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Eliminar",
                            tint = DelisaRed,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
