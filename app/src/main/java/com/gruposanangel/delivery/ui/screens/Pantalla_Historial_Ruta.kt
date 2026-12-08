@file:OptIn(ExperimentalMaterial3Api::class)

package com.gruposanangel.delivery.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.location.Location
import android.os.Build
import android.util.Log
import android.util.LruCache
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import coil.Coil
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.*
import com.google.maps.android.compose.*
import com.gruposanangel.delivery.data.AppDatabase
import com.gruposanangel.delivery.data.RepositoryRuta
import com.gruposanangel.delivery.ui.theme.*
import com.gruposanangel.delivery.utilidades.ReporteAuditoriaRutaPdf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import kotlin.coroutines.resume

@Composable
fun Pantalla_Historial_Ruta(navController: NavController) {
    val context = LocalContext.current
    val db = AppDatabase.getDatabase(context)
    val repoRuta = RepositoryRuta(db.rutaDao(), db.clienteDao(), db.itinerarioDao())
    val viewModel: HistorialRutaViewModel = viewModel(factory = HistorialRutaViewModelFactory(repoRuta))
    val uiState by viewModel.uiState.collectAsState()

    val isDark = ThemeConfig.isActuallyDark
    val scope = rememberCoroutineScope()
    val scaffoldState = rememberBottomSheetScaffoldState(
        bottomSheetState = rememberStandardBottomSheetState(initialValue = SheetValue.PartiallyExpanded)
    )

    var selectedTab by remember { mutableIntStateOf(0) }
    var isPlayingReplay by remember { mutableStateOf(false) }
    var googleMapRef by remember { mutableStateOf<GoogleMap?>(null) }
    var mapIsReady by remember { mutableStateOf(false) }
    var mapSizePx by remember { mutableStateOf(IntSize.Zero) }
    var isGeneratingPdf by remember { mutableStateOf(false) }
    var pdfGeneradoFile by remember { mutableStateOf<File?>(null) }
    val density = LocalDensity.current.density

    fun compartirPdf(file: File) {
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Auditoría de Ruta ${uiState.selectedRuta ?: ""}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Compartir Reporte PDF"))
        } catch (e: Exception) {
            Toast.makeText(context, "No se pudo compartir: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    fun abrirPdf(file: File) {
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/pdf")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(viewIntent, "Abrir Reporte PDF"))
        } catch (_: Exception) {
            compartirPdf(file)
        }
    }

    fun exportarPdfDelDia() {
        if (isGeneratingPdf) return
        if (uiState.puntos.isEmpty() && uiState.ventas.isEmpty() && uiState.clientesOmitidos.isEmpty()) {
            Toast.makeText(context, "No hay datos en esta ruta/fecha para generar el reporte.", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            isGeneratingPdf = true
            val map = googleMapRef
            val prevCamera = map?.cameraPosition
            val prevCapa = uiState.capaActiva
            try {
                // Asegurar que todas las capas estén visibles para la fotografía del reporte completo
                if (prevCapa != CapaMapa.TODO) {
                    viewModel.seleccionarCapa(CapaMapa.TODO)
                    delay(180L)
                }

                // Reencuadrar la cámara exactamente al rectángulo que se recorta para el PDF (sin cortar inicio/fin)
                val mapSnapshot: Bitmap? = if (map != null) {
                    val allPts = buildList {
                        uiState.puntos.forEach { if (it.lat != 0.0 && it.lng != 0.0) add(LatLng(it.lat, it.lng)) }
                        uiState.ventas.forEach { if (it.latLng.latitude != 0.0) add(it.latLng) }
                        uiState.clientesOmitidos.forEach { if (it.latLng.latitude != 0.0) add(it.latLng) }
                        uiState.incidencias.forEach { if (it.latLng.latitude != 0.0) add(it.latLng) }
                    }

                    if (allPts.isNotEmpty()) {
                        val mapW = mapSizePx.width.coerceAtLeast(360)
                        val mapH = mapSizePx.height.coerceAtLeast(360)
                        val targetRatio = ReporteAuditoriaRutaPdf.MAP_ASPECT_RATIO
                        val srcRatio = mapW.toFloat() / mapH.toFloat()
                        val cropW = if (srcRatio > targetRatio) (mapH * targetRatio).toInt().coerceAtLeast(160) else mapW
                        val cropH = if (srcRatio > targetRatio) mapH else (mapW / targetRatio).toInt().coerceAtLeast(160)
                        val padPx = (minOf(cropW, cropH) * 0.14f).toInt().coerceIn(32, 88)

                        try {
                            if (allPts.size == 1) {
                                map.moveCamera(CameraUpdateFactory.newLatLngZoom(allPts.first(), 15.5f))
                            } else {
                                val builder = LatLngBounds.Builder()
                                allPts.forEach { builder.include(it) }
                                val bounds = builder.build()
                                val dist = FloatArray(1)
                                Location.distanceBetween(
                                    bounds.southwest.latitude, bounds.southwest.longitude,
                                    bounds.northeast.latitude, bounds.northeast.longitude,
                                    dist
                                )
                                if (dist[0] < 80f) {
                                    map.moveCamera(CameraUpdateFactory.newLatLngZoom(bounds.center, 15.5f))
                                } else {
                                    map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, cropW, cropH, padPx))
                                }
                            }
                        } catch (e: Exception) {
                            Log.w("HistorialRutaPdf", "No se pudo reencuadrar el mapa: ${e.message}")
                        }

                        // Esperar a que carguen los mosaicos del nuevo encuadre y se dibujen los marcadores
                        withTimeoutOrNull(1200L) {
                            suspendCancellableCoroutine<Unit> { cont ->
                                map.setOnMapLoadedCallback {
                                    if (cont.isActive) cont.resume(Unit)
                                }
                            }
                        }
                        map.setOnMapLoadedCallback(null)
                        delay(300L)
                    }

                    withTimeoutOrNull(2500L) {
                        suspendCancellableCoroutine { cont ->
                            map.snapshot { bmp ->
                                if (cont.isActive) cont.resume(bmp)
                            }
                        }
                    }
                } else null

                val file = withContext(Dispatchers.IO) {
                    ReporteAuditoriaRutaPdf.generarPDF(
                        context = context,
                        uiState = uiState,
                        mapSnapshot = mapSnapshot
                    )
                }
                pdfGeneradoFile = file
            } catch (e: Exception) {
                Log.e("HistorialRutaPdf", "Error generando PDF", e)
                Toast.makeText(context, "Error al generar PDF: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                if (prevCapa != CapaMapa.TODO) {
                    viewModel.seleccionarCapa(prevCapa)
                }
                if (map != null && prevCamera != null) {
                    try {
                        map.setOnMapLoadedCallback(null)
                        map.moveCamera(CameraUpdateFactory.newCameraPosition(prevCamera))
                    } catch (_: Exception) { }
                }
                isGeneratingPdf = false
            }
        }
    }

    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(LatLng(19.4768, -96.5897), 12f)
    }

    // Pausar/reanudar listeners en tiempo real según el ciclo de vida de la pantalla
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.setPantallaActiva(true)
                Lifecycle.Event.ON_STOP -> viewModel.setPantallaActiva(false)
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.setPantallaActiva(false)
        }
    }

    // Encuadre automático SOLO al iniciar una consulta o al llegar los primeros datos (sin mover la cámara en vivo)
    LaunchedEffect(uiState.cameraResetToken) {
        if (uiState.cameraResetToken == 0L) return@LaunchedEffect
        val pts = mutableListOf<LatLng>()
        uiState.puntos.forEach { if (it.lat != 0.0 && it.lng != 0.0) pts.add(LatLng(it.lat, it.lng)) }
        uiState.ventas.forEach { if (it.latLng.latitude != 0.0) pts.add(it.latLng) }
        uiState.clientesOmitidos.forEach { if (it.latLng.latitude != 0.0) pts.add(it.latLng) }

        if (pts.size >= 2) {
            try {
                val builder = LatLngBounds.Builder()
                pts.forEach { builder.include(it) }
                val bounds = builder.build()
                val dist = FloatArray(1)
                Location.distanceBetween(
                    bounds.southwest.latitude, bounds.southwest.longitude,
                    bounds.northeast.latitude, bounds.northeast.longitude,
                    dist
                )
                if (dist[0] < 60f) {
                    cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(bounds.center, 16f), 700)
                } else {
                    cameraPositionState.animate(CameraUpdateFactory.newLatLngBounds(bounds, 140), 700)
                }
            } catch (e: Exception) {
                Log.e("HistorialRuta", "Error de cámara", e)
            }
        } else if (pts.size == 1) {
            cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(pts.first(), 16f), 700)
        }
    }

    // Volar cámara cuando el usuario toca un evento de cronología o auditoría
    LaunchedEffect(uiState.focusRequestId) {
        val target = uiState.focusedPoint
        if (uiState.focusRequestId > 0L && target != null) {
            try {
                cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(target, 17f), 650)
            } catch (_: Exception) { }
        }
    }

    // Bucle de reproducción del recorrido (Replay)
    LaunchedEffect(uiState.replayActivo, isPlayingReplay, uiState.puntos.size) {
        if (!uiState.replayActivo) {
            isPlayingReplay = false
            return@LaunchedEffect
        }
        while (isPlayingReplay && uiState.puntos.isNotEmpty()) {
            delay(450L)
            val next = uiState.replayIndex + 1
            if (next >= uiState.puntos.size) {
                isPlayingReplay = false
            } else {
                viewModel.actualizarReplayIndex(next)
            }
        }
    }

    val fmtHoraLive = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    DeliveryTheme(darkTheme = isDark) {
        BottomSheetScaffold(
            scaffoldState = scaffoldState,
            sheetPeekHeight = if (uiState.consultaIniciada) 195.dp else 96.dp,
            sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            sheetContainerColor = MaterialTheme.colorScheme.surface,
            sheetShadowElevation = 14.dp,
            sheetDragHandle = {
                Box(
                    modifier = Modifier
                        .padding(top = 10.dp, bottom = 6.dp)
                        .width(42.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f))
                )
            },
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                "Auditoría de Ruta",
                                fontWeight = FontWeight.Black,
                                fontSize = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (uiState.consultaIniciada && uiState.enTiempoReal) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(DelisaGreenDark)
                                    )
                                    val horaTxt = if (uiState.ultimaActualizacionMs > 0L) {
                                        " • ${fmtHoraLive.format(Date(uiState.ultimaActualizacionMs))}"
                                    } else ""
                                    Text(
                                        text = "EN VIVO$horaTxt",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Black,
                                        color = DelisaGreenDark,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = DelisaRed)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                    actions = {
                        if (uiState.consultaIniciada && uiState.puntos.size >= 2) {
                            IconButton(onClick = {
                                val activar = !uiState.replayActivo
                                viewModel.toggleReplay(activar)
                                isPlayingReplay = activar
                            }) {
                                Icon(
                                    imageVector = if (uiState.replayActivo) Icons.Rounded.StopCircle else Icons.Rounded.PlayCircle,
                                    contentDescription = "Reproducir recorrido",
                                    tint = if (uiState.replayActivo) DelisaRed else DelisaBlueDark
                                )
                            }
                        }
                        if (uiState.consultaIniciada) {
                            IconButton(
                                onClick = { exportarPdfDelDia() },
                                enabled = !uiState.isLoading && !isGeneratingPdf
                            ) {
                                if (isGeneratingPdf) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = DelisaRed
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.PictureAsPdf,
                                        contentDescription = "Generar reporte PDF del día",
                                        tint = DelisaRed
                                    )
                                }
                            }
                        }
                        RouteAndDatePicker(
                            selectedRuta = uiState.selectedRuta ?: "Elegir ruta",
                            selectedDate = uiState.selectedDate,
                            rutas = uiState.rutas.map { it.nombre },
                            onRutaSelect = { viewModel.seleccionarRuta(it) },
                            onDateSelect = { viewModel.seleccionarFecha(it) }
                        )
                    }
                )
            },
            sheetContent = {
                HistorialBottomSheetContent(
                    uiState = uiState,
                    selectedTab = selectedTab,
                    onSelectTab = { tab ->
                        selectedTab = tab
                        scope.launch {
                            if (scaffoldState.bottomSheetState.currentValue == SheetValue.PartiallyExpanded) {
                                scaffoldState.bottomSheetState.expand()
                            }
                        }
                    },
                    onSelectFiltroAuditoria = { viewModel.seleccionarFiltroAuditoria(it) },
                    onFocusEvent = { latLng, ventaId ->
                        viewModel.enfocarCoordenada(latLng, ventaId)
                        scope.launch { scaffoldState.bottomSheetState.partialExpand() }
                    },
                    onVerDetalleVenta = { ventaId ->
                        navController.navigate("detalle_venta_admin/$ventaId?mostrarAcciones=false")
                    },
                    onDemoClick = { viewModel.cargarDemoData() },
                    onExportPdf = { exportarPdfDelDia() },
                    isGeneratingPdf = isGeneratingPdf
                )
            },
            containerColor = MaterialTheme.colorScheme.background
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                GoogleMap(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { mapSizePx = it },
                    cameraPositionState = cameraPositionState,
                    properties = MapProperties(mapType = MapType.NORMAL),
                    uiSettings = MapUiSettings(zoomControlsEnabled = false, compassEnabled = true),
                    onMapLoaded = { mapIsReady = true },
                    onMapClick = { viewModel.seleccionarVenta(null) }
                ) {
                    @OptIn(MapsComposeExperimentalApi::class)
                    MapEffect(Unit) { map ->
                        googleMapRef = map
                        mapIsReady = true
                    }
                    val capa = uiState.capaActiva

                    // 1. Trazo GPS coloreado por velocidad
                    if (capa == CapaMapa.TODO || capa == CapaMapa.CONDUCCION || capa == CapaMapa.PARADAS) {
                        uiState.segments.forEachIndexed { idx, segment ->
                            key(idx, segment.color, segment.points.size) {
                                Polyline(
                                    points = segment.points,
                                    color = Color(segment.color.toInt()),
                                    width = 10f,
                                    jointType = JointType.ROUND,
                                    startCap = RoundCap(),
                                    endCap = RoundCap(),
                                    geodesic = false
                                )
                            }
                        }
                    }

                    // 2. Línea punteada de discrepancia Tienda <-> Punto de Cobro
                    val selVenta = uiState.selectedVenta
                    if (selVenta != null && selVenta.tiendaLatLng != null) {
                        val distRes = FloatArray(1)
                        Location.distanceBetween(
                            selVenta.latLng.latitude, selVenta.latLng.longitude,
                            selVenta.tiendaLatLng.latitude, selVenta.tiendaLatLng.longitude,
                            distRes
                        )
                        if (distRes[0] >= 12f) {
                            Polyline(
                                points = listOf(selVenta.tiendaLatLng, selVenta.latLng),
                                color = DelisaRed,
                                width = 7f,
                                pattern = listOf(Dash(18f), Gap(12f))
                            )
                            MarkerComposable(
                                "tienda_ref_${selVenta.id}",
                                distRes[0].toInt(),
                                state = rememberMarkerState(key = "tienda_ref_${selVenta.id}", position = selVenta.tiendaLatLng),
                                title = "Ubicación oficial: ${selVenta.clienteNombre}",
                                snippet = "Discrepancia al cobrar: ${distRes[0].toInt()}m"
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = DelisaBlueDark,
                                    border = BorderStroke(2.dp, Color.White),
                                    shadowElevation = 6.dp
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(Icons.Rounded.Store, null, tint = Color.White, modifier = Modifier.size(14.dp))
                                        Text("TIENDA", fontSize = 9.5.sp, fontWeight = FontWeight.Black, color = Color.White)
                                    }
                                }
                            }
                        }
                    }

                    // 3. Inicio y fin de ruta (Píldoras modernas con hora)
                    if (uiState.puntos.isNotEmpty() && (capa == CapaMapa.TODO || capa == CapaMapa.CONDUCCION)) {
                        val start = uiState.puntos.first()
                        val end = uiState.puntos.last()
                        val fmtHoraPin = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

                        MarkerComposable(
                            "start_${start.ts.seconds}_${start.bat}",
                            state = rememberMarkerState(key = "start_${start.ts.seconds}", position = LatLng(start.lat, start.lng)),
                            title = "Inicio de ruta",
                            snippet = "${fmtHoraPin.format(start.ts.toDate())} • Batería: ${start.bat}%"
                        ) {
                            RutaEndpointPin(
                                etiqueta = "INICIO ${fmtHoraPin.format(start.ts.toDate())}",
                                icono = Icons.Rounded.Flag,
                                color = DelisaBlueDark
                            )
                        }
                        MarkerComposable(
                            "end_${end.ts.seconds}_${end.bat}",
                            state = rememberMarkerState(key = "end_${end.ts.seconds}", position = LatLng(end.lat, end.lng)),
                            title = "Fin / Última posición",
                            snippet = "${fmtHoraPin.format(end.ts.toDate())} • Batería: ${end.bat}%",
                            zIndex = 2f
                        ) {
                            RutaEndpointPin(
                                etiqueta = "FIN ${fmtHoraPin.format(end.ts.toDate())}",
                                icono = Icons.Rounded.SportsScore,
                                color = DelisaGreenDark
                            )
                        }
                    }

                    // 4. Incidencias de conducción y paradas ociosas (Marker nativo con BitmapDescriptor en Canvas + LruCache)
                    if (mapIsReady && (capa == CapaMapa.TODO || capa == CapaMapa.CONDUCCION || capa == CapaMapa.PARADAS || capa == CapaMapa.FANTASMAS)) {
                        uiState.incidencias.forEach { inc ->
                            val mostrar = when (capa) {
                                CapaMapa.CONDUCCION -> inc.tipo in listOf("EXCESO_VELOCIDAD", "FRENON_BRUSCO", "ACELERON_BRUSCO", "BACHE_O_TOPE", "GPS_SIMULADO")
                                CapaMapa.PARADAS -> inc.tipo == "PARADA_LARGA"
                                CapaMapa.FANTASMAS -> inc.tipo == "GPS_SIMULADO"
                                else -> true
                            }
                            if (mostrar) {
                                val title = when (inc.tipo) {
                                    "GPS_SIMULADO" -> "🛑 GPS Simulado"
                                    "EXCESO_VELOCIDAD" -> "🚀 Exceso de Velocidad"
                                    "FRENON_BRUSCO" -> "⚠️ Frenón Brusco"
                                    "ACELERON_BRUSCO" -> "⚡ Acelerón Brusco"
                                    "BACHE_O_TOPE" -> "🚧 Bache / Tope"
                                    else -> "⏳ Parada Ociosa"
                                }
                                key("inc_${inc.tipo}_${inc.timestamp}") {
                                    val iconIncidencia = remember(inc.tipo, inc.descripcion, density, mapIsReady) {
                                        if (!mapIsReady) null
                                        else createIncidenciaMarkerBitmap(
                                            tipo = inc.tipo,
                                            descripcion = inc.descripcion,
                                            density = density
                                        )
                                    }
                                    Marker(
                                        state = rememberMarkerState(key = "inc_${inc.tipo}_${inc.timestamp}", position = inc.latLng),
                                        title = title,
                                        snippet = inc.descripcion,
                                        anchor = Offset(0.5f, 0.5f),
                                        icon = iconIncidencia ?: BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_ORANGE),
                                        zIndex = if (inc.tipo == "GPS_SIMULADO" || inc.tipo == "EXCESO_VELOCIDAD") 3f else 1.5f
                                    )
                                }
                            }
                        }
                    }

                    // 5. Clientes omitidos del itinerario (Marker nativo con Canvas + LruCache y foto en background)
                    if (mapIsReady && (capa == CapaMapa.TODO || capa == CapaMapa.OMITIDOS)) {
                        uiState.clientesOmitidos.forEach { om ->
                            if (om.latLng.latitude == 0.0 && om.latLng.longitude == 0.0) return@forEach
                            key(om.clienteId, om.fotoUrl) {
                                val markerState = rememberMarkerState(key = "omitido_${om.clienteId}", position = om.latLng)
                                val ordenTxt = if (om.ordenVisita > 0) "${om.ordenVisita}" else "!"
                                val photoCacheKey = remember(om.clienteId, om.fotoUrl, ordenTxt, density) {
                                    if (om.fotoUrl.isNullOrBlank()) null
                                    else "omit_img_${om.clienteId}_${om.fotoUrl.hashCode()}_${ordenTxt}_${(density * 10).toInt()}"
                                }
                                val placeholderIcon = remember(ordenTxt, density, mapIsReady) {
                                    if (!mapIsReady) null
                                    else getOrCreateOmitidoPlaceholderIcon(ordenTxt, density)
                                }
                                val initialIcon = remember(photoCacheKey, placeholderIcon) {
                                    photoCacheKey?.let { HistorialPinBitmapCache.get(it) } ?: placeholderIcon
                                }
                                val markerIcon by produceState<BitmapDescriptor?>(
                                    initialValue = initialIcon,
                                    key1 = photoCacheKey,
                                    key2 = mapIsReady
                                ) {
                                    if (!mapIsReady || photoCacheKey == null) {
                                        value = placeholderIcon
                                        return@produceState
                                    }
                                    HistorialPinBitmapCache.get(photoCacheKey)?.let {
                                        value = it
                                        return@produceState
                                    }
                                    val url = om.fotoUrl ?: return@produceState
                                    val bmpFinal = HistorialPinBitmapCache.photoSemaphore.withPermit {
                                        val foto = cargarFotoSeguraParaCanvas(context, url, 150)
                                        if (foto != null) {
                                            withContext(Dispatchers.Default) {
                                                renderOmitidoMarkerBitmap(ordenTxt, density, foto)
                                            }
                                        } else null
                                    }
                                    if (bmpFinal != null) {
                                        val desc = safeBitmapDescriptor(bmpFinal)
                                        if (desc != null) {
                                            HistorialPinBitmapCache.put(photoCacheKey, desc)
                                            value = desc
                                        }
                                    }
                                }

                                Marker(
                                    state = markerState,
                                    title = "Omitido (#${om.ordenVisita}): ${om.nombreNegocio}",
                                    snippet = "Titular: ${om.nombreDueno} • Sin visita registrada",
                                    anchor = Offset(0.5f, 0.5f),
                                    icon = markerIcon ?: placeholderIcon ?: BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED)
                                )
                            }
                        }
                    }

                    // 6. Ventas y Visitas con riesgo de fantasma (Marker nativo con Canvas + LruCache y foto en background)
                    if (mapIsReady && (capa == CapaMapa.TODO || capa == CapaMapa.VENTAS || capa == CapaMapa.FANTASMAS || capa == CapaMapa.EXTRAS)) {
                        val listaVentasMapa = when (capa) {
                            CapaMapa.FANTASMAS -> uiState.ventas.filter { it.nivelRiesgo != NivelRiesgoVenta.VERIFICADA }
                            CapaMapa.EXTRAS -> uiState.ventas.filter { it.fueraDeItinerario }
                            else -> uiState.ventas
                        }
                        val surfaceArgb = MaterialTheme.colorScheme.surface.toArgb()

                        listaVentasMapa.forEach { venta ->
                            if (venta.latLng.latitude == 0.0 && venta.latLng.longitude == 0.0) return@forEach
                            key(venta.id, venta.fotoUrl, venta.nivelRiesgo) {
                                val markerState = rememberMarkerState(key = "venta_${venta.id}", position = venta.latLng)
                                val isSelected = uiState.selectedVenta?.id == venta.id
                                val ringColor = when {
                                    venta.estado == "CANCELADA" -> Color.Gray
                                    venta.nivelRiesgo == NivelRiesgoVenta.POSIBLE_FANTASMA -> DelisaRed
                                    venta.nivelRiesgo == NivelRiesgoVenta.REVISAR -> WarningOrange
                                    else -> DelisaGreenDark
                                }
                                val ringColorArgb = ringColor.toArgb()
                                val photoCacheKey = remember(
                                    venta.id,
                                    venta.fotoUrl,
                                    ringColorArgb,
                                    isSelected,
                                    venta.fueraDeItinerario,
                                    surfaceArgb,
                                    density
                                ) {
                                    if (venta.fotoUrl.isNullOrBlank()) null
                                    else "vta_img_${venta.id}_${venta.fotoUrl.hashCode()}_${ringColorArgb}_${isSelected}_${venta.fueraDeItinerario}_${surfaceArgb}_${(density * 10).toInt()}"
                                }
                                val placeholderIcon = remember(
                                    ringColorArgb,
                                    isSelected,
                                    venta.fueraDeItinerario,
                                    surfaceArgb,
                                    density,
                                    mapIsReady
                                ) {
                                    if (!mapIsReady) null
                                    else getOrCreateVentaPlaceholderIcon(
                                        ringColorArgb = ringColorArgb,
                                        surfaceArgb = surfaceArgb,
                                        isSelected = isSelected,
                                        fueraDeItinerario = venta.fueraDeItinerario,
                                        density = density
                                    )
                                }
                                val initialIcon = remember(photoCacheKey, placeholderIcon) {
                                    photoCacheKey?.let { HistorialPinBitmapCache.get(it) } ?: placeholderIcon
                                }
                                val markerIcon by produceState<BitmapDescriptor?>(
                                    initialValue = initialIcon,
                                    key1 = photoCacheKey,
                                    key2 = mapIsReady
                                ) {
                                    if (!mapIsReady || photoCacheKey == null) {
                                        value = placeholderIcon
                                        return@produceState
                                    }
                                    HistorialPinBitmapCache.get(photoCacheKey)?.let {
                                        value = it
                                        return@produceState
                                    }
                                    val url = venta.fotoUrl ?: return@produceState
                                    val bmpFinal = HistorialPinBitmapCache.photoSemaphore.withPermit {
                                        val foto = cargarFotoSeguraParaCanvas(context, url, 160)
                                        if (foto != null) {
                                            withContext(Dispatchers.Default) {
                                                renderVentaMarkerBitmap(
                                                    ringColorArgb = ringColorArgb,
                                                    surfaceArgb = surfaceArgb,
                                                    isSelected = isSelected,
                                                    fueraDeItinerario = venta.fueraDeItinerario,
                                                    density = density,
                                                    photo = foto
                                                )
                                            }
                                        } else null
                                    }
                                    if (bmpFinal != null) {
                                        val desc = safeBitmapDescriptor(bmpFinal)
                                        if (desc != null) {
                                            HistorialPinBitmapCache.put(photoCacheKey, desc)
                                            value = desc
                                        }
                                    }
                                }

                                val anchorY = remember(isSelected, venta.fueraDeItinerario) {
                                    calcularAnchorYPinVenta(isSelected, venta.fueraDeItinerario)
                                }

                                Marker(
                                    state = markerState,
                                    title = venta.clienteNombre,
                                    snippet = "Venta $${venta.total.toInt()} • Riesgo ${venta.scoreRiesgo}%" +
                                        if (venta.fueraDeItinerario) " • No programado" else "",
                                    anchor = Offset(0.5f, anchorY),
                                    zIndex = if (isSelected) 4f else 2f,
                                    icon = markerIcon ?: placeholderIcon ?: BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_GREEN),
                                    onClick = {
                                        viewModel.seleccionarVenta(venta)
                                        false
                                    }
                                )
                            }
                        }
                    }

                    // 7. Camioneta animada en Modo Replay
                    if (uiState.replayActivo && uiState.puntos.isNotEmpty()) {
                        val pActual = uiState.puntos[uiState.replayIndex.coerceIn(0, uiState.puntos.lastIndex)]
                        val replayState = rememberMarkerState(
                            key = "replay_van",
                            position = LatLng(pActual.lat, pActual.lng)
                        )
                        LaunchedEffect(pActual) {
                            replayState.position = LatLng(pActual.lat, pActual.lng)
                        }
                        MarkerComposable(state = replayState) {
                            Surface(
                                shape = CircleShape,
                                color = DelisaRed,
                                border = BorderStroke(2.5.dp, Color.White),
                                shadowElevation = 8.dp,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Rounded.LocalShipping,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Chips flotantes de capas sobre el mapa (solo cuando ya se inició una consulta)
                if (uiState.consultaIniciada) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .zIndex(8f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CapaMapa.entries.forEach { capa ->
                            val activa = uiState.capaActiva == capa
                            val conteo = when (capa) {
                                CapaMapa.VENTAS -> uiState.ventas.size
                                CapaMapa.FANTASMAS -> uiState.ventas.count { it.nivelRiesgo != NivelRiesgoVenta.VERIFICADA }
                                CapaMapa.CONDUCCION -> uiState.resumenConduccion.excesosCount +
                                        uiState.resumenConduccion.frenonesCount +
                                        uiState.resumenConduccion.aceleronesCount +
                                        uiState.resumenConduccion.bachesTopesCount
                                CapaMapa.PARADAS -> uiState.resumenConduccion.paradasOciosasCount
                                CapaMapa.OMITIDOS -> uiState.clientesOmitidos.size
                                CapaMapa.EXTRAS -> uiState.resumenComercial.fueraDeItinerarioCount
                                CapaMapa.TODO -> 0
                            }
                            val activeColor = if (capa == CapaMapa.EXTRAS) DelisaBlueDark else DelisaRed
                            Surface(
                                onClick = { viewModel.seleccionarCapa(capa) },
                                shape = RoundedCornerShape(20.dp),
                                color = if (activa) activeColor else MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                                shadowElevation = 4.dp,
                                border = BorderStroke(
                                    1.dp,
                                    when {
                                        activa -> activeColor
                                        capa == CapaMapa.EXTRAS && conteo > 0 -> DelisaBlueDark.copy(alpha = 0.45f)
                                        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)
                                    }
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(
                                        text = if (conteo > 0) "${capa.etiqueta} ($conteo)" else capa.etiqueta,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = when {
                                            activa -> Color.White
                                            capa == CapaMapa.EXTRAS && conteo > 0 -> DelisaBlueDark
                                            else -> MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // Pantalla guía inicial: pedir seleccionar ruta y día antes de consultar Firestore
                if (!uiState.consultaIniciada) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f))
                            .padding(horizontal = 20.dp)
                            .zIndex(15f),
                        contentAlignment = Alignment.Center
                    ) {
                        SelectorAuditoriaInicialCard(
                            rutas = uiState.rutas.map { it.nombre },
                            selectedRuta = uiState.selectedRuta,
                            selectedDate = uiState.selectedDate,
                            esHoy = viewModel.esHoy(uiState.selectedDate),
                            cargandoRutas = uiState.isLoading && uiState.rutas.isEmpty(),
                            onRutaSelect = { viewModel.seleccionarRuta(it) },
                            onDateSelect = { viewModel.seleccionarFecha(it) },
                            onIniciarAuditoria = { viewModel.iniciarAuditoria() }
                        )
                    }
                }

                // Reproductor Replay o Tarjeta de Venta seleccionada sobre el mapa
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .zIndex(10f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (uiState.replayActivo && uiState.puntos.isNotEmpty()) {
                        ReplayControlBar(
                            puntos = uiState.puntos,
                            index = uiState.replayIndex,
                            isPlaying = isPlayingReplay,
                            onTogglePlay = { isPlayingReplay = !isPlayingReplay },
                            onSeek = {
                                isPlayingReplay = false
                                viewModel.actualizarReplayIndex(it)
                            },
                            onClose = {
                                isPlayingReplay = false
                                viewModel.toggleReplay(false)
                            }
                        )
                    }

                    uiState.selectedVenta?.let { venta ->
                        VentaInformativaCard(
                            venta = venta,
                            onClose = { viewModel.seleccionarVenta(null) },
                            onVerDetalle = {
                                navController.navigate("detalle_venta_admin/${venta.id}?mostrarAcciones=false")
                            }
                        )
                    }
                }

                if (uiState.isLoading) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.45f))
                            .zIndex(20f),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = DelisaRed)
                    }
                }
            }
        }

        pdfGeneradoFile?.let { file ->
            AlertDialog(
                onDismissRequest = { pdfGeneradoFile = null },
                icon = {
                    Icon(
                        Icons.Rounded.PictureAsPdf,
                        contentDescription = null,
                        tint = DelisaRed,
                        modifier = Modifier.size(32.dp)
                    )
                },
                title = {
                    Text("Reporte del día listo", fontWeight = FontWeight.Black, fontSize = 17.sp)
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "Se generó el informe completo con mapa, métricas comerciales, auditoría antifraude, itinerario, paradas e incidencias de conducción.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ) {
                            Text(
                                text = file.name,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            pdfGeneradoFile = null
                            abrirPdf(file)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = DelisaRed, contentColor = Color.White),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("ABRIR PDF", fontWeight = FontWeight.Black, fontSize = 12.sp)
                    }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = { pdfGeneradoFile = null }) {
                            Text("Cerrar", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OutlinedButton(
                            onClick = {
                                pdfGeneradoFile = null
                                compartirPdf(file)
                            },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.Share, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("COMPARTIR", fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun ReplayControlBar(
    puntos: List<PuntoHistorial>,
    index: Int,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    onSeek: (Int) -> Unit,
    onClose: () -> Unit
) {
    val punto = puntos[index.coerceIn(0, puntos.lastIndex)]
    val horaFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(onClick = onTogglePlay, modifier = Modifier.size(34.dp)) {
                        Icon(
                            if (isPlaying) Icons.Rounded.PauseCircle else Icons.Rounded.PlayCircle,
                            contentDescription = null,
                            tint = DelisaRed,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "${horaFmt.format(punto.ts.toDate())} • ${punto.vel.toInt()} km/h",
                            fontWeight = FontWeight.Black,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Bat ${punto.bat}% • Precisión ±${punto.acc.toInt()}m",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Close, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Slider(
                value = index.toFloat(),
                onValueChange = { onSeek(it.toInt()) },
                valueRange = 0f..(puntos.lastIndex.coerceAtLeast(1)).toFloat(),
                colors = SliderDefaults.colors(thumbColor = DelisaRed, activeTrackColor = DelisaRed)
            )
        }
    }
}

@Composable
private fun HistorialBottomSheetContent(
    uiState: HistorialUiState,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    onSelectFiltroAuditoria: (FiltroAuditoriaVentas) -> Unit,
    onFocusEvent: (LatLng, String?) -> Unit,
    onVerDetalleVenta: (String) -> Unit,
    onDemoClick: () -> Unit,
    onExportPdf: () -> Unit,
    isGeneratingPdf: Boolean
) {
    val fmtMoneda = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-MX")) }

    if (!uiState.consultaIniciada) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "Listo para auditar",
                fontWeight = FontWeight.Black,
                fontSize = 13.5.sp,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Elige una ruta y fecha arriba para consultar recorrido, ventas y alertas.",
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 175.dp, max = 560.dp)
    ) {
        // Barra resumen siempre visible en Peek
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MiniStatPill("Venta", fmtMoneda.format(uiState.resumenComercial.ventaTotalDinero), DelisaGreenDark)
            MiniStatPill("Manejo", "${uiState.resumenConduccion.scoreManejo}/100", scoreColor(uiState.resumenConduccion.scoreManejo))
            MiniStatPill("Dist.", "${"%.1f".format(uiState.distanciaTotalKm)} km", DelisaBlueDark)
            MiniStatPill(
                "Alertas",
                "${uiState.resumenComercial.fantasmasCount + uiState.resumenConduccion.excesosCount + uiState.resumenConduccion.frenonesCount}",
                if (uiState.resumenComercial.fantasmasCount > 0) DelisaRed else WarningOrange
            )
        }

        // Pestañas del Centro de Auditoría
        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = DelisaRed
        ) {
            listOf("Resumen", "Cronología (${uiState.cronologia.size})", "Auditoría (${uiState.ventas.size})").forEachIndexed { idx, label ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { onSelectTab(idx) },
                    text = {
                        Text(
                            text = label,
                            fontSize = 11.5.sp,
                            fontWeight = if (selectedTab == idx) FontWeight.Black else FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                )
            }
        }

        when (selectedTab) {
            0 -> TabResumenRuta(
                uiState = uiState,
                fmtMoneda = fmtMoneda,
                onDemoClick = onDemoClick,
                onExportPdf = onExportPdf,
                isGeneratingPdf = isGeneratingPdf
            )
            1 -> TabCronologiaRuta(cronologia = uiState.cronologia, onFocusEvent = onFocusEvent)
            2 -> TabAuditoriaVentas(
                uiState = uiState,
                fmtMoneda = fmtMoneda,
                onSelectFiltro = onSelectFiltroAuditoria,
                onFocusEvent = onFocusEvent,
                onVerDetalleVenta = onVerDetalleVenta
            )
        }
    }
}

@Composable
private fun MiniStatPill(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontWeight = FontWeight.Black, fontSize = 14.sp, color = color, maxLines = 1)
        Text(label, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TabResumenRuta(
    uiState: HistorialUiState,
    fmtMoneda: NumberFormat,
    onDemoClick: () -> Unit,
    onExportPdf: () -> Unit,
    isGeneratingPdf: Boolean
) {
    val cond = uiState.resumenConduccion
    val com = uiState.resumenComercial

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (uiState.puntos.isEmpty() && uiState.ventas.isEmpty()) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = uiState.error ?: "Selecciona una ruta y fecha para auditar la jornada.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = onDemoClick,
                        colors = ButtonDefaults.buttonColors(containerColor = DelisaRed.copy(alpha = 0.12f), contentColor = DelisaRed),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Ver Demo de Telemetría", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
            return
        }

        // Tarjeta 1: Comportamiento Comercial y Riesgo de Ventas Fantasma
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.PointOfSale, null, tint = DelisaRed, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("DESEMPEÑO COMERCIAL Y AUDITORÍA", fontWeight = FontWeight.Black, fontSize = 12.sp)
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    MetricBox("Venta Total", fmtMoneda.format(com.ventaTotalDinero))
                    MetricBox("Tickets", "${com.ticketsCount}")
                    MetricBox("Prom.", fmtMoneda.format(com.ticketPromedio))
                    MetricBox("Estancia", if (com.tiempoPromedioPermanenciaSeg > 0) formatearSegundos(com.tiempoPromedioPermanenciaSeg) else "N/D")
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusChip("✓ ${com.verificadasCount} Verif.", DelisaGreenDark, Modifier.weight(1f))
                    StatusChip("⚠ ${com.revisarCount} Revisar", WarningOrange, Modifier.weight(1f))
                    StatusChip("🚨 ${com.fantasmasCount} Fantasma", DelisaRed, Modifier.weight(1f))
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    val itinerarioTxt = if (com.programadosItinerarioCount > 0) {
                        "${com.atendidosItinerarioCount}/${com.programadosItinerarioCount} atendidos (${com.omitidosCount} omitidos)"
                    } else "Sin itinerario asignado"
                    Text("Itinerario: $itinerarioTxt", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (com.visitasSinVentaCount > 0 || com.canceladasCount > 0) {
                        Text(
                            "Sin venta: ${com.visitasSinVentaCount} • Anuladas: ${com.canceladasCount}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (com.fueraDeItinerarioCount > 0) {
                    Surface(
                        color = DelisaBlueDark.copy(alpha = 0.10f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, DelisaBlueDark.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Info,
                                contentDescription = null,
                                tint = DelisaBlueDark,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "${com.fueraDeItinerarioCount} visita(s) a cliente(s) no programado(s) en el itinerario de hoy (extra)",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = DelisaBlueDark
                            )
                        }
                    }
                }
            }
        }

        // Tarjeta 2: Conducción y Telemetría Vehicular
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.LocalShipping, null, tint = DelisaBlueDark, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("CONDUCCIÓN Y TELEMETRÍA", fontWeight = FontWeight.Black, fontSize = 12.sp)
                    }
                    Surface(
                        color = scoreColor(cond.scoreManejo).copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            "Score ${cond.scoreManejo}/100",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            fontWeight = FontWeight.Black,
                            fontSize = 11.sp,
                            color = scoreColor(cond.scoreManejo)
                        )
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    MetricBox("V. Máx", "${uiState.velocidadMaxima.toInt()} km/h")
                    MetricBox("En ruta", formatearMinutosCorto(cond.tiempoMovimientoMin))
                    MetricBox("Detenido", formatearMinutosCorto(cond.tiempoDetenidoMin))
                    val batTxt = if (cond.bateriaInicio >= 0) "${cond.bateriaInicio}%→${cond.bateriaFin}%" else "N/D"
                    MetricBox("Batería", batTxt)
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusChip("Excesos: ${cond.excesosCount}", if (cond.excesosCount > 0) DelisaRed else DelisaGreenDark, Modifier.weight(1f))
                    StatusChip("Frenones: ${cond.frenonesCount}", if (cond.frenonesCount > 0) WarningOrange else DelisaGreenDark, Modifier.weight(1f))
                    StatusChip("Acelerones: ${cond.aceleronesCount}", if (cond.aceleronesCount > 0) WarningOrange else DelisaGreenDark, Modifier.weight(1f))
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusChip(
                        "Baches/Topes: ${cond.bachesTopesCount}",
                        if (cond.bachesTopesCount > 0) Color(0xFFF9A825) else DelisaGreenDark,
                        Modifier.weight(1f)
                    )
                    StatusChip(
                        "Ociosas: ${cond.paradasOciosasCount}",
                        if (cond.paradasOciosasCount > 0) WarningOrange else DelisaGreenDark,
                        Modifier.weight(1f)
                    )
                    StatusChip(
                        "Clientes: ${cond.paradasProductivasCount}",
                        DelisaBlueDark,
                        Modifier.weight(1f)
                    )
                }

                if (cond.mockGpsCount > 0) {
                    Surface(
                        color = DelisaRed.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "🚨 Alerta crítica: ${cond.mockGpsCount} eventos de GPS Simulado (Mock Location) detectados.",
                            modifier = Modifier.padding(10.dp),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = DelisaRed
                        )
                    }
                }
            }
        }

        Button(
            onClick = onExportPdf,
            enabled = !isGeneratingPdf,
            modifier = Modifier.fillMaxWidth().height(46.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = DelisaRed, contentColor = Color.White)
        ) {
            if (isGeneratingPdf) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = Color.White
                )
                Spacer(Modifier.width(10.dp))
                Text("GENERANDO REPORTE PDF...", fontWeight = FontWeight.Black, fontSize = 12.sp)
            } else {
                Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("GENERAR REPORTE COMPLETO EN PDF", fontWeight = FontWeight.Black, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun TabCronologiaRuta(
    cronologia: List<EventoCronologia>,
    onFocusEvent: (LatLng, String?) -> Unit
) {
    val fmtHora = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    if (cronologia.isEmpty()) {
        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
            Text("Sin eventos cronológicos para este día.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(cronologia, key = { it.id }) { evt ->
            val accent = Color(evt.colorHex.toInt())
            val icono: ImageVector = when (evt.tipo) {
                TipoEventoCronologia.INICIO_JORNADA -> Icons.Rounded.Flag
                TipoEventoCronologia.FIN_JORNADA -> Icons.Rounded.SportsScore
                TipoEventoCronologia.VENTA -> Icons.Rounded.ShoppingBag
                TipoEventoCronologia.VISITA_SIN_VENTA -> Icons.Rounded.Store
                TipoEventoCronologia.VISITA_SOLO_PASO -> Icons.AutoMirrored.Rounded.DirectionsRun
                TipoEventoCronologia.PARADA_OCIOSA -> Icons.Rounded.PauseCircle
                TipoEventoCronologia.EXCESO_VELOCIDAD -> Icons.Rounded.Speed
                TipoEventoCronologia.FRENON_BRUSCO -> Icons.Rounded.Warning
                TipoEventoCronologia.ACELERON_BRUSCO -> Icons.Rounded.Bolt
                TipoEventoCronologia.BACHE_O_TOPE -> Icons.Rounded.Vibration
                TipoEventoCronologia.GPS_SIMULADO -> Icons.Rounded.GpsOff
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = evt.latLng != null) {
                        evt.latLng?.let { onFocusEvent(it, evt.ventaId) }
                    },
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.22f))
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (evt.timestampMs > 0L) fmtHora.format(Date(evt.timestampMs)) else "--:--",
                        fontWeight = FontWeight.Black,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(44.dp)
                    )
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(icono, null, tint = accent, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(evt.titulo, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(evt.subtitulo, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!evt.detalleExtra.isNullOrBlank()) {
                            Text(
                                evt.detalleExtra,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = accent,
                                maxLines = 2
                            )
                        }
                    }
                    if (evt.latLng != null) {
                        Icon(Icons.Rounded.MyLocation, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun TabAuditoriaVentas(
    uiState: HistorialUiState,
    fmtMoneda: NumberFormat,
    onSelectFiltro: (FiltroAuditoriaVentas) -> Unit,
    onFocusEvent: (LatLng, String?) -> Unit,
    onVerDetalleVenta: (String) -> Unit
) {
    val fmtHora = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FiltroAuditoriaVentas.entries.forEach { filtro ->
                val sel = uiState.filtroAuditoria == filtro
                val labelTxt = if (filtro == FiltroAuditoriaVentas.FUERA_ITINERARIO && uiState.resumenComercial.fueraDeItinerarioCount > 0) {
                    "${filtro.etiqueta} (${uiState.resumenComercial.fueraDeItinerarioCount})"
                } else {
                    filtro.etiqueta
                }
                FilterChip(
                    selected = sel,
                    onClick = { onSelectFiltro(filtro) },
                    label = { Text(labelTxt, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                )
            }
        }

        if (uiState.filtroAuditoria == FiltroAuditoriaVentas.OMITIDOS) {
            if (uiState.clientesOmitidos.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text("No hay clientes omitidos en el itinerario del día.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(uiState.clientesOmitidos, key = { it.clienteId }) { om ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onFocusEvent(om.latLng, null) },
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
                        ) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Surface(color = DelisaBlueDark.copy(alpha = 0.14f), shape = CircleShape, modifier = Modifier.size(36.dp)) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text("#${om.ordenVisita}", fontWeight = FontWeight.Black, fontSize = 12.sp, color = DelisaBlueDark)
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(om.nombreNegocio, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                                    Text("Titular: ${om.nombreDueno} • Sin visita registrada", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Icon(Icons.Rounded.LocationSearching, null, tint = DelisaBlueDark, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
            return
        }

        val ventasFiltradas = remember(uiState.ventas, uiState.filtroAuditoria) {
            when (uiState.filtroAuditoria) {
                FiltroAuditoriaVentas.TODAS -> uiState.ventas.sortedByDescending { it.scoreRiesgo }
                FiltroAuditoriaVentas.SOSPECHOSAS -> uiState.ventas.filter { it.nivelRiesgo != NivelRiesgoVenta.VERIFICADA }.sortedByDescending { it.scoreRiesgo }
                FiltroAuditoriaVentas.FUERA_RANGO -> uiState.ventas.filter { it.fueraDeRango || it.sinGpsVenta }
                FiltroAuditoriaVentas.FUERA_ITINERARIO -> uiState.ventas.filter { it.fueraDeItinerario }
                FiltroAuditoriaVentas.SIN_VENTA -> uiState.ventas.filter { it.total == 0.0 && !it.motivoVisita.isNullOrBlank() }
                else -> emptyList()
            }
        }

        if (ventasFiltradas.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                Text("Sin registros para este filtro.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(ventasFiltradas, key = { it.id }) { v ->
                    val riskColor = when {
                        v.estado == "CANCELADA" -> Color.Gray
                        v.nivelRiesgo == NivelRiesgoVenta.POSIBLE_FANTASMA -> DelisaRed
                        v.nivelRiesgo == NivelRiesgoVenta.REVISAR -> WarningOrange
                        else -> DelisaGreenDark
                    }
                    val riskLabel = when {
                        v.estado == "CANCELADA" -> "ANULADA"
                        v.nivelRiesgo == NivelRiesgoVenta.POSIBLE_FANTASMA -> "POSIBLE FANTASMA (${v.scoreRiesgo}%)"
                        v.nivelRiesgo == NivelRiesgoVenta.REVISAR -> "REVISAR (${v.scoreRiesgo}%)"
                        else -> "VERIFICADA"
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onFocusEvent(v.latLng, v.id) },
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                        border = BorderStroke(1.dp, riskColor.copy(alpha = 0.28f))
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(v.clienteNombre, fontWeight = FontWeight.Black, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val horaTxt = if (v.fechaMs > 0L) fmtHora.format(Date(v.fechaMs)) else "--:--"
                                    val montoTxt = if (v.total > 0.0) fmtMoneda.format(v.total) else "Sin venta (${v.motivoVisita ?: "N/D"})"
                                    Text("$horaTxt • $montoTxt", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = DelisaRed)
                                }
                                Column(
                                    horizontalAlignment = Alignment.End,
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Surface(color = riskColor.copy(alpha = 0.14f), shape = RoundedCornerShape(8.dp)) {
                                        Text(
                                            riskLabel,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Black,
                                            color = riskColor
                                        )
                                    }
                                    if (v.fueraDeItinerario) {
                                        Surface(
                                            color = DelisaBlueDark.copy(alpha = 0.12f),
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, DelisaBlueDark.copy(alpha = 0.28f))
                                        ) {
                                            Text(
                                                "NO PROGRAMADO HOY",
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                                fontSize = 8.5.sp,
                                                fontWeight = FontWeight.Black,
                                                color = DelisaBlueDark
                                            )
                                        }
                                    }
                                }
                            }

                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                val dTxt = if (v.distanciaMetros >= 0f) "${v.distanciaMetros.toInt()}m" else "Sin GPS"
                                val pTxt = if (v.permanenciaSeg > 0L) formatearSegundos(v.permanenciaSeg) else "0s"
                                Text("Dist: $dTxt • Estancia: $pTxt • Vel: ${v.velocidadAlCobrarKmh.toInt()} km/h", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }

                            if (v.razonesRiesgo.isNotEmpty()) {
                                Text(
                                    v.razonesRiesgo.joinToString(" • "),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = riskColor
                                )
                            }

                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                if (!v.fotoEvidenciaUrl.isNullOrBlank()) {
                                    Text("📸 Con foto", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = DelisaBlueDark, modifier = Modifier.align(Alignment.CenterVertically).padding(end = 12.dp))
                                }
                                TextButton(onClick = { onVerDetalleVenta(v.id) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                    Text("VER TICKET", fontWeight = FontWeight.Black, fontSize = 11.sp, color = DelisaRed)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricBox(label: String, value: String) {
    Column {
        Text(value, fontWeight = FontWeight.Black, fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurface)
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun StatusChip(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = color.copy(alpha = 0.12f),
        shape = RoundedCornerShape(10.dp)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Black,
            color = color,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun scoreColor(score: Int): Color = when {
    score >= 85 -> DelisaGreenDark
    score >= 65 -> WarningOrange
    else -> DelisaRed
}

@Composable
fun RouteAndDatePicker(
    selectedRuta: String,
    selectedDate: Date,
    rutas: List<String>,
    onRutaSelect: (String) -> Unit,
    onDateSelect: (Date) -> Unit
) {
    var showRutaMenu by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }
    val sdf = SimpleDateFormat("dd MMM", Locale.forLanguageTag("es-MX"))

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 8.dp)) {
        Box {
            Surface(
                onClick = { showRutaMenu = true },
                shape = RoundedCornerShape(12.dp),
                color = DelisaRed.copy(0.1f),
                modifier = Modifier.height(34.dp)
            ) {
                Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(selectedRuta.take(9), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = DelisaRed)
                    Icon(Icons.Default.ArrowDropDown, null, tint = DelisaRed, modifier = Modifier.size(16.dp))
                }
            }
            DropdownMenu(
                expanded = showRutaMenu,
                onDismissRequest = { showRutaMenu = false },
                modifier = Modifier.background(MaterialTheme.colorScheme.surface)
            ) {
                if (rutas.isEmpty()) {
                    DropdownMenuItem(
                        text = { Text("Cargando rutas...", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        onClick = { },
                        enabled = false
                    )
                } else {
                    rutas.forEach { ruta ->
                        DropdownMenuItem(
                            text = { Text(ruta, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface) },
                            onClick = {
                                onRutaSelect(ruta)
                                showRutaMenu = false
                            }
                        )
                    }
                }
            }
        }

        Spacer(Modifier.width(6.dp))

        Surface(
            onClick = { showDatePicker = true },
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(0.1f),
            modifier = Modifier.height(34.dp)
        ) {
            Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(sdf.format(selectedDate), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Default.CalendarToday, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(13.dp))
            }
        }
    }

    com.gruposanangel.delivery.ui.components.DelisaSingleDatePickerSheet(
        show = showDatePicker,
        onDismissRequest = { showDatePicker = false },
        initialDateMillis = selectedDate.time,
        titulo = "SELECCIONAR DÍA DE RUTA",
        onDateSelected = { ms ->
            onDateSelect(Date(ms))
        }
    )
}

@Composable
private fun SelectorAuditoriaInicialCard(
    rutas: List<String>,
    selectedRuta: String?,
    selectedDate: Date,
    esHoy: Boolean,
    cargandoRutas: Boolean,
    onRutaSelect: (String) -> Unit,
    onDateSelect: (Date) -> Unit,
    onIniciarAuditoria: () -> Unit
) {
    var showRutaMenu by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }
    val sdfLargo = remember { SimpleDateFormat("dd 'de' MMM yyyy", Locale.forLanguageTag("es-MX")) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = DelisaRed.copy(alpha = 0.12f),
                modifier = Modifier.size(54.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Route,
                        contentDescription = null,
                        tint = DelisaRed,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Auditar Ruta y Jornada",
                    fontWeight = FontWeight.Black,
                    fontSize = 17.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Selecciona la ruta y el día que deseas revisar. Si eliges hoy, el mapa y las métricas se actualizarán en tiempo real.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }

            // Selector de Ruta
            Box(modifier = Modifier.fillMaxWidth()) {
                Surface(
                    onClick = { showRutaMenu = true },
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
                    border = BorderStroke(
                        1.dp,
                        if (selectedRuta != null) DelisaRed.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LocalShipping,
                            contentDescription = null,
                            tint = DelisaRed,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "RUTA",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = when {
                                    selectedRuta != null -> selectedRuta
                                    cargandoRutas -> "Cargando rutas..."
                                    else -> "Selecciona una ruta..."
                                },
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Black,
                                color = if (selectedRuta != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.ArrowDropDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                DropdownMenu(
                    expanded = showRutaMenu,
                    onDismissRequest = { showRutaMenu = false },
                    modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                ) {
                    if (rutas.isEmpty()) {
                        DropdownMenuItem(
                            text = { Text(if (cargandoRutas) "Cargando rutas..." else "Sin rutas disponibles", fontSize = 12.sp) },
                            onClick = { },
                            enabled = false
                        )
                    } else {
                        rutas.forEach { ruta ->
                            DropdownMenuItem(
                                text = { Text(ruta, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface) },
                                onClick = {
                                    onRutaSelect(ruta)
                                    showRutaMenu = false
                                }
                            )
                        }
                    }
                }
            }

            // Selector de Fecha
            Surface(
                onClick = { showDatePicker = true },
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.CalendarToday,
                        contentDescription = null,
                        tint = DelisaBlueDark,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "DÍA DE AUDITORÍA",
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val fechaTxt = sdfLargo.format(selectedDate)
                        Text(
                            text = if (esHoy) "Hoy • $fechaTxt" else fechaTxt,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    if (esHoy) {
                        Surface(
                            color = DelisaGreenDark.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "EN VIVO",
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Black,
                                color = DelisaGreenDark
                            )
                        }
                    }
                }
            }

            Button(
                onClick = onIniciarAuditoria,
                enabled = !selectedRuta.isNullOrBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DelisaRed, contentColor = Color.White)
            ) {
                Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("AUDITAR RUTA", fontWeight = FontWeight.Black, fontSize = 13.sp)
            }
        }
    }

    com.gruposanangel.delivery.ui.components.DelisaSingleDatePickerSheet(
        show = showDatePicker,
        onDismissRequest = { showDatePicker = false },
        initialDateMillis = selectedDate.time,
        titulo = "SELECCIONAR DÍA DE RUTA",
        onDateSelected = { ms ->
            onDateSelect(Date(ms))
        }
    )
}

@Composable
fun VentaInformativaCard(
    venta: VentaMarker,
    onClose: () -> Unit,
    onVerDetalle: () -> Unit
) {
    val fmtMoneda = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-MX")) }
    val fmtHora = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    val (badgeTxt, badgeColor, badgeIcon) = when {
        venta.estado.equals("CANCELADA", ignoreCase = true) ->
            Triple("ANULADA", Color.Gray, Icons.Rounded.Cancel)
        venta.nivelRiesgo == NivelRiesgoVenta.POSIBLE_FANTASMA ->
            Triple("POSIBLE FANTASMA (${venta.scoreRiesgo}%)", DelisaRed, Icons.Rounded.GppBad)
        venta.nivelRiesgo == NivelRiesgoVenta.REVISAR ->
            Triple("REVISAR (${venta.scoreRiesgo}%)", WarningOrange, Icons.Rounded.WarningAmber)
        else ->
            Triple("VERIFICADA", DelisaGreenDark, Icons.Rounded.CheckCircle)
    }

    val horarioTxt = remember(venta.horaLlegadaMs, venta.fechaMs) {
        val llegadaOk = venta.horaLlegadaMs > 0L
        val cobroOk = venta.fechaMs > 0L
        when {
            llegadaOk && cobroOk && venta.fechaMs >= venta.horaLlegadaMs ->
                "Llegó ${fmtHora.format(Date(venta.horaLlegadaMs))} • Cobró ${fmtHora.format(Date(venta.fechaMs))}"
            cobroOk ->
                "Registrada a las ${fmtHora.format(Date(venta.fechaMs))}"
            else ->
                "Hora no disponible"
        }
    }

    val estanciaTxt = if (venta.permanenciaSeg > 0L) formatearSegundos(venta.permanenciaSeg) else "Sin registro"
    val estanciaColor = when {
        venta.permanenciaSeg <= 0L -> MaterialTheme.colorScheme.onSurfaceVariant
        venta.alertaTiempo || venta.permanenciaSeg < 45L -> DelisaRed
        venta.permanenciaSeg < 120L -> WarningOrange
        else -> DelisaGreenDark
    }

    val distanciaTxt = if (venta.distanciaMetros >= 0f) "${venta.distanciaMetros.toInt()} m" else "Sin GPS"
    val distanciaColor = when {
        venta.distanciaMetros < 0f -> if (venta.sinGpsVenta) WarningOrange else MaterialTheme.colorScheme.onSurfaceVariant
        venta.fueraDeRango -> DelisaRed
        else -> DelisaGreenDark
    }

    val velTxt = "${venta.velocidadAlCobrarKmh.toInt()} km/h"
    val velColor = if (venta.velocidadAlCobrarKmh > 12.0) DelisaRed else MaterialTheme.colorScheme.onSurface

    val origenTxt = remember(venta.origenValidacion, venta.precisionGpsMetros) {
        val base = when (venta.origenValidacion.uppercase(Locale.getDefault())) {
            "GEOFENCE", "GEOCERCA" -> "Validado en geocerca"
            "GPS_VENTA" -> "GPS al cobrar"
            "SIN_GPS" -> "Sin señal GPS"
            "NO_VERIFICADO" -> "Validación básica"
            else -> venta.origenValidacion.replace("_", " ").lowercase(Locale.getDefault())
                .replaceFirstChar { it.uppercase() }
        }
        if (venta.precisionGpsMetros > 0f) "$base (±${venta.precisionGpsMetros.toInt()}m)" else base
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(14.dp, RoundedCornerShape(22.dp)),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.2.dp, badgeColor.copy(alpha = 0.28f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Franja superior de estado
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(badgeColor)
            )

            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 1. Cabecera: Foto + Nombre del cliente + Horario + Cerrar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .border(2.dp, badgeColor.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                            .padding(2.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        if (!venta.fotoUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = venta.fotoUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                Icons.Default.Storefront,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        if (!venta.fotoEvidenciaUrl.isNullOrBlank()) {
                            Surface(
                                color = DelisaBlueDark,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, Color.White),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(2.dp)
                                    .size(18.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Rounded.PhotoCamera,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(10.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.width(12.dp))

                    Column(Modifier.weight(1f)) {
                        Text(
                            text = venta.clienteNombre,
                            fontWeight = FontWeight.Black,
                            fontSize = 15.5.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = horarioTxt,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Surface(
                        onClick = onClose,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.size(30.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Cerrar",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                // 2. Monto de venta + Badge de auditoría
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        if (venta.total > 0.0) {
                            Text(
                                text = fmtMoneda.format(venta.total),
                                fontWeight = FontWeight.Black,
                                fontSize = 20.sp,
                                color = if (venta.estado.equals("CANCELADA", ignoreCase = true)) Color.Gray else DelisaRed
                            )
                        } else {
                            Text(
                                text = "Visita sin venta",
                                fontWeight = FontWeight.Black,
                                fontSize = 15.sp,
                                color = WarningOrange
                            )
                            if (!venta.motivoVisita.isNullOrBlank()) {
                                Text(
                                    text = venta.motivoVisita,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Surface(
                        color = badgeColor.copy(alpha = 0.13f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.3f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                badgeIcon,
                                contentDescription = null,
                                tint = badgeColor,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = badgeTxt,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Black,
                                color = badgeColor
                            )
                        }
                    }
                }

                if (venta.fueraDeItinerario) {
                    Surface(
                        color = DelisaBlueDark.copy(alpha = 0.10f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, DelisaBlueDark.copy(alpha = 0.28f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Info,
                                contentDescription = null,
                                tint = DelisaBlueDark,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Cliente no programado en el itinerario de hoy (visita extra)",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = DelisaBlueDark
                            )
                        }
                    }
                }

                // 3. Métricas clave claras: Tiempo en tienda, Distancia, Velocidad al cobrar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    VentaKpiTile(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.Timer,
                        label = "Tiempo en tienda",
                        value = estanciaTxt,
                        valueColor = estanciaColor
                    )
                    VentaKpiTile(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.NearMe,
                        label = "Distancia",
                        value = distanciaTxt,
                        valueColor = distanciaColor
                    )
                    VentaKpiTile(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.Speed,
                        label = "Vel. cobro",
                        value = velTxt,
                        valueColor = velColor
                    )
                }

                // 4. Alertas o razones detectadas (si existen)
                if (venta.razonesRiesgo.isNotEmpty() || venta.alertaMockGps) {
                    val alertas = buildList {
                        if (venta.alertaMockGps && venta.razonesRiesgo.none { it.contains("mock", ignoreCase = true) || it.contains("simulado", ignoreCase = true) }) {
                            add("GPS simulado detectado")
                        }
                        addAll(venta.razonesRiesgo.take(3))
                    }.joinToString(" • ")

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = badgeColor.copy(alpha = 0.09f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Rounded.ReportProblem,
                                contentDescription = null,
                                tint = badgeColor,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = alertas,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = badgeColor,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // 5. Pie: Origen de validación + Botón Ver Detalle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = origenTxt,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )

                    Button(
                        onClick = onVerDetalle,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DelisaRed,
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Receipt,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "VER TICKET",
                            fontWeight = FontWeight.Black,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VentaKpiTile(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String,
    value: String,
    valueColor: Color
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = valueColor.copy(alpha = 0.85f),
                    modifier = Modifier.size(12.dp)
                )
                Text(
                    text = label,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = value,
                fontSize = 13.sp,
                fontWeight = FontWeight.Black,
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun RutaEndpointPin(
    etiqueta: String,
    icono: ImageVector,
    color: Color
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = color,
        border = BorderStroke(2.dp, Color.White),
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icono, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
            Text(
                text = etiqueta,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Black,
                color = Color.White,
                maxLines = 1
            )
        }
    }
}

private object HistorialPinBitmapCache {
    // Caché acotado (~180 entradas ≈ 10-14 MB máx.) sin llamar bitmap.recycle() al expulsar
    private val cache = LruCache<String, BitmapDescriptor>(180)
    val photoSemaphore = Semaphore(4)

    fun get(key: String): BitmapDescriptor? = synchronized(cache) { cache.get(key) }

    fun put(key: String, descriptor: BitmapDescriptor) {
        synchronized(cache) { cache.put(key, descriptor) }
    }

    fun getOrPut(key: String, create: () -> BitmapDescriptor?): BitmapDescriptor? {
        synchronized(cache) { cache.get(key) }?.let { return it }
        val created = create() ?: return null
        synchronized(cache) { cache.put(key, created) }
        return created
    }
}

private fun safeBitmapDescriptor(bitmap: Bitmap): BitmapDescriptor? {
    return try {
        BitmapDescriptorFactory.fromBitmap(bitmap)
    } catch (_: Exception) {
        null
    }
}

private suspend fun cargarFotoSeguraParaCanvas(
    context: android.content.Context,
    url: String,
    sizePx: Int
): Bitmap? = withContext(Dispatchers.IO) {
    try {
        val req = ImageRequest.Builder(context)
            .data(url)
            .size(sizePx, sizePx)
            .allowHardware(false)
            .build()
        val res = Coil.imageLoader(context).execute(req)
        val rawBmp = (res.drawable as? BitmapDrawable)?.bitmap ?: return@withContext null
        if (rawBmp.isRecycled) return@withContext null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && rawBmp.config == Bitmap.Config.HARDWARE) {
            rawBmp.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            rawBmp
        }
    } catch (_: Exception) {
        null
    }
}

private fun drawCenterCroppedCirclePhoto(
    canvas: Canvas,
    photo: Bitmap,
    cx: Float,
    cy: Float,
    radius: Float
) {
    if (photo.isRecycled) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && photo.config == Bitmap.Config.HARDWARE) return

    val minSide = minOf(photo.width, photo.height).coerceAtLeast(1)
    val left = (photo.width - minSide) / 2
    val top = (photo.height - minSide) / 2
    val srcRect = Rect(left, top, left + minSide, top + minSide)
    val dstRect = RectF(cx - radius, cy - radius, cx + radius, cy + radius)

    val clipPath = Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }
    val saveCount = canvas.save()
    canvas.clipPath(clipPath)
    val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    canvas.drawBitmap(photo, srcRect, dstRect, bmpPaint)
    canvas.restoreToCount(saveCount)
}

private fun drawStorefrontVectorIcon(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    sizePx: Float,
    colorArgb: Int
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorArgb
        style = Paint.Style.FILL
    }
    val half = sizePx * 0.5f
    // Techo/toldo de tienda
    val awningRect = RectF(cx - half * 0.88f, cy - half * 0.72f, cx + half * 0.88f, cy - half * 0.14f)
    canvas.drawRoundRect(awningRect, sizePx * 0.10f, sizePx * 0.10f, paint)
    // Cuerpo de la tienda
    val bodyRect = RectF(cx - half * 0.72f, cy - half * 0.04f, cx + half * 0.72f, cy + half * 0.72f)
    canvas.drawRoundRect(bodyRect, sizePx * 0.08f, sizePx * 0.08f, paint)
    // Puerta recortada con contraste claro
    val doorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.FILL
        alpha = 220
    }
    val doorRect = RectF(cx - half * 0.22f, cy + half * 0.16f, cx + half * 0.22f, cy + half * 0.72f)
    canvas.drawRoundRect(doorRect, sizePx * 0.05f, sizePx * 0.05f, doorPaint)
}

private fun calcularAnchorYPinVenta(isSelected: Boolean, fueraDeItinerario: Boolean): Float {
    val pinDp = if (isSelected) 62f else 46f
    val shadowPadDp = 5f
    val extraBottomDp = if (fueraDeItinerario) 8f else 0f
    val totalHeightDp = pinDp + shadowPadDp * 2f + extraBottomDp
    val centerYDp = shadowPadDp + pinDp * 0.5f
    return (centerYDp / totalHeightDp).coerceIn(0.25f, 0.75f)
}

private fun getOrCreateVentaPlaceholderIcon(
    ringColorArgb: Int,
    surfaceArgb: Int,
    isSelected: Boolean,
    fueraDeItinerario: Boolean,
    density: Float
): BitmapDescriptor? {
    val key = "vta_ph_${ringColorArgb}_${surfaceArgb}_${isSelected}_${fueraDeItinerario}_${(density * 10).toInt()}"
    return HistorialPinBitmapCache.getOrPut(key) {
        val bmp = renderVentaMarkerBitmap(
            ringColorArgb = ringColorArgb,
            surfaceArgb = surfaceArgb,
            isSelected = isSelected,
            fueraDeItinerario = fueraDeItinerario,
            density = density,
            photo = null
        )
        safeBitmapDescriptor(bmp)
    }
}

private fun renderVentaMarkerBitmap(
    ringColorArgb: Int,
    surfaceArgb: Int,
    isSelected: Boolean,
    fueraDeItinerario: Boolean,
    density: Float,
    photo: Bitmap?
): Bitmap {
    val pinPx = (if (isSelected) 62f else 46f) * density
    val shadowPad = 5f * density
    val extraBottom = if (fueraDeItinerario) 8f * density else 0f
    val width = (pinPx + shadowPad * 2f).toInt().coerceAtLeast(1)
    val height = (pinPx + shadowPad * 2f + extraBottom).toInt().coerceAtLeast(1)

    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val cx = width * 0.5f
    val cy = shadowPad + pinPx * 0.5f
    val outerRadius = pinPx * 0.5f
    val ringStroke = 3f * density
    val innerRadius = (outerRadius - ringStroke).coerceAtLeast(1f)

    // Sombra sutil + anillo exterior
    val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(65, 0, 0, 0)
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy + 2f * density, outerRadius, shadowPaint)

    val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ringColorArgb
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, outerRadius, ringPaint)

    val innerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = surfaceArgb
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, innerRadius, innerBgPaint)

    if (photo != null) {
        drawCenterCroppedCirclePhoto(canvas, photo, cx, cy, innerRadius)
    } else {
        drawStorefrontVectorIcon(canvas, cx, cy, 22f * density, ringColorArgb)
    }

    if (fueraDeItinerario) {
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 7f * density
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val textBounds = Rect()
        textPaint.getTextBounds("EXTRA", 0, 5, textBounds)
        val padH = 4f * density
        val padV = 2f * density
        val badgeW = textPaint.measureText("EXTRA") + padH * 2f
        val badgeH = textBounds.height() + padV * 2f
        val badgeBottom = (cy + outerRadius + 5f * density).coerceAtMost(height - 1f * density)
        val badgeTop = badgeBottom - badgeH
        val badgeRect = RectF(cx - badgeW * 0.5f, badgeTop, cx + badgeW * 0.5f, badgeBottom)
        val radius = 6f * density

        val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = DelisaBlueDark.toArgb()
            style = Paint.Style.FILL
        }
        val badgeBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
        }
        canvas.drawRoundRect(badgeRect, radius, radius, badgeBg)
        canvas.drawRoundRect(badgeRect, radius, radius, badgeBorder)
        canvas.drawText("EXTRA", cx, badgeRect.centerY() + textBounds.height() * 0.5f - 0.5f * density, textPaint)
    }

    return bitmap
}

private fun getOrCreateOmitidoPlaceholderIcon(
    ordenTxt: String,
    density: Float
): BitmapDescriptor? {
    val key = "omit_ph_${ordenTxt}_${(density * 10).toInt()}"
    return HistorialPinBitmapCache.getOrPut(key) {
        val bmp = renderOmitidoMarkerBitmap(ordenTxt, density, null)
        safeBitmapDescriptor(bmp)
    }
}

private fun renderOmitidoMarkerBitmap(
    ordenTxt: String,
    density: Float,
    photo: Bitmap?
): Bitmap {
    val boxPx = 48f * density
    val shadowPad = 4f * density
    val size = (boxPx + shadowPad * 2f).toInt().coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val cx = size * 0.5f
    val cy = size * 0.5f
    val outerRadius = 21f * density // 42 dp diámetro
    val ringStroke = 3.5f * density
    val innerRadius = (outerRadius - ringStroke).coerceAtLeast(1f)
    val redArgb = DelisaRed.toArgb()

    val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(60, 0, 0, 0)
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy + 1.8f * density, outerRadius, shadowPaint)

    val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = redArgb
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, outerRadius, ringPaint)

    val whiteBase = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, innerRadius, whiteBase)

    val tintBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = DelisaRed.copy(alpha = 0.14f).toArgb()
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, innerRadius, tintBg)

    if (photo != null) {
        drawCenterCroppedCirclePhoto(canvas, photo, cx, cy, innerRadius)
    } else {
        drawStorefrontVectorIcon(canvas, cx, cy, 20f * density, redArgb)
    }

    // Badge superior derecho con número de orden
    val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 8.5f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    val textBounds = Rect()
    badgeTextPaint.getTextBounds(ordenTxt, 0, ordenTxt.length, textBounds)
    val minBadge = 18f * density
    val badgeW = maxOf(minBadge, badgeTextPaint.measureText(ordenTxt) + 8f * density)
    val badgeH = minBadge
    val badgeRight = size - shadowPad
    val badgeTop = shadowPad
    val badgeRect = RectF(badgeRight - badgeW, badgeTop, badgeRight, badgeTop + badgeH)

    val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = redArgb
        style = Paint.Style.FILL
    }
    val badgeBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    canvas.drawRoundRect(badgeRect, badgeH * 0.5f, badgeH * 0.5f, badgeBg)
    canvas.drawRoundRect(badgeRect, badgeH * 0.5f, badgeH * 0.5f, badgeBorder)
    canvas.drawText(
        ordenTxt,
        badgeRect.centerX(),
        badgeRect.centerY() + textBounds.height() * 0.5f - 0.5f * density,
        badgeTextPaint
    )

    return bitmap
}

private fun createIncidenciaMarkerBitmap(
    tipo: String,
    descripcion: String,
    density: Float
): BitmapDescriptor? {
    val dKey = (density * 10).toInt()
    return when (tipo) {
        "EXCESO_VELOCIDAD" -> {
            val velNum = Regex("(\\d+)\\s*km/h").find(descripcion)?.groupValues?.getOrNull(1)
            val etiqueta = if (velNum != null) "${velNum} km/h" else "EXCESO"
            HistorialPinBitmapCache.getOrPut("inc_EXC_${etiqueta}_$dKey") {
                safeBitmapDescriptor(
                    renderIncidenciaPillBitmap(
                        etiqueta = etiqueta,
                        bgColorArgb = android.graphics.Color.WHITE,
                        borderColorArgb = DelisaRed.toArgb(),
                        contentColorArgb = DelisaRed.toArgb(),
                        borderWidthDp = 2.5f,
                        isSpeedIcon = true,
                        density = density
                    )
                )
            }
        }
        "PARADA_LARGA" -> {
            val horasMatch = Regex("(\\d+h(?:\\s*\\d+m)?)").find(descripcion)?.groupValues?.getOrNull(1)
            val durEtiqueta = if (horasMatch != null) {
                horasMatch
            } else {
                val mins = Regex("(\\d+)\\s*min").find(descripcion)?.groupValues?.getOrNull(1)?.toLongOrNull()
                if (mins != null) formatearMinutosCorto(mins) else "PARADA"
            }
            HistorialPinBitmapCache.getOrPut("inc_PAR_${durEtiqueta}_$dKey") {
                safeBitmapDescriptor(
                    renderIncidenciaPillBitmap(
                        etiqueta = durEtiqueta,
                        bgColorArgb = WarningOrange.toArgb(),
                        borderColorArgb = android.graphics.Color.WHITE,
                        contentColorArgb = android.graphics.Color.WHITE,
                        borderWidthDp = 2f,
                        isSpeedIcon = false,
                        density = density
                    )
                )
            }
        }
        "FRENON_BRUSCO" -> HistorialPinBitmapCache.getOrPut("inc_FRENON_$dKey") {
            safeBitmapDescriptor(renderIncidenciaCircleBitmap(30f, 0xFFE65100.toInt(), "FRENON", density))
        }
        "ACELERON_BRUSCO" -> HistorialPinBitmapCache.getOrPut("inc_ACELERON_$dKey") {
            safeBitmapDescriptor(renderIncidenciaCircleBitmap(30f, 0xFFF57C00.toInt(), "ACELERON", density))
        }
        "BACHE_O_TOPE" -> HistorialPinBitmapCache.getOrPut("inc_BACHE_$dKey") {
            safeBitmapDescriptor(renderIncidenciaCircleBitmap(30f, 0xFFF9A825.toInt(), "BACHE", density))
        }
        else -> HistorialPinBitmapCache.getOrPut("inc_MOCK_$dKey") {
            safeBitmapDescriptor(renderIncidenciaCircleBitmap(32f, 0xFF7B1FA2.toInt(), "MOCK", density))
        }
    }
}

private fun renderIncidenciaPillBitmap(
    etiqueta: String,
    bgColorArgb: Int,
    borderColorArgb: Int,
    contentColorArgb: Int,
    borderWidthDp: Float,
    isSpeedIcon: Boolean,
    density: Float
): Bitmap {
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = contentColorArgb
        textSize = 9.5f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val textBounds = Rect()
    textPaint.getTextBounds(etiqueta, 0, etiqueta.length, textBounds)
    val iconSize = 13f * density
    val gap = 4f * density
    val padH = 7f * density
    val padV = 4f * density
    val shadowPad = 3f * density

    val pillW = padH * 2f + iconSize + gap + textPaint.measureText(etiqueta)
    val pillH = maxOf(iconSize, textBounds.height().toFloat()) + padV * 2f

    val bmpW = (pillW + shadowPad * 2f).toInt().coerceAtLeast(1)
    val bmpH = (pillH + shadowPad * 2f).toInt().coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val pillRect = RectF(shadowPad, shadowPad, shadowPad + pillW, shadowPad + pillH)
    val radius = 16f * density

    val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(55, 0, 0, 0)
        style = Paint.Style.FILL
    }
    canvas.drawRoundRect(
        RectF(pillRect.left, pillRect.top + 1.5f * density, pillRect.right, pillRect.bottom + 1.5f * density),
        radius,
        radius,
        shadowPaint
    )

    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = bgColorArgb
        style = Paint.Style.FILL
    }
    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = borderColorArgb
        style = Paint.Style.STROKE
        strokeWidth = borderWidthDp * density
    }
    canvas.drawRoundRect(pillRect, radius, radius, bgPaint)
    canvas.drawRoundRect(pillRect, radius, radius, borderPaint)

    val iconCx = pillRect.left + padH + iconSize * 0.5f
    val iconCy = pillRect.centerY()
    val iconStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = contentColorArgb
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        strokeCap = Paint.Cap.ROUND
    }
    if (isSpeedIcon) {
        val r = iconSize * 0.42f
        canvas.drawArc(RectF(iconCx - r, iconCy - r, iconCx + r, iconCy + r), 150f, 240f, false, iconStroke)
        canvas.drawLine(iconCx, iconCy + r * 0.1f, iconCx + r * 0.6f, iconCy - r * 0.45f, iconStroke)
    } else {
        val r = iconSize * 0.44f
        canvas.drawCircle(iconCx, iconCy, r, iconStroke)
        val barH = r * 0.55f
        val barOff = r * 0.28f
        canvas.drawLine(iconCx - barOff, iconCy - barH, iconCx - barOff, iconCy + barH, iconStroke)
        canvas.drawLine(iconCx + barOff, iconCy - barH, iconCx + barOff, iconCy + barH, iconStroke)
    }

    val textX = pillRect.left + padH + iconSize + gap
    val textY = pillRect.centerY() + textBounds.height() * 0.5f - 0.5f * density
    canvas.drawText(etiqueta, textX, textY, textPaint)

    return bitmap
}

private fun renderIncidenciaCircleBitmap(
    diameterDp: Float,
    bgColorArgb: Int,
    glyph: String,
    density: Float
): Bitmap {
    val diameterPx = diameterDp * density
    val shadowPad = 3.5f * density
    val size = (diameterPx + shadowPad * 2f).toInt().coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val cx = size * 0.5f
    val cy = size * 0.5f
    val radius = diameterPx * 0.5f

    val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(60, 0, 0, 0)
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy + 1.5f * density, radius, shadowPaint)

    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = bgColorArgb
        style = Paint.Style.FILL
    }
    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    canvas.drawCircle(cx, cy, radius, bgPaint)
    canvas.drawCircle(cx, cy, radius - 1f * density, borderPaint)

    val whiteFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.FILL
    }
    val whiteStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.9f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val r = radius * 0.48f

    when (glyph) {
        "FRENON" -> {
            // Triángulo de advertencia + signo !
            val tri = Path().apply {
                moveTo(cx, cy - r * 1.05f)
                lineTo(cx + r * 1.08f, cy + r * 0.85f)
                lineTo(cx - r * 1.08f, cy + r * 0.85f)
                close()
            }
            canvas.drawPath(tri, whiteStroke)
            canvas.drawLine(cx, cy - r * 0.35f, cx, cy + r * 0.25f, whiteStroke)
            canvas.drawCircle(cx, cy + r * 0.58f, 1.1f * density, whiteFill)
        }
        "ACELERON" -> {
            // Rayo
            val bolt = Path().apply {
                moveTo(cx + r * 0.15f, cy - r * 1.15f)
                lineTo(cx - r * 0.72f, cy + r * 0.08f)
                lineTo(cx - r * 0.05f, cy + r * 0.08f)
                lineTo(cx - r * 0.20f, cy + r * 1.15f)
                lineTo(cx + r * 0.72f, cy - r * 0.08f)
                lineTo(cx + r * 0.05f, cy - r * 0.08f)
                close()
            }
            canvas.drawPath(bolt, whiteFill)
        }
        "BACHE" -> {
            // Barras de vibración / bache
            val body = RectF(cx - r * 0.42f, cy - r * 0.65f, cx + r * 0.42f, cy + r * 0.65f)
            canvas.drawRoundRect(body, 2f * density, 2f * density, whiteFill)
            canvas.drawLine(cx - r * 0.80f, cy - r * 0.45f, cx - r * 0.80f, cy + r * 0.45f, whiteStroke)
            canvas.drawLine(cx + r * 0.80f, cy - r * 0.45f, cx + r * 0.80f, cy + r * 0.45f, whiteStroke)
        }
        else -> {
            // GPS tachado (MOCK)
            canvas.drawCircle(cx, cy, r * 0.65f, whiteStroke)
            canvas.drawLine(cx - r * 0.95f, cy - r * 0.95f, cx + r * 0.95f, cy + r * 0.95f, whiteStroke)
        }
    }

    return bitmap
}
