@file:OptIn(ExperimentalMaterial3Api::class)

package com.gruposanangel.delivery.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.util.Log
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.google.android.gms.location.LocationServices
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.*
import com.google.maps.android.compose.*
import com.gruposanangel.delivery.R
import com.gruposanangel.delivery.ui.theme.*
import com.gruposanangel.delivery.utilidades.VendorBatteryIndicator
import com.gruposanangel.delivery.utilidades.VendorGpsIndicator
import com.gruposanangel.delivery.utilidades.VendorSpeedIndicator2
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

@SuppressLint("MissingPermission")
@Composable
fun MapaScreen(
    navController: NavController,
    viewModel: MapaViewModel,
    isAdminOverride: Boolean? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsState()
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val screenWidth = configuration.screenWidthDp

    // 📏 VARIABLES ADAPTATIVAS SEGÚN EL TAMAÑO DE PANTALLA
    val esPantallaPequena = screenWidth < 380
    val tamIconoLateral = if (esPantallaPequena) 18.dp else 22.dp
    val tamBotonLateral = if (esPantallaPequena) 38.dp else 44.dp
    val tamTextoRuta = if (esPantallaPequena) 10.sp else 12.sp
    val tamIconoRuta = if (esPantallaPequena) 14.dp else 16.dp
    val paddingBotones = if (esPantallaPequena) 8.dp else 16.dp

    val isDark = ThemeConfig.isActuallyDark
    val fmtMoneda = remember { NumberFormat.getCurrencyInstance(java.util.Locale.forLanguageTag("es-MX")) }

    // 🔥 SINCRONIZACIÓN EN TIEMPO REAL Y AUTO-TEMA DE MAPA
    LaunchedEffect(isAdminOverride) {
        if (isAdminOverride != null) {
            viewModel.sobreescribirAdmin(isAdminOverride)
        }
        viewModel.startRealtimeSync(context)
        if (uiState.mapStyleJson == null && uiState.mapType == MapType.NORMAL) {
            if (isDark) {
                viewModel.setMapType(MapType.NORMAL, darkMapStyleJson)
            }
        }
    }

    LaunchedEffect(isDark) {
        if (uiState.mapType == MapType.NORMAL) {
            viewModel.setMapType(MapType.NORMAL, if (isDark) darkMapStyleJson else null)
        }
    }

    // 🔔 GESTIÓN DE ERRORES
    LaunchedEffect(uiState.error) {
        uiState.error?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show()
            viewModel.clearError()
        }
    }

    var mapIsReady by remember { mutableStateOf(false) }

    val vendedorStates: SnapshotStateMap<String, AnimatableMarker> = remember { mutableStateMapOf() }
    val vendedorMarkerStates: SnapshotStateMap<String, MarkerState> = remember { mutableStateMapOf() }

    // Iconos
    val vendedorIcon = remember(mapIsReady) { if (mapIsReady) bitmapDescriptorFromPng(context, R.drawable.marcador_vendedor, 120, 150) else null }
    val iconAlto = remember(mapIsReady) { if (mapIsReady) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadorverde, 100, 160) else null }
    val iconMedio = remember(mapIsReady) { if (mapIsReady) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadoramarillo, 100, 160) else null }
    val iconBajo = remember(mapIsReady) { if (mapIsReady) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadorrojo, 100, 160) else null }
    val iconAltoSel = remember(mapIsReady) { if (mapIsReady) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadorverde, 130, 208) else null }
    val iconMedioSel = remember(mapIsReady) { if (mapIsReady) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadoramarillo, 130, 208) else null }
    val iconBajoSel = remember(mapIsReady) { if (mapIsReady) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadorrojo, 130, 208) else null }
    val iconHojaRuta = remember(mapIsReady) { if (mapIsReady) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadornaranja, 130, 208) else null }
    val iconNegroSel = remember(mapIsReady) { if (mapIsReady) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadornegro, 130, 208) else null }
    // val iconVisitado = remember(mapIsReady) { if (mapIsReady) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadornegro, 100, 160) else null }

    // 📏 CÁLCULO DE ELEVACIÓN DINÁMICA
    val hayRuta = uiState.modoHojaRuta && uiState.itinerarioActivo != null
    val hayDetalle = uiState.selectedCliente != null || uiState.vendedorSeleccionadoRuta != null
    
    val paddingFab by animateDpAsState(
        targetValue = when {
            hayRuta && hayDetalle -> 210.dp
            hayDetalle -> 140.dp
            hayRuta -> 80.dp
            else -> 0.dp
        },
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow),
        label = "fabPadding"
    )

    // ✅ ESCUCHA DE EVENTOS DE CÁMARA (Efecto Fly-In para rutas)
    LaunchedEffect(Unit) {
        viewModel.cameraEvents.collect { event ->
            val currentUiState = viewModel.uiState.value
            
            val (listaAEncuadrar, paddingFinal) = when (event) {
                CameraEvent.CenterOnAll -> {
                    currentUiState.clientes to 250
                }
                CameraEvent.CenterOnItinerary -> {
                    currentUiState.clientesRuta to 350
                }
            }

            if (listaAEncuadrar.isNotEmpty()) {
                try {
                    val builder = LatLngBounds.Builder()
                    listaAEncuadrar.forEach { builder.include(LatLng(it.ubicacionLat, it.ubicacionLng)) }
                    val bounds = builder.build()
                    
                    viewModel.cameraPositionState.animate(
                        update = CameraUpdateFactory.newLatLngBounds(bounds, paddingFinal),
                        durationMs = 1800
                    )
                } catch (e: Exception) {
                    Log.e("MapaScreen", "Error al centrar cámara", e)
                }
            }
        }
    }

    // ✅ CENTRADO INICIAL GPS (Suave) - Solo si no hay una ruta cargándose
    LaunchedEffect(Unit) {
        val ui = viewModel.uiState.value
        // Si ya tenemos una ruta o estamos cargando algo, dejamos que la lógica de eventos maneje la cámara
        if (ui.modoHojaRuta || ui.isLoading) return@LaunchedEffect

        if (viewModel.cameraPositionState.isMoving.not() && viewModel.cameraPositionState.position.target.latitude == 19.4768) {
            val hasPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (hasPermission) {
                val fusedLocationClient = LocationServices.getFusedLocationProviderClient(context)
                fusedLocationClient.lastLocation.addOnSuccessListener { location ->
                    location?.let {
                        val pos = LatLng(it.latitude, it.longitude)
                        scope.launch {
                            viewModel.cameraPositionState.animate(
                                update = CameraUpdateFactory.newCameraPosition(
                                    CameraPosition.Builder()
                                        .target(pos)
                                        .zoom(15.5f)
                                        .tilt(0f) // Vista plana por defecto
                                        .build()
                                ),
                                durationMs = 1500
                            )
                        }
                    }
                }
            }
        }
    }

    // 🔥 REGRESAR A VISTA PLANA CUANDO SE DEJA DE SEGUIR LA RUTA
    LaunchedEffect(uiState.seguirVendedor) {
        if (uiState.seguirVendedor == null) {
            viewModel.cameraPositionState.animate(
                update = CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(viewModel.cameraPositionState.position.target)
                        .zoom(viewModel.cameraPositionState.position.zoom)
                        .tilt(0f)
                        .bearing(0f)
                        .build()
                ),
                durationMs = 1000
            )
        }
    }

    // 📱 CONTENEDOR PRINCIPAL - ELIMINADO SCAFFOLD PARA EDGE-TO-EDGE
    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        GoogleMap(
            onMapLoaded = { mapIsReady = true },
            modifier = Modifier.fillMaxSize(),
            cameraPositionState = viewModel.cameraPositionState,
            properties = MapProperties(
                isMyLocationEnabled = true,
                mapType = uiState.mapType,
                mapStyleOptions = uiState.mapStyleJson?.let { MapStyleOptions(it) }
            ),
            uiSettings = MapUiSettings(
                zoomControlsEnabled = false,
                myLocationButtonEnabled = false
            ),
            onMapClick = {
                viewModel.selectCliente(null)
                viewModel.selectVendedor(null)
            }
        ) {
            if (!mapIsReady) return@GoogleMap

            // DIBUJAR VENDEDORES
            uiState.vendedores.forEach { vendedor ->
                val state = vendedorStates.getOrPut(vendedor.ruta) {
                    AnimatableMarker(vendedor.lat, vendedor.lng, vendedor.accuracy.coerceIn(5f, 60f))
                }
                val markerState = vendedorMarkerStates.getOrPut(vendedor.ruta) {
                    MarkerState(position = LatLng(state.animLat.value.toDouble(), state.animLng.value.toDouble()))
                }

                markerState.position = LatLng(state.animLat.value.toDouble(), state.animLng.value.toDouble())

                // 🔥 LÓGICA DE CENTRADO DINÁMICO (Efecto Tesla/Cinemático)
                LaunchedEffect(vendedor.lat, vendedor.lng, uiState.seguirVendedor) {
                    if (uiState.seguirVendedor == vendedor.ruta && vendedor.lat != 0.0) {
                        val targetPos = LatLng(vendedor.lat, vendedor.lng)
                        val currentTilt = viewModel.cameraPositionState.position.tilt
                        
                        // Si es el primer movimiento (está en Xalapa), hacemos un zoom cinemático
                        if (viewModel.cameraPositionState.position.target.latitude == 19.4768) {
                            viewModel.cameraPositionState.animate(
                                update = CameraUpdateFactory.newCameraPosition(
                                    CameraPosition.Builder()
                                        .target(targetPos)
                                        .zoom(17.5f)
                                        .tilt(45f) // Inclinación tipo navegación premium
                                        .bearing(state.animRotation.value)
                                        .build()
                                ),
                                durationMs = 2000 
                            )
                        } else {
                            // Si ya estamos siguiendo, movimiento fluido y responsivo
                            val distResults = FloatArray(1)
                            android.location.Location.distanceBetween(
                                viewModel.cameraPositionState.position.target.latitude,
                                viewModel.cameraPositionState.position.target.longitude,
                                targetPos.latitude, targetPos.longitude, distResults
                            )
                            
                            // 🔥 CORRECCIÓN: Animamos si hubo movimiento O si el ángulo no es 45 (activación repetida)
                            if (distResults[0] > 2f || currentTilt != 45f) {
                                viewModel.cameraPositionState.animate(
                                    update = CameraUpdateFactory.newCameraPosition(
                                        CameraPosition.Builder()
                                            .target(targetPos)
                                            .zoom(viewModel.cameraPositionState.position.zoom.coerceIn(15f, 18f))
                                            .tilt(45f)
                                            .bearing(state.animRotation.value)
                                            .build()
                                    ),
                                    durationMs = if (currentTilt != 45f) 1500 else 1000 // Más suave si cambia el ángulo
                                )
                            }
                        }
                        markerState.showInfoWindow()
                    }
                }

                LaunchedEffect(vendedor.ruta, vendedor.timestamp.seconds) {
                    val animSpec = tween<Float>(800)
                    launch { state.animLat.animateTo(vendedor.lat.toFloat(), animSpec) }
                    launch { state.animLng.animateTo(vendedor.lng.toFloat(), animSpec) }
                    
                    // 🔥 Giro Inteligente: Si el GPS da bearing real lo usamos, sino calculamos entre puntos
                    val targetRot = if (vendedor.bearing != 0f) {
                        vendedor.bearing
                    } else {
                        calcularAngulo(state.animLat.value.toDouble(), state.animLng.value.toDouble(), vendedor.lat, vendedor.lng)
                    }
                    state.animRotation.animateTo(targetRot, tween(500))
                }

                val haloColor = lerp(MaterialTheme.colorScheme.onSurfaceVariant.copy(0.35f), DelisaRed.copy(0.35f), state.animHaloColorFactor.value)
                Circle(center = markerState.position, radius = (state.animRadius.value * 5f).coerceIn(30f, 180f).toDouble(), strokeColor = haloColor, strokeWidth = 2f, fillColor = haloColor.copy(0.2f))
                
                Marker(
                    state = markerState, 
                    title = vendedor.ruta, 
                    icon = vendedorIcon,
                    flat = false,
                    anchor = androidx.compose.ui.geometry.Offset(0.5f, 1.0f),
                    rotation = 0f,
                    onClick = { 
                        viewModel.selectVendedor(vendedor.ruta)
                        scope.launch { viewModel.cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(markerState.position, 18f)) }
                        true 
                    }
                )
            }

            val idsRuta = remember(uiState.modoHojaRuta, uiState.clientesRuta) { 
                if (uiState.modoHojaRuta) uiState.clientesRuta.map { it.id }.toSet() else emptySet() 
            }
            val combinada = (uiState.clientes + uiState.clientesRuta).distinctBy { it.id }

            combinada.forEach { cliente ->
                // 🛡️ LÓGICA DE FILTRADO INTELIGENTE
                val esRuta = idsRuta.contains(cliente.id)
                val montoVenta = uiState.clientesVisitadosHoy[cliente.id]
                
                // Determinamos si el usuario es administrativo
                val esAdminEfectivo = uiState.puestoTrabajo?.trim()?.uppercase()?.let { 
                    it == "CEO" || it.contains("GERENTE") || it.contains("SUPERVISOR") || it.contains("ADMIN")
                } ?: false

                // 🎯 El estado "Visitado" (Negro) se muestra si:
                // 1. El itinerario está abierto (Ruta específica).
                // 2. O si es Admin y tiene encendido el visor general (Supervisión global de ventas).
                val yaVisitadoEnMapa = montoVenta != null && (uiState.modoHojaRuta || (esAdminEfectivo && uiState.markersVisible))
                
                // Determinamos si el itinerario cargado es el que corresponde a HOY
                val itinerarioActivo = uiState.itinerarioActivo
                val esItinerarioHoy = itinerarioActivo != null && 
                    itinerarioActivo.diaSemana == uiState.diaHoy && 
                    itinerarioActivo.frecuencia == uiState.cicloHoy

                // 🚀 VISIBILIDAD HÍBRIDA MEJORADA:
                // Se ve si: Está en el itinerario O se debe mostrar como visitado O el botón "CLIENTES" está ON.
                val esCoberturaGeneral = uiState.markersVisible && uiState.clientes.any { it.id == cliente.id }
                val visible = esRuta || yaVisitadoEnMapa || esCoberturaGeneral
                
                val isSelected = uiState.selectedCliente?.id == cliente.id

                val markerIcon = remember(cliente.valor, isSelected, esRuta, yaVisitadoEnMapa, montoVenta, mapIsReady) {
                    if (!mapIsReady) return@remember null
                    
                    if (yaVisitadoEnMapa) {
                        // 🚀 MARCADOR NEGRO DINÁMICO (Visto por Vendedor en su ruta o Admin en todo el mapa)
                        createVisitedMarkerBitmap(context, cliente.nombreNegocio, fmtMoneda.format(montoVenta ?: 0.0), isSelected)
                    } else if (esRuta) { 
                        if (isSelected) iconNegroSel else iconHojaRuta 
                    } else {
                        // 🌈 COLORES DE VALOR (Para cobertura general o clientes fuera de la ruta consultada)
                        when (cliente.valor.lowercase()) {
                            "alto" -> if (isSelected) iconAltoSel else iconAlto
                            "medio" -> if (isSelected) iconMedioSel else iconMedio
                            "bajo" -> if (isSelected) iconBajoSel else iconBajo
                            else -> BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED)
                        }
                    }
                }

                key(cliente.id) {
                    Marker(
                        state = rememberMarkerState(key = cliente.id, position = LatLng(cliente.ubicacionLat, cliente.ubicacionLng)),
                        visible = visible,
                        zIndex = if (esRuta) (if (isSelected) 3f else 2.5f) else (if (isSelected) 2f else 1f),
                        title = cliente.nombreNegocio,
                        icon = markerIcon ?: BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED),
                        onClick = { 
                            viewModel.selectCliente(cliente)
                            scope.launch { 
                                viewModel.cameraPositionState.animate(
                                    update = CameraUpdateFactory.newCameraPosition(
                                        CameraPosition.Builder()
                                            .target(LatLng(cliente.ubicacionLat, cliente.ubicacionLng))
                                            .zoom(17.5f)
                                            .tilt(0f) // Vista plana para clientes
                                            .build()
                                    ), 
                                    durationMs = 1200
                                )
                            }
                            true 
                        }
                    )
                }
            }
        }

        // CONTROLES FLOTANTES
        val p = uiState.puestoTrabajo?.trim() ?: ""
        val esAdminEfectivo = p in listOf("CEO", "Gerente General", "Supervisor", "Administración", "Gerente")

        // 🛣️ BOTONES DE RUTA LATERALES (TOP START)
        Column(
            Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = paddingBotones, top = paddingBotones),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (esAdminEfectivo) {
                uiState.vendedores.forEach { v ->
                    val activo = uiState.seguirVendedor == v.ruta
                    val cardBg = if (activo) DelisaRed else if (isDark) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface
                    val textTint = if (activo) Color.White else if (isDark) Color.White else MaterialTheme.colorScheme.onSurface
                    
                    Card(
                        modifier = Modifier.shadow(4.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).clickable { viewModel.toggleSeguirVendedor(v.ruta) }, 
                        shape = RoundedCornerShape(16.dp), 
                        colors = CardDefaults.cardColors(containerColor = cardBg)
                    ) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.LocalShipping, null, tint = if (activo) Color.White else DelisaRed, modifier = Modifier.size(tamIconoRuta))
                            Spacer(Modifier.width(6.dp)); Text(
                                text = v.ruta.replace(" Delisa", ""), 
                                fontSize = tamTextoRuta, 
                                fontWeight = FontWeight.Bold, 
                                color = textTint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            } else {
                uiState.miRuta?.let { rutaAsignada ->
                    val activo = uiState.seguirVendedor == rutaAsignada
                    val cardBg = if (activo) DelisaRed else if (isDark) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface
                    val textTint = if (activo) Color.White else if (isDark) Color.White else MaterialTheme.colorScheme.onSurface

                    Card(
                        modifier = Modifier.shadow(4.dp, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp)).clickable { viewModel.toggleSeguirVendedor(rutaAsignada) }, 
                        shape = RoundedCornerShape(12.dp), 
                        colors = CardDefaults.cardColors(containerColor = cardBg)
                    ) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.MyLocation, null, tint = if (activo) Color.White else DelisaRed, modifier = Modifier.size(tamIconoRuta))
                            Spacer(Modifier.width(6.dp)); Text(
                                text = "MI RUTA", 
                                fontSize = tamTextoRuta, 
                                fontWeight = FontWeight.Bold, 
                                color = textTint
                            )
                        }
                    }
                }
            }
        }

        // 🌍 CAPAS Y VISOR (TOP END)
        var showLayerSheet by remember { mutableStateOf(false) }
        var showRouteSelector by remember { mutableStateOf(false) }
        var showRouteMenu by remember { mutableStateOf(false) }
        val sheetState = rememberModalBottomSheetState()
        Column(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(paddingBotones).padding(top = paddingBotones), horizontalAlignment = Alignment.End) {
            val surfaceColor = if (isDark) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface
            Surface(onClick = { showLayerSheet = true }, color = surfaceColor, shadowElevation = 4.dp, shape = RoundedCornerShape(14.dp), modifier = Modifier.size(tamBotonLateral)) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Layers, null, modifier = Modifier.size(tamIconoLateral), tint = DelisaRed) }
            }
            Spacer(Modifier.height(10.dp))
            Surface(onClick = { showRouteSelector = true }, color = if (uiState.modoHojaRuta) WarningOrange else surfaceColor, shadowElevation = 4.dp, shape = RoundedCornerShape(14.dp), modifier = Modifier.size(tamBotonLateral)) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.AutoMirrored.Filled.Assignment, null, modifier = Modifier.size(tamIconoLateral), tint = if (uiState.modoHojaRuta) Color.White else WarningOrange) }
            }
            if (esAdminEfectivo) {
                Spacer(Modifier.height(10.dp))
                Surface(onClick = { navController.navigate("HISTORIAL_RUTA") }, color = surfaceColor, shadowElevation = 4.dp, shape = RoundedCornerShape(14.dp), modifier = Modifier.size(tamBotonLateral)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.History, null, modifier = Modifier.size(tamIconoLateral), tint = DelisaRed) }
                }
            }
        }

        // 🏷️ TOGGLE CLIENTES (TOP CENTER) - REDISEÑO PROFESIONAL DELISA
        Column(
            Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = paddingBotones),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val activo = uiState.markersVisible
            val bgColor by animateColorAsState(
                targetValue = if (activo) {
                    if (isDark) DelisaRed.copy(alpha = 0.85f) else DelisaRed
                } else {
                    if (isDark) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface
                },
                animationSpec = tween(400), label = "toggleBg"
            )
            val contentColor by animateColorAsState(
                targetValue = if (activo) Color.White else if (isDark) Color.White else MaterialTheme.colorScheme.onSurface,
                animationSpec = tween(400), label = "toggleContent"
            )

            Surface(
                modifier = Modifier
                    .widthIn(max = (screenWidth - 130).dp)
                    .shadow(if (activo) 8.dp else 4.dp, RoundedCornerShape(24.dp)),
                shape = RoundedCornerShape(24.dp),
                color = bgColor,
                contentColor = contentColor,
                border = if (!activo) BorderStroke(1.dp, Color.White.copy(alpha = 0.15f)) else null
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // LADO IZQUIERDO: TOGGLE VISIBILIDAD
                    Row(
                        modifier = Modifier
                            .clickable { viewModel.toggleMarkersVisible() }
                            .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (uiState.isLoading) {
                            CircularProgressIndicator(
                                color = contentColor,
                                modifier = Modifier.size(if (esPantallaPequena) 14.dp else 16.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = if (activo) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = null,
                                modifier = Modifier.size(if (esPantallaPequena) 15.dp else 17.dp)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (activo) "CLIENTES: ${uiState.clientes.size}" else "CLIENTES",
                            fontWeight = FontWeight.Bold,
                            fontSize = if (esPantallaPequena) 9.sp else 11.sp,
                            letterSpacing = 0.5.sp
                        )
                    }

                    // SEPARADOR SUTIL (SOLO ADMIN)
                    if (esAdminEfectivo) {
                        Box(Modifier.width(1.dp).height(24.dp).background(contentColor.copy(alpha = 0.2f)))
                        
                        // LADO DERECHO: LUPITA FILTRO
                        Box(
                            modifier = Modifier
                                .clickable { showRouteMenu = !showRouteMenu }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (showRouteMenu) Icons.Default.Close else Icons.Default.Search,
                                contentDescription = "Filtrar",
                                modifier = Modifier.size(if (esPantallaPequena) 15.dp else 17.dp)
                            )

                            // 🔍 MENÚ DE RUTAS FLOTANTE (ULTRA COMPACTO)
                            DropdownMenu(
                                expanded = showRouteMenu && esAdminEfectivo && uiState.listaRutas.size > 1,
                                onDismissRequest = { showRouteMenu = false },
                                modifier = Modifier
                                    .width(IntrinsicSize.Max)
                                    .shadow(elevation = 8.dp, shape = RoundedCornerShape(12.dp))
                                    .background(if (isDark) MaterialTheme.colorScheme.surface else Color.White),
                                offset = androidx.compose.ui.unit.DpOffset(x = (0).dp, y = (4).dp),
                                scrollState = rememberScrollState()
                            ) {
                                uiState.listaRutas.forEach { ruta ->
                                    val selected = uiState.filtroRuta == ruta
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = ruta.replace("Todas las Rutas", "TODOS").replace(" Delisa", "").uppercase(),
                                                fontSize = 11.sp,
                                                fontWeight = if (selected) FontWeight.Black else FontWeight.Bold,
                                                color = if (selected) DelisaRed else if (isDark) Color.White else Color.Black,
                                                letterSpacing = 0.sp
                                            )
                                        },
                                        onClick = {
                                            viewModel.actualizarFiltroRuta(ruta)
                                            showRouteMenu = false
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        modifier = Modifier.heightIn(min = 28.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 📊 RESUMEN DE CATEGORÍAS (Solo si están activos los clientes)
            val listaActualResumen = if (uiState.modoHojaRuta) uiState.clientesRuta else uiState.clientes
            
            val visitadosCount = uiState.clientesVisitadosHoy.size
            val vCount = listaActualResumen.count { !uiState.clientesVisitadosHoy.containsKey(it.id) && it.valor.lowercase().trim() == "alto" }
            val aCount = listaActualResumen.count { !uiState.clientesVisitadosHoy.containsKey(it.id) && it.valor.lowercase().trim() == "medio" }
            val rCount = listaActualResumen.count { !uiState.clientesVisitadosHoy.containsKey(it.id) && it.valor.lowercase().trim() == "bajo" }

            AnimatedVisibility(
                visible = activo && listaActualResumen.isNotEmpty(),
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Surface(
                    modifier = Modifier.padding(top = 6.dp).shadow(4.dp, RoundedCornerShape(12.dp)),
                    color = if (isDark) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f) else Color.White.copy(alpha = 0.95f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, if (isDark) Color.White.copy(alpha = 0.1f) else Color.Black.copy(alpha = 0.05f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // VISITADOS (NEGRO)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).background(Color.Black, CircleShape))
                            Spacer(Modifier.width(4.dp))
                            Text(text = "$visitadosCount", fontSize = 10.sp, fontWeight = FontWeight.Black)
                        }
                        
                        Box(Modifier.width(1.dp).height(12.dp).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)))

                        // VERDE (ALTO)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).background(DelisaGreen, CircleShape))
                            Spacer(Modifier.width(4.dp))
                            Text(text = "$vCount", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        // AMARILLO (MEDIO)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).background(WarningOrange, CircleShape))
                            Spacer(Modifier.width(4.dp))
                            Text(text = "$aCount", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        // ROJO (BAJO)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).background(DelisaRed, CircleShape))
                            Spacer(Modifier.width(4.dp))
                            Text(text = "$rCount", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }


        }

        // 📍 BOTÓN MI UBICACIÓN
        FloatingActionButton(
            onClick = {
                val hasPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                if (hasPermission) {
                    val fusedLocationClient = LocationServices.getFusedLocationProviderClient(context)
                    fusedLocationClient.lastLocation.addOnSuccessListener { location ->
                        location?.let { scope.launch { viewModel.cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(LatLng(it.latitude, it.longitude), 18f)) } }
                    }
                }
            },
            containerColor = DelisaRed, contentColor = Color.White, shape = CircleShape,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .padding(bottom = paddingFab.coerceAtLeast(0.dp))
                .size(if (esPantallaPequena) 44.dp else 50.dp)
                .then(if (isDark) Modifier.border(1.dp, Color.White.copy(alpha = 0.15f), CircleShape) else Modifier)
        ) { Icon(Icons.Default.MyLocation, null, modifier = Modifier.size(if (esPantallaPequena) 18.dp else 22.dp)) }

        // 📇 TARJETAS INFERIORES
        Column(modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp, vertical = 16.dp).zIndex(10f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            
            // 🚨 CASO: SIN RUTA PROGRAMADA PARA HOY (SOLO VENDEDORES)
            var showSinRuta by remember(uiState.sinRutaParaHoy) { mutableStateOf(uiState.sinRutaParaHoy) }
            
            if (showSinRuta && !uiState.modoHojaRuta) {
                Card(
                    modifier = Modifier.fillMaxWidth().shadow(8.dp, RoundedCornerShape(20.dp)),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.error.copy(0.1f), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.EventBusy, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(22.dp))
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text("HOY NO TIENE RUTA ASIGNADA", fontWeight = FontWeight.Black, fontSize = 14.sp)
                            val diaFull = when(uiState.diaHoy) {
                                "Lun" -> "LUNES"
                                "Mar" -> "MARTES"
                                "Mie" -> "MIÉRCOLES"
                                "Jue" -> "JUEVES"
                                "Vie" -> "VIERNES"
                                "Sab" -> "SÁBADO"
                                "Dom" -> "DOMINGO"
                                else -> uiState.diaHoy.uppercase()
                            }
                            Text("$diaFull - SEMANA ${uiState.cicloHoy}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                        }
                        IconButton(onClick = { showSinRuta = false }) {
                            Icon(Icons.Default.Close, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            if (uiState.modoHojaRuta && uiState.itinerarioActivo != null) {
                val visitadosEnHoja = uiState.clientesRuta.count { uiState.clientesVisitadosHoy.containsKey(it.id) }
                val totalEnHoja = uiState.clientesRuta.size

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .shadow(8.dp, RoundedCornerShape(20.dp)), 
                    shape = RoundedCornerShape(20.dp), 
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), 
                    border = BorderStroke(1.5.dp, WarningOrange.copy(alpha = 0.4f))
                ) {
                    Row(
                        Modifier.padding(horizontal = if (esPantallaPequena) 12.dp else 16.dp, vertical = 10.dp), 
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(if (esPantallaPequena) 32.dp else 36.dp).background(WarningOrange.copy(alpha = 0.1f), CircleShape), 
                            contentAlignment = Alignment.Center
                        ) { 
                            Icon(Icons.AutoMirrored.Filled.Assignment, null, tint = WarningOrange, modifier = Modifier.size(if (esPantallaPequena) 18.dp else 20.dp)) 
                        }
                        Spacer(Modifier.width(if (esPantallaPequena) 10.dp else 14.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                uiState.itinerarioActivo?.let { iti ->
                                    Text(
                                        text = iti.rutaId.uppercase(), 
                                        color = MaterialTheme.colorScheme.onSurface, 
                                        fontSize = if (esPantallaPequena) 12.sp else 14.sp, 
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Surface(color = WarningOrange, shape = RoundedCornerShape(6.dp)) { 
                                        Text(
                                            text = "$visitadosEnHoja / $totalEnHoja", 
                                            color = Color.White, 
                                            fontSize = if (esPantallaPequena) 8.sp else 9.sp, 
                                            fontWeight = FontWeight.Black, 
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) 
                                    }
                                    
                                    // 🚀 VALOR ESTIMADO DE RUTA
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        text = fmtMoneda.format(uiState.metaRuta),
                                        color = DelisaRed,
                                        fontSize = if (esPantallaPequena) 13.sp else 15.sp,
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1
                                    )
                                }
                            }
                            uiState.itinerarioActivo?.let { iti ->
                                val diaC = when(iti.diaSemana) { "Lun" -> "LUNES"; "Mar" -> "MARTES"; "Mie" -> "MIÉRCOLES"; "Jue" -> "JUEVES"; "Vie" -> "VIERNES"; "Sab" -> "SÁBADO"; else -> iti.diaSemana.uppercase() }
                                val cicloVisual = if (iti.frecuencia == "Par" || iti.frecuencia == "A") "A" else if (iti.frecuencia == "Non" || iti.frecuencia == "B") "B" else iti.frecuencia
                                val faltan = (totalEnHoja - visitadosEnHoja).coerceAtLeast(0)
                                Text(
                                    text = if (faltan == 0) "✅ RUTA COMPLETADA ($diaC - SEMANA $cicloVisual)" else "FALTAN $faltan CLIENTES ($diaC - SEMANA $cicloVisual)", 
                                    color = if (faltan == 0) DelisaGreenDark else WarningOrange, 
                                    fontSize = if (esPantallaPequena) 9.sp else 10.sp, 
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        VerticalDivider(
                            Modifier.height(30.dp).padding(horizontal = if (esPantallaPequena) 4.dp else 8.dp), 
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                        )
                        IconButton(
                            onClick = { viewModel.limpiarHojaRuta() }, 
                            modifier = Modifier.size(if (esPantallaPequena) 28.dp else 32.dp)
                        ) { 
                            Icon(Icons.Default.Close, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(if (esPantallaPequena) 16.dp else 18.dp)) 
                        }
                    }
                }
            }
            if (uiState.selectedCliente != null) { ClienteCard(uiState.selectedCliente!!, navController, isAdminOverride) }
            else if (uiState.vendedorSeleccionadoRuta != null) { uiState.vendedores.find { it.ruta == uiState.vendedorSeleccionadoRuta }?.let { VendedorInfoCard(it) } }
        }

        // DIALOGOS
        if (showRouteSelector) {
            // 🎯 Lógica de Pre-selección de Ruta Robusta
            val rutaInicial = remember(uiState.miRuta, uiState.filtroRuta, uiState.listaRutas) {
                val rFiltro = uiState.filtroRuta
                val rMia = uiState.miRuta
                val listaReal = uiState.listaRutas.filter { it != "Todas las Rutas" }
                
                when {
                    // 1. Si hay un filtro de búsqueda activo (que no sea "Todas"), priorizarlo
                    rFiltro.isNotEmpty() && rFiltro != "Todas las Rutas" -> rFiltro
                    // 2. Si el usuario tiene una ruta asignada y está en la lista, usarla
                    !rMia.isNullOrEmpty() -> rMia
                    // 3. Si no, tomar la primera de la lista disponible
                    else -> listaReal.firstOrNull() ?: ""
                }
            }

            var selRuta by remember { mutableStateOf(rutaInicial) }
            var selDia by remember { mutableStateOf(if (uiState.diaHoy == "Dom" || uiState.diaHoy.isEmpty()) "Lun" else uiState.diaHoy) }
            var selCiclo by remember { mutableStateOf(uiState.cicloHoy.ifEmpty { "A" }) }
            AlertDialog(
                onDismissRequest = { showRouteSelector = false },
                title = { 
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(48.dp).background(DelisaRed.copy(0.1f), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.AutoMirrored.Filled.Assignment, null, tint = DelisaRed, modifier = Modifier.size(24.dp))
                        }
                        Spacer(Modifier.height(12.dp))
                        Text("Hoja de Ruta", fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurface, fontSize = 20.sp)
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(20.dp), modifier = Modifier.fillMaxWidth()) {
                        val rutasF = remember(uiState.listaRutas) { uiState.listaRutas.filter { it != "Todas las Rutas" } }
                        if (rutasF.isNotEmpty()) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                                Text("SELECCIONA RUTA", fontSize = 11.sp, fontWeight = FontWeight.Black, color = DelisaRed, letterSpacing = 1.2.sp)
                                Spacer(Modifier.height(12.dp))
                                
                                val selectedIndex = rutasF.indexOf(selRuta).coerceAtLeast(0)
                                TabRow(
                                    selectedTabIndex = selectedIndex,
                                    containerColor = Color.Transparent,
                                    divider = {},
                                    indicator = { tabPositions ->
                                        if (selectedIndex < tabPositions.size) {
                                            TabRowDefaults.SecondaryIndicator(
                                                Modifier.tabIndicatorOffset(tabPositions[selectedIndex]),
                                                color = DelisaRed,
                                                height = 3.dp
                                            )
                                        }
                                    }
                                ) {
                                    rutasF.forEach { r ->
                                        Tab(
                                            selected = selRuta == r,
                                            onClick = { selRuta = r },
                                            text = { 
                                                Text(
                                                    text = r.replace(" Delisa", "").uppercase(), 
                                                    fontSize = 13.sp, 
                                                    fontWeight = if(selRuta == r) FontWeight.Black else FontWeight.Bold,
                                                    maxLines = 1
                                                ) 
                                            },
                                            selectedContentColor = DelisaRed,
                                            unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                        )
                                    }
                                }
                            }
                        }
                        
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                            Text("DÍA DE VISITA", fontSize = 10.sp, fontWeight = FontWeight.Black, color = DelisaRed, letterSpacing = 1.sp)
                            Spacer(Modifier.height(12.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                listOf("Lun", "Mar", "Mie", "Jue", "Vie", "Sab").forEach { d ->
                                    val isSelected = selDia == d
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .background(if (isSelected) DelisaRed else MaterialTheme.colorScheme.surfaceVariant.copy(0.5f))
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
                            Text("CICLO / SEMANA", fontSize = 10.sp, fontWeight = FontWeight.Black, color = DelisaRed, letterSpacing = 1.sp)
                            Spacer(Modifier.height(12.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                                listOf("A", "B").forEach { c ->
                                    val isSelected = selCiclo == c
                                    Surface(
                                        onClick = { selCiclo = c },
                                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp).height(36.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isSelected) DelisaRed else MaterialTheme.colorScheme.surfaceVariant.copy(0.5f),
                                        contentColor = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text("Semana $c", fontSize = 11.sp, fontWeight = FontWeight.Black)
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { viewModel.cargarHojaRuta(selRuta, selDia, selCiclo); showRouteSelector = false },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("VISUALIZAR RUTA", fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { showRouteSelector = false },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("CERRAR VENTANA", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                },
                shape = RoundedCornerShape(28.dp),
                containerColor = MaterialTheme.colorScheme.surface
            )
        }

        if (showLayerSheet) {
            ModalBottomSheet(onDismissRequest = { showLayerSheet = false }, sheetState = sheetState, containerColor = if (isDark) MaterialTheme.colorScheme.surface else Color.White, dragHandle = { BottomSheetDefaults.DragHandle(color = DelisaRed.copy(0.4f)) }) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 40.dp)) {
                    Text("TIPO DE MAPA", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.sp)
                    Spacer(Modifier.height(20.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        MapTypeOption("Estándar", Icons.Default.Map, uiState.mapType == MapType.NORMAL && uiState.mapStyleJson == null) { viewModel.setMapType(MapType.NORMAL); showLayerSheet = false }
                        MapTypeOption("Satélite", Icons.Default.Satellite, uiState.mapType == MapType.SATELLITE) { viewModel.setMapType(MapType.SATELLITE); showLayerSheet = false }
                        MapTypeOption("Noche", Icons.Default.DarkMode, uiState.mapStyleJson != null) { viewModel.setMapType(MapType.NORMAL, darkMapStyleJson); showLayerSheet = false }
                    }
                }
            }
        }
    }
}

@Composable
fun ClienteCard(cliente: Cliente, navController: NavController, isAdminOverride: Boolean? = null) {
    val isDark = isSystemInDarkTheme()
    Card(
        modifier = Modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(24.dp)).clickable { navController.navigate("detalle_cliente/${cliente.id}?origen=Mapa") },
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = if (isDark) BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)) else null
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(model = cliente.fotoUrl, contentDescription = null, modifier = Modifier.size(70.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentScale = ContentScale.Crop)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(cliente.nombreNegocio, fontWeight = FontWeight.Black, fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
                Text(cliente.nombreDueno ?: "Propietario no registrado", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Call, null, tint = DelisaRed, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(cliente.telefono ?: "Sin número", color = DelisaRed, fontSize = 13.sp, fontWeight = FontWeight.Black)
                }
            }
            Box(modifier = Modifier.size(54.dp).graphicsLayer { }.clip(CircleShape).background(DelisaRed.copy(alpha = 0.12f)).clickable { navController.navigate("pantalla_ventas/${cliente.id}?origen=Mapa&isAdminOverride=${isAdminOverride ?: true}") }, contentAlignment = Alignment.Center) {
                Icon(Icons.Default.ShoppingCart, "Venta", tint = DelisaRed, modifier = Modifier.size(26.dp))
            }
        }
    }
}

@Composable
fun VendedorInfoCard(vendedor: VendedorUbicacion) {
    val isDark = isSystemInDarkTheme()
    Card(
        modifier = Modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(24.dp)),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = if (isDark) BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)) else null
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(vendedor.ruta, fontWeight = FontWeight.Black, fontSize = 20.sp, color = MaterialTheme.colorScheme.onSurface)
                val moving = vendedor.speed > 0.5
                Surface(shape = RoundedCornerShape(10.dp), color = (if (moving) DelisaGreen else WarningOrange).copy(alpha = 0.15f)) {
                    Text(text = if (moving) "EN MOVIMIENTO" else "UNIDAD DETENIDA", color = if (moving) DelisaGreenDark else WarningOrange, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), fontSize = 10.sp, fontWeight = FontWeight.Black)
                }
            }
            Text("Último reporte: ${tiempoTranscurrido(vendedor.timestamp)}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f), thickness = 1.dp)
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                VendorGpsIndicator(vendedor.accuracy); VendorSpeedIndicator2(vendedor.speed); VendorBatteryIndicator(vendedor.battery)
            }
        }
    }
}

@Composable
fun MapTypeOption(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(onClick = onClick, modifier = Modifier.size(64.dp), shape = RoundedCornerShape(16.dp), color = if (selected) DelisaRed.copy(alpha = 0.1f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), border = if (selected) BorderStroke(2.dp, DelisaRed) else null) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, null, tint = if (selected) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp)) }
        }
        Spacer(Modifier.height(8.dp))
        Text(label, fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, color = if (selected) DelisaRed else MaterialTheme.colorScheme.onSurface)
    }
}

fun bitmapDescriptorFromVectorLocallyResized(context: Context, vectorResId: Int, width: Int, height: Int): BitmapDescriptor {
    val vectorDrawable = ContextCompat.getDrawable(context, vectorResId) ?: return BitmapDescriptorFactory.defaultMarker()
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    vectorDrawable.setBounds(0, 0, width, height)
    vectorDrawable.draw(canvas)
    return BitmapDescriptorFactory.fromBitmap(bitmap)
}

/**
 * 🚀 Genera un marcador negro que incluye el nombre del negocio y el monto vendido hoy.
 */
fun createVisitedMarkerBitmap(context: Context, name: String, amount: String, isSelected: Boolean): BitmapDescriptor {
    val markerWidth = if (isSelected) 130 else 100
    val markerHeight = if (isSelected) 208 else 160
    
    // Configuración de pinceles
    val namePaint = Paint().apply {
        color = android.graphics.Color.YELLOW // Nombre en amarillo
        textSize = 24f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        isAntiAlias = true
    }

    val amountPaint = Paint().apply {
        color = android.graphics.Color.WHITE // Monto en blanco
        textSize = 24f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        isAntiAlias = true
    }

    // 1. Calcular dimensiones
    val cleanName = if (name.length > 12) name.take(10) + ".." else name
    
    val nameWidth = namePaint.measureText("$cleanName: ")
    val amountWidth = amountPaint.measureText(amount)
    val totalTextWidth = nameWidth + amountWidth
    val labelWidth = totalTextWidth + 40f
    
    // 2. Crear Bitmap
    val bmpWidth = labelWidth.coerceAtLeast(markerWidth + 60f).toInt()
    val bmpHeight = markerHeight + 70
    val bitmap = Bitmap.createBitmap(bmpWidth, bmpHeight, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val centerX = bmpWidth / 2f
    
    // 3. Dibujar Etiqueta (Burbuja negra)
    val bgRect = RectF(centerX - labelWidth/2f, 0f, centerX + labelWidth/2f, 50f)
    val bgPaint = Paint().apply {
        color = android.graphics.Color.BLACK
        alpha = 200
        isAntiAlias = true
    }
    canvas.drawRoundRect(bgRect, 12f, 12f, bgPaint)
    
    // Dibujar textos centrados en la burbuja
    val startX = centerX - totalTextWidth / 2f
    canvas.drawText("$cleanName: ", startX, 35f, namePaint)
    canvas.drawText(amount, startX + nameWidth, 35f, amountPaint)

    // 4. Dibujar el Marcador Negro debajo
    val vectorDrawable = ContextCompat.getDrawable(context, R.drawable.marcadornegro)
    vectorDrawable?.let {
        it.setBounds(
            (centerX - markerWidth/2f).toInt(), 
            60, 
            (centerX + markerWidth/2f).toInt(), 
            bmpHeight
        )
        it.draw(canvas)
    }

    return BitmapDescriptorFactory.fromBitmap(bitmap)
}
