package com.gruposanangel.delivery.ui.screens

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.pm.PackageManager
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.FactCheck
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.zIndex
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.ui.draw.blur
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.google.firebase.auth.FirebaseAuth
import com.gruposanangel.delivery.R
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.VentaRepository
import com.gruposanangel.delivery.data.*
import com.gruposanangel.delivery.model.Plantilla_Producto
import com.gruposanangel.delivery.ui.theme.*
import com.gruposanangel.delivery.utilidades.DialogoConfirmacion
import com.gruposanangel.delivery.utilidades.ImprimirTicket58mmCompleto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.NumberFormat
import java.util.*
import androidx.compose.foundation.isSystemInDarkTheme

@Composable
fun PantallaVentas(
    navController: NavController,
    clienteId: String,
    repository: RepositoryCliente? = null,
    inventarioRepo: RepositoryInventario? = null,
    impresoraBluetooth: BluetoothDevice? = null,
    origen: String? = "Clientes",
    isAdminOverride: Boolean? = null
) {
    val context = LocalContext.current
    val isPreview = LocalInspectionMode.current
    val scope = rememberCoroutineScope()
    val db = AppDatabase.getDatabase(context)
    val firebaseDataSource = FirebaseDataSource()
    val repoUsuario = RepositoryUsuario(firebaseDataSource, db.usuarioDao())
    val ventaViewModel: VentaViewModel = viewModel(
        factory = VentaViewModelFactory(
            inventarioRepo ?: RepositoryInventario(firebaseDataSource, db.productoDao(), db.VentaDao(), db.movimientoInventarioDao()), 
            VentaRepository(db.VentaDao(), db.productoDao()),
            repoUsuario,
            context = context.applicationContext,
            modoLigero = true
        )
    )
    
    // 🔥 SINCRONIZAR CON EL MODO (ADMIN/RUTA)
    LaunchedEffect(isAdminOverride) {
        if (isAdminOverride != null) {
            ventaViewModel.sobreescribirAdmin(isAdminOverride)
        }
    }

    val uiState by ventaViewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var cliente by remember { mutableStateOf<ClienteEntity?>(null) }
    var nombreVendedor by remember { mutableStateOf("Cargando...") }
    var showSuccessScreen by remember { mutableStateOf(false) }
    var ultimoMotivoRegistrado by remember { mutableStateOf<String?>(null) }
    var motivoPendiente by rememberSaveable { mutableStateOf<String?>(null) }
    var mostrarCamaraEvidencia by rememberSaveable { mutableStateOf(false) }
    var showImageFull by remember { mutableStateOf(false) }
    var productoParaEditarManual by remember { mutableStateOf<Plantilla_Producto?>(null) } // 🔥 NUEVO: Para diálogo numérico
    var mostrarConfirmarInicioJornada by remember { mutableStateOf(false) }

    var ultimoAvisoStock by remember { mutableLongStateOf(0L) }

    val handleBack: () -> Unit = {
        if (!navController.popBackStack()) {
            val dest = if (origen == "Mapa") "delivery?screen=    Mapa    " else "delivery?screen=Clientes"
            navController.navigate(dest) { launchSingleTop = true }
        }
    }

    val navegarARuta: () -> Unit = {
        navController.navigate("delivery?screen=  Ruta  ") {
            popUpTo(navController.graph.startDestinationId) { inclusive = false }
            launchSingleTop = true
        }
    }

    val irAInicio: () -> Unit = {
        navController.navigate("delivery?screen=Inicio") {
            popUpTo(navController.graph.startDestinationId) { inclusive = false }
            launchSingleTop = true
        }
    }

    fun finalizarVentaProceso(fotoPath: String? = null, motivo: String? = null) {
        val esNoVenta = !motivo.isNullOrBlank()
        ventaViewModel.procesarVenta(
            clienteId = cliente?.id ?: "", 
            clienteNombre = cliente?.nombreNegocio ?: "Negocio", 
            clienteFotoUrl = cliente?.fotografiaUrl, 
            metodoPago = "Efectivo",
            rutaId = cliente?.rutaId,
            rutaNombre = cliente?.rutaId, 
            fotoEvidenciaUrl = fotoPath,
            motivoVisita = motivo
        ) { exito, msg, idDeVentaGenerado ->
            scope.launch {
                if (exito) {
                    ultimoMotivoRegistrado = motivo
                    showSuccessScreen = true
                    // Solo imprimir ticket cuando es una venta real con productos (nunca en visitas sin venta)
                    val productosAImprimir = uiState.productosEnCarrito.filter { it.cantidad > 0 }
                    if (!esNoVenta && impresoraBluetooth != null && uiState.totalVenta > 0.0 && productosAImprimir.isNotEmpty()) {
                        scope.launch(Dispatchers.IO) {
                            try {
                                ImprimirTicket58mmCompleto(
                                    device = impresoraBluetooth,
                                    context = context,
                                    logoDrawableId = R.drawable.logo,
                                    cliente = cliente?.nombreNegocio ?: "Negocio",
                                    productos = productosAImprimir,
                                    ventaId = idDeVentaGenerado,
                                    fechaVenta = Date(),
                                    totalVenta = uiState.totalVenta,
                                    vendedorNombre = nombreVendedor,
                                    metodoPago = "Efectivo"
                                )
                            } catch (e: Exception) {
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(context, "Error al imprimir: ${e.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                    kotlinx.coroutines.delay(1800)
                    navegarARuta()
                } else {
                    snackbarHostState.showSnackbar(msg)
                }
            }
        }
    }

    val launcherPermisoCamara = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            mostrarCamaraEvidencia = true
        } else {
            motivoPendiente = null
            mostrarCamaraEvidencia = false
            scope.launch {
                snackbarHostState.showSnackbar("Se requiere permiso de cámara para tomar la foto de evidencia obligatoria.")
            }
        }
    }

    fun iniciarFlujoEvidenciaObligatoria(motivo: String?) {
        motivoPendiente = motivo
        val tienePermiso = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (tienePermiso) {
            mostrarCamaraEvidencia = true
        } else {
            launcherPermisoCamara.launch(Manifest.permission.CAMERA)
        }
    }

    LaunchedEffect(Unit) {
        val usuario = repoUsuario.obtenerUsuarioActual()
        nombreVendedor = usuario?.nombre ?: FirebaseAuth.getInstance().currentUser?.displayName ?: "Vendedor"
    }

    LaunchedEffect(clienteId) {
        if (!isPreview) {
            cliente = repository?.obtenerClientesLocalPorId(clienteId)
            ventaViewModel.verificarRutaAsignadaLocal(FirebaseAuth.getInstance().currentUser?.uid ?: "")
            ventaViewModel.precargarUltimaVenta(clienteId)
            cliente?.let { 
                ventaViewModel.monitorearGeocerca(it.ubicacionLat, it.ubicacionLon, it.id)
            }
        }
    }

    val isDark = ThemeConfig.isActuallyDark

    DeliveryTheme(darkTheme = isDark) {
        PantallaVentasContent(
            uiState = uiState,
            cliente = cliente,
            showSuccess = showSuccessScreen,
            motivoRegistrado = ultimoMotivoRegistrado,
            onBack = handleBack,
            onIrAInicio = irAInicio,
            onIniciarRuta = { mostrarConfirmarInicioJornada = true },
            onSearchQueryChanged = { ventaViewModel.onSearchQueryChanged(it) },
            onSumar = { p -> 
                if (p.cantidad < p.cantidadDisponible) {
                    ventaViewModel.actualizarCantidad(p.id, p.cantidad + 1) 
                } else {
                    val ahora = System.currentTimeMillis()
                    if (ahora - ultimoAvisoStock > 2500) { 
                        scope.launch {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            snackbarHostState.showSnackbar(
                                message = "Stock insuficiente: ${p.cantidadDisponible} disponibles",
                                duration = SnackbarDuration.Short
                            )
                        }
                        ultimoAvisoStock = ahora
                    }
                }
            },
            onRestar = { p -> 
                if (p.cantidad > 0) ventaViewModel.actualizarCantidad(p.id, p.cantidad - 1) 
            },
            onEditManual = { productoParaEditarManual = it }, // 🔥 PASAR CALLBACK
            onToggleConsolidado = { ventaViewModel.toggleModoConsolidado() },
            onLimpiarCarrito = { ventaViewModel.limpiarCarrito() },
            onFinalizar = { motivo ->
                val esNoVenta = !motivo.isNullOrBlank()
                // Fotografía SIEMPRE obligatoria en todos los motivos de No Venta (incluyendo Admin)
                val requiereFoto = esNoVenta || (uiState.requiereFotoEvidencia && isAdminOverride != true)
                if (requiereFoto) {
                    iniciarFlujoEvidenciaObligatoria(motivo)
                } else {
                    finalizarVentaProceso(motivo = motivo)
                }
            },
            onSeleccionarPerfil = { ventaViewModel.seleccionarPerfil(it) },
            onVerImagenFull = { showImageFull = true },
            onVerHistorial = {
                cliente?.let { c ->
                    val ruta = if (isAdminOverride != null) {
                        "historial_cliente/${c.id}?isAdminOverride=$isAdminOverride"
                    } else {
                        "historial_cliente/${c.id}"
                    }
                    navController.navigate(ruta)
                }
            },
            snackbarHostState = snackbarHostState
        )

        if (showImageFull && cliente != null) {
            Dialog(
                onDismissRequest = { showImageFull = false },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                    AsyncImage(
                        model = cliente!!.fotografiaUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().blur(40.dp).graphicsLayer { alpha = 0.5f }
                    )

                    var scale by remember { mutableStateOf(1f) }
                    var offsetX by remember { mutableStateOf(0f) }
                    var offsetY by remember { mutableStateOf(0f) }

                    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
                        scale = (scale * zoomChange).coerceIn(1f, 5f)
                        offsetX += panChange.x
                        offsetY += panChange.y
                    }

                    AsyncImage(
                        model = cliente!!.fotografiaUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offsetX
                                translationY = offsetY
                            }
                            .transformable(state = transformState)
                    )

                    IconButton(
                        onClick = { showImageFull = false },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(24.dp)
                            .size(48.dp)
                            .background(Color.Black.copy(0.4f), CircleShape)
                    ) {
                        Icon(Icons.Default.Close, null, tint = Color.White)
                    }
                    
                    if (scale == 1f) {
                        Text(
                            "Pizca para acercar",
                            color = Color.White.copy(0.7f),
                            fontSize = 12.sp,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp)
                        )
                    }
                }
            }
        }

        if (mostrarCamaraEvidencia) {
            DialogoCamaraEvidencia(
                clienteNombre = cliente?.nombreNegocio ?: "Negocio",
                vendedorNombre = nombreVendedor,
                motivoVisita = motivoPendiente,
                distanciaMetros = uiState.distanciaAlClienteMetros,
                onDismiss = {
                    val motivoCancelado = motivoPendiente
                    mostrarCamaraEvidencia = false
                    motivoPendiente = null
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(
                            message = if (!motivoCancelado.isNullOrBlank()) {
                                "Fotografía obligatoria: debes tomar la evidencia para registrar \"$motivoCancelado\"."
                            } else {
                                "Foto de evidencia obligatoria: debes tomar la fotografía para continuar."
                            },
                            duration = SnackbarDuration.Long
                        )
                    }
                },
                onConfirmarFoto = { pathFinal ->
                    val motivoFinal = motivoPendiente
                    mostrarCamaraEvidencia = false
                    motivoPendiente = null
                    finalizarVentaProceso(fotoPath = pathFinal, motivo = motivoFinal)
                }
            )
        }

        if (uiState.estaProcesando) { 
            Box(Modifier.fillMaxSize().background(Color.Black.copy(0.2f)).zIndex(100f), Alignment.Center) { 
                CircularProgressIndicator(color = DelisaRed) 
            } 
        }

        // 🔥 DIÁLOGO DE EDICIÓN MANUAL DE CANTIDAD
        productoParaEditarManual?.let { producto ->
            DialogoCantidadManual(
                producto = producto,
                onDismiss = { productoParaEditarManual = null },
                onConfirm = { nuevaCantidad ->
                    ventaViewModel.actualizarCantidad(producto.id, nuevaCantidad)
                    productoParaEditarManual = null
                }
            )
        }

        // 🔥 DIÁLOGO PARA INICIAR JORNADA DIRECTAMENTE DESDE VENTAS
        if (mostrarConfirmarInicioJornada) {
            AlertDialog(
                onDismissRequest = { mostrarConfirmarInicioJornada = false },
                containerColor = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(24.dp),
                icon = {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .background(DelisaRed.copy(alpha = 0.12f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.LocalShipping,
                            contentDescription = null,
                            tint = DelisaRed,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                },
                title = {
                    Text(
                        text = "¿Iniciar jornada del día?",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                text = {
                    Text(
                        text = "Al iniciar tu jornada se registrará la hora de salida de tu ruta y se habilitará la toma de pedidos y venta de productos.",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        lineHeight = 20.sp,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { mostrarConfirmarInicioJornada = false },
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                        ) {
                            Text(
                                "CANCELAR",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }

                        Button(
                            onClick = {
                                mostrarConfirmarInicioJornada = false
                                ventaViewModel.iniciarJornadaDirecta { _, msg ->
                                    scope.launch {
                                        snackbarHostState.showSnackbar(msg)
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                "INICIAR",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                    }
                },
                dismissButton = null
            )
        }
    }
}

@Composable
fun PantallaVentasContent(
    uiState: VentaUiState, 
    cliente: ClienteEntity?, 
    showSuccess: Boolean = false,
    motivoRegistrado: String? = null,
    onBack: () -> Unit, 
    onIrAInicio: () -> Unit = {},
    onIniciarRuta: () -> Unit = {},
    onSearchQueryChanged: (String) -> Unit,
    onSumar: (Plantilla_Producto) -> Unit, 
    onRestar: (Plantilla_Producto) -> Unit, 
    onEditManual: (Plantilla_Producto) -> Unit, // 🔥 NUEVO
    onToggleConsolidado: () -> Unit,
    onLimpiarCarrito: () -> Unit,
    onVerImagenFull: () -> Unit,
    onSeleccionarPerfil: (PerfilVenta) -> Unit,
    onFinalizar: (String?) -> Unit, 
    snackbarHostState: SnackbarHostState,
    onVerHistorial: () -> Unit
) {
    val formatoMoneda = NumberFormat.getCurrencyInstance(Locale("es", "MX"))
    val haptic = LocalHapticFeedback.current
    var mostrarConfirm by remember { mutableStateOf(false) }
    var mostrarMotivos by remember { mutableStateOf(false) }
    
    val listState = rememberLazyListState()
    var textFieldValue by remember { mutableStateOf(TextFieldValue(uiState.searchQuery)) }
    var yaScrolledPrecarga by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.perfilSeleccionado, uiState.searchQuery) {
        if (uiState.productosEnCarrito.isNotEmpty()) {
            listState.animateScrollToItem(0)
        }
    }

    LaunchedEffect(uiState.cantidades) {
        if (uiState.cantidades.isNotEmpty() && !yaScrolledPrecarga) {
            listState.animateScrollToItem(0)
            yaScrolledPrecarga = true
        }
        if (uiState.cantidades.isEmpty()) {
            yaScrolledPrecarga = false
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = { 
                AnimatedVisibility(
                    visible = uiState.enRuta,
                    enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                    exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
                ) {
                    CardTotalVentaPro(
                        total = uiState.totalVenta, 
                        formato = formatoMoneda, 
                        subtotales = uiState.subtotalesPorPerfil,
                        modoConsolidado = uiState.modoConsolidado,
                        onFinalizar = { 
                            if (uiState.totalVenta > 0) mostrarConfirm = true 
                            else mostrarMotivos = true
                        }
                    )
                }
            }
        ) { padding ->
            Column(modifier = Modifier.padding(padding)) {
                ModernSalesHeader(
                    cliente = cliente, 
                    distanciaMetros = uiState.distanciaAlClienteMetros,
                    estaEnRango = uiState.estaEnRango,
                    estadoGeocerca = uiState.estadoGeocerca,
                    precisionMetros = uiState.precisionGpsMetros,
                    tiempoPermanenciaSeg = uiState.tiempoPermanenciaSeg,
                    onBack = onBack,
                    onImageClick = onVerImagenFull,
                    onVerHistorial = onVerHistorial
                )

                if (uiState.enRuta) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            PerfilVentaSelector(
                                perfiles = uiState.perfilesDisponibles,
                                seleccionado = uiState.perfilSeleccionado,
                                onSeleccionar = onSeleccionarPerfil,
                                siempreMostrar = true // 🔥 Forzar visibilidad
                            )
                        }
                        
                        val consolidadoBg by animateColorAsState(
                            targetValue = if (uiState.modoConsolidado) DelisaRed else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            animationSpec = tween(180),
                            label = "consolidadoBg"
                        )
                        val consolidadoBorder by animateColorAsState(
                            targetValue = if (uiState.modoConsolidado) DelisaRed else MaterialTheme.colorScheme.outline.copy(alpha = 0.1f),
                            animationSpec = tween(180),
                            label = "consolidadoBorder"
                        )
                        val consolidadoScale by animateFloatAsState(
                            targetValue = if (uiState.modoConsolidado) 1.04f else 1f,
                            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                            label = "consolidadoScale"
                        )
                        Surface(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onToggleConsolidado()
                            },
                            modifier = Modifier
                                .padding(start = 8.dp, top = 6.dp)
                                .size(44.dp)
                                .graphicsLayer {
                                    scaleX = consolidadoScale
                                    scaleY = consolidadoScale
                                },
                            shape = RoundedCornerShape(12.dp),
                            color = consolidadoBg,
                            border = BorderStroke(1.dp, consolidadoBorder)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                AnimatedContent(
                                    targetState = uiState.modoConsolidado,
                                    transitionSpec = {
                                        (scaleIn(initialScale = 0.75f, animationSpec = tween(140)) + fadeIn(tween(140)))
                                            .togetherWith(scaleOut(targetScale = 0.75f, animationSpec = tween(100)) + fadeOut(tween(100)))
                                    },
                                    label = "consolidadoIcon"
                                ) { activo ->
                                    Icon(
                                        imageVector = if (activo) Icons.Default.LibraryAddCheck else Icons.Default.LibraryAdd,
                                        contentDescription = "Modo Consolidado",
                                        tint = if (activo) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                    
                    SearchBarVentas(
                        value = textFieldValue, 
                        onValueChange = {
                            textFieldValue = it
                            onSearchQueryChanged(it.text)
                        }
                    )
                }

                if (!uiState.enRuta) {
                    JornadaNoIniciadaView(
                        onIrAInicio = onIrAInicio,
                        onIniciarRuta = onIniciarRuta
                    )
                } else {
                    Crossfade(
                        targetState = uiState.estadoRuta is EstadoRuta.Cargando,
                        animationSpec = tween(220),
                        label = "ventasCatalogoCrossfade"
                    ) { cargando ->
                        if (cargando) {
                            VentasCatalogoSkeleton()
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(bottom = 120.dp)
                            ) {
                                when (uiState.estadoRuta) {
                                    is EstadoRuta.Cargando -> Unit
                                    is EstadoRuta.ConRuta -> {
                                        if (uiState.productosEnCarrito.isEmpty()) {
                                            item { EmptyStateProductos(uiState.searchQuery.isNotEmpty()) }
                                        } else {
                                            val seleccionados = uiState.productosEnCarrito.filter { it.cantidad > 0 }
                                            val resto = uiState.productosEnCarrito.filter { it.cantidad == 0 }
                                            val mostrarHeaders = uiState.searchQuery.isBlank()

                                            if (mostrarHeaders && seleccionados.isNotEmpty()) {
                                                item { 
                                                    SeccionHeader(
                                                        titulo = "PRODUCTOS EN CARRITO",
                                                        onAction = onLimpiarCarrito
                                                    ) 
                                                }
                                                
                                                val seleccionadosPorCategoria = seleccionados.groupBy { it.categoria }
                                                seleccionadosPorCategoria.forEach { (cat, prods) ->
                                                    item(key = "header_sel_$cat") {
                                                        Text(
                                                            text = cat.uppercase(),
                                                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                                                            fontSize = 9.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = DelisaRed.copy(alpha = 0.6f)
                                                        )
                                                    }
                                                    items(prods, key = { p -> "sel_${p.id}" }) { producto ->
                                                        ItemVentaProductoModerno(
                                                            producto = producto, 
                                                            formato = formatoMoneda, 
                                                            onSumar = { onSumar(producto) }, 
                                                            onRestar = { onRestar(producto) },
                                                            onEditManual = { onEditManual(producto) }
                                                        )
                                                    }
                                                }
                                                
                                                if (resto.isNotEmpty()) {
                                                    item { Spacer(Modifier.height(16.dp)) }
                                                    item { SeccionHeader("CATÁLOGO DISPONIBLE") }
                                                }
                                            }

                                            val baseLista = if (mostrarHeaders) resto else uiState.productosEnCarrito
                                            
                                            if (mostrarHeaders) {
                                                val porCategoria = baseLista.groupBy { it.categoria }
                                                porCategoria.forEach { (cat, prods) ->
                                                    item(key = "header_$cat") {
                                                        SeccionHeader(titulo = cat.uppercase())
                                                    }
                                                    items(prods, key = { p -> p.id }) { producto ->
                                                        ItemVentaProductoModerno(
                                                            producto = producto, 
                                                            formato = formatoMoneda, 
                                                            onSumar = { onSumar(producto) }, 
                                                            onRestar = { onRestar(producto) },
                                                            onEditManual = { onEditManual(producto) }
                                                        )
                                                    }
                                                }
                                            } else {
                                                items(baseLista, key = { p -> p.id }) { producto ->
                                                    ItemVentaProductoModerno(
                                                        producto = producto, 
                                                        formato = formatoMoneda, 
                                                        onSumar = { onSumar(producto) }, 
                                                        onRestar = { onRestar(producto) },
                                                        onEditManual = { onEditManual(producto) }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    else -> item { 
                                        Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                                            Text("Inventario no disponible", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        SuccessOverlay(show = showSuccess, motivoRegistrado = motivoRegistrado)
    }
    
    if (mostrarConfirm) { 
        val notaEvidencia = if (uiState.requiereFotoEvidencia) {
            "\n\n📸 Se requerirá fotografía obligatoria de evidencia (fuera de rango o sin GPS)."
        } else ""
        DialogoConfirmacion(
            titulo = "CONFIRMAR COBRO", 
            mensaje = "${cliente?.nombreNegocio}\nVenta por ${formatoMoneda.format(uiState.totalVenta)}$notaEvidencia",
            onConfirmar = { mostrarConfirm = false; onFinalizar(null) }, 
            onCancelar = { mostrarConfirm = false }
        ) 
    }

    if (mostrarMotivos) {
        MotivoNoVentaDialog(
            onDismiss = { mostrarMotivos = false },
            onSelect = { motivo ->
                mostrarMotivos = false
                onFinalizar(motivo)
            }
        )
    }
}

@Composable
fun SuccessOverlay(show: Boolean, motivoRegistrado: String? = null) {
    val esNoVenta = !motivoRegistrado.isNullOrBlank()
    val accentColor = if (esNoVenta) WarningOrange else DelisaGreenDark
    val bgCircleColor = if (esNoVenta) WarningOrange.copy(alpha = 0.14f) else DelisaGreen.copy(alpha = 0.1f)

    AnimatedVisibility(
        visible = show,
        enter = fadeIn(tween(220)) + scaleIn(initialScale = 0.94f, animationSpec = tween(220)),
        exit = fadeOut(tween(180)),
        modifier = Modifier.zIndex(200f)
    ) {
        var started by remember { mutableStateOf(false) }
        LaunchedEffect(show) {
            if (show) started = true
        }
        val ringScale by animateFloatAsState(
            targetValue = if (started) 1.65f else 0.7f,
            animationSpec = tween(750, easing = FastOutSlowInEasing),
            label = "successRingScale"
        )
        val ringAlpha by animateFloatAsState(
            targetValue = if (started) 0f else 0.45f,
            animationSpec = tween(750, easing = LinearOutSlowInEasing),
            label = "successRingAlpha"
        )
        val textAlpha by animateFloatAsState(
            targetValue = if (started) 1f else 0f,
            animationSpec = tween(320, delayMillis = 120),
            label = "successTextAlpha"
        )
        val textOffset by animateFloatAsState(
            targetValue = if (started) 0f else 18f,
            animationSpec = tween(320, delayMillis = 120, easing = FastOutSlowInEasing),
            label = "successTextOffset"
        )

        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 24.dp)
            ) {
                val scale by animateFloatAsState(
                    targetValue = if (show) 1.2f else 0.8f,
                    animationSpec = spring(dampingRatio = 0.4f, stiffness = Spring.StiffnessLow),
                    label = "successScale"
                )
                Box(contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(120.dp)
                            .graphicsLayer {
                                scaleX = ringScale
                                scaleY = ringScale
                                alpha = ringAlpha
                            }
                            .border(3.dp, accentColor, CircleShape)
                    )
                    Surface(
                        modifier = Modifier.size(120.dp).graphicsLayer { scaleX = scale; scaleY = scale },
                        shape = CircleShape,
                        color = bgCircleColor
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (esNoVenta) Icons.AutoMirrored.Rounded.FactCheck else Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(76.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.graphicsLayer {
                        alpha = textAlpha
                        translationY = textOffset
                    }
                ) {
                    Text(
                        text = if (esNoVenta) "¡VISITA REGISTRADA!" else "¡VENTA EXITOSA!",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    if (esNoVenta) {
                        Spacer(Modifier.height(6.dp))
                        Surface(
                            color = WarningOrange.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = "Motivo: $motivoRegistrado",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = WarningOrange,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("Redirigiendo a tu ruta...", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
fun MotivoNoVentaDialog(
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    var mostrarCampoOtro by remember { mutableStateOf(false) }
    var detalleOtro by remember { mutableStateOf("") }
    var errorOtro by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .background(WarningOrange.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.StoreMallDirectory, null, tint = WarningOrange, modifier = Modifier.size(28.dp))
            }
        },
        title = {
            Text(
                text = "MOTIVO DE NO VENTA",
                fontWeight = FontWeight.Black,
                fontSize = 18.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    color = DelisaRed.copy(alpha = 0.09f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DelisaRed.copy(alpha = 0.22f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.PhotoCamera, null, tint = DelisaRed, modifier = Modifier.size(16.dp))
                        Text(
                            text = "Se solicitará fotografía obligatoria al continuar.",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = DelisaRed,
                            lineHeight = 15.sp
                        )
                    }
                }

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(MOTIVOS_NO_VENTA_OFICIALES) { opcion ->
                        val seleccionadoOtro = opcion.requiereDetalle && mostrarCampoOtro
                        Surface(
                            onClick = {
                                if (opcion.requiereDetalle) {
                                    mostrarCampoOtro = !mostrarCampoOtro
                                    errorOtro = null
                                } else {
                                    onSelect(opcion.titulo)
                                }
                            },
                            color = if (seleccionadoOtro) {
                                WarningOrange.copy(alpha = 0.14f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            },
                            shape = RoundedCornerShape(14.dp),
                            border = if (seleccionadoOtro) BorderStroke(1.5.dp, WarningOrange) else null,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .background(
                                            if (seleccionadoOtro) WarningOrange.copy(alpha = 0.2f) else DelisaRed.copy(alpha = 0.1f),
                                            CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = opcion.icono,
                                        contentDescription = null,
                                        tint = if (seleccionadoOtro) WarningOrange else DelisaRed,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = opcion.titulo,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontSize = 13.5.sp
                                    )
                                    Text(
                                        text = opcion.subtitulo,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 11.sp,
                                        lineHeight = 14.sp
                                    )
                                }
                                Icon(
                                    imageVector = if (opcion.requiereDetalle) {
                                        if (mostrarCampoOtro) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore
                                    } else {
                                        Icons.Rounded.PhotoCamera
                                    },
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        if (seleccionadoOtro) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp, bottom = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = detalleOtro,
                                    onValueChange = {
                                        if (it.length <= 120) {
                                            detalleOtro = it
                                            errorOtro = null
                                        }
                                    },
                                    label = { Text("Especifica el motivo (obligatorio)", fontSize = 12.sp) },
                                    placeholder = { Text("Ej. Cerrado por remodelación, cambio de dueño...", fontSize = 12.sp) },
                                    isError = errorOtro != null,
                                    supportingText = {
                                        val txt = errorOtro ?: "${detalleOtro.trim().length}/120 caracteres (mín. 5)"
                                        Text(txt, fontSize = 11.sp)
                                    },
                                    minLines = 2,
                                    maxLines = 3,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = {
                                        val limpio = detalleOtro.trim().replace(Regex("\\s+"), " ")
                                        if (limpio.length < 5) {
                                            errorOtro = "Escribe al menos 5 caracteres para explicar el motivo."
                                        } else {
                                            onSelect("Otro: $limpio")
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(44.dp)
                                ) {
                                    Icon(Icons.Rounded.PhotoCamera, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("TOMAR FOTO Y CONTINUAR", color = Color.White, fontWeight = FontWeight.Black, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
            }
        },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(28.dp)
    )
}

@Composable
fun JornadaNoIniciadaView(
    onIrAInicio: () -> Unit,
    onIniciarRuta: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }

    val cardAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(260),
        label = "jornadaCardAlpha"
    )
    val cardScale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.94f,
        animationSpec = tween(260, easing = FastOutSlowInEasing),
        label = "jornadaCardScale"
    )

    val btnInteraction = remember { MutableInteractionSource() }
    val btnPressed by btnInteraction.collectIsPressedAsState()
    val btnScale by animateFloatAsState(
        targetValue = if (btnPressed) 0.97f else 1f,
        animationSpec = tween(90),
        label = "iniciarRutaBtnScale"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 24.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    alpha = cardAlpha
                    scaleX = cardScale
                    scaleY = cardScale
                }
                .shadow(elevation = 6.dp, shape = RoundedCornerShape(24.dp)),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Icono representativo con pulso aislado
                JornadaTruckBadge()

                Spacer(Modifier.height(16.dp))

                // Etiqueta de estado
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = DelisaRed.copy(alpha = 0.10f)
                ) {
                    Text(
                        text = "VENTAS BLOQUEADAS TEMPORALMENTE",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        color = DelisaRed,
                        letterSpacing = 0.5.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }

                Spacer(Modifier.height(12.dp))

                // Título
                Text(
                    text = "Jornada No Iniciada",
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(8.dp))

                // Explicación
                Text(
                    text = "Para levantar pedidos, consultar el stock del almacén móvil y registrar cobros, es indispensable iniciar tu ruta del día.",
                    fontSize = 13.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    lineHeight = 19.sp
                )

                Spacer(Modifier.height(20.dp))

                // Beneficios / Razones del bloqueo
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.08f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        GuiaItemRow(
                            icon = Icons.Rounded.Navigation,
                            titulo = "Geolocalización activa",
                            descripcion = "Sincroniza tus visitas y tiempos de recorrido en ruta."
                        )
                        GuiaItemRow(
                            icon = Icons.Rounded.Inventory2,
                            titulo = "Control de inventario",
                            descripcion = "Descarga stock de tu unidad móvil en tiempo real."
                        )
                        GuiaItemRow(
                            icon = Icons.AutoMirrored.Filled.ReceiptLong,
                            titulo = "Emisión de tickets",
                            descripcion = "Habilita cobranza y comprobantes para tus clientes."
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))

                // Botón principal: Iniciar ruta directamente
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onIniciarRuta()
                    },
                    interactionSource = btnInteraction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .graphicsLayer {
                            scaleX = btnScale
                            scaleY = btnScale
                        },
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                    shape = RoundedCornerShape(14.dp),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 3.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "INICIAR RUTA AHORA",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }

                Spacer(Modifier.height(10.dp))

                // Botón secundario: Regresar al centro de control
                OutlinedButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onIrAInicio()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Dashboard,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "IR AL CENTRO DE CONTROL",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun JornadaTruckBadge() {
    val infiniteTransition = rememberInfiniteTransition(label = "jornadaTruckPulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "jornadaPulseScale"
    )
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "jornadaPulseAlpha"
    )

    Box(contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(80.dp)
                .graphicsLayer {
                    scaleX = pulseScale
                    scaleY = pulseScale
                    alpha = pulseAlpha
                }
                .border(2.dp, DelisaRed, CircleShape)
        )
        Box(
            modifier = Modifier
                .size(80.dp)
                .background(DelisaRed.copy(alpha = 0.10f), CircleShape)
                .border(1.5.dp, DelisaRed.copy(alpha = 0.25f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.LocalShipping,
                contentDescription = "Ruta no iniciada",
                tint = DelisaRed,
                modifier = Modifier.size(42.dp)
            )
        }
    }
}

@Composable
private fun GuiaItemRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    titulo: String,
    descripcion: String
) {
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(26.dp)
                .background(DelisaRed.copy(alpha = 0.12f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = DelisaRed,
                modifier = Modifier.size(15.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = titulo,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = descripcion,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 15.sp
            )
        }
    }
}

@Composable
fun ModernSalesHeader(
    cliente: ClienteEntity?,
    distanciaMetros: Float,
    estaEnRango: Boolean,
    estadoGeocerca: EstadoGeocerca = if (estaEnRango) EstadoGeocerca.DENTRO_RANGO else EstadoGeocerca.FUERA_RANGO,
    precisionMetros: Float = -1f,
    tiempoPermanenciaSeg: Long = 0L,
    onBack: () -> Unit,
    onImageClick: () -> Unit,
    onVerHistorial: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val imageInteraction = remember { MutableInteractionSource() }
    val imagePressed by imageInteraction.collectIsPressedAsState()
    val imageScale by animateFloatAsState(
        targetValue = if (imagePressed) 0.94f else 1f,
        animationSpec = tween(90),
        label = "clientePhotoScale"
    )

    Surface(
        modifier = Modifier.fillMaxWidth(), 
        color = MaterialTheme.colorScheme.surface, 
        shadowElevation = 2.dp, 
        shape = RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)
    ) {
        Row(
            modifier = Modifier
                .padding(start = 8.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)
                .fillMaxWidth(), 
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onBack()
            }) { 
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = DelisaRed) 
            }
            
            Column(Modifier.weight(1f)) {
                Text(
                    text = cliente?.nombreNegocio ?: "Cargando...", 
                    style = MaterialTheme.typography.titleLarge, 
                    fontWeight = FontWeight.Black, 
                    color = MaterialTheme.colorScheme.onSurface, 
                    maxLines = 1, 
                    overflow = TextOverflow.Ellipsis
                )
                
                Text(
                    text = cliente?.nombreDueno ?: "Titular no registrado", 
                    style = MaterialTheme.typography.bodySmall, 
                    color = MaterialTheme.colorScheme.onSurfaceVariant, 
                    fontWeight = FontWeight.Medium
                )

                if (cliente != null) {
                    Spacer(Modifier.height(6.dp))
                    val targetBg = when (estadoGeocerca) {
                        EstadoGeocerca.DENTRO_RANGO -> DelisaGreen.copy(alpha = 0.12f)
                        EstadoGeocerca.VALIDANDO -> WarningOrange.copy(alpha = 0.12f)
                        EstadoGeocerca.SIN_GPS -> WarningOrange.copy(alpha = 0.16f)
                        EstadoGeocerca.FUERA_RANGO, EstadoGeocerca.UBICACION_SIMULADA -> MaterialTheme.colorScheme.errorContainer
                    }
                    val targetText = when (estadoGeocerca) {
                        EstadoGeocerca.DENTRO_RANGO -> DelisaGreenDark
                        EstadoGeocerca.VALIDANDO, EstadoGeocerca.SIN_GPS -> WarningOrange
                        EstadoGeocerca.FUERA_RANGO, EstadoGeocerca.UBICACION_SIMULADA -> DelisaRed
                    }
                    val rangoBg by animateColorAsState(targetValue = targetBg, animationSpec = tween(250), label = "rangoBg")
                    val rangoText by animateColorAsState(targetValue = targetText, animationSpec = tween(250), label = "rangoText")

                    val distTexto = if (distanciaMetros >= 0f) {
                        if (distanciaMetros < 1000f) "${distanciaMetros.toInt()}m"
                        else String.format(Locale.US, "%.1f km", distanciaMetros / 1000f)
                    } else ""
                    val accTexto = if (precisionMetros > 0f) " ±${precisionMetros.toInt()}m" else ""
                    val permTexto = if (tiempoPermanenciaSeg >= 60L) " • ✓ ${tiempoPermanenciaSeg}s"
                                    else if (tiempoPermanenciaSeg > 0L) " • ${tiempoPermanenciaSeg}s"
                                    else ""

                    val textoEstado = when (estadoGeocerca) {
                        EstadoGeocerca.DENTRO_RANGO ->
                            if (distTexto.isNotEmpty()) "DENTRO DEL RANGO ($distTexto$accTexto)$permTexto"
                            else "DENTRO DEL RANGO$permTexto"
                        EstadoGeocerca.FUERA_RANGO ->
                            "FUERA DE RANGO ($distTexto) • FOTO OBLIGATORIA"
                        EstadoGeocerca.SIN_GPS ->
                            "SIN SEÑAL GPS • FOTO OBLIGATORIA"
                        EstadoGeocerca.UBICACION_SIMULADA ->
                            "GPS SIMULADO • FOTO OBLIGATORIA"
                        EstadoGeocerca.VALIDANDO ->
                            "VALIDANDO GPS... • FOTO REQUERIDA"
                    }

                    Surface(
                        color = rangoBg,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.wrapContentWidth().animateContentSize(tween(180))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            GeocercaStatusDot(
                                estaEnRango = estadoGeocerca == EstadoGeocerca.DENTRO_RANGO,
                                colorOverride = rangoText
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = textoEstado,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Black,
                                color = rangoText,
                                letterSpacing = 0.2.sp,
                                maxLines = 2
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                AsyncImage(
                    model = cliente?.fotografiaUrl, 
                    placeholder = painterResource(R.drawable.repartidor), 
                    error = painterResource(R.drawable.repartidor), 
                    contentDescription = null, 
                    modifier = Modifier
                        .size(64.dp)
                        .graphicsLayer {
                            scaleX = imageScale
                            scaleY = imageScale
                        }
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f), RoundedCornerShape(16.dp))
                        .clickable(
                            interactionSource = imageInteraction,
                            indication = null
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onImageClick()
                        }, 
                    contentScale = ContentScale.Crop
                )

                Surface(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onVerHistorial()
                    },
                    color = DelisaRed.copy(alpha = 0.08f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                            contentDescription = null, 
                            tint = DelisaRed,
                            modifier = Modifier.size(11.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("HISTORIAL", fontSize = 8.sp, fontWeight = FontWeight.Black, color = DelisaRed)
                    }
                }
            }
        }
    }
}

@Composable
private fun GeocercaStatusDot(estaEnRango: Boolean, colorOverride: Color? = null) {
    val dotColor by animateColorAsState(
        targetValue = colorOverride ?: if (estaEnRango) DelisaGreenDark else DelisaRed,
        animationSpec = tween(250),
        label = "geocercaDotColor"
    )
    val infiniteTransition = rememberInfiniteTransition(label = "geocercaPulse")
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "geocercaDotPulse"
    )
    Box(
        modifier = Modifier
            .size(6.dp)
            .graphicsLayer {
                scaleX = pulse
                scaleY = pulse
            }
            .background(dotColor, CircleShape)
    )
}

@Composable
fun ItemVentaProductoModerno(
    producto: Plantilla_Producto, 
    formato: NumberFormat, 
    onSumar: () -> Unit, 
    onRestar: () -> Unit,
    onEditManual: () -> Unit // 🔥 NUEVO: Callback para edición numérica
) {
    val haptic = LocalHapticFeedback.current
    val enCarrito = producto.cantidad > 0
    val scale by animateFloatAsState(targetValue = if (enCarrito) 1.02f else 1f, animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow), label = "scale")
    val elevation by animateDpAsState(targetValue = if (enCarrito) 6.dp else 1.dp, animationSpec = tween(160), label = "elevation")
    val borderColor by animateColorAsState(
        targetValue = if (enCarrito) DelisaRed.copy(alpha = 0.5f) else Color.Transparent,
        animationSpec = tween(160),
        label = "cardBorderColor"
    )

    val addInteraction = remember { MutableInteractionSource() }
    val addPressed by addInteraction.collectIsPressedAsState()
    val addScale by animateFloatAsState(
        targetValue = if (addPressed) 0.86f else 1f,
        animationSpec = tween(80),
        label = "addScale"
    )

    val removeInteraction = remember { MutableInteractionSource() }
    val removePressed by removeInteraction.collectIsPressedAsState()
    val removeScale by animateFloatAsState(
        targetValue = if (removePressed && enCarrito) 0.86f else 1f,
        animationSpec = tween(80),
        label = "removeScale"
    )

    // Sacudida rápida cuando se intenta sumar más allá del stock disponible
    val stockShakeOffset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(elevation, RoundedCornerShape(24.dp)), 
        shape = RoundedCornerShape(24.dp), 
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), 
        border = if (enCarrito) BorderStroke(1.5.dp, borderColor) else null
    ) {
        Box {
            androidx.compose.animation.AnimatedVisibility(
                visible = enCarrito,
                enter = fadeIn(tween(150)) + expandHorizontally(tween(150)),
                exit = fadeOut(tween(120)) + shrinkHorizontally(tween(120)),
                modifier = Modifier.align(Alignment.CenterStart).fillMaxHeight()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(6.dp)
                        .background(
                            brush = Brush.verticalGradient(listOf(DelisaRed, DelisaRedDark)),
                            shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp)
                        )
                )
            }
            Row(modifier = Modifier.padding(12.dp).padding(start = if (enCarrito) 8.dp else 0.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    AsyncImage(model = producto.imagenUrl, placeholder = painterResource(R.drawable.repartidor), error = painterResource(R.drawable.repartidor), contentDescription = null, modifier = Modifier.size(90.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentScale = ContentScale.Crop)
                    androidx.compose.animation.AnimatedVisibility(
                        visible = enCarrito,
                        enter = scaleIn(
                            initialScale = 0.5f,
                            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
                        ) + fadeIn(tween(120)),
                        exit = scaleOut(targetScale = 0.5f, animationSpec = tween(100)) + fadeOut(tween(100)),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .offset((-10).dp, (-10).dp)
                    ) {
                        // 🔥 CONTADOR ROJO CLICKABLE PARA EDICIÓN MANUAL
                        Surface(
                            color = DelisaRed, 
                            shape = CircleShape, 
                            modifier = Modifier
                                .size(42.dp)
                                .shadow(8.dp, CircleShape)
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onEditManual()
                                }, 
                            shadowElevation = 8.dp
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                AnimatedContent(
                                    targetState = producto.cantidad,
                                    transitionSpec = {
                                        if (targetState > initialState) {
                                            (slideInVertically(tween(110)) { -it / 2 } + fadeIn(tween(110)))
                                                .togetherWith(slideOutVertically(tween(90)) { it / 2 } + fadeOut(tween(90)))
                                        } else {
                                            (slideInVertically(tween(110)) { it / 2 } + fadeIn(tween(110)))
                                                .togetherWith(slideOutVertically(tween(90)) { -it / 2 } + fadeOut(tween(90)))
                                        }.using(SizeTransform(clip = false))
                                    },
                                    label = "cantidadBadgeAnim"
                                ) { cant ->
                                    Text(text = "$cant", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Black)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(text = producto.nombre, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, lineHeight = 20.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(text = "${formato.format(producto.precio)} / pza", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        color = if (producto.cantidadDisponible < 5) DelisaRed.copy(0.12f) else DelisaGreen.copy(0.1f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.graphicsLayer { translationX = stockShakeOffset.value }
                    ) {
                        Text(text = "${producto.cantidadDisponible} Disponibles", fontSize = 13.sp, fontWeight = FontWeight.Black, color = if (producto.cantidadDisponible < 5) DelisaRed else DelisaGreenDark, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    IconButton(
                        onClick = {
                            if (producto.cantidad < producto.cantidadDisponible) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            } else {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                scope.launch {
                                    stockShakeOffset.snapTo(0f)
                                    stockShakeOffset.animateTo(8f, tween(40))
                                    stockShakeOffset.animateTo(-8f, tween(40))
                                    stockShakeOffset.animateTo(5f, tween(35))
                                    stockShakeOffset.animateTo(0f, tween(35))
                                }
                            }
                            onSumar()
                        },
                        interactionSource = addInteraction,
                        modifier = Modifier
                            .size(44.dp)
                            .graphicsLayer { scaleX = addScale; scaleY = addScale }
                            .background(DelisaRed, RoundedCornerShape(12.dp))
                    ) { Icon(Icons.Default.Add, null, tint = Color.White, modifier = Modifier.size(24.dp)) }
                    IconButton(
                        onClick = {
                            if (enCarrito) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            onRestar()
                        },
                        enabled = enCarrito,
                        interactionSource = removeInteraction,
                        modifier = Modifier
                            .size(44.dp)
                            .graphicsLayer { scaleX = removeScale; scaleY = removeScale }
                            .background(if (enCarrito) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent, RoundedCornerShape(12.dp))
                    ) { Icon(Icons.Default.Remove, null, tint = if (enCarrito) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f), modifier = Modifier.size(24.dp)) }
                }
            }
        }
    }
}

@Composable
fun CardTotalVentaPro(total: Double, formato: NumberFormat, subtotales: Map<String, Double> = emptyMap(), modoConsolidado: Boolean = false, onFinalizar: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val esSoloVisita = total == 0.0
    val isDark = LocalIsDarkTheme.current

    val totalAnimado by animateFloatAsState(
        targetValue = total.toFloat(),
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "totalVentaOdometer"
    )
    val btnContainerColor by animateColorAsState(
        targetValue = if (esSoloVisita) MaterialTheme.colorScheme.onSurface else DelisaRed,
        animationSpec = tween(200),
        label = "btnTotalBg"
    )
    val btnContentColor by animateColorAsState(
        targetValue = if (esSoloVisita) MaterialTheme.colorScheme.surface else Color.White,
        animationSpec = tween(200),
        label = "btnTotalContent"
    )

    val ctaInteraction = remember { MutableInteractionSource() }
    val ctaPressed by ctaInteraction.collectIsPressedAsState()
    val ctaScale by animateFloatAsState(
        targetValue = if (ctaPressed) 0.97f else 1f,
        animationSpec = tween(85),
        label = "ctaScale"
    )

    // Brillo diagonal sutil en el botón de cobro cuando hay venta activa
    val sheenTransition = rememberInfiniteTransition(label = "ctaSheen")
    val sheenProgress by sheenTransition.animateFloat(
        initialValue = -0.3f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(2600, delayMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ctaSheenProgress"
    )
    
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 20.dp)
            .shadow(20.dp, RoundedCornerShape(24.dp)), 
        color = MaterialTheme.colorScheme.surface, 
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
    ) {
        Column(modifier = Modifier.padding(16.dp).animateContentSize(tween(200))) {
            if (modoConsolidado && subtotales.size > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    subtotales.entries.forEachIndexed { index, entry ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = entry.key.uppercase(), 
                                fontSize = 10.sp, 
                                fontWeight = FontWeight.Black, 
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = formato.format(entry.value), 
                                fontSize = 14.sp, 
                                fontWeight = FontWeight.ExtraBold, 
                                color = DelisaRed,
                                textAlign = TextAlign.Center
                            )
                        }
                        
                        if (index < subtotales.size - 1) {
                            VerticalDivider(
                                modifier = Modifier.height(24.dp), 
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(), 
                horizontalArrangement = Arrangement.SpaceBetween, 
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onFinalizar()
                    },
                    interactionSource = ctaInteraction,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = btnContainerColor, 
                        contentColor = btnContentColor
                    ), 
                    shape = RoundedCornerShape(16.dp), 
                    modifier = Modifier
                        .height(54.dp)
                        .weight(1f)
                        .graphicsLayer { scaleX = ctaScale; scaleY = ctaScale }
                        .clip(RoundedCornerShape(16.dp))
                        .drawWithContent {
                            drawContent()
                            if (!esSoloVisita && sheenProgress in -0.2f..1.4f) {
                                val startX = size.width * sheenProgress
                                drawRect(
                                    brush = Brush.linearGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            Color.White.copy(alpha = 0.16f),
                                            Color.Transparent
                                        ),
                                        start = Offset(startX - 100f, 0f),
                                        end = Offset(startX + 100f, size.height)
                                    )
                                )
                            }
                        }, 
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 4.dp)
                ) {
                    AnimatedContent(
                        targetState = esSoloVisita,
                        transitionSpec = {
                            (fadeIn(tween(150)) + scaleIn(initialScale = 0.92f, animationSpec = tween(150)))
                                .togetherWith(fadeOut(tween(100)))
                        },
                        label = "ctaLabelAnim"
                    ) { visita ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (visita) Icons.Default.Info else Icons.AutoMirrored.Filled.ReceiptLong, 
                                contentDescription = null, 
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = if (visita) "REGISTRAR VISITA" else "FINALIZAR VENTA", 
                                fontWeight = FontWeight.ExtraBold, 
                                fontSize = 13.sp, 
                                letterSpacing = 0.5.sp
                            )
                        }
                    }
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = !esSoloVisita,
                    enter = fadeIn(tween(180)) + expandHorizontally(tween(180)),
                    exit = fadeOut(tween(140)) + shrinkHorizontally(tween(140))
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.width(16.dp))
                        Column(horizontalAlignment = Alignment.End) { 
                            Text(
                                text = if (modoConsolidado) "VENTA ÚNICA TOTAL" else "TOTAL COBRO", 
                                fontSize = 10.sp, 
                                fontWeight = FontWeight.Black, 
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = formato.format(totalAnimado.toDouble()), 
                                fontSize = 24.sp, 
                                fontWeight = FontWeight.Black, 
                                color = if (isDark) Color.White else DelisaRed
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun VentasCatalogoSkeleton() {
    val transition = rememberInfiniteTransition(label = "ventasSkeletonShimmer")
    val translateAnim by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1200f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ventasShimmerX"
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
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        repeat(5) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(90.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(brush)
                    )
                    Spacer(Modifier.width(16.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.78f)
                                .height(16.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(brush)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.45f)
                                .height(12.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(brush)
                        )
                        Box(
                            modifier = Modifier
                                .width(110.dp)
                                .height(22.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(brush)
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(brush)
                        )
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(brush)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun EmptyStateProductos(isSearch: Boolean) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    val alpha by animateFloatAsState(if (visible) 1f else 0f, tween(220), label = "emptyAlpha")
    val scale by animateFloatAsState(if (visible) 1f else 0.93f, tween(220, easing = FastOutSlowInEasing), label = "emptyScale")

    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 100.dp)
            .graphicsLayer {
                this.alpha = alpha
                scaleX = scale
                scaleY = scale
            },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Default.Inventory2, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
        Spacer(Modifier.height(16.dp))
        Text(if (isSearch) "No se encontraron productos" else "Inventario vacío en esta ruta", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun SeccionHeader(titulo: String, onAction: (() -> Unit)? = null) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 8.dp), 
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = titulo,
            fontSize = 11.sp, 
            fontWeight = FontWeight.Black,
            color = DelisaRed
        )
        
        if (onAction != null) {
            Surface(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onAction()
                },
                color = DelisaRed.copy(alpha = 0.08f),
                shape = RoundedCornerShape(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), 
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.DeleteSweep, null, tint = DelisaRed, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("VACIAR", fontSize = 9.sp, fontWeight = FontWeight.Black, color = DelisaRed)
                }
            }
        }
    }
}

@Composable
fun SearchBarVentas(value: TextFieldValue, onValueChange: (TextFieldValue) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp), 
        placeholder = { Text("Buscar producto...", color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)) },
        leadingIcon = { Icon(Icons.Default.Search, null, tint = DelisaRed) },
        trailingIcon = {
            if (value.text.isNotEmpty()) {
                IconButton(onClick = { onValueChange(TextFieldValue("")) }) {
                    Icon(Icons.Default.Close, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = DelisaRed,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            focusedTextColor = MaterialTheme.colorScheme.onSurface,
            unfocusedTextColor = MaterialTheme.colorScheme.onSurface
        )
    )
}

@Composable
fun DialogoCantidadManual(
    producto: Plantilla_Producto,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    var textValue by remember { mutableStateOf(TextFieldValue(producto.cantidad.toString())) }
    val keyboardController = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().padding(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Box(
                    modifier = Modifier.size(56.dp).clip(CircleShape).background(DelisaRed.copy(0.1f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Edit, null, tint = DelisaRed, modifier = Modifier.size(28.dp))
                }
                
                Text(
                    text = "INGRESAR CANTIDAD",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurface
                )
                
                Text(
                    text = producto.nombre,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                OutlinedTextField(
                    value = textValue,
                    onValueChange = { 
                        if (it.text.length <= 4 && (it.text.isEmpty() || it.text.all { char -> char.isDigit() })) {
                            textValue = it
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = androidx.compose.ui.text.TextStyle(
                        textAlign = TextAlign.Center,
                        fontWeight = FontWeight.Black,
                        fontSize = 32.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = androidx.compose.ui.text.input.ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            val cant = textValue.text.toIntOrNull() ?: 0
                            if (cant <= producto.cantidadDisponible) {
                                onConfirm(cant)
                                keyboardController?.hide()
                            }
                        }
                    ),
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = DelisaRed,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    )
                )

                val cantIngresada = textValue.text.toIntOrNull() ?: 0
                val stockExcedido = cantIngresada > producto.cantidadDisponible

                if (stockExcedido) {
                    Text(
                        "No puedes vender más de ${producto.cantidadDisponible} piezas",
                        color = DelisaRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("CANCELAR", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    
                    Button(
                        onClick = { onConfirm(cantIngresada) },
                        enabled = !stockExcedido && textValue.text.isNotEmpty(),
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = DelisaRed)
                    ) {
                        Text("APLICAR", fontWeight = FontWeight.Black, color = Color.White)
                    }
                }
            }
        }
    }
    
    LaunchedEffect(Unit) {
        textValue = textValue.copy(selection = androidx.compose.ui.text.TextRange(0, textValue.text.length))
    }
}
