@file:OptIn(ExperimentalMaterial3Api::class)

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
import androidx.navigation.compose.rememberNavController
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage
import com.gruposanangel.delivery.ui.theme.*
import com.gruposanangel.delivery.utilidades.DialogoSeleccionImagen
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import java.io.File
import java.io.FileOutputStream
import java.util.*

// 🔹 MODELO UNIFICADO EXCLUSIVO PARA ESTA PANTALLA
data class ProductoEditarModelo(
    val id: String,
    val nombre: String,
    val marca: String,
    val categoria: String,
    val subcategoria: String,
    val descripcion: String,
    val precio: Double,
    val imagenUrl: String,
    val cantidadUnitario: String = "",
    val unidadesPorDisplay: String = "",
    val gramosVenta: Long? = null,
    val precioCompra: Double = 0.0,
    val costoEmpaque: Double = 0.0,
    val aplicaTransporte: Boolean = true,
    val esCompuesto: Boolean = false,
    val ingredientes: List<IngredienteBusqueda> = emptyList()
)

data class IngredienteBusqueda(
    val id: String,
    val nombre: String,
    val gramos: Double,
    val precioCompraBase: Double = 0.0,
    val cantidadUnitarioBase: Double = 1.0
)

@Composable
fun DropdownFieldEditar(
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
        modifier = modifier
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
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    }
                )
            }
        }
    }
}

@Composable
fun ModernFieldEditar(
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

class CurrencyVisualTransformationEditar : VisualTransformation {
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

class SuffixVisualTransformationEditar(val suffix: String) : VisualTransformation {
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

class NumericRtlVisualTransformationEditar : VisualTransformation {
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
fun CostoMiniItemEditar(label: String, value: String, color: Color = Color.Unspecified) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 15.sp, fontWeight = FontWeight.Black, color = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurface else color)
    }
}

fun createImageFileEditar(context: android.content.Context): File {
    val dir = File(context.filesDir, "productos")
    if (!dir.exists()) dir.mkdirs()
    return File(dir, "producto_${System.currentTimeMillis()}.jpg")
}

@Composable
fun EditarProductoScreen(
    navController: NavController,
    productoId: String? = null,
    previewProducto: ProductoEditarModelo? = null
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val isPreview = LocalInspectionMode.current
    val configViewModel: ProductoFormViewModel = viewModel()
    val configState by configViewModel.uiState.collectAsState()

    // Campos de texto dinámicos vinculados
    var nombre by remember { mutableStateOf(TextFieldValue(previewProducto?.nombre ?: "")) }
    var descripcion by remember { mutableStateOf(TextFieldValue(previewProducto?.descripcion ?: "")) }
    var precio by remember {
        val cents = previewProducto?.precio?.let { (it * 100).toLong().toString() } ?: ""
        mutableStateOf(TextFieldValue(cents))
    }

    // Dropdowns vinculados
    var marca by rememberSaveable { mutableStateOf(previewProducto?.marca ?: "") }
    var categoria by rememberSaveable { mutableStateOf(previewProducto?.categoria ?: "") }
    var subcategoria by rememberSaveable { mutableStateOf(previewProducto?.subcategoria ?: "") }

    var cantidadUnitario by remember { mutableStateOf(TextFieldValue(previewProducto?.cantidadUnitario ?: "")) }
    var unidadesPorDisplay by remember { mutableStateOf(TextFieldValue(previewProducto?.unidadesPorDisplay ?: "")) }
    var gramosVenta by remember { mutableStateOf(TextFieldValue(previewProducto?.gramosVenta?.toString() ?: "")) }
    var precioCompra by remember {
        val cents = previewProducto?.precioCompra?.let { (it * 100).toLong().toString() } ?: ""
        mutableStateOf(TextFieldValue(cents))
    }
    var costoEmpaque by remember {
        val cents = previewProducto?.costoEmpaque?.let { (it * 100).toLong().toString() } ?: ""
        mutableStateOf(TextFieldValue(cents))
    }
    var aplicaTransporte by remember { mutableStateOf(previewProducto?.aplicaTransporte ?: true) }

    // --- CAMPOS PARA PRODUCTOS COMPUESTOS (MIXES) ---
    var esCompuesto by remember { mutableStateOf(previewProducto?.esCompuesto ?: false) }
    val ingredientes = remember { mutableStateListOf<IngredienteBusqueda>().apply { addAll(previewProducto?.ingredientes ?: emptyList()) } }
    var todosLosProductos by remember { mutableStateOf<List<Map<String, Any>>>(emptyList()) }
    var showAddIngredientDialog by remember { mutableStateOf(false) }

    // Imagen vinculada (evita descargar ni re-subir la imagen si el usuario no la cambió)
    var imageBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var imageFile by remember { mutableStateOf<File?>(null) }
    var imagenUrlExistente by remember { mutableStateOf(previewProducto?.imagenUrl?.takeIf { it.isNotBlank() }) }
    var imagenModificada by remember { mutableStateOf(false) }
    var showDialog by remember { mutableStateOf(false) }

    // Estados UI separados: carga inicial vs guardado
    var isCargandoDatos by remember { mutableStateOf(!isPreview && productoId != null) }
    var isGuardando by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun mostrarError(msg: String) {
        errorMessage = msg
        scope.launch {
            delay(2500)
            if (errorMessage == msg) errorMessage = null
        }
    }

    // Lanzadores de imágenes
    val launcherGallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            scope.launch(Dispatchers.IO) {
                try {
                    val file = createImageFileEditar(context)
                    context.contentResolver.openInputStream(it)?.use { input ->
                        FileOutputStream(file).use { output -> input.copyTo(output) }
                    }
                    val bmp = BitmapFactory.decodeFile(file.absolutePath)
                    withContext(Dispatchers.Main) {
                        imageFile = file
                        imageBitmap = bmp
                        imagenModificada = true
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
                    val file = createImageFileEditar(context)
                    FileOutputStream(file).use { out -> it.compress(Bitmap.CompressFormat.JPEG, 85, out) }
                    withContext(Dispatchers.Main) {
                        imageFile = file
                        imageBitmap = it
                        imagenModificada = true
                    }
                } catch (_: Exception) {
                    withContext(Dispatchers.Main) {
                        mostrarError("No se pudo procesar la foto capturada")
                    }
                }
            }
        }
    }

    // Carga rápida de Firestore (sin bloquear esperando la descarga del archivo de Storage)
    LaunchedEffect(productoId) {
        if (!isPreview && productoId != null && previewProducto == null) {
            isCargandoDatos = true
            try {
                val db = FirebaseFirestore.getInstance()
                val doc = db.collection("producto").document(productoId).get().await()
                if (doc.exists()) {
                    nombre = TextFieldValue(doc.getString("nombre") ?: "")
                    descripcion = TextFieldValue(doc.getString("descripcion") ?: "")

                    val pVentaVal = (doc.get("precio") as? Number)?.toDouble() ?: 0.0
                    precio = TextFieldValue((pVentaVal * 100).toLong().toString())

                    marca = doc.getString("marca") ?: ""
                    categoria = doc.getString("categoria") ?: ""
                    subcategoria = doc.getString("subcategoria") ?: ""

                    val cUVal = doc.get("cantidadUnitario")?.toString()?.toLongOrNull() ?: 0L
                    cantidadUnitario = TextFieldValue(cUVal.toString())

                    val uDVal = doc.get("unidadesPorDisplay")?.toString()?.toLongOrNull() ?: 0L
                    unidadesPorDisplay = TextFieldValue(uDVal.toString())

                    val gVVal = doc.get("gramosVenta")?.toString()?.toLongOrNull() ?: 0L
                    gramosVenta = TextFieldValue(gVVal.toString())

                    val pCompraVal = (doc.get("precioCompra") as? Number)?.toDouble() ?: 0.0
                    precioCompra = TextFieldValue((pCompraVal * 100).toLong().toString())

                    val cEmpaqueVal = (doc.get("costoEmpaque") as? Number)?.toDouble() ?: 0.0
                    costoEmpaque = TextFieldValue((cEmpaqueVal * 100).toLong().toString())

                    aplicaTransporte = doc.getBoolean("aplicaTransporte") ?: true
                    esCompuesto = doc.getBoolean("esCompuesto") ?: false

                    @Suppress("UNCHECKED_CAST")
                    val ingList = doc.get("ingredientes") as? List<Map<String, Any>>
                    ingredientes.clear()
                    ingList?.forEach { i ->
                        ingredientes.add(
                            IngredienteBusqueda(
                                id = i["id"]?.toString() ?: "",
                                nombre = i["nombre"]?.toString() ?: "",
                                gramos = (i["gramos"] as? Number)?.toDouble() ?: 0.0
                            )
                        )
                    }

                    imagenUrlExistente = doc.getString("imagenUrl")?.takeIf { it.isNotBlank() }
                }
            } catch (_: Exception) {
                Toast.makeText(context, "Error al cargar producto", Toast.LENGTH_SHORT).show()
            } finally {
                isCargandoDatos = false
            }
        } else {
            isCargandoDatos = false
        }
    }

    // Carga de catálogo para ingredientes
    LaunchedEffect(Unit) {
        if (!isPreview) {
            try {
                val db = FirebaseFirestore.getInstance()
                val snap = db.collection("producto").whereEqualTo("activo", true).get().await()
                todosLosProductos = snap.documents.mapNotNull { it.data?.plus("id" to it.id) }
            } catch (_: Exception) { }
        }
    }

    val isDark = if (isPreview) false else ThemeConfig.isActuallyDark
    val tieneFoto = imageBitmap != null || !imagenUrlExistente.isNullOrBlank()

    DeliveryTheme(darkTheme = isDark) {
        Scaffold(
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Text(
                            text = if (productoId == null && previewProducto == null) "NUEVO PRODUCTO" else "EDITAR PRODUCTO",
                            fontWeight = FontWeight.Black,
                            fontSize = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            enabled = !isGuardando,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                navController.popBackStack()
                            }
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Regresar", tint = DelisaRed)
                        }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
                )
            },
            containerColor = MaterialTheme.colorScheme.background
        ) { padding ->
            Crossfade(
                targetState = isCargandoDatos,
                animationSpec = tween(240),
                modifier = Modifier.padding(padding).fillMaxSize(),
                label = "editarProdCrossfade"
            ) { cargando ->
                if (cargando) {
                    EditarProductoSkeleton()
                } else {
                    var appeared by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) { appeared = true }
                    val photoAlpha by animateFloatAsState(if (appeared) 1f else 0f, tween(240), label = "epPhotoAlpha")
                    val photoTransY by animateFloatAsState(if (appeared) 0f else -14f, tween(260, easing = FastOutSlowInEasing), label = "epPhotoY")
                    val formAlpha by animateFloatAsState(if (appeared) 1f else 0f, tween(260, delayMillis = 60), label = "epFormAlpha")
                    val formTransY by animateFloatAsState(if (appeared) 0f else 20f, tween(280, delayMillis = 60, easing = FastOutSlowInEasing), label = "epFormY")

                    val photoInteraction = remember { MutableInteractionSource() }
                    val photoPressed by photoInteraction.collectIsPressedAsState()
                    val photoScale by animateFloatAsState(
                        targetValue = if (photoPressed && !isGuardando) 0.96f else 1f,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                        label = "epPhotoScale"
                    )

                    val saveInteraction = remember { MutableInteractionSource() }
                    val savePressed by saveInteraction.collectIsPressedAsState()
                    val saveScale by animateFloatAsState(
                        targetValue = if (savePressed && !isGuardando) 0.97f else 1f,
                        animationSpec = tween(90),
                        label = "epSaveScale"
                    )
                    val sheenTransition = rememberInfiniteTransition(label = "epSaveSheen")
                    val sheenProgress by sheenTransition.animateFloat(
                        initialValue = -0.35f,
                        targetValue = 1.65f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(2800, delayMillis = 1600, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Restart
                        ),
                        label = "epSaveSheenProgress"
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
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
                            if (!tieneFoto) {
                                ProductoPhotoAura()
                            }

                            Card(
                                modifier = Modifier
                                    .size(176.dp)
                                    .clickable(
                                        interactionSource = photoInteraction,
                                        indication = null,
                                        enabled = !isGuardando
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        showDialog = true
                                    },
                                shape = RoundedCornerShape(26.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                                border = BorderStroke(
                                    width = 2.dp,
                                    color = if (tieneFoto) DelisaGreenDark.copy(alpha = 0.6f) else DelisaRed.copy(alpha = 0.35f)
                                )
                            ) {
                                AnimatedContent(
                                    targetState = imageBitmap to imagenUrlExistente,
                                    transitionSpec = {
                                        (fadeIn(tween(220)) + scaleIn(
                                            initialScale = 0.9f,
                                            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy)
                                        )).togetherWith(fadeOut(tween(150)))
                                    },
                                    label = "epFotoContent"
                                ) { (bmp, remoteUrl) ->
                                    when {
                                        bmp != null -> {
                                            Image(
                                                bitmap = bmp.asImageBitmap(),
                                                contentDescription = "Foto del producto",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .clip(RoundedCornerShape(26.dp))
                                            )
                                        }
                                        !remoteUrl.isNullOrBlank() -> {
                                            SubcomposeAsyncImage(
                                                model = ImageRequest.Builder(context)
                                                    .data(remoteUrl)
                                                    .crossfade(true)
                                                    .build(),
                                                contentDescription = "Foto actual del producto",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .clip(RoundedCornerShape(26.dp)),
                                                loading = {
                                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                        CircularProgressIndicator(
                                                            color = DelisaRed,
                                                            modifier = Modifier.size(28.dp),
                                                            strokeWidth = 2.5.dp
                                                        )
                                                    }
                                                },
                                                error = {
                                                    ProductoFotoVaciaPlaceholder()
                                                }
                                            )
                                        }
                                        else -> {
                                            ProductoFotoVaciaPlaceholder()
                                        }
                                    }
                                }
                            }

                            Surface(
                                shape = CircleShape,
                                color = if (isGuardando) Color.Gray else DelisaRed,
                                shadowElevation = 6.dp,
                                border = BorderStroke(2.5.dp, MaterialTheme.colorScheme.surface),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .offset(x = (-2).dp, y = (-2).dp)
                                    .size(44.dp)
                                    .clickable(enabled = !isGuardando) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        showDialog = true
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Outlined.PhotoCamera,
                                        contentDescription = "Cambiar foto",
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(18.dp))

                        // 📋 FORMULARIO PRINCIPAL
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
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                FormSectionTitle(
                                    icon = Icons.Outlined.Inventory2,
                                    titulo = "Información general"
                                )

                                ModernFieldEditar("Nombre del Producto", nombre, Icons.Outlined.Label) { nombre = it }

                                DropdownFieldEditar(
                                    label = "Marca",
                                    value = marca.ifEmpty { "Selecciona marca" },
                                    options = configState.marcas.ifEmpty { listOf("Delisa", "El Cazador") },
                                    icon = Icons.Outlined.Bookmark
                                ) {
                                    marca = it
                                    categoria = ""
                                    subcategoria = ""
                                }

                                val categoriasSafe = configState.categoriasPorMarca[marca].orEmpty()
                                DropdownFieldEditar(
                                    label = "Categoría",
                                    value = if (categoria.isEmpty()) "Selecciona categoría" else categoria,
                                    options = if (categoriasSafe.isEmpty()) listOf("Sin categorías") else categoriasSafe,
                                    enabled = marca.isNotEmpty(),
                                    icon = Icons.Outlined.Category
                                ) {
                                    categoria = it
                                    subcategoria = ""
                                }

                                DropdownFieldEditar(
                                    label = "Subcategoría",
                                    value = if (subcategoria.isEmpty()) "Selecciona subcategoría" else subcategoria,
                                    options = listOf("Sin subcategoría"),
                                    enabled = false,
                                    icon = Icons.Outlined.Layers
                                ) {
                                    subcategoria = it
                                }

                                ModernFieldEditar("Descripción", descripcion, Icons.Outlined.Description, maxLines = 3) { descripcion = it }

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

                                        // Cálculo de Costo Sugerido (con protección contra división por 0 y centavos corregidos)
                                        val costoSugerido = ingredientes.sumOf { ing ->
                                            val prodBase = todosLosProductos.find { it["id"] == ing.id }
                                            val pCompra = (prodBase?.get("precioCompra") as? Number)?.toDouble() ?: 0.0
                                            val cUnit = (prodBase?.get("cantidadUnitario") as? Number)?.toDouble() ?: 0.0
                                            if (cUnit > 0.0) (pCompra / cUnit) * ing.gramos else 0.0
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

                                        // Gramos totales del Mix sincronizados automáticamente
                                        val sumaGramos = ingredientes.sumOf { it.gramos }
                                        LaunchedEffect(sumaGramos) {
                                            gramosVenta = TextFieldValue(sumaGramos.toInt().toString())
                                        }
                                        ModernFieldEditar(
                                            label = "Gramos Totales Mix",
                                            value = gramosVenta,
                                            icon = Icons.Outlined.Scale,
                                            keyboardType = KeyboardType.Number,
                                            visualTransformation = SuffixVisualTransformationEditar(" g"),
                                            textAlign = TextAlign.End
                                        ) {
                                            if (it.text.all { c -> c.isDigit() }) gramosVenta = it
                                        }
                                    }
                                }

                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 2.dp),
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
                                                ModernFieldEditar(
                                                    label = "Peso bolsa o caja",
                                                    value = cantidadUnitario,
                                                    icon = Icons.Outlined.Scale,
                                                    keyboardType = KeyboardType.Number,
                                                    visualTransformation = SuffixVisualTransformationEditar(" g"),
                                                    textAlign = TextAlign.End
                                                ) {
                                                    if (it.text.all { c -> c.isDigit() } && it.text.length <= 6) {
                                                        cantidadUnitario = it
                                                    }
                                                }
                                            }
                                            Box(Modifier.weight(1f)) {
                                                ModernFieldEditar(
                                                    label = "Unid. por display",
                                                    value = unidadesPorDisplay,
                                                    icon = Icons.Outlined.Inventory2,
                                                    keyboardType = KeyboardType.Number,
                                                    visualTransformation = NumericRtlVisualTransformationEditar(),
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
                                                ModernFieldEditar(
                                                    label = "Precio bolsa/caja",
                                                    value = precioCompra,
                                                    icon = Icons.Outlined.ShoppingBag,
                                                    keyboardType = KeyboardType.Number,
                                                    visualTransformation = CurrencyVisualTransformationEditar(),
                                                    textAlign = TextAlign.End
                                                ) {
                                                    if (it.text.all { c -> c.isDigit() } && it.text.length <= 7) {
                                                        precioCompra = it
                                                    }
                                                }
                                            }
                                            Box(Modifier.weight(1f)) {
                                                ModernFieldEditar(
                                                    label = "Peso por bolsita",
                                                    value = gramosVenta,
                                                    icon = Icons.Outlined.Scale,
                                                    keyboardType = KeyboardType.Number,
                                                    visualTransformation = SuffixVisualTransformationEditar(" g"),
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
                                        ModernFieldEditar(
                                            label = "Costo empaque",
                                            value = costoEmpaque,
                                            icon = Icons.Outlined.ShoppingBasket,
                                            keyboardType = KeyboardType.Number,
                                            visualTransformation = CurrencyVisualTransformationEditar(),
                                            textAlign = TextAlign.End
                                        ) {
                                            if (it.text.all { c -> c.isDigit() } && it.text.length <= 7) {
                                                costoEmpaque = it
                                            }
                                        }
                                    }
                                    Box(Modifier.weight(1f)) {
                                        ModernFieldEditar(
                                            label = "Precio público",
                                            value = precio,
                                            icon = Icons.Outlined.AttachMoney,
                                            keyboardType = KeyboardType.Number,
                                            visualTransformation = CurrencyVisualTransformationEditar(),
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

                        // 🟥 BOTÓN GUARDAR CAMBIOS CON SHEEN Y FEEDBACK DE CARGA
                        Button(
                            onClick = {
                                if (isGuardando) return@Button
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                val precioDouble = precio.text.toDoubleOrNull()
                                if (nombre.text.isBlank()) return@Button mostrarError("El nombre es requerido")
                                if (marca.isBlank()) return@Button mostrarError("La marca es requerida")
                                if (categoria.isBlank()) return@Button mostrarError("La categoría es requerida")
                                if (precioDouble == null || precioDouble <= 0.0) return@Button mostrarError("Ingresa un precio válido")

                                if (!isPreview) {
                                    scope.launch {
                                        isGuardando = true
                                        errorMessage = null
                                        try {
                                            val storage = FirebaseStorage.getInstance()
                                            val nuevaImageUrl = if (imagenModificada && imageFile != null) {
                                                val ref = storage.reference.child("productos/${UUID.randomUUID()}.jpg")
                                                val fileUri = Uri.fromFile(imageFile!!)
                                                ref.putFile(fileUri).await()
                                                ref.downloadUrl.await().toString()
                                            } else null

                                            val updateData = mutableMapOf<String, Any>(
                                                "nombre" to nombre.text.trim(),
                                                "marca" to marca,
                                                "categoria" to categoria,
                                                "subcategoria" to subcategoria,
                                                "descripcion" to descripcion.text.trim(),
                                                "precio" to ((precio.text.toDoubleOrNull() ?: 0.0) / 100.0),
                                                "cantidadUnitario" to (cantidadUnitario.text.toLongOrNull() ?: 0L),
                                                "unidadesPorDisplay" to (unidadesPorDisplay.text.toLongOrNull() ?: 0L),
                                                "gramosVenta" to (gramosVenta.text.toLongOrNull() ?: 0L),
                                                "precioCompra" to ((precioCompra.text.toDoubleOrNull() ?: 0.0) / 100.0),
                                                "costoEmpaque" to ((costoEmpaque.text.toDoubleOrNull() ?: 0.0) / 100.0),
                                                "aplicaTransporte" to aplicaTransporte,
                                                "esCompuesto" to esCompuesto,
                                                "ingredientes" to ingredientes.map {
                                                    mapOf(
                                                        "id" to it.id,
                                                        "nombre" to it.nombre,
                                                        "gramos" to it.gramos
                                                    )
                                                }
                                            )
                                            nuevaImageUrl?.let { updateData["imagenUrl"] = it }

                                            val db = FirebaseFirestore.getInstance()
                                            if (productoId != null) {
                                                db.collection("producto").document(productoId).update(updateData).await()
                                                Toast.makeText(context, "Producto actualizado con éxito", Toast.LENGTH_SHORT).show()
                                            } else {
                                                db.collection("producto").add(updateData).await()
                                                Toast.makeText(context, "Producto guardado con éxito", Toast.LENGTH_SHORT).show()
                                            }
                                            navController.popBackStack()
                                        } catch (_: Exception) {
                                            mostrarError("Error al guardar en la base de datos")
                                        } finally {
                                            isGuardando = false
                                        }
                                    }
                                }
                            },
                            enabled = !isGuardando,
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
                                    if (!isGuardando && sheenProgress in -0.2f..1.4f) {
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
                                targetState = isGuardando,
                                transitionSpec = {
                                    (fadeIn(tween(150)) + scaleIn(initialScale = 0.9f, animationSpec = tween(150)))
                                        .togetherWith(fadeOut(tween(100)))
                                },
                                label = "epSaveContent"
                            ) { guardando ->
                                if (guardando) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        CircularProgressIndicator(
                                            color = Color.White,
                                            modifier = Modifier.size(20.dp),
                                            strokeWidth = 2.5.dp
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text("GUARDANDO CAMBIOS...", fontWeight = FontWeight.Black, color = Color.White)
                                    }
                                } else {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Outlined.Save, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("GUARDAR CAMBIOS", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }
    }

    // Diálogo de Cámara / Galería
    if (showDialog) {
        DialogoSeleccionImagen(
            onDismiss = { showDialog = false },
            onCameraSelected = {
                launcherCamera.launch(null)
                showDialog = false
            },
            onGallerySelected = {
                launcherGallery.launch("image/*")
                showDialog = false
            }
        )
    }

    // --- DIÁLOGO PARA SELECCIONAR INGREDIENTES ---
    if (showAddIngredientDialog) {
        var query by remember { mutableStateOf("") }
        val filtrados = remember(todosLosProductos, query, ingredientes.size) {
            todosLosProductos.filter { prod ->
                val id = prod["id"]?.toString() ?: ""
                val nombreP = prod["nombre"] as? String ?: ""
                id != productoId &&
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
private fun ProductoFotoVaciaPlaceholder() {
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

@Composable
private fun EditarProductoSkeleton() {
    val transition = rememberInfiniteTransition(label = "editarProdSkeleton")
    val translateAnim by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1200f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "editarProdShimmerX"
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
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Box(
            modifier = Modifier
                .size(176.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(brush)
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.width(160.dp).height(18.dp).clip(RoundedCornerShape(6.dp)).background(brush))
                repeat(4) {
                    Box(Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(16.dp)).background(brush))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f).height(54.dp).clip(RoundedCornerShape(16.dp)).background(brush))
                    Box(Modifier.weight(1f).height(54.dp).clip(RoundedCornerShape(16.dp)).background(brush))
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(brush)
        )
    }
}

@Preview(showBackground = true)
@Composable
fun EditarProductoPreview() {
    val productoEjemplo = ProductoEditarModelo(
        id = "1",
        nombre = "Papas Fritas Adobadas Delisa",
        marca = "Delisa",
        categoria = "Botanas",
        subcategoria = "Mix",
        descripcion = "Papas fritas crujientes con un toque delicioso de chile y limón.",
        precio = 15.0,
        imagenUrl = "",
        cantidadUnitario = "900",
        unidadesPorDisplay = "20",
        gramosVenta = 45L,
        precioCompra = 150.0
    )
    DeliveryTheme {
        EditarProductoScreen(
            navController = rememberNavController(),
            previewProducto = productoEjemplo
        )
    }
}
