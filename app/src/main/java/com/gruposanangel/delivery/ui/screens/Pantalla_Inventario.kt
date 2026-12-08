@file:OptIn(ExperimentalMaterial3Api::class)

package com.gruposanangel.delivery.ui.screens

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.filled.*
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
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.compose.rememberNavController
import coil.compose.AsyncImage
import com.gruposanangel.delivery.R
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.data.AppDatabase
import com.gruposanangel.delivery.data.FirebaseDataSource
import com.gruposanangel.delivery.data.RepositoryInventario
import com.gruposanangel.delivery.data.PerfilVenta
import com.gruposanangel.delivery.model.Plantilla_Producto
import com.gruposanangel.delivery.ui.theme.DeliveryTheme
import com.gruposanangel.delivery.ui.theme.DelisaRed
import java.text.NumberFormat
import java.util.*

@Composable
fun PantallaInventario(
    navController: NavController,
    inventarioRepo: RepositoryInventario,
    isAdminOverride: Boolean? = null
) {
    val context = LocalContext.current
    val db = AppDatabase.getDatabase(context)
    val firebaseDataSource = FirebaseDataSource()
    val repoUsuario = RepositoryUsuario(firebaseDataSource, db.usuarioDao())

    val viewModel: InventarioViewModel = viewModel(
        factory = InventarioViewModelFactory(inventarioRepo, repoUsuario)
    )

    // 🔥 APLICAR SOBREESCRITURA DE ADMIN SI VIENE DESDE PANTALLA PRINCIPAL
    LaunchedEffect(isAdminOverride) {
        if (isAdminOverride != null) {
            viewModel.sobreescribirAdmin(isAdminOverride)
        }
    }

    val uiState by viewModel.uiState.collectAsState()

    PantallaInventarioContent(
        navController = navController,
        uiState = uiState,
        onNotificacionClick = { navController.navigate("NOTIFICACIONES") },
        onAlmacenSelect = { viewModel.seleccionarAlmacen(it) },
        onVistaGlobalClick = { viewModel.activarVistaGlobal() },
        onPerfilSelect = { viewModel.seleccionarPerfil(it) }
    )
}

@Composable
fun PantallaInventarioContent(
    navController: NavController,
    uiState: InventarioUiState,
    onNotificacionClick: () -> Unit,
    onAlmacenSelect: (String) -> Unit = {},
    onVistaGlobalClick: () -> Unit = {},
    onPerfilSelect: (PerfilVenta) -> Unit = {}
) {
    var verDanado by remember { mutableStateOf(false) }
    val productosAMostrar = if (verDanado) uiState.productosDanados else uiState.productos
    
    // 🔥 OPTIMIZACIÓN: Los totales ya vienen calculados del ViewModel para mayor fluidez
    val totalProductos = if (verDanado) productosAMostrar.sumOf { it.cantidad } else uiState.totalPiezas
    val valorTotal = if (verDanado) productosAMostrar.sumOf { it.cantidad * it.precio } else uiState.valorTotal

    val listState = rememberLazyListState()

    // 🔥 AUTO-SCROLL AL CAMBIAR DE OPCIÓN
    LaunchedEffect(uiState.perfilSeleccionado, verDanado, uiState.almacenSeleccionado) {
        if (productosAMostrar.isNotEmpty()) {
            listState.animateScrollToItem(0)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            // 🔹 CABECERA ADMINISTRATIVA (Solo si es Admin)
            if (uiState.isAdmin) {
                AdminInventoryHeader(
                    almacenes = uiState.listaAlmacenes,
                    seleccionado = uiState.almacenSeleccionado,
                    esVistaGlobal = uiState.esVistaGlobal,
                    onSelect = onAlmacenSelect,
                    onGlobal = onVistaGlobalClick
                )
                Spacer(modifier = Modifier.height(4.dp))
            }

            ResumenInventario(
                totalProductos = totalProductos,
                valorTotal = valorTotal,
                notificacionesCount = uiState.notificaciones.size,
                onNotificacionClick = onNotificacionClick,
                titulo = if (verDanado) "DEVOLUCIONES/DAÑADOS" else (uiState.almacenSeleccionado ?: "MI INVENTARIO")
            )

            // 🔹 BOTÓN DE ARQUEO / LIQUIDACIÓN (Solo para Admins viendo a un Vendedor, oculto para Supervisor)
            val esSupervisor = uiState.puestoTrabajo?.contains("SUPERVISOR", ignoreCase = true) == true
            if (uiState.isAdmin && !esSupervisor && uiState.almacenSeleccionado?.startsWith("Vendedor") == true && !uiState.esVistaGlobal) {
                Spacer(modifier = Modifier.height(4.dp))
                Button(
                    onClick = {
                        val origen = uiState.almacenSeleccionado
                        // 🔥 MODIFICACIÓN: Siempre liquidar a Almacén Huasteca (Central)
                        val destino = "Almacen Huasteca"
                        navController.navigate("LIQUIDACION_DIRECTA?origen=$origen&destino=$destino")
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface), // Adaptativo
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Analytics, null, tint = MaterialTheme.colorScheme.surface)
                    Spacer(Modifier.width(8.dp))
                    Text("REALIZAR ARQUEO / LIQUIDACIÓN", fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, color = MaterialTheme.colorScheme.surface)
                }
            }

            // 🔹 SELECTOR DE PERFIL
            // Si el vendedor tiene 1 sola línea asignada (sin stock de otra línea), se muestra únicamente esa línea (sin TODO).
            // Si tiene stock residual de otra línea ya retirada, se muestra [TODO | <líneas> | OTRAS].
            val tieneLineaEspecifica = uiState.perfilesDisponibles.any { it.id != InventarioViewModel.PERFIL_ALL_ID }
            val mostrarSelectores = !uiState.esVistaGlobal && (
                uiState.perfilesDisponibles.size > 1 ||
                tieneLineaEspecifica ||
                (uiState.isAdmin && uiState.almacenSeleccionado != null)
            )
            
            if (mostrarSelectores) {
                PerfilVentaSelector(
                    perfiles = uiState.perfilesDisponibles,
                    seleccionado = uiState.perfilSeleccionado,
                    onSeleccionar = onPerfilSelect,
                    siempreMostrar = true
                )
            }

            // 🔹 BOTÓN DE AJUSTE DE ALMACÉN (Solo para CEO/Gerente en un Almacén)
            val puestoAdmin = uiState.puestoTrabajo?.trim() ?: ""
            val esDirectivo = puestoAdmin == "CEO" || puestoAdmin == "Gerente General"
            if (esDirectivo && uiState.almacenSeleccionado?.startsWith("Almacen") == true && !uiState.esVistaGlobal) {
                Spacer(modifier = Modifier.height(4.dp))
                Button(
                    onClick = {
                        val almacen = uiState.almacenSeleccionado
                        navController.navigate("LIQUIDACION_DIRECTA?origen=$almacen&destino=$almacen")
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface), // Adaptativo
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Analytics, null, tint = MaterialTheme.colorScheme.surface)
                    Spacer(Modifier.width(8.dp))
                    Text("REALIZAR AJUSTE DE ALMACÉN", fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, color = MaterialTheme.colorScheme.surface)
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // 🔹 SELECTOR DE TIPO (Bueno vs Dañado)
            if (!uiState.esVistaGlobal) {
                val labelInventario = if (uiState.almacenSeleccionado == "Almacen Huasteca") "EN ALMACÉN" else "EN CAMIONETA"
                TabSelectorInventario(
                    seleccionado = verDanado,
                    label = labelInventario,
                    onToggle = { verDanado = it }
                )
                Spacer(modifier = Modifier.height(4.dp))
            }

            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                if (uiState.isLoading && uiState.productos.isEmpty()) {
                    InventarioSkeleton()
                } else if (uiState.rutaAsignada == null && !uiState.isAdmin) {
                    Text("Usuario sin ruta asignada", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                } else if (productosAMostrar.isEmpty()) {
                    val msg = if (verDanado) "Sin devoluciones registradas" else "Sin stock disponible"
                    Text(msg, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                } else {
                    // 🔥 OPTIMIZACIÓN: Agrupamiento eficiente por categorías
                    val productosPorCategoria = remember(productosAMostrar) {
                        productosAMostrar.groupBy { it.categoria }
                    }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(), 
                        contentPadding = PaddingValues(bottom = 20.dp)
                    ) {
                        productosPorCategoria.forEach { (categoria, productos) ->
                            item(key = "header_${categoria}_${if (verDanado) "bad" else "good"}") {
                                CategoryHeader(categoria)
                            }
                            itemsIndexed(productos, key = { _, prod -> prod.id + (if (verDanado) "_bad" else "_good") }) { index, producto ->
                                // 🌊 Cascada rápida escalonada
                                var itemVisible by remember(producto.id, verDanado, uiState.almacenSeleccionado, uiState.perfilSeleccionado) { mutableStateOf(false) }
                                LaunchedEffect(producto.id, verDanado, uiState.almacenSeleccionado, uiState.perfilSeleccionado) {
                                    itemVisible = true
                                }
                                val itemAlpha by animateFloatAsState(
                                    targetValue = if (itemVisible) 1f else 0f,
                                    animationSpec = tween(durationMillis = 200, delayMillis = (index.coerceAtMost(6)) * 20, easing = FastOutSlowInEasing),
                                    label = "prodAlpha_$index"
                                )
                                val itemTranslationY by animateFloatAsState(
                                    targetValue = if (itemVisible) 0f else 15f,
                                    animationSpec = tween(durationMillis = 200, delayMillis = (index.coerceAtMost(6)) * 20, easing = FastOutSlowInEasing),
                                    label = "prodTransY_$index"
                                )

                                ItemProductoInventario(
                                    producto = producto, 
                                    esDanado = verDanado,
                                    modifier = Modifier.graphicsLayer {
                                        alpha = itemAlpha
                                        translationY = itemTranslationY
                                    }
                                )
                                Spacer(Modifier.height(10.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AdminInventoryHeader(
    almacenes: List<String>,
    seleccionado: String?,
    esVistaGlobal: Boolean,
    onSelect: (String) -> Unit,
    onGlobal: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    
    // 🎛️ Touch-pop elástico reactivo
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 1.02f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "headerScale"
    )
    val elevationAnim by animateDpAsState(
        targetValue = if (isPressed) 6.dp else 3.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        label = "headerElevation"
    )

    val globalInteraction = remember { MutableInteractionSource() }
    val isGlobalPressed by globalInteraction.collectIsPressedAsState()
    val globalScale by animateFloatAsState(
        targetValue = if (isGlobalPressed) 0.90f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "globalScale"
    )
    
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Selector de Almacén Premium
        Card(
            modifier = Modifier
                .weight(1f)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .shadow(elevationAnim, RoundedCornerShape(16.dp))
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(color = com.gruposanangel.delivery.ui.theme.DelisaRed.copy(alpha = 0.1f)),
                    onClick = { expanded = true }
                ),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = if (expanded) BorderStroke(1.5.dp, com.gruposanangel.delivery.ui.theme.DelisaRed) else null
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Store, 
                        null, 
                        tint = if (expanded) com.gruposanangel.delivery.ui.theme.DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            "FILTRAR POR UNIDAD", 
                            fontSize = 8.sp, 
                            fontWeight = FontWeight.Bold, 
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            letterSpacing = 0.5.sp
                        )
                        Text(
                            text = seleccionado ?: "Seleccionar...", 
                            fontSize = 14.sp, 
                            fontWeight = FontWeight.ExtraBold, 
                            color = if (esVistaGlobal) MaterialTheme.colorScheme.onSurface else com.gruposanangel.delivery.ui.theme.DelisaRed, 
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Icon(
                    if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, 
                    null, 
                    tint = com.gruposanangel.delivery.ui.theme.DelisaRed,
                    modifier = Modifier.size(20.dp)
                )
            }
            
            MaterialTheme(
                colorScheme = MaterialTheme.colorScheme.copy(surface = MaterialTheme.colorScheme.surface),
                shapes = MaterialTheme.shapes.copy(extraSmall = RoundedCornerShape(16.dp))
            ) {
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    modifier = Modifier
                        .fillMaxWidth(0.7f)
                        .background(MaterialTheme.colorScheme.surface)
                ) {
                    almacenes.forEach { alm ->
                        val isSel = alm == seleccionado && !esVistaGlobal
                        DropdownMenuItem(
                            text = { 
                                Text(
                                    alm, 
                                    fontWeight = if (isSel) FontWeight.ExtraBold else FontWeight.Medium,
                                    color = if (isSel) com.gruposanangel.delivery.ui.theme.DelisaRed else MaterialTheme.colorScheme.onSurface
                                ) 
                            },
                            leadingIcon = {
                                Icon(
                                    if (alm.startsWith("Vendedor")) Icons.Default.LocalShipping else Icons.Default.Warehouse,
                                    null,
                                    tint = if (isSel) com.gruposanangel.delivery.ui.theme.DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = { 
                                onSelect(alm)
                                expanded = false 
                            },
                            modifier = Modifier.background(if (isSel) com.gruposanangel.delivery.ui.theme.DelisaRed.copy(alpha = 0.05f) else Color.Transparent)
                        )
                    }
                }
            }
        }

        // Botón Vista Global Premium con micro-bounce
        Surface(
            onClick = onGlobal,
            modifier = Modifier
                .size(52.dp)
                .graphicsLayer {
                    scaleX = globalScale
                    scaleY = globalScale
                }
                .shadow(if (isGlobalPressed) 2.dp else 4.dp, RoundedCornerShape(16.dp)),
            shape = RoundedCornerShape(16.dp),
            interactionSource = globalInteraction,
            color = if (esVistaGlobal) com.gruposanangel.delivery.ui.theme.DelisaRed else MaterialTheme.colorScheme.surface,
            border = if (!esVistaGlobal) BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)) else null
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Default.Public, 
                    contentDescription = "Global", 
                    tint = if (esVistaGlobal) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

@Composable
fun TabSelectorInventario(seleccionado: Boolean, label: String, onToggle: (Boolean) -> Unit) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .padding(4.dp)
    ) {
        val tabWidth = this.maxWidth / 2

        // 🚀 Desplazamiento físico continuo del pill activo
        val pillOffset by animateDpAsState(
            targetValue = if (!seleccionado) 0.dp else tabWidth,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessMedium
            ),
            label = "tabPillOffset"
        )

        val leftTextColor by animateColorAsState(
            targetValue = if (!seleccionado) com.gruposanangel.delivery.ui.theme.DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant,
            animationSpec = tween(150),
            label = "leftTextColor"
        )
        val rightTextColor by animateColorAsState(
            targetValue = if (seleccionado) com.gruposanangel.delivery.ui.theme.DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant,
            animationSpec = tween(150),
            label = "rightTextColor"
        )

        // Pill indicador sólido que se desliza limpiamente sin transparencias
        Box(
            modifier = Modifier
                .offset(x = pillOffset)
                .width(tabWidth)
                .fillMaxHeight()
                .shadow(2.dp, RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
        )

        Row(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = com.gruposanangel.delivery.ui.theme.DelisaRed.copy(alpha = 0.1f)),
                        onClick = { onToggle(false) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontWeight = if (!seleccionado) FontWeight.ExtraBold else FontWeight.Bold,
                    color = leftTextColor
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = com.gruposanangel.delivery.ui.theme.DelisaRed.copy(alpha = 0.1f)),
                        onClick = { onToggle(true) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "DEVOLUCIONES",
                    fontSize = 12.sp,
                    fontWeight = if (seleccionado) FontWeight.ExtraBold else FontWeight.Bold,
                    color = rightTextColor
                )
            }
        }
    }
}

@Composable
fun ResumenInventario(
    totalProductos: Int, 
    valorTotal: Double, 
    notificacionesCount: Int, 
    onNotificacionClick: () -> Unit,
    titulo: String = "MI INVENTARIO"
) {
    val nf = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-MX"))

    // ✨ Destello de brillo continuo transversal (Sheen Shimmer)
    val sheenTransition = rememberInfiniteTransition(label = "inventarioSheenTransition")
    val sheenOffset by sheenTransition.animateFloat(
        initialValue = -0.6f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(3200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "inventarioSheenOffset"
    )

    Card(
        shape = RoundedCornerShape(24.dp), 
        colors = CardDefaults.cardColors(containerColor = com.gruposanangel.delivery.ui.theme.DelisaRed), 
        modifier = Modifier.fillMaxWidth().shadow(4.dp, RoundedCornerShape(24.dp))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            com.gruposanangel.delivery.ui.theme.DelisaRed, 
                            com.gruposanangel.delivery.ui.theme.DelisaRedDark
                        )
                    )
                )
                .drawBehind {
                    val sheenBrush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = 0.10f),
                            Color.White.copy(alpha = 0.22f),
                            Color.White.copy(alpha = 0.10f),
                            Color.Transparent
                        ),
                        startX = size.width * (sheenOffset - 0.35f),
                        endX = size.width * (sheenOffset + 0.35f)
                    )
                    drawRect(brush = sheenBrush)
                }
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Column {
                Text(titulo.uppercase(), color = Color.White.copy(0.8f), fontSize = 10.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.height(4.dp))
                
                Row(
                    modifier = Modifier.fillMaxWidth(), 
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 1. TOTAL PIEZAS (Izquierda - Con Odómetro Numérico)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("TOTAL PIEZAS", color = Color.White.copy(alpha = 0.7f), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        AnimatedContent(
                            targetState = totalProductos,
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
                            label = "odometerTotalPiezas"
                        ) { piezas ->
                            Text("$piezas", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black)
                        }
                    }

                    // 2. BOTÓN NOTIFICACIONES (Centro Absoluto con Micro-bounce & Pulso)
                    val notifInteractionSource = remember { MutableInteractionSource() }
                    val isNotifPressed by notifInteractionSource.collectIsPressedAsState()
                    val notifScale by animateFloatAsState(
                        targetValue = if (isNotifPressed) 0.88f else 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium
                        ),
                        label = "notifScaleAnim"
                    )

                    val badgeTransition = rememberInfiniteTransition(label = "badgePulse")
                    val badgeScale by if (notificacionesCount > 0) {
                        badgeTransition.animateFloat(
                            initialValue = 1f,
                            targetValue = 1.15f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(1200, easing = FastOutSlowInEasing),
                                repeatMode = RepeatMode.Reverse
                            ),
                            label = "badgeScaleAnim"
                        )
                    } else {
                        remember { mutableFloatStateOf(1f) }
                    }

                    Box(
                        modifier = Modifier
                            .wrapContentWidth()
                            .graphicsLayer {
                                scaleX = notifScale
                                scaleY = notifScale
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        FloatingActionButton(
                            onClick = onNotificacionClick, 
                            containerColor = Color.White, 
                            contentColor = com.gruposanangel.delivery.ui.theme.DelisaRed, 
                            shape = CircleShape, 
                            modifier = Modifier.size(46.dp),
                            elevation = FloatingActionButtonDefaults.elevation(4.dp),
                            interactionSource = notifInteractionSource
                        ) {
                            Icon(Icons.Default.Notifications, null, modifier = Modifier.size(24.dp))
                        }
                        if (notificacionesCount > 0) {
                            Surface(
                                color = com.gruposanangel.delivery.ui.theme.DelisaBlue,
                                shape = CircleShape,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 4.dp, y = (-4).dp)
                                    .size(22.dp)
                                    .graphicsLayer {
                                        scaleX = badgeScale
                                        scaleY = badgeScale
                                    },
                                border = BorderStroke(2.dp, Color.White)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = if (notificacionesCount > 99) "99+" else notificacionesCount.toString(), 
                                        color = Color.White, 
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Black
                                    )
                                }
                            }
                        }
                    }

                    // 3. VALOR TOTAL (Derecha - Con Odómetro Numérico)
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.End
                    ) {
                        Text("VALOR TOTAL", color = Color.White.copy(alpha = 0.7f), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        AnimatedContent(
                            targetState = valorTotal,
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
                            label = "odometerValorTotal"
                        ) { valor ->
                            Text(
                                text = nf.format(valor), 
                                color = Color.White, 
                                fontSize = 18.sp, 
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ItemProductoInventario(
    producto: Plantilla_Producto, 
    esDanado: Boolean = false,
    modifier: Modifier = Modifier
) {
    val totalProducto = producto.cantidad * producto.precio
    val nf = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-MX"))
    
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    
    // 🎛️ Touch-pop elástico táctil basado en Pantalla_Ruta
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.98f else 1f,
        animationSpec = spring(dampingRatio = 0.5f),
        label = "itemProdScale"
    )

    val sinStock = producto.cantidad <= 0

    Card(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(if (isPressed) 2.dp else 4.dp, RoundedCornerShape(24.dp))
            .clip(RoundedCornerShape(24.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = com.gruposanangel.delivery.ui.theme.DelisaRed.copy(alpha = 0.12f)),
                onClick = {}
            ),
        shape = RoundedCornerShape(24.dp), 
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), 
        border = when {
            esDanado -> BorderStroke(1.dp, com.gruposanangel.delivery.ui.theme.DelisaRed.copy(alpha = 0.3f))
            sinStock -> BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.3f))
            else -> null
        }
    ) {
        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.BottomEnd) {
                AsyncImage(model = producto.imagenUrl, placeholder = painterResource(R.drawable.repartidor), error = painterResource(R.drawable.repartidor), contentDescription = producto.nombre, contentScale = ContentScale.Crop, modifier = Modifier.size(75.dp).clip(RoundedCornerShape(16.dp)))
                if (esDanado) {
                    Box(Modifier.background(com.gruposanangel.delivery.ui.theme.DelisaRed, CircleShape).padding(4.dp)) {
                        Icon(Icons.Default.Warning, null, tint = Color.White, modifier = Modifier.size(12.dp))
                    }
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = producto.nombre, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = if (esDanado) com.gruposanangel.delivery.ui.theme.DelisaRed else MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(4.dp))
                Text(text = "Unitario: ${nf.format(producto.precio)}", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End) {
                val colorPiezas = when {
                    producto.cantidad > 0 -> com.gruposanangel.delivery.ui.theme.DelisaRed
                    producto.cantidad == 0 -> MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
                    else -> MaterialTheme.colorScheme.error
                }
                
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (producto.cantidad < 0) {
                        Icon(
                            imageVector = Icons.Default.Warning, 
                            contentDescription = null, 
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = "${producto.cantidad} pzas", 
                        fontWeight = if (producto.cantidad < 0) FontWeight.ExtraBold else FontWeight.Black, 
                        fontSize = 15.sp, 
                        color = colorPiezas
                    )
                }
                
                Spacer(modifier = Modifier.height(6.dp))
                Text(text = nf.format(totalProducto), fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
fun InventarioSkeleton() {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val skeletonColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
        Box(Modifier.fillMaxWidth().height(100.dp).clip(RoundedCornerShape(24.dp)).background(skeletonColor))
        Box(Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(24.dp)).background(skeletonColor))
        repeat(4) { Box(Modifier.fillMaxWidth().height(85.dp).clip(RoundedCornerShape(20.dp)).background(skeletonColor)) }
    }
}

@Preview(showBackground = true, showSystemUi = true, name = "Inventario - Lista")
@Composable
fun PantallaInventarioPreview() {
    val productos = listOf(
        Plantilla_Producto("1", "Papas Delisa Adobadas", 15.0, 120),
        Plantilla_Producto("2", "Gomitas de Tamarindo", 12.0, 85)
    )
    DeliveryTheme {
        PantallaInventarioContent(
            navController = rememberNavController(),
            uiState = InventarioUiState(
                isLoading = false, 
                productos = productos, 
                rutaAsignada = "Ruta 1",
                notificaciones = listOf(Notificacion(titulo = "Test", mensaje = "Msg", fecha = ""))
            ),
            onNotificacionClick = {}
        )
    }
}

@Preview(showBackground = true, showSystemUi = true, name = "Inventario - Cargando")
@Composable
fun PantallaInventarioLoadingPreview() {
    DeliveryTheme {
        PantallaInventarioContent(
            navController = rememberNavController(),
            uiState = InventarioUiState(isLoading = true), 
            onNotificacionClick = {}
        )
    }
}
