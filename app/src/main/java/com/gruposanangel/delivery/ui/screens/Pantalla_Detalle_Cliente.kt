@file:OptIn(ExperimentalMaterial3Api::class)

package com.gruposanangel.delivery.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavController
import androidx.navigation.compose.rememberNavController
import coil.compose.AsyncImage
import com.google.android.gms.maps.GoogleMapOptions
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.*
import com.gruposanangel.delivery.R
import com.gruposanangel.delivery.data.AppDatabase
import com.gruposanangel.delivery.data.ClienteEntity
import com.gruposanangel.delivery.data.RepositoryCliente
import com.gruposanangel.delivery.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun DetalleClienteScreen(
    clienteId: String,
    navController: NavController,
    repository: RepositoryCliente?,
    origen: String = "Clientes",
    isAdminOverride: Boolean? = null
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val isPreview = LocalInspectionMode.current
    val isDark = ThemeConfig.isActuallyDark
    val scope = rememberCoroutineScope()
    val metaVersion by metasInteligentesVersionFlow.collectAsState()
    val effectiveAdmin by produceState(initialValue = isAdminOverride ?: false, key1 = isAdminOverride) {
        if (isAdminOverride != null) {
            value = isAdminOverride
        } else if (!isPreview) {
            val puesto = withContext(Dispatchers.IO) {
                AppDatabase.getDatabase(context).usuarioDao().obtenerUsuarioActual()?.puestoTrabajo?.trim().orEmpty()
            }
            val p = puesto.uppercase()
            val esAdminPuesto = p == "CEO" || p == "GERENTE GENERAL" || p == "SUPERVISOR" || p.contains("ADMINISTRACI")
            val adminModoVendedor = context
                .getSharedPreferences("admin_prefs", android.content.Context.MODE_PRIVATE)
                .getBoolean("admin_modo_vendedor", false)
            value = esAdminPuesto && !adminModoVendedor
        }
    }

    var showMapFull by remember { mutableStateOf(false) }
    var editandoUbicacion by remember { mutableStateOf(false) }
    var showImageFull by remember { mutableStateOf(false) }

    fun toTitleCase(text: String): String {
        if (text.isBlank()) return ""
        val minorWords = listOf("el", "la", "los", "las", "de", "del", "y", "en", "con")
        val words = text.trim().lowercase().split("\\s+".toRegex())
        return words.mapIndexed { index, word ->
            if (word.contains(".")) word.uppercase()
            else if (index > 0 && word in minorWords) word
            else word.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(java.util.Locale.getDefault()) else it.toString()
            }
        }.joinToString(" ")
    }

    var cliente by remember(clienteId) { mutableStateOf<ClienteEntity?>(null) }
    var pulso by remember(clienteId) { mutableStateOf<HistorialClienteUi?>(null) }
    var cargando by remember(clienteId) { mutableStateOf(true) }
    var imageModel by remember(clienteId) { mutableStateOf<Any?>(null) }
    // Diferir el mapa liteMode ~120ms para que la transición de pantalla sea 100% instantánea
    var mostrarMapaLite by remember(clienteId) { mutableStateOf(false) }

    LaunchedEffect(clienteId) {
        delay(120)
        mostrarMapaLite = true
    }

    LaunchedEffect(clienteId, metaVersion) {
        if (isPreview) {
            cliente = ClienteEntity(
                id = "1",
                nombreNegocio = "Tienda Don Pepe",
                nombreDueno = "José Pérez",
                telefono = "2281234567",
                correo = "donpepe@mail.com",
                tipoExhibidor = "Exhibidor Premium",
                ubicacionLat = 19.54,
                ubicacionLon = -96.91,
                fotografiaUrl = "",
                activo = true,
                valorCliente = "alto",
                fechaDeCreacion = System.currentTimeMillis(),
                syncStatus = true
            )
            cargando = false
            return@LaunchedEffect
        }

        // FASE 1: Lectura local paralela (~15 ms) — Cliente + Pulso de compras + Foto en IO
        val baseLocal = cargarDatosBaseHistorialClienteLocal(context, clienteId)
        val filtroMarcaDefault = resolverFiltroMarcaDefaultHistorial(baseLocal, isAdminOverride)
        val cliRes = baseLocal.cliente ?: withContext(Dispatchers.IO) {
            repository?.obtenerClientesLocalPorId(clienteId)
        }
        cliente = cliRes
        pulso = construirAnalisisHistorialCliente(
            base = baseLocal,
            periodo = PeriodoHistorialCliente.ULTIMAS_6,
            filtroMarca = filtroMarcaDefault
        )
        cargando = false

        val fotoPath = cliRes?.fotografiaUrl?.trim().orEmpty()
        imageModel = if (fotoPath.isNotBlank()) {
            withContext(Dispatchers.IO) {
                if (fotoPath.startsWith("http", true) || fotoPath.startsWith("content://", true)) {
                    fotoPath
                } else {
                    val f = File(fotoPath)
                    if (f.exists()) Uri.fromFile(f) else fotoPath
                }
            }
        } else null

        // FASE 2: Enriquecimiento silencioso de Meta Inteligente (offline-safe)
        val enriquecido = enriquecerDatosHistorialClienteRemoto(baseLocal, clienteId)
        pulso = construirAnalisisHistorialCliente(
            base = enriquecido,
            periodo = PeriodoHistorialCliente.ULTIMAS_6,
            filtroMarca = filtroMarcaDefault
        )
    }

    // ===============================
    // 📱 FULLSCREEN IMAGE (ZOOM)
    // ===============================
    if (showImageFull && cliente != null) {
        Dialog(
            onDismissRequest = { showImageFull = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                AsyncImage(
                    model = imageModel,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(40.dp)
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                )
                var scale by remember { mutableFloatStateOf(1f) }
                var offsetX by remember { mutableFloatStateOf(0f) }
                var offsetY by remember { mutableFloatStateOf(0f) }
                val transformState = rememberTransformableState { zoomChange, panChange, _ ->
                    scale = (scale * zoomChange).coerceIn(1f, 4f)
                    offsetX += panChange.x
                    offsetY += panChange.y
                }
                AsyncImage(
                    model = imageModel,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 12.dp)
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(22.dp))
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
                        .padding(20.dp)
                        .size(44.dp)
                        .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                ) {
                    Icon(Icons.Default.Close, null, tint = Color.White)
                }
            }
        }
    }

    // ===============================
    // 🗺️ MODAL MAPA INTERACTIVO (UN SOLO GoogleMap, SIN DUPLICAR GPU)
    // ===============================
    val cModal = cliente
    if (showMapFull && cModal != null) {
        Dialog(
            onDismissRequest = {
                showMapFull = false
                editandoUbicacion = false
            },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            val posicionInicial = LatLng(cModal.ubicacionLat, cModal.ubicacionLon)
            val cameraPositionState = rememberCameraPositionState {
                position = CameraPosition.fromLatLngZoom(posicionInicial, 17f)
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.65f))
            ) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.75f)
                        .align(Alignment.Center)
                        .padding(16.dp),
                    shape = RoundedCornerShape(24.dp),
                    elevation = CardDefaults.cardElevation(12.dp)
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        var mapReady by remember { mutableStateOf(false) }
                        val iconCliente = remember(mapReady, cModal.valorCliente) {
                            if (!mapReady) return@remember null
                            when (cModal.valorCliente.lowercase()) {
                                "alto" -> bitmapDescriptorFromVector(context, R.drawable.marcadorverde, 120, 160)
                                "medio" -> bitmapDescriptorFromVector(context, R.drawable.marcadoramarillo, 120, 160)
                                "bajo" -> bitmapDescriptorFromVector(context, R.drawable.marcadorrojo, 120, 160)
                                else -> BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED)
                            }
                        }

                        GoogleMap(
                            modifier = Modifier.fillMaxSize(),
                            cameraPositionState = cameraPositionState,
                            onMapLoaded = { mapReady = true },
                            uiSettings = MapUiSettings(
                                zoomControlsEnabled = true,
                                scrollGesturesEnabled = true,
                                zoomGesturesEnabled = true
                            )
                        ) {
                            if (!editandoUbicacion && mapReady && iconCliente != null) {
                                Marker(
                                    state = MarkerState(position = posicionInicial),
                                    title = cModal.nombreNegocio,
                                    icon = iconCliente
                                )
                            }
                        }

                        if (editandoUbicacion) {
                            Icon(
                                painter = painterResource(R.drawable.marcadorrojo),
                                contentDescription = null,
                                tint = Color.Unspecified,
                                modifier = Modifier
                                    .size(48.dp)
                                    .align(Alignment.Center)
                            )
                        }
                    }
                }

                Button(
                    onClick = {
                        if (editandoUbicacion) {
                            val nuevaPosicion = cameraPositionState.position.target
                            scope.launch(Dispatchers.IO) {
                                repository?.actualizarUbicacionClienteLocal(
                                    clienteId = cModal.id,
                                    lat = nuevaPosicion.latitude,
                                    lon = nuevaPosicion.longitude
                                )
                                launch(Dispatchers.IO) {
                                    repository?.sincronizarConFirebase(context)
                                }
                                val clienteActualizado = repository?.obtenerClientesLocalPorId(cModal.id)
                                withContext(Dispatchers.Main) {
                                    cliente = clienteActualizado
                                    editandoUbicacion = false
                                    showMapFull = false
                                    scope.launch {
                                        snackbarHostState.showSnackbar(
                                            message = "Ubicación actualizada",
                                            duration = SnackbarDuration.Short
                                        )
                                    }
                                }
                            }
                        } else {
                            editandoUbicacion = true
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 32.dp)
                        .fillMaxWidth(0.85f)
                        .height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DelisaRed,
                        contentColor = Color.White
                    )
                ) {
                    Text(
                        text = if (editandoUbicacion) "Guardar ubicación" else "Modificar ubicación",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Black
                    )
                }

                IconButton(
                    onClick = {
                        showMapFull = false
                        editandoUbicacion = false
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(24.dp)
                        .size(44.dp)
                        .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                ) {
                    Icon(Icons.Default.Close, null, tint = Color.White)
                }
            }
        }
    }

    DeliveryTheme(darkTheme = isDark) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
        ) { padding ->
            val c = cliente
            if (cargando || c == null) {
                Box(
                    modifier = Modifier
                        .padding(padding)
                        .fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = DelisaRed, strokeWidth = 3.dp)
                }
                return@Scaffold
            }

            val tieneCoords = c.ubicacionLat != 0.0 || c.ubicacionLon != 0.0
            val valorColor = when (c.valorCliente.lowercase()) {
                "alto" -> DelisaGreenDark
                "medio" -> WarningOrange
                "bajo" -> DelisaRed
                else -> Color.Gray
            }

            LazyColumn(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize(),
                contentPadding = PaddingValues(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // ===============================
                // 🔥 HERO COMPACTO Y NÍTIDO
                // ===============================
                item(key = "hero") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(250.dp)
                            .padding(start = 16.dp, end = 16.dp, top = 12.dp)
                            .clip(RoundedCornerShape(26.dp))
                            .clickable { showImageFull = true }
                    ) {
                        AsyncImage(
                            model = imageModel,
                            contentDescription = null,
                            placeholder = painterResource(R.drawable.repartidor),
                            error = painterResource(R.drawable.repartidor),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            Color.Black.copy(alpha = 0.2f),
                                            Color.Transparent,
                                            Color.Black.copy(alpha = 0.78f)
                                        )
                                    )
                                )
                        )

                        // Botón Atrás
                        IconButton(
                            onClick = {
                                if (!navController.popBackStack()) {
                                    when (origen) {
                                        "Mapa" -> navController.navigate("delivery?screen=    Mapa    ") { launchSingleTop = true }
                                        "Clientes" -> navController.navigate("delivery?screen=Clientes") { launchSingleTop = true }
                                        else -> navController.navigate("delivery?screen=Inicio") { launchSingleTop = true }
                                    }
                                }
                            },
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(14.dp)
                                .size(40.dp)
                                .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás", tint = Color.White)
                        }

                        // Botón Editar
                        IconButton(
                            onClick = { navController.navigate("editar_cliente/${c.id}") },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(14.dp)
                                .size(40.dp)
                                .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                        ) {
                            Icon(Icons.Default.Edit, "Editar", tint = Color.White, modifier = Modifier.size(20.dp))
                        }

                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(18.dp)
                        ) {
                            Text(
                                text = toTitleCase(c.nombreNegocio),
                                color = Color.White,
                                fontSize = 23.sp,
                                fontWeight = FontWeight.Black,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = if (c.activo) DelisaGreenDark else DelisaRed,
                                    shape = RoundedCornerShape(50)
                                ) {
                                    Text(
                                        text = if (c.activo) "Activo" else "Inactivo",
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                                Surface(
                                    color = valorColor.copy(alpha = 0.9f),
                                    shape = RoundedCornerShape(50)
                                ) {
                                    Text(
                                        text = "Valor ${c.valorCliente.replaceFirstChar { it.uppercase() }}",
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            }
                        }
                    }
                }

                // ===============================
                // ⚡ ACCIONES RÁPIDAS (100% ANCHO)
                // ===============================
                item(key = "acciones_rapidas") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val telLimpio = c.telefono.filter { it.isDigit() }
                        AccionRapidaClienteBtn(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Default.ShoppingCart,
                            label = "Vender",
                            color = DelisaRed,
                            enabled = true,
                            onClick = { navController.navigate("pantalla_ventas/${c.id}?origen=Detalle&isAdminOverride=$effectiveAdmin") }
                        )
                        AccionRapidaClienteBtn(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Default.History,
                            label = "Historial",
                            color = DelisaBlueDark,
                            enabled = true,
                            onClick = { navController.navigate("historial_cliente/${c.id}?isAdminOverride=$effectiveAdmin") }
                        )
                        AccionRapidaClienteBtn(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Default.Call,
                            label = "Llamar",
                            color = DelisaGreenDark,
                            enabled = telLimpio.length >= 7,
                            onClick = {
                                try {
                                    context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$telLimpio")))
                                } catch (_: Exception) { }
                            }
                        )
                        AccionRapidaClienteBtn(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.Directions,
                            label = "Llegar",
                            color = Color(0xFF3949AB),
                            enabled = tieneCoords,
                            onClick = {
                                try {
                                    val gmmUri = Uri.parse("google.navigation:q=${c.ubicacionLat},${c.ubicacionLon}")
                                    val mapIntent = Intent(Intent.ACTION_VIEW, gmmUri)
                                    context.startActivity(mapIntent)
                                } catch (_: Exception) { }
                            }
                        )
                    }
                }

                // ===============================
                // 📊 PULSO DEL CLIENTE (PUENTE AL HISTORIAL COMPLETO)
                // ===============================
                item(key = "pulso_cliente") {
                    PulsoClienteBridgeCard(
                        pulso = pulso,
                        isDark = isDark,
                        onAbrirHistorial = { navController.navigate("historial_cliente/${c.id}?isAdminOverride=$effectiveAdmin") }
                    )
                }

                // ===============================
                // 📋 DATOS DEL NEGOCIO Y HORARIO
                // ===============================
                item(key = "info_cliente") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "INFORMACIÓN DEL CLIENTE",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 0.8.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )

                            InfoItem(
                                icon = { Icon(Icons.Default.Person, null, tint = DelisaRed, modifier = Modifier.size(20.dp)) },
                                label = "Dueño",
                                value = toTitleCase(c.nombreDueno).ifBlank { "No registrado" }
                            )
                            InfoItem(
                                icon = { Icon(Icons.Default.Call, null, tint = DelisaRed, modifier = Modifier.size(20.dp)) },
                                label = "Teléfono",
                                value = c.telefono.ifBlank { "No registrado" }
                            )
                            if (c.correo.isNotBlank()) {
                                InfoItem(
                                    icon = { Icon(Icons.Default.Email, null, tint = DelisaRed, modifier = Modifier.size(20.dp)) },
                                    label = "Correo",
                                    value = c.correo
                                )
                            }
                            InfoItem(
                                icon = { Icon(Icons.Default.Store, null, tint = DelisaRed, modifier = Modifier.size(20.dp)) },
                                label = "Exhibidor",
                                value = c.tipoExhibidor.ifBlank { "Sin exhibidor" }
                            )

                            if (!c.itinerarios.isNullOrEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = "HORARIO DE VISITA",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = 0.8.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(4.dp))
                                c.itinerarios.forEach { itiId ->
                                    HorarioItem(itiId)
                                }
                            }
                        }
                    }
                }

                // ===============================
                // 🗺️ MAPA LITE MODE (INSTANTÁNEO SIN CONGELAR GPU)
                // ===============================
                item(key = "mapa_cliente") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "UBICACIÓN",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 0.8.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Toca para ampliar o editar",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = DelisaRed
                            )
                        }

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(190.dp)
                                .clickable { showMapFull = true },
                            shape = RoundedCornerShape(22.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            elevation = CardDefaults.cardElevation(2.dp)
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                if (mostrarMapaLite && tieneCoords && !isPreview) {
                                    MapaClienteDetalleLite(
                                        lat = c.ubicacionLat,
                                        lon = c.ubicacionLon,
                                        valor = c.valorCliente
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(Icons.Default.LocationOn, null, tint = DelisaRed)
                                            Text(
                                                text = if (tieneCoords) "Cargando mapa..." else "Sin coordenadas · Toca para ubicar",
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                                // Capa táctil para abrir el modal
                                Box(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .clickable { showMapFull = true }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AccionRapidaClienteBtn(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String,
    color: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = if (enabled) color.copy(alpha = 0.11f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        border = BorderStroke(1.dp, if (enabled) color.copy(alpha = 0.25f) else Color.Transparent)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (enabled) color else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.ExtraBold,
                color = if (enabled) color else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun PulsoClienteBridgeCard(
    pulso: HistorialClienteUi?,
    isDark: Boolean,
    onAbrirHistorial: () -> Unit
) {
    val saludColor = when (pulso?.saludNivel) {
        NivelComportamientoPdf.ARRIBA -> DelisaGreenDark
        NivelComportamientoPdf.RECUPERADO -> Color(0xFF00897B)
        NivelComportamientoPdf.NORMAL -> DelisaBlueDark
        NivelComportamientoPdf.BAJO -> WarningOrange
        NivelComportamientoPdf.RIESGO -> DelisaRed
        else -> Color(0xFF3949AB)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clickable { onAbrirHistorial() },
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, saludColor.copy(alpha = 0.30f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.QueryStats, null, tint = DelisaRed, modifier = Modifier.size(18.dp))
                    Text(
                        text = "Pulso de compras",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (pulso != null && !pulso.filtroMarcaActivo.esTodas) {
                        val badgeColor = if (pulso.filtroMarcaActivo.claveNorm == "delisa") {
                            DelisaRed
                        } else if (isDark) {
                            Color(0xFFA78BFA)
                        } else {
                            Color(0xFF7C3AED)
                        }
                        Surface(
                            color = badgeColor.copy(alpha = 0.13f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = pulso.filtroMarcaActivo.etiqueta,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Black,
                                color = badgeColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                if (pulso != null) {
                    Surface(
                        color = saludColor.copy(alpha = 0.13f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = pulso.saludTitulo,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Black,
                            color = saludColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            if (pulso != null) {
                // Promedio · Meta · Efectividad
                val resumenLine = buildString {
                    if (pulso.promedioCompra > 0.0) append("Prom. ${formatearMontoCortoPdf(pulso.promedioCompra)}")
                    if (pulso.metaInteligente > 0.0) {
                        if (isNotEmpty()) append(" · ")
                        append("Meta ${formatearMontoCortoPdf(pulso.metaInteligente)}")
                    }
                    if (pulso.visitasEvaluadas > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("${pulso.efectividadPct}% efec.")
                    }
                }
                if (resumenLine.isNotBlank()) {
                    Text(
                        text = resumenLine,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else if (pulso.saludDetalle.isNotBlank()) {
                    Text(
                        text = pulso.saludDetalle,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Tira de últimas 6 visitas (mismo código visual que Ruta)
                if (pulso.ultimas6Visitas.isNotEmpty()) {
                    Tira6VisitasCompactaDetalle(slots = pulso.ultimas6Visitas, isDark = isDark)
                }
            }

            // Botón prominente para abrir Historial completo y tickets
            Surface(
                onClick = onAbrirHistorial,
                shape = RoundedCornerShape(14.dp),
                color = DelisaRed.copy(alpha = 0.10f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.History, null, tint = DelisaRed, modifier = Modifier.size(18.dp))
                        Text(
                            text = "Ver historial completo y tickets",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Black,
                            color = DelisaRed
                        )
                    }
                    Icon(
                        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = DelisaRed,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun Tira6VisitasCompactaDetalle(
    slots: List<VisitaHistorialSlotPdf>,
    isDark: Boolean
) {
    val colorIndigo = Color(0xFF3949AB)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        slots.forEach { slot ->
            val txt = formatearMontoCortoPdf(slot.monto) + if (slot.fueOtroDia) "*" else ""
            val (bg, fg) = when {
                slot.monto > 0.0 && slot.fueOtroDia ->
                    (if (isDark) colorIndigo.copy(alpha = 0.25f) else colorIndigo.copy(alpha = 0.10f)) to
                        (if (isDark) Color(0xFF9FA8DA) else colorIndigo)
                slot.monto > 0.0 ->
                    (if (isDark) Color(0xFF1F3325) else Color(0xFFEBF7EE)) to
                        (if (isDark) Color(0xFFA5D6A7) else Color(0xFF1B5E20))
                slot.huboRegistroVisita ->
                    (if (isDark) WarningOrange.copy(alpha = 0.18f) else WarningOrange.copy(alpha = 0.11f)) to WarningOrange
                else ->
                    (if (isDark) Color.White.copy(alpha = 0.06f) else Color(0xFFF3F4F6)) to
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(bg)
                    .padding(vertical = 5.dp, horizontal = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = txt,
                    fontSize = 10.sp,
                    fontWeight = if (slot.monto > 0.0) FontWeight.ExtraBold else FontWeight.Bold,
                    color = fg,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

/**
 * Mapa embebido en Google Maps `liteMode = true`:
 * Renderiza una vista previa ligera sin levantar un contexto OpenGL pesado,
 * eliminando el congelamiento de 400–800 ms al abrir el detalle del cliente.
 */
@Composable
private fun MapaClienteDetalleLite(
    lat: Double,
    lon: Double,
    valor: String
) {
    val context = LocalContext.current
    val posicionCliente = LatLng(lat, lon)
    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(posicionCliente, 16f)
    }

    var mapReady by remember { mutableStateOf(false) }
    val iconCliente = remember(mapReady, valor) {
        if (!mapReady) return@remember null
        when (valor.lowercase()) {
            "alto" -> bitmapDescriptorFromVector(context, R.drawable.marcadorverde, 110, 145)
            "medio" -> bitmapDescriptorFromVector(context, R.drawable.marcadoramarillo, 110, 145)
            "bajo" -> bitmapDescriptorFromVector(context, R.drawable.marcadorrojo, 110, 145)
            else -> BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED)
        }
    }

    GoogleMap(
        modifier = Modifier.fillMaxSize(),
        cameraPositionState = cameraPositionState,
        googleMapOptionsFactory = { GoogleMapOptions().liteMode(true) },
        onMapLoaded = { mapReady = true },
        properties = MapProperties(isMyLocationEnabled = false),
        uiSettings = MapUiSettings(
            zoomControlsEnabled = false,
            myLocationButtonEnabled = false,
            scrollGesturesEnabled = false,
            zoomGesturesEnabled = false,
            mapToolbarEnabled = false
        )
    ) {
        if (mapReady && iconCliente != null) {
            Marker(
                state = MarkerState(position = posicionCliente),
                icon = iconCliente
            )
        }
    }
}

@Composable
private fun HorarioItem(itinerarioId: String) {
    val parts = itinerarioId.split("_")
    if (parts.size < 2) return

    val ruta = parts[0]
    val dia = when (parts[1]) {
        "Lun" -> "Lunes"
        "Mar" -> "Martes"
        "Mie" -> "Miércoles"
        "Jue" -> "Jueves"
        "Vie" -> "Viernes"
        "Sab" -> "Sábado"
        else -> parts[1]
    }
    val ciclo = if (parts.size > 2) {
        when (parts[2]) {
            "Par", "A" -> "Semana A"
            "Non", "B" -> "Semana B"
            "Todas" -> "Semanal (Todas)"
            else -> "Semana ${parts[2]}"
        }
    } else ""

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Route, null, tint = DelisaRed, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text("$dia · $ciclo", fontWeight = FontWeight.Bold, fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurface)
                Text(ruta, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun InfoItem(
    icon: @Composable () -> Unit,
    label: String,
    value: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = DelisaRed.copy(alpha = 0.08f)
        ) {
            Box(
                modifier = Modifier.size(38.dp),
                contentAlignment = Alignment.Center
            ) {
                icon()
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
fun DetalleClientePreview() {
    DetalleClienteScreen(
        clienteId = "1",
        navController = rememberNavController(),
        repository = null
    )
}
