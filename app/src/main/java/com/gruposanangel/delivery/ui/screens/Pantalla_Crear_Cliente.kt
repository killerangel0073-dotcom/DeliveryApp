package com.gruposanangel.delivery.ui.screens

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.compose.rememberNavController
import com.gruposanangel.delivery.R
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.data.AppDatabase
import com.gruposanangel.delivery.data.FirebaseDataSource
import com.gruposanangel.delivery.data.RepositoryCliente
import com.gruposanangel.delivery.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CrearClienteScreen(
    navController: NavController,
    repository: RepositoryCliente?,
    isAdminOverride: Boolean? = null
) {
    val context = LocalContext.current
    val isPreview = LocalInspectionMode.current
    
    val db = AppDatabase.getDatabase(context)
    val firebaseDataSource = FirebaseDataSource()
    val repoUsuario = RepositoryUsuario(firebaseDataSource, db.usuarioDao())

    val vm: RegistroClienteViewModel? = if (!isPreview && repository != null) {
        viewModel(factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = RegistroClienteViewModel(repository, repoUsuario) as T
        })
    } else null

    val uiState by vm?.uiState?.collectAsState() ?: remember { mutableStateOf(RegistroUiState()) }

    // 🔥 Disparar la obtención de ubicación al entrar
    LaunchedEffect(Unit) {
        vm?.fetchInitialLocation(context)
    }

    val launcherCamera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bmp ->
        bmp?.let { vm?.onPhotoCaptured(context, it) }
    }

    val effectiveAdmin by produceState(initialValue = isAdminOverride ?: false, key1 = isAdminOverride) {
        if (isAdminOverride != null) {
            value = isAdminOverride
        } else if (!isPreview) {
            val puesto = withContext(Dispatchers.IO) {
                repoUsuario.obtenerUsuarioActual()?.puestoTrabajo?.trim().orEmpty()
            }
            val p = puesto.uppercase()
            val esAdminPuesto = p == "CEO" || p == "GERENTE GENERAL" || p == "SUPERVISOR" || p.contains("ADMINISTRACI")
            val adminModoVendedor = context
                .getSharedPreferences("admin_prefs", android.content.Context.MODE_PRIVATE)
                .getBoolean("admin_modo_vendedor", false)
            value = esAdminPuesto && !adminModoVendedor
        }
    }

    LaunchedEffect(uiState.status) {
        when (val status = uiState.status) {
            is RegistroUiStatus.Success -> {
                Toast.makeText(context, "Cliente registrado exitosamente", Toast.LENGTH_SHORT).show()
                // Navegar a la pantalla de ventas con el ID del nuevo cliente
                val currentRoute = navController.currentDestination?.route
                navController.navigate("pantalla_ventas/${status.clienteId}?isAdminOverride=$effectiveAdmin") {
                    if (currentRoute != null) {
                        popUpTo(currentRoute) { inclusive = true }
                    }
                }
            }
            is RegistroUiStatus.Error -> {
                Toast.makeText(context, status.message, Toast.LENGTH_LONG).show()
                vm?.resetStatus()
            }
            else -> {}
        }
    }

    CrearClienteContent(
        uiState = uiState,
        onBack = { navController.popBackStack() },
        onTakePhoto = { launcherCamera.launch(null) },
        onGuardar = { n, d, t, c, e -> vm?.guardarCliente(context, n, d, t, c, e) },
        onRetryLocation = { vm?.fetchInitialLocation(context) }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CrearClienteContent(
    uiState: RegistroUiState,
    onBack: () -> Unit,
    onTakePhoto: () -> Unit,
    onGuardar: (String, String, String, String, String) -> Unit,
    onRetryLocation: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var nombreNegocio by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    var nombreDueno by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    var telefono by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    var correo by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    var tipoExhibidor by rememberSaveable { mutableStateOf("Selecciona Exhibidor") }
    var expanded by remember { mutableStateOf(false) }

    val isLoading = uiState.status is RegistroUiStatus.Loading

    // 🌊 Animación de entrada de la pantalla
    var screenLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { screenLoaded = true }
    val formAlpha by animateFloatAsState(
        targetValue = if (screenLoaded) 1f else 0f,
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "formAlpha"
    )
    val formTranslationY by animateFloatAsState(
        targetValue = if (screenLoaded) 0f else 30f,
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "formTranslationY"
    )

    fun formatAsTitleCase(text: String): String {
        if (text.isBlank()) return ""
        val minorWords = listOf("el", "la", "los", "las", "de", "del", "y", "en", "con")
        val words = text.split("\\s+".toRegex())
        
        return words.mapIndexed { index, word ->
            if (word.isBlank()) return@mapIndexed ""
            val lowerWord = word.lowercase()
            if (lowerWord.contains(".")) {
                lowerWord.uppercase()
            } else if (index > 0 && lowerWord in minorWords) {
                lowerWord
            } else {
                lowerWord.replaceFirstChar { if (it.isLowerCase()) it.titlecase(java.util.Locale.getDefault()) else it.toString() }
            }
        }.joinToString(" ")
    }

    // Interacción táctil en avatar
    val photoInteraction = remember { MutableInteractionSource() }
    val isPhotoPressed by photoInteraction.collectIsPressedAsState()
    val photoScale by animateFloatAsState(
        targetValue = if (isPhotoPressed && !isLoading) 0.95f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow),
        label = "photoScale"
    )

    // Interacción táctil en botón guardar
    val btnInteraction = remember { MutableInteractionSource() }
    val isBtnPressed by btnInteraction.collectIsPressedAsState()
    val btnScale by animateFloatAsState(
        targetValue = if (isBtnPressed && !isLoading) 0.97f else 1f,
        animationSpec = tween(90),
        label = "btnScale"
    )

    // Destello de brillo continuo sobre el botón de guardar
    val sheenTransition = rememberInfiniteTransition(label = "btnSheen")
    val sheenProgress by sheenTransition.animateFloat(
        initialValue = -0.3f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(2800, delayMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sheenProgress"
    )

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
                .graphicsLayer {
                    alpha = formAlpha
                    translationY = formTranslationY
                },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Barra Superior
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .shadow(2.dp, RoundedCornerShape(24.dp)), 
                shape = RoundedCornerShape(24.dp), 
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), 
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onBack()
                    }) { 
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = DelisaRed) 
                    }
                    Text(
                        "NUEVO CLIENTE", 
                        style = MaterialTheme.typography.labelLarge, 
                        fontWeight = FontWeight.Black, 
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // 📸 Contenedor interactivo de foto del cliente (Opción A: 180.dp, imagen borde a borde)
            Box(
                Modifier
                    .size(188.dp)
                    .graphicsLayer {
                        scaleX = photoScale
                        scaleY = photoScale
                    }, 
                contentAlignment = Alignment.Center
            ) {
                if (uiState.imageBitmap == null) {
                    ClientePlaceholderAura()
                }

                Card(
                    modifier = Modifier
                        .size(176.dp)
                        .shadow(8.dp, RoundedCornerShape(26.dp))
                        .clickable(
                            interactionSource = photoInteraction,
                            indication = null
                        ) { 
                            if (!isLoading) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onTakePhoto()
                            }
                        }, 
                    shape = RoundedCornerShape(26.dp), 
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(
                        2.dp, 
                        if (uiState.imageBitmap != null) DelisaGreenDark.copy(alpha = 0.6f) else DelisaRed.copy(alpha = 0.35f)
                    )
                ) {
                    AnimatedContent(
                        targetState = uiState.imageBitmap,
                        transitionSpec = {
                            (fadeIn(tween(220)) + scaleIn(initialScale = 0.88f, animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy)))
                                .togetherWith(fadeOut(tween(150)))
                        },
                        label = "clienteFotoContent"
                    ) { bmp ->
                        if (bmp != null) { 
                            Image(
                                bitmap = bmp.asImageBitmap(), 
                                contentDescription = "Foto capturada", 
                                contentScale = ContentScale.Crop, 
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(26.dp))
                            ) 
                        } else { 
                            Image(
                                painter = painterResource(R.drawable.repartidor), 
                                contentDescription = "Sin foto", 
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(26.dp))
                            ) 
                        }
                    }
                }

                // Botón circular de cámara flotante en la esquina inferior derecha
                Surface(
                    shape = CircleShape, 
                    color = if (isLoading) Color.Gray else DelisaRed, 
                    shadowElevation = 8.dp, 
                    border = BorderStroke(2.5.dp, MaterialTheme.colorScheme.surface),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = (-2).dp, y = (-2).dp)
                        .size(44.dp)
                        .clickable { 
                            if (!isLoading) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onTakePhoto()
                            }
                        }
                ) { 
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Outlined.PhotoCamera, 
                            null, 
                            tint = Color.White, 
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            // Tarjeta del Formulario
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(3.dp, RoundedCornerShape(24.dp)), 
                shape = RoundedCornerShape(24.dp), 
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    ModernOutlinedField(
                        label = "Nombre del negocio", 
                        value = nombreNegocio, 
                        icon = Icons.Outlined.Storefront, 
                        onValueChange = { 
                            val formatted = formatAsTitleCase(it.text)
                            nombreNegocio = it.copy(text = formatted)
                        }
                    )

                    ModernOutlinedField(
                        label = "Nombre del dueño", 
                        value = nombreDueno, 
                        icon = Icons.Outlined.Person, 
                        onValueChange = { 
                            val formatted = formatAsTitleCase(it.text)
                            nombreDueno = it.copy(text = formatted)
                        }
                    )

                    ModernOutlinedField(
                        label = "Teléfono", 
                        value = telefono, 
                        icon = Icons.Outlined.Phone, 
                        onValueChange = { telefono = it }, 
                        keyboardType = KeyboardType.Number
                    )

                    ModernOutlinedField(
                        label = "Correo", 
                        value = correo, 
                        icon = Icons.Outlined.Email, 
                        onValueChange = { correo = it }, 
                        keyboardType = KeyboardType.Email
                    )

                    // Selector de Exhibidor con rotación suave en la flecha
                    val dropdownRotation by animateFloatAsState(
                        targetValue = if (expanded) 180f else 0f,
                        animationSpec = tween(200),
                        label = "dropdownRotation"
                    )

                    ExposedDropdownMenuBox(
                        expanded = expanded && !isLoading, 
                        onExpandedChange = { 
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            expanded = !expanded 
                        }
                    ) {
                        OutlinedTextField(
                            value = tipoExhibidor, 
                            onValueChange = {}, 
                            readOnly = true, 
                            label = { Text("Exhibidor") }, 
                            leadingIcon = { Icon(Icons.Outlined.Layers, null, tint = DelisaRed) }, 
                            trailingIcon = { 
                                Icon(
                                    Icons.Outlined.ArrowDropDown,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.rotate(dropdownRotation)
                                )
                            }, 
                            modifier = Modifier.menuAnchor().fillMaxWidth(), 
                            shape = RoundedCornerShape(16.dp), 
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = DelisaRed, 
                                focusedLabelColor = DelisaRed, 
                                unfocusedBorderColor = if (tipoExhibidor == "Selecciona Exhibidor") DelisaRed.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outline,
                                focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                            )
                        )
                        ExposedDropdownMenu(
                            expanded = expanded, 
                            onDismissRequest = { expanded = false },
                            modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                        ) {
                            listOf("No asignado", "Mesa", "Normal", "Premium").forEach { opt -> 
                                DropdownMenuItem(
                                    text = { 
                                        Text(
                                            opt, 
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontWeight = if (opt == tipoExhibidor) FontWeight.Bold else FontWeight.Normal
                                        ) 
                                    }, 
                                    onClick = { 
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        tipoExhibidor = opt
                                        expanded = false 
                                    }
                                ) 
                            }
                        }
                    }
                    
                    if (!uiState.isGmsAvailable) {
                        // 🔥 TARJETA DE CAPTURA NATIVA (Diseño Especial para Huawei)
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                            border = BorderStroke(1.dp, if (uiState.ubicacionValida) DelisaGreenDark.copy(0.3f) else DelisaRed.copy(0.2f))
                        ) {
                            Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    GpsPulseDot(isOnline = uiState.ubicacionValida)
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text("MODO CAPTURA NATIVA", fontSize = 10.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        AnimatedContent(
                                            targetState = uiState.ubicacionValida,
                                            label = "gpsStatusNative"
                                        ) { valida ->
                                            Text(
                                                if (valida) "GPS Conectado" else "Buscando satélites...", 
                                                fontSize = 13.sp, 
                                                fontWeight = FontWeight.Bold, 
                                                color = if (valida) DelisaGreenDark else DelisaRed
                                            )
                                        }
                                    }
                                }
                                
                                Spacer(Modifier.height(12.dp))
                                
                                Text(
                                    text = uiState.ubicacionTexto,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
                                )
                                
                                Spacer(Modifier.height(16.dp))
                                
                                Button(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onRetryLocation()
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surface, contentColor = DelisaRed),
                                    elevation = ButtonDefaults.buttonElevation(2.dp),
                                    border = BorderStroke(1.dp, DelisaRed)
                                ) {
                                    Icon(Icons.Outlined.GpsFixed, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("OBTENER UBICACIÓN GPS", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                }
                            }
                        }
                    } else {
                        // DISEÑO ESTÁNDAR PARA DISPOSITIVOS CON GOOGLE
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                            ModernOutlinedField(
                                label = "Ubicación GPS", 
                                value = TextFieldValue(uiState.ubicacionTexto), 
                                icon = Icons.Outlined.GpsFixed, 
                                onValueChange = {}, 
                                readOnly = true
                            )
                            if (!uiState.ubicacionValida && !isLoading) {
                                IconButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onRetryLocation()
                                    },
                                    modifier = Modifier.padding(end = 8.dp)
                                ) {
                                    Icon(Icons.Outlined.Refresh, "Reintentar", tint = DelisaRed)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))

            // Botón interactivo de Guardar con destello y estado de carga fluido
            Button(
                onClick = { 
                    if (!isLoading) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onGuardar(
                            nombreNegocio.text, 
                            nombreDueno.text, 
                            telefono.text, 
                            correo.text, 
                            tipoExhibidor
                        ) 
                    }
                }, 
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .graphicsLayer {
                        scaleX = btnScale
                        scaleY = btnScale
                    }
                    .clip(RoundedCornerShape(16.dp))
                    .drawWithContent {
                        drawContent()
                        if (!isLoading && sheenProgress in -0.2f..1.4f) {
                            val startX = size.width * sheenProgress
                            drawRect(
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color.White.copy(alpha = 0.18f),
                                        Color.Transparent
                                    ),
                                    start = Offset(startX - 120f, 0f),
                                    end = Offset(startX + 120f, size.height)
                                )
                            )
                        }
                    }, 
                interactionSource = btnInteraction,
                shape = RoundedCornerShape(16.dp), 
                colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 4.dp)
            ) { 
                AnimatedContent(
                    targetState = isLoading,
                    transitionSpec = {
                        (fadeIn(tween(140)) + scaleIn(initialScale = 0.85f, animationSpec = tween(140)))
                            .togetherWith(fadeOut(tween(100)))
                    },
                    label = "btnGuardarContent"
                ) { loading ->
                    if (loading) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.5.dp
                            )
                            Spacer(Modifier.width(12.dp))
                            Text("GUARDANDO...", fontWeight = FontWeight.Black, color = Color.White)
                        }
                    } else {
                        Text(
                            "GUARDAR CLIENTE", 
                            fontWeight = FontWeight.ExtraBold, 
                            letterSpacing = 0.5.sp,
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClientePlaceholderAura() {
    val infiniteTransition = rememberInfiniteTransition(label = "clientePhotoPulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(1300, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "photoPulseScale"
    )
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(1300, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "photoPulseAlpha"
    )

    Box(
        modifier = Modifier
            .size(176.dp)
            .graphicsLayer {
                scaleX = pulseScale
                scaleY = pulseScale
                alpha = pulseAlpha
            }
            .border(2.dp, DelisaRed, RoundedCornerShape(28.dp))
    )
}

@Composable
private fun GpsPulseDot(isOnline: Boolean) {
    val color = if (isOnline) DelisaGreenDark else DelisaRed
    val infiniteTransition = rememberInfiniteTransition(label = "gpsDotPulse")
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "gpsDotPulseScale"
    )

    Box(
        modifier = Modifier
            .size(10.dp)
            .graphicsLayer {
                scaleX = pulse
                scaleY = pulse
            }
            .background(color, CircleShape)
    )
}

@Composable
fun ModernOutlinedField(
    label: String, 
    value: TextFieldValue, 
    icon: ImageVector, 
    onValueChange: (TextFieldValue) -> Unit, 
    keyboardType: KeyboardType = KeyboardType.Text, 
    maxLines: Int = 1, 
    readOnly: Boolean = false
) {
    OutlinedTextField(
        value = value, 
        onValueChange = onValueChange, 
        label = { Text(label) }, 
        leadingIcon = { Icon(icon, null, tint = if (readOnly) MaterialTheme.colorScheme.onSurfaceVariant else DelisaRed) }, 
        singleLine = maxLines == 1, 
        maxLines = maxLines, 
        readOnly = readOnly, 
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType), 
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = DelisaRed, 
            focusedLabelColor = DelisaRed, 
            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            focusedTextColor = MaterialTheme.colorScheme.onSurface,
            unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
            disabledBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f), 
            disabledTextColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f), 
            disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
        ), 
        modifier = Modifier.fillMaxWidth(), 
        shape = RoundedCornerShape(16.dp)
    )
}

@Preview(showBackground = true, showSystemUi = true, name = "Crear Cliente - Formulario")
@Composable
fun CrearClientePreview() {
    DeliveryTheme { CrearClienteContent(RegistroUiState(), {}, {}, {_,_,_,_,_ ->}, {}) }
}

@Preview(showBackground = true, showSystemUi = true, name = "Crear Cliente - Cargando")
@Composable
fun CrearClienteLoadingPreview() {
    DeliveryTheme { CrearClienteContent(RegistroUiState(status = RegistroUiStatus.Loading), {}, {}, {_,_,_,_,_ ->}, {}) }
}
