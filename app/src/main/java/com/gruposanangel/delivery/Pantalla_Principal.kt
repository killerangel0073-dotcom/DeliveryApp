package com.gruposanangel.delivery

import android.bluetooth.BluetoothDevice
import androidx.compose.animation.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import kotlinx.coroutines.delay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.work.WorkInfo
import androidx.work.WorkManager
import coil.compose.AsyncImage
import com.gruposanangel.delivery.R
import com.gruposanangel.delivery.data.AppDatabase
import com.gruposanangel.delivery.data.RepositoryCliente
import com.gruposanangel.delivery.data.RepositoryRuta
import com.gruposanangel.delivery.data.RepositoryInventario
import com.gruposanangel.delivery.VentaRepository
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.data.FirebaseDataSource
import com.gruposanangel.delivery.ui.theme.DeliveryTheme
import com.gruposanangel.delivery.ui.theme.ThemeConfig
import com.gruposanangel.delivery.ui.screens.*

// ------------------------------------------------------------
// SCREENS
// ------------------------------------------------------------
sealed class Screen(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    object Inventario : Screen("Inventario", Icons.Default.Category)
    object Clientes : Screen("Clientes", Icons.Default.Groups)
    object Inicio : Screen("Inicio", Icons.Default.HomeWork)
    object Ruta : Screen("  Ruta  ", Icons.Default.AltRoute)
    object Mapa : Screen("    Mapa    ", Icons.Default.Map)
    
    // SCREENS ALMACÉN
    object AlmacenGeneral : Screen("General", Icons.Default.Inventory)
    object CargasVendedores : Screen("Surtir", Icons.Default.LocalShipping)
    object HistorialAlmacen : Screen("Historial", Icons.Default.History)
}

// ------------------------------------------------------------
// PANTALLA PRINCIPAL
// ------------------------------------------------------------
@Composable
fun Pantalla_Principal(
    navController: NavController,
    startScreen: String = "Inicio",
    repository: RepositoryCliente? = null,
    inventarioRepo: RepositoryInventario,
    onLogout: () -> Unit = {},
    impresoraBluetooth: BluetoothDevice? = null,
    onImpresoraSeleccionada: (BluetoothDevice) -> Unit = {}
) {
    val context = LocalContext.current
    val db = AppDatabase.getDatabase(context)
    val ventaRepository = VentaRepository(db.VentaDao(), db.productoDao())
    val repoUsuario = RepositoryUsuario(FirebaseDataSource(), usuarioDao = db.usuarioDao())
    val repoRuta = RepositoryRuta(db.rutaDao(), db.clienteDao(), db.itinerarioDao())

    // OFFLINE-FIRST: Observamos el usuario desde Room de forma reactiva
    val usuarioActual by repoUsuario.getUsuarioActual().collectAsState(initial = null)
    val isPreview = LocalInspectionMode.current

    val puestoActual = remember(usuarioActual) { usuarioActual?.puestoTrabajo?.trim() ?: "" }

    // 🔥 VALIDACIONES ROBUSTAS (Ignoran mayúsculas/minúsculas y variaciones de género/acentos)
    val isAdmin = remember(puestoActual) {
        val p = puestoActual.uppercase()
        p == "CEO" || p == "GERENTE GENERAL" || p == "SUPERVISOR" || 
        p.contains("ADMINISTRACI")
    }

    val esVendedor = remember(puestoActual) {
        puestoActual.contains("Vendedor", ignoreCase = true) || puestoActual.contains("Suplente", ignoreCase = true)
    }

    val esAlmacen = remember(puestoActual) {
        SyncManager.esRolAlmacenSolo(puestoActual)
    }

    val esProduccion = remember(puestoActual) {
        puestoActual.contains("Produccion", ignoreCase = true) || puestoActual.contains("Planta", ignoreCase = true)
    }

    // 🚀 LISTA DINÁMICA SEGÚN ROL - ORDEN SOLICITADO PARA ALMACÉN
    val navigationItems = remember(isAdmin, esVendedor, esAlmacen, esProduccion) {
        when {
            isAdmin -> listOf(Screen.Inventario, Screen.Clientes, Screen.Inicio, Screen.Ruta, Screen.Mapa)
            esAlmacen -> listOf(Screen.CargasVendedores, Screen.AlmacenGeneral, Screen.HistorialAlmacen)
            else -> listOf(Screen.Inventario, Screen.Clientes, Screen.Inicio, Screen.Ruta, Screen.Mapa)
        }
    }

    // 🎯 SCREEN SELECCIONADA (Sincronizada con la URL del Navegador)
    val selectedScreen = remember(startScreen, navigationItems) { 
        if (esAlmacen && (startScreen == "Inicio" || startScreen == "")) {
            Screen.AlmacenGeneral 
        } else {
            navigationItems.find { it.label == startScreen } ?: navigationItems.first()
        }
    }

    // 🔥 MODO DUAL PERSISTENTE (INCLUSO TRAS CERRAR LA APP)
    val prefs = remember { context.getSharedPreferences("admin_prefs", android.content.Context.MODE_PRIVATE) }
    var adminModoVendedor by remember { 
        mutableStateOf(prefs.getBoolean("admin_modo_vendedor", false)) 
    }
    
    // Guardar el estado permanentemente cada vez que cambie
    LaunchedEffect(adminModoVendedor) {
        prefs.edit().putBoolean("admin_modo_vendedor", adminModoVendedor).apply()
    }

    val tieneRutaAsignada = usuarioActual?.ultimoAlmacenNombre != null
    
    // 🎯 ROL EFECTIVO: Si el Admin activa modo Ruta, tratamos toda la sesión como Vendedor
    val effectivelyAdmin = isAdmin && !adminModoVendedor

    // 🔥 OBSERVACIÓN DE SINCRONIZACIÓN MAESTRA (Manual sin runtime-livedata)
    var syncWorkInfo by remember { mutableStateOf<List<WorkInfo>?>(null) }
    DisposableEffect(usuarioActual?.uid) {
        val uid = usuarioActual?.uid ?: return@DisposableEffect onDispose { }
        val liveData = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWorkLiveData("MasterSync_$uid")
        val observer = androidx.lifecycle.Observer<List<WorkInfo>> { syncWorkInfo = it }
        liveData.observeForever(observer)
        onDispose { liveData.removeObserver(observer) }
    }

    val masterSyncRunning = remember(syncWorkInfo) {
        syncWorkInfo?.any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED } == true
    }

    val masterSyncProgress = remember(syncWorkInfo) {
        val running = syncWorkInfo?.firstOrNull { it.state == WorkInfo.State.RUNNING }
        running?.progress?.getFloat("progress", 0.05f) ?: 0.05f
    }

    val masterSyncStatus = remember(syncWorkInfo, esAlmacen) {
        val running = syncWorkInfo?.firstOrNull { it.state == WorkInfo.State.RUNNING }
        running?.progress?.getString("status")?.ifEmpty { null }
            ?: if (esAlmacen) "Sincronizando almacén..." else "Preparando ruta offline..."
    }

    var showSuccessBanner by remember { mutableStateOf(false) }
    var wasSyncing by remember { mutableStateOf(false) }

    LaunchedEffect(masterSyncRunning) {
        if (wasSyncing && !masterSyncRunning) {
            showSuccessBanner = true
            delay(2500)
            showSuccessBanner = false
        }
        wasSyncing = masterSyncRunning
    }

    // ⚡ ESCUCHA EN TIEMPO REAL DE ITINERARIOS, RUTAS Y OVERRIDES DEL DÍA (Local-First 0 ms)
    LaunchedEffect(Unit) {
        repoRuta.iniciarEscuchaTiempoReal()
        com.gruposanangel.delivery.data.ItinerarioDiaOverrideManager.iniciarEscuchaOverridesHoy()
    }

    // 🔥 SINCRONIZAR OVERRIDE DE ITINERARIO DEL DÍA (Directivos/Supervisores en Modo Ruta)
    LaunchedEffect(usuarioActual?.uid, isAdmin) {
        val uid = usuarioActual?.uid
        if (!uid.isNullOrBlank() && isAdmin) {
            com.gruposanangel.delivery.data.ItinerarioDiaOverrideManager.sincronizarDesdeFirestore(context, uid)
        } else {
            com.gruposanangel.delivery.data.ItinerarioDiaOverrideManager.limpiarMemoria()
        }
    }

    // 🔥 SINCRONIZACIÓN MAESTRA (90 DÍAS) POR RUTA / LIGERA PARA ALMACÉN
    var ultimoModoVendedor by remember { mutableStateOf(adminModoVendedor) }
    LaunchedEffect(usuarioActual?.uid, adminModoVendedor, esAlmacen) {
        val uid = usuarioActual?.uid ?: return@LaunchedEffect
        val dbRoom = AppDatabase.getDatabase(context)
        
        val syncManager = SyncManager(
            ventaRepository = VentaRepository(dbRoom.VentaDao(), dbRoom.productoDao()),
            gastoRepository = com.gruposanangel.delivery.data.RepositoryGasto(dbRoom.gastoDao()),
            clienteRepository = com.gruposanangel.delivery.data.RepositoryCliente(dbRoom.clienteDao()),
            inventarioRepository = inventarioRepo,
            usuarioRepository = repoUsuario,
            context = context
        )
        
        val modoCambio = ultimoModoVendedor != adminModoVendedor
        ultimoModoVendedor = adminModoVendedor

        // Delegar a WorkManager para que sea resiliente (forzar si cambió de rol/modo)
        syncManager.lanzarSincronizacionMaestraWorker(
            uid = uid,
            esAdmin = effectivelyAdmin,
            forzarManual = modoCambio,
            esAlmacen = esAlmacen
        )
    }

    Scaffold(
        bottomBar = {
            AnimatedCurvedBottomBarPro(
                items = navigationItems,
                selectedScreen = selectedScreen,
                onItemSelected = { screen ->
                    if (selectedScreen != screen) {
                        navController.navigate("delivery?screen=${screen.label}") {
                            popUpTo(navController.graph.startDestinationId) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            // Solo mostrar si es Admin, tiene ruta y estamos en la pantalla de Inicio
            if (isAdmin && tieneRutaAsignada && selectedScreen == Screen.Inicio) {
                ExtendedFloatingActionButton(
                    onClick = { adminModoVendedor = !adminModoVendedor },
                    containerColor = if (adminModoVendedor) Color(0xFF1A1C1E) else com.gruposanangel.delivery.ui.theme.DelisaRed,
                    contentColor = Color.White,
                    shape = RoundedCornerShape(16.dp),
                    elevation = FloatingActionButtonDefaults.elevation(8.dp)
                ) {
                    Icon(
                        imageVector = if (adminModoVendedor) Icons.Default.AdminPanelSettings else Icons.Default.AltRoute,
                        contentDescription = null
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (adminModoVendedor) "ADMIN" else "RUTA",
                        fontWeight = FontWeight.Black,
                        fontSize = 13.sp,
                        letterSpacing = 1.sp
                    )
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            // 🔄 INDICADOR DE PREPARACIÓN OFFLINE (ANIMADO Y ELEGANTE)
            androidx.compose.animation.AnimatedVisibility(
                visible = masterSyncRunning || showSuccessBanner,
                enter = androidx.compose.animation.expandVertically() + androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.shrinkVertically() + androidx.compose.animation.fadeOut()
            ) {
                SyncStatusBar(
                    progress = if (showSuccessBanner) 1f else masterSyncProgress,
                    statusText = if (showSuccessBanner) {
                        if (esAlmacen) "Almacén listo" else "Información de ruta lista para trabajar sin conexión"
                    } else {
                        masterSyncStatus
                    },
                    isCompleted = showSuccessBanner
                )
            }

            // Mostrar Header en Inicio (Admin/Vendedor) o en General (Almacén)
            val mostrarHeader = selectedScreen == Screen.Inicio || (esAlmacen && selectedScreen == Screen.AlmacenGeneral)
            
            if (mostrarHeader) {
                Spacer(Modifier.height(innerPadding.calculateTopPadding()))
                ModernProfileHeader(
                    nombre = usuarioActual?.nombre ?: (if(isPreview) "Admin Test" else "Cargando..."),
                    puesto = if (isAdmin && tieneRutaAsignada && adminModoVendedor) "VENDEDOR (MODO RUTA)" else puestoActual.ifEmpty { "Cargando..." },
                    photoUrl = usuarioActual?.photoUrl ?: "",
                    localPhotoPath = usuarioActual?.localPhotoPath,
                    enRuta = usuarioActual?.ultimoAlmacenNombre != null,
                    onProfileClick = { navController.navigate("perfil_usuario") }
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = innerPadding.calculateBottomPadding())
                    .then(
                        if (!mostrarHeader && selectedScreen != Screen.Mapa) 
                            Modifier.padding(top = innerPadding.calculateTopPadding()) 
                        else Modifier
                    )
            ) {
                when (selectedScreen) {
                    Screen.Inicio -> {
                        when {
                            isAdmin -> {
                                if (tieneRutaAsignada && adminModoVendedor) {
                                    PantallaDashboardVendedor(navController, impresoraBluetooth, onImpresoraSeleccionada)
                                } else {
                                    Pantalla_Dashboard_Admin(navController, impresoraBluetooth, onImpresoraSeleccionada, puestoTrabajo = puestoActual)
                                }
                            }
                            esVendedor -> PantallaDashboardVendedor(navController, impresoraBluetooth, onImpresoraSeleccionada)
                            esProduccion -> {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Icon(Icons.Default.Factory, null, modifier = Modifier.size(64.dp), tint = Color.LightGray)
                                        Spacer(Modifier.height(16.dp))
                                        Text("MODULO PRODUCCIÓN", fontWeight = FontWeight.Black, color = Color.Gray)
                                    }
                                }
                            }
                            else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color.Red) }
                        }
                    }
                    Screen.AlmacenGeneral, Screen.Inventario -> {
                        PantallaInventario(navController, inventarioRepo, effectivelyAdmin || esAlmacen)
                    }
                    Screen.CargasVendedores -> {
                        MovimientosInventarioScreen(
                            navController = navController,
                            impresoraBluetooth = impresoraBluetooth,
                            onImpresoraSeleccionada = onImpresoraSeleccionada,
                            isTabMode = true
                        )
                    }
                    Screen.HistorialAlmacen -> {
                        PantallaHistorialCargas(navController = navController)
                    }
                    Screen.Clientes -> repository?.let { 
                        PantallaClientes(
                            navController = navController, 
                            repository = it, 
                            ventaRepo = ventaRepository,
                            repoRuta = repoRuta,
                            isAdmin = effectivelyAdmin
                        ) 
                    }
                    Screen.Ruta -> PaginaVentaScreen(navController, ventaRepository, effectivelyAdmin)
                    Screen.Mapa -> {
                        if (repository != null) {
                            val mapaVm: com.gruposanangel.delivery.ui.screens.MapaViewModel = viewModel(
                                factory = com.gruposanangel.delivery.ui.screens.MapaViewModelFactory(repository, repoRuta, ventaRepository, repoUsuario)
                            )
                            com.gruposanangel.delivery.ui.screens.MapaScreen(navController = navController, viewModel = mapaVm, isAdminOverride = effectivelyAdmin)
                        } else {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = Color.Red)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SyncStatusBar(
    progress: Float,
    statusText: String = "Preparando ruta offline...",
    isCompleted: Boolean = false
) {
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0.05f, 1f),
        animationSpec = tween(durationMillis = 500, easing = FastOutSlowInEasing),
        label = "syncProgress"
    )

    val bgColor = if (isCompleted) Color(0xFF1B5E20) else Color(0xFF1E2229)
    val indicatorColor = if (isCompleted) Color(0xFF4CAF50) else com.gruposanangel.delivery.ui.theme.DelisaRed

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp),
        color = bgColor,
        shadowElevation = 2.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f, fill = false)
            ) {
                if (isCompleted) {
                    Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = Color(0xFF81C784),
                        modifier = Modifier.size(15.dp)
                    )
                } else {
                    Icon(
                        Icons.Default.Sync,
                        contentDescription = null,
                        tint = Color(0xFFFFB74D),
                        modifier = Modifier.size(15.dp)
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = statusText,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }

            Spacer(Modifier.width(12.dp))

            if (!isCompleted) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${(animatedProgress * 100).toInt()}%",
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(6.dp))
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .width(55.dp)
                            .height(4.dp)
                            .clip(CircleShape),
                        color = indicatorColor,
                        trackColor = Color.White.copy(alpha = 0.15f)
                    )
                }
            }
        }
    }
}

@Composable
fun ModernProfileHeader(
    nombre: String, puesto: String, photoUrl: String, localPhotoPath: String? = null, enRuta: Boolean, onProfileClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(targetValue = if (isPressed) 0.94f else 1f, animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow), label = "")
    val isDark = ThemeConfig.isActuallyDark

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp) // 🔥 Reducido de 8dp a 4dp
            .shadow(6.dp, RoundedCornerShape(24.dp)), // 🔥 Sombra más ligera para ganar espacio visual
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { // 🔥 Padding interno reducido
            Box(contentAlignment = Alignment.BottomEnd, modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale }.clip(CircleShape).clickable(interactionSource = interactionSource, indication = null, onClick = onProfileClick)) {
                Surface(modifier = Modifier.size(52.dp).border(2.dp, com.gruposanangel.delivery.ui.theme.DelisaRed.copy(0.1f), CircleShape), shape = CircleShape, color = MaterialTheme.colorScheme.background) {
                    val fotoSource = remember(localPhotoPath, photoUrl) {
                        if (!localPhotoPath.isNullOrEmpty()) {
                            val f = java.io.File(localPhotoPath)
                            if (f.exists()) f else photoUrl
                        } else {
                            photoUrl
                        }
                    }

                    if (photoUrl.isNotEmpty() || !localPhotoPath.isNullOrEmpty()) {
                        AsyncImage(
                            model = coil.request.ImageRequest.Builder(LocalContext.current)
                                .data(fotoSource)
                                .crossfade(200)
                                .placeholder(R.drawable.repartidor)
                                .error(R.drawable.repartidor)
                                .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                                .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                                .build(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Image(painter = painterResource(R.drawable.repartidor), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                }
                Box(Modifier.size(14.dp).background(MaterialTheme.colorScheme.surface, CircleShape).padding(2.dp)) {
                    Box(Modifier.fillMaxSize().background(if (enRuta) com.gruposanangel.delivery.ui.theme.DelisaGreen else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), CircleShape))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(text = nombre, fontSize = 17.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                Surface(color = com.gruposanangel.delivery.ui.theme.DelisaRed.copy(alpha = 0.08f), shape = RoundedCornerShape(8.dp), modifier = Modifier.padding(top = 2.dp)) {
                    Text(text = puesto.uppercase(), color = com.gruposanangel.delivery.ui.theme.DelisaRed, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                }
            }
        }
    }
}

@Composable
fun AnimatedCurvedBottomBarPro(
    items: List<Screen>,
    selectedScreen: Screen,
    onItemSelected: (Screen) -> Unit
) {
    if (items.isEmpty()) return

    val haptic = LocalHapticFeedback.current
    val barHeight = 68.dp
    val notchRadius = 46.dp
    val liftHeight = 20.dp
    val selectedIndex = items.indexOf(selectedScreen).coerceAtLeast(0)

    // Índice animado exacto: evita saltos iniciales, desfases por padding o errores al cambiar de rol
    val animatedIndex by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "bottomBarWaveIndex"
    )

    val redTop = com.gruposanangel.delivery.ui.theme.DelisaRed
    val redBottom = Color(0xFFB71C1C)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { clip = false }
    ) {
        // 🔹 Un solo trazado continuo (ola + cuerpo + zona de barra de navegación del sistema)
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer { clip = false }
        ) {
            val notchX = size.width * (animatedIndex + 0.5f) / items.size
            val radius = notchRadius.toPx()
            val lift = liftHeight.toPx()
            val shoulder = radius * 1.25f
            val startX = minOf(0f, notchX - shoulder)
            val endX = maxOf(size.width, notchX + shoulder)

            fun buildTopWavePath(yOffset: Float = 0f): Path = Path().apply {
                moveTo(startX, yOffset)
                lineTo(notchX - shoulder, yOffset)
                cubicTo(
                    notchX - radius * 0.75f, yOffset,
                    notchX - radius * 0.50f, -lift + yOffset,
                    notchX, -lift + yOffset
                )
                cubicTo(
                    notchX + radius * 0.50f, -lift + yOffset,
                    notchX + radius * 0.75f, yOffset,
                    notchX + shoulder, yOffset
                )
                lineTo(endX, yOffset)
            }

            // Sombra difusa tipo Gaussian siguiendo el contorno exacto de la ola
            val shadowLayers = listOf(
                Pair(16.dp.toPx(), 0.015f),
                Pair(11.dp.toPx(), 0.025f),
                Pair(7.dp.toPx(), 0.04f),
                Pair(3.5.dp.toPx(), 0.065f)
            )
            val shadowPath = buildTopWavePath(-0.5.dp.toPx())
            shadowLayers.forEach { (strokeW, alpha) ->
                drawPath(
                    path = shadowPath,
                    color = Color.Black.copy(alpha = alpha),
                    style = Stroke(width = strokeW, cap = StrokeCap.Round)
                )
            }

            // Relleno rojo continuo 100% opaco con sutil profundidad vertical
            val fillPath = buildTopWavePath().apply {
                lineTo(endX, size.height)
                lineTo(startX, size.height)
                close()
            }
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(redTop, redTop, redBottom),
                    startY = -lift,
                    endY = size.height
                )
            )

            // Contorno de luz superior siguiendo la ola, más luminoso justo sobre la cresta activa
            val topEdgePath = buildTopWavePath(0.7.dp.toPx())
            drawPath(
                path = topEdgePath,
                color = Color.White.copy(alpha = 0.16f),
                style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round)
            )
            drawPath(
                path = topEdgePath,
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to Color.White.copy(alpha = 0.72f),
                        0.55f to Color.White.copy(alpha = 0.25f),
                        1.0f to Color.Transparent
                    ),
                    center = Offset(notchX, -lift),
                    radius = radius * 1.15f
                ),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
            )
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(barHeight),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.forEachIndexed { index, screen ->
                    val isSelected = index == selectedIndex
                    val itemInteraction = remember { MutableInteractionSource() }
                    val isPressed by itemInteraction.collectIsPressedAsState()

                    val iconScale by animateFloatAsState(
                        targetValue = when {
                            isPressed -> 0.90f
                            isSelected -> 1.18f
                            else -> 1f
                        },
                        animationSpec = spring(
                            dampingRatio = 0.60f,
                            stiffness = Spring.StiffnessMediumLow
                        ),
                        label = "navIconScale"
                    )
                    val iconOffsetY by animateDpAsState(
                        targetValue = if (isSelected) (-13).dp else 0.dp,
                        animationSpec = spring(
                            dampingRatio = 0.68f,
                            stiffness = Spring.StiffnessMediumLow
                        ),
                        label = "navIconOffsetY"
                    )
                    val labelOffsetY by animateDpAsState(
                        targetValue = if (isSelected) (-6).dp else 0.dp,
                        animationSpec = spring(
                            dampingRatio = 0.72f,
                            stiffness = Spring.StiffnessMediumLow
                        ),
                        label = "navLabelOffsetY"
                    )
                    val contentColor by animateColorAsState(
                        targetValue = if (isSelected) Color.White else Color.White.copy(alpha = 0.65f),
                        animationSpec = tween(220),
                        label = "navContentColor"
                    )
                    val glowAlpha by animateFloatAsState(
                        targetValue = if (isSelected) 1f else 0f,
                        animationSpec = tween(260, easing = FastOutSlowInEasing),
                        label = "navGlowAlpha"
                    )
                    val indicatorWidth by animateDpAsState(
                        targetValue = if (isSelected) 18.dp else 0.dp,
                        animationSpec = spring(
                            dampingRatio = 0.72f,
                            stiffness = Spring.StiffnessMedium
                        ),
                        label = "navIndicatorWidth"
                    )
                    val indicatorAlpha by animateFloatAsState(
                        targetValue = if (isSelected) 0.95f else 0f,
                        animationSpec = tween(200),
                        label = "navIndicatorAlpha"
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(
                                interactionSource = itemInteraction,
                                indication = null
                            ) {
                                if (!isSelected) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onItemSelected(screen)
                                }
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        // Sin círculo sólido: resplandor radial suave de luz detrás del ícono activo
                        Box(
                            modifier = Modifier
                                .offset(y = iconOffsetY)
                                .size(40.dp)
                                .drawBehind {
                                    if (glowAlpha > 0.01f) {
                                        drawCircle(
                                            brush = Brush.radialGradient(
                                                colorStops = arrayOf(
                                                    0.0f to Color.White.copy(alpha = 0.36f * glowAlpha),
                                                    0.45f to Color.White.copy(alpha = 0.14f * glowAlpha),
                                                    1.0f to Color.Transparent
                                                ),
                                                center = center,
                                                radius = size.minDimension * 0.68f
                                            ),
                                            radius = size.minDimension * 0.68f
                                        )
                                    }
                                }
                                .graphicsLayer {
                                    scaleX = iconScale
                                    scaleY = iconScale
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = screen.icon,
                                contentDescription = screen.label.trim(),
                                tint = contentColor,
                                modifier = Modifier.size(25.dp)
                            )
                        }

                        Spacer(Modifier.height(2.dp))

                        Text(
                            text = screen.label.trim(),
                            color = contentColor,
                            fontSize = 10.5.sp,
                            fontWeight = if (isSelected) FontWeight.Black else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.offset(y = labelOffsetY)
                        )

                        Spacer(Modifier.height(2.dp))

                        // Indicador sutil debajo de la etiqueta activa (altura fija para evitar saltos)
                        Box(
                            modifier = Modifier
                                .offset(y = labelOffsetY)
                                .height(3.dp)
                                .width(indicatorWidth)
                                .graphicsLayer { alpha = indicatorAlpha }
                                .clip(CircleShape)
                                .background(Color.White)
                        )
                    }
                }
            }

            // Zona de insets del sistema integrada dentro del mismo fondo rojo continuo
            Spacer(Modifier.navigationBarsPadding())
        }
    }
}

@Preview(showBackground = true)
@Composable
fun PantallaPrincipal_Preview() {
    DeliveryTheme {
        Scaffold(
            bottomBar = {
                AnimatedCurvedBottomBarPro(
                    items = listOf(Screen.Inventario, Screen.Clientes, Screen.Inicio, Screen.Ruta, Screen.Mapa),
                    selectedScreen = Screen.Inicio,
                    onItemSelected = {}
                )
            }
        ) { innerPadding ->
            Box(Modifier.padding(innerPadding).fillMaxSize())
        }
    }
}
