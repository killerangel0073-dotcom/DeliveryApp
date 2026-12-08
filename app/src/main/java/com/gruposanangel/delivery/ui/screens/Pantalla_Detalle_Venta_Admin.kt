package com.gruposanangel.delivery.ui.screens

import ProductoTicketDetalle
import TicketVentaCompleto
import android.bluetooth.BluetoothDevice
import android.net.Uri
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
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.StoreMallDirectory
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import coil.request.ImageRequest
import com.gruposanangel.delivery.R
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.data.AppDatabase
import com.gruposanangel.delivery.data.FirebaseDataSource
import com.gruposanangel.delivery.data.RepositoryInventario
import com.gruposanangel.delivery.VentaRepository
import com.gruposanangel.delivery.model.Plantilla_Producto
import com.gruposanangel.delivery.utilidades.ImprimirTicket58mmCompleto
import com.gruposanangel.delivery.data.MovimientoInventarioEntity
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import com.gruposanangel.delivery.ui.theme.*
import androidx.compose.foundation.isSystemInDarkTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Pantalla_Detalle_Venta_Admin(
    navController: NavController,
    ticketId: String,
    impresoraBluetooth: BluetoothDevice? = null,
    mostrarAcciones: Boolean = true // 🔥 Nuevo: Controlar visibilidad de botones
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val db = AppDatabase.getDatabase(context)
    val firebaseDataSource = FirebaseDataSource()
    val inventarioRepo = RepositoryInventario(firebaseDataSource, db.productoDao(), db.VentaDao(), db.movimientoInventarioDao())
    val ventaRepository = VentaRepository(db.VentaDao(), db.productoDao())
    val repoUsuario = RepositoryUsuario(firebaseDataSource, db.usuarioDao())

    val viewModel: VentaViewModel = viewModel(
        factory = VentaViewModelFactory(
            repositoryInventario = inventarioRepo,
            ventaRepository = ventaRepository,
            repositoryUsuario = repoUsuario,
            modoLigero = true,
            escucharJornada = false
        )
    )

    var ticketState by remember { mutableStateOf<TicketVentaCompleto?>(null) }
    var isLoading by remember { mutableStateOf(true) }

    // --- SEGURIDAD ---
    var userRole by remember { mutableStateOf("") }
    val esAdminAutorizado = userRole in listOf("CEO", "Gerente General", "Supervisor")

    // --- ESTADOS PARA ANULACIÓN ---
    var showAnularDialog by remember { mutableStateOf(false) }
    var motivoAnulacion by remember { mutableStateOf("") }
    var isAnulando by remember { mutableStateOf(false) }

    // --- ESTADOS PARA EVIDENCIA ---
    var showEvidenciaFull by remember { mutableStateOf<Any?>(null) }
    var refrescandoEvidencia by remember { mutableStateOf(false) }
    var retryImageKey by remember { mutableIntStateOf(0) }

    // --- ESTADOS PARA AJUSTES ---
    var showBottomSheet by remember { mutableStateOf(false) }
    var tipoAjuste by remember { mutableStateOf("") } // "CAMBIO" o "DEVOLUCION"
    var productoRecibido by remember { mutableStateOf<Plantilla_Producto?>(null) }
    var productoEntregado by remember { mutableStateOf<Plantilla_Producto?>(null) }
    var cantidadAjuste by remember { mutableStateOf(1) }
    var motivoAjuste by remember { mutableStateOf("") }
    val inventoryState by viewModel.uiState.collectAsState()

    var clienteIdVenta by remember(ticketId) { mutableStateOf("") }

    LaunchedEffect(ticketId) {
        isLoading = true
        val user = repoUsuario.obtenerUsuarioActual()
        userRole = user?.puestoTrabajo ?: ""
        val ticket = viewModel.obtenerTicketCompleto(ticketId)

        val resolvedClienteId = withContext(Dispatchers.IO) {
            val localId = db.VentaDao().obtenerVentaPorId(ticketId)?.clienteId?.trim().orEmpty()
            if (localId.isNotEmpty()) {
                localId
            } else {
                val docRef = FirebaseFirestore.getInstance().collection("ventas").document(ticketId)
                val cacheId = runCatching { docRef.get(Source.CACHE).await().getString("clienteId") }
                    .getOrNull()?.trim().orEmpty()
                if (cacheId.isNotEmpty()) {
                    cacheId
                } else {
                    withTimeoutOrNull(2500L) {
                        runCatching { docRef.get().await().getString("clienteId") }.getOrNull()?.trim()
                    }.orEmpty()
                }
            }
        }
        clienteIdVenta = resolvedClienteId

        // 🛡️ REPARACIÓN DE FOTO: Si el ticket local no tiene foto, intentamos usar la del cliente guardada en el teléfono
        if (ticket != null && ticket.fotoCliente.isEmpty() && resolvedClienteId.isNotEmpty()) {
            val cliente = withContext(Dispatchers.IO) { db.clienteDao().getClientePorId(resolvedClienteId) }
            ticketState = ticket.copy(fotoCliente = cliente?.fotografiaUrl ?: "")
        } else {
            ticketState = ticket
        }

        isLoading = false
    }

    val formatoMoneda = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-MX"))
    val formatoFecha = SimpleDateFormat("EEEE, d 'de' MMMM 'del' yyyy", Locale.forLanguageTag("es-MX"))
    val formatoHora = SimpleDateFormat("hh:mm a", Locale.forLanguageTag("es-MX"))

    val onImprimir: () -> Unit = {
        if (impresoraBluetooth == null) {
            Toast.makeText(context, "No hay impresora configurada", Toast.LENGTH_SHORT).show()
        } else if (ticketState != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    val ticket = ticketState!!
                    val productosParaImprimir = ticket.productos.map { d ->
                        Plantilla_Producto(
                            id = "", 
                            nombre = d.nombre, 
                            precio = d.precio, 
                            cantidad = d.cantidad,
                            categoria = d.categoria
                        )
                    }
                    
                    ImprimirTicket58mmCompleto(
                        device = impresoraBluetooth,
                        context = context,
                        logoDrawableId = R.drawable.logo,
                        cliente = ticket.cliente,
                        productos = productosParaImprimir,
                        ventaId = ticket.numeroTicket,
                        fechaVenta = ticket.fecha,
                        totalVenta = ticket.total,
                        vendedorNombre = ticket.vendedorNombre,
                        metodoPago = "",
                    )
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "Imprimiendo...", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    val isDark = ThemeConfig.isActuallyDark

    DeliveryTheme(darkTheme = isDark) {
        Scaffold(
            topBar = {
                CenterAlignedTopAppBar(
                    title = { 
                        Text(
                            text = "DETALLE DE VENTA", 
                            fontWeight = FontWeight.Black,
                            fontSize = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            navController.popBackStack()
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = DelisaRed)
                        }
                    },
                    actions = {
                        if (ticketState != null) {
                            if (clienteIdVenta.isNotBlank()) {
                                IconButton(onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    navController.navigate("historial_cliente/$clienteIdVenta")
                                }) {
                                    Icon(
                                        Icons.Default.History,
                                        "Historial del cliente",
                                        tint = if (isDark) Color(0xFF93C5FD) else DelisaBlueDark
                                    )
                                }
                            }
                            // 🔥 BOTÓN ANULAR (Solo Autorizados y si no está cancelada)
                            if (esAdminAutorizado && ticketState?.estado != "CANCELADA") {
                                IconButton(onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showAnularDialog = true
                                }) {
                                    Icon(Icons.Default.DeleteForever, "Anular", tint = DelisaRed)
                                }
                            }
                            IconButton(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onImprimir()
                            }) {
                                Icon(Icons.Default.Print, "Imprimir", tint = DelisaBlue)
                            }
                        }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
                )
            },
            bottomBar = {
                AnimatedVisibility(
                    visible = ticketState != null,
                    enter = slideInVertically(initialOffsetY = { it }, animationSpec = tween(260)) + fadeIn(tween(240)),
                    exit = slideOutVertically(targetOffsetY = { it }, animationSpec = tween(200)) + fadeOut(tween(180))
                ) {
                    ticketState?.let { ticketActual ->
                        val printInteraction = remember { MutableInteractionSource() }
                        val printPressed by printInteraction.collectIsPressedAsState()
                        val printScale by animateFloatAsState(
                            targetValue = if (printPressed) 0.97f else 1f,
                            animationSpec = tween(90),
                            label = "printBtnScale"
                        )
                        val sheenTransition = rememberInfiniteTransition(label = "printSheen")
                        val sheenProgress by sheenTransition.animateFloat(
                            initialValue = -0.3f,
                            targetValue = 1.6f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(2800, delayMillis = 1600, easing = FastOutSlowInEasing),
                                repeatMode = RepeatMode.Restart
                            ),
                            label = "printSheenProgress"
                        )

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shadowElevation = 16.dp,
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                TotalCard(ticketActual.total, formatoMoneda)
                                Spacer(Modifier.height(16.dp))
                                Button(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onImprimir()
                                    },
                                    interactionSource = printInteraction,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .graphicsLayer {
                                            scaleX = printScale
                                            scaleY = printScale
                                        }
                                        .clip(RoundedCornerShape(12.dp))
                                        .drawWithContent {
                                            drawContent()
                                            if (sheenProgress in -0.2f..1.4f) {
                                                val startX = size.width * sheenProgress
                                                drawRect(
                                                    brush = Brush.linearGradient(
                                                        colors = listOf(
                                                            Color.Transparent,
                                                            Color.White.copy(alpha = 0.16f),
                                                            Color.Transparent
                                                        ),
                                                        start = Offset(startX - 110f, 0f),
                                                        end = Offset(startX + 110f, size.height)
                                                    )
                                                )
                                            }
                                        },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = DelisaBlue)
                                ) {
                                    Icon(Icons.Default.Print, null, tint = Color.White)
                                    Spacer(Modifier.width(8.dp))
                                    Text("IMPRIMIR TICKET", fontWeight = FontWeight.ExtraBold, color = Color.White)
                                }
                            }
                        }
                    }
                }
            },
            containerColor = MaterialTheme.colorScheme.background
        ) { padding ->
            Crossfade(
                targetState = isLoading,
                animationSpec = tween(220),
                modifier = Modifier.padding(padding),
                label = "detalleVentaCrossfade"
            ) { loading ->
                if (loading) {
                    DetalleVentaSkeleton()
                } else if (ticketState == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No se encontró la venta", color = MaterialTheme.colorScheme.onSurface)
                    }
                } else {
                    val ticket = ticketState!!
                    var headerVisible by remember(ticket.numeroTicket) { mutableStateOf(false) }
                    LaunchedEffect(ticket.numeroTicket) { headerVisible = true }
                    val headerAlpha by animateFloatAsState(
                        targetValue = if (headerVisible) 1f else 0f,
                        animationSpec = tween(260),
                        label = "headerAlpha"
                    )
                    val headerTransY by animateFloatAsState(
                        targetValue = if (headerVisible) 0f else -18f,
                        animationSpec = tween(260, easing = FastOutSlowInEasing),
                        label = "headerTransY"
                    )

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        // 🔥 1. BANNER DE CANCELACIÓN
                        if (ticket.estado == "CANCELADA") {
                            item(key = "banner_cancelada") {
                                var bannerVisible by remember { mutableStateOf(false) }
                                LaunchedEffect(Unit) { bannerVisible = true }
                                val bannerScale by animateFloatAsState(
                                    targetValue = if (bannerVisible) 1f else 0.92f,
                                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
                                    label = "cancelBannerScale"
                                )
                                val bannerAlpha by animateFloatAsState(
                                    targetValue = if (bannerVisible) 1f else 0f,
                                    animationSpec = tween(240),
                                    label = "cancelBannerAlpha"
                                )

                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer {
                                            scaleX = bannerScale
                                            scaleY = bannerScale
                                            alpha = bannerAlpha
                                        }
                                        .shadow(8.dp, RoundedCornerShape(24.dp)),
                                    shape = RoundedCornerShape(24.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.onSurface)
                                ) {
                                    Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        CancelBannerIcon()
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            text = "VENTA ANULADA", 
                                            fontWeight = FontWeight.Black, 
                                            color = MaterialTheme.colorScheme.surface, 
                                            fontSize = 20.sp,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = "MOTIVO: ${ticket.motivoCancelacion ?: "No especificado"}",
                                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                                            fontSize = 13.sp,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                            }
                        }

                        // 🔥 2. BANNER DE VISITA SIN VENTA
                        if (ticket.total == 0.0 && !ticket.motivoVisita.isNullOrBlank()) {
                            item(key = "banner_visita") {
                                VisitaSinVentaBannerCard(
                                    motivoVisita = ticket.motivoVisita,
                                    modifier = Modifier.graphicsLayer {
                                        alpha = headerAlpha
                                        translationY = headerTransY
                                    }
                                )
                            }
                        }

                        // 🔹 3. CARD RESUMEN CABECERA
                        item(key = "header_venta") {
                            Box(
                                modifier = Modifier.graphicsLayer {
                                    alpha = headerAlpha
                                    translationY = headerTransY
                                }
                            ) {
                                HeaderVentaCard(
                                ticket = ticket,
                                fMoneda = formatoMoneda,
                                fFecha = formatoFecha,
                                fHora = formatoHora,
                                onVerHistorialCliente = if (clienteIdVenta.isNotBlank()) {
                                    { navController.navigate("historial_cliente/$clienteIdVenta") }
                                } else null
                            )
                            }
                        }

                        // 🔥 4. AUDITORÍA GEOGRÁFICA COMPLETA
                        val mostrarAuditoriaGeo = ticket.fueraDeRango ||
                            ticket.alertaMockGps ||
                            ticket.distanciaAlClienteMetros >= 0f ||
                            ticket.tiempoPermanenciaSeg > 0L ||
                            !ticket.fotoEvidenciaUrl.isNullOrEmpty() ||
                            ticket.origenValidacion != "NO_VERIFICADO"

                        if (mostrarAuditoriaGeo) {
                            item(key = "auditoria_geo") {
                                val esNoVenta = ticket.total == 0.0 && !ticket.motivoVisita.isNullOrBlank()
                                val esSinGps = ticket.origenValidacion.contains("SIN_GPS") ||
                                    ticket.origenValidacion.contains("SIN_COORDENADAS") ||
                                    ticket.origenValidacion.contains("BAJA_PRECISION")
                                val accentColor = when {
                                    ticket.alertaMockGps || ticket.fueraDeRango -> DelisaRed
                                    esSinGps -> WarningOrange
                                    else -> DelisaGreenDark
                                }
                                val tituloGeo = when {
                                    ticket.alertaMockGps -> "ALERTA: UBICACIÓN SIMULADA (MOCK GPS)"
                                    ticket.fueraDeRango && esSinGps -> "REGISTRO SIN SEÑAL GPS (CON EVIDENCIA)"
                                    ticket.fueraDeRango && esNoVenta -> "VISITA SIN VENTA FUERA DE RANGO"
                                    ticket.fueraDeRango -> "VENTA REALIZADA FUERA DE RANGO"
                                    esNoVenta -> "VISITA SIN VENTA VERIFICADA EN RANGO"
                                    else -> "VISITA VERIFICADA EN RANGO"
                                }
                                val iconoGeo = when {
                                    ticket.alertaMockGps -> Icons.Default.GpsOff
                                    ticket.fueraDeRango -> Icons.Default.LocationOff
                                    else -> Icons.Default.VerifiedUser
                                }
                                val validacionLegible = remember(ticket.origenValidacion) {
                                    when (ticket.origenValidacion) {
                                        "GPS_EN_RANGO", "GPS_DIRECTO_EN_RANGO" -> "GPS en rango"
                                        "VISITA_ACTIVA_EN_RANGO" -> "Visita activa en rango"
                                        "VENTANA_GRACIA_BAJO_TECHO" -> "En rango (bajo techo)"
                                        "FUERA_DE_RANGO_CON_EVIDENCIA", "FUERA_DE_RANGO_CON_FOTO" -> "Fuera de rango (foto)"
                                        "SIN_GPS_CON_EVIDENCIA", "SIN_GPS_CON_FOTO" -> "Sin GPS (foto)"
                                        "GPS_BAJA_PRECISION_CON_FOTO" -> "GPS impreciso (foto)"
                                        "SIN_COORDENADAS_CON_EVIDENCIA", "SIN_COORDENADAS_CLIENTE" -> "Sin coords. cliente"
                                        "MOCK_GPS_BLOQUEADO" -> "GPS simulado"
                                        "ADMIN_OVERRIDE" -> "Autorizado Admin"
                                        "NO_VERIFICADO" -> "Sin verificar"
                                        else -> ticket.origenValidacion
                                            .replace("_", " ")
                                            .lowercase()
                                            .replaceFirstChar { it.uppercase() }
                                    }
                                }
                                val fotoModel: Any? = remember(ticket.fotoEvidenciaUrl, retryImageKey) {
                                    val raw = ticket.fotoEvidenciaUrl?.trim().orEmpty()
                                    when {
                                        raw.isEmpty() -> null
                                        raw.startsWith("http", ignoreCase = true) -> raw
                                        raw.startsWith("content://", ignoreCase = true) || raw.startsWith("file://", ignoreCase = true) -> Uri.parse(raw)
                                        else -> File(raw).takeIf { it.exists() }
                                    }
                                }
                                // Todas las visitas sin venta esperan evidencia fotográfica obligatoria
                                val esperaFoto = esNoVenta || ticket.fueraDeRango || esSinGps || !ticket.fotoEvidenciaUrl.isNullOrBlank()

                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer { alpha = headerAlpha },
                                    shape = RoundedCornerShape(24.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.28f))
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Surface(
                                            color = accentColor.copy(alpha = 0.11f),
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.Center
                                            ) {
                                                GeoAuditPulseDot(color = accentColor)
                                                Spacer(Modifier.width(8.dp))
                                                Icon(iconoGeo, null, tint = accentColor, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    text = tituloGeo,
                                                    fontWeight = FontWeight.Black,
                                                    color = accentColor,
                                                    fontSize = 12.sp,
                                                    textAlign = TextAlign.Center,
                                                    maxLines = 2
                                                )
                                            }
                                        }

                                        val distStr = formatearDistanciaGeo(ticket.distanciaAlClienteMetros)
                                        val accStr = formatearPrecisionGeo(ticket.precisionGpsMetros)
                                        val permStr = formatearPermanenciaGeo(ticket.tiempoPermanenciaSeg)
                                        val llegadaStr = if (ticket.horaLlegadaLocal > 0L) {
                                            formatoHora.format(Date(ticket.horaLlegadaLocal)).uppercase()
                                        } else "N/D"

                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(IntrinsicSize.Max),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            GeoMetricChip(
                                                label = "DISTANCIA",
                                                value = distStr,
                                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                                valueColor = if (ticket.fueraDeRango && ticket.distanciaAlClienteMetros >= 0f) accentColor else MaterialTheme.colorScheme.onSurface
                                            )
                                            GeoMetricChip(
                                                label = "PRECISIÓN GPS",
                                                value = accStr,
                                                modifier = Modifier.weight(1f).fillMaxHeight()
                                            )
                                            GeoMetricChip(
                                                label = "PERMANENCIA",
                                                value = permStr,
                                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                                valueColor = if (ticket.tiempoPermanenciaSeg >= 60L) DelisaGreenDark else MaterialTheme.colorScheme.onSurface
                                            )
                                        }

                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(IntrinsicSize.Max),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            GeoMetricChip(
                                                label = "HORA LLEGADA",
                                                value = llegadaStr,
                                                modifier = Modifier.weight(1f).fillMaxHeight()
                                            )
                                            GeoMetricChip(
                                                label = "VALIDACIÓN",
                                                value = validacionLegible,
                                                modifier = Modifier.weight(1f).fillMaxHeight()
                                            )
                                        }

                                        if (fotoModel != null || esperaFoto) {
                                            Text(
                                                text = "EVIDENCIA FOTOGRÁFICA",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Black,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }

                                        if (fotoModel != null) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(220.dp)
                                                    .clip(RoundedCornerShape(16.dp))
                                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.16f), RoundedCornerShape(16.dp))
                                                    .clickable { showEvidenciaFull = fotoModel }
                                            ) {
                                                SubcomposeAsyncImage(
                                                    model = ImageRequest.Builder(context)
                                                        .data(fotoModel)
                                                        .setParameter("retry", retryImageKey, memoryCacheKey = null)
                                                        .crossfade(true)
                                                        .build(),
                                                    contentDescription = "Evidencia fotográfica de visita",
                                                    modifier = Modifier.fillMaxSize(),
                                                    contentScale = ContentScale.Crop,
                                                    loading = {
                                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                                CircularProgressIndicator(
                                                                    color = accentColor,
                                                                    modifier = Modifier.size(28.dp),
                                                                    strokeWidth = 2.5.dp
                                                                )
                                                                Spacer(Modifier.height(8.dp))
                                                                Text(
                                                                    "Cargando evidencia...",
                                                                    fontSize = 11.sp,
                                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                                )
                                                            }
                                                        }
                                                    },
                                                    error = {
                                                        Box(
                                                            modifier = Modifier.fillMaxSize().padding(16.dp),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                                Icon(
                                                                    Icons.Default.BrokenImage,
                                                                    null,
                                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                    modifier = Modifier.size(32.dp)
                                                                )
                                                                Spacer(Modifier.height(6.dp))
                                                                Text(
                                                                    "No se pudo cargar la fotografía",
                                                                    fontSize = 12.sp,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                    textAlign = TextAlign.Center
                                                                )
                                                                Spacer(Modifier.height(4.dp))
                                                                TextButton(
                                                                    onClick = {
                                                                        if (!refrescandoEvidencia) {
                                                                            refrescandoEvidencia = true
                                                                            scope.launch {
                                                                                ticketState = viewModel.obtenerTicketCompleto(ticketId)
                                                                                retryImageKey++
                                                                                refrescandoEvidencia = false
                                                                            }
                                                                        }
                                                                    }
                                                                ) {
                                                                    Text("REINTENTAR", fontWeight = FontWeight.Bold, color = accentColor)
                                                                }
                                                            }
                                                        }
                                                    },
                                                    success = {
                                                        val imageScope = this
                                                        Box(Modifier.fillMaxSize()) {
                                                            imageScope.SubcomposeAsyncImageContent(modifier = Modifier.fillMaxSize())
                                                            Surface(
                                                                color = Color.Black.copy(alpha = 0.62f),
                                                                shape = RoundedCornerShape(50),
                                                                modifier = Modifier
                                                                    .align(Alignment.BottomEnd)
                                                                    .padding(10.dp)
                                                            ) {
                                                                Row(
                                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                                    verticalAlignment = Alignment.CenterVertically
                                                                ) {
                                                                    Icon(
                                                                        Icons.Default.ZoomIn,
                                                                        null,
                                                                        tint = Color.White,
                                                                        modifier = Modifier.size(14.dp)
                                                                    )
                                                                    Spacer(Modifier.width(4.dp))
                                                                    Text(
                                                                        "Ampliar",
                                                                        color = Color.White,
                                                                        fontSize = 11.sp,
                                                                        fontWeight = FontWeight.SemiBold
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                )
                                            }
                                        } else if (esperaFoto) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                                shape = RoundedCornerShape(16.dp),
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.16f)),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(16.dp),
                                                    horizontalAlignment = Alignment.CenterHorizontally
                                                ) {
                                                    Icon(
                                                        Icons.Default.PhotoCamera,
                                                        null,
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.size(28.dp)
                                                    )
                                                    Spacer(Modifier.height(6.dp))
                                                    Text(
                                                        text = "Evidencia aún no sincronizada o no disponible",
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        textAlign = TextAlign.Center
                                                    )
                                                    Spacer(Modifier.height(4.dp))
                                                    TextButton(
                                                        enabled = !refrescandoEvidencia,
                                                        onClick = {
                                                            refrescandoEvidencia = true
                                                            scope.launch {
                                                                ticketState = viewModel.obtenerTicketCompleto(ticketId)
                                                                retryImageKey++
                                                                refrescandoEvidencia = false
                                                            }
                                                        }
                                                    ) {
                                                        if (refrescandoEvidencia) {
                                                            CircularProgressIndicator(
                                                                color = accentColor,
                                                                modifier = Modifier.size(14.dp),
                                                                strokeWidth = 2.dp
                                                            )
                                                            Spacer(Modifier.width(8.dp))
                                                            Text("BUSCANDO...", fontWeight = FontWeight.Bold, color = accentColor)
                                                        } else {
                                                            Text("VERIFICAR NUBE", fontWeight = FontWeight.Bold, color = accentColor)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 🔹 5. ACCIONES DE AJUSTE
                        if (mostrarAcciones && ticket.estado != "CANCELADA" && ticket.total > 0.0) {
                            item(key = "acciones_ajuste") {
                                val cambioInteraction = remember { MutableInteractionSource() }
                                val cambioPressed by cambioInteraction.collectIsPressedAsState()
                                val cambioScale by animateFloatAsState(if (cambioPressed) 0.96f else 1f, tween(85), label = "cambioScale")

                                val devInteraction = remember { MutableInteractionSource() }
                                val devPressed by devInteraction.collectIsPressedAsState()
                                val devScale by animateFloatAsState(if (devPressed) 0.96f else 1f, tween(85), label = "devScale")

                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            tipoAjuste = "CAMBIO"
                                            showBottomSheet = true
                                        },
                                        interactionSource = cambioInteraction,
                                        modifier = Modifier.weight(1f).graphicsLayer { scaleX = cambioScale; scaleY = cambioScale },
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, DelisaRed)
                                    ) {
                                        Icon(Icons.Default.Sync, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("CAMBIO", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            tipoAjuste = "DEVOLUCION"
                                            showBottomSheet = true
                                        },
                                        interactionSource = devInteraction,
                                        modifier = Modifier.weight(1f).graphicsLayer { scaleX = devScale; scaleY = devScale },
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, WarningOrange)
                                    ) {
                                        Icon(Icons.Default.AssignmentReturn, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("DEVOLUCIÓN", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                    }
                                }
                            }
                        }

                        // 🔹 6. SECCIÓN PRODUCTOS
                        if (ticket.productos.isNotEmpty()) {
                            item(key = "titulo_productos") {
                                Text(
                                    "Resumen de Productos", 
                                    style = MaterialTheme.typography.titleMedium, 
                                    fontWeight = FontWeight.Black, 
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            
                            val productosPorCategoria = ticket.productos.sortedBy { it.categoria }.groupBy { it.categoria }
                            var globalIdx = 0
                            productosPorCategoria.forEach { (categoria, productos) ->
                                item(key = "header_$categoria") {
                                    CategoryHeader(categoria)
                                }
                                itemsIndexed(
                                    items = productos,
                                    key = { idx, p -> "prod_${categoria}_${p.nombre}_$idx" }
                                ) { localIdx, producto ->
                                    val cascadeIndex = (globalIdx + localIdx).coerceAtMost(8)
                                    var itemVisible by remember(ticket.numeroTicket, categoria, localIdx) { mutableStateOf(false) }
                                    LaunchedEffect(ticket.numeroTicket, categoria, localIdx) { itemVisible = true }
                                    val itemAlpha by animateFloatAsState(
                                        targetValue = if (itemVisible) 1f else 0f,
                                        animationSpec = tween(200, delayMillis = cascadeIndex * 22, easing = FastOutSlowInEasing),
                                        label = "prodAlpha_${categoria}_$localIdx"
                                    )
                                    val itemTransY by animateFloatAsState(
                                        targetValue = if (itemVisible) 0f else 18f,
                                        animationSpec = tween(200, delayMillis = cascadeIndex * 22, easing = FastOutSlowInEasing),
                                        label = "prodTransY_${categoria}_$localIdx"
                                    )

                                    Box(
                                        modifier = Modifier.graphicsLayer {
                                            alpha = itemAlpha
                                            translationY = itemTransY
                                        }
                                    ) {
                                        CardProductoVendido(producto, formatoMoneda)
                                    }
                                }
                                globalIdx += productos.size
                            }
                        }
                        
                        item(key = "bottom_spacer") { Spacer(Modifier.height(120.dp)) }
                    }
                }
            }
        }
    }

    // 🔹 DIÁLOGO DE ANULACIÓN CON FEEDBACK DE CARGA Y RESPUESTA TÁCTIL
    if (showAnularDialog) {
        val confirmInteraction = remember { MutableInteractionSource() }
        val confirmPressed by confirmInteraction.collectIsPressedAsState()
        val confirmScale by animateFloatAsState(
            targetValue = if (confirmPressed && !isAnulando) 0.96f else 1f,
            animationSpec = tween(85),
            label = "anularConfirmScale"
        )

        AlertDialog(
            onDismissRequest = { if (!isAnulando) showAnularDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { 
                Text(
                    "ANULAR VENTA", 
                    fontWeight = FontWeight.Black, 
                    color = DelisaRed,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center
                ) 
            },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "Esta acción devolverá los productos al inventario del vendedor y anulará el ticket permanentemente.", 
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(16.dp))
                    OutlinedTextField(
                        value = motivoAnulacion,
                        onValueChange = { motivoAnulacion = it },
                        enabled = !isAnulando,
                        label = { Text("Motivo de anulación") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = DelisaRed,
                            focusedLabelColor = DelisaRed
                        )
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (isAnulando) return@Button
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (motivoAnulacion.trim().length < 5) {
                            Toast.makeText(context, "Escribe un motivo más detallado", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        isAnulando = true
                        viewModel.anularVenta(ticketId, motivoAnulacion.trim()) { exito, msg ->
                            if (exito) {
                                scope.launch {
                                    // Refrescar el ticket antes de cerrar para mostrar inmediatamente el estado CANCELADA
                                    ticketState = viewModel.obtenerTicketCompleto(ticketId)
                                    isAnulando = false
                                    showAnularDialog = false
                                    motivoAnulacion = ""
                                    Toast.makeText(context, "Venta anulada correctamente", Toast.LENGTH_SHORT).show()
                                }
                            } else {
                                isAnulando = false
                                Toast.makeText(context, "Error: $msg", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    enabled = !isAnulando,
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
                        targetState = isAnulando,
                        transitionSpec = {
                            (fadeIn(tween(150)) + scaleIn(initialScale = 0.85f, animationSpec = tween(150)))
                                .togetherWith(fadeOut(tween(100)))
                        },
                        label = "anularBtnContent"
                    ) { procesando ->
                        if (procesando) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.5.dp
                                )
                                Spacer(Modifier.width(10.dp))
                                Text("ANULANDO...", fontWeight = FontWeight.Black, color = Color.White)
                            }
                        } else {
                            Text("CONFIRMAR ANULACIÓN", fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isAnulando,
                    onClick = { showAnularDialog = false }
                ) {
                    Text(
                        "CANCELAR",
                        color = if (isAnulando) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f) else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )
    }

    if (showBottomSheet) {
        ModalBottomSheet(
            onDismissRequest = { showBottomSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .padding(bottom = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = if (tipoAjuste == "CAMBIO") "REGISTRAR CAMBIO" else "REGISTRAR DEVOLUCIÓN",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Black,
                    color = if (tipoAjuste == "CAMBIO") DelisaRed else WarningOrange
                )
                Spacer(Modifier.height(16.dp))

                // Selector de Producto RECIBIDO
                Text("Producto a quitar (Cliente entrega):", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.Start))
                var expandedRecibido by remember { mutableStateOf(false) }
                Box(modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { expandedRecibido = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                    ) {
                        Text(productoRecibido?.nombre ?: "Seleccionar producto...", color = MaterialTheme.colorScheme.onSurface)
                        Icon(Icons.Default.ArrowDropDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    DropdownMenu(
                        expanded = expandedRecibido,
                        onDismissRequest = { expandedRecibido = false },
                        modifier = Modifier.fillMaxWidth(0.9f).background(MaterialTheme.colorScheme.surface)
                    ) {
                        inventoryState.catalogoCompleto.forEach { prod ->
                            DropdownMenuItem(
                                text = { Text(prod.nombre, color = MaterialTheme.colorScheme.onSurface) },
                                onClick = { 
                                    productoRecibido = prod
                                    expandedRecibido = false
                                    // Si el precio cambia, limpiamos el entregado para obligar a re-seleccionar
                                    if (productoEntregado?.precio != prod.precio) {
                                        productoEntregado = null
                                        cantidadAjuste = 1
                                    }
                                }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Selector de Producto ENTREGADO (Filtrado por Precio)
                val habilitarEntregado = productoRecibido != null
                val productosMismoPrecio = inventoryState.productosEnCarrito.filter { 
                    it.precio == productoRecibido?.precio && it.id != productoRecibido?.id 
                }

                Text(
                    text = "Producto a dejar (Vendedor entrega):", 
                    fontSize = 12.sp, 
                    color = if (habilitarEntregado) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f), 
                    modifier = Modifier.align(Alignment.Start)
                )
                var expandedEntregado by remember { mutableStateOf(false) }
                Box(modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { expandedEntregado = true },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = habilitarEntregado,
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, if(habilitarEntregado) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                    ) {
                        val label = if (!habilitarEntregado) "Primero selecciona producto a quitar" 
                                   else if (productosMismoPrecio.isEmpty()) "No hay productos del mismo precio"
                                   else productoEntregado?.nombre ?: "Seleccionar reemplazo..."
                        
                        Text(label, color = if (habilitarEntregado) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f), maxLines = 1)
                        Icon(Icons.Default.ArrowDropDown, null, tint = if(habilitarEntregado) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
                    }
                    
                    if (productosMismoPrecio.isNotEmpty()) {
                        DropdownMenu(
                            expanded = expandedEntregado,
                            onDismissRequest = { expandedEntregado = false },
                            modifier = Modifier.fillMaxWidth(0.9f).background(MaterialTheme.colorScheme.surface)
                        ) {
                            productosMismoPrecio.forEach { prod ->
                                DropdownMenuItem(
                                    text = { Text("${prod.nombre} (Stock: ${prod.cantidadDisponible})", color = MaterialTheme.colorScheme.onSurface) },
                                    onClick = { 
                                        productoEntregado = prod
                                        expandedEntregado = false
                                        // Ajustar cantidad si excede el nuevo stock
                                        if (cantidadAjuste > prod.cantidadDisponible) {
                                            cantidadAjuste = prod.cantidadDisponible.coerceAtLeast(1)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // Cantidad (Topeada por Stock del Entregado)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Cantidad:", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.width(16.dp))
                    IconButton(onClick = { if (cantidadAjuste > 1) cantidadAjuste-- }) { Icon(Icons.Default.Remove, null, tint = MaterialTheme.colorScheme.onSurface) }
                    Text("$cantidadAjuste", fontSize = 18.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurface)
                    IconButton(
                        onClick = { 
                            val stockMax = productoEntregado?.cantidadDisponible ?: Int.MAX_VALUE
                            if (cantidadAjuste < stockMax) cantidadAjuste++ 
                        },
                        enabled = productoEntregado != null && cantidadAjuste < (productoEntregado?.cantidadDisponible ?: 0)
                    ) { 
                        Icon(
                            Icons.Default.Add, 
                            null, 
                            tint = if (productoEntregado != null && cantidadAjuste < productoEntregado!!.cantidadDisponible) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        ) 
                    }
                }
                
                if (productoEntregado != null) {
                    Text(
                        "Stock disponible: ${productoEntregado!!.cantidadDisponible}", 
                        fontSize = 11.sp, 
                        color = DelisaRed,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(Modifier.height(16.dp))

                // Motivo
                OutlinedTextField(
                    value = motivoAjuste,
                    onValueChange = { motivoAjuste = it },
                    label = { Text(if (tipoAjuste == "CAMBIO") "Nota adicional" else "Motivo de la devolución") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = if(tipoAjuste == "CAMBIO") DelisaRed else WarningOrange,
                        focusedLabelColor = if(tipoAjuste == "CAMBIO") DelisaRed else WarningOrange
                    )
                )

                Spacer(Modifier.height(24.dp))

                Button(
                    onClick = {
                        if (productoRecibido != null && productoEntregado != null) {
                            if (cantidadAjuste > (productoEntregado?.cantidadDisponible ?: 0)) {
                                Toast.makeText(context, "No tienes suficiente stock", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            val ventaEntity = ticketState
                            viewModel.registrarAjusteDoble(
                                ticketId = ticketId,
                                clienteId = ventaEntity?.numeroTicket,
                                productoEntra = productoRecibido!!,
                                productoSale = productoEntregado!!,
                                cantidad = cantidadAjuste,
                                tipoOperacion = tipoAjuste,
                                motivo = motivoAjuste,
                                onSuccess = {
                                    showBottomSheet = false
                                    productoRecibido = null
                                    productoEntregado = null
                                    cantidadAjuste = 1
                                    motivoAjuste = ""
                                    Toast.makeText(context, "Operación registrada exitosamente", Toast.LENGTH_SHORT).show()
                                }
                            )
                        } else {
                            Toast.makeText(context, "Selecciona ambos productos", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (tipoAjuste == "CAMBIO") DelisaRed else WarningOrange
                    )
                ) {
                    Text("CONFIRMAR OPERACIÓN", fontWeight = FontWeight.ExtraBold, color = Color.White)
                }
            }
        }
    }

    if (showEvidenciaFull != null) {
        Dialog(
            onDismissRequest = { showEvidenciaFull = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            var scale by remember { mutableFloatStateOf(1f) }
            var offset by remember { mutableStateOf(Offset.Zero) }
            val transformState = rememberTransformableState { zoomChange, panChange, _ ->
                scale = (scale * zoomChange).coerceIn(1f, 4f)
                if (scale > 1f) {
                    offset += panChange
                } else {
                    offset = Offset.Zero
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.94f))
                    .clickable { showEvidenciaFull = null }
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(showEvidenciaFull)
                        .crossfade(true)
                        .build(),
                    contentDescription = "Evidencia ampliada",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        }
                        .transformable(state = transformState)
                )
                IconButton(
                    onClick = { showEvidenciaFull = null },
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

@Composable
fun VisitaSinVentaBannerCard(
    motivoVisita: String,
    modifier: Modifier = Modifier
) {
    val isDark = ThemeConfig.isActuallyDark
    val motivoLimpio = motivoVisita.trim()
    val esOtroConDetalle = motivoLimpio.startsWith("Otro:", ignoreCase = true)
    val detallePersonalizado = if (esOtroConDetalle) {
        motivoLimpio.substringAfter(":").trim()
    } else null

    val opcionMatch = remember(motivoLimpio) {
        MOTIVOS_NO_VENTA_OFICIALES.firstOrNull { opt ->
            motivoLimpio.equals(opt.titulo, ignoreCase = true) ||
                (opt.requiereDetalle && esOtroConDetalle)
        }
    }

    val tituloMotivo = if (esOtroConDetalle) "Otro motivo" else motivoLimpio
    val subtituloMotivo = if (esOtroConDetalle) {
        "Motivo especificado por el vendedor"
    } else {
        opcionMatch?.subtitulo ?: "Visita registrada sin venta de productos"
    }
    val iconoMotivo = opcionMatch?.icono ?: Icons.Rounded.StoreMallDirectory

    val accentColor = if (isDark) Color(0xFFFFB74D) else Color(0xFFE65100)
    val iconContainerBg = if (isDark) Color(0xFF332512) else Color(0xFFFFF3E0)
    val pillBg = if (isDark) Color(0xFF332512) else Color(0xFFFFF3E0)
    val detailBoxBg = if (isDark) Color(0xFF262018) else Color(0xFFFFFBF2)

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = BorderStroke(1.dp, WarningOrange.copy(alpha = if (isDark) 0.35f else 0.32f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Franja superior de acento limpia (sin transparencias que ensucien la sombra)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color(0xFFFFB300),
                                WarningOrange,
                                Color(0xFFEF6C00)
                            )
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Surface(
                        modifier = Modifier.size(52.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = iconContainerBg,
                        border = BorderStroke(1.dp, WarningOrange.copy(alpha = if (isDark) 0.35f else 0.25f))
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = iconoMotivo,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                color = pillBg,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(0.75.dp, WarningOrange.copy(alpha = 0.35f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .background(accentColor, CircleShape)
                                    )
                                    Text(
                                        text = "VISITA SIN VENTA",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Black,
                                        color = accentColor,
                                        letterSpacing = 0.6.sp
                                    )
                                }
                            }
                        }

                        Text(
                            text = tituloMotivo,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.onSurface,
                            lineHeight = 22.sp
                        )

                        Text(
                            text = subtituloMotivo,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 16.sp
                        )
                    }
                }

                if (!detallePersonalizado.isNullOrBlank()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = detailBoxBg,
                        border = BorderStroke(1.dp, WarningOrange.copy(alpha = if (isDark) 0.28f else 0.22f))
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "OBSERVACIÓN DEL VENDEDOR",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Black,
                                color = accentColor,
                                letterSpacing = 0.6.sp
                            )
                            Text(
                                text = detallePersonalizado,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                lineHeight = 19.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun HeaderVentaCard(
    ticket: TicketVentaCompleto,
    fMoneda: NumberFormat,
    fFecha: SimpleDateFormat,
    fHora: SimpleDateFormat,
    onVerHistorialCliente: (() -> Unit)? = null
) {
    val isDark = ThemeConfig.isActuallyDark
    Card(
        modifier = Modifier.fillMaxWidth().shadow(4.dp, RoundedCornerShape(24.dp)),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!ticket.fotoCliente.isNullOrEmpty()) {
                    AsyncImage(
                        model = ticket.fotoCliente,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(85.dp)
                            .clip(CircleShape)
                    )
                } else {
                    Surface(
                        modifier = Modifier.size(85.dp),
                        shape = CircleShape,
                        color = DelisaRed.copy(alpha = 0.1f)
                    ) {
                        Icon(
                            Icons.Default.Person,
                            null,
                            tint = DelisaRed,
                            modifier = Modifier.padding(20.dp)
                        )
                    }
                }
                Spacer(Modifier.width(16.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "TICKET #${ticket.numeroTicket.takeLast(6).uppercase()}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(8.dp))
                        // 🔥 INDICADOR DE ORIGEN
                        Surface(
                            color = if (ticket.origenDatos == "LOCAL") DelisaGreen.copy(alpha = 0.1f) else WarningOrange.copy(alpha = 0.1f),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = if (ticket.origenDatos == "LOCAL") "MODO: LOCAL" else "MODO: NUBE",
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Black,
                                color = if (ticket.origenDatos == "LOCAL") DelisaGreenDark else WarningOrange
                            )
                        }
                    }
                    Text(
                        ticket.cliente,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
            Spacer(Modifier.height(20.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                InfoCol("FECHA", fFecha.format(ticket.fecha).uppercase())
                InfoCol("HORA", fHora.format(ticket.fecha).uppercase())
            }

            if (onVerHistorialCliente != null) {
                Spacer(Modifier.height(14.dp))
                Surface(
                    onClick = onVerHistorialCliente,
                    shape = RoundedCornerShape(14.dp),
                    color = DelisaBlue.copy(alpha = if (isDark) 0.16f else 0.09f),
                    border = BorderStroke(1.dp, DelisaBlue.copy(alpha = if (isDark) 0.30f else 0.20f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.History,
                                contentDescription = null,
                                tint = if (isDark) Color(0xFF93C5FD) else DelisaBlueDark,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Ver historial y compras del cliente",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isDark) Color(0xFFBFDBFE) else DelisaBlueDark
                            )
                        }
                        Icon(
                            Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = if (isDark) Color(0xFF93C5FD) else DelisaBlueDark,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CardProductoVendido(producto: ProductoTicketDetalle, fMoneda: NumberFormat) {
    Card(
        modifier = Modifier.fillMaxWidth().shadow(1.dp, RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        "${producto.cantidad}",
                        fontWeight = FontWeight.Black,
                        color = DelisaRed,
                        fontSize = 16.sp
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(producto.nombre, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    "P. Unitario: ${fMoneda.format(producto.precio)}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                fMoneda.format(producto.precio * producto.cantidad),
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 15.sp
            )
        }
    }
}

@Composable
fun TotalCard(total: Double, fMoneda: NumberFormat) {
    val totalAnimado by animateFloatAsState(
        targetValue = total.toFloat(),
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "totalPagadoOdometer"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "TOTAL PAGADO: ",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp
        )
        Text(
            fMoneda.format(totalAnimado.toDouble()),
            color = DelisaRed,
            fontWeight = FontWeight.Black,
            fontSize = 26.sp
        )
    }
}

@Composable
fun InfoCol(label: String, value: String) {
    Column {
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Black)
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun GeoMetricChip(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = label,
                fontSize = 9.sp,
                fontWeight = FontWeight.Black,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = value,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                color = valueColor,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun formatearDistanciaGeo(metros: Float): String {
    if (metros < 0f) return "Sin dato"
    return when {
        metros < 1000f -> "${metros.toInt()} m"
        metros < 10_000f -> String.format(Locale.US, "%.2f km", metros / 1000f)
        metros < 100_000f -> String.format(Locale.US, "%.1f km", metros / 1000f)
        else -> "${(metros / 1000f).toInt()} km"
    }
}

private fun formatearPrecisionGeo(metros: Float): String {
    if (metros < 0f) return "N/D"
    return if (metros < 1000f) {
        "±${metros.toInt()} m"
    } else {
        String.format(Locale.US, "±%.1f km", metros / 1000f)
    }
}

private fun formatearPermanenciaGeo(segundos: Long): String {
    if (segundos <= 0L) return "0 s"
    val prefijo = if (segundos >= 60L) "✓ " else ""
    return when {
        segundos < 60L -> "$segundos s"
        segundos < 3600L -> {
            val mins = segundos / 60L
            val secs = segundos % 60L
            if (secs == 0L) "${prefijo}${mins} min" else "${prefijo}${mins}m ${secs}s"
        }
        else -> {
            val hrs = segundos / 3600L
            val mins = (segundos % 3600L) / 60L
            "${prefijo}${hrs}h ${mins}m"
        }
    }
}

@Composable
private fun CancelBannerIcon() {
    val infiniteTransition = rememberInfiniteTransition(label = "cancelIconPulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "cancelIconScale"
    )
    Icon(
        Icons.Default.Cancel,
        null,
        tint = DelisaRed,
        modifier = Modifier
            .size(48.dp)
            .graphicsLayer {
                scaleX = pulseScale
                scaleY = pulseScale
            }
    )
}

@Composable
private fun GeoAuditPulseDot(color: Color) {
    val infiniteTransition = rememberInfiniteTransition(label = "geoAuditDot")
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "geoAuditDotScale"
    )
    Box(
        modifier = Modifier
            .size(8.dp)
            .graphicsLayer {
                scaleX = pulse
                scaleY = pulse
            }
            .background(color, CircleShape)
    )
}

@Composable
fun DetalleVentaSkeleton() {
    val transition = rememberInfiniteTransition(label = "detalleVentaSkeleton")
    val translateAnim by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1200f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "detalleVentaShimmerX"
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
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Skeleton Header Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(85.dp).clip(CircleShape).background(brush))
                    Spacer(Modifier.width(16.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.width(130.dp).height(12.dp).clip(RoundedCornerShape(6.dp)).background(brush))
                        Box(Modifier.width(190.dp).height(20.dp).clip(RoundedCornerShape(6.dp)).background(brush))
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Box(Modifier.width(150.dp).height(26.dp).clip(RoundedCornerShape(6.dp)).background(brush))
                    Box(Modifier.width(80.dp).height(26.dp).clip(RoundedCornerShape(6.dp)).background(brush))
                }
            }
        }

        // Skeleton Audit Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.width(200.dp).height(14.dp).clip(RoundedCornerShape(6.dp)).background(brush))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Box(Modifier.width(75.dp).height(24.dp).clip(RoundedCornerShape(6.dp)).background(brush))
                    Box(Modifier.width(75.dp).height(24.dp).clip(RoundedCornerShape(6.dp)).background(brush))
                    Box(Modifier.width(75.dp).height(24.dp).clip(RoundedCornerShape(6.dp)).background(brush))
                }
            }
        }

        // Skeleton Product Cards
        repeat(3) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(brush))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.fillMaxWidth(0.7f).height(14.dp).clip(RoundedCornerShape(6.dp)).background(brush))
                        Box(Modifier.fillMaxWidth(0.4f).height(10.dp).clip(RoundedCornerShape(6.dp)).background(brush))
                    }
                    Box(Modifier.width(64.dp).height(16.dp).clip(RoundedCornerShape(6.dp)).background(brush))
                }
            }
        }
    }
}
