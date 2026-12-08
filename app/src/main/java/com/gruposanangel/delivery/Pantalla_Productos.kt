@file:OptIn(ExperimentalMaterial3Api::class)

package com.gruposanangel.delivery.ui.screens

import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import android.net.Uri
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavController
import androidx.navigation.compose.rememberNavController
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.google.firebase.firestore.FirebaseFirestore
import com.gruposanangel.delivery.ui.theme.*
import java.text.NumberFormat
import java.util.Locale

// 🔹 MODELO DE DATOS
data class ProductoFirestore(
    val id: String,
    val nombre: String,
    val marca: String,
    val categoria: String,
    val subcategoria: String,
    val descripcion: String,
    val precio: Double,
    val imagenUrl: String
)

private enum class EstadoCatalogoProductos {
    CARGANDO,
    VACIO,
    LISTA
}

@Composable
fun ListaProductosScreen(
    navController: NavController,
    previewProductos: List<ProductoFirestore>? = null
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val isPreview = LocalInspectionMode.current

    var productoAEliminar by remember { mutableStateOf<ProductoFirestore?>(null) }
    var isEliminando by remember { mutableStateOf(false) }
    var imagenAmpliada by remember { mutableStateOf<Pair<String, String>?>(null) }

    var productos by remember { mutableStateOf<List<ProductoFirestore>>(previewProductos ?: emptyList()) }
    var isLoading by remember { mutableStateOf(!isPreview) }
    val formatoMoneda = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-MX")) }

    // 🔍 ESTADO DEL BUSCADOR Y FILTRO POR CATEGORÍA
    var textoBusqueda by remember { mutableStateOf("") }
    var categoriaSeleccionada by remember { mutableStateOf<String?>(null) }

    val categoriasDisponibles = remember(productos) {
        productos
            .map { it.categoria.ifBlank { "Sin Categoría" } }
            .distinct()
            .sorted()
    }

    // Si la categoría seleccionada desaparece tras eliminar el último producto de esa categoría, volvemos a "Todos"
    LaunchedEffect(categoriasDisponibles) {
        if (categoriaSeleccionada != null && categoriaSeleccionada !in categoriasDisponibles) {
            categoriaSeleccionada = null
        }
    }

    // Filtrado inteligente: busca por nombre, marca, categoría o subcategoría + filtro de chip
    val productosFiltrados = remember(productos, textoBusqueda, categoriaSeleccionada) {
        val query = textoBusqueda.trim()
        productos.filter { prod ->
            val catNormalizada = prod.categoria.ifBlank { "Sin Categoría" }
            val coincideCategoria = categoriaSeleccionada == null || catNormalizada == categoriaSeleccionada
            val coincideTexto = query.isEmpty() ||
                prod.nombre.contains(query, ignoreCase = true) ||
                prod.marca.contains(query, ignoreCase = true) ||
                prod.categoria.contains(query, ignoreCase = true) ||
                prod.subcategoria.contains(query, ignoreCase = true)
            coincideCategoria && coincideTexto
        }
    }

    // 📦 AGRUPACIÓN POR CATEGORÍA
    val productosPorCategoria = remember(productosFiltrados) {
        productosFiltrados
            .sortedBy { it.nombre.lowercase() }
            .groupBy { it.categoria.ifBlank { "Sin Categoría" } }
            .toSortedMap()
    }

    val listState = rememberLazyListState()
    val fabExpanded by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 40
        }
    }

    // Auto-scroll suave al cambiar búsqueda o filtro
    LaunchedEffect(textoBusqueda, categoriaSeleccionada) {
        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
            listState.animateScrollToItem(0)
        }
    }

    // Cargar de Firestore en tiempo real con cierre seguro al salir de la pantalla
    DisposableEffect(Unit) {
        var registration: com.google.firebase.firestore.ListenerRegistration? = null
        if (!isPreview) {
            val db = FirebaseFirestore.getInstance()
            registration = db.collection("producto")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        isLoading = false
                        Toast.makeText(context, "Error al cargar productos", Toast.LENGTH_SHORT).show()
                        return@addSnapshotListener
                    }
                    if (snapshot != null) {
                        productos = snapshot.documents.map { doc ->
                            ProductoFirestore(
                                id = doc.id,
                                nombre = doc.getString("nombre") ?: "",
                                marca = doc.getString("marca") ?: "",
                                categoria = doc.getString("categoria") ?: "",
                                subcategoria = doc.getString("subcategoria") ?: "",
                                descripcion = doc.getString("descripcion") ?: "",
                                precio = (doc.get("precio") as? Number)?.toDouble() ?: 0.0,
                                imagenUrl = doc.getString("imagenUrl") ?: ""
                            )
                        }
                        isLoading = false
                    }
                }
        }
        onDispose {
            registration?.remove()
        }
    }

    val isDark = if (isPreview) false else ThemeConfig.isActuallyDark
    val estadoPantalla = when {
        isLoading -> EstadoCatalogoProductos.CARGANDO
        productosFiltrados.isEmpty() -> EstadoCatalogoProductos.VACIO
        else -> EstadoCatalogoProductos.LISTA
    }

    DeliveryTheme(darkTheme = isDark) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            floatingActionButton = {
                val fabInteraction = remember { MutableInteractionSource() }
                val fabPressed by fabInteraction.collectIsPressedAsState()
                val fabScale by animateFloatAsState(
                    targetValue = if (fabPressed) 0.93f else 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium
                    ),
                    label = "fabProdScale"
                )
                val sheenTransition = rememberInfiniteTransition(label = "fabProdSheen")
                val sheenProgress by sheenTransition.animateFloat(
                    initialValue = -0.35f,
                    targetValue = 1.65f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(2600, delayMillis = 1800, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Restart
                    ),
                    label = "fabProdSheenProgress"
                )

                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 📊 Botón flotante de Analítica de Productos
                    ExtendedFloatingActionButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            navController.navigate("analitica_productos")
                        },
                        expanded = fabExpanded,
                        containerColor = DelisaBlueDark,
                        contentColor = Color.White,
                        shape = RoundedCornerShape(18.dp),
                        elevation = FloatingActionButtonDefaults.elevation(
                            defaultElevation = 5.dp,
                            pressedElevation = 2.dp
                        ),
                        icon = {
                            Icon(
                                imageVector = Icons.Rounded.QueryStats,
                                contentDescription = "Analítica de productos",
                                modifier = Modifier.size(22.dp)
                            )
                        },
                        text = {
                            Text("ANALÍTICA", fontWeight = FontWeight.Black, letterSpacing = 0.5.sp)
                        }
                    )

                    ExtendedFloatingActionButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            navController.navigate("CREAR_PRODUCTO")
                        },
                        expanded = fabExpanded,
                        interactionSource = fabInteraction,
                        containerColor = DelisaRed,
                        contentColor = Color.White,
                        shape = RoundedCornerShape(18.dp),
                        elevation = FloatingActionButtonDefaults.elevation(
                            defaultElevation = 6.dp,
                            pressedElevation = 2.dp
                        ),
                        modifier = Modifier
                            .graphicsLayer {
                                scaleX = fabScale
                                scaleY = fabScale
                            }
                            .clip(RoundedCornerShape(18.dp))
                            .drawWithContent {
                                drawContent()
                                if (sheenProgress in -0.2f..1.4f) {
                                    val startX = size.width * sheenProgress
                                    drawRect(
                                        brush = Brush.linearGradient(
                                            colors = listOf(
                                                Color.Transparent,
                                                Color.White.copy(alpha = 0.2f),
                                                Color.Transparent
                                            ),
                                            start = Offset(startX - 90f, 0f),
                                            end = Offset(startX + 90f, size.height)
                                        )
                                    )
                                }
                            },
                        icon = {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Nuevo producto",
                                modifier = Modifier.size(24.dp)
                            )
                        },
                        text = {
                            Text("NUEVO", fontWeight = FontWeight.Black, letterSpacing = 0.5.sp)
                        }
                    )
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                // 🔹 ENCABEZADO + BUSCADOR + CHIPS DE CATEGORÍA
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 3.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp, bottom = 12.dp)
                    ) {
                        // Fila de título y contador animado
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    navController.popBackStack()
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Volver",
                                    tint = DelisaRed
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "CATÁLOGO DE PRODUCTOS",
                                    fontWeight = FontWeight.Black,
                                    fontSize = 16.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Toca un producto para editarlo",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (!isLoading) {
                                val hayFiltroActivo = textoBusqueda.isNotBlank() || categoriaSeleccionada != null
                                val badgeTexto = if (hayFiltroActivo) {
                                    "${productosFiltrados.size} de ${productos.size}"
                                } else {
                                    "${productos.size}"
                                }
                                Surface(
                                    color = DelisaRed.copy(alpha = 0.1f),
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.padding(end = 8.dp)
                                ) {
                                    AnimatedContent(
                                        targetState = badgeTexto,
                                        transitionSpec = {
                                            (fadeIn(tween(180)) + slideInVertically { -it / 3 })
                                                .togetherWith(fadeOut(tween(120)))
                                        },
                                        label = "prodCountBadge"
                                    ) { texto ->
                                        Text(
                                            text = texto,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Black,
                                            color = DelisaRed
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(8.dp))

                        // Barra de búsqueda con borde animado al enfocar
                        val searchInteraction = remember { MutableInteractionSource() }
                        val isSearchFocused by searchInteraction.collectIsFocusedAsState()
                        val searchBorderColor by animateColorAsState(
                            targetValue = if (isSearchFocused) DelisaRed.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
                            animationSpec = tween(200),
                            label = "searchBorderColor"
                        )
                        val searchIconColor by animateColorAsState(
                            targetValue = if (isSearchFocused) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                            animationSpec = tween(200),
                            label = "searchIconColor"
                        )

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            border = BorderStroke(1.2.dp, searchBorderColor)
                        ) {
                            TextField(
                                value = textoBusqueda,
                                onValueChange = { textoBusqueda = it },
                                interactionSource = searchInteraction,
                                placeholder = {
                                    Text(
                                        "Buscar producto, marca o categoría...",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Search,
                                        contentDescription = null,
                                        tint = searchIconColor,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                trailingIcon = {
                                    AnimatedVisibility(
                                        visible = textoBusqueda.isNotEmpty(),
                                        enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.7f, animationSpec = tween(150)),
                                        exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.7f, animationSpec = tween(120))
                                    ) {
                                        IconButton(
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                textoBusqueda = ""
                                            }
                                        ) {
                                            Icon(
                                                Icons.Default.Clear,
                                                contentDescription = "Limpiar búsqueda",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                textStyle = TextStyle(fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface),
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

                        // Chips de filtro rápido por categoría
                        AnimatedVisibility(
                            visible = !isLoading && categoriasDisponibles.size > 1,
                            enter = fadeIn(tween(240)) + expandVertically(tween(240)),
                            exit = fadeOut(tween(150)) + shrinkVertically(tween(150))
                        ) {
                            LazyRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp),
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                item(key = "chip_todos") {
                                    CategoriaFilterChip(
                                        titulo = "Todos",
                                        seleccionado = categoriaSeleccionada == null,
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            categoriaSeleccionada = null
                                        }
                                    )
                                }
                                items(categoriasDisponibles, key = { "chip_$it" }) { cat ->
                                    CategoriaFilterChip(
                                        titulo = cat,
                                        seleccionado = categoriaSeleccionada == cat,
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            categoriaSeleccionada = if (categoriaSeleccionada == cat) null else cat
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // 🔹 CONTENIDO PRINCIPAL CON CROSSFADE
                Crossfade(
                    targetState = estadoPantalla,
                    animationSpec = tween(240),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    label = "productosContentCrossfade"
                ) { estado ->
                    when (estado) {
                        EstadoCatalogoProductos.CARGANDO -> {
                            ProductosSkeleton()
                        }

                        EstadoCatalogoProductos.VACIO -> {
                            val hayFiltros = textoBusqueda.isNotBlank() || categoriaSeleccionada != null
                            EmptyProductosState(
                                hayFiltros = hayFiltros,
                                onLimpiarFiltros = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    textoBusqueda = ""
                                    categoriaSeleccionada = null
                                }
                            )
                        }

                        EstadoCatalogoProductos.LISTA -> {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 156.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                var globalIdx = 0
                                productosPorCategoria.forEach { (categoria, lista) ->
                                    item(key = "header_$categoria") {
                                        ProductoCategoryHeader(
                                            titulo = categoria,
                                            cantidad = lista.size,
                                            modifier = Modifier.animateItem()
                                        )
                                    }

                                    val offsetCategoria = globalIdx
                                    itemsIndexed(
                                        items = lista,
                                        key = { _, prod -> prod.id }
                                    ) { localIdx, producto ->
                                        val cascadeIndex = (offsetCategoria + localIdx).coerceAtMost(8)
                                        ProductoCatalogCard(
                                            producto = producto,
                                            formatoMoneda = formatoMoneda,
                                            cascadeIndex = cascadeIndex,
                                            modifier = Modifier.animateItem(),
                                            onEditar = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                navController.navigate("EDITAR_PRODUCTOS/${producto.id}")
                                            },
                                            onAnalitica = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                navController.navigate(
                                                    "historial_producto/${Uri.encode(producto.id)}?nombre=${Uri.encode(producto.nombre)}"
                                                )
                                            },
                                            onEliminar = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                productoAEliminar = producto
                                            },
                                            onVerImagen = {
                                                if (producto.imagenUrl.isNotBlank()) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    imagenAmpliada = producto.imagenUrl to producto.nombre
                                                }
                                            }
                                        )
                                    }
                                    globalIdx += lista.size
                                }
                            }
                        }
                    }
                }
            }

            // 🔹 DIÁLOGO DE CONFIRMACIÓN DE ELIMINACIÓN CON ESTADO DE CARGA
            productoAEliminar?.let { prod ->
                val confirmInteraction = remember { MutableInteractionSource() }
                val confirmPressed by confirmInteraction.collectIsPressedAsState()
                val confirmScale by animateFloatAsState(
                    targetValue = if (confirmPressed && !isEliminando) 0.96f else 1f,
                    animationSpec = tween(85),
                    label = "eliminarProdScale"
                )

                AlertDialog(
                    onDismissRequest = { if (!isEliminando) productoAEliminar = null },
                    containerColor = MaterialTheme.colorScheme.surface,
                    icon = {
                        Surface(
                            color = DelisaRed.copy(alpha = 0.12f),
                            shape = CircleShape,
                            modifier = Modifier.size(52.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.DeleteForever,
                                    contentDescription = null,
                                    tint = DelisaRed,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                    },
                    title = {
                        Text(
                            text = "Eliminar producto",
                            fontWeight = FontWeight.Black,
                            color = DelisaRed,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    },
                    text = {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "¿Estás seguro de eliminar \"${prod.nombre}\"?",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Esta acción lo quitará del catálogo maestro de forma permanente.",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                if (isEliminando) return@Button
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (isPreview) {
                                    productoAEliminar = null
                                    return@Button
                                }
                                isEliminando = true
                                FirebaseFirestore.getInstance()
                                    .collection("producto")
                                    .document(prod.id)
                                    .delete()
                                    .addOnSuccessListener {
                                        isEliminando = false
                                        productoAEliminar = null
                                        Toast.makeText(context, "Producto eliminado con éxito", Toast.LENGTH_SHORT).show()
                                    }
                                    .addOnFailureListener { e ->
                                        isEliminando = false
                                        Toast.makeText(
                                            context,
                                            "No se pudo eliminar: ${e.message ?: "Error de red"}",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                            },
                            enabled = !isEliminando,
                            interactionSource = confirmInteraction,
                            modifier = Modifier.graphicsLayer {
                                scaleX = confirmScale
                                scaleY = confirmScale
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DelisaRed,
                                disabledContainerColor = DelisaRed.copy(alpha = 0.8f),
                                contentColor = Color.White,
                                disabledContentColor = Color.White
                            )
                        ) {
                            AnimatedContent(
                                targetState = isEliminando,
                                transitionSpec = {
                                    (fadeIn(tween(150)) + scaleIn(initialScale = 0.85f, animationSpec = tween(150)))
                                        .togetherWith(fadeOut(tween(100)))
                                },
                                label = "eliminarBtnContent"
                            ) { eliminando ->
                                if (eliminando) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        CircularProgressIndicator(
                                            color = Color.White,
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.2.dp
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text("ELIMINANDO...", fontWeight = FontWeight.Black, color = Color.White)
                                    }
                                } else {
                                    Text("ELIMINAR", fontWeight = FontWeight.Bold, color = Color.White)
                                }
                            }
                        }
                    },
                    dismissButton = {
                        TextButton(
                            enabled = !isEliminando,
                            onClick = { productoAEliminar = null }
                        ) {
                            Text(
                                "CANCELAR",
                                color = if (isEliminando) {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                )
            }

            // 🔹 VISOR DE IMAGEN AMPLIADA CON ZOOM
            imagenAmpliada?.let { (url, nombre) ->
                Dialog(
                    onDismissRequest = { imagenAmpliada = null },
                    properties = DialogProperties(usePlatformDefaultWidth = false)
                ) {
                    var scale by remember { mutableFloatStateOf(1f) }
                    var offset by remember { mutableStateOf(Offset.Zero) }
                    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
                        scale = (scale * zoomChange).coerceIn(1f, 4f)
                        offset = if (scale > 1f) offset + panChange else Offset.Zero
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.94f))
                            .clickable { imagenAmpliada = null }
                    ) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(url)
                                .crossfade(true)
                                .build(),
                            contentDescription = nombre,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(20.dp)
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                    translationX = offset.x
                                    translationY = offset.y
                                }
                                .transformable(state = transformState)
                        )
                        Surface(
                            color = Color.Black.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 28.dp, start = 20.dp, end = 20.dp)
                        ) {
                            Text(
                                text = nombre,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        }
                        IconButton(
                            onClick = { imagenAmpliada = null },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(16.dp)
                                .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Cerrar", tint = Color.White)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoriaFilterChip(
    titulo: String,
    seleccionado: Boolean,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = tween(90),
        label = "chipCatScale"
    )
    val bgColor by animateColorAsState(
        targetValue = if (seleccionado) DelisaRed else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        animationSpec = tween(180),
        label = "chipCatBg"
    )
    val txtColor by animateColorAsState(
        targetValue = if (seleccionado) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(180),
        label = "chipCatTxt"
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
            fontSize = 12.sp,
            fontWeight = if (seleccionado) FontWeight.Black else FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun ProductoCategoryHeader(
    titulo: String,
    cantidad: Int,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 2.dp),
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
            Surface(
                color = DelisaRed.copy(alpha = 0.12f),
                shape = RoundedCornerShape(50)
            ) {
                Text(
                    text = if (cantidad == 1) "1 artículo" else "$cantidad artículos",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = DelisaRed,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun ProductoCatalogCard(
    producto: ProductoFirestore,
    formatoMoneda: NumberFormat,
    cascadeIndex: Int,
    modifier: Modifier = Modifier,
    onEditar: () -> Unit,
    onAnalitica: () -> Unit,
    onEliminar: () -> Unit,
    onVerImagen: () -> Unit
) {
    val context = LocalContext.current
    var visible by remember(producto.id) { mutableStateOf(false) }
    LaunchedEffect(producto.id) { visible = true }

    val entryAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(220, delayMillis = cascadeIndex * 24, easing = FastOutSlowInEasing),
        label = "prodCardAlpha"
    )
    val entryTransY by animateFloatAsState(
        targetValue = if (visible) 0f else 18f,
        animationSpec = tween(220, delayMillis = cascadeIndex * 24, easing = FastOutSlowInEasing),
        label = "prodCardTransY"
    )

    val cardInteraction = remember { MutableInteractionSource() }
    val cardPressed by cardInteraction.collectIsPressedAsState()
    val cardScale by animateFloatAsState(
        targetValue = if (cardPressed) 0.975f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "prodCardScale"
    )

    val metaTexto = remember(producto.marca, producto.subcategoria, producto.categoria) {
        val partes = listOf(producto.marca.trim(), producto.subcategoria.trim()).filter { it.isNotEmpty() }
        if (partes.isNotEmpty()) partes.joinToString(" • ")
        else producto.categoria.ifBlank { "Sin categoría" }
    }

    Card(
        onClick = onEditar,
        interactionSource = cardInteraction,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp, pressedElevation = 1.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f)),
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = entryAlpha
                translationY = entryTransY
                scaleX = cardScale
                scaleY = cardScale
            }
    ) {
        Row(
            modifier = Modifier
                .padding(12.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Miniatura del producto con soporte de vista ampliada
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                    .then(
                        if (producto.imagenUrl.isNotBlank()) Modifier.clickable { onVerImagen() }
                        else Modifier
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (producto.imagenUrl.isBlank()) {
                    Icon(
                        imageVector = Icons.Default.Inventory2,
                        contentDescription = null,
                        tint = DelisaRed.copy(alpha = 0.55f),
                        modifier = Modifier.size(30.dp)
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
                                CircularProgressIndicator(
                                    color = DelisaRed,
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp
                                )
                            }
                        },
                        error = {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Inventory2,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = producto.nombre.ifBlank { "Sin nombre" },
                    fontWeight = FontWeight.Black,
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = metaTexto,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = DelisaRed.copy(alpha = 0.09f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = formatoMoneda.format(producto.precio),
                            fontWeight = FontWeight.Black,
                            fontSize = 14.sp,
                            color = DelisaRed,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    val analiticaTint = if (ThemeConfig.isActuallyDark) Color(0xFF60A5FA) else DelisaBlueDark
                    Surface(
                        onClick = onAnalitica,
                        color = DelisaBlueDark.copy(alpha = if (ThemeConfig.isActuallyDark) 0.24f else 0.12f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BarChart,
                                contentDescription = "Ver analítica",
                                tint = analiticaTint,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Analítica",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 11.sp,
                                color = analiticaTint
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ActionIconPill(
                    icon = Icons.Outlined.Edit,
                    contentDescription = "Editar",
                    tint = DelisaBlue,
                    onClick = onEditar
                )
                ActionIconPill(
                    icon = Icons.Outlined.Delete,
                    contentDescription = "Eliminar",
                    tint = DelisaRed,
                    onClick = onEliminar
                )
            }
        }
    }
}

@Composable
private fun ActionIconPill(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.86f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "actionPillScale"
    )

    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = CircleShape,
        color = tint.copy(alpha = 0.11f),
        modifier = Modifier
            .size(36.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun EmptyProductosState(
    hayFiltros: Boolean,
    onLimpiarFiltros: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "emptyProdPulse")
    val iconScale by infiniteTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "emptyProdIconScale"
    )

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
                modifier = Modifier
                    .size(76.dp)
                    .graphicsLayer {
                        scaleX = iconScale
                        scaleY = iconScale
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (hayFiltros) Icons.Default.SearchOff else Icons.Default.Inventory2,
                        contentDescription = null,
                        tint = DelisaRed,
                        modifier = Modifier.size(36.dp)
                    )
                }
            }
            Text(
                text = if (hayFiltros) "Sin coincidencias" else "No hay productos registrados",
                fontWeight = FontWeight.Black,
                fontSize = 17.sp,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                text = if (hayFiltros) {
                    "Intenta con otro nombre, marca o categoría."
                } else {
                    "Presiona el botón NUEVO para agregar tu primer producto al catálogo."
                },
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (hayFiltros) {
                Spacer(Modifier.height(4.dp))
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
private fun ProductosSkeleton() {
    val transition = rememberInfiniteTransition(label = "productosSkeleton")
    val translateAnim by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1200f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "productosShimmerX"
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
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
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
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                Row(
                    modifier = Modifier
                        .padding(12.dp)
                        .fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(brush)
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.75f)
                                .height(16.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(brush)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.5f)
                                .height(12.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(brush)
                        )
                        Box(
                            modifier = Modifier
                                .width(72.dp)
                                .height(22.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(brush)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(36.dp).clip(CircleShape).background(brush))
                        Box(Modifier.size(36.dp).clip(CircleShape).background(brush))
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun ListaProductosPreview() {
    val productosFalsos = listOf(
        ProductoFirestore("1", "Papas Adobadas", "Delisa", "Botanas", "Frituras", "Botana", 13.0, ""),
        ProductoFirestore("2", "Salchicha Viena", "El Cazador", "Carnes frías", "Embutidos", "Salchicha", 45.5, "")
    )
    DeliveryTheme {
        ListaProductosScreen(
            navController = rememberNavController(),
            previewProductos = productosFalsos
        )
    }
}
