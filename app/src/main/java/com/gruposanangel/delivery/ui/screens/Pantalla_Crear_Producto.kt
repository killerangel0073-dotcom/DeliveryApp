package com.gruposanangel.delivery.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage
import com.gruposanangel.delivery.ui.theme.*
import com.gruposanangel.delivery.utilidades.DialogoSeleccionImagen
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import java.io.File
import java.io.FileOutputStream
import java.util.*

@Composable
fun CrearProductoScreen(navController: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isPreview = LocalInspectionMode.current
    val viewModel: ProductoFormViewModel = viewModel()
    val configState by viewModel.uiState.collectAsState()

    var isGuardando by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var imageBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var imageFile by remember { mutableStateOf<File?>(null) }
    var todosLosProductos by remember { mutableStateOf<List<Map<String, Any>>>(emptyList()) }

    LaunchedEffect(Unit) {
        if (!isPreview) {
            try {
                val snap = FirebaseFirestore.getInstance()
                    .collection("producto")
                    .whereEqualTo("activo", true)
                    .get()
                    .await()
                todosLosProductos = snap.documents.mapNotNull { it.data?.plus("id" to it.id) }
            } catch (_: Exception) { }
        }
    }

    fun mostrarError(msg: String) {
        errorMessage = msg
        scope.launch {
            delay(2500)
            if (errorMessage == msg) errorMessage = null
        }
    }

    val launcherGallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            scope.launch(Dispatchers.IO) {
                try {
                    val file = createImageFile2(context)
                    context.contentResolver.openInputStream(it)?.use { input ->
                        FileOutputStream(file).use { output -> input.copyTo(output) }
                    }
                    val bmp = BitmapFactory.decodeFile(file.absolutePath)
                    withContext(Dispatchers.Main) {
                        imageFile = file
                        imageBitmap = bmp
                    }
                } catch (_: Exception) {
                    withContext(Dispatchers.Main) {
                        mostrarError("No se pudo cargar la imagen seleccionada")
                    }
                }
            }
        }
    }

    val launcherCamera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bmp ->
        bmp?.let {
            scope.launch(Dispatchers.IO) {
                try {
                    val file = createImageFile2(context)
                    FileOutputStream(file).use { out -> it.compress(Bitmap.CompressFormat.JPEG, 85, out) }
                    withContext(Dispatchers.Main) {
                        imageFile = file
                        imageBitmap = it
                    }
                } catch (_: Exception) {
                    withContext(Dispatchers.Main) {
                        mostrarError("No se pudo procesar la foto capturada")
                    }
                }
            }
        }
    }

    val isDark = if (isPreview) false else ThemeConfig.isActuallyDark
    DeliveryTheme(darkTheme = isDark) {
        CrearProductoContent(
            isLoading = isGuardando,
            errorMessage = errorMessage,
            imageBitmap = imageBitmap,
            marcas = configState.marcas,
            categoriasMap = configState.categoriasPorMarca,
            todosLosProductos = todosLosProductos,
            onBack = { navController.popBackStack() },
            onImageSourceSelected = { isCamera ->
                if (isCamera) launcherCamera.launch(null) else launcherGallery.launch("image/*")
            },
            onGuardar = { n, m, c, s, d, p, cu, ud, gv, pc, ce, at, esCompuesto, ingredientes ->
                if (isGuardando) return@CrearProductoContent
                if (imageFile == null) return@CrearProductoContent mostrarError("Agrega una fotografía del producto")
                if (n.isBlank()) return@CrearProductoContent mostrarError("El nombre del producto es requerido")
                if (m.isBlank()) return@CrearProductoContent mostrarError("Selecciona una marca")
                if (c.isBlank()) return@CrearProductoContent mostrarError("Selecciona una categoría")
                if (esCompuesto && ingredientes.isEmpty()) return@CrearProductoContent mostrarError("Añade al menos un ingrediente para el producto compuesto")
                if (p <= 0.0) return@CrearProductoContent mostrarError("Ingresa un precio al público válido")

                if (!isPreview) {
                    scope.launch {
                        isGuardando = true
                        errorMessage = null
                        try {
                            val ref = FirebaseStorage.getInstance().reference.child("productos/${UUID.randomUUID()}.jpg")
                            ref.putFile(Uri.fromFile(imageFile!!)).await()
                            val url = ref.downloadUrl.await().toString()
                            FirebaseFirestore.getInstance().collection("producto").add(
                                mapOf(
                                    "nombre" to n.trim(),
                                    "marca" to m,
                                    "categoria" to c,
                                    "subcategoria" to s,
                                    "descripcion" to d.trim(),
                                    "precio" to p,
                                    "imagenUrl" to url,
                                    "activo" to true,
                                    "cantidadUnitario" to (cu.toLongOrNull() ?: 0L),
                                    "unidadesPorDisplay" to (ud.toLongOrNull() ?: 0L),
                                    "gramosVenta" to (gv.toLongOrNull() ?: 0L),
                                    "precioCompra" to pc,
                                    "costoEmpaque" to ce,
                                    "aplicaTransporte" to at,
                                    "esCompuesto" to esCompuesto,
                                    "ingredientes" to ingredientes.map {
                                        mapOf(
                                            "id" to it.id,
                                            "nombre" to it.nombre,
                                            "gramos" to it.gramos
                                        )
                                    }
                                )
                            ).await()
                            Toast.makeText(context, "Producto creado con éxito", Toast.LENGTH_SHORT).show()
                            navController.popBackStack()
                        } catch (_: Exception) {
                            mostrarError("Error al guardar el producto. Intenta de nuevo.")
                        } finally {
                            isGuardando = false
                        }
                    }
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CrearProductoContent(
    isLoading: Boolean,
    errorMessage: String?,
    imageBitmap: Bitmap?,
    marcas: List<String> = emptyList(),
    categoriasMap: Map<String, List<String>> = emptyMap(),
    todosLosProductos: List<Map<String, Any>> = emptyList(),
    onBack: () -> Unit,
    onImageSourceSelected: (Boolean) -> Unit,
    onGuardar: (String, String, String, String, String, Double, String, String, String, Double, Double, Boolean, Boolean, List<IngredienteBusqueda>) -> Unit
) {
    val haptic = LocalHapticFeedback.current

    var nombre by remember { mutableStateOf(TextFieldValue("")) }
    var descripcion by remember { mutableStateOf(TextFieldValue("")) }
    var precio by remember { mutableStateOf(TextFieldValue("")) }
    var cantidadUnitario by remember { mutableStateOf(TextFieldValue("")) }
    var unidadesPorDisplay by remember { mutableStateOf(TextFieldValue("")) }
    var gramosVenta by remember { mutableStateOf(TextFieldValue("")) }
    var precioCompra by remember { mutableStateOf(TextFieldValue("")) }
    var costoEmpaque by remember { mutableStateOf(TextFieldValue("")) }
    var aplicaTransporte by remember { mutableStateOf(true) }
    var esCompuesto by remember { mutableStateOf(false) }
    val ingredientes = remember { mutableStateListOf<IngredienteBusqueda>() }
    var showAddIngredientDialog by remember { mutableStateOf(false) }
    var marca by rememberSaveable { mutableStateOf("") }
    var categoria by rememberSaveable { mutableStateOf("") }
    var subcategoria by rememberSaveable { mutableStateOf("") }
    var showDialog by remember { mutableStateOf(false) }

    // Animaciones de entrada escalonadas
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }

    val photoAlpha by animateFloatAsState(if (appeared) 1f else 0f, tween(240), label = "cpPhotoAlpha")
    val photoTransY by animateFloatAsState(if (appeared) 0f else -16f, tween(260, easing = FastOutSlowInEasing), label = "cpPhotoY")
    val formAlpha by animateFloatAsState(if (appeared) 1f else 0f, tween(260, delayMillis = 60), label = "cpFormAlpha")
    val formTransY by animateFloatAsState(if (appeared) 0f else 22f, tween(280, delayMillis = 60, easing = FastOutSlowInEasing), label = "cpFormY")

    // Interacción foto
    val photoInteraction = remember { MutableInteractionSource() }
    val photoPressed by photoInteraction.collectIsPressedAsState()
    val photoScale by animateFloatAsState(
        targetValue = if (photoPressed && !isLoading) 0.96f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "cpPhotoScale"
    )

    // Interacción botón principal
    val saveInteraction = remember { MutableInteractionSource() }
    val savePressed by saveInteraction.collectIsPressedAsState()
    val saveScale by animateFloatAsState(
        targetValue = if (savePressed && !isLoading) 0.97f else 1f,
        animationSpec = tween(90),
        label = "cpSaveScale"
    )
    val sheenTransition = rememberInfiniteTransition(label = "cpSaveSheen")
    val sheenProgress by sheenTransition.animateFloat(
        initialValue = -0.35f,
        targetValue = 1.65f,
        animationSpec = infiniteRepeatable(
            animation = tween(2800, delayMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "cpSaveSheenProgress"
    )

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = "NUEVO PRODUCTO",
                        fontWeight = FontWeight.Black,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                },
                navigationIcon = {
                    IconButton(
                        enabled = !isLoading,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onBack()
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = DelisaRed)
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 📸 CONTENEDOR DE FOTO (Estilo Opción A: 176.dp borde a borde)
            Box(
                modifier = Modifier
                    .size(188.dp)
                    .graphicsLayer {
                        alpha = photoAlpha
                        translationY = photoTransY
                        scaleX = photoScale
                        scaleY = photoScale
                    },
                contentAlignment = Alignment.Center
            ) {
                if (imageBitmap == null) {
                    ProductoPhotoAura()
                }

                Card(
                    modifier = Modifier
                        .size(176.dp)
                        .clickable(
                            interactionSource = photoInteraction,
                            indication = null,
                            enabled = !isLoading
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            showDialog = true
                        },
                    shape = RoundedCornerShape(26.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                    border = BorderStroke(
                        width = 2.dp,
                        color = if (imageBitmap != null) DelisaGreenDark.copy(alpha = 0.6f) else DelisaRed.copy(alpha = 0.35f)
                    )
                ) {
                    AnimatedContent(
                        targetState = imageBitmap,
                        transitionSpec = {
                            (fadeIn(tween(220)) + scaleIn(
                                initialScale = 0.88f,
                                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy)
                            )).togetherWith(fadeOut(tween(150)))
                        },
                        label = "cpFotoContent"
                    ) { bmp ->
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Foto del producto",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(26.dp))
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(DelisaRed.copy(alpha = 0.05f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(16.dp)
                                ) {
                                    Surface(
                                        color = DelisaRed.copy(alpha = 0.12f),
                                        shape = CircleShape,
                                        modifier = Modifier.size(56.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Outlined.AddAPhoto,
                                                contentDescription = null,
                                                tint = DelisaRed,
                                                modifier = Modifier.size(28.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = "Foto del producto",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }
                }

                // Botón circular flotante de cámara
                Surface(
                    shape = CircleShape,
                    color = if (isLoading) Color.Gray else DelisaRed,
                    shadowElevation = 6.dp,
                    border = BorderStroke(2.5.dp, MaterialTheme.colorScheme.surface),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = (-2).dp, y = (-2).dp)
                        .size(44.dp)
                        .clickable(enabled = !isLoading) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            showDialog = true
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.PhotoCamera,
                            contentDescription = "Seleccionar foto",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            // 📋 TARJETA DEL FORMULARIO
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = formAlpha
                        translationY = formTransY
                    },
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    FormSectionTitle(
                        icon = Icons.Outlined.Inventory2,
                        titulo = "Información general"
                    )

                    ModernField("Nombre del producto", nombre, Icons.Outlined.Label) { nombre = it }
                    DropdownField(
                        label = "Marca",
                        value = marca,
                        options = marcas.ifEmpty { listOf("Delisa", "El Cazador") },
                        icon = Icons.Outlined.Bookmark
                    ) {
                        marca = it
                        categoria = ""
                        subcategoria = ""
                    }
                    DropdownField(
                        label = "Categoría",
                        value = categoria,
                        options = categoriasMap[marca].orEmpty(),
                        icon = Icons.Outlined.Category,
                        enabled = marca.isNotEmpty()
                    ) {
                        categoria = it
                        subcategoria = ""
                    }
                    DropdownField(
                        label = "Subcategoría",
                        value = subcategoria,
                        options = emptyList(),
                        icon = Icons.Outlined.Layers,
                        enabled = false
                    ) { subcategoria = it }
                    ModernField("Descripción", descripcion, Icons.Outlined.Description, maxLines = 3) { descripcion = it }

                    // --- SECCIÓN DE PRODUCTO COMPUESTO (MIX) ---
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Producto Compuesto (Mix)", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                                Text("Activa si se arma con otros productos (Ej. Mix Bandera)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(
                                checked = esCompuesto,
                                onCheckedChange = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    esCompuesto = it
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = DelisaRed)
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = esCompuesto,
                        enter = fadeIn(tween(220)) + expandVertically(tween(240)),
                        exit = fadeOut(tween(150)) + shrinkVertically(tween(180))
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            FormSectionTitle(
                                icon = Icons.Outlined.Blender,
                                titulo = "Ingredientes del mix"
                            )

                            ingredientes.forEachIndexed { index, ing ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = ing.nombre,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "Base: ${ing.id.takeLast(6)}",
                                                fontSize = 10.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        OutlinedTextField(
                                            value = if (ing.gramos == 0.0) "" else ing.gramos.toString(),
                                            onValueChange = {
                                                val newVal = it.toDoubleOrNull() ?: 0.0
                                                ingredientes[index] = ing.copy(gramos = newVal)
                                            },
                                            label = { Text("Gramos", fontSize = 10.sp) },
                                            suffix = { Text("g") },
                                            modifier = Modifier.width(96.dp),
                                            shape = RoundedCornerShape(12.dp),
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            singleLine = true,
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = DelisaRed,
                                                focusedLabelColor = DelisaRed,
                                                unfocusedBorderColor = MaterialTheme.colorScheme.outline
                                            )
                                        )
                                        IconButton(
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                ingredientes.removeAt(index)
                                            }
                                        ) {
                                            Icon(Icons.Outlined.Delete, contentDescription = "Quitar", tint = DelisaRed)
                                        }
                                    }
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showAddIngredientDialog = true
                                },
                                modifier = Modifier.fillMaxWidth().height(46.dp),
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.2.dp, DelisaRed.copy(alpha = 0.5f))
                            ) {
                                Icon(Icons.Outlined.Add, null, tint = DelisaRed, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("AÑADIR INGREDIENTE", fontSize = 12.sp, fontWeight = FontWeight.Black, color = DelisaRed)
                            }

                            val costoSugerido = ingredientes.sumOf { ing ->
                                val prodBase = todosLosProductos.find { it["id"] == ing.id }
                                val pCompraBase = (prodBase?.get("precioCompra") as? Number)?.toDouble() ?: 0.0
                                val cUnitBase = (prodBase?.get("cantidadUnitario") as? Number)?.toDouble() ?: 0.0
                                if (cUnitBase > 0.0) (pCompraBase / cUnitBase) * ing.gramos else 0.0
                            }
                            val costoFinalMix = costoSugerido + ((costoEmpaque.text.toDoubleOrNull() ?: 0.0) / 100.0)

                            AnimatedVisibility(visible = costoFinalMix > 0) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = DelisaGreenDark.copy(alpha = 0.1f),
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, DelisaGreenDark.copy(alpha = 0.25f))
                                ) {
                                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Outlined.Analytics, null, tint = DelisaGreenDark)
                                        Spacer(Modifier.width(12.dp))
                                        Column {
                                            Text("Costo de Producción Sugerido", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(
                                                "$ ${String.format(Locale.US, "%.2f", costoFinalMix)}",
                                                fontWeight = FontWeight.Black,
                                                fontSize = 16.sp,
                                                color = DelisaGreenDark
                                            )
                                            Text("* Incluye ingredientes base + empaque.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }

                            val sumaGramos = ingredientes.sumOf { it.gramos }
                            LaunchedEffect(sumaGramos) {
                                gramosVenta = TextFieldValue(sumaGramos.toInt().toString())
                            }
                            ModernField(
                                label = "Gramos Totales Mix",
                                value = gramosVenta,
                                icon = Icons.Outlined.Scale,
                                keyboardType = KeyboardType.Number,
                                visualTransformation = SuffixVisualTransformation(" g"),
                                textAlign = TextAlign.End
                            ) {
                                if (it.text.all { c -> c.isDigit() }) gramosVenta = it
                            }
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)
                    )

                    FormSectionTitle(
                        icon = Icons.Outlined.Calculate,
                        titulo = "Configuración de compra y precios"
                    )

                    AnimatedVisibility(
                        visible = !esCompuesto,
                        enter = fadeIn(tween(220)) + expandVertically(tween(240)),
                        exit = fadeOut(tween(150)) + shrinkVertically(tween(180))
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(Modifier.weight(1f)) {
                                    ModernField(
                                        label = "Peso bolsa o caja",
                                        value = cantidadUnitario,
                                        icon = Icons.Outlined.Scale,
                                        keyboardType = KeyboardType.Number,
                                        visualTransformation = SuffixVisualTransformation(" g"),
                                        textAlign = TextAlign.End
                                    ) {
                                        if (it.text.all { c -> c.isDigit() } && it.text.length <= 6) {
                                            cantidadUnitario = it
                                        }
                                    }
                                }
                                Box(Modifier.weight(1f)) {
                                    ModernField(
                                        label = "Unid. por display",
                                        value = unidadesPorDisplay,
                                        icon = Icons.Outlined.Inventory2,
                                        keyboardType = KeyboardType.Number,
                                        visualTransformation = NumericRtlVisualTransformation(),
                                        textAlign = TextAlign.End
                                    ) {
                                        if (it.text.all { c -> c.isDigit() } && it.text.length <= 4) {
                                            unidadesPorDisplay = it
                                        }
                                    }
                                }
                            }

                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(Modifier.weight(1f)) {
                                    ModernField(
                                        label = "Precio bolsa/caja",
                                        value = precioCompra,
                                        icon = Icons.Outlined.ShoppingBag,
                                        keyboardType = KeyboardType.Number,
                                        visualTransformation = CurrencyVisualTransformation(),
                                        textAlign = TextAlign.End
                                    ) {
                                        if (it.text.all { c -> c.isDigit() } && it.text.length <= 7) {
                                            precioCompra = it
                                        }
                                    }
                                }
                                Box(Modifier.weight(1f)) {
                                    ModernField(
                                        label = "Peso por bolsita",
                                        value = gramosVenta,
                                        icon = Icons.Outlined.Scale,
                                        keyboardType = KeyboardType.Number,
                                        visualTransformation = SuffixVisualTransformation(" g"),
                                        textAlign = TextAlign.End
                                    ) {
                                        if (it.text.all { c -> c.isDigit() } && it.text.length <= 5) {
                                            gramosVenta = it
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.weight(1f)) {
                            ModernField(
                                label = "Costo empaque",
                                value = costoEmpaque,
                                icon = Icons.Outlined.ShoppingBasket,
                                keyboardType = KeyboardType.Number,
                                visualTransformation = CurrencyVisualTransformation(),
                                textAlign = TextAlign.End
                            ) {
                                if (it.text.all { c -> c.isDigit() } && it.text.length <= 7) {
                                    costoEmpaque = it
                                }
                            }
                        }
                        Box(Modifier.weight(1f)) {
                            ModernField(
                                label = "Precio público",
                                value = precio,
                                icon = Icons.Outlined.AttachMoney,
                                keyboardType = KeyboardType.Number,
                                visualTransformation = CurrencyVisualTransformation(),
                                textAlign = TextAlign.End
                            ) {
                                if (it.text.all { c -> c.isDigit() } && it.text.length <= 7) {
                                    precio = it
                                }
                            }
                        }
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("¿Cobrar Transporte?", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                                Text("Aplica costo de $5.00 por kilogramo", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(
                                checked = aplicaTransporte,
                                onCheckedChange = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    aplicaTransporte = it
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = DelisaRed)
                            )
                        }
                    }
                }
            }

            // 📊 CALCULADORA DE COSTOS EN TIEMPO REAL ANIMADA
            val pC = (precioCompra.text.toDoubleOrNull() ?: 0.0) / 100.0
            val gB = cantidadUnitario.text.toDoubleOrNull() ?: 0.0
            val gV = gramosVenta.text.toDoubleOrNull() ?: 0.0
            val cE = (costoEmpaque.text.toDoubleOrNull() ?: 0.0) / 100.0
            val pV = (precio.text.toDoubleOrNull() ?: 0.0) / 100.0

            val costoMateriaPrima = if (esCompuesto) {
                ingredientes.sumOf { ing ->
                    val prodBase = todosLosProductos.find { it["id"] == ing.id }
                    val pCBase = (prodBase?.get("precioCompra") as? Number)?.toDouble() ?: 0.0
                    val cUBase = (prodBase?.get("cantidadUnitario") as? Number)?.toDouble() ?: 0.0
                    if (cUBase > 0.0) (pCBase / cUBase) * ing.gramos else 0.0
                }
            } else {
                if (gB > 0) (pC / gB) * gV else 0.0
            }
            val costoTransporte = if (aplicaTransporte) (gV / 1000.0) * 5.0 else 0.0
            val costoFinal = costoMateriaPrima + cE + costoTransporte
            val utilidad = pV - costoFinal
            val margen = if (pV > 0) (utilidad / pV) * 100 else 0.0

            AnimatedVisibility(
                visible = costoFinal > 0,
                enter = fadeIn(tween(240)) + expandVertically(tween(260)),
                exit = fadeOut(tween(180)) + shrinkVertically(tween(200))
            ) {
                AnalisisCostoRealCard(
                    etiquetaMateria = if (esCompuesto) "MATERIAL MIX" else "MATERIA PRIMA",
                    costoMateria = costoMateriaPrima,
                    costoEmpaque = cE,
                    costoTransporte = costoTransporte,
                    costoFinal = costoFinal,
                    utilidad = utilidad,
                    margen = margen,
                    modifier = Modifier.padding(top = 16.dp)
                )
            }

            // ⚠️ BANNER DE ERROR ANIMADO
            AnimatedVisibility(
                visible = errorMessage != null,
                enter = fadeIn(tween(180)) + expandVertically(tween(200)),
                exit = fadeOut(tween(150)) + shrinkVertically(tween(180))
            ) {
                errorMessage?.let { msg ->
                    Surface(
                        color = DelisaRed.copy(alpha = 0.1f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, DelisaRed.copy(alpha = 0.3f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Outlined.ErrorOutline, null, tint = DelisaRed, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = msg,
                                color = DelisaRed,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            // 🟥 BOTÓN CREAR PRODUCTO CON SHEEN Y FEEDBACK DE CARGA
            Button(
                onClick = {
                    if (isLoading) return@Button
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onGuardar(
                        nombre.text,
                        marca,
                        categoria,
                        subcategoria,
                        descripcion.text,
                        (precio.text.toDoubleOrNull() ?: 0.0) / 100.0,
                        cantidadUnitario.text,
                        unidadesPorDisplay.text,
                        gramosVenta.text,
                        (precioCompra.text.toDoubleOrNull() ?: 0.0) / 100.0,
                        (costoEmpaque.text.toDoubleOrNull() ?: 0.0) / 100.0,
                        aplicaTransporte,
                        esCompuesto,
                        ingredientes.toList()
                    )
                },
                enabled = !isLoading,
                interactionSource = saveInteraction,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .graphicsLayer {
                        scaleX = saveScale
                        scaleY = saveScale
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
                                    start = Offset(startX - 110f, 0f),
                                    end = Offset(startX + 110f, size.height)
                                )
                            )
                        }
                    },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = DelisaRed,
                    disabledContainerColor = DelisaRed.copy(alpha = 0.8f),
                    contentColor = Color.White,
                    disabledContentColor = Color.White
                )
            ) {
                AnimatedContent(
                    targetState = isLoading,
                    transitionSpec = {
                        (fadeIn(tween(150)) + scaleIn(initialScale = 0.9f, animationSpec = tween(150)))
                            .togetherWith(fadeOut(tween(100)))
                    },
                    label = "cpSaveContent"
                ) { guardando ->
                    if (guardando) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.5.dp
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("CREANDO PRODUCTO...", fontWeight = FontWeight.Black, color = Color.White)
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.AddCircleOutline, null, tint = Color.White, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("CREAR PRODUCTO", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, color = Color.White)
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showDialog) {
        DialogoSeleccionImagen(
            onDismiss = { showDialog = false },
            onCameraSelected = { onImageSourceSelected(true); showDialog = false },
            onGallerySelected = { onImageSourceSelected(false); showDialog = false }
        )
    }

    // --- DIÁLOGO PARA SELECCIONAR INGREDIENTES ---
    if (showAddIngredientDialog) {
        var query by remember { mutableStateOf("") }
        val filtrados = remember(todosLosProductos, query, ingredientes.size) {
            todosLosProductos.filter { prod ->
                val id = prod["id"]?.toString() ?: ""
                val nombreP = prod["nombre"] as? String ?: ""
                ingredientes.none { it.id == id } &&
                    nombreP.contains(query, ignoreCase = true)
            }
        }

        AlertDialog(
            onDismissRequest = { showAddIngredientDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    "Añadir Ingrediente",
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Column(Modifier.height(380.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("Buscar producto...") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        leadingIcon = { Icon(Icons.Outlined.Search, null, tint = DelisaRed) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = DelisaRed,
                            focusedLabelColor = DelisaRed,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline
                        )
                    )
                    Spacer(Modifier.height(10.dp))
                    if (filtrados.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "Sin productos disponibles",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    } else {
                        LazyColumn(Modifier.weight(1f)) {
                            items(filtrados, key = { it["id"]?.toString() ?: it.hashCode().toString() }) { prod ->
                                val id = prod["id"]?.toString() ?: ""
                                val nombreP = prod["nombre"]?.toString() ?: ""

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            ingredientes.add(IngredienteBusqueda(id, nombreP, 0.0))
                                            showAddIngredientDialog = false
                                        }
                                        .padding(horizontal = 10.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        color = DelisaRed.copy(alpha = 0.1f),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Outlined.Inventory2, null, tint = DelisaRed, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        text = nombreP,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.08f))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAddIngredientDialog = false }) {
                    Text("CERRAR", fontWeight = FontWeight.Bold, color = DelisaRed)
                }
            }
        )
    }
}

@Composable
internal fun ProductoPhotoAura() {
    val infiniteTransition = rememberInfiniteTransition(label = "prodPhotoAura")
    val auraScale by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "prodPhotoAuraScale"
    )
    val auraAlpha by infiniteTransition.animateFloat(
        initialValue = 0.14f,
        targetValue = 0.03f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "prodPhotoAuraAlpha"
    )
    Box(
        modifier = Modifier
            .size(186.dp)
            .graphicsLayer {
                scaleX = auraScale
                scaleY = auraScale
            }
            .background(DelisaRed.copy(alpha = auraAlpha), RoundedCornerShape(30.dp))
    )
}

@Composable
internal fun FormSectionTitle(icon: ImageVector, titulo: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Surface(
            color = DelisaRed.copy(alpha = 0.11f),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.size(30.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = DelisaRed, modifier = Modifier.size(17.dp))
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = titulo,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Black,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
internal fun AnalisisCostoRealCard(
    etiquetaMateria: String,
    costoMateria: Double,
    costoEmpaque: Double,
    costoTransporte: Double,
    costoFinal: Double,
    utilidad: Double,
    margen: Double,
    modifier: Modifier = Modifier
) {
    val colorEstado by animateColorAsState(
        targetValue = if (utilidad > 0) DelisaGreenDark else DelisaRed,
        animationSpec = tween(250),
        label = "analisisColorEstado"
    )
    val margenAnimado by animateFloatAsState(
        targetValue = margen.toFloat(),
        animationSpec = tween(280, easing = FastOutSlowInEasing),
        label = "analisisMargenAnim"
    )
    val utilidadAnimada by animateFloatAsState(
        targetValue = utilidad.toFloat(),
        animationSpec = tween(280, easing = FastOutSlowInEasing),
        label = "analisisUtilidadAnim"
    )

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = BorderStroke(1.dp, colorEstado.copy(alpha = 0.3f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                color = colorEstado.copy(alpha = 0.11f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(Icons.Outlined.Analytics, null, tint = colorEstado, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "ANÁLISIS DE COSTO REAL",
                        fontWeight = FontWeight.Black,
                        fontSize = 12.sp,
                        color = colorEstado
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CostoMetricChip(
                    label = etiquetaMateria,
                    value = "$ ${String.format(Locale.US, "%.2f", costoMateria)}",
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
                CostoMetricChip(
                    label = "EMPAQUE",
                    value = "$ ${String.format(Locale.US, "%.2f", costoEmpaque)}",
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
                CostoMetricChip(
                    label = "TRANSPORTE",
                    value = "$ ${String.format(Locale.US, "%.2f", costoTransporte)}",
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CostoMetricChip(
                    label = "COSTO FINAL",
                    value = "$ ${String.format(Locale.US, "%.2f", costoFinal)}",
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
                CostoMetricChip(
                    label = "UTILIDAD",
                    value = "$ ${String.format(Locale.US, "%.2f", utilidadAnimada.toDouble())}",
                    valueColor = colorEstado,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }

            Surface(
                color = colorEstado.copy(alpha = 0.08f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                ) {
                    Text(
                        text = "MARGEN ESTIMADO: ",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "${String.format(Locale.US, "%.1f", margenAnimado.toDouble())}%",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Black,
                        color = colorEstado
                    )
                }
            }
        }
    }
}

@Composable
private fun CostoMetricChip(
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
                .padding(horizontal = 8.dp, vertical = 9.dp),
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
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DropdownField(
    label: String,
    value: String,
    options: List<String>,
    icon: ImageVector,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded && enabled,
        onExpandedChange = { if (enabled) expanded = !expanded },
        modifier = modifier.fillMaxWidth()
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text(label) },
            leadingIcon = { Icon(icon, null, tint = if (enabled) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.menuAnchor().fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = DelisaRed,
                focusedLabelColor = DelisaRed,
                focusedTextColor = MaterialTheme.colorScheme.onSurface,
                unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                disabledTextColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                disabledBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f),
                disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
            )
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(MaterialTheme.colorScheme.surface)
        ) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = { Text(opt, color = MaterialTheme.colorScheme.onSurface) },
                    onClick = { expanded = false; onSelect(opt) }
                )
            }
        }
    }
}

@Composable
fun ModernField(
    label: String,
    value: TextFieldValue,
    icon: ImageVector,
    maxLines: Int = 1,
    prefix: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    textAlign: TextAlign = TextAlign.Start,
    onChange: (TextFieldValue) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(icon, null, tint = DelisaRed) },
        prefix = if (prefix != null) { { Text(prefix, color = MaterialTheme.colorScheme.onSurface) } } else null,
        maxLines = maxLines,
        singleLine = maxLines == 1,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        visualTransformation = visualTransformation,
        textStyle = LocalTextStyle.current.copy(textAlign = textAlign),
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = DelisaRed,
            focusedLabelColor = DelisaRed,
            focusedTextColor = MaterialTheme.colorScheme.onSurface,
            unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline
        )
    )
}

class CurrencyVisualTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val rawText = text.text
        if (rawText.isEmpty()) {
            return TransformedText(AnnotatedString("$ 0.00"), object : OffsetMapping {
                override fun originalToTransformed(offset: Int): Int = 6
                override fun transformedToOriginal(offset: Int): Int = 0
            })
        }

        val digits = rawText.filter { it.isDigit() }
        val value = digits.toDoubleOrNull() ?: 0.0
        val formatted = "$ " + String.format(Locale.US, "%.2f", value / 100.0)

        val offsetMapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = formatted.length
            override fun transformedToOriginal(offset: Int): Int = rawText.length
        }

        return TransformedText(AnnotatedString(formatted), offsetMapping)
    }
}

class SuffixVisualTransformation(val suffix: String) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val rawText = text.text
        val formatted = rawText + suffix
        val offsetMapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = offset
            override fun transformedToOriginal(offset: Int): Int {
                if (offset > rawText.length) return rawText.length
                return offset
            }
        }
        return TransformedText(AnnotatedString(formatted), offsetMapping)
    }
}

class NumericRtlVisualTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val rawText = text.text
        val offsetMapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = rawText.length
            override fun transformedToOriginal(offset: Int): Int = rawText.length
        }
        return TransformedText(text, offsetMapping)
    }
}

@Composable
fun CostoMiniItem(label: String, value: String, color: Color = Color.Unspecified) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 15.sp, fontWeight = FontWeight.Black, color = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurface else color)
    }
}

fun createImageFile2(context: android.content.Context): File {
    val dir = File(context.filesDir, "productos")
    if (!dir.exists()) dir.mkdirs()
    return File(dir, "cp_${System.currentTimeMillis()}.jpg")
}

@Preview(showBackground = true, showSystemUi = true, name = "Crear Producto - Formulario")
@Composable
fun CrearProductoPreview() {
    DeliveryTheme {
        CrearProductoContent(false, null, null, emptyList(), emptyMap(), emptyList(), {}, {}, { _, _, _, _, _, _, _, _, _, _, _, _, _, _ -> })
    }
}
