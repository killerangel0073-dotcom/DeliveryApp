package com.gruposanangel.delivery.ui.screens

import android.widget.Toast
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.google.firebase.auth.FirebaseAuth
import com.gruposanangel.delivery.R
import com.gruposanangel.delivery.data.UsuarioDao
import com.gruposanangel.delivery.data.UsuarioEntity
import com.gruposanangel.delivery.ui.theme.DelisaRed
import com.gruposanangel.delivery.ui.theme.DeliveryTheme
import com.gruposanangel.delivery.ui.theme.LocalIsDarkTheme
import com.gruposanangel.delivery.ui.theme.ThemeConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.URL

@Composable
fun PerfilDeUsuarioScreen(
    navController: NavController?, 
    usuarioDao: UsuarioDao,
    onLogout: () -> Unit = {}
) {
    val context = LocalContext.current
    val isPreview = LocalInspectionMode.current
    val uid = if (isPreview) "123" else FirebaseAuth.getInstance().currentUser?.uid ?: ""
    var user by remember { mutableStateOf<UsuarioEntity?>(null) }
    if (!isPreview && uid.isNotEmpty()) { 
        LaunchedEffect(uid) { 
            usuarioDao.obtenerPorIdFlow(uid).collect { user = it } 
        } 
    }

    // 🚀 BLINDAJE OFFLINE: Si la foto no existe localmente pero hay photoUrl, descargarla al almacenamiento interno
    LaunchedEffect(user?.photoUrl, user?.localPhotoPath) {
        val currentUser = user ?: return@LaunchedEffect
        val photoUrl = currentUser.photoUrl
        val localPath = currentUser.localPhotoPath
        if (!photoUrl.isNullOrEmpty() && (localPath.isNullOrEmpty() || !File(localPath).exists())) {
            withContext(Dispatchers.IO) {
                try {
                    val directory = File(context.filesDir, "profile_pics")
                    if (!directory.exists()) directory.mkdirs()
                    val file = File(directory, "${currentUser.uid}.jpg")
                    val url = URL(photoUrl)
                    url.openStream().use { input ->
                        FileOutputStream(file).use { output ->
                            input.copyTo(output)
                        }
                    }
                    if (file.exists() && file.length() > 0) {
                        usuarioDao.insertar(currentUser.copy(localPhotoPath = file.absolutePath))
                    }
                } catch (e: Exception) {
                    android.util.Log.e("PerfilUsuario", "Error descargando foto local: ${e.message}")
                }
            }
        }
    }
    
    PerfilDeUsuarioContent(
        user = user ?: if (isPreview) UsuarioEntity("123", "Lizeth Vanessa", "Gerente", "Si tiene", "") else null,
        onBack = { navController?.popBackStack() },
        onLogout = onLogout
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PerfilDeUsuarioContent(
    user: UsuarioEntity?, 
    onBack: () -> Unit,
    onLogout: () -> Unit = {}
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val clipboardManager = LocalClipboardManager.current
    val isDarkState = LocalIsDarkTheme.current
    var showLogoutDialog by rememberSaveable { mutableStateOf(false) }

    // ✨ 1. ENTRADA ESCALONADA SUAVE
    val isPreview = LocalInspectionMode.current
    var isEntered by remember { mutableStateOf(isPreview) }
    LaunchedEffect(Unit) {
        isEntered = true
    }

    // ✨ 2. PULSO DE VIDA SUTIL PARA EL ESTADO OPERATIVO ("ACTIVO")
    val infiniteTransition = rememberInfiniteTransition(label = "statusPulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    // ✨ 3. CONTROLADOR DE SCROLL
    val listState = rememberLazyListState()
    val scrollOffset by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex == 0) {
                listState.firstVisibleItemScrollOffset.toFloat()
            } else 400f
        }
    }
    val avatarScale = (1f - (scrollOffset / 700f)).coerceIn(0.85f, 1f)
    val headerAlpha = (1f - (scrollOffset / 500f)).coerceIn(0.5f, 1f)

    val configuration = LocalConfiguration.current
    val screenWidth = configuration.screenWidthDp.dp
    val screenHeight = configuration.screenHeightDp.dp
    // Regla de Oro Adaptativa: Dos paneles solo si el ancho es amplio Y la altura no es compacta
    val isWideScreen = screenWidth >= 600.dp && screenHeight >= 480.dp
    val isExpanded = screenWidth >= 840.dp

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        "MI PERFIL",
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.onSurface,
                        letterSpacing = 1.sp
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = DelisaRed)
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.TopCenter
        ) {
            if (!isWideScreen) {
                // 📱 MODO TELÉFONO VERTICAL (< 600dp): 1 Columna con scroll suave y parallax
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    contentPadding = PaddingValues(bottom = 36.dp)
                ) {
                    item {
                        AnimatedVisibility(
                            visible = isEntered,
                            enter = fadeIn(tween(400)) + scaleIn(spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow), initialScale = 0.90f)
                        ) {
                            ProfileIdentityCard(
                                user = user,
                                isDarkState = isDarkState,
                                pulseAlpha = pulseAlpha,
                                avatarScale = avatarScale,
                                headerAlpha = headerAlpha,
                                isCardStyle = false
                            )
                        }
                    }

                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            // GRUPO 1: DATOS DE OPERACIÓN
                            AnimatedVisibility(
                                visible = isEntered,
                                enter = fadeIn(tween(400, delayMillis = 60)) + slideInVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) { it / 3 }
                            ) {
                                OperationDataCards(user = user)
                            }

                            // GRUPO 2: IDENTIFICACIÓN
                            AnimatedVisibility(
                                visible = isEntered,
                                enter = fadeIn(tween(400, delayMillis = 120)) + slideInVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) { it / 3 }
                            ) {
                                IdentificationCards(
                                    user = user,
                                    context = context,
                                    haptic = haptic,
                                    clipboardManager = clipboardManager
                                )
                            }

                            // GRUPO 3: PERSONALIZACIÓN
                            AnimatedVisibility(
                                visible = isEntered,
                                enter = fadeIn(tween(400, delayMillis = 180)) + slideInVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) { it / 3 }
                            ) {
                                PersonalizationCard(context = context)
                            }

                            // GRUPO 4: CUENTA (CERRAR SESIÓN)
                            AnimatedVisibility(
                                visible = isEntered,
                                enter = fadeIn(tween(400, delayMillis = 240)) + slideInVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) { it / 3 }
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(
                                        "Cuenta",
                                        fontWeight = FontWeight.Black,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(start = 4.dp, top = 6.dp)
                                    )
                                    LogoutButtonCard(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            showLogoutDialog = true
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                // 💻 MODO TABLET / HORIZONTAL (>= 600dp):
                // Layout Dual Adaptativo (Split-Pane) con ancho máximo ergonómico centrado
                val rightScrollState = rememberScrollState()

                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .widthIn(max = 1140.dp)
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    // 📌 PANEL IZQUIERDO: Tarjeta Héroe de Identidad fija con botón de Salir
                    AnimatedVisibility(
                        visible = isEntered,
                        enter = fadeIn(tween(400)) + slideInHorizontally(spring(stiffness = 400f)) { -it / 3 },
                        modifier = Modifier
                            .weight(if (isExpanded) 0.38f else 0.42f)
                            .fillMaxHeight()
                    ) {
                        ProfileIdentityCard(
                            user = user,
                            isDarkState = isDarkState,
                            pulseAlpha = pulseAlpha,
                            isCardStyle = true,
                            showLogoutInside = true,
                            onLogoutClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                showLogoutDialog = true
                            },
                            modifier = Modifier.fillMaxHeight()
                        )
                    }

                    // 📌 PANEL DERECHO: Tarjetas de Configuración y Datos con Scroll
                    AnimatedVisibility(
                        visible = isEntered,
                        enter = fadeIn(tween(400, delayMillis = 100)) + slideInHorizontally(spring(stiffness = 400f)) { it / 3 },
                        modifier = Modifier
                            .weight(if (isExpanded) 0.62f else 0.58f)
                            .fillMaxHeight()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rightScrollState),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            OperationDataCards(user = user, isTwoColumns = isExpanded)
                            IdentificationCards(
                                user = user,
                                context = context,
                                haptic = haptic,
                                clipboardManager = clipboardManager,
                                isTwoColumns = isExpanded
                            )
                            PersonalizationCard(context = context)
                            Spacer(Modifier.height(16.dp))
                        }
                    }
                }
            }
        }
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            icon = {
                Icon(Icons.AutoMirrored.Filled.Logout, null, tint = DelisaRed, modifier = Modifier.size(32.dp))
            },
            title = {
                Text("¿Cerrar sesión?", fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
            },
            text = {
                Text(
                    "Se cerrará la sesión de este usuario en el dispositivo. Asegúrate de haber terminado tus operaciones del día.",
                    textAlign = TextAlign.Center,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { showLogoutDialog = false },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Text(
                            "CANCELAR",
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    Button(
                        onClick = {
                            showLogoutDialog = false
                            onLogout()
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp)
                    ) {
                        Text(
                            "CERRAR SESIÓN",
                            fontWeight = FontWeight.Black,
                            fontSize = 11.sp,
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                }
            },
            dismissButton = null,
            shape = RoundedCornerShape(24.dp)
        )
    }
}

/**
 * Tarjeta de Identidad (Avatar, Nombre y Estatus)
 * Adaptable como Header vertical en teléfono o como Tarjeta Héroe fija en Tablet.
 */
@Composable
fun ProfileIdentityCard(
    user: UsuarioEntity?,
    isDarkState: Boolean,
    pulseAlpha: Float,
    modifier: Modifier = Modifier,
    avatarScale: Float = 1f,
    headerAlpha: Float = 1f,
    isCardStyle: Boolean = false,
    showLogoutInside: Boolean = false,
    onLogoutClick: () -> Unit = {}
) {
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    // ✨ MICRO-ANIMACIONES AL TOCAR LA FOTO (TOTALMENTE ESTABLES EN LAYOUT)
    val avatarTapScale = remember { Animatable(1f) }
    val auraPulse = remember { Animatable(0f) }
    val borderSweep = remember { Animatable(0f) }

    val triggerAvatarTap = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        coroutineScope.launch {
            // 1. Compresión elástica inmediata y rebote suave en su propio eje (sin alterar layout)
            launch {
                avatarTapScale.animateTo(0.92f, tween(90, easing = FastOutSlowInEasing))
                avatarTapScale.animateTo(
                    1f,
                    spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow)
                )
            }
            // 2. Onda expansiva de aura / escaneo de identidad
            launch {
                auraPulse.snapTo(0f)
                auraPulse.animateTo(1f, tween(650, easing = FastOutSlowInEasing))
            }
            // 3. Rotación de destello dinámico en el borde
            launch {
                borderSweep.snapTo(0f)
                borderSweep.animateTo(360f, tween(750, easing = FastOutSlowInEasing))
            }
        }
    }

    val avatarSize = if (isCardStyle) 140.dp else 134.dp

    val cardContent = @Composable {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(if (isCardStyle) 24.dp else 0.dp)
        ) {
            // Contenedor con tamaño FIJO (avatarSize): garantiza 0 desplazamiento de los textos inferiores
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(avatarSize)
            ) {
                // 🌟 ONDA 1: AURA RADIAL EXPANSIVA (matchParentSize no afecta las medidas del padre)
                if (auraPulse.value > 0f && auraPulse.value < 1f) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .graphicsLayer {
                                scaleX = 1f + (auraPulse.value * 0.30f)
                                scaleY = 1f + (auraPulse.value * 0.30f)
                                alpha = (1f - auraPulse.value) * 0.75f
                            }
                            .border(
                                width = 2.dp,
                                color = DelisaRed,
                                shape = CircleShape
                            )
                    )
                }

                // 🌟 ONDA 2: ECO DE ENERGÍA SUTIL
                if (auraPulse.value > 0.15f && auraPulse.value < 1f) {
                    val secondaryProgress = ((auraPulse.value - 0.15f) / 0.85f).coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .graphicsLayer {
                                scaleX = 1f + (secondaryProgress * 0.45f)
                                scaleY = 1f + (secondaryProgress * 0.45f)
                                alpha = (1f - secondaryProgress) * 0.40f
                            }
                            .border(
                                width = 1.5.dp,
                                color = DelisaRed.copy(alpha = 0.5f),
                                shape = CircleShape
                            )
                    )
                }

                // 📸 FOTO DE PERFIL CON REBOTE TÁCTIL Y BORDE DINÁMICO
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = if (isCardStyle) 12.dp else 8.dp,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = avatarScale * avatarTapScale.value
                            scaleY = avatarScale * avatarTapScale.value
                        }
                        .then(
                            if (borderSweep.value > 0f && borderSweep.value < 360f) {
                                Modifier.border(
                                    width = 3.5.dp,
                                    brush = Brush.sweepGradient(
                                        listOf(
                                            DelisaRed,
                                            Color(0xFFFF8A80),
                                            DelisaRed.copy(alpha = 0.2f),
                                            DelisaRed
                                        )
                                    ),
                                    shape = CircleShape
                                )
                            } else {
                                Modifier.border(3.dp, DelisaRed.copy(alpha = 0.18f), CircleShape)
                            }
                        )
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(bounded = false, radius = avatarSize / 2, color = DelisaRed),
                            onClick = { triggerAvatarTap() }
                        )
                ) {
                    Box(Modifier.padding(5.dp)) {
                        val fotoSource = remember(user?.localPhotoPath, user?.photoUrl) {
                            val localPath = user?.localPhotoPath
                            val url = user?.photoUrl
                            if (!localPath.isNullOrEmpty()) {
                                val f = File(localPath)
                                if (f.exists()) f else url
                            } else {
                                url
                            }
                        }

                        AsyncImage(
                            model = ImageRequest.Builder(LocalContext.current)
                                .data(fotoSource)
                                .crossfade(200)
                                .placeholder(R.drawable.repartidor)
                                .error(R.drawable.repartidor)
                                .diskCachePolicy(CachePolicy.ENABLED)
                                .memoryCachePolicy(CachePolicy.ENABLED)
                                .build(),
                            placeholder = painterResource(R.drawable.repartidor),
                            error = painterResource(R.drawable.repartidor),
                            contentDescription = "Foto de perfil",
                            modifier = Modifier.fillMaxSize().clip(CircleShape),
                            contentScale = ContentScale.Crop
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            Text(
                text = user?.nombre ?: "Cargando...",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Black,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )

            // 🟢 BADGE ACTIVO/INACTIVO CON PULSO DE VIDA ESTABLE (Sin movimiento de tamaño)
            val esActivo = user?.activo == true
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (esActivo) {
                    Color(0xFF2E7D32).copy(alpha = if (isDarkState) 0.22f else 0.12f)
                } else {
                    Color(0xFFC62828).copy(alpha = if (isDarkState) 0.22f else 0.12f)
                },
                border = BorderStroke(
                    width = 1.dp,
                    color = if (esActivo) Color(0xFF81C784).copy(alpha = pulseAlpha) else Color(0xFFE57373).copy(alpha = 0.5f)
                ),
                modifier = Modifier
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = if (esActivo) Color(0xFF81C784) else Color(0xFFE57373)),
                        onClick = { triggerAvatarTap() }
                    )
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                if (esActivo) Color(0xFF4CAF50).copy(alpha = pulseAlpha)
                                else Color(0xFFE57373)
                            )
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (esActivo) "ACTIVO" else "INACTIVO",
                        color = if (esActivo) {
                            if (isDarkState) Color(0xFF81C784) else Color(0xFF2E7D32)
                        } else {
                            if (isDarkState) Color(0xFFE57373) else Color(0xFFC62828)
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.5.sp
                    )
                }
            }

            if (showLogoutInside) {
                Spacer(Modifier.weight(1f))
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                    modifier = Modifier.padding(vertical = 20.dp)
                )
                LogoutButtonCard(onClick = onLogoutClick)
            }
        }
    }

    if (isCardStyle) {
        Card(
            modifier = modifier
                .fillMaxWidth()
                .shadow(4.dp, RoundedCornerShape(28.dp)),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            cardContent()
        }
    } else {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = headerAlpha }
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.surface,
                            MaterialTheme.colorScheme.background
                        )
                    )
                )
                .padding(vertical = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            cardContent()
        }
    }
}

@Composable
fun OperationDataCards(
    user: UsuarioEntity?,
    isTwoColumns: Boolean = false
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Datos de Operación (Toca para ver o copiar)",
            fontWeight = FontWeight.Black,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp)
        )
        if (isTwoColumns) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(Modifier.weight(1f)) {
                    InfoFieldCard(
                        label = "Puesto",
                        value = user?.puestoTrabajo ?: "---",
                        icon = Icons.Default.SupervisorAccount,
                        onClick = {
                            val puesto = user?.puestoTrabajo ?: ""
                            if (puesto.isNotEmpty() && puesto != "---") {
                                clipboardManager.setText(AnnotatedString(puesto))
                                Toast.makeText(context, "Puesto: $puesto (copiado)", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                }
                Box(Modifier.weight(1f)) {
                    InfoFieldCard(
                        label = "Ruta",
                        value = user?.ultimaRutaNombre ?: "Sin ruta",
                        icon = Icons.Default.Route,
                        onClick = {
                            val ruta = user?.ultimaRutaNombre ?: ""
                            if (ruta.isNotEmpty() && ruta != "Sin ruta") {
                                clipboardManager.setText(AnnotatedString(ruta))
                                Toast.makeText(context, "Ruta: $ruta (copiada)", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                }
            }
            InfoFieldCard(
                label = "Almacén",
                value = user?.ultimoAlmacenNombre ?: "Sin almacén",
                icon = Icons.Default.Storefront,
                onClick = {
                    val alm = user?.ultimoAlmacenNombre ?: ""
                    if (alm.isNotEmpty() && alm != "Sin almacén") {
                        clipboardManager.setText(AnnotatedString(alm))
                        Toast.makeText(context, "Almacén: $alm (copiado)", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        } else {
            InfoFieldCard(
                label = "Puesto",
                value = user?.puestoTrabajo ?: "---",
                icon = Icons.Default.SupervisorAccount,
                onClick = {
                    val puesto = user?.puestoTrabajo ?: ""
                    if (puesto.isNotEmpty() && puesto != "---") {
                        clipboardManager.setText(AnnotatedString(puesto))
                        Toast.makeText(context, "Puesto: $puesto (copiado)", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            InfoFieldCard(
                label = "Ruta",
                value = user?.ultimaRutaNombre ?: "Sin ruta",
                icon = Icons.Default.Route,
                onClick = {
                    val ruta = user?.ultimaRutaNombre ?: ""
                    if (ruta.isNotEmpty() && ruta != "Sin ruta") {
                        clipboardManager.setText(AnnotatedString(ruta))
                        Toast.makeText(context, "Ruta: $ruta (copiada)", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            InfoFieldCard(
                label = "Almacén",
                value = user?.ultimoAlmacenNombre ?: "Sin almacén",
                icon = Icons.Default.Storefront,
                onClick = {
                    val alm = user?.ultimoAlmacenNombre ?: ""
                    if (alm.isNotEmpty() && alm != "Sin almacén") {
                        clipboardManager.setText(AnnotatedString(alm))
                        Toast.makeText(context, "Almacén: $alm (copiado)", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
    }
}

@Composable
fun IdentificationCards(
    user: UsuarioEntity?,
    context: android.content.Context,
    haptic: androidx.compose.ui.hapticfeedback.HapticFeedback,
    clipboardManager: androidx.compose.ui.platform.ClipboardManager,
    isTwoColumns: Boolean = false
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Identificación (Toca para copiar)",
            fontWeight = FontWeight.Black,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp)
        )
        if (isTwoColumns) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(Modifier.weight(1f)) {
                    InfoFieldCard(
                        label = "Licencia",
                        value = user?.licenciaConducir ?: "No disponible",
                        icon = Icons.Default.Badge,
                        showCopyIcon = true,
                        onClick = {
                            val lic = user?.licenciaConducir ?: ""
                            if (lic.isNotEmpty() && lic != "No disponible") {
                                clipboardManager.setText(AnnotatedString(lic))
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                Toast.makeText(context, "Licencia copiada al portapapeles", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                }
                Box(Modifier.weight(1f)) {
                    InfoFieldCard(
                        label = "Email",
                        value = user?.email ?: "---",
                        icon = Icons.Default.Email,
                        showCopyIcon = true,
                        onClick = {
                            val em = user?.email ?: ""
                            if (em.isNotEmpty() && em != "---") {
                                clipboardManager.setText(AnnotatedString(em))
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                Toast.makeText(context, "Correo copiado al portapapeles", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                }
            }
        } else {
            InfoFieldCard(
                label = "Licencia",
                value = user?.licenciaConducir ?: "No disponible",
                icon = Icons.Default.Badge,
                showCopyIcon = true,
                onClick = {
                    val lic = user?.licenciaConducir ?: ""
                    if (lic.isNotEmpty() && lic != "No disponible") {
                        clipboardManager.setText(AnnotatedString(lic))
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        Toast.makeText(context, "Licencia copiada al portapapeles", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            InfoFieldCard(
                label = "Email",
                value = user?.email ?: "---",
                icon = Icons.Default.Email,
                showCopyIcon = true,
                onClick = {
                    val em = user?.email ?: ""
                    if (em.isNotEmpty() && em != "---") {
                        clipboardManager.setText(AnnotatedString(em))
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        Toast.makeText(context, "Correo copiado al portapapeles", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
    }
}

@Composable
fun PersonalizationCard(context: android.content.Context) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Personalización",
            fontWeight = FontWeight.Black,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp)
        )
        ThemeSelectorCard(
            currentSelection = ThemeConfig.isDarkTheme.value,
            onSelectionChange = { ThemeConfig.saveTheme(context, it) }
        )
    }
}

@Composable
fun LogoutButtonCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val logoutInteraction = remember { MutableInteractionSource() }
    val isPressedLogout by logoutInteraction.collectIsPressedAsState()
    val logoutScale by animateFloatAsState(
        targetValue = if (isPressedLogout) 0.97f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "logoutScale"
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = logoutScale
                scaleY = logoutScale
            }
            .shadow(if (isPressedLogout) 1.dp else 3.dp, RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = logoutInteraction,
                    indication = ripple(color = DelisaRed.copy(alpha = 0.15f)),
                    onClick = onClick
                )
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = DelisaRed.copy(alpha = 0.1f),
                modifier = Modifier.size(42.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Logout,
                    contentDescription = "Cerrar Sesión",
                    tint = DelisaRed,
                    modifier = Modifier.padding(11.dp)
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "CERRAR SESIÓN",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Black,
                    color = DelisaRed,
                    letterSpacing = 0.5.sp
                )
                Text(
                    "Salir de la cuenta en este dispositivo",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.ArrowForwardIos,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
fun ThemeSelectorCard(
    currentSelection: Boolean?,
    onSelectionChange: (Boolean?) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(4.dp, RoundedCornerShape(24.dp)),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = DelisaRed.copy(alpha = 0.1f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(Icons.Default.Palette, null, tint = DelisaRed, modifier = Modifier.padding(8.dp))
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    "APARIENCIA VISUAL",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    letterSpacing = 1.sp
                )
            }
            
            Spacer(Modifier.height(16.dp))

            // Selector de 3 estados: [ Claro | Auto | Oscuro ]
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .background(MaterialTheme.colorScheme.background, CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), CircleShape)
                    .padding(4.dp)
            ) {
                val density = androidx.compose.ui.platform.LocalDensity.current
                var width by remember { mutableStateOf(0.dp) }
                
                Box(Modifier.fillMaxSize().onGloballyPositioned { width = with(density) { it.size.width.toDp() } }) {
                    val segmentWidth = width / 3
                    val targetOffset = when (currentSelection) {
                        false -> 0.dp
                        null -> segmentWidth
                        true -> segmentWidth * 2
                    }
                    val animatedOffset by animateDpAsState(
                        targetValue = targetOffset,
                        animationSpec = spring(dampingRatio = 0.8f, stiffness = 500f),
                        label = "themeSliderOffset"
                    )

                    Box(
                        modifier = Modifier
                            .offset(x = animatedOffset)
                            .width(segmentWidth)
                            .fillMaxHeight()
                            .background(DelisaRed, CircleShape)
                            .shadow(4.dp, CircleShape)
                    )

                    // Iconos y Etiquetas
                    Row(Modifier.fillMaxSize()) {
                        ThemeOption(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Default.LightMode,
                            label = "CLARO",
                            isSelected = currentSelection == false,
                            onClick = { onSelectionChange(false) }
                        )
                        ThemeOption(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Default.BrightnessAuto,
                            label = "AUTO",
                            isSelected = currentSelection == null,
                            onClick = { onSelectionChange(null) }
                        )
                        ThemeOption(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Default.DarkMode,
                            label = "OSCURO",
                            isSelected = currentSelection == true,
                            onClick = { onSelectionChange(true) }
                        )
                    }
                }
            }
            
            val description = when (currentSelection) {
                false -> "Modo claro fijo."
                true -> "Modo oscuro fijo."
                null -> if (ThemeConfig.hasLightSensor.value) {
                    "Automático estabilizado según la luz ambiental."
                } else {
                    "Automático según el tema del sistema."
                }
            }
            Text(
                text = description,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, start = 8.dp),
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
fun ThemeOption(
    modifier: Modifier,
    icon: ImageVector,
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val contentColor by animateColorAsState(
        targetValue = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(250),
        label = "optionContentColor"
    )

    // ✨ REBOTE ELÁSTICO EN EL ICONO AL SER SELECCIONADO
    val iconScale by animateFloatAsState(
        targetValue = if (isSelected) 1.20f else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "optionIconScale"
    )

    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                icon,
                null,
                modifier = Modifier
                    .size(16.dp)
                    .graphicsLayer {
                        scaleX = iconScale
                        scaleY = iconScale
                    },
                tint = contentColor
            )
            Spacer(Modifier.width(4.dp))
            Text(label, fontSize = 9.sp, fontWeight = FontWeight.Black, color = contentColor)
        }
    }
}

@Composable
fun InfoFieldCard(
    label: String,
    value: String,
    icon: ImageVector,
    showCopyIcon: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    // ✨ MICRO-INTERACCIONES DINÁMICAS EN CLICK
    val iconScale = remember { Animatable(1f) }
    val iconRotation = remember { Animatable(0f) }
    val cardHighlight = remember { Animatable(0f) }

    val triggerCardAction: () -> Unit = {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        coroutineScope.launch {
            // 1. Pop & tilt elástico en el icono
            launch {
                iconScale.animateTo(1.24f, tween(90, easing = FastOutSlowInEasing))
                iconScale.animateTo(
                    1f,
                    spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow)
                )
            }
            launch {
                iconRotation.animateTo(-12f, tween(90, easing = FastOutSlowInEasing))
                iconRotation.animateTo(
                    0f,
                    spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow)
                )
            }
            // 2. Destello sutil en el borde de la tarjeta
            launch {
                cardHighlight.snapTo(1f)
                cardHighlight.animateTo(0f, tween(400, easing = LinearOutSlowInEasing))
            }
        }
        onClick?.invoke()
    }

    // ✨ REBOTE TÁCTIL DE LA TARJETA COMPLETA
    val cardScale by animateFloatAsState(
        targetValue = if (isPressed) 0.965f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "fieldCardScale"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
            }
            .then(
                if (cardHighlight.value > 0f) {
                    Modifier.border(
                        width = 1.5.dp,
                        color = DelisaRed.copy(alpha = cardHighlight.value * 0.45f),
                        shape = RoundedCornerShape(18.dp)
                    )
                } else Modifier
            )
            .shadow(if (isPressed) 1.dp else 2.dp, RoundedCornerShape(18.dp))
            .clip(RoundedCornerShape(18.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = DelisaRed.copy(alpha = 0.14f)),
                onClick = triggerCardAction
            ),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = DelisaRed.copy(alpha = if (cardHighlight.value > 0f) 0.16f else 0.08f),
                modifier = Modifier
                    .size(40.dp)
                    .graphicsLayer {
                        scaleX = iconScale.value
                        scaleY = iconScale.value
                        rotationZ = iconRotation.value
                    }
            ) {
                Icon(icon, null, tint = DelisaRed, modifier = Modifier.padding(10.dp))
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = label.uppercase(),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    letterSpacing = 0.5.sp
                )
                Text(
                    text = value,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 14.sp
                )
            }
            if (showCopyIcon) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = "Copiar",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Preview(name = "Teléfono Vertical", showBackground = true)
@Preview(name = "Teléfono Horizontal", device = "spec:parent=pixel_5,orientation=landscape", showBackground = true)
@Preview(name = "Tablet", device = "spec:width=1280dp,height=800dp,dpi=240", showBackground = true)
@Composable
fun PerfilUsuarioPreview() {
    DeliveryTheme {
        PerfilDeUsuarioContent(
            user = UsuarioEntity(
                uid = "1",
                nombre = "Lizeth Vanessa Flores",
                puestoTrabajo = "Gerente General",
                licenciaConducir = "B-8492049",
                email = "vanessa@delisabotanas.com",
                activo = true,
                ultimaRutaNombre = "Ruta Norte 01",
                ultimoAlmacenNombre = "Almacén Central"
            ),
            onBack = {}
        )
    }
}
