@file:OptIn(ExperimentalMaterial3Api::class)

package com.gruposanangel.delivery.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.location.Location
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.ui.graphics.Brush
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.rememberNavController
import com.google.firebase.Timestamp
import com.gruposanangel.delivery.Itinerario
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.LocationServices
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.MapsInitializer
import com.google.android.gms.maps.model.*
import com.google.maps.android.compose.*
import com.gruposanangel.delivery.R
import com.gruposanangel.delivery.ui.theme.*
import com.gruposanangel.delivery.utilidades.GoogleServicesUtils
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
    viewModel: MapaViewModel? = null,
    isAdminOverride: Boolean? = null,
    previewUiState: MapaUiState? = null
) {
    val isPreview = LocalInspectionMode.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    
    val fallbackUiState = remember { mutableStateOf(previewUiState ?: MapaUiState()) }
    val uiState = if (viewModel != null) {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        state
    } else {
        previewUiState ?: fallbackUiState.value
    }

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

    // 🛡️ VALIDACIÓN DINÁMICA DE PERMISOS Y SERVICIOS GOOGLE PLAY
    val tienePermisoUbicacion = remember(context) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    val gmsAvailable = remember(context) {
        if (isPreview) true else GoogleServicesUtils.isGooglePlayServicesAvailable(context)
    }

    // 🚀 INICIALIZACIÓN PREVENTIVA DE GOOGLE MAPS SDK (Previene pantallas en blanco en GPUs/dispositivos lentos)
    LaunchedEffect(Unit) {
        if (!isPreview) {
            try {
                MapsInitializer.initialize(context, MapsInitializer.Renderer.LATEST) { renderer ->
                    Log.d("MapaScreen", "Maps SDK Inicializado con renderer: $renderer")
                }
            } catch (e: Exception) {
                try {
                    MapsInitializer.initialize(context)
                } catch (_: Exception) {}
            }
        }
    }

    // 🔥 SINCRONIZACIÓN EN TIEMPO REAL Y AUTO-TEMA DE MAPA
    LaunchedEffect(isAdminOverride) {
        if (!isPreview && viewModel != null) {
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
    }

    LaunchedEffect(isDark) {
        if (!isPreview && viewModel != null) {
            if (uiState.mapType == MapType.NORMAL) {
                viewModel.setMapType(MapType.NORMAL, if (isDark) darkMapStyleJson else null)
            }
        }
    }

    // 🔔 GESTIÓN DE ERRORES
    LaunchedEffect(uiState.error) {
        if (!isPreview && viewModel != null) {
            uiState.error?.let { msg ->
                if (!msg.contains("cancel", ignoreCase = true) && !msg.contains("StandaloneCoroutine", ignoreCase = true)) {
                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                }
                viewModel.clearError()
            }
        }
    }

    var mapIsReady by remember { mutableStateOf(isPreview) }

    val vendedorStates: SnapshotStateMap<String, AnimatableMarker> = remember { mutableStateMapOf() }
    val vendedorMarkerStates: SnapshotStateMap<String, MarkerState> = remember { mutableStateMapOf() }

    // Iconos
    val vendedorIcon = remember(mapIsReady) { if (mapIsReady && !isPreview) bitmapDescriptorFromPng(context, R.drawable.marcador_vendedor, 120, 150) else null }
    val iconAlto = remember(mapIsReady) { if (mapIsReady && !isPreview) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadorverde, 100, 160) else null }
    val iconMedio = remember(mapIsReady) { if (mapIsReady && !isPreview) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadoramarillo, 100, 160) else null }
    val iconBajo = remember(mapIsReady) { if (mapIsReady && !isPreview) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadorrojo, 100, 160) else null }
    val iconAltoSel = remember(mapIsReady) { if (mapIsReady && !isPreview) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadorverde, 130, 208) else null }
    val iconMedioSel = remember(mapIsReady) { if (mapIsReady && !isPreview) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadoramarillo, 130, 208) else null }
    val iconBajoSel = remember(mapIsReady) { if (mapIsReady && !isPreview) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadorrojo, 130, 208) else null }
    val iconHojaRuta = remember(mapIsReady) { if (mapIsReady && !isPreview) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadornaranja, 130, 208) else null }
    val iconNegroSel = remember(mapIsReady) { if (mapIsReady && !isPreview) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadornegro, 130, 208) else null }
    // val iconVisitado = remember(mapIsReady) { if (mapIsReady) bitmapDescriptorFromVectorLocallyResized(context, R.drawable.marcadornegro, 100, 160) else null }

    // 🧭 Estados UI del Cockpit de Campo
    var itinerarioMinimizado by remember { mutableStateOf(false) }
    var showListaRutaSheet by remember { mutableStateOf(false) }
    var showBuscadorSheet by remember { mutableStateOf(false) }
    var queryInicialBuscador by remember { mutableStateOf("") }
    val miUbicacionActual by com.gruposanangel.delivery.SegundoPlano.LocationState.ultimaUbicacion.collectAsStateWithLifecycle()

    // 📏 CÁLCULO DE ELEVACIÓN DINÁMICA DEL FAB DE UBICACIÓN
    val hayRuta = uiState.modoHojaRuta && uiState.itinerarioActivo != null
    val hayDetalle = uiState.selectedCliente != null || uiState.vendedorSeleccionadoRuta != null

    val paddingFab by animateDpAsState(
        targetValue = when {
            hayDetalle -> 215.dp
            hayRuta && !itinerarioMinimizado -> 150.dp
            hayRuta && itinerarioMinimizado -> 62.dp
            else -> 0.dp
        },
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow),
        label = "fabPadding"
    )

    val defaultCameraPositionState = rememberCameraPositionState()
    val cameraPositionState = viewModel?.cameraPositionState ?: defaultCameraPositionState
    val zoomMuestraNombresRuta by remember(cameraPositionState) {
        derivedStateOf { cameraPositionState.position.zoom >= 15.0f }
    }
    val zoomMuestraNombresGeneral by remember(cameraPositionState) {
        derivedStateOf { cameraPositionState.position.zoom >= 16.0f }
    }

    // ✅ ESCUCHA DE EVENTOS DE CÁMARA (Fly-In para rutas y enfoque directo a cliente)
    LaunchedEffect(Unit) {
        if (!isPreview && viewModel != null) {
            viewModel.cameraEvents.collect { event ->
                val currentUiState = viewModel.uiState.value

                if (event is CameraEvent.FocusCliente) {
                    if (event.cliente.ubicacionLat != 0.0 || event.cliente.ubicacionLng != 0.0) {
                        try {
                            cameraPositionState.animate(
                                update = CameraUpdateFactory.newCameraPosition(
                                    CameraPosition.Builder()
                                        .target(LatLng(event.cliente.ubicacionLat, event.cliente.ubicacionLng))
                                        .zoom(17.5f)
                                        .tilt(0f)
                                        .build()
                                ),
                                durationMs = 950
                            )
                        } catch (e: Exception) {
                            Log.e("MapaScreen", "Error enfocando cliente", e)
                        }
                    }
                    return@collect
                }

                val (listaAEncuadrar, paddingFinal) = when (event) {
                    CameraEvent.CenterOnAll -> currentUiState.clientes to 250
                    CameraEvent.CenterOnItinerary -> currentUiState.clientesRuta to 320
                    else -> emptyList<Cliente>() to 250
                }

                // 🛡️ Filtro de seguridad: excluir coordenadas 0.0 (Null Island) para no distorsionar el zoom
                val puntosValidos = listaAEncuadrar.filter { it.ubicacionLat != 0.0 && it.ubicacionLng != 0.0 }
                if (puntosValidos.isNotEmpty()) {
                    try {
                        if (puntosValidos.size == 1) {
                            val soloUno = puntosValidos.first()
                            cameraPositionState.animate(
                                update = CameraUpdateFactory.newLatLngZoom(LatLng(soloUno.ubicacionLat, soloUno.ubicacionLng), 16.5f),
                                durationMs = 1200
                            )
                        } else {
                            val builder = LatLngBounds.Builder()
                            puntosValidos.forEach { builder.include(LatLng(it.ubicacionLat, it.ubicacionLng)) }
                            val bounds = builder.build()

                            cameraPositionState.animate(
                                update = CameraUpdateFactory.newLatLngBounds(bounds, paddingFinal),
                                durationMs = 1500
                            )
                        }
                    } catch (e: Exception) {
                        Log.e("MapaScreen", "Error al centrar cámara", e)
                    }
                }
            }
        }
    }

    // ✅ CENTRADO INICIAL GPS (Suave) - Solo si no hay una ruta cargándose
    LaunchedEffect(Unit) {
        if (!isPreview && viewModel != null) {
            val ui = viewModel.uiState.value
            // Si ya tenemos una ruta o estamos cargando algo, dejamos que la lógica de eventos maneje la cámara
            if (ui.modoHojaRuta || ui.isLoading) return@LaunchedEffect

            if (cameraPositionState.isMoving.not() && cameraPositionState.position.target.latitude == 19.4768) {
                if (tienePermisoUbicacion) {
                    val fusedLocationClient = LocationServices.getFusedLocationProviderClient(context)
                    fusedLocationClient.lastLocation.addOnSuccessListener { location ->
                        location?.let {
                            val pos = LatLng(it.latitude, it.longitude)
                            scope.launch {
                                cameraPositionState.animate(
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
    }

    // 🔥 REGRESAR A VISTA PLANA CUANDO SE DEJA DE SEGUIR LA RUTA
    LaunchedEffect(uiState.seguirVendedor) {
        if (!isPreview && viewModel != null && uiState.seguirVendedor == null) {
            cameraPositionState.animate(
                update = CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(cameraPositionState.position.target)
                        .zoom(cameraPositionState.position.zoom)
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
        if (isPreview) {
            SimulatedMapBackground(
                uiState = uiState,
                isDark = isDark,
                modifier = Modifier.fillMaxSize()
            )
        } else if (!gmsAvailable) {
            // 🚨 CASO DISPOSITIVO SIN GOOGLE PLAY SERVICES O DESACTUALIZADO
            Card(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp)
                    .shadow(8.dp, RoundedCornerShape(20.dp)),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = WarningOrange,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Servicios de Google Play Requeridos",
                        fontWeight = FontWeight.Black,
                        fontSize = 16.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Para visualizar el mapa en este dispositivo, es necesario actualizar o habilitar los Servicios de Google Play.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    val activity = context as? android.app.Activity
                    val availability = GoogleApiAvailability.getInstance()
                    val code = availability.isGooglePlayServicesAvailable(context)
                    if (activity != null && availability.isUserResolvableError(code)) {
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = { availability.getErrorDialog(activity, code, 9000)?.show() },
                            colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("ACTUALIZAR GOOGLE PLAY", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }
        } else {
            GoogleMap(
                onMapLoaded = { mapIsReady = true },
                modifier = Modifier.fillMaxSize(),
                cameraPositionState = cameraPositionState,
                properties = MapProperties(
                    isMyLocationEnabled = tienePermisoUbicacion,
                    mapType = uiState.mapType,
                    mapStyleOptions = uiState.mapStyleJson?.let { MapStyleOptions(it) }
                ),
                uiSettings = MapUiSettings(
                    zoomControlsEnabled = false,
                    myLocationButtonEnabled = false
                ),
                onMapClick = {
                    viewModel?.selectCliente(null)
                    viewModel?.selectVendedor(null)
                }
            ) {
                if (!mapIsReady) return@GoogleMap

                val unidadActivaMapa = uiState.unidadMonitoreoActiva
                val vendedoresVisiblesMapa = remember(uiState.vendedores, unidadActivaMapa, uiState.seguirVendedor) {
                    val conGps = uiState.vendedores.filter { it.lat != 0.0 && it.lng != 0.0 }
                    if (unidadActivaMapa == null) {
                        conGps
                    } else {
                        val rutasUnidadNorm = unidadActivaMapa.rutasPropiasNorm()
                        conGps.filter { v ->
                            val matchUid = unidadActivaMapa.vendedorUid.isNotBlank() && v.vendedorUid == unidadActivaMapa.vendedorUid
                            val matchRuta = v.ruta.trim().replace(" ", "").lowercase() in rutasUnidadNorm ||
                                v.nombreRutaDisplay.trim().replace(" ", "").lowercase() in rutasUnidadNorm
                            val esSeguido = uiState.seguirVendedor == v.ruta
                            matchUid || matchRuta || esSeguido
                        }
                    }
                }

                // DIBUJAR VENDEDORES EN VIVO (Filtrar unidades sin GPS para no dibujar en el océano)
                vendedoresVisiblesMapa.forEach { vendedor ->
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
                            val currentTilt = cameraPositionState.position.tilt
                            
                            // Si es el primer movimiento (está en Xalapa), hacemos un zoom cinemático
                            if (cameraPositionState.position.target.latitude == 19.4768) {
                                cameraPositionState.animate(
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
                                    cameraPositionState.position.target.latitude,
                                    cameraPositionState.position.target.longitude,
                                    targetPos.latitude, targetPos.longitude, distResults
                                )
                                
                                // 🔥 CORRECCIÓN: Animamos si hubo movimiento O si el ángulo no es 45 (activación repetida)
                                if (distResults[0] > 2f || currentTilt != 45f) {
                                    cameraPositionState.animate(
                                        update = CameraUpdateFactory.newCameraPosition(
                                            CameraPosition.Builder()
                                                .target(targetPos)
                                                .zoom(cameraPositionState.position.zoom.coerceIn(15f, 18f))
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
                        title = vendedor.nombreRutaDisplay.ifBlank { vendedor.ruta }.replace(" Delisa", ""), 
                        icon = vendedorIcon,
                        flat = false,
                        anchor = androidx.compose.ui.geometry.Offset(0.5f, 1.0f),
                        rotation = 0f,
                        onClick = { 
                            viewModel?.selectVendedor(vendedor.ruta)
                            scope.launch { cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(markerState.position, 18f)) }
                            true 
                        }
                    )
                }

                val ordenPorIdRuta = remember(uiState.modoHojaRuta, uiState.clientesRuta) {
                    if (uiState.modoHojaRuta) uiState.clientesRuta.associate { it.id to it.ordenVisita } else emptyMap()
                }
                val idsRuta = ordenPorIdRuta.keys
                val idsClientesCobertura = remember(uiState.clientes) {
                    uiState.clientes.mapTo(HashSet(uiState.clientes.size)) { it.id }
                }
                // 🚀 OPTIMIZACIÓN: Memoizar lista combinada priorizando clientesRuta (que traen ordenVisita)
                val combinada = remember(uiState.clientes, uiState.clientesRuta, uiState.selectedCliente) {
                    (uiState.clientesRuta + uiState.clientes + listOfNotNull(uiState.selectedCliente)).distinctBy { it.id }
                }
                val esAdminEfectivoCliente = remember(uiState.puestoTrabajo) {
                    uiState.puestoTrabajo?.trim()?.uppercase()?.let { 
                        it == "CEO" || it.contains("GERENTE") || it.contains("SUPERVISOR") || it.contains("ADMIN")
                    } ?: false
                }

                val mapaEsOscuro = uiState.mapType == MapType.SATELLITE || uiState.mapStyleJson != null

                combinada.forEach { cliente ->
                    // 🛡️ LÓGICA DE FILTRADO INTELIGENTE
                    val esRuta = idsRuta.contains(cliente.id)
                    val ordenCli = ordenPorIdRuta[cliente.id] ?: cliente.ordenVisita
                    val montoVenta = uiState.clientesVisitadosHoy[cliente.id]
                    val esSinVenta = montoVenta != null && montoVenta <= 0.0

                    val mostrarVentasHoyEnMapa = !esAdminEfectivoCliente || uiState.unidadMonitoreoActiva != null || uiState.modoHojaRuta
                    val yaVisitadoEnMapa = montoVenta != null && mostrarVentasHoyEnMapa
                    val esCoberturaGeneral = uiState.markersVisible && idsClientesCobertura.contains(cliente.id)
                    val isSelected = uiState.selectedCliente?.id == cliente.id
                    val ocultoPorFiltroPendientes = uiState.soloPendientesEnMapa && uiState.modoHojaRuta && yaVisitadoEnMapa && !isSelected
                    val visible = !ocultoPorFiltroPendientes && (esRuta || yaVisitadoEnMapa || esCoberturaGeneral || isSelected)

                    // 🚀 Evitar crear Bitmaps en Canvas y montar Markers nativos para pines ocultos
                    if (!visible) return@forEach

                    key(cliente.id) {
                        val mostrarNombreRuta = isSelected || zoomMuestraNombresRuta
                        val mostrarNombreGeneral = isSelected || zoomMuestraNombresGeneral
                        val intelPin = uiState.inteligenciaMapa[cliente.id]
                        val esUrgentePin = !yaVisitadoEnMapa && intelPin?.estadoComercial == EstadoComercialCliente.URGENTE

                        val markerIcon = remember(
                            cliente.valor,
                            cliente.nombreNegocio,
                            isSelected,
                            esRuta,
                            ordenCli,
                            yaVisitadoEnMapa,
                            montoVenta,
                            esSinVenta,
                            esUrgentePin,
                            mostrarNombreRuta,
                            mostrarNombreGeneral,
                            mapaEsOscuro,
                            mapIsReady
                        ) {
                            if (!mapIsReady) return@remember null

                            if (yaVisitadoEnMapa) {
                                createVisitedMarkerBitmap(
                                    context = context,
                                    name = cliente.nombreNegocio,
                                    amount = fmtMoneda.format(montoVenta),
                                    isSelected = isSelected,
                                    esSinVenta = esSinVenta
                                )
                            } else if (esRuta && mostrarNombreRuta) {
                                createRouteOrderMarkerBitmap(
                                    context = context,
                                    orden = ordenCli,
                                    isSelected = isSelected,
                                    name = cliente.nombreNegocio,
                                    mapaEsOscuro = mapaEsOscuro,
                                    esUrgente = esUrgentePin
                                )
                            } else if (esRuta && ordenCli > 0) {
                                createRouteOrderMarkerBitmap(
                                    context = context,
                                    orden = ordenCli,
                                    isSelected = isSelected,
                                    esUrgente = esUrgentePin
                                )
                            } else if (esRuta) {
                                if (isSelected) iconNegroSel else iconHojaRuta
                            } else if (mostrarNombreGeneral) {
                                createCoverageLabelMarkerBitmap(
                                    context = context,
                                    valor = cliente.valor,
                                    name = cliente.nombreNegocio,
                                    isSelected = isSelected,
                                    mapaEsOscuro = mapaEsOscuro
                                )
                            } else {
                                when (cliente.valor.lowercase()) {
                                    "alto" -> if (isSelected) iconAltoSel else iconAlto
                                    "medio" -> if (isSelected) iconMedioSel else iconMedio
                                    "bajo" -> if (isSelected) iconBajoSel else iconBajo
                                    else -> BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED)
                                }
                            }
                        }

                        Marker(
                            state = rememberMarkerState(key = cliente.id, position = LatLng(cliente.ubicacionLat, cliente.ubicacionLng)),
                            visible = true,
                            zIndex = if (isSelected) 4f else if (esRuta) 2.5f else 1f,
                            title = cliente.nombreNegocio,
                            icon = markerIcon ?: BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED),
                            onClick = { 
                                viewModel?.selectCliente(cliente)
                                scope.launch { 
                                    cameraPositionState.animate(
                                        update = CameraUpdateFactory.newCameraPosition(
                                            CameraPosition.Builder()
                                                .target(LatLng(cliente.ubicacionLat, cliente.ubicacionLng))
                                                .zoom(17.5f)
                                                .tilt(0f)
                                                .build()
                                        ), 
                                        durationMs = 950
                                    )
                                }
                                true 
                            }
                        )
                    }
                }
            }
        }

        // CONTROLES FLOTANTES
        val p = uiState.puestoTrabajo?.trim()?.uppercase() ?: ""
        val esAdminEfectivo = p == "CEO" || p.contains("GERENTE") || p.contains("SUPERVISOR") ||
            p.contains("ADMIN") || p.contains("DIRECCION")
        val haptic = LocalHapticFeedback.current

        // 🛣️ BOTONES DE RUTA LATERALES (TOP START)
        Column(
            Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = paddingBotones, top = paddingBotones),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (esAdminEfectivo) {
                uiState.vendedores.forEach { v ->
                    val activo = uiState.seguirVendedor == v.ruta
                    val labelVend = v.nombreRutaDisplay.ifBlank { v.ruta }.replace(" Delisa", "")
                    MapFollowPill(
                        label = labelVend,
                        icon = Icons.Default.LocalShipping,
                        activo = activo,
                        isDark = isDark,
                        tamTexto = tamTextoRuta,
                        tamIcono = tamIconoRuta,
                        cornerRadius = 16.dp,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (v.lat == 0.0 && v.lng == 0.0) {
                                Toast.makeText(context, "$labelVend no ha reportado GPS aún", Toast.LENGTH_SHORT).show()
                            }
                            viewModel?.toggleSeguirVendedor(v.ruta)
                        }
                    )
                }
            } else {
                uiState.miRuta?.let { rutaAsignada ->
                    val activo = uiState.seguirVendedor == rutaAsignada
                    MapFollowPill(
                        label = "MI RUTA",
                        icon = Icons.Default.MyLocation,
                        activo = activo,
                        isDark = isDark,
                        tamTexto = tamTextoRuta,
                        tamIcono = tamIconoRuta,
                        cornerRadius = 12.dp,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel?.toggleSeguirVendedor(rutaAsignada)
                        }
                    )
                }
            }
        }

        // 🌍 CAPAS Y VISOR (TOP END)
        var showLayerSheet by remember { mutableStateOf(false) }
        var showRouteSelector by remember { mutableStateOf(false) }
        var showRouteMenu by remember { mutableStateOf(false) }
        var showMonitorMenu by remember { mutableStateOf(false) }
        val sheetState = rememberModalBottomSheetState()
        Column(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(paddingBotones).padding(top = paddingBotones), horizontalAlignment = Alignment.End) {
            val surfaceColor = if (isDark) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface
            MapControlIconButton(
                icon = Icons.Default.Layers,
                containerColor = surfaceColor,
                iconTint = DelisaRed,
                buttonSize = tamBotonLateral,
                iconSize = tamIconoLateral,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    showLayerSheet = true
                }
            )
            Spacer(Modifier.height(10.dp))
            MapControlIconButton(
                icon = Icons.AutoMirrored.Filled.Assignment,
                containerColor = if (uiState.modoHojaRuta) WarningOrange else surfaceColor,
                iconTint = if (uiState.modoHojaRuta) Color.White else WarningOrange,
                buttonSize = tamBotonLateral,
                iconSize = tamIconoLateral,
                isActivePulse = uiState.modoHojaRuta,
                pulseColor = WarningOrange,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    showRouteSelector = true
                }
            )
            Spacer(Modifier.height(10.dp))
            MapControlIconButton(
                icon = Icons.Default.Search,
                containerColor = surfaceColor,
                iconTint = MaterialTheme.colorScheme.onSurface,
                buttonSize = tamBotonLateral,
                iconSize = tamIconoLateral,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    queryInicialBuscador = ""
                    showBuscadorSheet = true
                }
            )
            Spacer(Modifier.height(10.dp))
            MapControlIconButton(
                icon = Icons.Default.PersonAdd,
                containerColor = surfaceColor,
                iconTint = DelisaRed,
                buttonSize = tamBotonLateral,
                iconSize = tamIconoLateral,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    navController.navigate("crear_cliente")
                }
            )
            if (esAdminEfectivo) {
                Spacer(Modifier.height(10.dp))
                MapControlIconButton(
                    icon = Icons.Default.History,
                    containerColor = surfaceColor,
                    iconTint = DelisaRed,
                    buttonSize = tamBotonLateral,
                    iconSize = tamIconoLateral,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        navController.navigate("HISTORIAL_RUTA")
                    }
                )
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
                animationSpec = tween(350), label = "toggleBg"
            )
            val contentColor by animateColorAsState(
                targetValue = if (activo) Color.White else if (isDark) Color.White else MaterialTheme.colorScheme.onSurface,
                animationSpec = tween(350), label = "toggleContent"
            )
            val pillElevation by animateDpAsState(
                targetValue = if (activo) 8.dp else 4.dp,
                animationSpec = tween(300), label = "toggleElevation"
            )

            Surface(
                modifier = Modifier
                    .widthIn(max = (screenWidth - 130).dp)
                    .animateContentSize(animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow))
                    .shadow(pillElevation, RoundedCornerShape(24.dp)),
                shape = RoundedCornerShape(24.dp),
                color = bgColor,
                contentColor = contentColor,
                border = if (!activo) BorderStroke(1.dp, Color.White.copy(alpha = 0.15f)) else null
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // LADO IZQUIERDO: TOGGLE VISIBILIDAD
                    val pillInteraction = remember { MutableInteractionSource() }
                    val pillPressed by pillInteraction.collectIsPressedAsState()
                    val pillScale by animateFloatAsState(
                        targetValue = if (pillPressed) 0.94f else 1f,
                        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
                        label = "clientesPillScale"
                    )
                    Row(
                        modifier = Modifier
                            .graphicsLayer { scaleX = pillScale; scaleY = pillScale }
                            .clickable(interactionSource = pillInteraction, indication = ripple()) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                viewModel?.toggleMarkersVisible()
                            }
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
                            AnimatedContent(
                                targetState = activo,
                                transitionSpec = {
                                    (scaleIn(initialScale = 0.75f) + fadeIn(tween(180))) togetherWith
                                    (scaleOut(targetScale = 0.75f) + fadeOut(tween(140)))
                                },
                                label = "eyeIconAnim"
                            ) { isVisible ->
                                Icon(
                                    imageVector = if (isVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = null,
                                    modifier = Modifier.size(if (esPantallaPequena) 15.dp else 17.dp)
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (activo) "CLIENTES: ${uiState.clientes.size}" else "CLIENTES",
                            fontWeight = FontWeight.Bold,
                            fontSize = if (esPantallaPequena) 9.sp else 11.sp,
                            letterSpacing = 0.5.sp
                        )
                    }

                    // SEPARADOR SUTIL (ADMIN O DIRECTIVO EN MODO RUTA)
                    val puedeFiltrarRutas = esAdminEfectivo || uiState.esDirectivoEnModoRuta
                    if (puedeFiltrarRutas) {
                        Box(Modifier.width(1.dp).height(24.dp).background(contentColor.copy(alpha = 0.2f)))
                        
                        // LADO DERECHO: LUPITA DE COBERTURA (Tiendas físicas fuera de itinerario: Todas, Ruta 1, Ruta 2...)
                        Box(
                            modifier = Modifier
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showRouteMenu = !showRouteMenu
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (uiState.filtroRuta != "Todas las Rutas") {
                                    Text(
                                        text = uiState.filtroRuta.replace(" Delisa", "", ignoreCase = true).uppercase(),
                                        fontSize = if (esPantallaPequena) 8.5.sp else 9.5.sp,
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 68.dp)
                                    )
                                }
                                AnimatedContent(
                                    targetState = showRouteMenu,
                                    transitionSpec = {
                                        (scaleIn(initialScale = 0.75f) + fadeIn(tween(160))) togetherWith
                                        (scaleOut(targetScale = 0.75f) + fadeOut(tween(120)))
                                    },
                                    label = "searchCloseAnim"
                                ) { menuAbierto ->
                                    Icon(
                                        imageVector = if (menuAbierto) Icons.Default.Close else Icons.Default.Search,
                                        contentDescription = "Filtrar tiendas por ruta",
                                        modifier = Modifier.size(if (esPantallaPequena) 15.dp else 17.dp)
                                    )
                                }
                            }

                            // 🔍 MENÚ DE COBERTURA (SOLO RUTAS FÍSICAS BASE, SIN ESPEJO)
                            DropdownMenu(
                                expanded = showRouteMenu && puedeFiltrarRutas && uiState.listaRutas.size > 1,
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
                                            viewModel?.actualizarFiltroRuta(ruta)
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

            // 🧭 MONITOR DE RUTA EN VIVO DE HOY (SOLO ADMIN — CONVIVE CON COBERTURA DE ARRIBA)
            if (esAdminEfectivo && uiState.unidadesMonitoreo.isNotEmpty()) {
                val uAct = uiState.unidadMonitoreoActiva
                val colorAcentoMonitor = when {
                    uAct == null -> WarningOrange
                    uAct.esEspejo -> if (isDark) Color(0xFFD8B4FE) else Color(0xFF7E22CE)
                    else -> WarningOrange
                }
                val bgMonitor = when {
                    uAct == null -> if (isDark) MaterialTheme.colorScheme.surfaceVariant else Color.White
                    uAct.esEspejo -> if (isDark) Color(0xFF2E1065) else Color(0xFFFAF5FF)
                    else -> if (isDark) Color(0xFF431407) else Color(0xFFFFF7ED)
                }

                Box(modifier = Modifier.padding(top = 4.dp)) {
                    Surface(
                        modifier = Modifier.widthIn(max = (screenWidth - 136).dp),
                        shape = RoundedCornerShape(16.dp),
                        color = bgMonitor,
                        shadowElevation = 3.dp,
                        border = BorderStroke(
                            1.dp,
                            if (uAct != null) colorAcentoMonitor.copy(alpha = 0.55f)
                            else MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showMonitorMenu = !showMonitorMenu
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Assignment,
                                contentDescription = null,
                                tint = colorAcentoMonitor,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = if (uAct != null) "HOY: ${uAct.etiquetaCorta().uppercase()}" else "VER RUTA HOY",
                                fontSize = if (esPantallaPequena) 9.sp else 10.sp,
                                fontWeight = FontWeight.Black,
                                color = if (uAct != null) colorAcentoMonitor else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (uAct?.esEspejo == true) {
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = Color(0xFF9333EA).copy(alpha = if (isDark) 0.32f else 0.16f)
                                ) {
                                    Text(
                                        text = "ESP",
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 0.5.dp),
                                        fontSize = 7.5.sp,
                                        fontWeight = FontWeight.Black,
                                        color = colorAcentoMonitor
                                    )
                                }
                            }
                            Icon(
                                imageVector = if (showMonitorMenu) Icons.Default.Close else Icons.Default.KeyboardArrowDown,
                                contentDescription = "Seleccionar ruta de hoy",
                                tint = if (uAct != null) colorAcentoMonitor else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = showMonitorMenu,
                        onDismissRequest = { showMonitorMenu = false },
                        modifier = Modifier
                            .widthIn(min = 215.dp, max = 270.dp)
                            .shadow(elevation = 8.dp, shape = RoundedCornerShape(14.dp))
                            .background(if (isDark) MaterialTheme.colorScheme.surface else Color.White),
                        offset = androidx.compose.ui.unit.DpOffset(x = 0.dp, y = 4.dp),
                        scrollState = rememberScrollState()
                    ) {
                        val todasSel = uiState.unidadMonitoreoActiva == null
                        DropdownMenuItem(
                            text = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Public,
                                        contentDescription = null,
                                        tint = if (todasSel) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = "TODAS (VISTA GENERAL)",
                                            fontSize = 11.sp,
                                            fontWeight = if (todasSel) FontWeight.Black else FontWeight.Bold,
                                            color = if (todasSel) DelisaRed else MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "Sin enfoque en una hoja de ruta",
                                            fontSize = 9.5.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (todasSel) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = DelisaRed,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            },
                            onClick = {
                                viewModel?.seleccionarUnidadAdmin(null)
                                showMonitorMenu = false
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))

                        uiState.unidadesMonitoreo.forEach { unidad ->
                            val selected = uiState.unidadMonitoreoActiva?.id == unidad.id
                            val rutasU = unidad.rutasPropiasNorm()
                            val enLinea = uiState.vendedores.any { v ->
                                v.status == "ONLINE" && (
                                    (unidad.vendedorUid.isNotBlank() && v.vendedorUid == unidad.vendedorUid) ||
                                        v.ruta.trim().replace(" ", "").lowercase() in rutasU ||
                                        v.nombreRutaDisplay.trim().replace(" ", "").lowercase() in rutasU
                                    )
                            }
                            val subtitulo = buildString {
                                if (unidad.vendedorNombre.isNotBlank()) append(unidad.vendedorNombre)
                                if (unidad.esEspejo && unidad.rutaEspejoNombre.isNotBlank()) {
                                    if (isNotEmpty()) append(" · ")
                                    append("Base ${unidad.rutaEspejoNombre.replace(" Delisa", "")}")
                                }
                            }
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Box(
                                            Modifier
                                                .size(8.dp)
                                                .background(
                                                    if (enLinea) DelisaGreen else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                                                    CircleShape
                                                )
                                        )
                                        Column(Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Text(
                                                    text = unidad.etiquetaCorta().uppercase(),
                                                    fontSize = 11.sp,
                                                    fontWeight = if (selected) FontWeight.Black else FontWeight.Bold,
                                                    color = if (selected) DelisaRed else MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (unidad.esEspejo) {
                                                    Surface(
                                                        shape = RoundedCornerShape(4.dp),
                                                        color = Color(0xFF9333EA).copy(alpha = if (isDark) 0.28f else 0.14f)
                                                    ) {
                                                        Text(
                                                            text = "ESPEJO",
                                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                                            fontSize = 8.sp,
                                                            fontWeight = FontWeight.Black,
                                                            color = if (isDark) Color(0xFFD8B4FE) else Color(0xFF7E22CE)
                                                        )
                                                    }
                                                }
                                            }
                                            if (subtitulo.isNotBlank()) {
                                                Text(
                                                    text = subtitulo,
                                                    fontSize = 9.5.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        if (selected) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                tint = DelisaRed,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                    }
                                },
                                onClick = {
                                    itinerarioMinimizado = false
                                    viewModel?.seleccionarUnidadAdmin(unidad)
                                    showMonitorMenu = false
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            // 📊 RESUMEN DE CATEGORÍAS (Solo si están activos los clientes de cobertura)
            val mostrarVisitadosEnResumen = !esAdminEfectivo || uiState.unidadMonitoreoActiva != null || uiState.modoHojaRuta
            val listaActualResumen = uiState.clientes
            
            val visitadosCount = if (mostrarVisitadosEnResumen) uiState.clientesVisitadosHoy.size else 0
            val vCount = listaActualResumen.count { (!mostrarVisitadosEnResumen || !uiState.clientesVisitadosHoy.containsKey(it.id)) && it.valor.lowercase().trim() == "alto" }
            val aCount = listaActualResumen.count { (!mostrarVisitadosEnResumen || !uiState.clientesVisitadosHoy.containsKey(it.id)) && it.valor.lowercase().trim() == "medio" }
            val rCount = listaActualResumen.count { (!mostrarVisitadosEnResumen || !uiState.clientesVisitadosHoy.containsKey(it.id)) && it.valor.lowercase().trim() == "bajo" }

            AnimatedVisibility(
                visible = activo && listaActualResumen.isNotEmpty(),
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Surface(
                    modifier = Modifier.padding(top = 4.dp),
                    color = if (isDark) MaterialTheme.colorScheme.surfaceVariant else Color.White,
                    shape = RoundedCornerShape(12.dp),
                    shadowElevation = 3.dp,
                    border = BorderStroke(1.dp, if (isDark) Color.White.copy(alpha = 0.1f) else Color.Black.copy(alpha = 0.06f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (mostrarVisitadosEnResumen) {
                            // VISITADOS (NEGRO)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(8.dp).background(Color.Black, CircleShape))
                                Spacer(Modifier.width(4.dp))
                                AnimatedCountTick(count = visitadosCount, fontWeight = FontWeight.Black)
                            }
                            
                            Box(Modifier.width(1.dp).height(12.dp).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)))
                        }

                        // VERDE (ALTO)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).background(DelisaGreen, CircleShape))
                            Spacer(Modifier.width(4.dp))
                            AnimatedCountTick(count = vCount, fontWeight = FontWeight.Bold)
                        }
                        // AMARILLO (MEDIO)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).background(WarningOrange, CircleShape))
                            Spacer(Modifier.width(4.dp))
                            AnimatedCountTick(count = aCount, fontWeight = FontWeight.Bold)
                        }
                        // ROJO (BAJO)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).background(DelisaRed, CircleShape))
                            Spacer(Modifier.width(4.dp))
                            AnimatedCountTick(count = rCount, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // 🧹 Chip rápido para limpiar pines ya visitados del mapa cuando hay hoja de ruta
            val hayVisitadosEnHoja = uiState.modoHojaRuta && uiState.clientesRuta.any { uiState.clientesVisitadosHoy.containsKey(it.id) }
            AnimatedVisibility(
                visible = hayVisitadosEnHoja,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Surface(
                    modifier = Modifier.padding(top = 4.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = if (uiState.soloPendientesEnMapa) WarningOrange else if (isDark) MaterialTheme.colorScheme.surfaceVariant else Color.White,
                    shadowElevation = 3.dp,
                    border = BorderStroke(
                        1.dp,
                        if (uiState.soloPendientesEnMapa) WarningOrange else MaterialTheme.colorScheme.outline.copy(alpha = 0.16f)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                viewModel?.toggleSoloPendientesEnMapa()
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (uiState.soloPendientesEnMapa) Icons.Default.FilterAlt else Icons.Default.Visibility,
                            contentDescription = null,
                            tint = if (uiState.soloPendientesEnMapa) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (uiState.soloPendientesEnMapa) "Solo pendientes ✓" else "Ocultar visitados",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (uiState.soloPendientesEnMapa) Color.White else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // 📍 BOTÓN MI UBICACIÓN
        val fabInteraction = remember { MutableInteractionSource() }
        val fabPressed by fabInteraction.collectIsPressedAsState()
        val fabScale by animateFloatAsState(
            targetValue = if (fabPressed) 0.88f else 1f,
            animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
            label = "miUbicacionFabScale"
        )
        FloatingActionButton(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                val hasPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                if (hasPermission) {
                    val fusedLocationClient = LocationServices.getFusedLocationProviderClient(context)
                    fusedLocationClient.lastLocation.addOnSuccessListener { location ->
                        if (location != null) {
                            scope.launch { cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(LatLng(location.latitude, location.longitude), 18f)) }
                        } else {
                            Toast.makeText(context, "Activa el GPS de tu dispositivo para ubicarte", Toast.LENGTH_SHORT).show()
                        }
                    }.addOnFailureListener {
                        Toast.makeText(context, "No se pudo obtener la ubicación GPS", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(context, "Permiso de ubicación no concedido", Toast.LENGTH_SHORT).show()
                }
            },
            interactionSource = fabInteraction,
            containerColor = DelisaRed, contentColor = Color.White, shape = CircleShape,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .padding(bottom = paddingFab.coerceAtLeast(0.dp))
                .graphicsLayer { scaleX = fabScale; scaleY = fabScale }
                .size(if (esPantallaPequena) 44.dp else 50.dp)
                .then(if (isDark) Modifier.border(1.dp, Color.White.copy(alpha = 0.15f), CircleShape) else Modifier)
        ) { Icon(Icons.Default.MyLocation, null, modifier = Modifier.size(if (esPantallaPequena) 18.dp else 22.dp)) }

        // 📇 TARJETAS INFERIORES
        Column(modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp, vertical = 16.dp).zIndex(10f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            
            // 🚨 CASO: SIN RUTA PROGRAMADA PARA HOY (SOLO VENDEDORES)
            var showSinRuta by remember(uiState.sinRutaParaHoy) { mutableStateOf(uiState.sinRutaParaHoy) }
            
            AnimatedVisibility(
                visible = showSinRuta && !uiState.modoHojaRuta,
                enter = slideInVertically(
                    initialOffsetY = { it / 2 },
                    animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)
                ) + fadeIn(tween(220)),
                exit = slideOutVertically(
                    targetOffsetY = { it / 2 },
                    animationSpec = tween(180)
                ) + fadeOut(tween(150))
            ) {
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

            // 🧭 TARJETA COCKPIT DE ITINERARIO (Minimizable — nunca borra la ruta; oculta temporalmente mientras hay un cliente abierto)
            AnimatedVisibility(
                visible = uiState.modoHojaRuta && uiState.itinerarioActivo != null && !hayDetalle,
                enter = slideInVertically(
                    initialOffsetY = { it / 2 },
                    animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)
                ) + fadeIn(tween(220)) + scaleIn(initialScale = 0.96f),
                exit = slideOutVertically(
                    targetOffsetY = { it / 2 },
                    animationSpec = tween(160)
                ) + fadeOut(tween(140))
            ) {
                uiState.itinerarioActivo?.let { iti ->
                    val visitadosEnHoja = uiState.clientesRuta.count { uiState.clientesVisitadosHoy.containsKey(it.id) }
                    val totalEnHoja = uiState.clientesRuta.size
                    val faltan = (totalEnHoja - visitadosEnHoja).coerceAtLeast(0)
                    val vendidoEnHoja = remember(uiState.clientesRuta, uiState.clientesVisitadosHoy, uiState.vendidoHoyTotal) {
                        val sumaHoja = uiState.clientesRuta.sumOf { uiState.clientesVisitadosHoy[it.id] ?: 0.0 }
                        if (uiState.vendidoHoyTotal > sumaHoja) uiState.vendidoHoyTotal else sumaHoja
                    }
                    val metaAnimada by animateFloatAsState(
                        targetValue = uiState.metaRuta.toFloat(),
                        animationSpec = tween(durationMillis = 600, easing = FastOutSlowInEasing),
                        label = "metaRutaOdometer"
                    )
                    val vendidoAnimado by animateFloatAsState(
                        targetValue = vendidoEnHoja.toFloat(),
                        animationSpec = tween(durationMillis = 600, easing = FastOutSlowInEasing),
                        label = "vendidoRutaOdometer"
                    )
                    val pctMeta = if (uiState.metaRuta > 0.0) (vendidoEnHoja / uiState.metaRuta).toFloat().coerceIn(0f, 1f) else 0f
                    val pctMetaReal = if (uiState.metaRuta > 0.0) ((vendidoEnHoja / uiState.metaRuta) * 100.0).toInt() else 0
                    val metaCumplida = uiState.metaRuta > 0.0 && vendidoEnHoja >= uiState.metaRuta

                    val diaC = when (iti.diaSemana) {
                        "Lun" -> "Lun"; "Mar" -> "Mar"; "Mie" -> "Mié"; "Jue" -> "Jue"; "Vie" -> "Vie"; "Sab" -> "Sáb"; else -> iti.diaSemana
                    }
                    val cicloVisual = when (iti.frecuencia) {
                        "Par", "A" -> "A"
                        "Non", "B" -> "B"
                        else -> iti.frecuencia
                    }
                    val miLatLng = miUbicacionActual?.let { LatLng(it.latitude, it.longitude) }
                    val proximoPendiente = remember(uiState.clientesRuta, uiState.clientesVisitadosHoy, miLatLng) {
                        val pends = uiState.clientesRuta.filter { !uiState.clientesVisitadosHoy.containsKey(it.id) }
                        if (pends.isEmpty()) null
                        else if (miLatLng != null) {
                            pends.minByOrNull { c ->
                                val d = calcularDistanciaMetrosMapa(miUbicacionActual, c.ubicacionLat, c.ubicacionLng)
                                if (d < 0f) Float.MAX_VALUE else d
                            }
                        } else pends.first()
                    }
                    val distProximoTxt = proximoPendiente?.let {
                        val d = calcularDistanciaMetrosMapa(miUbicacionActual, it.ubicacionLat, it.ubicacionLng)
                        if (d >= 0f) formatearDistanciaMapa(d) else ""
                    }.orEmpty()

                    val unidadCockpit = if (esAdminEfectivo) uiState.unidadMonitoreoActiva else null
                    val tituloRutaCockpit = (unidadCockpit?.etiquetaCorta() ?: iti.rutaId.replace(" Delisa", "")).uppercase()
                    val subtituloUnidadCockpit = remember(unidadCockpit, iti.rutaId) {
                        if (unidadCockpit == null) ""
                        else buildString {
                            if (unidadCockpit.vendedorNombre.isNotBlank()) append(unidadCockpit.vendedorNombre)
                            val itinNom = iti.rutaId.replace(" Delisa", "").trim()
                            if (itinNom.isNotBlank() && !itinNom.equals(unidadCockpit.etiquetaCorta(), ignoreCase = true)) {
                                if (isNotEmpty()) append(" · ")
                                append("Itin. $itinNom")
                            }
                        }
                    }
                    val colorEspejoBadge = if (isDark) Color(0xFFD8B4FE) else Color(0xFF7E22CE)

                    AnimatedContent(
                        targetState = itinerarioMinimizado,
                        transitionSpec = {
                            (fadeIn(tween(180)) + expandVertically()) togetherWith (fadeOut(tween(140)) + shrinkVertically())
                        },
                        label = "cockpitMinimizeAnim"
                    ) { minimizado ->
                        if (minimizado) {
                            // 💊 PÍLDORA MINIMIZADA (1 toque para re-abrir, nunca pierde el itinerario)
                            Surface(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    itinerarioMinimizado = false
                                },
                                modifier = Modifier.fillMaxWidth().shadow(8.dp, RoundedCornerShape(18.dp)),
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.2.dp, (if (metaCumplida) DelisaGreen else WarningOrange).copy(alpha = 0.55f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Assignment, null, tint = WarningOrange, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(7.dp))
                                    Text(
                                        text = tituloRutaCockpit,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Black,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (unidadCockpit?.esEspejo == true) {
                                        Spacer(Modifier.width(5.dp))
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = Color(0xFF9333EA).copy(alpha = if (isDark) 0.28f else 0.14f)
                                        ) {
                                            Text(
                                                text = "ESP",
                                                color = colorEspejoBadge,
                                                fontSize = 8.sp,
                                                fontWeight = FontWeight.Black,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    Surface(color = WarningOrange, shape = RoundedCornerShape(6.dp)) {
                                        Text(
                                            text = "$visitadosEnHoja/$totalEnHoja",
                                            color = Color.White,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Black,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                                        )
                                    }
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        text = "${fmtMoneda.format(vendidoAnimado.toDouble())} / ${fmtMoneda.format(metaAnimada.toDouble())}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (metaCumplida) DelisaGreenDark else DelisaRed,
                                        maxLines = 1
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Icon(Icons.Default.KeyboardArrowUp, "Expandir", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                }
                            }
                        } else {
                            // 🎛️ COCKPIT DE RUTA EXPANDIDO
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .shadow(10.dp, RoundedCornerShape(22.dp)),
                                shape = RoundedCornerShape(22.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.2.dp, (if (metaCumplida) DelisaGreen else WarningOrange).copy(alpha = 0.42f))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 13.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    // Fila 1: Nombre de ruta + día/sem + avance visitas + Encuadrar + Minimizar (+ Salir en Admin)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            Modifier
                                                .size(30.dp)
                                                .background(
                                                    (if (unidadCockpit?.esEspejo == true) Color(0xFF9333EA) else WarningOrange).copy(alpha = 0.14f),
                                                    RoundedCornerShape(9.dp)
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                Icons.AutoMirrored.Filled.Assignment,
                                                null,
                                                tint = if (unidadCockpit?.esEspejo == true) colorEspejoBadge else WarningOrange,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = tituloRutaCockpit,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    fontSize = if (esPantallaPequena) 12.sp else 13.sp,
                                                    fontWeight = FontWeight.Black,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (unidadCockpit?.esEspejo == true) {
                                                    Spacer(Modifier.width(5.dp))
                                                    Surface(
                                                        shape = RoundedCornerShape(5.dp),
                                                        color = Color(0xFF9333EA).copy(alpha = if (isDark) 0.28f else 0.14f)
                                                    ) {
                                                        Text(
                                                            text = "ESPEJO",
                                                            color = colorEspejoBadge,
                                                            fontSize = 8.sp,
                                                            fontWeight = FontWeight.Black,
                                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                        )
                                                    }
                                                }
                                                Spacer(Modifier.width(5.dp))
                                                Surface(
                                                    color = WarningOrange.copy(alpha = 0.14f),
                                                    shape = RoundedCornerShape(6.dp)
                                                ) {
                                                    Text(
                                                        text = "$diaC · S.$cicloVisual",
                                                        color = WarningOrange,
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Black,
                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                                                    )
                                                }
                                                Spacer(Modifier.width(5.dp))
                                                Surface(
                                                    color = if (faltan == 0) DelisaGreenDark else WarningOrange,
                                                    shape = RoundedCornerShape(6.dp)
                                                ) {
                                                    Text(
                                                        text = "$visitadosEnHoja/$totalEnHoja",
                                                        color = Color.White,
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Black,
                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                                                    )
                                                }
                                            }
                                            if (subtituloUnidadCockpit.isNotBlank()) {
                                                Text(
                                                    text = subtituloUnidadCockpit,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                viewModel?.centrarEnItinerario()
                                            },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(Icons.Default.CenterFocusStrong, "Encuadrar ruta", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                                        }
                                        IconButton(
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                itinerarioMinimizado = true
                                            },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(Icons.Default.KeyboardArrowDown, "Minimizar", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
                                        }
                                        if (esAdminEfectivo) {
                                            IconButton(
                                                onClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    viewModel?.seleccionarUnidadAdmin(null)
                                                },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(Icons.Default.Close, "Ver todas las rutas", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }

                                    // Fila 2: Vendido hoy vs Meta Inteligente + barra de progreso
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.Bottom
                                        ) {
                                            Row(verticalAlignment = Alignment.Bottom) {
                                                Text(
                                                    text = fmtMoneda.format(vendidoAnimado.toDouble()),
                                                    fontSize = if (esPantallaPequena) 15.sp else 17.sp,
                                                    fontWeight = FontWeight.Black,
                                                    color = if (metaCumplida) DelisaGreenDark else DelisaRed
                                                )
                                                Spacer(Modifier.width(5.dp))
                                                Text(
                                                    text = "vendido",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                if (uiState.esMetaInteligente) {
                                                    Surface(
                                                        shape = RoundedCornerShape(5.dp),
                                                        color = DelisaBlue.copy(alpha = if (isDark) 0.22f else 0.12f)
                                                    ) {
                                                        Text(
                                                            text = "META IA",
                                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                                            fontSize = 8.sp,
                                                            fontWeight = FontWeight.Black,
                                                            color = if (isDark) Color(0xFF93C5FD) else DelisaBlueDark
                                                        )
                                                    }
                                                    Spacer(Modifier.width(5.dp))
                                                }
                                                Text(
                                                    text = fmtMoneda.format(metaAnimada.toDouble()),
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                if (uiState.metaRuta > 0.0) {
                                                    Text(
                                                        text = " · $pctMetaReal%",
                                                        fontSize = 10.5.sp,
                                                        fontWeight = FontWeight.Black,
                                                        color = if (metaCumplida) DelisaGreenDark else WarningOrange
                                                    )
                                                }
                                            }
                                        }
                                        if (uiState.metaRuta > 0.0) {
                                            val progAnim by animateFloatAsState(
                                                targetValue = pctMeta,
                                                animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessLow),
                                                label = "progCockpitMapa"
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(5.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth(progAnim.coerceAtLeast(if (vendidoEnHoja > 0.0) 0.03f else 0f))
                                                        .fillMaxHeight()
                                                        .clip(CircleShape)
                                                        .background(
                                                            Brush.horizontalGradient(
                                                                if (metaCumplida) listOf(DelisaGreen, DelisaGreenDark)
                                                                else listOf(DelisaRed, WarningOrange)
                                                            )
                                                        )
                                                )
                                            }
                                        }
                                    }

                                    // Fila 3: Botones de trabajo inmediato (Siguiente + Lista de ruta)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Surface(
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                val sig = viewModel?.irAlSiguientePendiente(miLatLng)
                                                if (sig == null) {
                                                    Toast.makeText(context, "¡Ya visitaste todos los clientes de esta ruta!", Toast.LENGTH_SHORT).show()
                                                }
                                            },
                                            modifier = Modifier.weight(1.25f),
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (faltan == 0) DelisaGreenDark else DelisaRed
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.Center
                                            ) {
                                                Icon(
                                                    imageVector = if (faltan == 0) Icons.Default.CheckCircle else Icons.Default.NearMe,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(Modifier.width(5.dp))
                                                val lblSig = when {
                                                    faltan == 0 -> "Ruta completada"
                                                    proximoPendiente != null && proximoPendiente.ordenVisita > 0 && distProximoTxt.isNotEmpty() ->
                                                        "Siguiente #${proximoPendiente.ordenVisita} · $distProximoTxt"
                                                    proximoPendiente != null && proximoPendiente.ordenVisita > 0 ->
                                                        "Siguiente #${proximoPendiente.ordenVisita}"
                                                    else -> "Siguiente pendiente"
                                                }
                                                Text(
                                                    text = lblSig,
                                                    color = Color.White,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }

                                        Surface(
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                showListaRutaSheet = true
                                            },
                                            modifier = Modifier.weight(0.85f),
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isDark) 0.7f else 0.75f),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.22f))
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.FormatListBulleted,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(Modifier.width(5.dp))
                                                Text(
                                                    text = if (faltan > 0) "Lista ($faltan)" else "Lista ($totalEnHoja)",
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    fontSize = 11.sp,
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
                }
            }

            val lastClienteState = remember { mutableStateOf(uiState.selectedCliente) }
            if (uiState.selectedCliente != null) {
                lastClienteState.value = uiState.selectedCliente
            }
            val detalleTarget = remember(uiState.selectedCliente?.id, uiState.vendedorSeleccionadoRuta) {
                uiState.selectedCliente?.let { "C:${it.id}" }
                    ?: uiState.vendedorSeleccionadoRuta?.let { "V:$it" }
            }
            AnimatedContent(
                targetState = detalleTarget,
                transitionSpec = {
                    val enterAnim = slideInVertically(
                        initialOffsetY = { it / 2 },
                        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)
                    ) + fadeIn(tween(220)) + scaleIn(initialScale = 0.95f)
                    val exitAnim = slideOutVertically(
                        targetOffsetY = { it / 2 },
                        animationSpec = tween(160)
                    ) + fadeOut(tween(140))
                    enterAnim togetherWith exitAnim
                },
                label = "detalleMapaCardAnim"
            ) { target ->
                when {
                    target != null && target.startsWith("C:") -> {
                        val cli = uiState.selectedCliente?.takeIf { "C:${it.id}" == target }
                            ?: lastClienteState.value?.takeIf { "C:${it.id}" == target }
                        if (cli != null) {
                            val ordenCli = uiState.clientesRuta.firstOrNull { it.id == cli.id }?.ordenVisita ?: cli.ordenVisita
                            ClienteCard(
                                cliente = cli,
                                navController = navController,
                                isAdminOverride = isAdminOverride,
                                ordenVisita = ordenCli,
                                montoHoy = uiState.clientesVisitadosHoy[cli.id],
                                motivoSinVentaHoy = uiState.motivosSinVentaHoy[cli.id],
                                ticketIdHoy = uiState.ticketsHoyPorCliente[cli.id],
                                inteligencia = uiState.inteligenciaMapa[cli.id],
                                miUbicacion = miUbicacionActual,
                                onClose = { viewModel?.selectCliente(null) }
                            )
                        }
                    }
                    target != null && target.startsWith("V:") -> {
                        val vRuta = target.removePrefix("V:")
                        uiState.vendedores.find { it.ruta == vRuta }?.let { VendedorInfoCard(it) }
                    }
                }
            }
        }

        // DIALOGOS (Selector unificado con Pantalla_Clientes)
        if (showRouteSelector) {
            val rutasOpciones = remember(
                esAdminEfectivo,
                uiState.opcionesRutasItinerarioAdmin,
                uiState.opcionesRutasItinerario,
                uiState.listaRutasItinerario,
                uiState.listaRutas
            ) {
                when {
                    esAdminEfectivo && uiState.opcionesRutasItinerarioAdmin.isNotEmpty() -> uiState.opcionesRutasItinerarioAdmin
                    uiState.opcionesRutasItinerario.isNotEmpty() -> uiState.opcionesRutasItinerario
                    uiState.listaRutasItinerario.isNotEmpty() -> uiState.listaRutasItinerario.map { RutaOpcionItinerario(id = it, nombre = it) }
                    else -> uiState.listaRutas.filter { it != "Todas las Rutas" }.map { RutaOpcionItinerario(id = it, nombre = it) }
                }
            }
            val rutaInicial = remember(
                uiState.unidadMonitoreoActiva,
                uiState.itinerarioActivo,
                uiState.miRuta,
                uiState.miRutaNombre,
                uiState.rutaEspejo,
                uiState.filtroRuta,
                rutasOpciones
            ) {
                val candidatas = listOfNotNull(
                    uiState.unidadMonitoreoActiva?.nombre?.takeIf { it.isNotBlank() },
                    uiState.unidadMonitoreoActiva?.id?.takeIf { it.isNotBlank() },
                    uiState.itinerarioActivo?.rutaId?.takeIf { it.isNotBlank() },
                    uiState.filtroRuta.takeIf { it.isNotEmpty() && it != "Todas las Rutas" },
                    uiState.rutaEspejo?.takeIf { it.isNotBlank() },
                    uiState.miRutaNombre?.takeIf { it.isNotBlank() },
                    uiState.miRuta?.takeIf { it.isNotBlank() }
                )
                candidatas.firstNotNullOfOrNull { cand ->
                    rutasOpciones.firstOrNull {
                        it.nombre.replace(" ", "").equals(cand.replace(" ", ""), ignoreCase = true) ||
                            it.id.replace(" ", "").equals(cand.replace(" ", ""), ignoreCase = true)
                    }?.nombre
                } ?: rutasOpciones.firstOrNull()?.nombre ?: ""
            }
            val diaInicial = remember(uiState.itinerarioActivo, uiState.diaHoy) {
                val d = uiState.itinerarioActivo?.diaSemana?.takeIf { it.isNotBlank() && it != "Dom" }
                    ?: uiState.diaHoy.takeIf { it.isNotBlank() && it != "Dom" }
                    ?: "Lun"
                d
            }
            val cicloInicial = remember(uiState.itinerarioActivo, uiState.cicloHoy) {
                when (uiState.itinerarioActivo?.frecuencia) {
                    "A", "Par" -> "A"
                    "B", "Non" -> "B"
                    else -> uiState.cicloHoy.ifBlank { "A" }
                }
            }

            DialogoCambiarItinerarioDia(
                rutasDisponibles = rutasOpciones,
                rutaInicialNombre = rutaInicial,
                diaInicial = diaInicial,
                cicloInicial = cicloInicial,
                esPersonalizado = uiState.esDirectivoEnModoRuta && uiState.esItinerarioPersonalizado,
                onContarClientes = { ruta, dia, ciclo -> viewModel?.contarClientesItinerario(ruta, dia, ciclo) ?: 0 },
                onConfirmar = { ruta, dia, ciclo ->
                    itinerarioMinimizado = false
                    if (uiState.esDirectivoEnModoRuta) {
                        viewModel?.fijarItinerarioDelDia(context, ruta.nombre, dia, ciclo)
                    } else if (esAdminEfectivo) {
                        viewModel?.cargarHojaRutaAdmin(ruta, dia, ciclo)
                    } else {
                        viewModel?.cargarHojaRuta(ruta.nombre, dia, ciclo)
                    }
                    showRouteSelector = false
                },
                onRestaurar = {
                    itinerarioMinimizado = false
                    viewModel?.restaurarItinerarioDelDia(context)
                    showRouteSelector = false
                },
                onDismiss = { showRouteSelector = false },
                titulo = if (uiState.esDirectivoEnModoRuta) "Cambiar Itinerario de Hoy" else "Visualizar Hoja de Ruta",
                subtitulo = if (uiState.esDirectivoEnModoRuta) "Aplica solo para hoy y se reinicia mañana" else "Selecciona ruta (o espejo), día y semana para consultar",
                textoConfirmar = if (uiState.esDirectivoEnModoRuta) "APLICAR ITINERARIO" else "VISUALIZAR RUTA"
            )
        }

        if (showLayerSheet) {
            ModalBottomSheet(onDismissRequest = { showLayerSheet = false }, sheetState = sheetState, containerColor = if (isDark) MaterialTheme.colorScheme.surface else Color.White, dragHandle = { BottomSheetDefaults.DragHandle(color = DelisaRed.copy(0.4f)) }) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 40.dp)) {
                    Text("TIPO DE MAPA", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.sp)
                    Spacer(Modifier.height(20.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        MapTypeOption("Estándar", Icons.Default.Map, uiState.mapType == MapType.NORMAL && uiState.mapStyleJson == null) { viewModel?.setMapType(MapType.NORMAL); showLayerSheet = false }
                        MapTypeOption("Satélite", Icons.Default.Satellite, uiState.mapType == MapType.SATELLITE) { viewModel?.setMapType(MapType.SATELLITE); showLayerSheet = false }
                        MapTypeOption("Noche", Icons.Default.DarkMode, uiState.mapStyleJson != null) { viewModel?.setMapType(MapType.NORMAL, darkMapStyleJson); showLayerSheet = false }
                    }
                }
            }
        }

        if (showListaRutaSheet && uiState.modoHojaRuta) {
            BottomSheetListaRuta(
                itinerario = uiState.itinerarioActivo,
                unidadMonitoreo = if (esAdminEfectivo) uiState.unidadMonitoreoActiva else null,
                clientesRuta = uiState.clientesRuta,
                visitadosHoy = uiState.clientesVisitadosHoy,
                motivosSinVenta = uiState.motivosSinVentaHoy,
                ticketsHoy = uiState.ticketsHoyPorCliente,
                inteligenciaMapa = uiState.inteligenciaMapa,
                vendidoHoyTotal = uiState.vendidoHoyTotal,
                metaRuta = uiState.metaRuta,
                miUbicacion = miUbicacionActual,
                esAdmin = esAdminEfectivo,
                onSeleccionarCliente = { cli ->
                    showListaRutaSheet = false
                    viewModel?.enfocarCliente(cli)
                },
                onVenderCliente = { cli ->
                    showListaRutaSheet = false
                    navController.navigate("pantalla_ventas/${cli.id}?origen=Mapa&isAdminOverride=${isAdminOverride ?: false}")
                },
                onVerTicket = { ticketId ->
                    showListaRutaSheet = false
                    navController.navigate("detalle_venta_admin/$ticketId")
                },
                onBuscarEnTodasLasRutas = { q ->
                    showListaRutaSheet = false
                    queryInicialBuscador = q
                    showBuscadorSheet = true
                },
                onOcultarHojaRuta = {
                    showListaRutaSheet = false
                    if (esAdminEfectivo && uiState.unidadMonitoreoActiva != null) {
                        viewModel?.seleccionarUnidadAdmin(null)
                    } else {
                        viewModel?.limpiarHojaRuta()
                    }
                },
                onDismiss = { showListaRutaSheet = false }
            )
        }

        if (showBuscadorSheet) {
            val baseBuscador = remember(uiState.todosClientesBuscador, uiState.clientes, uiState.clientesRuta) {
                uiState.todosClientesBuscador.ifEmpty { (uiState.clientesRuta + uiState.clientes).distinctBy { it.id } }
            }
            val ordenEnRutaMap = remember(uiState.clientesRuta) {
                uiState.clientesRuta.associate { it.id to it.ordenVisita }
            }
            BottomSheetBuscadorMapa(
                clientes = baseBuscador,
                ordenEnRuta = ordenEnRutaMap,
                visitadosHoy = uiState.clientesVisitadosHoy,
                motivosSinVenta = uiState.motivosSinVentaHoy,
                ticketsHoy = uiState.ticketsHoyPorCliente,
                inteligenciaMapa = uiState.inteligenciaMapa,
                miUbicacion = miUbicacionActual,
                initialQuery = queryInicialBuscador,
                onSeleccionarCliente = { cli ->
                    showBuscadorSheet = false
                    viewModel?.enfocarCliente(cli)
                },
                onVenderCliente = { cli ->
                    showBuscadorSheet = false
                    navController.navigate("pantalla_ventas/${cli.id}?origen=Mapa&isAdminOverride=${isAdminOverride ?: false}")
                },
                onVerTicket = { ticketId ->
                    showBuscadorSheet = false
                    navController.navigate("detalle_venta_admin/$ticketId")
                },
                onDismiss = { showBuscadorSheet = false }
            )
        }
    }
}

@Composable
private fun LivePulseDot(color: Color, modifier: Modifier = Modifier) {
    val infiniteTransition = rememberInfiniteTransition(label = "liveDot")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.75f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "liveDotScale"
    )
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.65f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "liveDotAlpha"
    )
    Box(modifier = modifier.size(12.dp), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .graphicsLayer { scaleX = pulseScale; scaleY = pulseScale; alpha = pulseAlpha }
                .background(color, CircleShape)
        )
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(color, CircleShape)
        )
    }
}

@Composable
private fun MapFollowPill(
    label: String,
    icon: ImageVector,
    activo: Boolean,
    isDark: Boolean,
    tamTexto: androidx.compose.ui.unit.TextUnit,
    tamIcono: Dp,
    cornerRadius: Dp,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.93f else if (activo) 1.03f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "followPillScale"
    )
    val cardBg by animateColorAsState(
        targetValue = if (activo) DelisaRed else if (isDark) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
        animationSpec = tween(260),
        label = "followPillBg"
    )
    val textTint by animateColorAsState(
        targetValue = if (activo) Color.White else if (isDark) Color.White else MaterialTheme.colorScheme.onSurface,
        animationSpec = tween(260),
        label = "followPillText"
    )
    val iconTint by animateColorAsState(
        targetValue = if (activo) Color.White else DelisaRed,
        animationSpec = tween(260),
        label = "followPillIcon"
    )

    Card(
        modifier = Modifier
            .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
            .shadow(if (activo) 8.dp else 4.dp, RoundedCornerShape(cornerRadius))
            .clip(RoundedCornerShape(cornerRadius))
            .clickable(interactionSource = interactionSource, indication = ripple(), onClick = onClick),
        shape = RoundedCornerShape(cornerRadius),
        colors = CardDefaults.cardColors(containerColor = cardBg)
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .animateContentSize(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, tint = iconTint, modifier = Modifier.size(tamIcono))
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                fontSize = tamTexto,
                fontWeight = FontWeight.Bold,
                color = textTint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (activo) {
                Spacer(Modifier.width(5.dp))
                LivePulseDot(color = Color.White)
            }
        }
    }
}

@Composable
private fun MapControlIconButton(
    icon: ImageVector,
    containerColor: Color,
    iconTint: Color,
    buttonSize: Dp,
    iconSize: Dp,
    isActivePulse: Boolean = false,
    pulseColor: Color = DelisaRed,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.88f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
        label = "mapBtnScale"
    )
    val bgColor by animateColorAsState(
        targetValue = containerColor,
        animationSpec = tween(250),
        label = "mapBtnBg"
    )
    val tintColor by animateColorAsState(
        targetValue = iconTint,
        animationSpec = tween(250),
        label = "mapBtnTint"
    )

    val borderPulseAlpha = if (isActivePulse) {
        val inf = rememberInfiniteTransition(label = "mapBtnPulse")
        val a by inf.animateFloat(
            initialValue = 0.25f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "mapBtnPulseAlpha"
        )
        a
    } else 0f

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        color = bgColor,
        shadowElevation = if (isActivePulse) 7.dp else 4.dp,
        shape = RoundedCornerShape(14.dp),
        border = if (isActivePulse) BorderStroke(1.5.dp, pulseColor.copy(alpha = borderPulseAlpha)) else null,
        modifier = Modifier
            .size(buttonSize)
            .graphicsLayer { scaleX = scale; scaleY = scale }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, null, modifier = Modifier.size(iconSize), tint = tintColor)
        }
    }
}

@Composable
private fun AnimatedCountTick(count: Int, fontWeight: FontWeight) {
    AnimatedContent(
        targetState = count,
        transitionSpec = {
            (slideInVertically { -it / 2 } + fadeIn(tween(160))) togetherWith
            (slideOutVertically { it / 2 } + fadeOut(tween(120)))
        },
        label = "countTick"
    ) { value ->
        Text(text = "$value", fontSize = 10.sp, fontWeight = fontWeight)
    }
}

@Composable
fun ClienteCard(
    cliente: Cliente,
    navController: NavController,
    isAdminOverride: Boolean? = null,
    ordenVisita: Int = cliente.ordenVisita,
    montoHoy: Double? = null,
    motivoSinVentaHoy: String? = cliente.motivoSinVentaHoy,
    ticketIdHoy: String? = cliente.ultimoTicketIdHoy,
    inteligencia: MapaClienteInteligencia? = null,
    miUbicacion: Location? = null,
    onClose: (() -> Unit)? = null
) {
    val isDark = LocalIsDarkTheme.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val fmtMoneda = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-MX")) }

    val distMetros = remember(miUbicacion, cliente.ubicacionLat, cliente.ubicacionLng) {
        calcularDistanciaMetrosMapa(miUbicacion, cliente.ubicacionLat, cliente.ubicacionLng)
    }
    val distTxt = remember(distMetros) { if (distMetros >= 0f) formatearDistanciaMapa(distMetros) else "" }
    val telLimpio = cliente.telefono?.trim().orEmpty()
    val tieneTel = telLimpio.any { it.isDigit() }
    val yaVisitadoHoy = montoHoy != null
    val esSinVentaHoy = montoHoy != null && montoHoy <= 0.0
    val estadoComercialMapa = if (!yaVisitadoHoy) inteligencia?.estadoComercial else null
    val valorColor = when {
        esSinVentaHoy -> WarningOrange
        yaVisitadoHoy -> DelisaGreen
        estadoComercialMapa != null -> coloresEstadoComercialUi(estadoComercialMapa, isDark).accent
        else -> MaterialTheme.colorScheme.outline
    }
    val metaCli = inteligencia?.metaObjetivo?.takeIf { it > 0.0 } ?: cliente.metaInteligente
    val probCli = inteligencia?.probabilidadPct ?: cliente.probabilidadPct
    val promCli = inteligencia?.promedioCompra?.takeIf { it > 0.0 } ?: cliente.promedioCompra
    val slotsVisitas = inteligencia?.ultimasVisitas?.takeIf { it.isNotEmpty() } ?: cliente.ultimasVisitas

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(12.dp, RoundedCornerShape(24.dp)),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, valorColor.copy(alpha = if (isDark) 0.42f else 0.30f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            // 1️⃣ Encabezado clickeable → Detalle de Cliente
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable {
                        navController.navigate("detalle_cliente/${cliente.id}?origen=Mapa")
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.size(62.dp), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(60.dp)
                            .clip(RoundedCornerShape(17.dp))
                            .border(2.dp, valorColor, RoundedCornerShape(17.dp))
                            .padding(2.dp)
                    ) {
                        AsyncImage(
                            model = cliente.fotoUrl,
                            contentDescription = null,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(15.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentScale = ContentScale.Crop
                        )
                    }
                    if (ordenVisita > 0) {
                        Surface(
                            modifier = Modifier.align(Alignment.TopStart),
                            shape = RoundedCornerShape(7.dp),
                            color = DelisaRed,
                            shadowElevation = 2.dp
                        ) {
                            Text(
                                text = "#$ordenVisita",
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                color = Color.White,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                }

                Spacer(Modifier.width(12.dp))

                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = cliente.nombreNegocio,
                            fontWeight = FontWeight.Black,
                            fontSize = 15.5.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (distTxt.isNotEmpty()) {
                            Spacer(Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                            ) {
                                Text(
                                    text = distTxt,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp),
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    Text(
                        text = cliente.nombreDueno?.takeIf { it.isNotBlank() } ?: "Propietario no registrado",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))

                    val notaIntroMapa = limpiarNotaIntroGomitasPdf(inteligencia?.notaIntro)
                    val montoIntroMapa = inteligencia?.ticketSiCompraTotal ?: 0.0
                    val esIntroMapa = !yaVisitadoHoy && !esSinVentaHoy && notaIntroMapa.isNotBlank()

                    if (esIntroMapa) {
                        val introPurple = if (isDark) Color(0xFFCE93D8) else Color(0xFF6A1B9A)
                        val introPurpleSolid = if (isDark) Color(0xFF9C27B0) else Color(0xFF7B1FA2)
                        Surface(
                            shape = RoundedCornerShape(9.dp),
                            color = Color(0xFF7B1FA2).copy(alpha = if (isDark) 0.22f else 0.10f),
                            border = BorderStroke(1.dp, Color(0xFF7B1FA2).copy(alpha = if (isDark) 0.45f else 0.28f))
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
                                        text = notaIntroMapa,
                                        color = if (isDark) Color(0xFFF3E5F5) else Color(0xFF4A148C),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (montoIntroMapa > 0.0) {
                                    Surface(
                                        shape = RoundedCornerShape(7.dp),
                                        color = introPurpleSolid
                                    ) {
                                        Text(
                                            text = formatearMontoCortoPdf(montoIntroMapa),
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            color = Color.White,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Black,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                    }

                    // Estado de hoy o Meta Inteligente
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (esSinVentaHoy) {
                            Surface(
                                onClick = {
                                    if (!ticketIdHoy.isNullOrBlank()) {
                                        navController.navigate("detalle_venta_admin/$ticketIdHoy")
                                    }
                                },
                                enabled = !ticketIdHoy.isNullOrBlank(),
                                shape = RoundedCornerShape(7.dp),
                                color = WarningOrange.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = if (!motivoSinVentaHoy.isNullOrBlank()) "SIN VENTA · $motivoSinVentaHoy" else "SIN VENTA · $0",
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    color = WarningOrange,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        } else if (yaVisitadoHoy) {
                            Surface(
                                onClick = {
                                    if (!ticketIdHoy.isNullOrBlank()) {
                                        navController.navigate("detalle_venta_admin/$ticketIdHoy")
                                    }
                                },
                                enabled = !ticketIdHoy.isNullOrBlank(),
                                shape = RoundedCornerShape(7.dp),
                                color = DelisaGreen.copy(alpha = if (isDark) 0.24f else 0.15f)
                            ) {
                                Text(
                                    text = "✓ ${fmtMoneda.format(montoHoy ?: 0.0)}" + if (!ticketIdHoy.isNullOrBlank()) " · Ticket" else "",
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    color = if (isDark) Color(0xFF86EFAC) else DelisaGreenDark,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }
                        } else if (esIntroMapa) {
                            if (metaCli > 0.0) {
                                Text(
                                    text = "Aporte a meta: ${formatearMontoCortoPdf(metaCli)}",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        } else if (metaCli > 0.0) {
                            Surface(
                                shape = RoundedCornerShape(7.dp),
                                color = DelisaBlue.copy(alpha = if (isDark) 0.22f else 0.11f)
                            ) {
                                Text(
                                    text = "Meta ${fmtMoneda.format(metaCli)}" + (probCli?.let { " · $it%" } ?: ""),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    color = if (isDark) Color(0xFF93C5FD) else DelisaBlueDark,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        } else if (promCli > 0.0) {
                            Surface(
                                shape = RoundedCornerShape(7.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                            ) {
                                Text(
                                    text = "Prom. ${fmtMoneda.format(promCli)}",
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        if (estadoComercialMapa != null && !inteligencia?.badgeEstado.isNullOrBlank()) {
                            EstadoClientePill(
                                estado = estadoComercialMapa,
                                texto = inteligencia.badgeEstado,
                                isDark = isDark,
                                compact = true
                            )
                        }
                    }

                    if (estadoComercialMapa != null && !inteligencia?.diagnosticoEstado.isNullOrBlank() &&
                        (estadoComercialMapa == EstadoComercialCliente.URGENTE ||
                            estadoComercialMapa == EstadoComercialCliente.EN_RIESGO ||
                            estadoComercialMapa == EstadoComercialCliente.NUEVO ||
                            estadoComercialMapa == EstadoComercialCliente.YA_COMPRO ||
                            estadoComercialMapa == EstadoComercialCliente.ATENCION)
                    ) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = inteligencia.diagnosticoEstado,
                            color = coloresEstadoComercialUi(estadoComercialMapa, isDark).accent,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (onClose != null) {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.size(30.dp).align(Alignment.Top)
                    ) {
                        Icon(Icons.Default.Close, "Cerrar", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
            }

            // 2️⃣ Tira unificada de hasta 8 últimas visitas (1 fila 1-5, 2 filas 4+4 para 6-8)
            if (slotsVisitas.isNotEmpty()) {
                TiraVisitasUnificadaUi(slots = slotsVisitas, isDark = isDark)
            }

            // 3️⃣ Barra de acciones directas en 1 toque: Llegar · Llamar · Historial · Vender
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        abrirGoogleMapsNavegacion(context, cliente.ubicacionLat, cliente.ubicacionLng, cliente.nombreNegocio)
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    color = DelisaBlue.copy(alpha = if (isDark) 0.24f else 0.12f),
                    border = BorderStroke(1.dp, DelisaBlue.copy(alpha = 0.30f))
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Default.Directions, null, tint = if (isDark) Color(0xFF93C5FD) else DelisaBlueDark, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Llegar", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = if (isDark) Color(0xFF93C5FD) else DelisaBlueDark, maxLines = 1)
                    }
                }

                if (tieneTel) {
                    Surface(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            abrirLlamadaCliente(context, telLimpio)
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = DelisaGreen.copy(alpha = if (isDark) 0.22f else 0.12f),
                        border = BorderStroke(1.dp, DelisaGreen.copy(alpha = 0.30f))
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Call, "Llamar", tint = if (isDark) Color(0xFF86EFAC) else DelisaGreenDark, modifier = Modifier.size(16.dp))
                        }
                    }
                }

                Surface(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        navController.navigate("historial_cliente/${cliente.id}")
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isDark) 0.7f else 0.75f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.20f))
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.History, "Historial", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(16.dp))
                    }
                }

                Surface(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        navController.navigate("pantalla_ventas/${cliente.id}?origen=Mapa&isAdminOverride=${isAdminOverride ?: false}")
                    },
                    modifier = Modifier.weight(1.25f),
                    shape = RoundedCornerShape(12.dp),
                    color = DelisaRed
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Default.ShoppingCart, null, tint = Color.White, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (yaVisitadoHoy) "Otra venta" else "Vender",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Black,
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun VendedorInfoCard(vendedor: VendedorUbicacion) {
    val isDark = LocalIsDarkTheme.current
    val moving = vendedor.speed > 0.5
    val statusBg by animateColorAsState(
        targetValue = (if (moving) DelisaGreen else WarningOrange).copy(alpha = 0.15f),
        animationSpec = tween(300),
        label = "vendedorStatusBg"
    )
    val statusColor by animateColorAsState(
        targetValue = if (moving) DelisaGreenDark else WarningOrange,
        animationSpec = tween(300),
        label = "vendedorStatusColor"
    )

    Card(
        modifier = Modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(24.dp)),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = if (isDark) BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)) else null
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(vendedor.ruta, fontWeight = FontWeight.Black, fontSize = 20.sp, color = MaterialTheme.colorScheme.onSurface)
                Surface(shape = RoundedCornerShape(10.dp), color = statusBg) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (moving) {
                            LivePulseDot(color = DelisaGreenDark)
                            Spacer(Modifier.width(5.dp))
                        }
                        Text(text = if (moving) "EN MOVIMIENTO" else "UNIDAD DETENIDA", color = statusColor, fontSize = 10.sp, fontWeight = FontWeight.Black)
                    }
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
fun MapTypeOption(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.06f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "mapTypeScale"
    )
    val bgColor by animateColorAsState(
        targetValue = if (selected) DelisaRed.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        animationSpec = tween(220),
        label = "mapTypeBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(220),
        label = "mapTypeTint"
    )

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            onClick = onClick,
            modifier = Modifier
                .size(64.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale },
            shape = RoundedCornerShape(16.dp),
            color = bgColor,
            border = if (selected) BorderStroke(2.dp, DelisaRed) else null
        ) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, null, tint = contentColor, modifier = Modifier.size(28.dp)) }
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

private object MapMarkerBitmapCache {
    private val cache = android.util.LruCache<String, BitmapDescriptor>(280)
    fun getOrPut(key: String, create: () -> BitmapDescriptor): BitmapDescriptor {
        return cache.get(key) ?: create().also { cache.put(key, it) }
    }
}

private fun recortarNombrePin(name: String, maxLen: Int): String {
    val limpio = name.trim().replace(Regex("\\s+"), " ")
    return if (limpio.length > maxLen) limpio.take(maxLen - 1).trimEnd() + "…" else limpio
}

/**
 * 🚀 Genera un marcador de visitado: oscuro/verde para ventas reales, naranja para visitas en $0 (sin venta).
 */
fun createVisitedMarkerBitmap(
    context: Context,
    name: String,
    amount: String,
    isSelected: Boolean,
    esSinVenta: Boolean = false
): BitmapDescriptor {
    val cleanName = recortarNombrePin(name, if (isSelected) 22 else 13)
    val cacheKey = "vis|$cleanName|$amount|$isSelected|$esSinVenta"
    return MapMarkerBitmapCache.getOrPut(cacheKey) {
        val markerWidth = if (isSelected) 130 else 100
        val markerHeight = if (isSelected) 208 else 160

        val namePaint = Paint().apply {
            color = if (esSinVenta) android.graphics.Color.WHITE else android.graphics.Color.YELLOW
            textSize = 24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }

        val amountPaint = Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }

        val nameWidth = namePaint.measureText("$cleanName: ")
        val amountWidth = amountPaint.measureText(amount)
        val totalTextWidth = nameWidth + amountWidth
        val labelWidth = totalTextWidth + 40f

        val bmpWidth = labelWidth.coerceAtLeast(markerWidth + 60f).toInt()
        val bmpHeight = markerHeight + 70
        val bitmap = Bitmap.createBitmap(bmpWidth, bmpHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val centerX = bmpWidth / 2f

        val bgRect = RectF(centerX - labelWidth / 2f, 0f, centerX + labelWidth / 2f, 50f)
        val bgPaint = Paint().apply {
            color = if (esSinVenta) android.graphics.Color.rgb(234, 88, 12) else android.graphics.Color.BLACK
            alpha = if (esSinVenta) 235 else 210
            isAntiAlias = true
        }
        canvas.drawRoundRect(bgRect, 12f, 12f, bgPaint)

        val startX = centerX - totalTextWidth / 2f
        canvas.drawText("$cleanName: ", startX, 35f, namePaint)
        canvas.drawText(amount, startX + nameWidth, 35f, amountPaint)

        val drawableRes = if (esSinVenta) R.drawable.marcadornaranja else R.drawable.marcadornegro
        val vectorDrawable = ContextCompat.getDrawable(context, drawableRes)
        vectorDrawable?.let {
            it.setBounds(
                (centerX - markerWidth / 2f).toInt(),
                60,
                (centerX + markerWidth / 2f).toInt(),
                bmpHeight
            )
            it.draw(canvas)
        }

        BitmapDescriptorFactory.fromBitmap(bitmap)
    }
}

/**
 * 🧭 Genera marcador de hoja de ruta con badge numerado (#1, #2, #3...) y opcionalmente
 * píldora con el nombre de la tienda al acercar el zoom o al seleccionarlo.
 */
fun createRouteOrderMarkerBitmap(
    context: Context,
    orden: Int,
    isSelected: Boolean,
    name: String? = null,
    mapaEsOscuro: Boolean = false,
    esUrgente: Boolean = false
): BitmapDescriptor {
    val cleanName = name?.let { recortarNombrePin(it, if (isSelected) 24 else 14) }?.takeIf { it.isNotBlank() }
    val displayName = if (cleanName != null && esUrgente && !isSelected) "‼ $cleanName" else cleanName
    val cacheKey = "route|$orden|${displayName ?: ""}|$isSelected|$mapaEsOscuro|$esUrgente"
    return MapMarkerBitmapCache.getOrPut(cacheKey) {
        val markerWidth = if (isSelected) 130 else 104
        val markerHeight = if (isSelected) 208 else 166
        val drawableRes = when {
            isSelected -> R.drawable.marcadornegro
            esUrgente -> R.drawable.marcadorrojo
            else -> R.drawable.marcadornaranja
        }

        if (displayName != null) {
            val pillHeight = if (isSelected) 54f else 48f
            val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = when {
                    isSelected || mapaEsOscuro -> android.graphics.Color.WHITE
                    esUrgente -> android.graphics.Color.rgb(183, 28, 28)
                    else -> android.graphics.Color.rgb(20, 24, 31)
                }
                textSize = if (isSelected) 25f else 22.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val numStr = if (orden > 0) "#$orden" else ""
            val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                textSize = if (isSelected) 21f else 19f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val numBadgeWidth = if (numStr.isNotEmpty()) (numPaint.measureText(numStr) + 18f) else 0f
            val gapAfterNum = if (numStr.isNotEmpty()) 10f else 0f
            val nameWidth = namePaint.measureText(displayName)
            val contentWidth = numBadgeWidth + gapAfterNum + nameWidth
            val pillWidth = contentWidth + 28f

            val bmpWidth = pillWidth.coerceAtLeast(markerWidth + 28f).toInt()
            val gapPillPin = 8
            val bmpHeight = pillHeight.toInt() + gapPillPin + markerHeight
            val bitmap = Bitmap.createBitmap(bmpWidth, bmpHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val centerX = bmpWidth / 2f

            val pillLeft = centerX - pillWidth / 2f
            val pillRect = RectF(pillLeft + 2f, 2f, pillLeft + pillWidth - 2f, pillHeight - 2f)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = when {
                    isSelected -> android.graphics.Color.rgb(17, 24, 39)
                    mapaEsOscuro -> android.graphics.Color.rgb(28, 34, 42)
                    esUrgente -> android.graphics.Color.rgb(255, 245, 245)
                    else -> android.graphics.Color.WHITE
                }
                alpha = 244
                style = Paint.Style.FILL
            }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = when {
                    isSelected -> android.graphics.Color.rgb(211, 47, 47)
                    esUrgente -> android.graphics.Color.rgb(183, 28, 28)
                    else -> android.graphics.Color.rgb(234, 88, 12)
                }
                style = Paint.Style.STROKE
                strokeWidth = if (isSelected || esUrgente) 4f else 3f
            }
            canvas.drawRoundRect(pillRect, 14f, 14f, bgPaint)
            canvas.drawRoundRect(pillRect, 14f, 14f, borderPaint)

            var cursorX = pillLeft + 14f
            val pillMidY = pillHeight / 2f
            if (numStr.isNotEmpty()) {
                val badgeH = pillHeight - 16f
                val badgeRect = RectF(cursorX, pillMidY - badgeH / 2f, cursorX + numBadgeWidth, pillMidY + badgeH / 2f)
                val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = when {
                        isSelected -> android.graphics.Color.rgb(211, 47, 47)
                        esUrgente -> android.graphics.Color.rgb(183, 28, 28)
                        else -> android.graphics.Color.rgb(234, 88, 12)
                    }
                }
                canvas.drawRoundRect(badgeRect, 8f, 8f, badgeBg)
                val nBounds = Rect()
                numPaint.getTextBounds(numStr, 0, numStr.length, nBounds)
                canvas.drawText(
                    numStr,
                    badgeRect.centerX() - numPaint.measureText(numStr) / 2f,
                    pillMidY + nBounds.height() / 2f - 1f,
                    numPaint
                )
                cursorX += numBadgeWidth + gapAfterNum
            }

            val tBounds = Rect()
            namePaint.getTextBounds(displayName, 0, displayName.length, tBounds)
            canvas.drawText(displayName, cursorX, pillMidY + tBounds.height() / 2f - 1f, namePaint)

            val pinTop = pillHeight.toInt() + gapPillPin
            ContextCompat.getDrawable(context, drawableRes)?.let {
                it.setBounds(
                    (centerX - markerWidth / 2f).toInt(),
                    pinTop,
                    (centerX + markerWidth / 2f).toInt(),
                    pinTop + markerHeight
                )
                it.draw(canvas)
            }
            BitmapDescriptorFactory.fromBitmap(bitmap)
        } else {
            val badgeRadius = if (isSelected) 28f else 23f
            val bmpWidth = (markerWidth + 24).coerceAtLeast(136)
            val bmpHeight = markerHeight + (badgeRadius * 1.4f).toInt()
            val bitmap = Bitmap.createBitmap(bmpWidth, bmpHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val centerX = bmpWidth / 2f

            val pinTop = (badgeRadius * 1.3f).toInt()
            ContextCompat.getDrawable(context, drawableRes)?.let {
                it.setBounds(
                    (centerX - markerWidth / 2f).toInt(),
                    pinTop,
                    (centerX + markerWidth / 2f).toInt(),
                    pinTop + markerHeight
                )
                it.draw(canvas)
            }

            val badgeCy = badgeRadius + 2f
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = when {
                    isSelected -> android.graphics.Color.rgb(211, 47, 47)
                    esUrgente -> android.graphics.Color.rgb(183, 28, 28)
                    else -> android.graphics.Color.WHITE
                }
                style = Paint.Style.FILL
            }
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (isSelected || esUrgente) android.graphics.Color.WHITE else android.graphics.Color.rgb(211, 47, 47)
                style = Paint.Style.STROKE
                strokeWidth = 4.5f
            }
            canvas.drawCircle(centerX, badgeCy, badgeRadius, fillPaint)
            canvas.drawCircle(centerX, badgeCy, badgeRadius, strokePaint)

            val numText = orden.toString()
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (isSelected || esUrgente) android.graphics.Color.WHITE else android.graphics.Color.rgb(183, 28, 28)
                textSize = if (orden >= 100) 20f else if (isSelected) 28f else 24f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val bounds = Rect()
            textPaint.getTextBounds(numText, 0, numText.length, bounds)
            canvas.drawText(numText, centerX, badgeCy + bounds.height() / 2f - 1f, textPaint)

            BitmapDescriptorFactory.fromBitmap(bitmap)
        }
    }
}

/**
 * 🏷️ Genera marcador de cobertura general con etiqueta minimalista estilo Google Maps (texto con halo)
 * o píldora destacada cuando está seleccionado.
 */
fun createCoverageLabelMarkerBitmap(
    context: Context,
    valor: String,
    name: String,
    isSelected: Boolean,
    mapaEsOscuro: Boolean
): BitmapDescriptor {
    val valorNorm = valor.lowercase().trim()
    val cleanName = recortarNombrePin(name, if (isSelected) 24 else 14)
    val cacheKey = "cov|$valorNorm|$cleanName|$isSelected|$mapaEsOscuro"
    return MapMarkerBitmapCache.getOrPut(cacheKey) {
        val markerWidth = if (isSelected) 130 else 100
        val markerHeight = if (isSelected) 208 else 160
        val (drawableRes, accentColor) = when (valorNorm) {
            "alto" -> R.drawable.marcadorverde to android.graphics.Color.rgb(46, 125, 50)
            "medio" -> R.drawable.marcadoramarillo to android.graphics.Color.rgb(239, 108, 0)
            "bajo" -> R.drawable.marcadorrojo to android.graphics.Color.rgb(211, 47, 47)
            else -> R.drawable.marcadorrojo to android.graphics.Color.rgb(211, 47, 47)
        }

        if (isSelected) {
            val pillHeight = 52f
            val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                textSize = 25f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val dotRadius = 7.5f
            val pillWidth = (dotRadius * 2f) + 12f + namePaint.measureText(cleanName) + 30f
            val bmpWidth = pillWidth.coerceAtLeast(markerWidth + 28f).toInt()
            val gap = 8
            val bmpHeight = pillHeight.toInt() + gap + markerHeight
            val bitmap = Bitmap.createBitmap(bmpWidth, bmpHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val centerX = bmpWidth / 2f

            val pillLeft = centerX - pillWidth / 2f
            val pillRect = RectF(pillLeft + 2f, 2f, pillLeft + pillWidth - 2f, pillHeight - 2f)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.rgb(17, 24, 39)
                alpha = 245
            }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentColor
                style = Paint.Style.STROKE
                strokeWidth = 3.5f
            }
            canvas.drawRoundRect(pillRect, 14f, 14f, bgPaint)
            canvas.drawRoundRect(pillRect, 14f, 14f, borderPaint)

            val pillMidY = pillHeight / 2f
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
            val dotCx = pillLeft + 16f + dotRadius
            canvas.drawCircle(dotCx, pillMidY, dotRadius, dotPaint)

            val tBounds = Rect()
            namePaint.getTextBounds(cleanName, 0, cleanName.length, tBounds)
            canvas.drawText(cleanName, dotCx + dotRadius + 10f, pillMidY + tBounds.height() / 2f - 1f, namePaint)

            val pinTop = pillHeight.toInt() + gap
            ContextCompat.getDrawable(context, drawableRes)?.let {
                it.setBounds(
                    (centerX - markerWidth / 2f).toInt(),
                    pinTop,
                    (centerX + markerWidth / 2f).toInt(),
                    pinTop + markerHeight
                )
                it.draw(canvas)
            }
            BitmapDescriptorFactory.fromBitmap(bitmap)
        } else {
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (mapaEsOscuro) android.graphics.Color.rgb(15, 20, 26) else android.graphics.Color.WHITE
                textSize = 24f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                style = Paint.Style.STROKE
                strokeWidth = 7.5f
                strokeJoin = Paint.Join.ROUND
                textAlign = Paint.Align.CENTER
            }
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (mapaEsOscuro) android.graphics.Color.WHITE else android.graphics.Color.rgb(24, 28, 36)
                textSize = 24f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                style = Paint.Style.FILL
                textAlign = Paint.Align.CENTER
            }
            val textWidth = fillPaint.measureText(cleanName) + 24f
            val labelAreaHeight = 42
            val bmpWidth = textWidth.coerceAtLeast(markerWidth + 20f).toInt()
            val bmpHeight = labelAreaHeight + markerHeight
            val bitmap = Bitmap.createBitmap(bmpWidth, bmpHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val centerX = bmpWidth / 2f

            val textBaseline = 30f
            canvas.drawText(cleanName, centerX, textBaseline, haloPaint)
            canvas.drawText(cleanName, centerX, textBaseline, fillPaint)

            ContextCompat.getDrawable(context, drawableRes)?.let {
                it.setBounds(
                    (centerX - markerWidth / 2f).toInt(),
                    labelAreaHeight,
                    (centerX + markerWidth / 2f).toInt(),
                    labelAreaHeight + markerHeight
                )
                it.draw(canvas)
            }
            BitmapDescriptorFactory.fromBitmap(bitmap)
        }
    }
}

private fun calcularDistanciaMetrosMapa(miUbi: Location?, lat: Double, lng: Double): Float {
    if (miUbi == null || (lat == 0.0 && lng == 0.0)) return -1f
    val res = FloatArray(1)
    Location.distanceBetween(miUbi.latitude, miUbi.longitude, lat, lng, res)
    return res[0]
}

private fun formatearDistanciaMapa(metros: Float): String {
    if (metros < 0f) return ""
    return if (metros < 1000f) "${metros.toInt()} m" else String.format(Locale.US, "%.1f km", metros / 1000f)
}

private fun abrirGoogleMapsNavegacion(context: Context, lat: Double, lng: Double, nombre: String) {
    if (lat == 0.0 && lng == 0.0) {
        Toast.makeText(context, "Este cliente no tiene ubicación GPS registrada", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val navIntent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$lat,$lng")).apply {
            setPackage("com.google.android.apps.maps")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(navIntent)
    } catch (_: Exception) {
        try {
            val geoIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lng?q=$lat,$lng(${Uri.encode(nombre)})")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(geoIntent)
        } catch (_: Exception) {
            try {
                val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$lat,$lng")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(webIntent)
            } catch (_: Exception) {
                Toast.makeText(context, "No se encontró una app de mapas para navegar", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

private fun abrirLlamadaCliente(context: Context, telefono: String) {
    val limpio = telefono.filter { it.isDigit() || it == '+' }
    if (limpio.isBlank()) {
        Toast.makeText(context, "Número de teléfono no disponible", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$limpio")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, "No se pudo abrir el marcador telefónico", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun BottomSheetListaRuta(
    itinerario: Itinerario?,
    unidadMonitoreo: UnidadMapaAdmin? = null,
    clientesRuta: List<Cliente>,
    visitadosHoy: Map<String, Double>,
    motivosSinVenta: Map<String, String>,
    ticketsHoy: Map<String, String>,
    inteligenciaMapa: Map<String, MapaClienteInteligencia>,
    vendidoHoyTotal: Double,
    metaRuta: Double,
    miUbicacion: Location?,
    esAdmin: Boolean,
    onSeleccionarCliente: (Cliente) -> Unit,
    onVenderCliente: (Cliente) -> Unit,
    onVerTicket: (String) -> Unit,
    onBuscarEnTodasLasRutas: (String) -> Unit,
    onOcultarHojaRuta: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val context = LocalContext.current
    val fmtMoneda = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-MX")) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var tabSel by remember { mutableIntStateOf(0) } // 0: Faltan, 1: Visitados, 2: Todos
    var ordenSel by remember { mutableIntStateOf(0) } // 0: Orden de ruta, 1: Más cercanos, 2: Mayor meta
    var query by remember { mutableStateOf("") }

    val faltanCount = remember(clientesRuta, visitadosHoy) { clientesRuta.count { !visitadosHoy.containsKey(it.id) } }
    val visitadosCount = clientesRuta.size - faltanCount
    val progresoMeta = if (metaRuta > 0.0) (vendidoHoyTotal / metaRuta).toFloat().coerceIn(0f, 1f) else 0f
    val progresoAnim by animateFloatAsState(
        targetValue = progresoMeta,
        animationSpec = tween(durationMillis = 550),
        label = "progresoSheetMeta"
    )
    val metaRestante = (metaRuta - vendidoHoyTotal).coerceAtLeast(0.0)

    val filtrados = remember(clientesRuta, visitadosHoy, inteligenciaMapa, tabSel, ordenSel, query, miUbicacion) {
        val base = when (tabSel) {
            0 -> clientesRuta.filter { !visitadosHoy.containsKey(it.id) }
            1 -> clientesRuta.filter { visitadosHoy.containsKey(it.id) }
            else -> clientesRuta
        }
        val q = query.trim()
        val buscados = if (q.isEmpty()) base
        else base.filter {
            it.nombreNegocio.contains(q, ignoreCase = true) ||
                (it.nombreDueno?.contains(q, ignoreCase = true) == true)
        }
        when (ordenSel) {
            1 -> buscados.sortedWith(
                compareBy<Cliente> {
                    val d = calcularDistanciaMetrosMapa(miUbicacion, it.ubicacionLat, it.ubicacionLng)
                    if (d < 0f) Float.MAX_VALUE else d
                }.thenBy { if (it.ordenVisita > 0) it.ordenVisita else Int.MAX_VALUE }
            )
            2 -> buscados.sortedWith(
                compareByDescending<Cliente> {
                    val intel = inteligenciaMapa[it.id]
                    val meta = intel?.metaObjetivo?.takeIf { m -> m > 0.0 } ?: it.metaInteligente
                    if (meta > 0.0) meta else (intel?.promedioCompra ?: it.promedioCompra)
                }.thenBy { if (it.ordenVisita > 0) it.ordenVisita else Int.MAX_VALUE }
            )
            else -> buscados.sortedBy { if (it.ordenVisita > 0) it.ordenVisita else Int.MAX_VALUE }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = if (isDark) MaterialTheme.colorScheme.surface else Color.White,
        dragHandle = { BottomSheetDefaults.DragHandle(color = DelisaRed.copy(0.4f)) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1️⃣ Cabecera + resumen financiero del día
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isDark) 0.45f else 0.38f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = (unidadMonitoreo?.etiquetaCorta()
                                        ?: itinerario?.rutaId?.replace(" Delisa", "")
                                        ?: "HOJA DE RUTA").uppercase(),
                                    fontWeight = FontWeight.Black,
                                    fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (unidadMonitoreo?.esEspejo == true) {
                                    Surface(
                                        shape = RoundedCornerShape(5.dp),
                                        color = Color(0xFF9333EA).copy(alpha = if (isDark) 0.28f else 0.14f)
                                    ) {
                                        Text(
                                            text = "ESPEJO",
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp),
                                            fontSize = 8.5.sp,
                                            fontWeight = FontWeight.Black,
                                            color = if (isDark) Color(0xFFD8B4FE) else Color(0xFF7E22CE)
                                        )
                                    }
                                }
                                if (itinerario != null && itinerario.diaSemana.isNotBlank()) {
                                    val cicloTag = when (itinerario.frecuencia) {
                                        "Par", "A" -> " · S.A"
                                        "Non", "B" -> " · S.B"
                                        else -> ""
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = DelisaRed.copy(alpha = 0.13f)
                                    ) {
                                        Text(
                                            text = "${itinerario.diaSemana.uppercase()}$cicloTag",
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp),
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Black,
                                            color = DelisaRed
                                        )
                                    }
                                }
                            }
                            if (unidadMonitoreo != null && unidadMonitoreo.vendedorNombre.isNotBlank()) {
                                Text(
                                    text = unidadMonitoreo.vendedorNombre,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "$visitadosCount de ${clientesRuta.size} clientes atendidos · $faltanCount pendientes",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (esAdmin) {
                            TextButton(
                                onClick = onOcultarHojaRuta,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text("Ocultar", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    if (metaRuta > 0.0 || vendidoHoyTotal > 0.0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = fmtMoneda.format(vendidoHoyTotal),
                                    fontWeight = FontWeight.Black,
                                    fontSize = 15.sp,
                                    color = if (isDark) Color(0xFF86EFAC) else DelisaGreenDark
                                )
                                if (metaRuta > 0.0) {
                                    Text(
                                        text = "/ Meta ${fmtMoneda.format(metaRuta)}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (metaRuta > 0.0) {
                                Text(
                                    text = if (metaRestante <= 0.0) "¡Meta lograda!" else "Falta ${fmtMoneda.format(metaRestante)}",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (metaRestante <= 0.0) (if (isDark) Color(0xFF86EFAC) else DelisaGreenDark) else WarningOrange
                                )
                            }
                        }
                        if (metaRuta > 0.0) {
                            LinearProgressIndicator(
                                progress = { progresoAnim },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = if (progresoMeta >= 1f) DelisaGreen else DelisaRed,
                                trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f)
                            )
                        }
                    }
                }
            }

            // 2️⃣ Buscador compacto
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Buscar tienda o dueño en esta ruta...", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = DelisaRed, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, null, modifier = Modifier.size(16.dp))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )

            // 3️⃣ Pestañas de estado
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    0 to "Faltan ($faltanCount)",
                    1 to "Visitados ($visitadosCount)",
                    2 to "Todos (${clientesRuta.size})"
                ).forEach { (idx, label) ->
                    val sel = tabSel == idx
                    Surface(
                        onClick = { tabSel = idx },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        color = if (sel) DelisaRed else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (sel) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // 4️⃣ Ordenamiento rápido (Ruta / Cercanos / Mayor meta)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Orden:",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                listOf(
                    Triple(0, "Ruta #", Icons.AutoMirrored.Filled.FormatListBulleted),
                    Triple(1, "Cercanos", Icons.Default.NearMe),
                    Triple(2, "Mayor meta", Icons.AutoMirrored.Filled.TrendingUp)
                ).forEach { (idx, label, icon) ->
                    val sel = ordenSel == idx
                    Surface(
                        onClick = { ordenSel = idx },
                        shape = RoundedCornerShape(9.dp),
                        color = if (sel) DelisaRed.copy(alpha = if (isDark) 0.24f else 0.12f) else Color.Transparent,
                        border = BorderStroke(
                            1.dp,
                            if (sel) DelisaRed.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = if (sel) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = label,
                                fontSize = 10.5.sp,
                                fontWeight = if (sel) FontWeight.ExtraBold else FontWeight.SemiBold,
                                color = if (sel) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // 5️⃣ Lista o Estado vacío inteligente
            if (filtrados.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        when {
                            query.isNotBlank() -> {
                                Icon(
                                    imageVector = Icons.Default.SearchOff,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                    modifier = Modifier.size(44.dp)
                                )
                                Text(
                                    text = "No encontramos \"${query.trim()}\" en esta ruta",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.5.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center
                                )
                                Button(
                                    onClick = { onBuscarEnTodasLasRutas(query.trim()) },
                                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Default.Search, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Buscar en todas las rutas", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                            tabSel == 0 && clientesRuta.isNotEmpty() -> {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = DelisaGreen,
                                    modifier = Modifier.size(48.dp)
                                )
                                Text(
                                    text = "¡Itinerario completado!",
                                    fontWeight = FontWeight.Black,
                                    fontSize = 16.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Todos los clientes de esta ruta ya fueron visitados hoy.",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                            else -> {
                                Icon(
                                    imageVector = Icons.Default.Storefront,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                    modifier = Modifier.size(42.dp)
                                )
                                Text(
                                    text = if (tabSel == 1) "Aún no hay visitas registradas hoy" else "Sin clientes en esta lista",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 26.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    items(filtrados, key = { it.id }) { cli ->
                        TarjetaClienteSheetMapa(
                            cli = cli,
                            ordenVisita = cli.ordenVisita,
                            mostrarBadgeEnRuta = false,
                            montoHoy = visitadosHoy[cli.id],
                            motivoSinVenta = motivosSinVenta[cli.id],
                            ticketIdHoy = ticketsHoy[cli.id],
                            inteligencia = inteligenciaMapa[cli.id],
                            miUbicacion = miUbicacion,
                            fmtMoneda = fmtMoneda,
                            isDark = isDark,
                            onSeleccionarCliente = { onSeleccionarCliente(cli) },
                            onVenderCliente = { onVenderCliente(cli) },
                            onVerTicket = onVerTicket
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TarjetaClienteSheetMapa(
    cli: Cliente,
    ordenVisita: Int,
    mostrarBadgeEnRuta: Boolean,
    montoHoy: Double?,
    motivoSinVenta: String?,
    ticketIdHoy: String?,
    inteligencia: MapaClienteInteligencia?,
    miUbicacion: Location?,
    fmtMoneda: NumberFormat,
    isDark: Boolean,
    onSeleccionarCliente: () -> Unit,
    onVenderCliente: () -> Unit,
    onVerTicket: (String) -> Unit
) {
    val context = LocalContext.current
    val yaVisitado = montoHoy != null
    val sinVenta = montoHoy != null && montoHoy <= 0.0
    val metaCli = inteligencia?.metaObjetivo?.takeIf { it > 0.0 } ?: cli.metaInteligente
    val probCli = inteligencia?.probabilidadPct ?: cli.probabilidadPct
    val promCli = inteligencia?.promedioCompra?.takeIf { it > 0.0 } ?: cli.promedioCompra
    val slotsVisitas = inteligencia?.ultimasVisitas?.takeIf { it.isNotEmpty() } ?: cli.ultimasVisitas
    val dist = calcularDistanciaMetrosMapa(miUbicacion, cli.ubicacionLat, cli.ubicacionLng)
    val distStr = if (dist >= 0f) formatearDistanciaMapa(dist) else ""
    val telLimpio = cli.telefono?.trim().orEmpty()
    val tieneTel = telLimpio.any { it.isDigit() }
    val estadoComercialSheet = if (!yaVisitado) inteligencia?.estadoComercial else null
    val valorColor = when {
        sinVenta -> WarningOrange
        yaVisitado -> DelisaGreen
        estadoComercialSheet != null -> coloresEstadoComercialUi(estadoComercialSheet, isDark).accent
        else -> MaterialTheme.colorScheme.outline
    }
    val bordeCard = when {
        sinVenta -> WarningOrange.copy(alpha = 0.4f)
        yaVisitado -> DelisaGreen.copy(alpha = 0.36f)
        else -> valorColor.copy(alpha = 0.28f)
    }

    Surface(
        onClick = onSeleccionarCliente,
        shape = RoundedCornerShape(16.dp),
        color = if (isDark) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f) else Color(0xFFFAFAFC),
        border = BorderStroke(1.dp, bordeCard)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 11.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(valorColor.copy(alpha = if (isDark) 0.22f else 0.12f))
                            .border(2.dp, valorColor, RoundedCornerShape(14.dp))
                            .padding(2.dp)
                    ) {
                        AsyncImage(
                            model = cli.fotoUrl,
                            contentDescription = null,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(11.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentScale = ContentScale.Crop
                        )
                    }
                    if (ordenVisita > 0) {
                        Surface(
                            modifier = Modifier.align(Alignment.TopStart),
                            shape = RoundedCornerShape(6.dp),
                            color = when {
                                sinVenta -> WarningOrange
                                yaVisitado -> DelisaGreenDark
                                else -> DelisaRed
                            },
                            shadowElevation = 2.dp
                        ) {
                            Text(
                                text = "#$ordenVisita",
                                modifier = Modifier.padding(horizontal = 4.5.dp, vertical = 1.dp),
                                color = Color.White,
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                    if (yaVisitado) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .size(16.dp),
                            shape = CircleShape,
                            color = if (sinVenta) WarningOrange else DelisaGreen,
                            border = BorderStroke(1.5.dp, if (isDark) MaterialTheme.colorScheme.surface else Color.White)
                        ) {
                            Icon(
                                imageVector = if (sinVenta) Icons.Default.Info else Icons.Default.Check,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.padding(2.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.width(10.dp))

                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = cli.nombreNegocio,
                            fontWeight = FontWeight.Black,
                            fontSize = 13.5.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (mostrarBadgeEnRuta) {
                            Spacer(Modifier.width(5.dp))
                            Surface(
                                shape = RoundedCornerShape(5.dp),
                                color = WarningOrange.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "EN RUTA",
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Black,
                                    color = WarningOrange
                                )
                            }
                        }
                        if (distStr.isNotEmpty()) {
                            Spacer(Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)
                            ) {
                                Text(
                                    text = distStr,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Text(
                        text = cli.nombreDueno?.takeIf { it.isNotBlank() } ?: "Propietario no registrado",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    val notaIntroHoja = limpiarNotaIntroGomitasPdf(inteligencia?.notaIntro)
                    val montoIntroHoja = inteligencia?.ticketSiCompraTotal ?: 0.0
                    val esIntroHoja = !yaVisitado && notaIntroHoja.isNotBlank()

                    if (esIntroHoja) {
                        val introPurple = if (isDark) Color(0xFFCE93D8) else Color(0xFF6A1B9A)
                        val introPurpleSolid = if (isDark) Color(0xFF9C27B0) else Color(0xFF7B1FA2)
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFF7B1FA2).copy(alpha = if (isDark) 0.22f else 0.10f),
                            border = BorderStroke(1.dp, Color(0xFF7B1FA2).copy(alpha = if (isDark) 0.45f else 0.28f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f, fill = false)) {
                                    Text(
                                        text = "INTRO GOMITAS",
                                        fontSize = 7.5.sp,
                                        fontWeight = FontWeight.Black,
                                        letterSpacing = 0.4.sp,
                                        color = introPurple
                                    )
                                    Text(
                                        text = notaIntroHoja,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (isDark) Color(0xFFF3E5F5) else Color(0xFF4A148C),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (montoIntroHoja > 0.0) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = introPurpleSolid
                                    ) {
                                        Text(
                                            text = formatearMontoCortoPdf(montoIntroHoja),
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Black,
                                            color = Color.White,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        when {
                            sinVenta -> Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = WarningOrange.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = if (!motivoSinVenta.isNullOrBlank()) "SIN VENTA · $motivoSinVenta" else "SIN VENTA · $0",
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = WarningOrange,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            yaVisitado -> Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = DelisaGreen.copy(alpha = if (isDark) 0.24f else 0.15f)
                            ) {
                                Text(
                                    text = "✓ Vendido ${fmtMoneda.format(montoHoy)}",
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Black,
                                    color = if (isDark) Color(0xFF86EFAC) else DelisaGreenDark
                                )
                            }
                            esIntroHoja -> if (metaCli > 0.0) {
                                Text(
                                    text = "Aporte a meta: ${formatearMontoCortoPdf(metaCli)}",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            metaCli > 0.0 -> Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = DelisaBlue.copy(alpha = if (isDark) 0.22f else 0.11f)
                            ) {
                                Text(
                                    text = "Meta ${fmtMoneda.format(metaCli)}" + (probCli?.let { " · $it%" } ?: ""),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (isDark) Color(0xFF93C5FD) else DelisaBlueDark
                                )
                            }
                            promCli > 0.0 -> Text(
                                text = "Prom. ${fmtMoneda.format(promCli)}",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (estadoComercialSheet != null && !inteligencia?.badgeEstado.isNullOrBlank()) {
                            EstadoClientePill(
                                estado = estadoComercialSheet,
                                texto = inteligencia.badgeEstado,
                                isDark = isDark,
                                compact = true
                            )
                        }
                    }

                    if (estadoComercialSheet != null && !inteligencia?.diagnosticoEstado.isNullOrBlank() &&
                        (estadoComercialSheet == EstadoComercialCliente.URGENTE ||
                            estadoComercialSheet == EstadoComercialCliente.EN_RIESGO ||
                            estadoComercialSheet == EstadoComercialCliente.NUEVO ||
                            estadoComercialSheet == EstadoComercialCliente.YA_COMPRO ||
                            estadoComercialSheet == EstadoComercialCliente.ATENCION)
                    ) {
                        Text(
                            text = inteligencia.diagnosticoEstado,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = coloresEstadoComercialUi(estadoComercialSheet, isDark).accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (slotsVisitas.isNotEmpty()) {
                TiraVisitasUnificadaUi(slots = slotsVisitas, isDark = isDark)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onSeleccionarCliente,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isDark) 0.65f else 0.7f)
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.LocationOn, null, tint = DelisaRed, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("Mapa", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                    }
                }

                Surface(
                    onClick = { abrirGoogleMapsNavegacion(context, cli.ubicacionLat, cli.ubicacionLng, cli.nombreNegocio) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    color = DelisaBlue.copy(alpha = if (isDark) 0.24f else 0.12f)
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Directions, null, tint = if (isDark) Color(0xFF93C5FD) else DelisaBlueDark, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("Llegar", fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold, color = if (isDark) Color(0xFF93C5FD) else DelisaBlueDark, maxLines = 1)
                    }
                }

                if (yaVisitado && !ticketIdHoy.isNullOrBlank()) {
                    Surface(
                        onClick = { onVerTicket(ticketIdHoy) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        color = DelisaGreen.copy(alpha = if (isDark) 0.24f else 0.14f)
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ReceiptLong, null, tint = if (isDark) Color(0xFF86EFAC) else DelisaGreenDark, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("Ticket", fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold, color = if (isDark) Color(0xFF86EFAC) else DelisaGreenDark, maxLines = 1)
                        }
                    }
                } else if (tieneTel) {
                    Surface(
                        onClick = { abrirLlamadaCliente(context, telLimpio) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        color = DelisaGreen.copy(alpha = if (isDark) 0.22f else 0.12f)
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Call, null, tint = if (isDark) Color(0xFF86EFAC) else DelisaGreenDark, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("Llamar", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = if (isDark) Color(0xFF86EFAC) else DelisaGreenDark, maxLines = 1)
                        }
                    }
                }

                Surface(
                    onClick = onVenderCliente,
                    modifier = Modifier.weight(1.15f),
                    shape = RoundedCornerShape(10.dp),
                    color = DelisaRed
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.ShoppingCart, null, tint = Color.White, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = if (yaVisitado) "Otra" else "Vender",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Black,
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomSheetBuscadorMapa(
    clientes: List<Cliente>,
    ordenEnRuta: Map<String, Int>,
    visitadosHoy: Map<String, Double>,
    motivosSinVenta: Map<String, String>,
    ticketsHoy: Map<String, String>,
    inteligenciaMapa: Map<String, MapaClienteInteligencia>,
    miUbicacion: Location?,
    initialQuery: String = "",
    onSeleccionarCliente: (Cliente) -> Unit,
    onVenderCliente: (Cliente) -> Unit,
    onVerTicket: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val fmtMoneda = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-MX")) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var tabSel by remember { mutableIntStateOf(0) } // 0: Todos, 1: En ruta, 2: Visitados
    var ordenSel by remember { mutableIntStateOf(0) } // 0: Cercanos, 1: A-Z, 2: Mayor meta

    val enRutaCount = remember(clientes, ordenEnRuta) { clientes.count { ordenEnRuta.containsKey(it.id) } }
    val visitadosCount = remember(clientes, visitadosHoy) { clientes.count { visitadosHoy.containsKey(it.id) } }

    val resultados = remember(clientes, ordenEnRuta, visitadosHoy, inteligenciaMapa, query, tabSel, ordenSel, miUbicacion) {
        val base = when (tabSel) {
            1 -> clientes.filter { ordenEnRuta.containsKey(it.id) }
            2 -> clientes.filter { visitadosHoy.containsKey(it.id) }
            else -> clientes
        }
        val q = query.trim()
        val filtrados = if (q.isEmpty()) {
            base
        } else {
            base.filter {
                it.nombreNegocio.contains(q, ignoreCase = true) ||
                    (it.nombreDueno?.contains(q, ignoreCase = true) == true)
            }
        }
        val ordenados = when (ordenSel) {
            1 -> filtrados.sortedBy { it.nombreNegocio.lowercase() }
            2 -> filtrados.sortedWith(
                compareByDescending<Cliente> {
                    val intel = inteligenciaMapa[it.id]
                    val meta = intel?.metaObjetivo?.takeIf { m -> m > 0.0 } ?: it.metaInteligente
                    if (meta > 0.0) meta else (intel?.promedioCompra ?: it.promedioCompra)
                }.thenBy { it.nombreNegocio.lowercase() }
            )
            else -> if (miUbicacion != null) {
                filtrados.sortedBy {
                    val d = calcularDistanciaMetrosMapa(miUbicacion, it.ubicacionLat, it.ubicacionLng)
                    if (d < 0f) Float.MAX_VALUE else d
                }
            } else {
                filtrados.sortedBy { it.nombreNegocio.lowercase() }
            }
        }
        ordenados.take(60)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = if (isDark) MaterialTheme.colorScheme.surface else Color.White,
        dragHandle = { BottomSheetDefaults.DragHandle(color = DelisaRed.copy(0.4f)) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1️⃣ Cabecera unificada con BottomSheetListaRuta
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isDark) 0.45f else 0.38f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "BUSCAR CLIENTE EN EL MAPA",
                            fontWeight = FontWeight.Black,
                            fontSize = 14.5.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (query.isBlank() && ordenSel == 0 && miUbicacion != null)
                                "${clientes.size} tiendas activas · ordenadas por cercanía"
                            else
                                "${resultados.size} tiendas encontradas",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = DelisaRed.copy(alpha = 0.13f)
                    ) {
                        Text(
                            text = "${clientes.size}",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            color = DelisaRed
                        )
                    }
                }
            }

            // 2️⃣ Campo de búsqueda
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Nombre de tienda o dueño...", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = DelisaRed, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, null, modifier = Modifier.size(16.dp))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )

            // 3️⃣ Pestañas rápidas
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val tabs = buildList {
                    add(0 to "Todos (${clientes.size})")
                    if (enRutaCount > 0) add(1 to "En ruta ($enRutaCount)")
                    add(2 to "Visitados ($visitadosCount)")
                }
                tabs.forEach { (idx, label) ->
                    val sel = tabSel == idx
                    Surface(
                        onClick = { tabSel = idx },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        color = if (sel) DelisaRed else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (sel) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // 4️⃣ Ordenamiento rápido
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Orden:",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                listOf(
                    Triple(0, "Cercanos", Icons.Default.NearMe),
                    Triple(1, "A-Z", Icons.AutoMirrored.Filled.FormatListBulleted),
                    Triple(2, "Mayor meta", Icons.AutoMirrored.Filled.TrendingUp)
                ).forEach { (idx, label, icon) ->
                    val sel = ordenSel == idx
                    Surface(
                        onClick = { ordenSel = idx },
                        shape = RoundedCornerShape(9.dp),
                        color = if (sel) DelisaRed.copy(alpha = if (isDark) 0.24f else 0.12f) else Color.Transparent,
                        border = BorderStroke(
                            1.dp,
                            if (sel) DelisaRed.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = if (sel) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = label,
                                fontSize = 10.5.sp,
                                fontWeight = if (sel) FontWeight.ExtraBold else FontWeight.SemiBold,
                                color = if (sel) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // 5️⃣ Lista de tarjetas unificadas
            if (resultados.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SearchOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(42.dp)
                        )
                        Text(
                            text = if (query.isNotBlank()) "Sin coincidencias para \"${query.trim()}\"" else "Sin clientes en esta vista",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 26.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    items(resultados, key = { it.id }) { cli ->
                        val ordenCli = ordenEnRuta[cli.id] ?: 0
                        TarjetaClienteSheetMapa(
                            cli = cli,
                            ordenVisita = ordenCli,
                            mostrarBadgeEnRuta = ordenEnRuta.containsKey(cli.id),
                            montoHoy = visitadosHoy[cli.id],
                            motivoSinVenta = motivosSinVenta[cli.id],
                            ticketIdHoy = ticketsHoy[cli.id],
                            inteligencia = inteligenciaMapa[cli.id],
                            miUbicacion = miUbicacion,
                            fmtMoneda = fmtMoneda,
                            isDark = isDark,
                            onSeleccionarCliente = { onSeleccionarCliente(cli) },
                            onVenderCliente = { onVenderCliente(cli) },
                            onVerTicket = onVerTicket
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SimulatedMapBackground(
    uiState: MapaUiState,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // 1. Terreno base
            drawRect(color = if (isDark) Color(0xFF1E222A) else Color(0xFFE9ECEF))

            // 2. Parques / Áreas verdes
            val parkColor = if (isDark) Color(0xFF243427) else Color(0xFFD4EDDA)
            drawRoundRect(
                color = parkColor,
                topLeft = androidx.compose.ui.geometry.Offset(w * 0.08f, h * 0.18f),
                size = androidx.compose.ui.geometry.Size(w * 0.38f, h * 0.16f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(40f, 40f)
            )
            drawRoundRect(
                color = parkColor,
                topLeft = androidx.compose.ui.geometry.Offset(w * 0.52f, h * 0.52f),
                size = androidx.compose.ui.geometry.Size(w * 0.40f, h * 0.20f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(50f, 50f)
            )

            // 3. Río / Agua
            val waterColor = if (isDark) Color(0xFF1A2F45) else Color(0xFFC8E3F5)
            val riverPath = androidx.compose.ui.graphics.Path().apply {
                moveTo(0f, h * 0.72f)
                cubicTo(w * 0.3f, h * 0.68f, w * 0.6f, h * 0.82f, w, h * 0.76f)
                lineTo(w, h * 0.80f)
                cubicTo(w * 0.6f, h * 0.86f, w * 0.3f, h * 0.72f, 0f, h * 0.76f)
                close()
            }
            drawPath(path = riverPath, color = waterColor)

            // 4. Red de Calles
            val streetColor = if (isDark) Color(0xFF2D333F) else Color(0xFFFFFFFF)
            val avenueColor = if (isDark) Color(0xFF3E4856) else Color(0xFFFFE0B2)

            // Avenidas principales
            drawLine(color = avenueColor, start = androidx.compose.ui.geometry.Offset(0f, h * 0.45f), end = androidx.compose.ui.geometry.Offset(w, h * 0.48f), strokeWidth = 24f)
            drawLine(color = avenueColor, start = androidx.compose.ui.geometry.Offset(w * 0.5f, 0f), end = androidx.compose.ui.geometry.Offset(w * 0.48f, h), strokeWidth = 20f)

            // Calles secundarias
            val sW = 10f
            drawLine(color = streetColor, start = androidx.compose.ui.geometry.Offset(0f, h * 0.14f), end = androidx.compose.ui.geometry.Offset(w, h * 0.16f), strokeWidth = sW)
            drawLine(color = streetColor, start = androidx.compose.ui.geometry.Offset(0f, h * 0.30f), end = androidx.compose.ui.geometry.Offset(w, h * 0.32f), strokeWidth = sW)
            drawLine(color = streetColor, start = androidx.compose.ui.geometry.Offset(0f, h * 0.60f), end = androidx.compose.ui.geometry.Offset(w, h * 0.58f), strokeWidth = sW)

            drawLine(color = streetColor, start = androidx.compose.ui.geometry.Offset(w * 0.22f, 0f), end = androidx.compose.ui.geometry.Offset(w * 0.24f, h), strokeWidth = sW)
            drawLine(color = streetColor, start = androidx.compose.ui.geometry.Offset(w * 0.78f, 0f), end = androidx.compose.ui.geometry.Offset(w * 0.76f, h), strokeWidth = sW)
        }

        // 5. Marcadores simulados
        // Marcador Vendedor
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .offset(x = (-10).dp, y = (-20).dp),
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.size(48.dp).background(DelisaRed.copy(alpha = 0.2f), CircleShape))
            Box(Modifier.size(28.dp).background(DelisaRed, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.LocalShipping, null, tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }

        // Marcador Cliente Alto Valor (Verde - Lupita)
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .offset(x = (-90).dp, y = (-120).dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                color = DelisaGreen,
                shape = RoundedCornerShape(12.dp),
                shadowElevation = 4.dp
            ) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).background(Color.White, CircleShape))
                    Spacer(Modifier.width(4.dp))
                    Text("Lupita ($450)", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Marcador Cliente Medio Valor (Amarillo - El Sol)
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .offset(x = (80).dp, y = (-80).dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                color = WarningOrange,
                shape = RoundedCornerShape(12.dp),
                shadowElevation = 4.dp
            ) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).background(Color.White, CircleShape))
                    Spacer(Modifier.width(4.dp))
                    Text("El Sol", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Marcador Cliente Bajo Valor (Rojo - Don Juan)
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .offset(x = (-60).dp, y = (60).dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                color = DelisaRed,
                shape = RoundedCornerShape(12.dp),
                shadowElevation = 4.dp
            ) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).background(Color.White, CircleShape))
                    Spacer(Modifier.width(4.dp))
                    Text("Don Juan", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Preview(showBackground = true, showSystemUi = true, name = "Mapa - Vista Vendedor en Ruta")
@Composable
fun PantallaMapaPreview() {
    val navController = rememberNavController()
    val sampleClientes = listOf(
        Cliente(id = "1", nombreNegocio = "Abarrotes La Lupita", nombreDueno = "Lupita Gómez", telefono = "7711234567", ubicacionLat = 21.1412, ubicacionLng = -98.4190, valor = "Alto", fotoUrl = null),
        Cliente(id = "2", nombreNegocio = "Miscelánea El Sol", nombreDueno = "Pedro Ramírez", telefono = "7719876543", ubicacionLat = 21.1445, ubicacionLng = -98.4215, valor = "Medio", fotoUrl = null),
        Cliente(id = "3", nombreNegocio = "Tiendita Don Juan", nombreDueno = "Juan Hernández", telefono = "7715551234", ubicacionLat = 21.1390, ubicacionLng = -98.4150, valor = "Bajo", fotoUrl = null)
    )
    val sampleVendedor = listOf(
        VendedorUbicacion(ruta = "Ruta 1 Delisa", lat = 21.1420, lng = -98.4180, speed = 1.2, accuracy = 8f, battery = 85, status = "En ruta", timestamp = Timestamp.now())
    )
    val state = MapaUiState(
        vendedores = sampleVendedor,
        clientes = sampleClientes,
        markersVisible = true,
        miRuta = "Ruta 1 Delisa",
        puestoTrabajo = "Vendedor de Ruta",
        diaHoy = "Lun",
        cicloHoy = "A",
        modoHojaRuta = true,
        itinerarioActivo = Itinerario(
            id = "Ruta1_Lun_A",
            rutaId = "Ruta 1 Delisa",
            diaSemana = "Lun",
            frecuencia = "A",
            clientesOrdenados = emptyList()
        ),
        clientesRuta = sampleClientes,
        clientesVisitadosHoy = mapOf("1" to 450.0),
        metaRuta = 4850.0,
        selectedCliente = sampleClientes[0]
    )
    DeliveryTheme {
        MapaScreen(
            navController = navController,
            viewModel = null,
            previewUiState = state
        )
    }
}

