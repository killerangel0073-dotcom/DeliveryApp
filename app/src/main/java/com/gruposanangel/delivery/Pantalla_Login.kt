package com.gruposanangel.delivery

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gruposanangel.delivery.data.AppDatabase
import com.gruposanangel.delivery.data.FirebaseDataSource
import com.gruposanangel.delivery.ui.screens.LoginViewModel
import com.gruposanangel.delivery.ui.screens.LoginViewModelFactory
import com.gruposanangel.delivery.ui.theme.*
import kotlinx.coroutines.delay
import java.util.Calendar

@Composable
fun PantallaLoginPro(onLoginSuccess: () -> Unit) {
    val context = LocalContext.current
    val db = AppDatabase.getDatabase(context)
    val firebaseDataSource = FirebaseDataSource()
    val repoUsuario = RepositoryUsuario(firebaseDataSource, db.usuarioDao())

    val viewModel: LoginViewModel = viewModel(
        factory = LoginViewModelFactory(repoUsuario),
    )

    // 🔄 Al volver a la pantalla de login tras cerrar sesión, limpiar estado residual del ViewModel
    // (el ViewModel vive ligado a MainActivity y puede conservar loginSuccess = true de la sesión anterior)
    remember(viewModel) {
        viewModel.resetSiSesionCerrada()
        true
    }
    DisposableEffect(viewModel) {
        onDispose {
            viewModel.resetSiSesionCerrada()
        }
    }

    val uiState by viewModel.uiState.collectAsState()

    val isDark = ThemeConfig.isActuallyDark

    DeliveryTheme(darkTheme = isDark) {
        PantallaLoginProContent(
            isLoading = uiState.isLoading,
            errorMessage = uiState.errorMessage,
            onLoginClick = { em, pass -> viewModel.login(context, em.trim(), pass) },
            onLoginSuccess = {
                viewModel.consumeLoginSuccess()
                onLoginSuccess()
            },
            loginSuccessSignal = uiState.loginSuccess,
            onClearError = { viewModel.clearError() },
        )
    }
}

@Composable
fun PantallaLoginProContent(
    isLoading: Boolean,
    errorMessage: String?,
    onLoginClick: (String, String) -> Unit,
    onLoginSuccess: () -> Unit,
    loginSuccessSignal: Boolean,
    onClearError: () -> Unit = {},
) {
    val isDark = LocalIsDarkTheme.current
    val isPreview = LocalInspectionMode.current
    val haptic = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    // Entrada coreografiada (en Preview inicia visible de inmediato)
    var showLogo by remember { mutableStateOf(isPreview) }
    var showBrand by remember { mutableStateOf(isPreview) }
    var showCard by remember { mutableStateOf(isPreview) }
    var showFooter by remember { mutableStateOf(isPreview) }

    LaunchedEffect(Unit) {
        if (!isPreview) {
            showLogo = true
            delay(110)
            showBrand = true
            delay(130)
            showCard = true
            delay(160)
            showFooter = true
        }
    }

    LaunchedEffect(loginSuccessSignal) {
        if (loginSuccessSignal) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onLoginSuccess()
        }
    }

    // Sacudida sutil de la tarjeta cuando hay un error de inicio de sesión
    val shakeOffsetX = remember { Animatable(0f) }
    LaunchedEffect(errorMessage) {
        if (errorMessage != null) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            val keyframes = listOf(-12f, 12f, -9f, 9f, -5f, 5f, 0f)
            keyframes.forEach { target ->
                shakeOffsetX.animateTo(
                    targetValue = target,
                    animationSpec = tween(durationMillis = 48, easing = LinearEasing)
                )
            }
        }
    }

    // 🔹 Animaciones ambientales continuas (Ken Burns del mapa + halo del logo + brillo del botón)
    val infiniteTransition = rememberInfiniteTransition(label = "loginAmbient")
    val bgScale by infiniteTransition.animateFloat(
        initialValue = 1.05f,
        targetValue = 1.13f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bgKenBurnsScale"
    )
    val bgDriftX by infiniteTransition.animateFloat(
        initialValue = -14f,
        targetValue = 14f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 19000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bgKenBurnsDrift"
    )
    val logoGlowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.24f,
        targetValue = 0.52f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "logoGlowAlpha"
    )
    val sheenProgress by infiniteTransition.animateFloat(
        initialValue = -0.5f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, delayMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "loginBtnSheen"
    )
    // ✨ Haz de luz giratorio alrededor de la tarjeta mientras carga (estilo Gemini / Delisa)
    val beamAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1650, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "loginCardBeamAngle"
    )
    val verifyingTextAlpha by infiniteTransition.animateFloat(
        initialValue = 0.68f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "verifyingTextAlpha"
    )

    val loginBeamColors = remember {
        listOf(
            Color.Transparent,
            DelisaRed.copy(alpha = 0.30f),
            DelisaRed,
            Color(0xFFFF5252),
            Color(0xFFFFB74D), // Núcleo luminoso cálido
            Color.White.copy(alpha = 0.92f),
            Color(0xFFFF5252),
            DelisaRed,
            DelisaRed.copy(alpha = 0.25f),
            Color.Transparent,
            Color.Transparent,
            Color.Transparent
        )
    }

    // 🔹 Estado visual de la tarjeta (100% opaca para que el haz de luz quede exclusivamente en el borde)
    val cardContainerColor = if (isDark) Color(0xFF14161B) else Color(0xFFFDFDFE)
    val cardIdleBorderColor = if (isDark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.72f)
    val cardTitleColor = if (isDark) Color.White else Color(0xFF1A1C1E)
    val cardSubtitleColor = if (isDark) Color.White.copy(alpha = 0.65f) else Color(0xFF5F6368)

    val fieldFocusedBg = if (isDark) Color.White.copy(alpha = 0.08f) else Color(0xFFF9FAFB)
    val fieldUnfocusedBg = if (isDark) Color.White.copy(alpha = 0.04f) else Color(0xFFF3F4F6)
    val fieldUnfocusedBorder = if (isDark) Color.White.copy(alpha = 0.16f) else Color(0xFFDADCE0)
    val fieldTextColor = if (isDark) Color.White else Color(0xFF1A1C1E)
    val fieldLabelColor = if (isDark) Color.White.copy(alpha = 0.65f) else Color(0xFF5F6368)

    val submitLogin = {
        if (!isLoading && !loginSuccessSignal) {
            keyboardController?.hide()
            focusManager.clearFocus()
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onLoginClick(email, password)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 🔹 FONDO CINEMÁTICO CON EFECTO KEN BURNS
        Image(
            painter = painterResource(R.drawable.fondo_mapa),
            contentDescription = null,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = bgScale
                    scaleY = bgScale
                    translationX = bgDriftX
                },
            contentScale = ContentScale.Crop
        )

        // 🔹 VIÑETA DE PROFUNDIDAD + TOQUE AMBIENTAL ROJO DELISA
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color(0xFF0A0B0F).copy(alpha = 0.62f),
                            0.42f to Color(0xFF0E0F14).copy(alpha = 0.72f),
                            1.0f to Color(0xFF08090C).copy(alpha = 0.90f)
                        )
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to DelisaRed.copy(alpha = 0.22f),
                            0.55f to DelisaRed.copy(alpha = 0.06f),
                            1.0f to Color.Transparent
                        ),
                        center = Offset(540f, 420f),
                        radius = 780f
                    )
                )
        )

        // Bloqueo táctil mientras autentica
        if (isLoading || loginSuccessSignal) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(10f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // 🔹 LOGO CON HALO RESPIRATORIO
            AnimatedVisibility(
                visible = showLogo,
                enter = fadeIn(tween(420)) + scaleIn(
                    initialScale = 0.78f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessLow
                    )
                )
            ) {
                Box(
                    modifier = Modifier
                        .size(164.dp)
                        .drawBehind {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colorStops = arrayOf(
                                        0.0f to DelisaRed.copy(alpha = logoGlowAlpha),
                                        0.55f to DelisaRed.copy(alpha = logoGlowAlpha * 0.28f),
                                        1.0f to Color.Transparent
                                    ),
                                    center = center,
                                    radius = size.minDimension * 0.62f
                                ),
                                radius = size.minDimension * 0.62f
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.logo),
                        contentDescription = "Logo Delisa",
                        modifier = Modifier.size(144.dp),
                        contentScale = ContentScale.Fit
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // 🔹 IDENTIDAD DE MARCA
            AnimatedVisibility(
                visible = showBrand,
                enter = fadeIn(tween(380)) + slideInVertically(tween(380)) { it / 3 }
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "DELISA BOTANAS",
                        color = Color.White,
                        fontSize = 27.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.4.sp
                    )

                    Surface(
                        color = Color.White.copy(alpha = 0.11f),
                        shape = RoundedCornerShape(99.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(DelisaRed)
                            )
                            Text(
                                text = "SISTEMA DE GESTIÓN LOGÍSTICA",
                                color = Color.White.copy(alpha = 0.90f),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.6.sp
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(26.dp))

            // 🔹 TARJETA PRINCIPAL DE ACCESO CON HAZ DE LUZ EN EL BORDE AL CARGAR
            val isAuthenticating = isLoading || loginSuccessSignal
            val loadingBeamAlpha by animateFloatAsState(
                targetValue = if (isAuthenticating) 1f else 0f,
                animationSpec = tween(260),
                label = "loadingBeamAlpha"
            )
            val cardFramePadding by animateDpAsState(
                targetValue = if (isAuthenticating) 2.5.dp else 1.dp,
                animationSpec = tween(240),
                label = "cardFramePadding"
            )
            val cardFrameBaseColor by animateColorAsState(
                targetValue = if (isAuthenticating) DelisaRed.copy(alpha = 0.28f) else cardIdleBorderColor,
                animationSpec = tween(260),
                label = "cardFrameBaseColor"
            )
            val cardShadowTint by animateColorAsState(
                targetValue = if (isAuthenticating) DelisaRed.copy(alpha = 0.60f) else Color.Black.copy(alpha = 0.45f),
                animationSpec = tween(260),
                label = "cardShadowTint"
            )
            val cardShadowElevation by animateDpAsState(
                targetValue = if (isAuthenticating) 22.dp else 16.dp,
                animationSpec = tween(260),
                label = "cardShadowElevation"
            )

            AnimatedVisibility(
                visible = showCard,
                enter = fadeIn(tween(420)) + slideInVertically(
                    animationSpec = spring(
                        dampingRatio = 0.78f,
                        stiffness = Spring.StiffnessMediumLow
                    ),
                    initialOffsetY = { it / 4 }
                )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { translationX = shakeOffsetX.value }
                        .shadow(
                            elevation = cardShadowElevation,
                            shape = RoundedCornerShape(28.dp),
                            ambientColor = cardShadowTint,
                            spotColor = cardShadowTint
                        )
                        .clip(RoundedCornerShape(28.dp))
                        .background(cardFrameBaseColor)
                ) {
                    // Capa giratoria de luz viva alrededor del borde durante la carga
                    if (loadingBeamAlpha > 0.01f) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .graphicsLayer {
                                    alpha = loadingBeamAlpha
                                    rotationZ = beamAngle
                                    scaleX = 2.6f
                                    scaleY = 2.6f
                                }
                                .background(Brush.sweepGradient(loginBeamColors))
                        )
                    }

                    // Tarjeta interior limpia que deja visible únicamente el marco luminoso de 2.5dp
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(cardFramePadding),
                        shape = RoundedCornerShape(26.dp),
                        color = cardContainerColor
                    ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 22.dp, vertical = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // Encabezado del formulario
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "Iniciar Sesión",
                                color = cardTitleColor,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Black
                            )
                            Text(
                                text = "Ingresa tus credenciales para acceder a tu operación",
                                color = cardSubtitleColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        // CAMPO EMAIL
                        val emailInteraction = remember { MutableInteractionSource() }
                        val emailFocused by emailInteraction.collectIsFocusedAsState()
                        val emailIconTint by animateColorAsState(
                            targetValue = if (emailFocused) DelisaRed else fieldLabelColor,
                            animationSpec = tween(180),
                            label = "emailIconTint"
                        )

                        OutlinedTextField(
                            value = email,
                            onValueChange = {
                                email = it
                                if (errorMessage != null) onClearError()
                            },
                            label = { Text("Usuario / Correo", fontSize = 13.sp) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Email,
                                    contentDescription = null,
                                    tint = emailIconTint,
                                    modifier = Modifier.size(20.dp)
                                )
                            },
                            trailingIcon = {
                                AnimatedVisibility(
                                    visible = email.isNotEmpty() && !isLoading,
                                    enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.7f),
                                    exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.7f)
                                ) {
                                    IconButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            email = ""
                                            if (errorMessage != null) onClearError()
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Limpiar correo",
                                            tint = fieldLabelColor,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            enabled = !isLoading && !loginSuccessSignal,
                            interactionSource = emailInteraction,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Email,
                                imeAction = ImeAction.Next
                            ),
                            keyboardActions = KeyboardActions(
                                onNext = { focusManager.moveFocus(FocusDirection.Down) }
                            ),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = fieldFocusedBg,
                                unfocusedContainerColor = fieldUnfocusedBg,
                                disabledContainerColor = fieldUnfocusedBg,
                                focusedBorderColor = DelisaRed,
                                unfocusedBorderColor = fieldUnfocusedBorder,
                                focusedLabelColor = DelisaRed,
                                unfocusedLabelColor = fieldLabelColor,
                                cursorColor = DelisaRed,
                                focusedTextColor = fieldTextColor,
                                unfocusedTextColor = fieldTextColor
                            )
                        )

                        // CAMPO CONTRASEÑA
                        val passInteraction = remember { MutableInteractionSource() }
                        val passFocused by passInteraction.collectIsFocusedAsState()
                        val passIconTint by animateColorAsState(
                            targetValue = if (passFocused) DelisaRed else fieldLabelColor,
                            animationSpec = tween(180),
                            label = "passIconTint"
                        )

                        OutlinedTextField(
                            value = password,
                            onValueChange = {
                                password = it
                                if (errorMessage != null) onClearError()
                            },
                            label = { Text("Contraseña", fontSize = 13.sp) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = passIconTint,
                                    modifier = Modifier.size(20.dp)
                                )
                            },
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        passwordVisible = !passwordVisible
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                        contentDescription = if (passwordVisible) "Ocultar contraseña" else "Mostrar contraseña",
                                        tint = if (passwordVisible) DelisaRed else fieldLabelColor,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            },
                            singleLine = true,
                            enabled = !isLoading && !loginSuccessSignal,
                            interactionSource = passInteraction,
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = { submitLogin() }
                            ),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = fieldFocusedBg,
                                unfocusedContainerColor = fieldUnfocusedBg,
                                disabledContainerColor = fieldUnfocusedBg,
                                focusedBorderColor = DelisaRed,
                                unfocusedBorderColor = fieldUnfocusedBorder,
                                focusedLabelColor = DelisaRed,
                                unfocusedLabelColor = fieldLabelColor,
                                cursorColor = DelisaRed,
                                focusedTextColor = fieldTextColor,
                                unfocusedTextColor = fieldTextColor
                            )
                        )

                        // BANNER DE ERROR ANIMADO
                        AnimatedVisibility(
                            visible = errorMessage != null,
                            enter = fadeIn(tween(200)) + expandVertically(tween(220)),
                            exit = fadeOut(tween(150)) + shrinkVertically(tween(180))
                        ) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = DelisaRed.copy(alpha = if (isDark) 0.18f else 0.10f),
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, DelisaRed.copy(alpha = 0.45f))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ErrorOutline,
                                        contentDescription = null,
                                        tint = if (isDark) Color(0xFFFF8A80) else DelisaRed,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = errorMessage.orEmpty(),
                                        color = if (isDark) Color(0xFFFFCDD2) else DelisaRed,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(4.dp))

                        // 🚀 BOTÓN PRINCIPAL SIN SPINNER (EL HALO DE LA TARJETA INDICA LA CARGA)
                        val btnInteraction = remember { MutableInteractionSource() }
                        val btnPressed by btnInteraction.collectIsPressedAsState()
                        val isBusy = isLoading || loginSuccessSignal

                        val btnScale by animateFloatAsState(
                            targetValue = if (btnPressed && !isBusy) 0.96f else 1f,
                            animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
                            label = "loginBtnScale"
                        )
                        val btnElevation by animateDpAsState(
                            targetValue = if (btnPressed || isBusy) 3.dp else 9.dp,
                            animationSpec = tween(180),
                            label = "loginBtnElev"
                        )

                        Surface(
                            onClick = { submitLogin() },
                            enabled = !isBusy,
                            interactionSource = btnInteraction,
                            shape = RoundedCornerShape(16.dp),
                            color = DelisaRed,
                            contentColor = Color.White,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .graphicsLayer {
                                    scaleX = btnScale
                                    scaleY = btnScale
                                }
                                .shadow(
                                    elevation = btnElevation,
                                    shape = RoundedCornerShape(16.dp),
                                    ambientColor = DelisaRed.copy(alpha = 0.55f),
                                    spotColor = DelisaRed.copy(alpha = 0.55f)
                                )
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .drawWithContent {
                                        drawContent()
                                        val sheenWidth = size.width * 0.35f
                                        val startX = size.width * sheenProgress
                                        drawRect(
                                            brush = Brush.linearGradient(
                                                colors = listOf(
                                                    Color.Transparent,
                                                    Color.White.copy(alpha = if (isBusy) 0.16f else 0.24f),
                                                    Color.Transparent
                                                ),
                                                start = Offset(startX, 0f),
                                                end = Offset(startX + sheenWidth, size.height)
                                            )
                                        )
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                AnimatedContent(
                                    targetState = isBusy,
                                    transitionSpec = {
                                        (fadeIn(tween(200)) + slideInVertically { -it / 3 })
                                            .togetherWith(fadeOut(tween(150)) + slideOutVertically { it / 3 })
                                    },
                                    label = "loginBtnState"
                                ) { busy ->
                                    if (busy) {
                                        Text(
                                            text = "VERIFICANDO...",
                                            color = Color.White.copy(alpha = verifyingTextAlpha),
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Black,
                                            letterSpacing = 1.4.sp
                                        )
                                    } else {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = "ACCEDER AL SISTEMA",
                                                color = Color.White,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Black,
                                                letterSpacing = 0.9.sp
                                            )
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(18.dp)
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

            Spacer(Modifier.height(24.dp))

            // 🔹 PIE DE MARCA
            AnimatedVisibility(
                visible = showFooter,
                enter = fadeIn(tween(400))
            ) {
                Text(
                    text = "© ${Calendar.getInstance().get(Calendar.YEAR)} Delisa Botanas · Todos los derechos reservados",
                    color = Color.White.copy(alpha = 0.50f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Preview(showBackground = true, showSystemUi = true, name = "Login - Modo Claro")
@Composable
fun PreviewLoginLight() {
    DeliveryTheme(darkTheme = false) {
        PantallaLoginProContent(
            isLoading = false,
            errorMessage = null,
            onLoginClick = { _, _ -> },
            onLoginSuccess = {},
            loginSuccessSignal = false,
        )
    }
}

@Preview(showBackground = true, showSystemUi = true, name = "Login - Modo Oscuro")
@Composable
fun PreviewLoginDark() {
    DeliveryTheme(darkTheme = true) {
        PantallaLoginProContent(
            isLoading = false,
            errorMessage = null,
            onLoginClick = { _, _ -> },
            onLoginSuccess = {},
            loginSuccessSignal = false,
        )
    }
}
