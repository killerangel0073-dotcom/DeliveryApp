@file:OptIn(ExperimentalMaterial3Api::class)

package com.gruposanangel.delivery.ui.screens

import android.bluetooth.BluetoothDevice
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.data.AppDatabase
import com.gruposanangel.delivery.data.FirebaseDataSource
import com.gruposanangel.delivery.data.RepositoryInventario
import com.gruposanangel.delivery.model.Plantilla_Producto
import com.gruposanangel.delivery.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.*

private enum class EstadoListaCargas {
    CARGANDO,
    VACIO,
    LISTA
}

@Composable
fun MovimientosInventarioScreen(
    navController: NavController,
    impresoraBluetooth: BluetoothDevice? = null,
    onImpresoraSeleccionada: (BluetoothDevice) -> Unit = {},
    preSelectedOrigen: String? = null,
    preSelectedDestino: String? = null,
    isEmergency: Boolean = false,
    isTabMode: Boolean = false,
    editOrderId: String? = null
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val isPreview = LocalInspectionMode.current

    val viewModel: MovimientosViewModel = viewModel(
        factory = remember {
            val db = AppDatabase.getDatabase(context.applicationContext)
            val firebaseDataSource = FirebaseDataSource()
            val inventarioRepo = RepositoryInventario(firebaseDataSource, db.productoDao(), db.VentaDao(), db.movimientoInventarioDao())
            val usuarioRepo = RepositoryUsuario(firebaseDataSource, db.usuarioDao())
            MovimientosViewModelFactory(inventarioRepo, usuarioRepo, context.applicationContext)
        }
    )

    val state by viewModel.uiState.collectAsState()
    val catalogo by viewModel.catalogoProductos.collectAsState()

    var expandedOrigen by remember { mutableStateOf(false) }
    var expandedDestino by remember { mutableStateOf(false) }
    var textoBusqueda by remember { mutableStateOf("") }
    var categoriaSeleccionada by remember { mutableStateOf<String?>(null) }
    var soloSeleccionados by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val formatoMoneda = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-MX")) }

    // Sincronizar parámetros de navegación si se proporcionan
    LaunchedEffect(preSelectedOrigen, preSelectedDestino, editOrderId) {
        if (editOrderId != null) {
            viewModel.cargarOrdenParaEditar(editOrderId)
        } else {
            if (preSelectedOrigen != null && preSelectedOrigen != state.origen) {
                viewModel.actualizarOrigen(preSelectedOrigen)
            }
            if (preSelectedDestino != null && preSelectedDestino != state.destino) {
                viewModel.actualizarDestino(preSelectedDestino, fromNavigation = true)
            }
        }
    }

    LaunchedEffect(state.origen, state.stockOrigen, state.isLoading) {
        if (catalogo.isNotEmpty() && !state.isLoading) {
            listState.scrollToItem(0)
        }
    }

    LaunchedEffect(textoBusqueda, categoriaSeleccionada, soloSeleccionados) {
        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
            listState.animateScrollToItem(0)
        }
    }

    LaunchedEffect(state.error) {
        state.error?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
        }
    }

    LaunchedEffect(state.errorSugerencia) {
        state.errorSugerencia?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            viewModel.limpiarErrorSugerencia()
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var ultimoAvisoStock by remember { mutableLongStateOf(0L) }

    val mostrarAvisoStock: (Int) -> Unit = { disponible ->
        val ahora = System.currentTimeMillis()
        if (ahora - ultimoAvisoStock > 2500) {
            ultimoAvisoStock = ahora
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(
                    message = "Stock insuficiente: $disponible disponibles",
                    duration = SnackbarDuration.Short
                )
            }
        }
    }

    val opcionesOrigen = remember(state.bodegas, isTabMode, state.isAdmin, state.isAlmacenRole) {
        if (state.isAdmin) {
            listOf("Almacen Huasteca", "Compra Producto")
        } else if (state.isAlmacenRole) {
            listOf("Almacen Huasteca")
        } else {
            val base = state.bodegas.ifEmpty { listOf("Almacen Huasteca") }
            if (isTabMode) base else listOf("Compra Producto") + base
        }
    }

    val opcionesDestino = remember(state.bodegas, state.almacenesVendedores, state.origen) {
        when {
            state.origen == "Compra Producto" -> state.bodegas.ifEmpty { listOf("Almacen Huasteca") }
            state.origen != "Selecciona Origen" -> state.almacenesVendedores.filter { it != state.origen }
            else -> emptyList()
        }
    }

    var mostrarDialogConfirmacion by remember { mutableStateOf(false) }

    val totalMonto = remember(catalogo, state.cantidades) {
        catalogo.sumOf { (state.cantidades[it.id] ?: 0) * it.precio }
    }
    val totalPiezas = remember(state.cantidades) {
        state.cantidades.values.sum()
    }
    val productosSeleccionadosCount = remember(state.cantidades) {
        state.cantidades.count { it.value > 0 }
    }

    LaunchedEffect(productosSeleccionadosCount) {
        if (productosSeleccionadosCount == 0 && soloSeleccionados) {
            soloSeleccionados = false
        }
    }

    val categoriasDisponibles = remember(catalogo) {
        catalogo.map { it.categoria.ifBlank { "General" } }.distinct().sorted()
    }

    val productosFiltrados = remember(catalogo, textoBusqueda, categoriaSeleccionada, soloSeleccionados, state.cantidades) {
        val q = textoBusqueda.trim()
        catalogo
            .filter { prod ->
                val cat = prod.categoria.ifBlank { "General" }
                val matchCat = categoriaSeleccionada == null || cat == categoriaSeleccionada
                val matchSel = !soloSeleccionados || (state.cantidades[prod.id] ?: 0) > 0
                val matchQuery = q.isEmpty() ||
                    prod.nombre.contains(q, ignoreCase = true) ||
                    prod.marca.contains(q, ignoreCase = true) ||
                    cat.contains(q, ignoreCase = true)
                matchCat && matchSel && matchQuery
            }
            .sortedWith(
                compareBy<Plantilla_Producto> { it.categoria.ifBlank { "General" } }
                    .thenBy { it.nombre.lowercase() }
            )
    }

    val productosPorCategoria = remember(productosFiltrados) {
        productosFiltrados.groupBy { it.categoria.ifBlank { "General" } }
    }

    val estadoLista = when {
        state.isLoading && catalogo.isEmpty() -> EstadoListaCargas.CARGANDO
        productosFiltrados.isEmpty() -> EstadoListaCargas.VACIO
        else -> EstadoListaCargas.LISTA
    }

    val tituloPantalla = when {
        editOrderId != null -> "EDITAR CARGA"
        isEmergency -> "CARGA DIRECTA"
        isTabMode -> "SURTIR VENDEDORES"
        else -> "GESTIÓN DE CARGAS"
    }

    val isDark = if (isPreview) false else ThemeConfig.isActuallyDark

    DeliveryTheme(darkTheme = isDark) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // 🔹 PANEL SUPERIOR: TÍTULO + SELECTORES + BUSCADOR + CHIPS
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 3.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp, bottom = 10.dp)
                        ) {
                            // Fila de título y acción VACIAR
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (!isTabMode) {
                                    IconButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            navController.popBackStack()
                                        }
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = DelisaRed)
                                    }
                                } else {
                                    Spacer(Modifier.width(12.dp))
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = tituloPantalla,
                                            fontWeight = FontWeight.Black,
                                            fontSize = 16.sp,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (isEmergency) {
                                            Spacer(Modifier.width(6.dp))
                                            Surface(
                                                color = WarningOrange.copy(alpha = 0.15f),
                                                shape = RoundedCornerShape(6.dp)
                                            ) {
                                                Text(
                                                    text = "EXPRESS",
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Black,
                                                    color = WarningOrange,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = if (state.origen == "Compra Producto") "Entrada de mercancía a bodega" else "Transferencia de inventario",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                AnimatedVisibility(
                                    visible = totalPiezas > 0,
                                    enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.85f),
                                    exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.85f)
                                ) {
                                    TextButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            viewModel.limpiarPantalla()
                                        },
                                        colors = ButtonDefaults.textButtonColors(contentColor = DelisaRed)
                                    ) {
                                        Icon(Icons.Default.DeleteSweep, null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("VACIAR", fontSize = 11.sp, fontWeight = FontWeight.Black)
                                    }
                                }
                            }

                            Spacer(Modifier.height(8.dp))

                            // Selectores ORIGEN y DESTINO simétricos
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp)
                                    .height(IntrinsicSize.Max),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                    SelectorCard(
                                        titulo = "ORIGEN",
                                        seleccionado = state.origen,
                                        placeholder = "Selecciona Origen",
                                        icon = Icons.Default.Warehouse,
                                        enabled = !isEmergency && state.isAdmin,
                                        expanded = expandedOrigen,
                                        modifier = Modifier.fillMaxSize(),
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            expandedOrigen = true
                                        }
                                    )
                                    DropdownMenu(
                                        expanded = expandedOrigen,
                                        onDismissRequest = { expandedOrigen = false },
                                        modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                                    ) {
                                        opcionesOrigen.forEach { op ->
                                            DropdownMenuItem(
                                                text = { Text(op, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium) },
                                                onClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    viewModel.actualizarOrigen(op)
                                                    expandedOrigen = false
                                                }
                                            )
                                        }
                                    }
                                }

                                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                    SelectorCard(
                                        titulo = "DESTINO",
                                        seleccionado = state.destino,
                                        placeholder = "Selecciona Destino",
                                        icon = Icons.Default.LocalShipping,
                                        enabled = !isEmergency && state.origen != "Selecciona Origen",
                                        expanded = expandedDestino,
                                        modifier = Modifier.fillMaxSize(),
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            expandedDestino = true
                                        }
                                    )
                                    DropdownMenu(
                                        expanded = expandedDestino,
                                        onDismissRequest = { expandedDestino = false },
                                        modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                                    ) {
                                        if (opcionesDestino.isEmpty()) {
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        "Sin almacenes con vendedor asignado",
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                },
                                                enabled = false,
                                                onClick = {}
                                            )
                                        } else {
                                            opcionesDestino.forEach { op ->
                                                DropdownMenuItem(
                                                    text = { Text(op, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium) },
                                                    onClick = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        viewModel.actualizarDestino(op)
                                                        expandedDestino = false
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            Spacer(Modifier.height(10.dp))

                            // Botón bajo demanda de Sugerencia Inteligente de Carga (Admin y Almacén)
                            val puedeSugerirCarga = !isEmergency &&
                                state.origen != "Selecciona Origen" &&
                                state.origen != "Compra Producto" &&
                                (state.destino.startsWith("Vendedor") || state.destino in state.almacenesVendedores)

                            AnimatedVisibility(
                                visible = puedeSugerirCarga,
                                enter = fadeIn(tween(180)) + expandVertically(tween(200)),
                                exit = fadeOut(tween(140)) + shrinkVertically(tween(160))
                            ) {
                                Column {
                                    BotonSugerenciaCargaBanner(
                                        destino = state.destino,
                                        isLoading = state.isCargandoSugerencia || state.isCargandoPronosticoBg,
                                        resumenListo = state.pronosticoDestino,
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            viewModel.abrirSugerenciaCarga()
                                        }
                                    )
                                    Spacer(Modifier.height(10.dp))
                                }
                            }

                            // Buscador compacto con borde animado al enfocar
                            val searchInteraction = remember { MutableInteractionSource() }
                            val isSearchFocused by searchInteraction.collectIsFocusedAsState()
                            val searchBorderColor by animateColorAsState(
                                targetValue = if (isSearchFocused) DelisaRed.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.18f),
                                animationSpec = tween(180),
                                label = "cargasSearchBorder"
                            )
                            val searchIconColor by animateColorAsState(
                                targetValue = if (isSearchFocused) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                animationSpec = tween(180),
                                label = "cargasSearchIcon"
                            )

                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                border = BorderStroke(1.dp, searchBorderColor)
                            ) {
                                TextField(
                                    value = textoBusqueda,
                                    onValueChange = { textoBusqueda = it },
                                    interactionSource = searchInteraction,
                                    placeholder = {
                                        Text(
                                            "Buscar producto o categoría...",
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
                                            enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.7f),
                                            exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.7f)
                                        ) {
                                            IconButton(
                                                onClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    textoBusqueda = ""
                                                }
                                            ) {
                                                Icon(Icons.Default.Clear, contentDescription = "Limpiar", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    textStyle = TextStyle(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
                                    colors = TextFieldDefaults.colors(
                                        focusedContainerColor = Color.Transparent,
                                        unfocusedContainerColor = Color.Transparent,
                                        disabledContainerColor = Color.Transparent,
                                        focusedIndicatorColor = Color.Transparent,
                                        unfocusedIndicatorColor = Color.Transparent,
                                        cursorColor = DelisaRed
                                    ),
                                    singleLine = true
                                )
                            }

                            // Chips rápidos: Todos / Seleccionados / Categorías
                            AnimatedVisibility(
                                visible = catalogo.isNotEmpty() && (categoriasDisponibles.size > 1 || productosSeleccionadosCount > 0),
                                enter = fadeIn(tween(200)) + expandVertically(tween(220)),
                                exit = fadeOut(tween(140)) + shrinkVertically(tween(160))
                            ) {
                                LazyRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp),
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    item(key = "carga_chip_todos") {
                                        CargaFilterChip(
                                            titulo = "Todos",
                                            seleccionado = categoriaSeleccionada == null && !soloSeleccionados,
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                categoriaSeleccionada = null
                                                soloSeleccionados = false
                                            }
                                        )
                                    }
                                    if (productosSeleccionadosCount > 0) {
                                        item(key = "carga_chip_sel") {
                                            CargaFilterChip(
                                                titulo = "Seleccionados ($productosSeleccionadosCount)",
                                                seleccionado = soloSeleccionados,
                                                accentColor = DelisaGreenDark,
                                                onClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    soloSeleccionados = !soloSeleccionados
                                                    if (soloSeleccionados) categoriaSeleccionada = null
                                                }
                                            )
                                        }
                                    }
                                    items(categoriasDisponibles, key = { "carga_cat_$it" }) { cat ->
                                        CargaFilterChip(
                                            titulo = cat,
                                            seleccionado = categoriaSeleccionada == cat && !soloSeleccionados,
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                soloSeleccionados = false
                                                categoriaSeleccionada = if (categoriaSeleccionada == cat) null else cat
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 🔹 LISTADO DE PRODUCTOS CON CROSSFADE
                    Crossfade(
                        targetState = estadoLista,
                        animationSpec = tween(220),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        label = "cargasListCrossfade"
                    ) { estado ->
                        when (estado) {
                            EstadoListaCargas.CARGANDO -> {
                                CargasSkeleton()
                            }

                            EstadoListaCargas.VACIO -> {
                                val hayFiltros = textoBusqueda.isNotBlank() || categoriaSeleccionada != null || soloSeleccionados
                                EmptyCargasState(
                                    hayFiltros = hayFiltros,
                                    onLimpiarFiltros = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        textoBusqueda = ""
                                        categoriaSeleccionada = null
                                        soloSeleccionados = false
                                    }
                                )
                            }

                            EstadoListaCargas.LISTA -> {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    var globalIdx = 0
                                    productosPorCategoria.forEach { (categoria, productos) ->
                                        val seleccionadosCat = productos.count { (state.cantidades[it.id] ?: 0) > 0 }
                                        item(key = "header_$categoria") {
                                            CargaCategoryHeader(
                                                titulo = categoria,
                                                totalItems = productos.size,
                                                seleccionados = seleccionadosCat,
                                                modifier = Modifier.animateItem()
                                            )
                                        }

                                        val offsetCat = globalIdx
                                        itemsIndexed(
                                            items = productos,
                                            key = { _, p -> p.id }
                                        ) { localIdx, producto ->
                                            val cascadeIdx = (offsetCat + localIdx).coerceAtMost(8)
                                            var visible by remember(producto.id) { mutableStateOf(false) }
                                            LaunchedEffect(producto.id) { visible = true }
                                            val alphaAnim by animateFloatAsState(
                                                targetValue = if (visible) 1f else 0f,
                                                animationSpec = tween(200, delayMillis = cascadeIdx * 20, easing = FastOutSlowInEasing),
                                                label = "cargaItemAlpha"
                                            )
                                            val transYAnim by animateFloatAsState(
                                                targetValue = if (visible) 0f else 14f,
                                                animationSpec = tween(200, delayMillis = cascadeIdx * 20, easing = FastOutSlowInEasing),
                                                label = "cargaItemTransY"
                                            )

                                            val esDestinoVendedor = state.destino != "Selecciona Destino" &&
                                                (state.destino.startsWith("Vendedor") || state.destino in state.almacenesVendedores)
                                            val pronosticoProd = state.pronosticoDestino?.pronosticoPorSku?.get(producto.id)

                                            ItemProductoCargaModerno(
                                                producto = producto,
                                                cantidadActual = state.cantidades[producto.id] ?: 0,
                                                stockDisponible = state.stockOrigen[producto.id] ?: 0,
                                                esCompra = state.origen == "Compra Producto" || isEmergency,
                                                isAudit = false,
                                                stockCamioneta = if (esDestinoVendedor) (state.stockDestino[producto.id] ?: 0) else null,
                                                pronostico = if (esDestinoVendedor) pronosticoProd else null,
                                                pronosticoCargado = state.pronosticoDestino != null,
                                                pronosticoCargando = state.isCargandoPronosticoBg || state.isCargandoSugerencia,
                                                onCantidadChange = { viewModel.actualizarCantidad(producto.id, it) },
                                                onStockLimitReached = { mostrarAvisoStock(state.stockOrigen[producto.id] ?: 0) },
                                                modifier = Modifier
                                                    .animateItem()
                                                    .graphicsLayer {
                                                        alpha = alphaAnim
                                                        translationY = transYAnim
                                                    }
                                            )
                                        }
                                        globalIdx += productos.size
                                    }
                                }
                            }
                        }
                    }

                    // 🔹 TARJETA INFERIOR DE RESUMEN CON ODÓMETRO Y SHEEN
                    val habilitarBoton = totalPiezas > 0 &&
                        (state.destino != "Selecciona Destino" && (isEmergency || state.origen != "Selecciona Origen")) &&
                        !state.isLoading

                    val piezasAnimadas by animateIntAsState(
                        targetValue = totalPiezas,
                        animationSpec = tween(260, easing = FastOutSlowInEasing),
                        label = "cargasPiezasAnim"
                    )
                    val montoAnimado by animateFloatAsState(
                        targetValue = totalMonto.toFloat(),
                        animationSpec = tween(280, easing = FastOutSlowInEasing),
                        label = "cargasMontoAnim"
                    )

                    val ctaInteraction = remember { MutableInteractionSource() }
                    val ctaPressed by ctaInteraction.collectIsPressedAsState()
                    val ctaScale by animateFloatAsState(
                        targetValue = if (ctaPressed && habilitarBoton) 0.97f else 1f,
                        animationSpec = tween(90),
                        label = "cargasCtaScale"
                    )
                    val sheenTransition = rememberInfiniteTransition(label = "cargasCtaSheen")
                    val sheenProgress by sheenTransition.animateFloat(
                        initialValue = -0.35f,
                        targetValue = 1.65f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(2600, delayMillis = 1600, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Restart
                        ),
                        label = "cargasCtaSheenProgress"
                    )

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        shape = RoundedCornerShape(26.dp),
                        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                        colors = CardDefaults.cardColors(containerColor = DelisaRed)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Brush.verticalGradient(listOf(DelisaRed, DelisaRedDark)))
                                .padding(horizontal = 18.dp, vertical = 16.dp)
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(
                                            text = "RESUMEN DE CARGA",
                                            color = Color.White.copy(alpha = 0.72f),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 0.6.sp
                                        )
                                        Text(
                                            text = if (piezasAnimadas == 1) "1 unidad" else "$piezasAnimadas unidades",
                                            color = Color.White,
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.Black
                                        )
                                    }
                                    Text(
                                        text = formatoMoneda.format(montoAnimado.toDouble()),
                                        color = Color.White,
                                        fontSize = 23.sp,
                                        fontWeight = FontWeight.Black
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                                Button(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        mostrarDialogConfirmacion = true
                                    },
                                    enabled = habilitarBoton,
                                    interactionSource = ctaInteraction,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .graphicsLayer {
                                            scaleX = ctaScale
                                            scaleY = ctaScale
                                        }
                                        .clip(RoundedCornerShape(15.dp))
                                        .drawWithContent {
                                            drawContent()
                                            if (habilitarBoton && sheenProgress in -0.2f..1.4f) {
                                                val startX = size.width * sheenProgress
                                                drawRect(
                                                    brush = Brush.linearGradient(
                                                        colors = listOf(
                                                            Color.Transparent,
                                                            DelisaRed.copy(alpha = 0.14f),
                                                            Color.Transparent
                                                        ),
                                                        start = Offset(startX - 110f, 0f),
                                                        end = Offset(startX + 110f, size.height)
                                                    )
                                                )
                                            }
                                        },
                                    shape = RoundedCornerShape(15.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color.White,
                                        contentColor = DelisaRed,
                                        disabledContainerColor = Color.White.copy(alpha = 0.28f),
                                        disabledContentColor = Color.White.copy(alpha = 0.55f)
                                    )
                                ) {
                                    Icon(
                                        imageVector = when {
                                            editOrderId != null -> Icons.Default.Save
                                            isEmergency -> Icons.Default.FlashOn
                                            else -> Icons.Default.CheckCircle
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = when {
                                            editOrderId != null -> "GUARDAR CAMBIOS"
                                            isEmergency -> "CONFIRMAR CARGA DIRECTA"
                                            else -> "ENVIAR CARGA"
                                        },
                                        fontWeight = FontWeight.Black,
                                        fontSize = 14.sp
                                    )
                                }
                            }
                        }
                    }
                }

                // 🔹 OVERLAY DE CARGA CON TARJETA FLOTANTE ANIMADA
                AnimatedVisibility(
                    visible = state.isLoading && catalogo.isNotEmpty(),
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(150)),
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.45f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Card(
                            shape = RoundedCornerShape(24.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(defaultElevation = 12.dp),
                            modifier = Modifier.padding(horizontal = 32.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                CircularProgressIndicator(color = DelisaRed, strokeWidth = 4.dp, modifier = Modifier.size(40.dp))
                                Spacer(Modifier.height(16.dp))
                                Text(
                                    text = state.loadingMessage ?: "Procesando carga...",
                                    fontWeight = FontWeight.Black,
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Por favor, espera un momento.",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }
        }

        // 🔹 MODAL DE SUGERENCIA INTELIGENTE DE CARGA (EDITABLE ANTES Y DESPUÉS DE APLICAR)
        state.sugerenciaCarga?.let { sug ->
            SugerenciaCargaSheet(
                resultado = sug,
                isRecalculando = state.isCargandoSugerencia,
                onCambiarModoYDia = { modo, fechaIso, rutaOverride, nivelCobertura ->
                    viewModel.solicitarSugerenciaCarga(
                        modo = modo,
                        fechaObjetivoIso = fechaIso,
                        rutaItinerarioOverride = rutaOverride,
                        nivelCobertura = nivelCobertura
                    )
                },
                onAplicarACantidades = { cantidadesElegidas ->
                    viewModel.aplicarSugerenciaACantidades(cantidadesElegidas)
                    val totalPzas = cantidadesElegidas.values.sum()
                    val totalSkus = cantidadesElegidas.size
                    Toast.makeText(
                        context,
                        "Sugerencia aplicada ($totalSkus productos, $totalPzas pzas). Puedes ajustar cualquier pieza antes de generar la orden.",
                        Toast.LENGTH_LONG
                    ).show()
                },
                onDismiss = { viewModel.cerrarSugerenciaCarga() }
            )
        }

    // 🔹 DIÁLOGO DE CONFIRMACIÓN CON RESUMEN DE LA TRANSFERENCIA
        if (mostrarDialogConfirmacion) {
            AlertDialog(
                onDismissRequest = { mostrarDialogConfirmacion = false },
                containerColor = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(26.dp),
                icon = {
                    Surface(
                        color = DelisaRed.copy(alpha = 0.12f),
                        shape = CircleShape,
                        modifier = Modifier.size(52.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isEmergency) Icons.Default.FlashOn else Icons.Default.LocalShipping,
                                contentDescription = null,
                                tint = DelisaRed,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                },
                title = {
                    Text(
                        text = when {
                            editOrderId != null -> "Guardar cambios"
                            isEmergency -> "Carga Directa"
                            else -> "Confirmar Carga"
                        },
                        fontWeight = FontWeight.Black,
                        color = DelisaRed,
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
                            text = "¿Confirmas transferir los productos a ${state.destino}?",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("UNIDADES", fontSize = 9.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("$totalPiezas", fontSize = 16.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurface)
                                }
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("VALOR TOTAL", fontSize = 9.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(formatoMoneda.format(totalMonto), fontSize = 16.sp, fontWeight = FontWeight.Black, color = DelisaRed)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            mostrarDialogConfirmacion = false
                            val productosConCantidad = catalogo.filter { (state.cantidades[it.id] ?: 0) > 0 }
                            if (isEmergency) {
                                viewModel.confirmarCargaDirecta(state.origen, state.destino, productosConCantidad, state.cantidades) {}
                            } else {
                                viewModel.crearOrden(state.origen, state.destino, productosConCantidad, state.cantidades) {}
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = DelisaRed)
                    ) {
                        Text("CONFIRMAR", fontWeight = FontWeight.ExtraBold, color = Color.White)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { mostrarDialogConfirmacion = false }) {
                        Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                    }
                }
            )
        }

        // 🔹 DIÁLOGO DE ÉXITO ANIMADO CON SALIDA AUTOMÁTICA
        if (state.mostrarDialogoExito) {
            var checkVisible by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { checkVisible = true }
            val checkScale by animateFloatAsState(
                targetValue = if (checkVisible) 1f else 0.4f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "cargaExitoCheckScale"
            )

            AlertDialog(
                onDismissRequest = { viewModel.dismissSuccessDialog() },
                containerColor = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(28.dp),
                title = {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Surface(
                            color = DelisaGreen.copy(alpha = 0.14f),
                            shape = CircleShape,
                            modifier = Modifier
                                .size(76.dp)
                                .graphicsLayer {
                                    scaleX = checkScale
                                    scaleY = checkScale
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = DelisaGreen,
                                    modifier = Modifier.size(54.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = "¡CARGA EXITOSA!",
                            fontWeight = FontWeight.Black,
                            fontSize = 20.sp,
                            color = DelisaGreenDark
                        )
                    }
                },
                text = {
                    Text(
                        text = if (isTabMode) {
                            "La carga se ha procesado correctamente.\nListo para el siguiente movimiento."
                        } else {
                            "La carga se ha procesado correctamente.\nSaliendo al dashboard..."
                        },
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            viewModel.dismissSuccessDialog()
                            if (isTabMode) viewModel.limpiarPantalla() else navController.popBackStack()
                        }
                    ) {
                        Text("ACEPTAR", fontWeight = FontWeight.ExtraBold, color = DelisaRed)
                    }
                }
            )

            LaunchedEffect(Unit) {
                delay(2200)
                if (state.mostrarDialogoExito) {
                    viewModel.dismissSuccessDialog()
                    if (isTabMode) viewModel.limpiarPantalla() else navController.popBackStack()
                }
            }
        }
    }
}

@Composable
fun SelectorCard(
    titulo: String,
    seleccionado: String,
    placeholder: String,
    icon: ImageVector,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    expanded: Boolean = false,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.96f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "selectorScale"
    )
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(180),
        label = "selectorChevron"
    )

    val esSinSeleccion = seleccionado.isBlank() ||
        seleccionado.equals(placeholder, ignoreCase = true) ||
        seleccionado.startsWith("Selecciona", ignoreCase = true)

    val borderColor by animateColorAsState(
        targetValue = when {
            expanded -> DelisaRed
            !esSinSeleccion && enabled -> DelisaRed.copy(alpha = 0.35f)
            else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.16f)
        },
        animationSpec = tween(180),
        label = "selectorBorder"
    )

    Card(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.72f
            }
            .clip(RoundedCornerShape(18.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = DelisaRed.copy(alpha = 0.1f)),
                enabled = enabled,
                onClick = onClick
            ),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)),
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (esSinSeleccion) MaterialTheme.colorScheme.onSurfaceVariant else DelisaRed,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = titulo,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (esSinSeleccion) "Seleccionar" else seleccionado,
                    fontSize = 12.sp,
                    fontWeight = if (esSinSeleccion) FontWeight.SemiBold else FontWeight.Black,
                    color = if (esSinSeleccion) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = if (enabled) Icons.Outlined.ArrowDropDown else Icons.Default.Lock,
                contentDescription = null,
                tint = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier
                    .size(if (enabled) 20.dp else 14.dp)
                    .graphicsLayer { rotationZ = chevronRotation }
            )
        }
    }
}

@Composable
fun ItemProductoCargaModerno(
    producto: Plantilla_Producto,
    cantidadActual: Int,
    stockDisponible: Int,
    esCompra: Boolean,
    isAudit: Boolean = false,
    stockCamioneta: Int? = null,
    pronostico: PronosticoSkuCarga? = null,
    pronosticoCargado: Boolean = false,
    pronosticoCargando: Boolean = false,
    onCantidadChange: (Int) -> Unit,
    onStockLimitReached: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val formatoMoneda = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-MX")) }

    val seleccionado = cantidadActual > 0
    val textColor = when {
        !isAudit -> MaterialTheme.colorScheme.onSurface
        cantidadActual < stockDisponible -> WarningOrange
        cantidadActual > stockDisponible -> DelisaRed
        else -> DelisaGreenDark
    }

    val borderColor by animateColorAsState(
        targetValue = if (seleccionado) DelisaRed.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.1f),
        animationSpec = tween(200),
        label = "itemCargaBorder"
    )
    val cardElevation by animateDpAsState(
        targetValue = if (seleccionado) 4.dp else 1.5.dp,
        animationSpec = tween(200),
        label = "itemCargaElev"
    )

    val addInteraction = remember { MutableInteractionSource() }
    val addPressed by addInteraction.collectIsPressedAsState()
    val addScale by animateFloatAsState(
        targetValue = if (addPressed) 0.86f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "itemAddScale"
    )

    val removeInteraction = remember { MutableInteractionSource() }
    val removePressed by removeInteraction.collectIsPressedAsState()
    val removeScale by animateFloatAsState(
        targetValue = if (removePressed) 0.86f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "itemRemoveScale"
    )

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = cardElevation),
        border = BorderStroke(if (seleccionado) 1.5.dp else 1.dp, borderColor)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .padding(12.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Miniatura + insignia de stock disponible
            Box(contentAlignment = Alignment.BottomEnd) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f), RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (producto.imagenUrl.isBlank()) {
                        Icon(
                            imageVector = Icons.Default.Inventory2,
                            contentDescription = null,
                            tint = DelisaRed.copy(alpha = 0.55f),
                            modifier = Modifier.size(28.dp)
                        )
                    } else {
                        SubcomposeAsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(producto.imagenUrl)
                                .crossfade(true)
                                .build(),
                            contentDescription = producto.nombre,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                            loading = {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = DelisaRed, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                }
                            },
                            error = {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Inventory2,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                            }
                        )
                    }
                }

                Surface(
                    color = if (stockDisponible > 0) DelisaGreen else DelisaRed,
                    shape = CircleShape,
                    modifier = Modifier
                        .size(28.dp)
                        .offset(x = 5.dp, y = 5.dp)
                        .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = if (stockDisponible > 999) "999+" else stockDisponible.toString(),
                            color = Color.White,
                            fontSize = if (stockDisponible > 99) 8.sp else 10.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(Modifier.width(14.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = producto.nombre,
                    fontWeight = FontWeight.Black,
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = formatoMoneda.format(producto.precio),
                        color = DelisaRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    AnimatedVisibility(
                        visible = seleccionado && !isAudit,
                        enter = fadeIn(tween(160)) + expandHorizontally(tween(160)),
                        exit = fadeOut(tween(120)) + shrinkHorizontally(tween(120))
                    ) {
                        Surface(
                            color = DelisaRed.copy(alpha = 0.1f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = formatoMoneda.format(producto.precio * cantidadActual),
                                color = DelisaRed,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.width(6.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AnimatedVisibility(
                    visible = cantidadActual > 0,
                    enter = fadeIn(tween(160)) + expandHorizontally(tween(180)),
                    exit = fadeOut(tween(120)) + shrinkHorizontally(tween(140))
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onCantidadChange((cantidadActual - 1).coerceAtLeast(0))
                            },
                            interactionSource = removeInteraction,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            modifier = Modifier
                                .size(34.dp)
                                .graphicsLayer {
                                    scaleX = removeScale
                                    scaleY = removeScale
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Remove, contentDescription = "Restar", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurface)
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)),
                            modifier = Modifier.width(42.dp).height(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                BasicTextField(
                                    value = if (cantidadActual == 0) "" else cantidadActual.toString(),
                                    onValueChange = { raw ->
                                        val digits = raw.filter { it.isDigit() }
                                        val n = digits.toIntOrNull() ?: 0
                                        if (esCompra || n <= stockDisponible) {
                                            onCantidadChange(n)
                                        } else {
                                            onStockLimitReached()
                                        }
                                    },
                                    singleLine = true,
                                    cursorBrush = SolidColor(DelisaRed),
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                    textStyle = TextStyle(
                                        textAlign = TextAlign.Center,
                                        fontWeight = FontWeight.Black,
                                        fontSize = 15.sp,
                                        color = textColor
                                    ),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                                )
                            }
                        }
                    }
                }

                Surface(
                    onClick = {
                        if (esCompra || cantidadActual < stockDisponible) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onCantidadChange(cantidadActual + 1)
                        } else {
                            onStockLimitReached()
                        }
                    },
                    interactionSource = addInteraction,
                    shape = CircleShape,
                    color = DelisaRed,
                    modifier = Modifier
                        .size(38.dp)
                        .graphicsLayer {
                            scaleX = addScale
                            scaleY = addScale
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Add, contentDescription = "Sumar", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }

        // Franja de referencia operativa: cuánto trae en camioneta vs cuánto debería traer según pronóstico
        if (stockCamioneta != null && !isAudit) {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.08f),
                modifier = Modifier.padding(horizontal = 12.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Izquierda: Stock actual en camioneta (y venta pendiente si el vendedor sigue en ruta)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.LocalShipping,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(13.dp)
                    )
                    val ventaHoy = pronostico?.ventaPendienteHoy ?: 0
                    val textoCamioneta = if (ventaHoy > 0) {
                        "Camioneta: $stockCamioneta (-$ventaHoy hoy)"
                    } else {
                        "Camioneta: $stockCamioneta"
                    }
                    Text(
                        text = textoCamioneta,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Derecha: Pronóstico objetivo y estado (Cubierto / Faltan X)
                when {
                    pronostico != null && pronostico.stockObjetivo > 0 -> {
                        val stockBase = (stockCamioneta - pronostico.ventaPendienteHoy).coerceAtLeast(0)
                        val stockQueda = stockBase + cantidadActual
                        val faltan = (pronostico.stockObjetivo - stockQueda).coerceAtLeast(0)
                        val cubierto = faltan == 0
                        val badgeColor = if (cubierto) DelisaGreenDark else WarningOrange

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Debe traer: ${pronostico.stockObjetivo}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = badgeColor.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = if (cubierto) "✓ Queda $stockQueda" else "Faltan $faltan",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black,
                                    color = badgeColor,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    pronosticoCargando -> {
                        Text(
                            text = "Calculando pronóstico...",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                    pronosticoCargado -> {
                        Text(
                            text = "Sin pronóstico hoy",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                        )
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun CargaFilterChip(
    titulo: String,
    seleccionado: Boolean,
    accentColor: Color = DelisaRed,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.94f else 1f, tween(90), label = "cargaChipScale")
    val bgColor by animateColorAsState(
        targetValue = if (seleccionado) accentColor else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        animationSpec = tween(180),
        label = "cargaChipBg"
    )
    val txtColor by animateColorAsState(
        targetValue = if (seleccionado) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(180),
        label = "cargaChipTxt"
    )

    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = RoundedCornerShape(50),
        color = bgColor,
        modifier = Modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
    ) {
        Text(
            text = titulo,
            color = txtColor,
            fontSize = 11.sp,
            fontWeight = if (seleccionado) FontWeight.Black else FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun CargaCategoryHeader(
    titulo: String,
    totalItems: Int,
    seleccionados: Int,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 2.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        shape = RoundedCornerShape(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = titulo.uppercase(),
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
                color = DelisaRed,
                letterSpacing = 1.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (seleccionados > 0) {
                    Surface(
                        color = DelisaGreenDark.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            text = "$seleccionados sel.",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = DelisaGreenDark,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
                Surface(
                    color = DelisaRed.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(50)
                ) {
                    Text(
                        text = "$totalItems",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = DelisaRed,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyCargasState(
    hayFiltros: Boolean,
    onLimpiarFiltros: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                color = DelisaRed.copy(alpha = 0.1f),
                shape = CircleShape,
                modifier = Modifier.size(68.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (hayFiltros) Icons.Default.SearchOff else Icons.Default.Inventory2,
                        contentDescription = null,
                        tint = DelisaRed,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
            Text(
                text = if (hayFiltros) "Sin productos encontrados" else "Catálogo vacío",
                fontWeight = FontWeight.Black,
                fontSize = 16.sp,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                text = if (hayFiltros) "Prueba buscando otro nombre o cambiando la categoría." else "Sincroniza el catálogo para gestionar cargas.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (hayFiltros) {
                OutlinedButton(
                    onClick = onLimpiarFiltros,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DelisaRed)
                ) {
                    Text("LIMPIAR FILTROS", fontWeight = FontWeight.Bold, color = DelisaRed)
                }
            }
        }
    }
}

@Composable
private fun CargasSkeleton() {
    val transition = rememberInfiniteTransition(label = "cargasSkeleton")
    val translateAnim by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1200f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "cargasShimmerX"
    )
    val shimmerColors = listOf(
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f),
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    )
    val brush = Brush.linearGradient(
        colors = shimmerColors,
        start = Offset(translateAnim - 300f, 0f),
        end = Offset(translateAnim, 200f)
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(brush)
        )
        repeat(5) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(72.dp).clip(RoundedCornerShape(16.dp)).background(brush))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.fillMaxWidth(0.75f).height(15.dp).clip(RoundedCornerShape(6.dp)).background(brush))
                        Box(Modifier.width(70.dp).height(12.dp).clip(RoundedCornerShape(6.dp)).background(brush))
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.size(38.dp).clip(CircleShape).background(brush))
                }
            }
        }
    }
}
