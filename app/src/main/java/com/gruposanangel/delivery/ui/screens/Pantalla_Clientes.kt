package com.gruposanangel.delivery.ui.screens

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.CheckCircle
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.material3.pulltorefresh.*
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.compose.rememberNavController
import coil.compose.AsyncImage
import com.gruposanangel.delivery.R
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.data.AppDatabase
import com.gruposanangel.delivery.data.FirebaseDataSource
import com.gruposanangel.delivery.Plantilla_Cliente
import com.gruposanangel.delivery.data.RepositoryCliente
import com.gruposanangel.delivery.ui.theme.*
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun PantallaClientes(
    navController: NavController, 
    repository: RepositoryCliente?, 
    ventaRepo: com.gruposanangel.delivery.VentaRepository? = null,
    repoRuta: com.gruposanangel.delivery.data.RepositoryRuta? = null,
    isAdmin: Boolean = false
) {
    val isPreview = LocalInspectionMode.current
    if (isPreview || repository == null) {
        PantallaClientesContent(
            uiState = ClienteUiState(clientes = listOf(
                Plantilla_Cliente("1", "Tienda A", "Juan", "", true, valor = "alto"), 
                Plantilla_Cliente("2", "Abarrotes B", "Mary", "", true, valor = "medio")
            )),
            onSearchQueryChanged = {}, onClienteClick = {}, onCarritoClick = {}, onNuevoCliente = {}, isAdmin = isAdmin, onEditClick = {}, onToggleCiclo = {}
        )
    } else {
        val context = LocalContext.current
        val db = AppDatabase.getDatabase(context)
        val repoUsuario = RepositoryUsuario(FirebaseDataSource(), db.usuarioDao())
        
        val viewModel: ClienteViewModel = viewModel(factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = 
                ClienteViewModel(repository, repoRuta, repoUsuario, ventaRepo, db.productoDao()) as T
        })
        val uiState by viewModel.uiState.collectAsState()
        val snackbarHostState = remember { SnackbarHostState() }
        val haptic = LocalHapticFeedback.current
        
        // 🔥 Escuchar eventos de sincronización para el Snackbar y Vibración
        LaunchedEffect(Unit) {
            viewModel.syncEvents.collect { event ->
                when(event) {
                    is SyncEvent.Success -> {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        snackbarHostState.showSnackbar(event.message)
                    }
                    is SyncEvent.Error -> {
                        snackbarHostState.showSnackbar(event.message)
                    }
                }
            }
        }
        
        LaunchedEffect(isAdmin) {
            viewModel.configurarModo(isAdmin)
        }
        
        LaunchedEffect(Unit) {
            // Siempre intentamos sincronizar al entrar para asegurar frescura
            viewModel.syncData(context)
        }

        PantallaClientesContent(
            uiState = uiState,
            onSearchQueryChanged = { viewModel.onSearchQueryChanged(it) },
            onClienteClick = { id -> navController.navigate("detalle_cliente/$id?origen=Clientes") },
            onCarritoClick = { id -> navController.navigate("pantalla_ventas/$id?isAdminOverride=$isAdmin") },
            onHistorialClick = { id -> navController.navigate("historial_cliente/$id") },
            onNuevoCliente = { navController.navigate("crear_cliente") },
            isAdmin = isAdmin,
            onEditClick = { id -> navController.navigate("editar_cliente/$id") },
            onToggleCiclo = { viewModel.toggleFiltroCicloAnterior() },
            onCambiarItinerario = { ruta, dia, ciclo ->
                viewModel.cambiarItinerarioDia(context, ruta, dia, ciclo)
            },
            onRestaurarItinerario = { viewModel.restaurarItinerarioDefault(context) },
            onContarClientesItinerario = { ruta, dia, ciclo ->
                viewModel.contarClientesItinerarioSync(ruta, dia, ciclo)
            },
            onRefresh = { viewModel.syncData(context, forceManual = true) },
            snackbarHostState = snackbarHostState
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PantallaClientesContent(
    uiState: ClienteUiState, 
    onSearchQueryChanged: (String) -> Unit, 
    onClienteClick: (String) -> Unit, 
    onCarritoClick: (String) -> Unit, 
    onNuevoCliente: () -> Unit, 
    isAdmin: Boolean, 
    onEditClick: (String) -> Unit,
    onToggleCiclo: () -> Unit,
    onHistorialClick: (String) -> Unit = {},
    onCambiarItinerario: (RutaOpcionItinerario, String, String) -> Unit = { _, _, _ -> },
    onRestaurarItinerario: () -> Unit = {},
    onContarClientesItinerario: (RutaOpcionItinerario, String, String) -> Int = { _, _, _ -> 0 },
    onRefresh: () -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() }
) {
    val fmtMoneda = java.text.NumberFormat.getCurrencyInstance(java.util.Locale.forLanguageTag("es-MX"))
    val isDark = ThemeConfig.isActuallyDark // ✅ Sincronizado con tu configuración de tema
    var mostrarDialogoItinerario by remember { mutableStateOf(false) }

    // 🔥 Colores de fondo optimizados por tema
    val fondoVisitado = if (isDark) Color(0xFF251010) else Color(0xFFFFEBEE)
    val fondoSinVenta = if (isDark) Color(0xFF261E0E) else Color(0xFFFFF8E1)

    // 🔥 FIX DEFINITIVO: Estado local puro para el buscador. 
    // NO sincronizar con el ViewModel para evitar que el cursor salte.
    var textFieldValue by remember { mutableStateOf(TextFieldValue(uiState.searchQuery)) }

    val listState = rememberLazyListState()

    // 🚀 CÁLCULO DE CONTADORES SEGURO Y CENTRALIZADO
    val listaActual = uiState.clientes
    val totalRuta = remember(listaActual) { listaActual.count { it.visitadoAnteriormente } }
    val completadosRuta = remember(listaActual) { listaActual.count { it.visitadoAnteriormente && it.yaVisitadoHoy } }
    val totalVisitadosHoy = remember(listaActual) { listaActual.count { it.yaVisitadoHoy } }

    // 🚀 AGRUPAR CLIENTES PARA ENCABEZADOS
    val grupos = remember(listaActual) {
        listaActual.groupBy { 
            when {
                it.visitadoAnteriormente && !it.yaVisitadoHoy -> 0 // Ruta Pendiente
                it.yaVisitadoHoy -> 1                             // Visitados
                else -> 2                                         // Globales
            }
        }
    }

    // ✨ AUTO-SCROLL AL PRINCIPIO CUANDO CAMBIEN LOS DATOS (Búsqueda o filtros)
    LaunchedEffect(uiState.clientes.size, uiState.filtrandoSoloCicloAnterior) {
        if (uiState.clientes.isNotEmpty()) {
            listState.animateScrollToItem(0)
        }
    }

    // ✨ RELOJ DE ANIMACIÓN MAESTRO (Optimización de rendimiento)
    val infiniteTransition = rememberInfiniteTransition(label = "masterGlowTransition")
    val masterAlpha by infiniteTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 0.8f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "masterAlpha"
    )

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            val fabInteractionSource = remember { MutableInteractionSource() }
            val isFabPressed by fabInteractionSource.collectIsPressedAsState()
            
            // 🎛️ Touch-pop elástico reactivo
            val fabScale by animateFloatAsState(
                targetValue = if (isFabPressed) 0.92f else 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium
                ),
                label = "fabScaleAnim"
            )
            
            // ☁️ Elevación dinámica suave
            val fabElevation by animateDpAsState(
                targetValue = if (isFabPressed) 2.dp else 6.dp,
                animationSpec = spring(stiffness = Spring.StiffnessMedium),
                label = "fabElevationAnim"
            )

            // ✨ Respiración de brillo / aura de luz neón
            val fabGlowTransition = rememberInfiniteTransition(label = "fabGlowTransition")
            val fabGlowAlpha by fabGlowTransition.animateFloat(
                initialValue = 0.35f,
                targetValue = 0.75f,
                animationSpec = infiniteRepeatable(
                    animation = tween(1600, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "fabGlowAlpha"
            )

            FloatingActionButton(
                onClick = onNuevoCliente,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(20.dp),
                elevation = FloatingActionButtonDefaults.elevation(
                    defaultElevation = fabElevation,
                    pressedElevation = 2.dp
                ),
                interactionSource = fabInteractionSource,
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = fabScale
                        scaleY = fabScale
                    }
                    .shadow(
                        elevation = if (isFabPressed) 3.dp else 10.dp,
                        shape = RoundedCornerShape(20.dp),
                        ambientColor = MaterialTheme.colorScheme.primary.copy(alpha = fabGlowAlpha * 0.5f),
                        spotColor = MaterialTheme.colorScheme.primary.copy(alpha = fabGlowAlpha)
                    )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val iconRotation by animateFloatAsState(
                        targetValue = if (isFabPressed) -15f else 0f,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioHighBouncy),
                        label = "fabIconRotation"
                    )
                    Icon(
                        imageVector = Icons.Default.PersonAdd,
                        contentDescription = null,
                        modifier = Modifier
                            .size(20.dp)
                            .graphicsLayer { rotationZ = iconRotation }
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "NUEVO",
                        fontWeight = FontWeight.Black,
                        fontSize = 13.sp,
                        letterSpacing = 0.5.sp
                    )
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(
            start = 16.dp, 
            end = 16.dp, 
            top = padding.calculateTopPadding(), 
            bottom = padding.calculateBottomPadding()
        )) {
            if (uiState.isSyncing) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .padding(vertical = 2.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                )
            }

            // 🔥 CABECERA MODERNA DELISA (Modo Admin o Modo Vendedor con Meta Inteligente)
            val mostrarTarjetaRuta = !isAdmin
            if (!mostrarTarjetaRuta) {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = DelisaRed.copy(alpha = 0.10f),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.Public, null, tint = DelisaRed, modifier = Modifier.size(20.dp))
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "DIRECTORIO DE CLIENTES",
                                    fontWeight = FontWeight.Black,
                                    fontSize = 13.sp,
                                    letterSpacing = 0.3.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${uiState.totalClientes} clientes registrados · Vista Admin",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Surface(
                            onClick = onRefresh,
                            enabled = !uiState.isSyncing && !uiState.isLoading,
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                val isSpinning = uiState.isSyncing || uiState.isLoading
                                val rotation by animateFloatAsState(
                                    targetValue = if (isSpinning) 360f else 0f,
                                    animationSpec = if (isSpinning) infiniteRepeatable(tween(1000, easing = LinearEasing)) else tween(0),
                                    label = "syncIconRotationAdmin"
                                )
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = "Sincronizar",
                                    modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = rotation },
                                    tint = DelisaRed
                                )
                            }
                        }
                    }
                }
            }
            if (mostrarTarjetaRuta) {
                val esMetaIA = uiState.esMetaInteligente && (uiState.metaInteligenteDia ?: 0.0) > 0.0
                val objetivoActivo = if (esMetaIA) (uiState.metaInteligenteDia ?: 0.0) else 0.0
                val acentoCabecera = if (uiState.esItinerarioPersonalizado) WarningOrange else DelisaRed
                val pctMeta = if (objetivoActivo > 0.0) (uiState.ventaHoyPerfil / objetivoActivo).toFloat().coerceIn(0f, 1f) else 0f
                val pctMetaReal = if (objetivoActivo > 0.0) ((uiState.ventaHoyPerfil / objetivoActivo) * 100.0).toInt() else 0
                val metaCumplida = objetivoActivo > 0.0 && uiState.ventaHoyPerfil >= objetivoActivo
                val faltanteMeta = (objetivoActivo - uiState.ventaHoyPerfil).coerceAtLeast(0.0)

                val diaCortoLbl = when (uiState.diaHoy) {
                    "Lun" -> "Lun"
                    "Mar" -> "Mar"
                    "Mie" -> "Mié"
                    "Jue" -> "Jue"
                    "Vie" -> "Vie"
                    "Sab" -> "Sáb"
                    "Dom" -> "Dom"
                    else -> uiState.diaHoy
                }
                val tituloRuta = when {
                    uiState.isLoading -> "Consultando ruta..."
                    uiState.esItinerarioPersonalizado -> uiState.rutaItinerarioNombre.ifBlank { "Itinerario" }
                    uiState.esRutaVacia -> "Sin ruta programada"
                    else -> uiState.rutaAsignada?.takeIf { it.isNotBlank() && it != "Ruta" } ?: "Mi Ruta de Hoy"
                }
                val subtituloDia = if (!uiState.isLoading && diaCortoLbl.isNotEmpty()) {
                    "$diaCortoLbl · Sem. ${uiState.cicloHoy}"
                } else ""

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 10.dp)
                        .shadow(4.dp, RoundedCornerShape(22.dp)),
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(1.dp, acentoCabecera.copy(alpha = if (isDark) 0.30f else 0.18f)),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        acentoCabecera.copy(alpha = if (isDark) 0.12f else 0.06f),
                                        Color.Transparent
                                    )
                                )
                            )
                            .padding(14.dp)
                    ) {
                        // 1️⃣ Fila superior: Título de ruta + estado en vivo + botón sync alineado
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = acentoCabecera.copy(alpha = 0.14f),
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = if (uiState.esItinerarioPersonalizado) Icons.Default.SwapHoriz else Icons.Default.Route,
                                            contentDescription = null,
                                            tint = acentoCabecera,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = tituloRuta,
                                            fontWeight = FontWeight.Black,
                                            fontSize = 14.sp,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                        )
                                        if (subtituloDia.isNotEmpty()) {
                                            Spacer(Modifier.width(6.dp))
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = acentoCabecera.copy(alpha = 0.12f)
                                            ) {
                                                Text(
                                                    text = subtituloDia,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = acentoCabecera
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        val (dotColor, textoEstado) = when {
                                            uiState.isLoading -> Color.Gray to "Verificando..."
                                            uiState.isRealtimeActive -> DelisaGreen to "En vivo"
                                            else -> Color.Gray to "Offline"
                                        }
                                        if (uiState.isRealtimeActive && !uiState.isLoading) {
                                            val radarTransition = rememberInfiniteTransition(label = "radarPulseClientes")
                                            val radarScale by radarTransition.animateFloat(
                                                initialValue = 1f,
                                                targetValue = 2.2f,
                                                animationSpec = infiniteRepeatable(
                                                    animation = tween(1800, easing = FastOutSlowInEasing),
                                                    repeatMode = RepeatMode.Restart
                                                ),
                                                label = "radarScaleClientes"
                                            )
                                            val radarAlpha by radarTransition.animateFloat(
                                                initialValue = 0.6f,
                                                targetValue = 0.0f,
                                                animationSpec = infiniteRepeatable(
                                                    animation = tween(1800, easing = FastOutSlowInEasing),
                                                    repeatMode = RepeatMode.Restart
                                                ),
                                                label = "radarAlphaClientes"
                                            )
                                            Box(modifier = Modifier.size(10.dp), contentAlignment = Alignment.Center) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(5.dp)
                                                        .graphicsLayer { scaleX = radarScale; scaleY = radarScale; alpha = radarAlpha }
                                                        .clip(CircleShape)
                                                        .background(DelisaGreen)
                                                )
                                                Box(Modifier.size(5.dp).clip(CircleShape).background(DelisaGreen))
                                            }
                                        } else {
                                            Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
                                        }
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = textoEstado,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = dotColor
                                        )
                                        if (uiState.nombrePerfilActivo.isNotBlank() && !uiState.nombrePerfilActivo.equals("Venta Total", ignoreCase = true)) {
                                            Text(
                                                text = " · ${uiState.nombrePerfilActivo}",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }

                            Surface(
                                onClick = onRefresh,
                                enabled = !uiState.isSyncing && !uiState.isLoading,
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier.size(34.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    val isSpinning = uiState.isSyncing || uiState.isLoading
                                    val rotation by animateFloatAsState(
                                        targetValue = if (isSpinning) 360f else 0f,
                                        animationSpec = if (isSpinning) infiniteRepeatable(tween(1000, easing = LinearEasing)) else tween(0),
                                        label = "syncIconRotation"
                                    )
                                    Icon(
                                        Icons.Default.Refresh,
                                        contentDescription = "Sincronizar",
                                        modifier = Modifier.size(19.dp).graphicsLayer { rotationZ = rotation },
                                        tint = acentoCabecera
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        Spacer(Modifier.height(10.dp))

                        // 2️⃣ Hero Financiero: Vendido Hoy vs Meta Inteligente del día
                        if (!uiState.esRutaVacia || uiState.ventaHoyPerfil > 0.0 || objetivoActivo > 0.0) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Bottom
                            ) {
                                Column {
                                    Text(
                                        text = "VENDIDO HOY",
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 0.6.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    AnimatedContent(
                                        targetState = uiState.ventaHoyPerfil,
                                        transitionSpec = {
                                            if (targetState > initialState) {
                                                (slideInVertically { h -> h } + fadeIn()).togetherWith(
                                                    slideOutVertically { h -> -h } + fadeOut()
                                                )
                                            } else {
                                                (slideInVertically { h -> -h } + fadeIn()).togetherWith(
                                                    slideOutVertically { h -> h } + fadeOut()
                                                )
                                            }
                                        },
                                        label = "odometerVentaClientes"
                                    ) { monto ->
                                        Text(
                                            text = fmtMoneda.format(monto),
                                            fontWeight = FontWeight.Black,
                                            fontSize = 23.sp,
                                            color = if (metaCumplida) DelisaGreenDark else DelisaRed
                                        )
                                    }
                                }

                                Column(horizontalAlignment = Alignment.End) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (esMetaIA) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = DelisaBlue.copy(alpha = if (isDark) 0.22f else 0.12f)
                                            ) {
                                                Text(
                                                    text = "META INTELIGENTE",
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    fontSize = 8.5.sp,
                                                    fontWeight = FontWeight.Black,
                                                    letterSpacing = 0.4.sp,
                                                    color = if (isDark) Color(0xFF93C5FD) else DelisaBlueDark
                                                )
                                            }
                                        } else {
                                            Text(
                                                text = if (uiState.metaInteligenteCargando) "CARGANDO META..." else "META INTELIGENTE",
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                letterSpacing = 0.4.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = when {
                                            esMetaIA -> fmtMoneda.format(objetivoActivo)
                                            uiState.metaInteligenteCargando -> "—"
                                            else -> "Sin meta hoy"
                                        },
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = if (esMetaIA) 15.sp else 12.5.sp,
                                        color = if (esMetaIA) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (esMetaIA && objetivoActivo > 0.0) {
                                        Text(
                                            text = if (metaCumplida) "✓ Lograda ($pctMetaReal%)" else "Faltan ${fmtMoneda.format(faltanteMeta)}",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (metaCumplida) DelisaGreenDark else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            // 3️⃣ Barra de progreso hacia Meta Inteligente con sheen
                            if (objetivoActivo > 0.0) {
                                val animProgreso by animateFloatAsState(
                                    targetValue = pctMeta,
                                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
                                    label = "animProgresoMetaClientes"
                                )
                                val sheenTransition = rememberInfiniteTransition(label = "routeProgressSheen")
                                val sheenOffset by sheenTransition.animateFloat(
                                    initialValue = -0.5f,
                                    targetValue = 1.5f,
                                    animationSpec = infiniteRepeatable(
                                        animation = tween(2400, easing = LinearEasing),
                                        repeatMode = RepeatMode.Restart
                                    ),
                                    label = "sheenOffset"
                                )

                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(7.dp)
                                            .clip(CircleShape)
                                            .background(acentoCabecera.copy(alpha = 0.13f))
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(fraction = animProgreso.coerceAtLeast(if (uiState.ventaHoyPerfil > 0.0) 0.03f else 0f))
                                                .fillMaxHeight()
                                                .clip(CircleShape)
                                                .background(
                                                    Brush.horizontalGradient(
                                                        colors = if (metaCumplida) {
                                                            listOf(DelisaGreen, DelisaGreenDark)
                                                        } else {
                                                            listOf(acentoCabecera, acentoCabecera.copy(alpha = 0.82f))
                                                        }
                                                    )
                                                )
                                                .drawBehind {
                                                    if (pctMeta in 0.05f..0.99f) {
                                                        val sheenBrush = Brush.horizontalGradient(
                                                            colors = listOf(
                                                                Color.Transparent,
                                                                Color.White.copy(alpha = 0.45f),
                                                                Color.Transparent
                                                            ),
                                                            startX = size.width * (sheenOffset - 0.3f),
                                                            endX = size.width * (sheenOffset + 0.3f)
                                                        )
                                                        drawRect(brush = sheenBrush)
                                                    }
                                                }
                                        )
                                    }
                                    Text(
                                        text = "$pctMetaReal%",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Black,
                                        color = if (metaCumplida) DelisaGreenDark else acentoCabecera
                                    )
                                }
                            }
                        } else {
                            Text(
                                text = "No tienes clientes programados para este ciclo.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // 4️⃣ Franja inferior: Avance de visitas + controles sutiles en UNA sola fila
                        Spacer(Modifier.height(10.dp))
                        val pctVisitas = if (totalRuta > 0) ((completadosRuta * 100) / totalRuta) else 0
                        val esDirectivoRuta = uiState.puedeGestionarItinerarioYTodasRutas
                        val viendoTodos = if (esDirectivoRuta) uiState.viendoTodasLasRutas else !uiState.filtrandoSoloCicloAnterior

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = if (totalRuta > 0 && completadosRuta >= totalRuta) DelisaGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = if (totalRuta > 0) "Visitas de ruta: $completadosRuta/$totalRuta ($pctVisitas%)" else "${uiState.totalClientes} clientes",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            if (!esDirectivoRuta) {
                                Surface(
                                    onClick = onToggleCiclo,
                                    enabled = !uiState.isLoading,
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (viendoTodos) acentoCabecera.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = if (viendoTodos) Icons.Default.Done else Icons.Default.Public,
                                            contentDescription = null,
                                            tint = if (viendoTodos) acentoCabecera else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = "Ver todos",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (viendoTodos) acentoCabecera else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        if (esDirectivoRuta && !uiState.isLoading) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.End),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    onClick = { mostrarDialogoItinerario = true },
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isDark) 0.62f else 0.72f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.28f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AltRoute,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = "Otra ruta",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }

                                if (uiState.esItinerarioPersonalizado) {
                                    Surface(
                                        onClick = onRestaurarItinerario,
                                        shape = RoundedCornerShape(10.dp),
                                        color = WarningOrange.copy(alpha = if (isDark) 0.24f else 0.15f),
                                        border = BorderStroke(1.dp, WarningOrange.copy(alpha = 0.55f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Undo,
                                                contentDescription = null,
                                                tint = WarningOrange,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                text = "Regresar a mi ruta",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = WarningOrange,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }

                                Surface(
                                    onClick = onToggleCiclo,
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (viendoTodos) acentoCabecera else acentoCabecera.copy(alpha = if (isDark) 0.18f else 0.11f),
                                    border = if (viendoTodos) null else BorderStroke(1.dp, acentoCabecera.copy(alpha = 0.34f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = if (viendoTodos) Icons.Default.Done else Icons.Default.Public,
                                            contentDescription = null,
                                            tint = if (viendoTodos) Color.White else acentoCabecera,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = if (uiState.esItinerarioPersonalizado) "Todas" else "Todas las rutas",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = if (viendoTodos) Color.White else acentoCabecera,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = textFieldValue, 
                onValueChange = {
                    textFieldValue = it
                    onSearchQueryChanged(it.text)
                },
                placeholder = { 
                    val label = if (uiState.totalClientes > 0) "Buscar Cliente (${uiState.totalClientes} disponibles)" else "Buscar negocio..."
                    Text(label) 
                },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.primary) }, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = MaterialTheme.colorScheme.primary, cursorColor = MaterialTheme.colorScheme.primary)
            )
            Spacer(Modifier.height(16.dp))

            PullToRefreshBox(
                isRefreshing = uiState.isSyncing,
                onRefresh = { onRefresh() },
                modifier = Modifier.fillMaxSize(),
                indicator = {}
            ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(), 
                        verticalArrangement = Arrangement.spacedBy(10.dp), 
                        contentPadding = PaddingValues(bottom = 80.dp)
                    ) {
                        val categoriasOrdenadas = grupos.keys.sorted()
                        
                        categoriasOrdenadas.forEach { categoria ->
                            val itemsEnCategoria = grupos[categoria] ?: emptyList()
                            item(key = "header_section_$categoria") {
                                val (titulo, icono, color) = when(categoria) {
                                    0 -> Triple(
                                        if (uiState.esItinerarioPersonalizado && uiState.rutaItinerarioNombre.isNotBlank()) {
                                            "ITINERARIO ${uiState.rutaItinerarioNombre.uppercase()} ($completadosRuta / $totalRuta COMPLETADOS)"
                                        } else {
                                            "MI RUTA DE HOY ($completadosRuta / $totalRuta COMPLETADOS)"
                                        },
                                        Icons.Default.Route,
                                        if (uiState.esItinerarioPersonalizado) WarningOrange else MaterialTheme.colorScheme.primary
                                    )
                                    1 -> Triple("VISITADOS / VENTAS DE HOY ( $totalVisitadosHoy )", Icons.Default.CheckCircle, DelisaRed)
                                    else -> Triple(
                                        when {
                                            uiState.viendoTodasLasRutas -> "TODAS LAS RUTAS (${itemsEnCategoria.size})"
                                            isAdmin || uiState.esRutaVacia -> "TODOS LOS CLIENTES (${itemsEnCategoria.size})"
                                            else -> "MÁS CLIENTES (SIN PROGRAMAR)"
                                        }, 
                                        Icons.Default.Public, 
                                        Color.Gray
                                    )
                                }
                                HeaderSeccionCliente(titulo, icono, color)
                            }

                            itemsIndexed(itemsEnCategoria, key = { _, it -> "item_${it.id}_cat_$categoria" }) { index, cliente ->
                                // 🌊 Cascada escalonada al entrar o cambiar filtro
                                var itemVisible by remember(cliente.id, uiState.filtrandoSoloCicloAnterior) { mutableStateOf(false) }
                                LaunchedEffect(cliente.id, uiState.filtrandoSoloCicloAnterior) {
                                    itemVisible = true
                                }
                                val itemAlpha by animateFloatAsState(
                                    targetValue = if (itemVisible) 1f else 0f,
                                    animationSpec = tween(durationMillis = 200, delayMillis = (index.coerceAtMost(6)) * 20, easing = FastOutSlowInEasing),
                                    label = "clientAlpha_$index"
                                )
                                val itemTranslationY by animateFloatAsState(
                                    targetValue = if (itemVisible) 0f else 15f,
                                    animationSpec = tween(durationMillis = 200, delayMillis = (index.coerceAtMost(6)) * 20, easing = FastOutSlowInEasing),
                                    label = "clientTransY_$index"
                                )

                                val interactionSource = remember { MutableInteractionSource() }
                                val isPressed by interactionSource.collectIsPressedAsState()
                                
                                // 🎛️ Touch-pop elástico táctil
                                val scale by animateFloatAsState(
                                    targetValue = if (isPressed) 1.02f else 1f,
                                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
                                    label = "clientCardScale"
                                )
                                val elevationAnim by animateDpAsState(
                                    targetValue = if (isPressed) 8.dp else (if (cliente.yaVisitadoHoy) 1.dp else 3.dp),
                                    animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
                                    label = "clientCardElevation"
                                )

                                val colorGlow = if (cliente.yaVisitadoHoy) {
                                    Color.Transparent
                                } else {
                                    cliente.estadoComercial?.let { coloresEstadoComercialUi(it, isDark).accent }
                                        ?: Color.Gray
                                }

                                val esSinVentaHoy = cliente.yaVisitadoHoy && cliente.montoCompraHoy <= 0.0 && !cliente.motivoNoVentaHoy.isNullOrBlank()
                                val fondoCard = when {
                                    esSinVentaHoy -> fondoSinVenta
                                    cliente.yaVisitadoHoy -> fondoVisitado
                                    else -> MaterialTheme.colorScheme.surface
                                }

                                Card(
                                    shape = RoundedCornerShape(24.dp), 
                                    colors = CardDefaults.cardColors(
                                        containerColor = fondoCard
                                    ), 
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .zIndex(if (isPressed) 10f else 0f)
                                        .graphicsLayer {
                                            scaleX = scale
                                            scaleY = scale
                                            alpha = itemAlpha
                                            translationY = itemTranslationY
                                        }
                                        .shadow(
                                            elevation = elevationAnim, 
                                            shape = RoundedCornerShape(24.dp),
                                            ambientColor = colorGlow.copy(alpha = 0.25f),
                                            spotColor = colorGlow.copy(alpha = 0.35f)
                                        )
                                        .clickable(
                                            interactionSource = interactionSource,
                                            indication = ripple(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                                            onClick = { onClienteClick(cliente.id) }
                                        )
                                ) {
                                    Column(Modifier.padding(12.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            // ✨ Halo Luminoso Mejorado (Doble capa radial + anillo metálico con pulso maestro compartido)
                                            Box(
                                                modifier = Modifier
                                                    .size(68.dp)
                                                    .drawBehind {
                                                        if (!cliente.yaVisitadoHoy) {
                                                            // Capa 1: Aura ambiental amplia y suave
                                                            drawCircle(
                                                                brush = Brush.radialGradient(
                                                                    colorStops = arrayOf(
                                                                        0.0f to colorGlow.copy(alpha = masterAlpha * 0.55f),
                                                                        0.55f to colorGlow.copy(alpha = masterAlpha * 0.24f),
                                                                        1.0f to Color.Transparent
                                                                    ),
                                                                    center = center,
                                                                    radius = size.width * 0.66f
                                                                ),
                                                                radius = size.width * 0.66f
                                                            )
                                                        }
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Surface(
                                                    modifier = Modifier.size(58.dp),
                                                    shape = RoundedCornerShape(16.dp),
                                                    color = if (cliente.yaVisitadoHoy) Color.Transparent else MaterialTheme.colorScheme.surface,
                                                    border = BorderStroke(
                                                        width = if (cliente.yaVisitadoHoy) 1.dp else 2.dp,
                                                        brush = Brush.sweepGradient(
                                                            listOf(
                                                                (if (cliente.yaVisitadoHoy) Color.LightGray else colorGlow).copy(alpha = if (cliente.yaVisitadoHoy) 0.35f else 0.95f),
                                                                (if (cliente.yaVisitadoHoy) Color.LightGray else Color.White).copy(alpha = if (cliente.yaVisitadoHoy) 0.15f else 0.70f),
                                                                (if (cliente.yaVisitadoHoy) Color.LightGray else colorGlow).copy(alpha = if (cliente.yaVisitadoHoy) 0.35f else 0.65f),
                                                                (if (cliente.yaVisitadoHoy) Color.LightGray else colorGlow).copy(alpha = if (cliente.yaVisitadoHoy) 0.35f else 0.95f)
                                                            )
                                                        )
                                                    ),
                                                    tonalElevation = if (cliente.yaVisitadoHoy) 0.dp else 3.dp
                                                ) {
                                                    AsyncImage(
                                                        model = cliente.fotografiaCliente,
                                                        contentDescription = null,
                                                        placeholder = painterResource(R.drawable.repartidor),
                                                        error = painterResource(R.drawable.repartidor),
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp))
                                                    )
                                                }
                                                if (cliente.ordenVisita > 0) {
                                                    Surface(
                                                        shape = RoundedCornerShape(7.dp),
                                                        color = if (cliente.yaVisitadoHoy) Color(0xFF64748B) else DelisaRed,
                                                        shadowElevation = 2.dp,
                                                        modifier = Modifier.align(Alignment.TopStart)
                                                    ) {
                                                        Text(
                                                            text = "#${cliente.ordenVisita}",
                                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                                            color = Color.White,
                                                            fontSize = 8.5.sp,
                                                            fontWeight = FontWeight.Black
                                                        )
                                                    }
                                                }
                                            }

                                            Spacer(Modifier.width(10.dp))

                                            Column(Modifier.weight(1f)) {
                                                // Nombre del negocio + estado
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Text(
                                                        text = cliente.nombreNegocio,
                                                        fontWeight = FontWeight.Black,
                                                        fontSize = 15.sp,
                                                        maxLines = 1,
                                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                        color = if (cliente.yaVisitadoHoy) {
                                                            if (isDark) Color.White.copy(0.78f) else Color.Black.copy(0.78f)
                                                        } else MaterialTheme.colorScheme.onSurface,
                                                        modifier = Modifier.weight(1f, fill = false)
                                                    )
                                                    if (esSinVentaHoy) {
                                                        Spacer(Modifier.width(5.dp))
                                                        Icon(Icons.Default.Info, null, tint = WarningOrange, modifier = Modifier.size(15.dp))
                                                    } else if (cliente.yaVisitadoHoy) {
                                                        Spacer(Modifier.width(5.dp))
                                                        Icon(Icons.Default.CheckCircle, null, tint = DelisaRed, modifier = Modifier.size(15.dp))
                                                    }
                                                }

                                                // Dueño + distancia GPS en una sola línea limpia
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    if (cliente.nombreDueno.isNotBlank()) {
                                                        Text(
                                                            text = cliente.nombreDueno,
                                                            color = if (cliente.yaVisitadoHoy) {
                                                                if (isDark) Color.White.copy(0.55f) else Color.Black.copy(0.55f)
                                                            } else MaterialTheme.colorScheme.onSurfaceVariant,
                                                            fontSize = 12.sp,
                                                            maxLines = 1,
                                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                            modifier = Modifier.weight(1f, fill = false)
                                                        )
                                                    }
                                                    if (cliente.distanciaTexto.isNotEmpty() && !cliente.yaVisitadoHoy) {
                                                        val enRango = cliente.distanciaMetros in 0f..40f
                                                        val colorTexto = if (enRango) Color(0xFF4CAF50) else MaterialTheme.colorScheme.primary
                                                        Box(
                                                            Modifier
                                                                .clip(RoundedCornerShape(7.dp))
                                                                .background(colorTexto.copy(alpha = 0.11f))
                                                                .padding(horizontal = 5.dp, vertical = 1.5.dp)
                                                        ) {
                                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                                Icon(Icons.Default.LocationOn, null, tint = colorTexto, modifier = Modifier.size(10.dp))
                                                                Spacer(Modifier.width(1.dp))
                                                                Text(cliente.distanciaTexto, color = colorTexto, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                                                            }
                                                        }
                                                    }
                                                }

                                                Spacer(Modifier.height(5.dp))

                                                val esIntroGomitas = !isAdmin &&
                                                    !cliente.yaVisitadoHoy &&
                                                    !esSinVentaHoy &&
                                                    cliente.notaIntroGomitas.isNotBlank()

                                                if (esIntroGomitas) {
                                                    // 🌶️ Bloque protagonista Intro Gomitas (con monto real a colocar)
                                                    val introPurple = if (isDark) Color(0xFFCE93D8) else Color(0xFF6A1B9A)
                                                    val introPurpleSolid = if (isDark) Color(0xFF9C27B0) else Color(0xFF7B1FA2)
                                                    Surface(
                                                        shape = RoundedCornerShape(9.dp),
                                                        color = Color(0xFF7B1FA2).copy(alpha = if (isDark) 0.22f else 0.10f),
                                                        border = BorderStroke(
                                                            width = 1.dp,
                                                            color = Color(0xFF7B1FA2).copy(alpha = if (isDark) 0.45f else 0.28f)
                                                        )
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                        ) {
                                                            Column(modifier = Modifier.weight(1f, fill = false)) {
                                                                Text(
                                                                    text = "INTRO GOMITAS",
                                                                    color = introPurple,
                                                                    fontSize = 8.sp,
                                                                    fontWeight = FontWeight.Black,
                                                                    letterSpacing = 0.5.sp
                                                                )
                                                                Text(
                                                                    text = cliente.notaIntroGomitas,
                                                                    color = if (isDark) Color(0xFFF3E5F5) else Color(0xFF4A148C),
                                                                    fontSize = 10.5.sp,
                                                                    fontWeight = FontWeight.ExtraBold,
                                                                    maxLines = 2,
                                                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                                                )
                                                            }
                                                            if (cliente.montoIntroGomitas > 0.0) {
                                                                Surface(
                                                                    shape = RoundedCornerShape(7.dp),
                                                                    color = introPurpleSolid
                                                                ) {
                                                                    Text(
                                                                        text = formatearMontoCortoPdf(cliente.montoIntroGomitas),
                                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                                        color = Color.White,
                                                                        fontSize = 11.sp,
                                                                        fontWeight = FontWeight.Black,
                                                                        maxLines = 1
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                    Spacer(Modifier.height(3.dp))
                                                }

                                                // Fila de Inteligencia: Vendido / Sin Venta / Meta Inteligente + etiqueta
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                ) {
                                                    if (esSinVentaHoy) {
                                                        Box(
                                                            Modifier
                                                                .clip(RoundedCornerShape(7.dp))
                                                                .background(WarningOrange)
                                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                                        ) {
                                                            Text("SIN VENTA", color = Color.White, fontSize = 8.5.sp, fontWeight = FontWeight.Black)
                                                        }
                                                        Box(
                                                            Modifier
                                                                .clip(RoundedCornerShape(7.dp))
                                                                .background(WarningOrange.copy(alpha = 0.14f))
                                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                                        ) {
                                                            Text(
                                                                text = cliente.motivoNoVentaHoy,
                                                                color = WarningOrange,
                                                                fontSize = 9.5.sp,
                                                                fontWeight = FontWeight.ExtraBold,
                                                                maxLines = 1,
                                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                                            )
                                                        }
                                                    } else if (cliente.yaVisitadoHoy) {
                                                        Box(
                                                            Modifier
                                                                .clip(RoundedCornerShape(7.dp))
                                                                .background(DelisaGreen.copy(alpha = if (isDark) 0.22f else 0.14f))
                                                                .padding(horizontal = 7.dp, vertical = 2.dp)
                                                        ) {
                                                            Text(
                                                                text = "✓ ${fmtMoneda.format(cliente.montoCompraHoy)}",
                                                                color = if (isDark) Color(0xFF86EFAC) else DelisaGreenDark,
                                                                fontSize = 10.sp,
                                                                fontWeight = FontWeight.ExtraBold
                                                            )
                                                        }
                                                    } else if (esIntroGomitas) {
                                                        if (cliente.metaInteligenteCliente > 0.0) {
                                                            Text(
                                                                text = "Aporte a meta: ${formatearMontoCortoPdf(cliente.metaInteligenteCliente)}",
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                fontSize = 9.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                maxLines = 1
                                                            )
                                                        }
                                                    } else if (!isAdmin) {
                                                        val tieneMetaCli = cliente.metaInteligenteCliente > 0.0
                                                        val montoRef = when {
                                                            tieneMetaCli -> cliente.metaInteligenteCliente
                                                            cliente.promedioCompra > 0.0 -> cliente.promedioCompra
                                                            cliente.montoCompraPasada > 0.0 -> cliente.montoCompraPasada
                                                            else -> 0.0
                                                        }
                                                        if (montoRef > 0.0) {
                                                            val prefijo = when {
                                                                tieneMetaCli -> "Meta "
                                                                cliente.promedioCompra > 0.0 -> "Prom. "
                                                                else -> "Últ. "
                                                            }
                                                            val sufijoProb = if (tieneMetaCli && cliente.probabilidadCompraPct != null) {
                                                                " · ${cliente.probabilidadCompraPct}%"
                                                            } else ""
                                                            Box(
                                                                Modifier
                                                                    .clip(RoundedCornerShape(7.dp))
                                                                    .background(DelisaBlue.copy(alpha = if (isDark) 0.20f else 0.11f))
                                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                                            ) {
                                                                Text(
                                                                    text = "$prefijo${formatearMontoCortoPdf(montoRef)}$sufijoProb",
                                                                    color = if (isDark) Color(0xFF93C5FD) else DelisaBlueDark,
                                                                    fontSize = 9.5.sp,
                                                                    fontWeight = FontWeight.ExtraBold,
                                                                    maxLines = 1
                                                                )
                                                            }
                                                        }
                                                    }

                                                    // Estado comercial unificado (pendientes) o etiqueta post-venta (visitados hoy)
                                                    if (cliente.etiquetaInteligente.isNotBlank() && !esSinVentaHoy) {
                                                        if (!cliente.yaVisitadoHoy && cliente.estadoComercial != null) {
                                                            EstadoClientePill(
                                                                estado = cliente.estadoComercial,
                                                                texto = cliente.etiquetaInteligente,
                                                                isDark = isDark,
                                                                compact = true
                                                            )
                                                        } else {
                                                            val colorTag = when (cliente.nivelEtiqueta) {
                                                                1 -> DelisaGreenDark
                                                                2 -> Color(0xFF00897B)
                                                                3 -> WarningOrange
                                                                4 -> DelisaRed
                                                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                            }
                                                            val colorTagFg = if (isDark && cliente.nivelEtiqueta == 1) Color(0xFF86EFAC) else colorTag
                                                            Box(
                                                                Modifier
                                                                    .clip(RoundedCornerShape(7.dp))
                                                                    .background(colorTag.copy(alpha = if (isDark) 0.20f else 0.11f))
                                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                                            ) {
                                                                Text(
                                                                    text = cliente.etiquetaInteligente,
                                                                    color = colorTagFg,
                                                                    fontSize = 9.sp,
                                                                    fontWeight = FontWeight.ExtraBold,
                                                                    maxLines = 1,
                                                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                                                )
                                                            }
                                                        }
                                                    }

                                                    // Badge de ruta cuando directivo activa "TODAS LAS RUTAS"
                                                    if (uiState.viendoTodasLasRutas && !cliente.rutaId.isNullOrBlank()) {
                                                        Box(
                                                            Modifier
                                                                .clip(RoundedCornerShape(7.dp))
                                                                .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f))
                                                                .padding(horizontal = 5.dp, vertical = 2.dp)
                                                        ) {
                                                            Text(
                                                                text = cliente.rutaId.replace(" Delisa", "").uppercase(),
                                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                                fontSize = 8.5.sp,
                                                                fontWeight = FontWeight.Black,
                                                                maxLines = 1
                                                            )
                                                        }
                                                    }
                                                }

                                                // Diagnóstico breve para alertas / tiendas nuevas (sin saturar la tarjeta)
                                                if (!cliente.yaVisitadoHoy && !esSinVentaHoy && cliente.diagnosticoEstado.isNotBlank()) {
                                                    val colorDiag = cliente.estadoComercial
                                                        ?.let { coloresEstadoComercialUi(it, isDark).accent }
                                                        ?: MaterialTheme.colorScheme.onSurfaceVariant
                                                    Spacer(Modifier.height(2.dp))
                                                    Text(
                                                        text = cliente.diagnosticoEstado,
                                                        color = colorDiag,
                                                        fontSize = 9.5.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                                    )
                                                }
                                            }

                                            Spacer(Modifier.width(6.dp))

                                            // 🕘 Acceso directo al historial y tickets del cliente
                                            Surface(
                                                onClick = { onHistorialClick(cliente.id) },
                                                shape = RoundedCornerShape(11.dp),
                                                color = DelisaBlue.copy(alpha = if (isDark) 0.18f else 0.10f),
                                                modifier = Modifier.size(36.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = Icons.Default.History,
                                                        contentDescription = "Historial de ${cliente.nombreNegocio}",
                                                        tint = if (isDark) Color(0xFF93C5FD) else DelisaBlueDark,
                                                        modifier = Modifier.size(19.dp)
                                                    )
                                                }
                                            }

                                            Spacer(Modifier.width(5.dp))

                                            // 🛒 Micro-Bounce Reactivo en Botón de Venta / Edición
                                            val cartInteraction = remember { MutableInteractionSource() }
                                            val isCartPressed by cartInteraction.collectIsPressedAsState()
                                            val cartScale by animateFloatAsState(
                                                targetValue = if (isCartPressed) 0.85f else 1f,
                                                animationSpec = spring(dampingRatio = Spring.DampingRatioHighBouncy, stiffness = Spring.StiffnessMedium),
                                                label = "cartBounce"
                                            )

                                            Surface(
                                                onClick = { if (isAdmin) onEditClick(cliente.id) else onCarritoClick(cliente.id) },
                                                shape = RoundedCornerShape(11.dp),
                                                color = MaterialTheme.colorScheme.primary.copy(alpha = if (isCartPressed) 0.25f else 0.12f),
                                                interactionSource = cartInteraction,
                                                modifier = Modifier
                                                    .size(40.dp)
                                                    .graphicsLayer {
                                                        scaleX = cartScale
                                                        scaleY = cartScale
                                                    }
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = if (isAdmin) Icons.Default.EditNote else Icons.Default.ShoppingCart,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(22.dp)
                                                    )
                                                }
                                            }
                                        }

                                        // 🎨 Tira unificada de hasta 8 últimas visitas (1 fila 1-5, 2 filas 4+4 para 6-8)
                                        if (cliente.ultimasVisitas.isNotEmpty()) {
                                            Spacer(Modifier.height(8.dp))
                                            TiraVisitasUnificadaUi(
                                                slots = cliente.ultimasVisitas,
                                                isDark = isDark
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

    if (mostrarDialogoItinerario) {
        DialogoCambiarItinerarioDia(
            rutasDisponibles = uiState.rutasDisponibles,
            rutaInicialNombre = uiState.rutaItinerarioNombre.ifBlank { uiState.rutaAsignada ?: "" },
            diaInicial = uiState.diaHoy.takeIf { it.isNotBlank() && it != "Dom" } ?: "Lun",
            cicloInicial = uiState.cicloHoy.ifBlank { "A" },
            esPersonalizado = uiState.esItinerarioPersonalizado,
            onContarClientes = onContarClientesItinerario,
            onConfirmar = { ruta, dia, ciclo ->
                onCambiarItinerario(ruta, dia, ciclo)
                mostrarDialogoItinerario = false
            },
            onRestaurar = {
                onRestaurarItinerario()
                mostrarDialogoItinerario = false
            },
            onDismiss = { mostrarDialogoItinerario = false }
        )
    }
}

@Composable
internal fun DialogoCambiarItinerarioDia(
    rutasDisponibles: List<RutaOpcionItinerario>,
    rutaInicialNombre: String,
    diaInicial: String,
    cicloInicial: String,
    esPersonalizado: Boolean,
    onContarClientes: (RutaOpcionItinerario, String, String) -> Int,
    onConfirmar: (RutaOpcionItinerario, String, String) -> Unit,
    onRestaurar: () -> Unit,
    onDismiss: () -> Unit,
    titulo: String = "Cambiar Itinerario de Hoy",
    subtitulo: String = "Aplica solo para hoy y se reinicia mañana",
    textoConfirmar: String = "APLICAR ITINERARIO"
) {
    val rutasEfectivas = remember(rutasDisponibles, rutaInicialNombre) {
        if (rutasDisponibles.isNotEmpty()) {
            rutasDisponibles
        } else if (rutaInicialNombre.isNotBlank()) {
            listOf(RutaOpcionItinerario(id = rutaInicialNombre, nombre = rutaInicialNombre))
        } else {
            emptyList()
        }
    }

    val rutaPreseleccionada = remember(rutasEfectivas, rutaInicialNombre) {
        val normIni = rutaInicialNombre.trim().replace(" ", "")
        rutasEfectivas.firstOrNull {
            it.nombre.trim().replace(" ", "").equals(normIni, ignoreCase = true) ||
                it.id.trim().replace(" ", "").equals(normIni, ignoreCase = true)
        } ?: rutasEfectivas.firstOrNull()
    }

    var selRuta by remember(rutaPreseleccionada) { mutableStateOf(rutaPreseleccionada) }
    var selDia by remember { mutableStateOf(diaInicial) }
    var selCiclo by remember { mutableStateOf(cicloInicial) }
    val clientesConteo = remember(selRuta, selDia, selCiclo, rutasDisponibles) {
        selRuta?.let { onContarClientes(it, selDia, selCiclo) } ?: 0
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .size(46.dp)
                        .background(DelisaRed.copy(alpha = 0.1f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.SwapHoriz, null, tint = DelisaRed, modifier = Modifier.size(24.dp))
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = titulo,
                    fontWeight = FontWeight.Black,
                    fontSize = 18.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (subtitulo.isNotBlank()) {
                    Text(
                        text = subtitulo,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxWidth()) {
                if (rutasEfectivas.isNotEmpty()) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "SELECCIONA RUTA",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = DelisaRed,
                            letterSpacing = 1.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(rutasEfectivas, key = { it.id }) { ruta ->
                                val selected = selRuta?.id == ruta.id
                                FilterChip(
                                    selected = selected,
                                    onClick = { selRuta = ruta },
                                    label = {
                                        Text(
                                            text = ruta.nombre.replace(" Delisa", "").uppercase(),
                                            fontSize = 11.sp,
                                            fontWeight = if (selected) FontWeight.Black else FontWeight.Bold
                                        )
                                    },
                                    leadingIcon = if (selected) {
                                        { Icon(Icons.Default.Check, null, modifier = Modifier.size(14.dp)) }
                                    } else null,
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = DelisaRed,
                                        selectedLabelColor = Color.White,
                                        selectedLeadingIconColor = Color.White
                                    )
                                )
                            }
                        }
                    }
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "DÍA DE VISITA",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        color = DelisaRed,
                        letterSpacing = 1.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        listOf("Lun", "Mar", "Mie", "Jue", "Vie", "Sab").forEach { d ->
                            val isSelected = selDia == d
                            val diaBg by animateColorAsState(
                                targetValue = if (isSelected) DelisaRed else MaterialTheme.colorScheme.surfaceVariant.copy(0.6f),
                                animationSpec = tween(200),
                                label = "overrideDiaBg"
                            )
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(diaBg)
                                    .clickable { selDia = d },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = d,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black,
                                    color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "CICLO / SEMANA",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        color = DelisaRed,
                        letterSpacing = 1.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("A", "B").forEach { c ->
                            val isSelected = selCiclo == c
                            val cicloBg by animateColorAsState(
                                targetValue = if (isSelected) DelisaRed else MaterialTheme.colorScheme.surfaceVariant.copy(0.6f),
                                animationSpec = tween(200),
                                label = "overrideCicloBg"
                            )
                            Surface(
                                onClick = { selCiclo = c },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp),
                                shape = RoundedCornerShape(12.dp),
                                color = cicloBg,
                                contentColor = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("Semana $c", fontSize = 11.sp, fontWeight = FontWeight.Black)
                                }
                            }
                        }
                    }
                }

                // Vista previa instantánea (0 ms desde Room/RAM)
                val count = clientesConteo
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (count > 0) DelisaGreen.copy(alpha = 0.12f) else WarningOrange.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        val previewText = if (count > 0) {
                            "$count clientes programados en este itinerario"
                        } else {
                            "Sin clientes programados para esta combinación"
                        }
                        val previewColor = if (count > 0) DelisaGreenDark else WarningOrange
                        Text(
                            text = previewText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = previewColor
                        )
                    }
                }
            }
        },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = { selRuta?.let { onConfirmar(it, selDia, selCiclo) } },
                    enabled = selRuta != null,
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(textoConfirmar, fontWeight = FontWeight.Black, letterSpacing = 0.8.sp)
                }
                if (esPersonalizado) {
                    OutlinedButton(
                        onClick = onRestaurar,
                        modifier = Modifier.fillMaxWidth().height(42.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.Undo, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("REGRESAR A MI RUTA", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }
    )
}

@Composable
fun HeaderSeccionCliente(titulo: String, icono: androidx.compose.ui.graphics.vector.ImageVector, color: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icono, null, tint = color.copy(alpha = 0.8f), modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = titulo,
            fontSize = 10.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 1.sp,
            color = color.copy(alpha = 0.8f)
        )
        Spacer(Modifier.width(8.dp))
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            thickness = 1.dp,
            color = color.copy(alpha = 0.15f)
        )
    }
}

@Preview(showBackground = true, showSystemUi = true, name = "Clientes - Lista")
@Composable
fun PantallaClientesPreview() {
    val clientes = listOf(Plantilla_Cliente("1", "Abarrotes La Pasadita", "Don Chon", "", true, valor = "alto"))
    DeliveryTheme { PantallaClientesContent(ClienteUiState(clientes = clientes, isLoading = false), {}, {}, {}, {}, true, {}, {}, {}) }
}

@Preview(showBackground = true, showSystemUi = true, name = "Clientes - Cargando")
@Composable
fun PantallaClientesLoadingPreview() {
    DeliveryTheme { PantallaClientesContent(ClienteUiState(isLoading = true), {}, {}, {}, {}, false, {}, {}, {}) }
}
