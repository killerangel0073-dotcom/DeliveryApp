package com.gruposanangel.delivery.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.gruposanangel.delivery.R
import com.gruposanangel.delivery.data.FiltroPerfil
import com.gruposanangel.delivery.data.PerfilVenta
import com.gruposanangel.delivery.data.RutaEntity
import com.gruposanangel.delivery.data.UsuarioEntity
import com.gruposanangel.delivery.ui.theme.*
import com.gruposanangel.delivery.utilidades.DialogoSeleccionImagen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun Pantalla_Usuarios_Admin(navController: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vm: UsuariosAdminViewModel = viewModel()
    val uiState by vm.uiState.collectAsState()
    var imgBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var imgFile by remember { mutableStateOf<File?>(null) }

    // Limpiar foto temporal local al cambiar de usuario o volver a modo Nuevo
    LaunchedEffect(uiState.usuarioSeleccionado?.uid, uiState.isNewUserMode) {
        imgBitmap = null
        imgFile = null
    }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            scope.launch {
                val file = createImageFile3(context)
                context.contentResolver.openInputStream(it)?.use { i ->
                    FileOutputStream(file).use { o -> i.copyTo(o) }
                }
                imgFile = file
                imgBitmap = BitmapFactory.decodeFile(file.absolutePath)
            }
        }
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bmp ->
        bmp?.let {
            val file = createImageFile3(context)
            FileOutputStream(file).use { o -> it.compress(Bitmap.CompressFormat.JPEG, 85, o) }
            imgFile = file
            imgBitmap = it
        }
    }

    PantallaUsuariosAdminContent(
        uiState = uiState,
        imgBitmap = imgBitmap,
        onBack = { navController.popBackStack() },
        onUserSelect = { vm.seleccionarUsuario(it) },
        onImageSourceSelected = {
            if (it) cameraLauncher.launch(null) else galleryLauncher.launch("image/*")
        },
        onValidateLicense = {
            val user = uiState.usuarioSeleccionado
            val uid = user?.uid ?: "new_user"
            val uNombre = user?.nombre?.ifBlank { "N" } ?: "N"
            navController.navigate("camara_escaneo_licencia/$uid/$uNombre")
        },
        onValidateINE = {
            val user = uiState.usuarioSeleccionado
            val uid = user?.uid ?: "new_user"
            val uNombre = user?.nombre?.ifBlank { "N" } ?: "N"
            navController.navigate("camara_escaneo_ine/$uid/$uNombre")
        },
        onSave = { n, e, p, a, l, c, pass -> vm.guardarUsuario(n, e, p, a, l, c, imgFile, pass) },
        onDelete = { uid, motivo -> vm.eliminarUsuario(uid, motivo) },
        onRutaSelect = { vm.proponerRuta(it) },
        onRutaClear = { vm.proponerRuta(null) },
        onConfirmRuta = { vm.confirmarPropuestaRuta() },
        onCancelRuta = { vm.cancelarConfirmacionRuta() },
        onClearNombreIA = { vm.clearNombreExtraido() },
        onAgregarPerfil = { vm.agregarPerfil(it) },
        onEliminarPerfil = { vm.eliminarPerfil(it) },
        onActualizarPerfil = { vm.actualizarPerfil(it) }
    )

    // Mostrar mensajes de éxito y limpiar imagen temporal
    LaunchedEffect(uiState.successMessage) {
        uiState.successMessage?.let {
            imgBitmap = null
            imgFile = null
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            vm.clearMessages()
        }
    }

    // Mostrar mensajes de error del ViewModel
    LaunchedEffect(uiState.error) {
        uiState.error?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            vm.clearMessages()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PantallaUsuariosAdminContent(
    uiState: UsuariosAdminUiState,
    imgBitmap: Bitmap?,
    onBack: () -> Unit,
    onUserSelect: (UsuarioEntity?) -> Unit,
    onImageSourceSelected: (Boolean) -> Unit,
    onValidateLicense: () -> Unit,
    onValidateINE: () -> Unit,
    onSave: (String, String, String, Boolean, String, String, String) -> Unit,
    onDelete: (String, String) -> Unit,
    onRutaSelect: (RutaEntity) -> Unit,
    onRutaClear: () -> Unit,
    onConfirmRuta: () -> Unit,
    onCancelRuta: () -> Unit,
    onClearNombreIA: () -> Unit,
    onAgregarPerfil: (PerfilVenta) -> Unit,
    onEliminarPerfil: (String) -> Unit,
    onActualizarPerfil: (PerfilVenta) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val carouselState = rememberLazyListState()
    val formScrollState = rememberScrollState()

    val selectionKey = if (uiState.isNewUserMode) "NEW_USER" else (uiState.usuarioSeleccionado?.uid ?: "NEW_USER")

    var nombre by remember(selectionKey) { mutableStateOf(uiState.usuarioSeleccionado?.nombre ?: "") }
    var email by remember(selectionKey) { mutableStateOf(uiState.usuarioSeleccionado?.email ?: "") }
    var password by remember(selectionKey) { mutableStateOf("") }
    var puesto by remember(selectionKey) { mutableStateOf(uiState.usuarioSeleccionado?.puestoTrabajo ?: "") }
    var activo by remember(selectionKey) { mutableStateOf(uiState.usuarioSeleccionado?.activo ?: true) }
    var showImgDialog by remember { mutableStateOf(false) }
    var showDelDialog by remember { mutableStateOf(false) }
    var motivoBaja by remember { mutableStateOf("") }
    var showStatusConfirmDialog by remember { mutableStateOf(false) }
    var showPuestoConfirmDialog by remember { mutableStateOf(false) }
    var pendingPuestoChange by remember { mutableStateOf("") }
    var pendingStatusChange by remember { mutableStateOf(true) }
    var showLicensePhotoDialog by remember { mutableStateOf(false) }
    var showINEPhotoDialog by remember { mutableStateOf(false) }
    var passwordVisible by remember(selectionKey) { mutableStateOf(false) }

    // 🔥 ESTADOS PARA PERFILES DE VENTA
    var showPerfilDialog by remember { mutableStateOf(false) }
    var perfilAEditar by remember { mutableStateOf<PerfilVenta?>(null) }

    // 🔄 Transición infinita compartida (halo respiratorio + brillo del CTA)
    val infiniteTransition = rememberInfiniteTransition(label = "usuariosAdminPulse")
    val masterGlowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.72f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "masterGlowAlpha"
    )
    val sheenProgress by infiniteTransition.animateFloat(
        initialValue = -0.5f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, delayMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ctaSheen"
    )

    // 🎭 Animación para la Foto de Perfil Principal
    val profileInteractionSource = remember { MutableInteractionSource() }
    val isProfilePressed by profileInteractionSource.collectIsPressedAsState()
    val profileScale by animateFloatAsState(
        targetValue = if (isProfilePressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "profileScale"
    )

    // Subir suavemente el formulario al cambiar de miembro o crear cuenta nueva
    LaunchedEffect(selectionKey) {
        if (formScrollState.value > 0) {
            formScrollState.animateScrollTo(0)
        }
    }

    // Desplazar el carrusel horizontal al miembro seleccionado
    LaunchedEffect(selectionKey, uiState.usuarios.size) {
        if (uiState.isNewUserMode) {
            carouselState.animateScrollToItem(0)
        } else {
            val idx = uiState.usuarios.indexOfFirst { it.uid == uiState.usuarioSeleccionado?.uid }
            if (idx >= 0) {
                carouselState.animateScrollToItem((idx + 1).coerceAtLeast(0))
            }
        }
    }

    // 🔥 AUTOLLENADO DE NOMBRE DESDE IA
    LaunchedEffect(uiState.nombreExtraidoDeIA) {
        uiState.nombreExtraidoDeIA?.let {
            nombre = it
            onClearNombreIA()
        }
    }

    val sdf = remember { SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()) }
    val activosCount = remember(uiState.usuarios) { uiState.usuarios.count { it.activo != false } }

    Scaffold(
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 3.dp
            ) {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "GESTIÓN DE PERSONAL",
                                fontWeight = FontWeight.Black,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 15.sp,
                                letterSpacing = 0.6.sp
                            )
                            Text(
                                text = if (uiState.isLoading && uiState.usuarios.isEmpty()) {
                                    "Sincronizando equipo..."
                                } else {
                                    "${uiState.usuarios.size} miembros · $activosCount activos"
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onBack()
                            }
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Regresar", tint = DelisaRed)
                        }
                    },
                    actions = {
                        if (uiState.usuarios.isNotEmpty()) {
                            Surface(
                                color = DelisaRed.copy(alpha = 0.10f),
                                shape = RoundedCornerShape(99.dp),
                                border = BorderStroke(1.dp, DelisaRed.copy(alpha = 0.22f)),
                                modifier = Modifier.padding(end = 14.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Groups,
                                        contentDescription = null,
                                        tint = DelisaRed,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    AnimatedContent(
                                        targetState = uiState.usuarios.size,
                                        transitionSpec = {
                                            (slideInVertically { -it } + fadeIn()).togetherWith(slideOutVertically { it } + fadeOut())
                                        },
                                        label = "teamCount"
                                    ) { count ->
                                        Text(
                                            text = "$count",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Black,
                                            color = DelisaRed
                                        )
                                    }
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // 🔹 CARRUSEL HORIZONTAL DE PERSONAL (CON SKELETON INICIAL)
            Crossfade(
                targetState = uiState.isLoading && uiState.usuarios.isEmpty(),
                animationSpec = tween(250),
                label = "carouselLoadingCrossfade"
            ) { cargandoInicial ->
                if (cargandoInicial) {
                    UsuariosCarouselSkeleton()
                } else {
                    LazyRow(
                        state = carouselState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 14.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item(key = "nuevo_usuario") {
                            UserSelectorCard(
                                nombre = "Nuevo",
                                subtitulo = "Crear cuenta",
                                icon = Icons.Default.PersonAdd,
                                isSelected = uiState.isNewUserMode,
                                isActiveUser = null,
                                masterGlowAlpha = masterGlowAlpha,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onUserSelect(null)
                                }
                            )
                        }
                        itemsIndexed(
                            items = uiState.usuarios,
                            key = { _, u -> u.uid }
                        ) { index, u ->
                            var itemVisible by remember(u.uid) { mutableStateOf(index >= 6) }
                            LaunchedEffect(u.uid) {
                                if (!itemVisible) {
                                    delay((index * 35L).coerceAtMost(210L))
                                    itemVisible = true
                                }
                            }
                            val cardAlpha by animateFloatAsState(
                                targetValue = if (itemVisible) 1f else 0f,
                                animationSpec = tween(240, easing = FastOutSlowInEasing),
                                label = "userCardAlpha"
                            )
                            val cardOffsetX by animateFloatAsState(
                                targetValue = if (itemVisible) 0f else 22f,
                                animationSpec = tween(260, easing = FastOutSlowInEasing),
                                label = "userCardOffsetX"
                            )

                            UserSelectorCard(
                                nombre = u.nombre,
                                subtitulo = u.puestoTrabajo?.ifBlank { "Sin puesto" } ?: "Sin puesto",
                                photoUrl = u.photoUrl,
                                isSelected = uiState.usuarioSeleccionado?.uid == u.uid && !uiState.isNewUserMode,
                                isActiveUser = u.activo,
                                masterGlowAlpha = masterGlowAlpha,
                                modifier = Modifier.graphicsLayer {
                                    alpha = cardAlpha
                                    translationX = cardOffsetX
                                },
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onUserSelect(u)
                                }
                            )
                        }
                    }
                }
            }

            // 🔹 HOJA PRINCIPAL DEL FORMULARIO
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .shadow(
                        elevation = 8.dp,
                        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                        ambientColor = Color.Black.copy(alpha = 0.14f),
                        spotColor = Color.Black.copy(alpha = 0.14f)
                    ),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                if (uiState.isLoading && uiState.usuarios.isEmpty()) {
                    UsuariosFormSkeleton()
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(formScrollState)
                            .padding(horizontal = 20.dp, vertical = 20.dp)
                            .animateContentSize(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            ),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        // Indicador visual sutil de hoja
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .width(38.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.22f))
                        )

                        // Cabecera con transición animada entre Nuevo Usuario / Editar Perfil
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AnimatedContent(
                                targetState = uiState.isNewUserMode,
                                transitionSpec = {
                                    (fadeIn(tween(200)) + slideInVertically { -it / 3 })
                                        .togetherWith(fadeOut(tween(150)) + slideOutVertically { it / 3 })
                                },
                                label = "formTitleAnim"
                            ) { isNew ->
                                Column {
                                    Text(
                                        text = if (isNew) "Nuevo Usuario" else "Editar Perfil",
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.Black,
                                        color = DelisaRed
                                    )
                                    Text(
                                        text = if (isNew) {
                                            "Registra un nuevo integrante del equipo"
                                        } else {
                                            uiState.usuarioSeleccionado?.email?.ifBlank { "Sin correo" } ?: "Expediente del colaborador"
                                        },
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            AnimatedVisibility(
                                visible = !uiState.isNewUserMode,
                                enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.8f),
                                exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.8f)
                            ) {
                                Surface(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        motivoBaja = ""
                                        showDelDialog = true
                                    },
                                    shape = CircleShape,
                                    color = DelisaRed.copy(alpha = 0.10f),
                                    border = BorderStroke(1.dp, DelisaRed.copy(alpha = 0.20f)),
                                    modifier = Modifier.size(42.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.PersonRemove,
                                            contentDescription = "Dar de baja",
                                            tint = DelisaRed,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // 🔹 HERO DE FOTO DE PERFIL CON HALO RESPIRATORIO
                        val avatarHaloColor by animateColorAsState(
                            targetValue = when {
                                uiState.isNewUserMode -> DelisaRed
                                activo -> DelisaGreen
                                else -> DelisaRed
                            },
                            animationSpec = tween(300),
                            label = "avatarHaloColor"
                        )

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(124.dp)
                                    .graphicsLayer {
                                        scaleX = profileScale
                                        scaleY = profileScale
                                    }
                                    .drawBehind {
                                        drawCircle(
                                            brush = Brush.radialGradient(
                                                colors = listOf(
                                                    avatarHaloColor.copy(alpha = masterGlowAlpha * 0.42f),
                                                    Color.Transparent
                                                ),
                                                center = center,
                                                radius = size.width * 0.56f
                                            ),
                                            radius = size.width * 0.56f
                                        )
                                    }
                                    .clickable(
                                        interactionSource = profileInteractionSource,
                                        indication = null
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        showImgDialog = true
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    shadowElevation = 6.dp,
                                    modifier = Modifier.size(104.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(
                                        width = 2.5.dp,
                                        brush = Brush.linearGradient(
                                            0.0f to avatarHaloColor.copy(alpha = 0.90f),
                                            0.5f to avatarHaloColor.copy(alpha = 0.28f),
                                            1.0f to avatarHaloColor.copy(alpha = 0.90f)
                                        )
                                    )
                                ) {
                                    AnimatedContent(
                                        targetState = Pair(imgBitmap, uiState.usuarioSeleccionado?.photoUrl),
                                        transitionSpec = { fadeIn(tween(240)).togetherWith(fadeOut(tween(180))) },
                                        label = "avatarPhotoAnim"
                                    ) { (localBmp, remoteUrl) ->
                                        if (localBmp != null) {
                                            Image(
                                                bitmap = localBmp.asImageBitmap(),
                                                contentDescription = "Foto de perfil",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            AsyncImage(
                                                model = remoteUrl,
                                                placeholder = painterResource(R.drawable.repartidor),
                                                error = painterResource(R.drawable.repartidor),
                                                contentDescription = "Foto de perfil",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                    }
                                }

                                Surface(
                                    shape = CircleShape,
                                    color = DelisaRed,
                                    shadowElevation = 4.dp,
                                    border = BorderStroke(2.dp, MaterialTheme.colorScheme.surface),
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(end = 8.dp, bottom = 8.dp)
                                        .size(34.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Outlined.PhotoCamera,
                                            contentDescription = "Cambiar foto",
                                            tint = Color.White,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                            }

                            // Pill de estado del usuario
                            Surface(
                                color = avatarHaloColor.copy(alpha = 0.12f),
                                shape = RoundedCornerShape(99.dp),
                                border = BorderStroke(1.dp, avatarHaloColor.copy(alpha = 0.28f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(avatarHaloColor)
                                    )
                                    Text(
                                        text = when {
                                            uiState.isNewUserMode -> "NUEVA CUENTA"
                                            activo -> "CUENTA ACTIVA"
                                            else -> "ACCESO SUSPENDIDO"
                                        },
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Black,
                                        color = avatarHaloColor,
                                        letterSpacing = 0.7.sp
                                    )
                                }
                            }
                        }

                        // 🔹 SECCIÓN 1: DATOS PERSONALES
                        PersonalSectionHeader(
                            titulo = "DATOS PERSONALES",
                            icon = Icons.Default.PersonOutline,
                            accentColor = DelisaRed
                        )

                        FormTextField(nombre, { nombre = it }, "Nombre Completo", Icons.Default.Badge)
                        FormTextField(email, { email = it }, "Correo Electrónico", Icons.Default.Email)

                        // 🔥 SELECTOR DE PUESTO (100% CLICKEABLE + CHEVRON ROTATORIO)
                        var expandedPuestos by remember { mutableStateOf(false) }
                        val puestoChevronRot by animateFloatAsState(
                            targetValue = if (expandedPuestos) 180f else 0f,
                            animationSpec = tween(200),
                            label = "puestoChevronRot"
                        )
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Surface(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    expandedPuestos = true
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(
                                    width = if (expandedPuestos) 1.6.dp else 1.dp,
                                    color = if (expandedPuestos) DelisaRed else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Work,
                                            contentDescription = null,
                                            tint = DelisaRed,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Column {
                                            Text(
                                                text = "Puesto / Cargo",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (expandedPuestos) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = puesto.ifBlank { "Seleccionar puesto" },
                                                fontSize = 15.sp,
                                                fontWeight = if (puesto.isNotBlank()) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (puesto.isNotBlank()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Icon(
                                        imageVector = Icons.Default.KeyboardArrowDown,
                                        contentDescription = "Elegir puesto",
                                        tint = if (expandedPuestos) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.rotate(puestoChevronRot)
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = expandedPuestos,
                                onDismissRequest = { expandedPuestos = false },
                                modifier = Modifier
                                    .fillMaxWidth(0.86f)
                                    .background(MaterialTheme.colorScheme.surface)
                            ) {
                                uiState.puestosDisponibles.forEach { p ->
                                    val esActual = p == puesto
                                    DropdownMenuItem(
                                        text = {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = p,
                                                    fontWeight = if (esActual) FontWeight.Black else FontWeight.Medium,
                                                    color = if (esActual) DelisaRed else MaterialTheme.colorScheme.onSurface
                                                )
                                                if (esActual) {
                                                    Icon(
                                                        imageVector = Icons.Default.Check,
                                                        contentDescription = null,
                                                        tint = DelisaRed,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        },
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            if (p != puesto && !uiState.isNewUserMode) {
                                                pendingPuestoChange = p
                                                showPuestoConfirmDialog = true
                                            } else {
                                                puesto = p
                                            }
                                            expandedPuestos = false
                                        }
                                    )
                                }
                            }
                        }

                        // Campo Contraseña (solo al crear usuario nuevo)
                        AnimatedVisibility(
                            visible = uiState.isNewUserMode,
                            enter = fadeIn(tween(220)) + expandVertically(tween(240)),
                            exit = fadeOut(tween(150)) + shrinkVertically(tween(180))
                        ) {
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text("Contraseña de Acceso") },
                                leadingIcon = { Icon(Icons.Default.Lock, null, tint = DelisaRed) },
                                trailingIcon = {
                                    IconButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            passwordVisible = !passwordVisible
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                            contentDescription = "Mostrar contraseña",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = DelisaRed,
                                    unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                                    focusedLabelColor = DelisaRed,
                                    cursorColor = DelisaRed,
                                    focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                                ),
                                singleLine = true
                            )
                        }

                        // 🔹 SECCIÓN 2: RUTA ASIGNADA
                        val user = uiState.usuarioSeleccionado
                        AnimatedVisibility(
                            visible = !uiState.isNewUserMode,
                            enter = fadeIn(tween(220)) + expandVertically(tween(240)),
                            exit = fadeOut(tween(150)) + shrinkVertically(tween(180))
                        ) {
                            val esCambioRuta = uiState.rutaCambioPendienteId != null
                            val rutaCardBorder by animateColorAsState(
                                targetValue = if (esCambioRuta) DelisaRed.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.14f),
                                animationSpec = tween(220),
                                label = "rutaCardBorder"
                            )
                            var expandedRutas by remember { mutableStateOf(false) }
                            val rutaChevronRot by animateFloatAsState(
                                targetValue = if (expandedRutas) 180f else 0f,
                                animationSpec = tween(200),
                                label = "rutaChevronRot"
                            )

                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .shadow(
                                        elevation = 3.dp,
                                        shape = RoundedCornerShape(20.dp),
                                        ambientColor = if (esCambioRuta) DelisaRed.copy(alpha = 0.25f) else Color.Black.copy(alpha = 0.08f),
                                        spotColor = if (esCambioRuta) DelisaRed.copy(alpha = 0.25f) else Color.Black.copy(alpha = 0.08f)
                                    ),
                                shape = RoundedCornerShape(20.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(if (esCambioRuta) 1.4.dp else 0.8.dp, rutaCardBorder)
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Surface(
                                                color = DelisaRed.copy(alpha = 0.10f),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(Icons.Default.Explore, null, tint = DelisaRed, modifier = Modifier.size(18.dp))
                                                }
                                            }
                                            Spacer(Modifier.width(10.dp))
                                            Text(
                                                text = "RUTA ASIGNADA",
                                                fontWeight = FontWeight.Black,
                                                fontSize = 12.sp,
                                                color = DelisaRed,
                                                letterSpacing = 0.8.sp
                                            )
                                        }

                                        AnimatedVisibility(visible = esCambioRuta) {
                                            Surface(
                                                color = DelisaRed.copy(alpha = 0.12f),
                                                shape = RoundedCornerShape(99.dp)
                                            ) {
                                                Text(
                                                    text = "PENDIENTE",
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Black,
                                                    color = DelisaRed,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                    }

                                    Box(modifier = Modifier.fillMaxWidth()) {
                                        Surface(
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                expandedRutas = true
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(14.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                            border = BorderStroke(
                                                width = if (expandedRutas) 1.4.dp else 1.dp,
                                                color = if (expandedRutas) DelisaRed else MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                                            )
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .padding(horizontal = 14.dp, vertical = 13.dp)
                                                    .fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                val rutaAMostrar = uiState.rutaCambioPendienteNombre ?: user?.ultimaRutaNombre ?: "Sin ruta asignada"
                                                Text(
                                                    text = if (esCambioRuta) "$rutaAMostrar (Pendiente)" else rutaAMostrar,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 14.sp,
                                                    color = if (esCambioRuta) {
                                                        DelisaRed
                                                    } else if (user?.ultimaRutaId != null) {
                                                        MaterialTheme.colorScheme.onSurface
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Icon(
                                                    imageVector = Icons.Default.KeyboardArrowDown,
                                                    contentDescription = "Seleccionar ruta",
                                                    tint = if (expandedRutas) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.rotate(rutaChevronRot)
                                                )
                                            }
                                        }

                                        DropdownMenu(
                                            expanded = expandedRutas,
                                            onDismissRequest = { expandedRutas = false },
                                            modifier = Modifier
                                                .fillMaxWidth(0.8f)
                                                .background(MaterialTheme.colorScheme.surface)
                                        ) {
                                            DropdownMenuItem(
                                                text = {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Icon(
                                                            Icons.Default.DoNotDisturbOn,
                                                            null,
                                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                        Spacer(Modifier.width(8.dp))
                                                        Text("Ninguna (Quitar ruta)", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    }
                                                },
                                                onClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    onRutaClear()
                                                    expandedRutas = false
                                                }
                                            )
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                                            uiState.rutas.forEach { ruta ->
                                                val rutaActualId = uiState.rutaCambioPendienteId ?: user?.ultimaRutaId
                                                val esEsta = rutaActualId == ruta.id
                                                DropdownMenuItem(
                                                    text = {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Text(
                                                                text = ruta.nombre,
                                                                fontWeight = if (esEsta) FontWeight.Black else FontWeight.SemiBold,
                                                                color = if (esEsta) DelisaRed else MaterialTheme.colorScheme.onSurface
                                                            )
                                                            if (esEsta) {
                                                                Icon(Icons.Default.Check, null, tint = DelisaRed, modifier = Modifier.size(17.dp))
                                                            }
                                                        }
                                                    },
                                                    onClick = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        onRutaSelect(ruta)
                                                        expandedRutas = false
                                                    }
                                                )
                                            }
                                        }
                                    }

                                    AnimatedVisibility(visible = esCambioRuta) {
                                        Text(
                                            text = "El cambio de ruta se aplicará al presionar Actualizar Datos.",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = DelisaRed
                                        )
                                    }
                                }
                            }
                        }

                        // 🔹 SECCIÓN 3: AUDITORÍA DOCUMENTAL (IA)
                        PersonalSectionHeader(
                            titulo = "DOCUMENTACIÓN E IA",
                            icon = Icons.Default.AutoAwesome,
                            accentColor = DelisaRed
                        )

                        val licenciaEstado = user?.licenciaEstado ?: "PENDIENTE"
                        val ineEstado = user?.ineEstado ?: "PENDIENTE"

                        val colorLicencia = when (licenciaEstado) {
                            "VIGENTE" -> DelisaGreen
                            "VENCIDA" -> DelisaRed
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        val colorIne = when (ineEstado) {
                            "VIGENTE" -> DelisaGreen
                            "VENCIDA" -> DelisaRed
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }

                        AuditoriaDocumentoCard(
                            titulo = "AUDITORÍA DE LICENCIA",
                            estado = licenciaEstado,
                            accentColor = colorLicencia,
                            headerIcon = Icons.Default.VerifiedUser,
                            actionIcon = Icons.Default.PhotoCamera,
                            actionLabel = "VALIDAR LICENCIA (IA)",
                            vencimientoTexto = user?.licenciaVencimiento?.takeIf { it > 0 }?.let { sdf.format(Date(it)) },
                            tieneFoto = user?.licenciaFotoUrl != null,
                            resultadoIA = uiState.resultadoLicencia,
                            errorIA = uiState.errorLicencia,
                            isLoadingIA = uiState.isLoadingLicencia,
                            onVerFoto = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                showLicensePhotoDialog = true
                            },
                            onValidar = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onValidateLicense()
                            }
                        )

                        AuditoriaDocumentoCard(
                            titulo = "AUDITORÍA DE INE",
                            estado = ineEstado,
                            accentColor = colorIne,
                            headerIcon = Icons.Default.AccountBox,
                            actionIcon = Icons.Default.Fingerprint,
                            actionLabel = "VALIDAR INE (IA)",
                            vencimientoTexto = user?.ineVencimiento?.takeIf { it > 0 }?.let { sdf.format(Date(it)) },
                            tieneFoto = user?.ineFotoUrl != null,
                            resultadoIA = uiState.resultadoIne,
                            errorIA = uiState.errorIne,
                            isLoadingIA = uiState.isLoadingIne,
                            onVerFoto = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                showINEPhotoDialog = true
                            },
                            onValidar = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onValidateINE()
                            }
                        )

                        // 🔹 SECCIÓN 4: PERFILES DE VENTA (MULTIMARCA)
                        AnimatedVisibility(
                            visible = !uiState.isNewUserMode,
                            enter = fadeIn(tween(220)) + expandVertically(tween(240)),
                            exit = fadeOut(tween(150)) + shrinkVertically(tween(180))
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    PersonalSectionHeader(
                                        titulo = "PERFILES DE VENTA",
                                        icon = Icons.Default.Storefront,
                                        accentColor = DelisaRed,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Surface(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            perfilAEditar = null
                                            showPerfilDialog = true
                                        },
                                        shape = RoundedCornerShape(99.dp),
                                        color = DelisaRed.copy(alpha = 0.10f),
                                        border = BorderStroke(1.dp, DelisaRed.copy(alpha = 0.25f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(Icons.Default.Add, null, tint = DelisaRed, modifier = Modifier.size(15.dp))
                                            Text(
                                                text = "AGREGAR",
                                                fontWeight = FontWeight.Black,
                                                fontSize = 11.sp,
                                                color = DelisaRed
                                            )
                                        }
                                    }
                                }

                                if (uiState.perfilesVentaEdit.isEmpty()) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                        shape = RoundedCornerShape(16.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Info,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                text = "Sin perfiles configurados. Se venderá todo Delisa por defecto.",
                                                fontSize = 12.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                } else {
                                    uiState.perfilesVentaEdit.forEach { perfil ->
                                        Card(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .shadow(
                                                    elevation = 2.dp,
                                                    shape = RoundedCornerShape(18.dp),
                                                    ambientColor = Color.Black.copy(alpha = 0.08f),
                                                    spotColor = Color.Black.copy(alpha = 0.08f)
                                                ),
                                            shape = RoundedCornerShape(18.dp),
                                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                            border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(
                                                    modifier = Modifier.weight(1f),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    Text(
                                                        text = perfil.nombre,
                                                        fontWeight = FontWeight.Black,
                                                        fontSize = 14.sp,
                                                        color = MaterialTheme.colorScheme.onSurface
                                                    )
                                                    perfil.filtros.forEach { f ->
                                                        Surface(
                                                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                                            shape = RoundedCornerShape(8.dp)
                                                        ) {
                                                            Text(
                                                                text = "${f.marca}: ${if (f.categorias.isEmpty()) "Toda la marca" else f.categorias.joinToString(", ")}",
                                                                fontSize = 11.sp,
                                                                fontWeight = FontWeight.Medium,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                                Spacer(Modifier.width(8.dp))
                                                Surface(
                                                    onClick = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        perfilAEditar = perfil
                                                        showPerfilDialog = true
                                                    },
                                                    shape = CircleShape,
                                                    color = DelisaGreen.copy(alpha = 0.12f),
                                                    modifier = Modifier.size(34.dp)
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(Icons.Default.Edit, null, tint = DelisaGreen, modifier = Modifier.size(17.dp))
                                                    }
                                                }
                                                Spacer(Modifier.width(6.dp))
                                                Surface(
                                                    onClick = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        onEliminarPerfil(perfil.id)
                                                    },
                                                    shape = CircleShape,
                                                    color = DelisaRed.copy(alpha = 0.10f),
                                                    modifier = Modifier.size(34.dp)
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(Icons.Default.Delete, null, tint = DelisaRed, modifier = Modifier.size(17.dp))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 🔹 SECCIÓN 5: CONTROL DE ACCESO
                        val accessAccent by animateColorAsState(
                            targetValue = if (activo) DelisaGreen else DelisaRed,
                            animationSpec = tween(250),
                            label = "accessAccent"
                        )
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            color = accessAccent.copy(alpha = 0.06f),
                            border = BorderStroke(1.dp, accessAccent.copy(alpha = 0.24f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Surface(
                                        color = accessAccent.copy(alpha = 0.14f),
                                        shape = CircleShape,
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = if (activo) Icons.Default.VerifiedUser else Icons.Default.Block,
                                                contentDescription = null,
                                                tint = accessAccent,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column {
                                        Text(
                                            text = "Acceso a la App",
                                            fontWeight = FontWeight.Black,
                                            fontSize = 14.sp,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = if (activo) "Activo · Puede iniciar sesión" else "Suspendido · Sin acceso",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = accessAccent
                                        )
                                    }
                                }
                                Switch(
                                    checked = activo,
                                    onCheckedChange = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        pendingStatusChange = it
                                        showStatusConfirmDialog = true
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = DelisaGreen,
                                        uncheckedThumbColor = Color.White,
                                        uncheckedTrackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                        checkedBorderColor = DelisaGreen,
                                        uncheckedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                                    )
                                )
                            }
                        }

                        // 🔹 BOTÓN PRINCIPAL ANIMADO (CREAR CUENTA / ACTUALIZAR DATOS)
                        val ctaInteraction = remember { MutableInteractionSource() }
                        val ctaPressed by ctaInteraction.collectIsPressedAsState()
                        val ctaScale by animateFloatAsState(
                            targetValue = if (ctaPressed && !uiState.isLoading) 0.96f else 1f,
                            animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
                            label = "ctaScale"
                        )
                        val ctaElevation by animateDpAsState(
                            targetValue = if (ctaPressed || uiState.isLoading) 2.dp else 7.dp,
                            animationSpec = tween(160),
                            label = "ctaElevation"
                        )

                        Surface(
                            onClick = {
                                if (!uiState.isLoading) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSave(
                                        nombre,
                                        email,
                                        puesto,
                                        activo,
                                        user?.licenciaConducir ?: "",
                                        user?.credencialElector ?: "",
                                        password
                                    )
                                }
                            },
                            interactionSource = ctaInteraction,
                            shape = RoundedCornerShape(18.dp),
                            color = DelisaRed,
                            contentColor = Color.White,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .graphicsLayer {
                                    scaleX = ctaScale
                                    scaleY = ctaScale
                                }
                                .shadow(
                                    elevation = ctaElevation,
                                    shape = RoundedCornerShape(18.dp),
                                    ambientColor = DelisaRed.copy(alpha = 0.45f),
                                    spotColor = DelisaRed.copy(alpha = 0.45f)
                                )
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .drawWithContent {
                                        drawContent()
                                        if (!uiState.isLoading) {
                                            val sheenWidth = size.width * 0.35f
                                            val startX = size.width * sheenProgress
                                            drawRect(
                                                brush = Brush.linearGradient(
                                                    colors = listOf(
                                                        Color.Transparent,
                                                        Color.White.copy(alpha = 0.22f),
                                                        Color.Transparent
                                                    ),
                                                    start = Offset(startX, 0f),
                                                    end = Offset(startX + sheenWidth, size.height)
                                                )
                                            )
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                AnimatedContent(
                                    targetState = Pair(uiState.isLoading, uiState.isNewUserMode),
                                    transitionSpec = { fadeIn(tween(180)).togetherWith(fadeOut(tween(140))) },
                                    label = "ctaContentAnim"
                                ) { (saving, isNew) ->
                                    if (saving) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(20.dp),
                                                color = Color.White,
                                                strokeWidth = 2.5.dp
                                            )
                                            Text(
                                                text = if (isNew) "CREANDO CUENTA..." else "ACTUALIZANDO...",
                                                fontWeight = FontWeight.Black,
                                                fontSize = 13.sp,
                                                letterSpacing = 0.6.sp,
                                                color = Color.White
                                            )
                                        }
                                    } else {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (isNew) Icons.Default.PersonAdd else Icons.Default.Save,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(19.dp)
                                            )
                                            Text(
                                                text = if (isNew) "CREAR CUENTA" else "ACTUALIZAR DATOS",
                                                fontWeight = FontWeight.Black,
                                                fontSize = 14.sp,
                                                letterSpacing = 0.7.sp,
                                                color = Color.White
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }
    }

    // 🔹 DIÁLOGO: BAJA DEFINITIVA DE PERSONAL
    if (showDelDialog) {
        AlertDialog(
            onDismissRequest = { showDelDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            icon = {
                Surface(
                    color = DelisaRed.copy(alpha = 0.12f),
                    shape = CircleShape,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.PersonRemove, null, tint = DelisaRed, modifier = Modifier.size(24.dp))
                    }
                }
            },
            title = {
                Text(
                    text = "BAJA DE PERSONAL",
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    fontSize = 17.sp
                )
            },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val tieneRuta = uiState.usuarioSeleccionado?.ultimaRutaId != null
                    Text(
                        text = if (tieneRuta) {
                            "¿Deseas dar de baja definitiva a ${uiState.usuarioSeleccionado?.nombre}?\nSe liberará su ruta (${uiState.usuarioSeleccionado?.ultimaRutaNombre}) y perderá acceso."
                        } else {
                            "¿Deseas dar de baja definitiva a ${uiState.usuarioSeleccionado?.nombre}?\nPerderá acceso inmediato a la plataforma."
                        },
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = motivoBaja,
                        onValueChange = { motivoBaja = it },
                        label = { Text("Motivo de la baja") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = DelisaRed,
                            focusedLabelColor = DelisaRed,
                            cursorColor = DelisaRed,
                            focusedTextColor = MaterialTheme.colorScheme.onSurface,
                            unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                        )
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (motivoBaja.isNotBlank()) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            uiState.usuarioSeleccionado?.uid?.let { onDelete(it, motivoBaja) }
                            showDelDialog = false
                        } else {
                            Toast.makeText(context, "Por favor escribe un motivo", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("CONFIRMAR BAJA DEFINITIVA", fontWeight = FontWeight.Bold, color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDelDialog = false }, modifier = Modifier.fillMaxWidth()) {
                    Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showImgDialog) {
        DialogoSeleccionImagen(
            onDismiss = { showImgDialog = false },
            onCameraSelected = { onImageSourceSelected(true); showImgDialog = false },
            onGallerySelected = { onImageSourceSelected(false); showImgDialog = false }
        )
    }

    if (showLicensePhotoDialog && uiState.usuarioSeleccionado?.licenciaFotoUrl != null) {
        AlertDialog(
            onDismissRequest = { showLicensePhotoDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = "Evidencia de Licencia",
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AsyncImage(
                        model = uiState.usuarioSeleccionado.licenciaFotoUrl,
                        contentDescription = "Foto Licencia",
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1.58f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.background),
                        contentScale = ContentScale.FillBounds,
                        placeholder = painterResource(R.drawable.repartidor),
                        error = painterResource(R.drawable.repartidor)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Evidencia oficial de licencia de conducir.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { showLicensePhotoDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("CERRAR", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showINEPhotoDialog && uiState.usuarioSeleccionado?.ineFotoUrl != null) {
        AlertDialog(
            onDismissRequest = { showINEPhotoDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = "Evidencia de INE",
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AsyncImage(
                        model = uiState.usuarioSeleccionado.ineFotoUrl,
                        contentDescription = "Foto INE",
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1.58f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.background),
                        contentScale = ContentScale.FillBounds,
                        placeholder = painterResource(R.drawable.repartidor),
                        error = painterResource(R.drawable.repartidor)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Evidencia oficial de identificación INE/IFE.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { showINEPhotoDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("CERRAR", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (uiState.showRutaConfirmation) {
        AlertDialog(
            onDismissRequest = onCancelRuta,
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            icon = {
                Surface(
                    color = DelisaRed.copy(alpha = 0.12f),
                    shape = CircleShape,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Explore, null, tint = DelisaRed, modifier = Modifier.size(24.dp))
                    }
                }
            },
            title = {
                Text(
                    text = "Confirmar Cambio de Ruta",
                    fontWeight = FontWeight.Black,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            text = {
                Text(
                    text = uiState.rutaConfirmationMessage ?: "",
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onConfirmRuta()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("SÍ, CAMBIAR", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = onCancelRuta, modifier = Modifier.fillMaxWidth()) {
                    Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showStatusConfirmDialog) {
        val statusIconColor = if (pendingStatusChange) DelisaGreen else DelisaRed
        AlertDialog(
            onDismissRequest = { showStatusConfirmDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            icon = {
                Surface(
                    color = statusIconColor.copy(alpha = 0.12f),
                    shape = CircleShape,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (pendingStatusChange) Icons.Default.VerifiedUser else Icons.Default.Block,
                            contentDescription = null,
                            tint = statusIconColor,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            },
            title = {
                Text(
                    text = if (pendingStatusChange) "Activar Cuenta" else "Desactivar Cuenta",
                    fontWeight = FontWeight.Black,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Text(
                    text = if (pendingStatusChange) {
                        "¿Deseas reactivar el acceso para ${uiState.usuarioSeleccionado?.nombre}?"
                    } else {
                        "Al desactivar la cuenta, el usuario perderá acceso inmediato a la aplicación. ¿Deseas continuar?"
                    },
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        activo = pendingStatusChange
                        showStatusConfirmDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = statusIconColor),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("CONFIRMAR", fontWeight = FontWeight.Bold, color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showStatusConfirmDialog = false }, modifier = Modifier.fillMaxWidth()) {
                    Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showPuestoConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showPuestoConfirmDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            icon = {
                Surface(
                    color = DelisaRed.copy(alpha = 0.12f),
                    shape = CircleShape,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Work, null, tint = DelisaRed, modifier = Modifier.size(24.dp))
                    }
                }
            },
            title = {
                Text(
                    text = "Confirmar Cambio de Puesto",
                    fontWeight = FontWeight.Black,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                val tieneRuta = uiState.usuarioSeleccionado?.ultimaRutaId != null
                val esVendedor = uiState.usuarioSeleccionado?.puestoTrabajo?.contains("Vendedor") == true ||
                    uiState.usuarioSeleccionado?.puestoTrabajo?.contains("Suplente") == true
                val nuevoEsVendedor = pendingPuestoChange.contains("Vendedor") || pendingPuestoChange.contains("Suplente")

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "¿Estás seguro de cambiar el puesto de ${uiState.usuarioSeleccionado?.nombre} a '$pendingPuestoChange'?",
                        textAlign = TextAlign.Center,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (esVendedor && !nuevoEsVendedor && tieneRuta) {
                        Surface(
                            color = DelisaRed.copy(alpha = 0.10f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, DelisaRed.copy(alpha = 0.25f))
                        ) {
                            Text(
                                text = "⚠️ ADVERTENCIA: Al dejar de ser vendedor, la ruta '${uiState.usuarioSeleccionado?.ultimaRutaNombre}' se liberará automáticamente.",
                                color = DelisaRed,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(12.dp),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        puesto = pendingPuestoChange
                        showPuestoConfirmDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("CONFIRMAR CAMBIO", fontWeight = FontWeight.Bold, color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPuestoConfirmDialog = false }, modifier = Modifier.fillMaxWidth()) {
                    Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showPerfilDialog) {
        DialogPerfilVenta(
            perfilInicial = perfilAEditar,
            marcas = uiState.marcasDisponibles,
            categoriasMap = uiState.categoriasDisponibles,
            onDismiss = { showPerfilDialog = false },
            onSave = {
                if (perfilAEditar == null) onAgregarPerfil(it)
                else onActualizarPerfil(it)
                showPerfilDialog = false
            }
        )
    }
}

@Composable
private fun PersonalSectionHeader(
    titulo: String,
    icon: ImageVector,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = titulo,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
                color = accentColor,
                letterSpacing = 0.9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AuditoriaDocumentoCard(
    titulo: String,
    estado: String,
    accentColor: Color,
    headerIcon: ImageVector,
    actionIcon: ImageVector,
    actionLabel: String,
    vencimientoTexto: String?,
    tieneFoto: Boolean,
    resultadoIA: String?,
    errorIA: String?,
    isLoadingIA: Boolean,
    onVerFoto: () -> Unit,
    onValidar: () -> Unit
) {
    val cardInteraction = remember { MutableInteractionSource() }
    val cardPressed by cardInteraction.collectIsPressedAsState()
    val cardScale by animateFloatAsState(
        targetValue = if (cardPressed && tieneFoto) 0.985f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium),
        label = "auditCardScale"
    )
    val btnInteraction = remember { MutableInteractionSource() }
    val btnPressed by btnInteraction.collectIsPressedAsState()
    val btnScale by animateFloatAsState(
        targetValue = if (btnPressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
        label = "auditBtnScale"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
            }
            .shadow(
                elevation = 3.dp,
                shape = RoundedCornerShape(20.dp),
                ambientColor = accentColor.copy(alpha = 0.22f),
                spotColor = accentColor.copy(alpha = 0.22f)
            )
            .clickable(
                enabled = tieneFoto,
                interactionSource = cardInteraction,
                indication = ripple(color = accentColor.copy(alpha = 0.10f)),
                onClick = onVerFoto
            ),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.28f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(accentColor.copy(alpha = 0.04f))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Surface(
                        color = accentColor.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.size(32.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(headerIcon, null, tint = accentColor, modifier = Modifier.size(18.dp))
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = titulo,
                        fontWeight = FontWeight.Black,
                        fontSize = 12.sp,
                        color = accentColor,
                        letterSpacing = 0.6.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    color = accentColor.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(99.dp)
                ) {
                    Text(
                        text = estado,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        color = accentColor,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (vencimientoTexto != null) "Vencimiento: $vencimientoTexto" else "Sin fecha de vencimiento",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (tieneFoto) {
                    Surface(
                        onClick = onVerFoto,
                        color = accentColor.copy(alpha = 0.10f),
                        shape = RoundedCornerShape(99.dp),
                        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.25f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.Visibility, null, tint = accentColor, modifier = Modifier.size(13.dp))
                            Text(
                                text = "Ver foto",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = accentColor
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = resultadoIA != null && !isLoadingIA,
                enter = fadeIn(tween(200)) + expandVertically(),
                exit = fadeOut(tween(140)) + shrinkVertically()
            ) {
                resultadoIA?.let { res ->
                    Surface(
                        color = accentColor.copy(alpha = 0.11f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.AutoAwesome, null, tint = accentColor, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Delisa IA: $res",
                                fontSize = 12.sp,
                                color = accentColor,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = errorIA != null) {
                errorIA?.let { err ->
                    Text(
                        text = "Delisa IA: $err",
                        fontSize = 11.sp,
                        color = DelisaRed,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            AnimatedContent(
                targetState = isLoadingIA,
                transitionSpec = { fadeIn(tween(220)).togetherWith(fadeOut(tween(160))) },
                label = "auditActionAnim"
            ) { loading ->
                if (loading) {
                    DelisaThinkingAnimation()
                } else {
                    Button(
                        onClick = onValidar,
                        interactionSource = btnInteraction,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .graphicsLayer {
                                scaleX = btnScale
                                scaleY = btnScale
                            },
                        colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(actionIcon, null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(actionLabel, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, color = Color.White, letterSpacing = 0.5.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun UsuariosCarouselSkeleton() {
    val infinite = rememberInfiniteTransition(label = "carouselShimmer")
    val shimmerAlpha by infinite.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.65f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "shimmerAlpha"
    )
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(4) {
            Surface(
                modifier = Modifier.size(width = 138.dp, height = 132.dp),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = shimmerAlpha)
            ) {}
        }
    }
}

@Composable
private fun UsuariosFormSkeleton() {
    val infinite = rememberInfiniteTransition(label = "formShimmer")
    val shimmerAlpha by infinite.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.60f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "formShimmerAlpha"
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(104.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = shimmerAlpha))
        )
        repeat(4) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = shimmerAlpha))
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = shimmerAlpha))
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DialogPerfilVenta(
    perfilInicial: PerfilVenta?,
    marcas: List<String>,
    categoriasMap: Map<String, List<String>>,
    onDismiss: () -> Unit,
    onSave: (PerfilVenta) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var nombre by remember { mutableStateOf(perfilInicial?.nombre ?: "") }
    var marcaSeleccionada by remember { mutableStateOf(perfilInicial?.filtros?.firstOrNull()?.marca ?: marcas.firstOrNull() ?: "Delisa") }
    val categoriasIniciales = perfilInicial?.filtros?.firstOrNull()?.categorias ?: emptyList()
    val categoriasSeleccionadas = remember { mutableStateListOf<String>().apply { addAll(categoriasIniciales) } }
    var expandedMarcas by remember { mutableStateOf(false) }
    val marcaChevronRot by animateFloatAsState(
        targetValue = if (expandedMarcas) 180f else 0f,
        animationSpec = tween(200),
        label = "marcaChevronRot"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = if (perfilInicial == null) "Nuevo Perfil de Venta" else "Editar Perfil",
                fontWeight = FontWeight.Black,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = nombre,
                    onValueChange = { nombre = it },
                    label = { Text("Nombre (Ej: Botanas Delisa)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = DelisaRed,
                        focusedLabelColor = DelisaRed,
                        cursorColor = DelisaRed
                    )
                )

                Text("Marca Principal", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = DelisaRed)

                Box {
                    OutlinedCard(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            expandedMarcas = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(
                            width = if (expandedMarcas) 1.4.dp else 1.dp,
                            color = if (expandedMarcas) DelisaRed else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(marcaSeleccionada, fontWeight = FontWeight.SemiBold)
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = null,
                                modifier = Modifier.rotate(marcaChevronRot)
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = expandedMarcas,
                        onDismissRequest = { expandedMarcas = false },
                        modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                    ) {
                        marcas.forEach { m ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = m,
                                        fontWeight = if (m == marcaSeleccionada) FontWeight.Black else FontWeight.Medium,
                                        color = if (m == marcaSeleccionada) DelisaRed else MaterialTheme.colorScheme.onSurface
                                    )
                                },
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    marcaSeleccionada = m
                                    expandedMarcas = false
                                    categoriasSeleccionadas.clear()
                                }
                            )
                        }
                    }
                }

                Text("Categorías (Si no eliges, entra toda la marca)", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = DelisaRed)

                val categoriasDisponibles = categoriasMap[marcaSeleccionada] ?: emptyList()

                if (categoriasDisponibles.isEmpty()) {
                    Text(
                        text = "No hay categorías registradas para esta marca.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        mainAxisSpacing = 8.dp,
                        crossAxisSpacing = 4.dp
                    ) {
                        categoriasDisponibles.forEach { cat ->
                            val isSelected = categoriasSeleccionadas.contains(cat)
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (isSelected) categoriasSeleccionadas.remove(cat) else categoriasSeleccionadas.add(cat)
                                },
                                label = { Text(cat, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = DelisaRed,
                                    selectedLabelColor = Color.White
                                )
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (nombre.isNotBlank()) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val filtro = FiltroPerfil(marcaSeleccionada, categoriasSeleccionadas.toList())
                        onSave(PerfilVenta(perfilInicial?.id ?: "", nombre, listOf(filtro)))
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("GUARDAR", color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
fun FlowRow(
    modifier: Modifier = Modifier,
    mainAxisSpacing: androidx.compose.ui.unit.Dp = 0.dp,
    crossAxisSpacing: androidx.compose.ui.unit.Dp = 0.dp,
    content: @Composable () -> Unit
) {
    androidx.compose.ui.layout.Layout(content = content, modifier = modifier) { measurables, constraints ->
        val placeholders = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val rows = mutableListOf<MutableList<androidx.compose.ui.layout.Placeable>>()
        var currentRow = mutableListOf<androidx.compose.ui.layout.Placeable>()
        var rowWidth = 0

        placeholders.forEach { placeable ->
            if (rowWidth + placeable.width + mainAxisSpacing.roundToPx() > constraints.maxWidth && currentRow.isNotEmpty()) {
                rows.add(currentRow)
                currentRow = mutableListOf()
                rowWidth = 0
            }
            currentRow.add(placeable)
            rowWidth += placeable.width + mainAxisSpacing.roundToPx()
        }
        if (currentRow.isNotEmpty()) rows.add(currentRow)

        val totalHeight = if (rows.isEmpty()) {
            0
        } else {
            rows.sumOf { row -> row.maxOf { it.height } } + (rows.size - 1) * crossAxisSpacing.roundToPx()
        }

        layout(constraints.maxWidth, totalHeight) {
            var y = 0
            rows.forEach { row ->
                var x = 0
                val rowHeight = row.maxOf { it.height }
                row.forEach { placeable ->
                    placeable.placeRelative(x, y)
                    x += placeable.width + mainAxisSpacing.roundToPx()
                }
                y += rowHeight + crossAxisSpacing.roundToPx()
            }
        }
    }
}

@Composable
fun UserSelectorCard(
    nombre: String,
    subtitulo: String,
    photoUrl: String? = null,
    icon: ImageVector? = null,
    isSelected: Boolean,
    isActiveUser: Boolean? = null,
    masterGlowAlpha: Float = 0.45f,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = when {
            isPressed -> 0.94f
            isSelected -> 1.03f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "cardScale"
    )

    val contentColor by animateColorAsState(
        targetValue = if (isSelected) DelisaRed else MaterialTheme.colorScheme.onSurface,
        animationSpec = tween(220),
        label = "contentColor"
    )
    val borderColor by animateColorAsState(
        targetValue = if (isSelected) DelisaRed.copy(alpha = 0.85f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.12f),
        animationSpec = tween(220),
        label = "borderColor"
    )
    val elevation by animateDpAsState(
        targetValue = when {
            isPressed -> 2.dp
            isSelected -> 7.dp
            else -> 3.dp
        },
        animationSpec = tween(180),
        label = "elevation"
    )
    val shadowTint = if (isSelected) DelisaRed.copy(alpha = 0.42f) else Color.Black.copy(alpha = 0.14f)
    val statusDotColor = when (isActiveUser) {
        true -> DelisaGreen
        false -> DelisaRed
        null -> null
    }

    Card(
        modifier = modifier
            .size(width = 138.dp, height = 132.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = elevation,
                shape = RoundedCornerShape(22.dp),
                ambientColor = shadowTint,
                spotColor = shadowTint
            )
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = DelisaRed.copy(alpha = 0.12f)),
                onClick = onClick
            ),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(if (isSelected) 1.8.dp else 0.8.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(if (isSelected) DelisaRed.copy(alpha = 0.04f) else Color.Transparent)
                .padding(horizontal = 10.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(60.dp)
                    .drawBehind {
                        if (isSelected) {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(DelisaRed.copy(alpha = masterGlowAlpha * 0.36f), Color.Transparent),
                                    center = center,
                                    radius = size.width * 0.62f
                                ),
                                radius = size.width * 0.62f
                            )
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(if (isSelected) DelisaRed.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .border(
                            width = if (isSelected) 1.6.dp else 1.dp,
                            color = if (isSelected) DelisaRed.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.18f),
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (!photoUrl.isNullOrEmpty()) {
                        AsyncImage(
                            model = photoUrl,
                            placeholder = painterResource(R.drawable.repartidor),
                            error = painterResource(R.drawable.repartidor),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = icon ?: Icons.Default.Person,
                            contentDescription = null,
                            tint = if (isSelected) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(25.dp)
                        )
                    }
                }

                // Indicador de cuenta activa / suspendida fuera de AsyncImage
                if (statusDotColor != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 3.dp, bottom = 3.dp)
                            .size(13.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(2.dp)
                            .clip(CircleShape)
                            .background(statusDotColor)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Text(
                text = nombre,
                fontSize = 13.sp,
                fontWeight = if (isSelected) FontWeight.Black else FontWeight.Bold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = subtitulo,
                fontSize = 10.sp,
                color = if (isSelected) contentColor.copy(alpha = 0.78f) else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
fun FormTextField(value: String, onValueChange: (String) -> Unit, label: String, icon: ImageVector) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val iconTint by animateColorAsState(
        targetValue = if (isFocused) DelisaRed else DelisaRed.copy(alpha = 0.78f),
        animationSpec = tween(180),
        label = "formFieldIconTint"
    )

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        leadingIcon = { Icon(icon, null, tint = iconTint) },
        interactionSource = interactionSource,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = DelisaRed,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
            focusedLabelColor = DelisaRed,
            cursorColor = DelisaRed,
            focusedTextColor = MaterialTheme.colorScheme.onSurface,
            unfocusedTextColor = MaterialTheme.colorScheme.onSurface
        ),
        singleLine = true
    )
}

@Composable
fun DelisaThinkingAnimation() {
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val scale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.09f,
        animationSpec = infiniteRepeatable(
            animation = tween(800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "scale"
    )
    val alpha by infiniteTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "alpha"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.graphicsLayer(scaleX = scale, scaleY = scale)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(52.dp),
                color = DelisaRed,
                strokeWidth = 3.dp,
                trackColor = DelisaRed.copy(alpha = 0.12f)
            )
            Icon(Icons.Default.AutoAwesome, null, tint = DelisaRed, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Delisa IA está analizando...",
            style = MaterialTheme.typography.labelMedium,
            color = DelisaRed,
            fontWeight = FontWeight.Black,
            modifier = Modifier.graphicsLayer(alpha = alpha)
        )
    }
}

fun createImageFile3(context: android.content.Context): File {
    val dir = File(context.filesDir, "usuarios")
    if (!dir.exists()) dir.mkdirs()
    return File(dir, "u_${System.currentTimeMillis()}.jpg")
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
fun UsuariosAdminPreview() {
    val users = listOf(
        UsuarioEntity("1", "Lizeth Flores", "Gerente", "Si", ""),
        UsuarioEntity("2", "Juan Perez", "Vendedor", "Si", "")
    )
    DeliveryTheme {
        PantallaUsuariosAdminContent(
            uiState = UsuariosAdminUiState(usuarios = users),
            imgBitmap = null,
            onBack = {},
            onUserSelect = {},
            onImageSourceSelected = {},
            onValidateLicense = {},
            onValidateINE = {},
            onSave = { _, _, _, _, _, _, _ -> },
            onDelete = { _, _ -> },
            onRutaSelect = {},
            onRutaClear = {},
            onConfirmRuta = {},
            onCancelRuta = {},
            onClearNombreIA = {},
            onAgregarPerfil = {},
            onEliminarPerfil = {},
            onActualizarPerfil = {}
        )
    }
}
