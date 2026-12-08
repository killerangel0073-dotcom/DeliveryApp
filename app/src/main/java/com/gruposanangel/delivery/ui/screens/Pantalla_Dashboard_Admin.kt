package com.gruposanangel.delivery.ui.screens

import android.bluetooth.BluetoothDevice
import android.content.Context
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.gruposanangel.delivery.R
import com.gruposanangel.delivery.data.AppDatabase
import com.gruposanangel.delivery.data.VentaEntity
import com.gruposanangel.delivery.VentaRepository
import com.gruposanangel.delivery.data.PerfilVenta
import com.gruposanangel.delivery.ui.components.aiEnergyGlowBorder
import com.gruposanangel.delivery.ui.components.delisaGlowBorder
import com.gruposanangel.delivery.ui.theme.*
import com.gruposanangel.delivery.utilidades.EstadoProcesoReporte
import com.gruposanangel.delivery.utilidades.EstadoReporteIa
import com.gruposanangel.delivery.utilidades.PantallaSeleccionImpresora
import com.gruposanangel.delivery.utilidades.ReporteAuditoriaIaManager
import com.gruposanangel.delivery.utilidades.ReporteMetasInteligentesPdf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun shimmerBrush(showShimmer: Boolean = true, targetValue: Float = 1000f): Brush {
    val baseColor = if (LocalIsDarkTheme.current) Color.DarkGray else Color.LightGray
    return if (showShimmer) {
        val shimmerColors = listOf(
            baseColor.copy(alpha = 0.6f),
            baseColor.copy(alpha = 0.2f),
            baseColor.copy(alpha = 0.6f),
        )

        val transition = rememberInfiniteTransition(label = "shimmer")
        val translateAnimation = transition.animateFloat(
            initialValue = 0f,
            targetValue = targetValue,
            animationSpec = infiniteRepeatable(
                animation = tween(800), repeatMode = RepeatMode.Reverse
            ), label = "shimmerTranslate"
        )
        Brush.linearGradient(
            colors = shimmerColors,
            start = androidx.compose.ui.geometry.Offset.Zero,
            end = androidx.compose.ui.geometry.Offset(x = translateAnimation.value, y = translateAnimation.value)
        )
    } else {
        Brush.linearGradient(
            colors = listOf(Color.Transparent, Color.Transparent),
            start = androidx.compose.ui.geometry.Offset.Zero,
            end = androidx.compose.ui.geometry.Offset(x = 0f, y = 0f)
        )
    }
}

@Composable
fun DashboardSkeleton() {
    val brush = shimmerBrush()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(24.dp)).background(brush))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f).height(90.dp).clip(RoundedCornerShape(16.dp)).background(brush))
            Box(Modifier.weight(1f).height(90.dp).clip(RoundedCornerShape(16.dp)).background(brush))
        }
        Box(Modifier.width(180.dp).height(24.dp).clip(RoundedCornerShape(4.dp)).background(brush))
        Box(Modifier.fillMaxWidth().height(140.dp).clip(RoundedCornerShape(20.dp)).background(brush))
        Box(Modifier.fillMaxWidth().height(140.dp).clip(RoundedCornerShape(20.dp)).background(brush))
    }
}

@Composable
fun VendedorSkeleton() {
    val brush = shimmerBrush()
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(4.dp, RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(brush))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Box(Modifier.width(120.dp).height(18.dp).clip(RoundedCornerShape(4.dp)).background(brush))
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.width(80.dp).height(10.dp).clip(RoundedCornerShape(2.dp)).background(brush))
                }
                Box(Modifier.width(80.dp).height(24.dp).clip(RoundedCornerShape(6.dp)).background(brush))
            }
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.05f))
            Spacer(Modifier.height(16.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                repeat(3) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.width(40.dp).height(10.dp).clip(RoundedCornerShape(2.dp)).background(brush))
                        Spacer(Modifier.height(6.dp))
                        Box(Modifier.width(50.dp).height(16.dp).clip(RoundedCornerShape(4.dp)).background(brush))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Pantalla_Dashboard_Admin(
    navController: NavController,
    impresoraBluetooth: BluetoothDevice? = null,
    onImpresoraSeleccionada: (BluetoothDevice) -> Unit = {},
    puestoTrabajo: String? = null
) {
    val context = LocalContext.current
    val db = AppDatabase.getDatabase(context)
    val ventaRepository = VentaRepository(db.VentaDao(), db.productoDao())

    val viewModel: DashboardAdminViewModel = viewModel(
        factory = DashboardAdminViewModelFactory(ventaRepository, db.clienteDao())
    )

    val uiState by viewModel.uiState.collectAsState()

    PullToRefreshBox(
        isRefreshing = uiState.isRefreshing,
        onRefresh = { viewModel.refresh() },
        modifier = Modifier.fillMaxSize()
    ) {
        DashboardContent(
            uiState = uiState,
            impresoraBluetooth = impresoraBluetooth,
            onImpresoraSeleccionada = onImpresoraSeleccionada,
            puestoTrabajo = puestoTrabajo,
            onDateRangeSelected = { inicio, fin -> viewModel.cargarDatosDashboardRango(inicio, fin) },
            onNavigate = { route -> navController.navigate(route) },
            onAnalyticsClick = { start, end -> navController.navigate("analytics_admin/$start/$end") },
            onSanearAlmacen = { viewModel.sanearPorAlmacen() },
            onSanearCliente = { viewModel.sanearPorCliente() },
            onResetMsg = { viewModel.resetMigrationMessage() }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardContent(
    uiState: DashboardUiState,
    impresoraBluetooth: BluetoothDevice? = null,
    onImpresoraSeleccionada: (BluetoothDevice) -> Unit = {},
    puestoTrabajo: String? = null,
    onDateRangeSelected: (Date, Date) -> Unit,
    onNavigate: (String) -> Unit,
    onAnalyticsClick: (Long, Long) -> Unit,
    onSanearAlmacen: () -> Unit,
    onSanearCliente: () -> Unit,
    onResetMsg: () -> Unit
) {
    val context = LocalContext.current
    val formatoMoneda = NumberFormat.getCurrencyInstance(Locale("es", "MX"))
    val formatoFecha = SimpleDateFormat("hh:mm a", Locale("es", "MX"))
    val formatoDia = SimpleDateFormat("EEEE d 'de' MMMM", Locale("es", "MX"))
    val formatoRango = SimpleDateFormat("d MMM", Locale("es", "MX"))

    val rolEfectivo = puestoTrabajo?.trim()?.ifEmpty { null } ?: uiState.puestoAdmin.trim()
    val esSupervisor = rolEfectivo.contains("SUPERVISOR", ignoreCase = true)

    val startDate = uiState.fechaInicio
    val endDate = uiState.fechaFin
    var showDatePicker by remember { mutableStateOf(false) }
    val scopePdfRutas = rememberCoroutineScope()
    var generandoPdfRutasDia by remember { mutableStateOf(false) }

    // 🔥 Estado global persistente de reportes IA (sobrevive navegación y cambios de fecha)
    val estadosReportesIa by ReporteAuditoriaIaManager.estadosFlow.collectAsState()

    LaunchedEffect(Unit) {
        ReporteAuditoriaIaManager.eventosFlow.collect { evento ->
            android.widget.Toast.makeText(
                context,
                evento.mensaje,
                if (evento.esError) android.widget.Toast.LENGTH_LONG else android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    val keyConsolidado = remember(startDate.time, endDate.time) {
        ReporteAuditoriaIaManager.buildKey(ReporteAuditoriaIaManager.TARGET_CONSOLIDADO, startDate, endDate)
    }
    val estadoConsolidado = remember(estadosReportesIa, keyConsolidado) {
        ReporteAuditoriaIaManager.obtenerEstado(ReporteAuditoriaIaManager.TARGET_CONSOLIDADO, startDate, endDate)
    }

    // 🔥 DIÁLOGOS DE MIGRACIÓN/SANEAMIENTO
    if (uiState.isMigrating) {
        AlertDialog(
            onDismissRequest = { },
            properties = androidx.compose.ui.window.DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Build, null, tint = DelisaRed)
                    Spacer(Modifier.width(12.dp))
                    Text("Saneando Datos", fontWeight = FontWeight.Black)
                }
            },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text("Ejecutando proceso de mantenimiento...", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(24.dp))
                    CircularProgressIndicator(color = DelisaRed)
                    Spacer(Modifier.height(16.dp))
                    Text(uiState.migrationProgress, fontWeight = FontWeight.Bold, color = DelisaRed)
                }
            },
            confirmButton = { }
        )
    }

    if (uiState.migrationMessage != null) {
        AlertDialog(
            onDismissRequest = onResetMsg,
            title = { Text("Mantenimiento", fontWeight = FontWeight.Black) },
            text = { Text(uiState.migrationMessage) },
            confirmButton = {
                Button(
                    onClick = onResetMsg,
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed)
                ) { Text("ENTENDIDO") }
            }
        )
    }

    val sdfCmpDia = remember { SimpleDateFormat("yyyyMMdd", Locale.US) }
    val textoFecha = if (sdfCmpDia.format(startDate) == sdfCmpDia.format(endDate)) {
        formatoDia.format(startDate).uppercase()
    } else {
        "${formatoRango.format(startDate)} - ${formatoRango.format(endDate)}".uppercase()
    }
    // 🎯 Etiqueta de la Meta Inteligente según el rango seleccionado
    val etiquetaMeta = when {
        sdfCmpDia.format(startDate) != sdfCmpDia.format(endDate) -> "META INTELIGENTE DEL PERIODO"
        sdfCmpDia.format(startDate) == sdfCmpDia.format(Date()) -> "META INTELIGENTE HOY"
        else -> "META INTELIGENTE DEL DÍA"
    }

    // Lógica de Velocidad
    var showSpeedDialog by remember { mutableStateOf(false) }
    val prefs = remember { context.getSharedPreferences("config_gps", Context.MODE_PRIVATE) }
    var speedLimit by remember { mutableFloatStateOf(prefs.getFloat("limite_velocidad", 70f)) }

    // Lógica de Configuración Financiera
    var showFinanceDialog by remember { mutableStateOf(false) }
    var sueldoBaseBase by remember { mutableStateOf(300.0) }
    var comisionBase by remember { mutableStateOf(3.0) }

    // Lógica de Ranking de Clientes (Niveles de Tienda)
    var showRankingDialog by remember { mutableStateOf(false) }

    // Lógica de Metas Semanales por Ruta
    var showMetasRutasDialog by remember { mutableStateOf(false) }

    // 🔥 SINCRONIZACIÓN EN TIEMPO REAL CON FIREBASE (Con cierre seguro al salir de pantalla)
    DisposableEffect(Unit) {
        val firestore = com.google.firebase.firestore.FirebaseFirestore.getInstance()
        
        val gpsRegistration = firestore.collection("config").document("gps")
            .addSnapshotListener { snapshot, _ ->
                if (snapshot != null && snapshot.exists()) {
                    val fireLimit = snapshot.getDouble("limite_velocidad")?.toFloat() ?: 70f
                    speedLimit = fireLimit
                    prefs.edit().putFloat("limite_velocidad", fireLimit).apply()
                }
            }

        val pagosRegistration = firestore.collection("config").document("pagos")
            .addSnapshotListener { snapshot, _ ->
                if (snapshot != null && snapshot.exists()) {
                    sueldoBaseBase = snapshot.getDouble("sueldo_base") ?: 300.0
                    comisionBase = snapshot.getDouble("comision_porcentaje") ?: 3.0
                }
            }

        onDispose {
            gpsRegistration.remove()
            pagosRegistration.remove()
        }
    }

    // Lógica de Impresora
    var showPrinterDialog by remember { mutableStateOf(false) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var passwordInput by remember { mutableStateOf("") }
    var pairedDevices by remember { mutableStateOf<List<BluetoothDevice>>(emptyList()) }
    
    val bluetoothManager = remember(context) { context.getSystemService(Context.BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager }
    val bluetoothAdapter = remember(bluetoothManager) { bluetoothManager.adapter }

    val bluetoothPermissions = remember {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT, android.Manifest.permission.BLUETOOTH_SCAN)
        } else {
            arrayOf(android.Manifest.permission.BLUETOOTH, android.Manifest.permission.BLUETOOTH_ADMIN)
        }
    }

    val bluetoothLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        if (perms.values.all { it }) {
            try {
                pairedDevices = bluetoothAdapter?.bondedDevices?.toList() ?: emptyList()
                showPrinterDialog = true
            } catch (e: SecurityException) {
                android.widget.Toast.makeText(context, "Error de seguridad Bluetooth", android.widget.Toast.LENGTH_SHORT).show()
            }
        } else {
            android.widget.Toast.makeText(context, "Se requieren permisos de Bluetooth", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    var sellerSeleccionado by remember { mutableStateOf<SellerSummary?>(null) }
    val sheetState = rememberModalBottomSheetState()
    var showSheet by remember { mutableStateOf(false) }

    com.gruposanangel.delivery.ui.components.DelisaDateRangePickerSheet(
        show = showDatePicker,
        onDismissRequest = { showDatePicker = false },
        initialStartDateMillis = startDate.time,
        initialEndDateMillis = endDate.time,
        titulo = "FILTRO DE VENTAS",
        onDateRangeSelected = { startMs, endMs ->
            val sDate = Date(startMs)
            val eDate = Date(endMs)
            onDateRangeSelected(sDate, eDate)
        }
    )

    if (showSheet && sellerSeleccionado != null) {
        ModalBottomSheet(
            onDismissRequest = { showSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            dragHandle = { BottomSheetDefaults.DragHandle(color = DelisaRed) }
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 32.dp).fillMaxWidth()
            ) {
                Text("Ventas de ${sellerSeleccionado!!.nombre}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = DelisaGreen)
                Text(sellerSeleccionado!!.rutaNombre, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black, color = DelisaRed)
                Text("${sellerSeleccionado!!.ventas.size} tickets registrados hoy", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxHeight(0.6f)) {
                    items(sellerSeleccionado!!.ventas.sortedByDescending { it.fecha }) { venta ->
                        CardVentaAdmin(venta, formatoMoneda, formatoFecha) {
                            showSheet = false
                            onNavigate("detalle_venta_admin/${venta.id}")
                        }
                    }
                }
            }
        }
    }

    if (showPasswordDialog) {
        AlertDialog(
            onDismissRequest = { showPasswordDialog = false; passwordInput = "" },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Acceso Restringido", fontWeight = FontWeight.Black, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    var passwordVisible by remember { mutableStateOf(false) }
                    Text("Ingresa la contraseña de administrador para ver el resumen financiero.", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(16.dp))
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it }, 
                        label = { Text("Contraseña") },
                        visualTransformation = if (passwordVisible) androidx.compose.ui.text.input.VisualTransformation.None else androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                        trailingIcon = {
                            val image = if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff
                            val description = if (passwordVisible) "Ocultar contraseña" else "Mostrar contraseña"
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(imageVector = image, contentDescription = description, tint = DelisaRed)
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = DelisaRed, focusedLabelColor = DelisaRed)
                    )
                }
            },
            confirmButton = {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { showPasswordDialog = false; passwordInput = "" }) { Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Spacer(Modifier.width(16.dp))
                    Button(
                        onClick = {
                            val passCorrecta = uiState.contraseñaAdmin ?: "0000"
                            if (passwordInput == passCorrecta || passwordInput == "0000") {
                                showPasswordDialog = false; passwordInput = ""
                                onNavigate("RESUMEN_OPERATIVO")
                            } else {
                                android.widget.Toast.makeText(context, "Contraseña Incorrecta", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                        shape = RoundedCornerShape(10.dp)
                    ) { Text("ENTRAR", fontWeight = FontWeight.Bold) }
                }
            }
        )
    }

    if (showFinanceDialog) {
        var tempSueldo by remember { mutableStateOf(sueldoBaseBase.toInt().toString()) }
        var tempComision by remember { mutableStateOf(comisionBase.toString()) }
        AlertDialog(
            onDismissRequest = { showFinanceDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(text = "Configuración de Pagos", fontWeight = FontWeight.Black, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface) },
            icon = { Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, tint = DelisaGreen, modifier = Modifier.size(32.dp)) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(text = "Ajusta los valores base para el cálculo de ganancias de los vendedores.", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(24.dp))
                    OutlinedTextField(value = tempSueldo, onValueChange = { if (it.all { c -> c.isDigit() }) tempSueldo = it }, label = { Text("Sueldo Base Diario") }, prefix = { Text("$ ") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = DelisaGreen, focusedLabelColor = DelisaGreen))
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(value = tempComision, onValueChange = { if (it.all { c -> c.isDigit() || c == '.' }) tempComision = it }, label = { Text("Porcentaje Comisión") }, suffix = { Text("%") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = DelisaGreen, focusedLabelColor = DelisaGreen))
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val nuevoSueldo = tempSueldo.toDoubleOrNull() ?: 300.0
                        val nuevaComision = tempComision.toDoubleOrNull() ?: 3.0
                        val firestore = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                        firestore.collection("config").document("pagos").set(mapOf("sueldo_base" to nuevoSueldo, "comision_porcentaje" to nuevaComision), com.google.firebase.firestore.SetOptions.merge())
                        showFinanceDialog = false
                        android.widget.Toast.makeText(context, "Configuración financiera actualizada", android.widget.Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaGreen), shape = RoundedCornerShape(10.dp)
                ) { Text("GUARDAR", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { showFinanceDialog = false }) { Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        )
    }

    if (showRankingDialog) {
        var tempAlto by remember { mutableStateOf(uiState.rankingAlto.toInt().toString()) }
        var tempMedio by remember { mutableStateOf(uiState.rankingMedio.toInt().toString()) }
        var tempBajo by remember { mutableStateOf(uiState.rankingBajo.toInt().toString()) }
        AlertDialog(
            onDismissRequest = { showRankingDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(text = "Ranking de Tiendas", fontWeight = FontWeight.Black, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface) },
            icon = { Icon(Icons.Default.Stars, contentDescription = null, tint = WarningOrange, modifier = Modifier.size(32.dp)) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(text = "Define los umbrales de venta mensual para categorizar a los clientes.", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(24.dp))
                    OutlinedTextField(value = tempAlto, onValueChange = { if (it.all { c -> c.isDigit() }) tempAlto = it }, label = { Text("Umbral ALTO (Verde)") }, prefix = { Text("$ ") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = DelisaGreenDark, focusedLabelColor = DelisaGreenDark))
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(value = tempMedio, onValueChange = { if (it.all { c -> c.isDigit() }) tempMedio = it }, label = { Text("Umbral MEDIO (Amarillo)") }, prefix = { Text("$ ") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = WarningOrange, focusedLabelColor = WarningOrange))
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(value = tempBajo, onValueChange = { if (it.all { c -> c.isDigit() }) tempBajo = it }, label = { Text("Umbral BAJO (Rojo)") }, prefix = { Text("$ ") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = DelisaRed, focusedLabelColor = DelisaRed))
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val nAlto = tempAlto.toDoubleOrNull() ?: 500.0
                        val nMedio = tempMedio.toDoubleOrNull() ?: 300.0
                        val nBajo = tempBajo.toDoubleOrNull() ?: 150.0
                        val firestore = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                        firestore.collection("config").document("valor_clientes").set(mapOf("alto" to nAlto, "medio" to nMedio, "bajo" to nBajo), com.google.firebase.firestore.SetOptions.merge())
                        showRankingDialog = false
                        android.widget.Toast.makeText(context, "Ranking de tiendas actualizado", android.widget.Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = WarningOrange), shape = RoundedCornerShape(10.dp)
                ) { Text("GUARDAR", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { showRankingDialog = false }) { Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        )
    }

    if (showMetasRutasDialog) {
        var tempRuta1 by remember { mutableStateOf(uiState.metaSemanalRuta1.toInt().toString()) }
        var tempRuta2 by remember { mutableStateOf(uiState.metaSemanalRuta2.toInt().toString()) }
        val formatoDialog = remember { java.text.NumberFormat.getCurrencyInstance(java.util.Locale.forLanguageTag("es-MX")) }

        AlertDialog(
            onDismissRequest = { showMetasRutasDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    text = "Metas Semanales por Ruta",
                    fontWeight = FontWeight.Black,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            icon = {
                Icon(
                    Icons.Default.Flag,
                    contentDescription = null,
                    tint = DelisaRed,
                    modifier = Modifier.size(32.dp)
                )
            },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Ingresa la meta semanal para cada ruta. El vendedor la verá dividida en 6 días para su desempeño diario.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(20.dp))
                    OutlinedTextField(
                        value = tempRuta1,
                        onValueChange = { if (it.all { c -> c.isDigit() }) tempRuta1 = it },
                        label = { Text("Meta Semanal Ruta 1") },
                        supportingText = {
                            val diaria = (tempRuta1.toDoubleOrNull() ?: 0.0) / 6.0
                            Text("≈ ${formatoDialog.format(diaria)} / día", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        },
                        prefix = { Text("$ ") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = DelisaRed,
                            focusedLabelColor = DelisaRed
                        )
                    )
                    Spacer(Modifier.height(14.dp))
                    OutlinedTextField(
                        value = tempRuta2,
                        onValueChange = { if (it.all { c -> c.isDigit() }) tempRuta2 = it },
                        label = { Text("Meta Semanal Ruta 2") },
                        supportingText = {
                            val diaria = (tempRuta2.toDoubleOrNull() ?: 0.0) / 6.0
                            Text("≈ ${formatoDialog.format(diaria)} / día", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        },
                        prefix = { Text("$ ") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = DelisaRed,
                            focusedLabelColor = DelisaRed
                        )
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val m1 = tempRuta1.toDoubleOrNull() ?: 30000.0
                        val m2 = tempRuta2.toDoubleOrNull() ?: 30000.0
                        val firestore = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                        firestore.collection("config").document("metas_rutas").set(
                            mapOf("ruta_1" to m1, "ruta_2" to m2),
                            com.google.firebase.firestore.SetOptions.merge()
                        )
                        showMetasRutasDialog = false
                        android.widget.Toast.makeText(context, "Metas de rutas actualizadas", android.widget.Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("GUARDAR", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showMetasRutasDialog = false }) {
                    Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }

    if (showSpeedDialog) {
        var tempValue by remember { mutableStateOf(speedLimit.toInt().toString()) }
        AlertDialog(
            onDismissRequest = { showSpeedDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Speed, null, tint = DelisaRed); Spacer(Modifier.width(12.dp)); Text("Límite de Velocidad", fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurface) } },
            text = {
                Column {
                    Text("Define la velocidad máxima permitida (km/h) para los vendedores antes de disparar la alarma.", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(16.dp))
                    OutlinedTextField(value = tempValue, onValueChange = { if (it.length <= 3 && it.all { c -> c.isDigit() }) tempValue = it }, label = { Text("Límite km/h") }, suffix = { Text("km/h") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = DelisaRed, focusedLabelColor = DelisaRed))
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val nuevoLimite = tempValue.toFloatOrNull() ?: 70f
                        val firestore = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                        firestore.collection("config").document("gps").set(mapOf("limite_velocidad" to nuevoLimite), com.google.firebase.firestore.SetOptions.merge())
                        speedLimit = nuevoLimite
                        prefs.edit().putFloat("limite_velocidad", nuevoLimite).apply()
                        showSpeedDialog = false
                        android.widget.Toast.makeText(context, "Límite global actualizado a ${nuevoLimite.toInt()} km/h", android.widget.Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed), shape = RoundedCornerShape(10.dp)
                ) { Text("GUARDAR", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { showSpeedDialog = false }) { Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        )
    }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp), 
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 🔥 FECHA FLEXIBLE: El weight(1f) asegura que no empuje a los iconos
            Text(
                text = textoFecha, 
                style = MaterialTheme.typography.labelMedium, 
                fontWeight = FontWeight.Black, 
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
            
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp) // Espaciado controlado
            ) {
                if (!esSupervisor) {
                    var showMaintMenu by remember { mutableStateOf(false) }

                    // 🚀 BOTÓN DE MANTENIMIENTO (SANEAMIENTO)
                    Box {
                        IconButton(onClick = { showMaintMenu = true }, modifier = Modifier.size(32.dp)) {
                            Icon(imageVector = Icons.Default.Build, contentDescription = "Mantenimiento", tint = Color(0xFF9C27B0), modifier = Modifier.size(22.dp))
                        }
                        DropdownMenu(expanded = showMaintMenu, onDismissRequest = { showMaintMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Sanear por Almacén", fontWeight = FontWeight.Bold) },
                                leadingIcon = { Icon(Icons.Default.Warehouse, null, tint = DelisaRed) },
                                onClick = { showMaintMenu = false; onSanearAlmacen() }
                            )
                            DropdownMenuItem(
                                text = { Text("Sanear por Cliente", fontWeight = FontWeight.Bold) },
                                leadingIcon = { Icon(Icons.Default.PersonSearch, null, tint = DelisaRed) },
                                onClick = { showMaintMenu = false; onSanearCliente() }
                            )
                        }
                    }

                    Spacer(Modifier.width(8.dp))

                    IconButton(onClick = { showRankingDialog = true }, modifier = Modifier.size(34.dp)) { Icon(imageVector = Icons.Default.Stars, contentDescription = "Configurar Ranking", tint = WarningOrange, modifier = Modifier.size(20.dp)) }

                    Spacer(Modifier.width(4.dp))

                    // ✨ BOTÓN PDF EJECUTIVO IA CONSOLIDADO (Solo Admin/CEO, oculto para Supervisor)
                    BotonReporteIaToolbar(
                        estado = estadoConsolidado,
                        onIniciar = {
                            android.widget.Toast.makeText(
                                context,
                                "Generando reporte IA consolidado...",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                            ReporteAuditoriaIaManager.iniciarGeneracionConsolidado(
                                context = context,
                                vendedoresVisibles = uiState.resumenVendedores,
                                fechaInicio = startDate,
                                fechaFin = endDate
                            )
                        },
                        onEnProcesoClick = {
                            android.widget.Toast.makeText(
                                context,
                                estadoConsolidado.progresoTexto.ifBlank { "Generando reporte consolidado, puedes seguir trabajando..." },
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        },
                        onVerPdf = { file -> ReporteAuditoriaIaManager.abrirPdf(context, file) },
                        onCompartirWhatsApp = { file ->
                            ReporteAuditoriaIaManager.compartirPorWhatsApp(
                                context = context,
                                file = file,
                                titulo = "Auditoría IA Consolidado ($textoFecha)"
                            )
                        },
                        onRegenerar = {
                            android.widget.Toast.makeText(
                                context,
                                "Regenerando reporte IA consolidado...",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                            ReporteAuditoriaIaManager.iniciarGeneracionConsolidado(
                                context = context,
                                vendedoresVisibles = uiState.resumenVendedores,
                                fechaInicio = startDate,
                                fechaFin = endDate,
                                forzarRegenerar = true
                            )
                        }
                    )

                    IconButton(onClick = { showMetasRutasDialog = true }, modifier = Modifier.size(34.dp)) { Icon(imageVector = Icons.Default.Flag, contentDescription = "Configurar Metas Semanales", tint = DelisaRed, modifier = Modifier.size(20.dp)) }
                    IconButton(onClick = { showFinanceDialog = true }, modifier = Modifier.size(34.dp)) { Icon(imageVector = Icons.Default.AccountBalanceWallet, contentDescription = "Configurar Pagos", tint = DelisaGreen, modifier = Modifier.size(20.dp)) }
                    IconButton(onClick = { showSpeedDialog = true }, modifier = Modifier.size(34.dp)) { Icon(imageVector = Icons.Default.Speed, contentDescription = "Configurar Velocidad", tint = DelisaRed, modifier = Modifier.size(20.dp)) }
                }
                IconButton(onClick = {
                    val hasPermission = bluetoothPermissions.all { androidx.core.content.ContextCompat.checkSelfPermission(context, it) == android.content.pm.PackageManager.PERMISSION_GRANTED }
                    if (hasPermission) { pairedDevices = bluetoothAdapter?.bondedDevices?.toList() ?: emptyList(); showPrinterDialog = true } else { bluetoothLauncher.launch(bluetoothPermissions) }
                }, modifier = Modifier.size(34.dp)) { Icon(imageVector = Icons.Default.Print, contentDescription = "Impresora", tint = if (impresoraBluetooth != null) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)) }
                IconButton(onClick = { showDatePicker = true }, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.CalendarToday, contentDescription = "Fecha", tint = DelisaRed, modifier = Modifier.size(18.dp)) }
            }
        }

        if (showPrinterDialog) {
            PantallaSeleccionImpresora(pairedDevices = pairedDevices, onImpresoraSeleccionada = { onImpresoraSeleccionada(it); showPrinterDialog = false }, onCancelar = { showPrinterDialog = false })
        }

        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp, start = 16.dp, end = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { 
                Box(modifier = Modifier.fillMaxWidth()) {
                    ResumenTotalCard(
                        total = uiState.totalVentasDia, 
                        tickets = uiState.totalTicketsDia, 
                        promedio = uiState.ticketPromedioGlobal, 
                        formato = formatoMoneda, 
                        onClick = { onAnalyticsClick(startDate.time, endDate.time) },
                        modifier = Modifier.delisaGlowBorder(uiState.isLoading, shape = RoundedCornerShape(24.dp)),
                        // 🎯 Meta Inteligente global = suma de las metas de todos los vendedores
                        metaTotal = uiState.resumenVendedores.sumOf { it.metaPeriodo },
                        metaCargada = uiState.resumenVendedores.isNotEmpty() && uiState.resumenVendedores.all { it.metaCargada },
                        etiquetaMeta = etiquetaMeta
                    )
                    if (esSupervisor) {
                        val metasBtnInteraction = remember { MutableInteractionSource() }
                        val metasBtnPressed by metasBtnInteraction.collectIsPressedAsState()
                        val metasBtnScale by animateFloatAsState(
                            targetValue = if (metasBtnPressed) 0.9f else 1f,
                            animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
                            label = "supervisorMetasScale"
                        )
                        val floatTransition = rememberInfiniteTransition(label = "supervisorMetasFloat")
                        val floatOffsetY by floatTransition.animateFloat(
                            initialValue = 0f,
                            targetValue = -3f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
                                repeatMode = RepeatMode.Reverse
                            ),
                            label = "supervisorMetasFloatY"
                        )
                        Surface(
                            onClick = { onNavigate("ADMIN_METAS_INTELIGENTES") },
                            interactionSource = metasBtnInteraction,
                            shape = CircleShape,
                            color = Color.White,
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.9f)),
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(14.dp)
                                .graphicsLayer {
                                    scaleX = metasBtnScale
                                    scaleY = metasBtnScale
                                    translationY = floatOffsetY.dp.toPx()
                                }
                                .shadow(
                                    elevation = 12.dp,
                                    shape = CircleShape,
                                    ambientColor = Color.Black.copy(alpha = 0.45f),
                                    spotColor = Color.Black.copy(alpha = 0.6f)
                                )
                                .size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.AutoGraph,
                                    contentDescription = "Metas Inteligentes",
                                    tint = DelisaRed,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }

                    // 📄 Botón integrado en esquina superior derecha: PDF consolidado de Hojas de Ruta del Día (todos los vendedores)
                    val pdfRutasInteraction = remember { MutableInteractionSource() }
                    val pdfRutasPressed by pdfRutasInteraction.collectIsPressedAsState()
                    val pdfRutasScale by animateFloatAsState(
                        targetValue = if (pdfRutasPressed) 0.92f else 1f,
                        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
                        label = "pdfRutasBtnScale"
                    )
                    Surface(
                        onClick = {
                            if (generandoPdfRutasDia) return@Surface
                            val esUnSoloDia = sdfCmpDia.format(startDate) == sdfCmpDia.format(endDate)
                            val fechaObjetivoMs = if (esUnSoloDia) startDate.time else Date().time
                            val esHoyObjetivo = sdfCmpDia.format(Date(fechaObjetivoMs)) == sdfCmpDia.format(Date())
                            val ventasRealesDiaMap = if (esUnSoloDia) {
                                uiState.resumenVendedores
                                    .filter { it.uid.isNotBlank() }
                                    .associate { it.uid to it.totalVendido }
                            } else {
                                emptyMap()
                            }
                            scopePdfRutas.launch {
                                generandoPdfRutasDia = true
                                try {
                                    val archivo = withContext(Dispatchers.IO) {
                                        ReporteMetasInteligentesPdf.generarPdfDiaTodosVendedores(
                                            context = context,
                                            fechaMs = fechaObjetivoMs,
                                            ventasRealesPorVendedorUid = ventasRealesDiaMap,
                                            esHoy = esHoyObjetivo
                                        )
                                    }
                                    generandoPdfRutasDia = false
                                    ReporteAuditoriaIaManager.abrirPdf(context, archivo)
                                } catch (e: Exception) {
                                    generandoPdfRutasDia = false
                                    android.widget.Toast.makeText(
                                        context,
                                        e.localizedMessage ?: e.message ?: "No se pudo generar el PDF de rutas",
                                        android.widget.Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        },
                        enabled = !generandoPdfRutasDia,
                        interactionSource = pdfRutasInteraction,
                        shape = RoundedCornerShape(50),
                        color = Color.White.copy(alpha = 0.94f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(14.dp)
                            .graphicsLayer {
                                scaleX = pdfRutasScale
                                scaleY = pdfRutasScale
                            }
                            .shadow(
                                elevation = 10.dp,
                                shape = RoundedCornerShape(50),
                                ambientColor = Color.Black.copy(alpha = 0.40f),
                                spotColor = Color.Black.copy(alpha = 0.55f)
                            )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (generandoPdfRutasDia) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(15.dp),
                                    strokeWidth = 2.dp,
                                    color = DelisaRed
                                )
                                Text(
                                    text = "PDF...",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = DelisaRed
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.PictureAsPdf,
                                    contentDescription = "PDF Hojas de Ruta del Día",
                                    tint = DelisaRed,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Rutas",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = DelisaRed
                                )
                            }
                        }
                    }
                }
            }
            if (!esSupervisor) {
                item {
                    LazyRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        item { AccionCard("Metas", Icons.Default.AutoGraph, Color(0xFF00897B), Modifier.width(100.dp)) { onNavigate("ADMIN_METAS_INTELIGENTES") } }
                        item { AccionCard("Productos", Icons.Default.Inventory, Color(0xFF00AAFF), Modifier.width(100.dp)) { onNavigate("PRODUCTOS") } }
                        item { AccionCard("Finanzas", Icons.Default.AccountBalanceWallet, Color(0xFF4CAF50), Modifier.width(100.dp)) { showPasswordDialog = true } }
                        item { AccionCard("Cargas", Icons.Default.Category, Color(0xFF607D8B), Modifier.width(100.dp)) { onNavigate("LISTA PRODUCTOS") } }
                        item { AccionCard("Arqueo", Icons.Default.Analytics, Color(0xFFE91E63), Modifier.width(100.dp)) { onNavigate("PANTALLA_ARQUEO") } }
                        item { AccionCard("Itinerarios", Icons.AutoMirrored.Filled.AltRoute, Color(0xFFFF9800), Modifier.width(100.dp)) { onNavigate("ADMIN_RUTAS") } }
                        item { AccionCard("Usuarios", Icons.Default.People, Color(0xFF9C27B0), Modifier.width(100.dp)) { onNavigate("ADMIN_USUARIOS") } }
                        item { AccionCard("Almacenes", Icons.Default.Warehouse, Color(0xFFFF5722), Modifier.width(100.dp)) { onNavigate("ADMIN_ALMACENES") } }
                        item { AccionCard("Auditorías", Icons.Default.FactCheck, Color(0xFF607D8B), Modifier.width(100.dp)) { onNavigate("HISTORIAL_CARGAS") } }
                    }
                }
            }
            item { Text("Desempeño por Ruta", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 8.dp)) }
            
            if (uiState.isLoading && uiState.resumenVendedores.isEmpty()) {
                // 🔥 SKELETONS MIENTRAS CARGA (Para que no se vea vacío)
                items(3) { VendedorSkeleton() }
            } else {
                itemsIndexed(uiState.resumenVendedores, key = { _, seller -> "${seller.uid}_${seller.rutaNombre}" }) { index, seller ->
                    // 🌊 Entrada en cascada escalonada para rutas
                    var itemVisible by remember(seller.uid, seller.rutaNombre, startDate) { mutableStateOf(false) }
                    LaunchedEffect(seller.uid, seller.rutaNombre, startDate) {
                        itemVisible = true
                    }
                    val itemAlpha by animateFloatAsState(
                        targetValue = if (itemVisible) 1f else 0f,
                        animationSpec = tween(durationMillis = 400, delayMillis = index * 60, easing = FastOutSlowInEasing),
                        label = "sellerAlpha_$index"
                    )
                    val itemTranslationY by animateFloatAsState(
                        targetValue = if (itemVisible) 0f else 35f,
                        animationSpec = tween(durationMillis = 400, delayMillis = index * 60, easing = FastOutSlowInEasing),
                        label = "sellerTransY_$index"
                    )

                    val estadoReporteVendedor = remember(estadosReportesIa, seller.uid, startDate.time, endDate.time) {
                        ReporteAuditoriaIaManager.obtenerEstado(seller.uid, startDate, endDate)
                    }

                    VendedorCard(
                        seller = seller, 
                        formato = formatoMoneda,
                        etiquetaMeta = etiquetaMeta,
                        estadoReporteIa = if (!esSupervisor) estadoReporteVendedor else null,
                        onIniciarReporteIa = {
                            android.widget.Toast.makeText(
                                context,
                                "Generando reporte IA de ${seller.rutaNombre}...",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                            ReporteAuditoriaIaManager.iniciarGeneracionVendedor(
                                context = context,
                                seller = seller,
                                fechaInicio = startDate,
                                fechaFin = endDate
                            )
                        },
                        onReporteEnProcesoClick = {
                            android.widget.Toast.makeText(
                                context,
                                estadoReporteVendedor.progresoTexto.ifBlank { "Generando reporte de ${seller.rutaNombre}..." },
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        },
                        onVerPdfIa = { file -> ReporteAuditoriaIaManager.abrirPdf(context, file) },
                        onCompartirWhatsAppIa = { file ->
                            ReporteAuditoriaIaManager.compartirPorWhatsApp(
                                context = context,
                                file = file,
                                titulo = "Auditoría IA ${seller.nombre} - ${seller.rutaNombre} ($textoFecha)"
                            )
                        },
                        onRegenerarReporteIa = {
                            android.widget.Toast.makeText(
                                context,
                                "Regenerando reporte IA de ${seller.rutaNombre}...",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                            ReporteAuditoriaIaManager.iniciarGeneracionVendedor(
                                context = context,
                                seller = seller,
                                fechaInicio = startDate,
                                fechaFin = endDate,
                                forzarRegenerar = true
                            )
                        },
                        onClick = { sellerSeleccionado = seller; showSheet = true }, 
                        onPhotoClick = { uid -> onNavigate("REPORTE_SEMANAL?userId=$uid") },
                        modifier = Modifier
                            .graphicsLayer {
                                alpha = itemAlpha
                                translationY = itemTranslationY
                            }
                            .delisaGlowBorder(uiState.isLoading, shape = RoundedCornerShape(20.dp))
                    )
                }
                if (uiState.resumenVendedores.isEmpty()) { 
                    item { Text("No se encontraron rutas activas con transacciones.", color = Color.Gray, modifier = Modifier.padding(vertical = 12.dp)) } 
                }
            }
            item { Text("Últimas Ventas", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurface) }
            
            if (uiState.isLoading && uiState.todasLasVentasHoy.isEmpty()) {
                items(3) {
                    val brush = shimmerBrush()
                    Box(Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(12.dp)).background(brush))
                }
            } else {
                if (uiState.todasLasVentasHoy.isEmpty()) { 
                    item { Text("No hay transacciones registradas hoy.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp)) } 
                }
                itemsIndexed(uiState.todasLasVentasHoy.sortedByDescending { it.fecha }, key = { _, venta -> venta.id }) { index, venta ->
                    // 🌊 Entrada en cascada escalonada para las últimas ventas
                    var ventaVisible by remember(venta.id) { mutableStateOf(false) }
                    LaunchedEffect(venta.id) {
                        ventaVisible = true
                    }
                    val ventaAlpha by animateFloatAsState(
                        targetValue = if (ventaVisible) 1f else 0f,
                        animationSpec = tween(durationMillis = 350, delayMillis = (index.coerceAtMost(8)) * 40, easing = FastOutSlowInEasing),
                        label = "ventaAlpha_$index"
                    )
                    val ventaTransY by animateFloatAsState(
                        targetValue = if (ventaVisible) 0f else 25f,
                        animationSpec = tween(durationMillis = 350, delayMillis = (index.coerceAtMost(8)) * 40, easing = FastOutSlowInEasing),
                        label = "ventaTransY_$index"
                    )

                    Box(
                        modifier = Modifier.graphicsLayer {
                            alpha = ventaAlpha
                            translationY = ventaTransY
                        }
                    ) {
                        CardVentaAdmin(venta, formatoMoneda, formatoFecha) { onNavigate("detalle_venta_admin/${venta.id}") }
                    }
                }
            }
        }
    }
}

@Composable
fun AccionCard(titulo: String, icon: ImageVector, color: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    
    // 🎛️ Touch-pop elástico con física de resorte y sombra de acento
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 1.05f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "accionCardScale"
    )
    val elevation by animateDpAsState(
        targetValue = if (isPressed) 8.dp else 2.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "accionCardElevation"
    )

    Card(
        modifier = modifier
            .height(90.dp)
            .zIndex(if (isPressed) 2f else 1f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(elevation, RoundedCornerShape(16.dp), spotColor = color.copy(alpha = 0.5f))
            .clip(RoundedCornerShape(16.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = color),
                onClick = onClick
            ),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, null, tint = color, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(4.dp))
            Text(titulo, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun ResumenTotalCard(
    total: Double,
    tickets: Int,
    promedio: Double,
    formato: NumberFormat,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    metaTotal: Double = 0.0,
    metaCargada: Boolean = true,
    etiquetaMeta: String = "META INTELIGENTE"
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.98f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessLow),
        label = "totalCardScale"
    )

    // ✨ Destello sutil continuo en la tarjeta total
    val infiniteTransition = rememberInfiniteTransition(label = "resumenShimmer")
    val shimmerOffset by infiniteTransition.animateFloat(
        initialValue = -0.5f,
        targetValue = 1.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmerOffset"
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(8.dp, RoundedCornerShape(24.dp))
            .clip(RoundedCornerShape(24.dp))
            .clickable(interactionSource = interactionSource, indication = ripple(color = Color.White), onClick = onClick),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = DelisaRed)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(colors = listOf(DelisaRed, DelisaRedDark)))
                .drawWithContent {
                    drawContent()
                    val width = size.width
                    val x = shimmerOffset * width
                    val brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = 0.16f),
                            Color.Transparent
                        ),
                        startX = x - width * 0.3f,
                        endX = x + width * 0.3f
                    )
                    drawRect(brush = brush)
                }
                .padding(24.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.TrendingUp, null, tint = Color.White, modifier = Modifier.size(32.dp))
                Spacer(Modifier.height(4.dp))
                Text("VENTA TOTAL DEL DÍA", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                
                // 🔢 Odómetro Financiero en Venta Total
                AnimatedContent(
                    targetState = total,
                    transitionSpec = {
                        if (targetState >= initialState) {
                            (slideInVertically(animationSpec = tween(380, easing = FastOutSlowInEasing)) { height -> height / 2 } + fadeIn(animationSpec = tween(380)))
                                .togetherWith(slideOutVertically(animationSpec = tween(320, easing = FastOutSlowInEasing)) { height -> -height / 2 } + fadeOut(animationSpec = tween(260)))
                        } else {
                            (slideInVertically(animationSpec = tween(380, easing = FastOutSlowInEasing)) { height -> -height / 2 } + fadeIn(animationSpec = tween(380)))
                                .togetherWith(slideOutVertically(animationSpec = tween(320, easing = FastOutSlowInEasing)) { height -> height / 2 } + fadeOut(animationSpec = tween(260)))
                        }.using(SizeTransform(clip = false))
                    },
                    label = "odometroTotalAdmin"
                ) { targetTotal ->
                    Text(formato.format(targetTotal), color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.Black)
                }

                Spacer(Modifier.height(12.dp))

                // 🎯 META INTELIGENTE GLOBAL (suma de todos los vendedores)
                MetaInteligenteLinea(
                    etiqueta = etiquetaMeta,
                    vendido = total,
                    meta = metaTotal,
                    cargada = metaCargada,
                    formato = formato,
                    enFondoRojo = true
                )

                Spacer(Modifier.height(16.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("TICKETS", color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        AnimatedContent(
                            targetState = tickets,
                            transitionSpec = {
                                (slideInVertically { it / 2 } + fadeIn()).togetherWith(slideOutVertically { -it / 2 } + fadeOut())
                            },
                            label = "ticketsAnim"
                        ) { t ->
                            Text("$t", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                    Box(Modifier.width(1.dp).height(24.dp).background(Color.White.copy(alpha = 0.3f)))
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("TICKET PROM.", color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        AnimatedContent(
                            targetState = promedio,
                            transitionSpec = {
                                (slideInVertically { it / 2 } + fadeIn()).togetherWith(slideOutVertically { -it / 2 } + fadeOut())
                            },
                            label = "promedioAnim"
                        ) { p ->
                            Text(formato.format(p), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
            }
        }
    }
}

fun formatRelativeTime(timestamp: Long): String {
    val ahora = System.currentTimeMillis()
    val diff = ahora - timestamp
    
    val mins = (diff / 60_000).toInt()
    val horas = (mins / 60)
    val dias = (horas / 24)
    val semanas = (dias / 7)

    return when {
        diff < 60_000 -> "Justo ahora"
        diff < 3600_000 -> "Hace $mins min"
        horas < 24 -> {
            val rMins = mins % 60
            if (rMins > 0) "Hace $horas h y $rMins min" else "Hace $horas h"
        }
        dias < 7 -> {
            val rHoras = horas % 24
            if (rHoras > 0) "Hace $dias d y $rHoras h" else "Hace $dias d"
        }
        else -> {
            val rDias = dias % 7
            if (rDias > 0) "Hace $semanas sem y $rDias d" else "Hace $semanas sem"
        }
    }
}

@Composable
fun VendedorCard(
    seller: SellerSummary,
    formato: NumberFormat,
    estadoReporteIa: EstadoReporteIa? = null,
    onIniciarReporteIa: () -> Unit = {},
    onReporteEnProcesoClick: () -> Unit = {},
    onVerPdfIa: (java.io.File) -> Unit = {},
    onCompartirWhatsAppIa: (java.io.File) -> Unit = {},
    onRegenerarReporteIa: () -> Unit = {},
    onClick: () -> Unit,
    onPhotoClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    etiquetaMeta: String = "META INTELIGENTE"
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(targetValue = if (isPressed) 0.98f else 1f, animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy), label = "vendedorCardScale")
    
    // 🔥 CALCULO DE ESTADO ONLINE AL INICIO PARA REUTILIZAR
    val ahora = System.currentTimeMillis()
    val tiempoSinPulso = if (seller.lastSeen != null) ahora - seller.lastSeen else Long.MAX_VALUE
    val estaOnline = tiempoSinPulso < 300_000 // 5 minutos

    Card(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(4.dp, RoundedCornerShape(20.dp))
            .clip(RoundedCornerShape(20.dp))
            .clickable(
                interactionSource = interactionSource, 
                indication = ripple(color = DelisaRed.copy(alpha = 0.1f)), 
                onClick = onClick
            ), 
        shape = RoundedCornerShape(20.dp), 
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // ℹ️ CONTENIDO PRINCIPAL
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val photoInteractionSource = remember { MutableInteractionSource() }
                    val isPhotoPressed by photoInteractionSource.collectIsPressedAsState()
                    val photoScale by animateFloatAsState(targetValue = if (isPhotoPressed) 1.3f else 1f, animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow), label = "photoScale")
                    
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(56.dp)) {
                        if (seller.estaEnRuta) {
                            val infiniteTransition = rememberInfiniteTransition(label = "photoEffect")
                            val rotation by infiniteTransition.animateFloat(initialValue = 0f, targetValue = 360f, animationSpec = infiniteRepeatable(tween(3000, easing = LinearEasing)), label = "rotation")
                            Box(modifier = Modifier.size(54.dp).graphicsLayer { rotationZ = rotation }.background(Brush.sweepGradient(listOf(DelisaRed, Color.Transparent, DelisaRed)), CircleShape))
                        }
                        Box(contentAlignment = Alignment.BottomEnd, modifier = Modifier.graphicsLayer { scaleX = photoScale; scaleY = photoScale }.size(44.dp).shadow(if (isPhotoPressed) 12.dp else 2.dp, RoundedCornerShape(12.dp), spotColor = DelisaRed).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface).clickable(interactionSource = photoInteractionSource, indication = ripple(bounded = false, color = DelisaRed), onClick = { onPhotoClick(seller.uid) })) {
                            val context = LocalContext.current
                            val fotoSource = remember(seller.localPhotoPath, seller.photoUrl) {
                                if (!seller.localPhotoPath.isNullOrEmpty()) {
                                    val f = java.io.File(seller.localPhotoPath)
                                    if (f.exists()) f else seller.photoUrl
                                } else {
                                    seller.photoUrl
                                }
                            }

                            if (seller.photoUrl.isNotEmpty() || !seller.localPhotoPath.isNullOrEmpty()) { 
                                AsyncImage(
                                    model = coil.request.ImageRequest.Builder(context)
                                        .data(fotoSource)
                                        .crossfade(200)
                                        .placeholder(R.drawable.repartidor)
                                        .error(R.drawable.repartidor)
                                        .build(), 
                                    contentDescription = null, 
                                    contentScale = ContentScale.Crop, 
                                    modifier = Modifier.fillMaxSize()
                                ) 
                            } else { 
                                Box(modifier = Modifier.fillMaxSize().background(DelisaRed.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) { Icon(Icons.Default.Group, null, tint = DelisaRed, modifier = Modifier.size(24.dp)) } 
                            }
                            Box(modifier = Modifier.offset(x = 3.dp, y = 3.dp).size(14.dp).background(MaterialTheme.colorScheme.surface, CircleShape).padding(2.dp)) { Box(modifier = Modifier.fillMaxSize().background(if (seller.estaEnRuta) DelisaGreen else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), CircleShape)) }
                        }
                    }
                    
                    Spacer(Modifier.width(12.dp))
                    
                    Column(Modifier.weight(1f)) { 
                        Text(seller.rutaNombre, fontWeight = FontWeight.Black, fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
                        
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                            if (estaOnline) {
                                val radarTransition = rememberInfiniteTransition(label = "radarPulseAdmin")
                                val radarScale by radarTransition.animateFloat(
                                    initialValue = 1f,
                                    targetValue = 2.4f,
                                    animationSpec = infiniteRepeatable(
                                        animation = tween(1800, easing = FastOutSlowInEasing),
                                        repeatMode = RepeatMode.Restart
                                    ),
                                    label = "radarScaleAdmin"
                                )
                                val radarAlpha by radarTransition.animateFloat(
                                    initialValue = 0.65f,
                                    targetValue = 0.0f,
                                    animationSpec = infiniteRepeatable(
                                        animation = tween(1800, easing = FastOutSlowInEasing),
                                        repeatMode = RepeatMode.Restart
                                    ),
                                    label = "radarAlphaAdmin"
                                )

                                Box(modifier = Modifier.size(12.dp), contentAlignment = Alignment.Center) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .graphicsLayer {
                                                scaleX = radarScale
                                                scaleY = radarScale
                                                alpha = radarAlpha
                                            }
                                            .clip(CircleShape)
                                            .background(DelisaGreen)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(DelisaGreen)
                                    )
                                }
                            } else {
                                Box(modifier = Modifier.size(12.dp), contentAlignment = Alignment.Center) {
                                    Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(Color.Gray))
                                }
                            }
                            Spacer(Modifier.width(6.dp))
                            val statusText = if (estaOnline) "EN LÍNEA" else "SIN SEÑAL"
                            val timeAgo = if (seller.lastSeen != null) formatRelativeTime(seller.lastSeen) else "Sin reporte"
                            Text(text = "$statusText • $timeAgo", fontSize = 10.sp, color = if (estaOnline) DelisaGreenDark else Color.Gray, fontWeight = FontWeight.Bold)
                        }
                    }

                    // 🔢 Odómetro suave + Botón Reporte IA individual debajo
                    Column(horizontalAlignment = Alignment.End) {
                        AnimatedContent(
                            targetState = seller.totalVendido,
                            transitionSpec = {
                                if (targetState >= initialState) {
                                    (slideInVertically(animationSpec = tween(350, easing = FastOutSlowInEasing)) { height -> height / 2 } + fadeIn(animationSpec = tween(350)))
                                        .togetherWith(slideOutVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) { height -> -height / 2 } + fadeOut(animationSpec = tween(250)))
                                } else {
                                    (slideInVertically(animationSpec = tween(350, easing = FastOutSlowInEasing)) { height -> -height / 2 } + fadeIn(animationSpec = tween(350)))
                                        .togetherWith(slideOutVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) { height -> height / 2 } + fadeOut(animationSpec = tween(250)))
                                }.using(SizeTransform(clip = false))
                            },
                            label = "sellerTotalAnim"
                        ) { tv ->
                            Text(formato.format(tv), fontWeight = FontWeight.Black, color = DelisaRed, fontSize = 20.sp)
                        }

                        if (estadoReporteIa != null) {
                            Spacer(Modifier.height(6.dp))
                            BotonReporteIaChip(
                                estado = estadoReporteIa,
                                onIniciar = onIniciarReporteIa,
                                onEnProcesoClick = onReporteEnProcesoClick,
                                onVerPdf = onVerPdfIa,
                                onCompartirWhatsApp = onCompartirWhatsAppIa,
                                onRegenerar = onRegenerarReporteIa
                            )
                        }
                    }
                }
                
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant, thickness = 1.dp)
                Spacer(Modifier.height(12.dp))

                // 🎯 LÍNEA DE META INTELIGENTE (día / periodo seleccionado)
                MetaInteligenteLinea(
                    etiqueta = etiquetaMeta,
                    vendido = seller.totalVendido,
                    meta = seller.metaPeriodo,
                    cargada = seller.metaCargada,
                    formato = formato
                )

                Spacer(Modifier.height(14.dp))
                
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) { 
                    val clientesTxt = if (seller.clientesProgramados > 0) {
                        "${seller.clientesConVenta}/${seller.clientesProgramados}"
                    } else {
                        "${seller.clientesConVenta}"
                    }
                    MetricItem("CLIENTES", clientesTxt, Modifier.weight(1f))
                    MetricDivider()
                    MetricItem("TICKET PROM.", formato.format(seller.ticketPromedio), Modifier.weight(1.3f))
                    MetricDivider()
                    MetricItem("VENTAS", "${seller.totalTicketsActivos}", Modifier.weight(1f)) 
                }
                
                val mostrarBreakdown = seller.perfilesVenta.size > 1 || seller.perfilesVenta.any { it.nombre.trim().equals("Frituras", ignoreCase = true) }
                if (mostrarBreakdown) { 
                    Spacer(Modifier.height(16.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    Spacer(Modifier.height(12.dp))
                    BreakdownPerfiles(breakdown = seller.breakdown, formato = formato, mostrarTitulo = false, compacto = true) 
                }

                // 🌶️ CONTADOR Y DESGLOSE DE GOMITAS ENCHILADAS
                if (seller.gomitasBreakdown != null) {
                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    Spacer(Modifier.height(12.dp))
                    GomitasEnchiladasContador(breakdown = seller.gomitasBreakdown)
                }
            }

            // 🔥 PORCENTAJE DE BATERÍA MINIMALISTA CON PULSO DE RESPIRACIÓN AL CARGAR
            if (seller.bateria != null) {
                val chargingAlpha = if (seller.estaCargando) {
                    val chargingTransition = rememberInfiniteTransition(label = "chargingPulse")
                    val alpha by chargingTransition.animateFloat(
                        initialValue = 0.45f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(900, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "chargingAlpha"
                    )
                    alpha
                } else {
                    1f
                }

                Surface(
                    color = if (seller.estaCargando) DelisaBlue.copy(alpha = 0.12f * chargingAlpha) else Color.Transparent,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.padding(top = 0.dp, start = 2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        if (seller.estaCargando) {
                            Icon(
                                imageVector = Icons.Default.Bolt,
                                contentDescription = null,
                                tint = DelisaBlue.copy(alpha = chargingAlpha),
                                modifier = Modifier.size(10.dp)
                            )
                            Spacer(Modifier.width(2.dp))
                        }
                        Text(
                            text = "${seller.bateria}%",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = when {
                                !estaOnline -> Color.Gray
                                seller.estaCargando -> DelisaBlue.copy(alpha = (0.7f + 0.3f * chargingAlpha).coerceIn(0f, 1f))
                                seller.bateria < 20 -> DelisaRed
                                seller.bateria < 50 -> WarningOrange
                                else -> DelisaGreen
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun MetricItem(label: String, value: String, modifier: Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) { 
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Black)
        Spacer(Modifier.height(4.dp))
        Text(value, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.ExtraBold) 
    }
}

@Composable
fun MetricDivider() {
    Box(modifier = Modifier.height(30.dp).width(1.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)))
}

/**
 * 🎯 Línea compacta de Meta Inteligente: barra de avance + % + faltante/superado.
 * Verde ≥ 100%, naranja ≥ 60%, rojo < 60%.
 */
@Composable
fun MetaInteligenteLinea(
    etiqueta: String,
    vendido: Double,
    meta: Double,
    cargada: Boolean,
    formato: NumberFormat,
    enFondoRojo: Boolean = false // 🎨 Variante para la tarjeta roja de Venta Total
) {
    val onVariant = if (enFondoRojo) Color.White.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant
    val colorTexto = if (enFondoRojo) Color.White else MaterialTheme.colorScheme.onSurface
    val colorTrack = if (enFondoRojo) Color.White.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceVariant
    val tamEtiqueta = if (enFondoRojo) 11.sp else 10.sp

    if (!cargada) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.AutoGraph, null, tint = onVariant, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text("$etiqueta • calculando...", fontSize = tamEtiqueta, fontWeight = FontWeight.Black, color = onVariant)
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
                color = onVariant.copy(alpha = 0.4f),
                trackColor = colorTrack
            )
        }
        return
    }

    if (meta <= 0.0) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.AutoGraph, null, tint = onVariant.copy(alpha = 0.6f), modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text("Sin meta inteligente proyectada", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = onVariant.copy(alpha = 0.7f))
        }
        return
    }

    val avance = (vendido / meta).toFloat()
    val pct = (avance * 100).toInt()
    val colorAvance = when {
        avance >= 1f -> DelisaGreen
        avance >= 0.6f -> WarningOrange
        else -> DelisaRed
    }
    // Sobre fondo rojo la barra roja no se vería: usamos tonos claros
    val colorBarra = if (enFondoRojo) {
        when {
            avance >= 1f -> Color(0xFF69F0AE)
            avance >= 0.6f -> Color(0xFFFFD54F)
            else -> Color.White
        }
    } else colorAvance
    val progresoAnimado by animateFloatAsState(
        targetValue = avance.coerceIn(0f, 1f),
        animationSpec = tween(700, easing = FastOutSlowInEasing),
        label = "metaProgreso"
    )

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.AutoGraph, null, tint = if (enFondoRojo) Color.White else Color(0xFF00897B), modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                etiqueta,
                fontSize = tamEtiqueta,
                fontWeight = FontWeight.Black,
                color = onVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(formato.format(meta), fontSize = if (enFondoRojo) 14.sp else 12.sp, fontWeight = FontWeight.ExtraBold, color = colorTexto)
            Spacer(Modifier.width(8.dp))
            Surface(color = if (enFondoRojo) Color.White else colorAvance.copy(alpha = 0.15f), shape = RoundedCornerShape(6.dp)) {
                Text(
                    "$pct%",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    color = colorAvance,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { progresoAnimado },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
            color = colorBarra,
            trackColor = colorTrack,
            drawStopIndicator = {}
        )
        Spacer(Modifier.height(4.dp))
        val diferencia = vendido - meta
        Text(
            text = if (diferencia >= 0) "✅ Meta superada por ${formato.format(diferencia)}" else "Faltan ${formato.format(-diferencia)}",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = when {
                enFondoRojo -> Color.White.copy(alpha = 0.9f)
                diferencia >= 0 -> DelisaGreenDark
                else -> onVariant
            }
        )
    }
}

@Composable
fun GomitasEnchiladasContador(
    breakdown: GomitasBreakdown
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        // Cabecera minimalista alineada al estilo de la tarjeta
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(DelisaRed)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "GOMITAS ENCHILADAS",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    letterSpacing = 1.sp
                )
            }

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (breakdown.totalPiezas > 0) DelisaRed.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
            ) {
                Text(
                    text = "${breakdown.totalPiezas} pzas",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    color = if (breakdown.totalPiezas > 0) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Fila limpia de 4 columnas (mismo estilo visual que CLIENTES | TICKET PROM. | VENTAS)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                .padding(vertical = 10.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            breakdown.variedades.forEachIndexed { index, variedad ->
                val tieneVenta = variedad.piezas > 0
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = variedad.nombre.uppercase(),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Black,
                        color = if (tieneVenta) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "${variedad.piezas}",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (tieneVenta) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                    )
                }

                if (index < breakdown.variedades.lastIndex) {
                    Box(
                        modifier = Modifier
                            .height(24.dp)
                            .width(1.dp)
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                    )
                }
            }
        }
    }
}

@Composable
fun CardVentaAdmin(venta: VentaEntity, formato: NumberFormat, fHora: SimpleDateFormat, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(targetValue = if (isPressed) 0.97f else 1f, label = "ventaCardScale")
    val context = LocalContext.current

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(2.dp, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.1f)),
                onClick = onClick
            ),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (venta.estado == "CANCELADA") MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface
        )
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val fotoSource = remember(venta.clienteImagenUrl) {
                val url = venta.clienteImagenUrl
                if (!url.isNullOrEmpty() && (url.startsWith("/") || url.startsWith("file:"))) {
                    val path = if (url.startsWith("file://")) url.removePrefix("file://") else url
                    val file = java.io.File(path)
                    if (file.exists()) file else url
                } else {
                    url
                }
            }

            // 📸 Foto del Cliente / Avatar de Tienda con fallback
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .shadow(1.dp, RoundedCornerShape(12.dp))
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (venta.estado == "CANCELADA") DelisaRed.copy(alpha = 0.1f)
                        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (fotoSource != null && (fotoSource is java.io.File || (fotoSource is String && fotoSource.isNotEmpty()))) {
                    AsyncImage(
                        model = coil.request.ImageRequest.Builder(context)
                            .data(fotoSource)
                            .crossfade(200)
                            .build(),
                        contentDescription = venta.clienteNombre,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = if (venta.estado == "CANCELADA") Icons.Default.Cancel else Icons.Default.Storefront,
                        contentDescription = null,
                        tint = if (venta.estado == "CANCELADA") DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(22.dp)
                    )
                }

                // Si está cancelada y tiene foto, superponemos un sello de cancelación
                if (venta.estado == "CANCELADA" && !venta.clienteImagenUrl.isNullOrEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Cancel,
                            contentDescription = "Cancelada",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "FOLIO #${venta.id.takeLast(6).uppercase()}",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (venta.estado == "CANCELADA") {
                        Spacer(Modifier.width(8.dp))
                        Surface(color = DelisaRed, shape = RoundedCornerShape(4.dp)) {
                            Text(
                                "ANULADA",
                                color = Color.White,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Black,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = venta.clienteNombre,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    style = if (venta.estado == "CANCELADA") androidx.compose.ui.text.TextStyle(textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough) else androidx.compose.ui.text.TextStyle.Default,
                    color = if (venta.estado == "CANCELADA") MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    fHora.format(Date(venta.fecha)),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                text = formato.format(venta.total),
                fontWeight = FontWeight.ExtraBold,
                fontSize = 16.sp,
                color = if (venta.estado == "CANCELADA") MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun MenuReporteIaListo(
    expanded: Boolean,
    onDismiss: () -> Unit,
    pdfFile: java.io.File?,
    onVerPdf: (java.io.File) -> Unit,
    onCompartirWhatsApp: (java.io.File) -> Unit,
    onRegenerar: () -> Unit
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss
    ) {
        DropdownMenuItem(
            text = { Text("Ver PDF", fontWeight = FontWeight.Bold) },
            leadingIcon = { Icon(Icons.Default.PictureAsPdf, null, tint = DelisaRed) },
            onClick = {
                onDismiss()
                pdfFile?.let(onVerPdf)
            }
        )
        DropdownMenuItem(
            text = { Text("Compartir por WhatsApp", fontWeight = FontWeight.Bold) },
            leadingIcon = { Icon(Icons.Default.Share, null, tint = DelisaGreen) },
            onClick = {
                onDismiss()
                pdfFile?.let(onCompartirWhatsApp)
            }
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
        DropdownMenuItem(
            text = { Text("Regenerar reporte", fontWeight = FontWeight.Medium) },
            leadingIcon = { Icon(Icons.Default.Refresh, null, tint = Color(0xFF673AB7)) },
            onClick = {
                onDismiss()
                onRegenerar()
            }
        )
    }
}

@Composable
fun BotonReporteIaToolbar(
    estado: EstadoReporteIa,
    onIniciar: () -> Unit,
    onEnProcesoClick: () -> Unit,
    onVerPdf: (java.io.File) -> Unit,
    onCompartirWhatsApp: (java.io.File) -> Unit,
    onRegenerar: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val isDark = LocalIsDarkTheme.current
    val surfaceBg = MaterialTheme.colorScheme.surface
    val colorIa = if (isDark) Color(0xFFB39DDB) else Color(0xFF5E5CE6)
    val colorReadyTint = if (isDark) Color(0xFF81C784) else DelisaGreenDark
    val aiSweepColors = remember {
        listOf(Color(0xFF6C63FF), Color(0xFF4FC3F7), Color(0xFFB39DDB), Color.White, Color(0xFF6C63FF))
    }
    val readySweepColors = remember {
        listOf(DelisaGreen, Color(0xFF81C784), Color.White.copy(alpha = 0.9f), DelisaGreen)
    }

    val isGenerating = estado.estado == EstadoProcesoReporte.GENERANDO
    val isReady = estado.estado == EstadoProcesoReporte.LISTO
    val isError = estado.estado == EstadoProcesoReporte.ERROR

    // Crecimiento elástico sutil cuando el PDF ya está listo
    val baseScale by animateFloatAsState(
        targetValue = if (isReady) 1.09f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "toolbarIaBaseScale"
    )

    // Animaciones continuas solo cuando está generando o listo (cero costo en reposo)
    var readyPulse = 1f
    var sparkleScale = 1f
    var sparkleRotation = 0f
    if (isGenerating || isReady) {
        val infiniteTransition = rememberInfiniteTransition(label = "toolbarIaAnim")
        if (isReady) {
            readyPulse = infiniteTransition.animateFloat(
                initialValue = 1.0f,
                targetValue = 1.04f,
                animationSpec = infiniteRepeatable(tween(1900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                label = "toolbarIaReadyPulse"
            ).value
        } else {
            sparkleScale = infiniteTransition.animateFloat(
                initialValue = 0.88f,
                targetValue = 1.12f,
                animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                label = "toolbarIaSparkleScale"
            ).value
            sparkleRotation = infiniteTransition.animateFloat(
                initialValue = -8f,
                targetValue = 8f,
                animationSpec = infiniteRepeatable(tween(1200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                label = "toolbarIaSparkleRot"
            ).value
        }
    }

    val finalScale = if (isReady) baseScale * readyPulse else baseScale

    Box(modifier = Modifier.padding(horizontal = 2.dp)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .graphicsLayer {
                    scaleX = finalScale
                    scaleY = finalScale
                }
                .aiEnergyGlowBorder(
                    enabled = isGenerating || isReady,
                    colors = if (isReady) readySweepColors else aiSweepColors,
                    haloColor = if (isReady) DelisaGreen else Color(0xFF6C63FF),
                    shape = CircleShape,
                    borderWidth = if (isGenerating) 2.dp else 1.5.dp,
                    glowRadius = if (isGenerating) 8.dp else 6.dp,
                    rotationDurationMs = if (isGenerating) 1500 else 3200,
                    minHaloAlpha = if (isGenerating) 0.18f else 0.10f,
                    maxHaloAlpha = if (isGenerating) 0.50f else 0.34f
                )
                .clip(CircleShape)
                .then(
                    when {
                        isReady -> Modifier
                            .background(surfaceBg)
                            .background(DelisaGreen.copy(alpha = if (isDark) 0.16f else 0.11f))
                        isGenerating -> Modifier.background(surfaceBg)
                        isError -> Modifier
                            .background(DelisaRed.copy(alpha = 0.10f))
                            .border(1.dp, DelisaRed.copy(alpha = 0.45f), CircleShape)
                        else -> Modifier
                            .background(colorIa.copy(alpha = 0.08f))
                            .border(1.dp, colorIa.copy(alpha = 0.25f), CircleShape)
                    }
                )
                .clickable {
                    when (estado.estado) {
                        EstadoProcesoReporte.IDLE, EstadoProcesoReporte.ERROR -> onIniciar()
                        EstadoProcesoReporte.GENERANDO -> onEnProcesoClick()
                        EstadoProcesoReporte.LISTO -> menuExpanded = true
                    }
                }
        ) {
            when (estado.estado) {
                EstadoProcesoReporte.GENERANDO -> {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = "Generando reporte IA consolidado",
                        tint = colorIa,
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer {
                                scaleX = sparkleScale
                                scaleY = sparkleScale
                                rotationZ = sparkleRotation
                            }
                    )
                }
                EstadoProcesoReporte.LISTO -> {
                    Icon(
                        imageVector = Icons.Default.PictureAsPdf,
                        contentDescription = "Reporte IA consolidado listo",
                        tint = colorReadyTint,
                        modifier = Modifier.size(19.dp)
                    )
                }
                EstadoProcesoReporte.ERROR -> {
                    Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = "Reintentar reporte IA",
                        tint = DelisaRed,
                        modifier = Modifier.size(19.dp)
                    )
                }
                EstadoProcesoReporte.IDLE -> {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = "Generar PDF consolidado IA",
                        tint = colorIa,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }

        MenuReporteIaListo(
            expanded = menuExpanded,
            onDismiss = { menuExpanded = false },
            pdfFile = estado.pdfFile,
            onVerPdf = onVerPdf,
            onCompartirWhatsApp = onCompartirWhatsApp,
            onRegenerar = onRegenerar
        )
    }
}

@Composable
fun BotonReporteIaChip(
    estado: EstadoReporteIa,
    onIniciar: () -> Unit,
    onEnProcesoClick: () -> Unit,
    onVerPdf: (java.io.File) -> Unit,
    onCompartirWhatsApp: (java.io.File) -> Unit,
    onRegenerar: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val isDark = LocalIsDarkTheme.current
    val surfaceBg = MaterialTheme.colorScheme.surface
    val colorIa = if (isDark) Color(0xFFB39DDB) else Color(0xFF5E5CE6)
    val colorReadyTint = if (isDark) Color(0xFF81C784) else DelisaGreenDark
    val aiSweepColors = remember {
        listOf(Color(0xFF6C63FF), Color(0xFF4FC3F7), Color(0xFFB39DDB), Color.White, Color(0xFF6C63FF))
    }
    val readySweepColors = remember {
        listOf(DelisaGreen, Color(0xFF81C784), Color.White.copy(alpha = 0.9f), DelisaGreen)
    }

    val isGenerating = estado.estado == EstadoProcesoReporte.GENERANDO
    val isReady = estado.estado == EstadoProcesoReporte.LISTO
    val isError = estado.estado == EstadoProcesoReporte.ERROR
    val shape = RoundedCornerShape(12.dp)

    val labelText = when (estado.estado) {
        EstadoProcesoReporte.IDLE -> "Reporte IA"
        EstadoProcesoReporte.GENERANDO -> "Analizando..."
        EstadoProcesoReporte.LISTO -> "PDF Listo"
        EstadoProcesoReporte.ERROR -> "Reintentar"
    }

    val contentColor = when (estado.estado) {
        EstadoProcesoReporte.IDLE -> colorIa
        EstadoProcesoReporte.GENERANDO -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
        EstadoProcesoReporte.LISTO -> colorReadyTint
        EstadoProcesoReporte.ERROR -> DelisaRed
    }

    // Crecimiento elástico suave cuando el PDF queda listo
    val baseScale by animateFloatAsState(
        targetValue = if (isReady) 1.06f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "chipIaBaseScale"
    )

    var readyPulse = 1f
    var sparkleScale = 1f
    if (isGenerating || isReady) {
        val infiniteTransition = rememberInfiniteTransition(label = "chipIaAnim")
        if (isReady) {
            readyPulse = infiniteTransition.animateFloat(
                initialValue = 1.0f,
                targetValue = 1.03f,
                animationSpec = infiniteRepeatable(tween(1900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                label = "chipIaReadyPulse"
            ).value
        } else {
            sparkleScale = infiniteTransition.animateFloat(
                initialValue = 0.88f,
                targetValue = 1.12f,
                animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                label = "chipIaSparkle"
            ).value
        }
    }

    val finalScale = if (isReady) baseScale * readyPulse else baseScale

    Box {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = finalScale
                    scaleY = finalScale
                }
                .aiEnergyGlowBorder(
                    enabled = isGenerating || isReady,
                    colors = if (isReady) readySweepColors else aiSweepColors,
                    haloColor = if (isReady) DelisaGreen else Color(0xFF6C63FF),
                    shape = shape,
                    borderWidth = if (isGenerating) 2.dp else 1.5.dp,
                    glowRadius = if (isGenerating) 8.dp else 6.dp,
                    rotationDurationMs = if (isGenerating) 1500 else 3200,
                    minHaloAlpha = if (isGenerating) 0.18f else 0.10f,
                    maxHaloAlpha = if (isGenerating) 0.50f else 0.34f
                )
                .clip(shape)
                .then(
                    when {
                        isReady -> Modifier
                            .background(surfaceBg)
                            .background(DelisaGreen.copy(alpha = if (isDark) 0.16f else 0.11f))
                        isGenerating -> Modifier.background(surfaceBg)
                        isError -> Modifier
                            .background(DelisaRed.copy(alpha = 0.10f))
                            .border(1.dp, DelisaRed.copy(alpha = 0.42f), shape)
                        else -> Modifier
                            .background(colorIa.copy(alpha = 0.08f))
                            .border(1.dp, colorIa.copy(alpha = 0.25f), shape)
                    }
                )
                .clickable {
                    when (estado.estado) {
                        EstadoProcesoReporte.IDLE, EstadoProcesoReporte.ERROR -> onIniciar()
                        EstadoProcesoReporte.GENERANDO -> onEnProcesoClick()
                        EstadoProcesoReporte.LISTO -> menuExpanded = true
                    }
                }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(
                    horizontal = if (isReady) 10.dp else 8.dp,
                    vertical = if (isReady) 5.5.dp else 4.5.dp
                )
            ) {
                when (estado.estado) {
                    EstadoProcesoReporte.GENERANDO -> {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = colorIa,
                            modifier = Modifier
                                .size(13.dp)
                                .graphicsLayer {
                                    scaleX = sparkleScale
                                    scaleY = sparkleScale
                                }
                        )
                    }
                    EstadoProcesoReporte.LISTO -> {
                        Icon(
                            imageVector = Icons.Default.PictureAsPdf,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    EstadoProcesoReporte.ERROR -> {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    EstadoProcesoReporte.IDLE -> {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    text = labelText,
                    fontSize = if (isReady) 10.5.sp else 10.sp,
                    fontWeight = if (isReady) FontWeight.Black else FontWeight.ExtraBold,
                    color = contentColor
                )
            }
        }

        MenuReporteIaListo(
            expanded = menuExpanded,
            onDismiss = { menuExpanded = false },
            pdfFile = estado.pdfFile,
            onVerPdf = onVerPdf,
            onCompartirWhatsApp = onCompartirWhatsApp,
            onRegenerar = onRegenerar
        )
    }
}

@Preview(showBackground = true, showSystemUi = true, name = "Admin Dashboard - Con Datos")
@Composable
fun DashboardPreview() {
    val dummyVentas = listOf(VentaEntity(id = "1", clienteId = "c1", clienteNombre = "Abarrotes Don Pepe", clienteImagenUrl = null, total = 1540.0, metodoPago = "Efectivo", vendedorId = "v1", vendedorNombre = "Juan", almacenId = "a1", fecha = System.currentTimeMillis(), horaDispositivo = System.currentTimeMillis(), horaVerificada = System.currentTimeMillis(), alertaTiempo = false, latitudVenta = 0.0, longitudVenta = 0.0, fueraDeRango = false, fotoEvidenciaVisita = null, sincronizado = true, firestoreId = null), VentaEntity(id = "2", clienteId = "c2", clienteNombre = "Mini Super El Sol", clienteImagenUrl = null, total = 890.0, metodoPago = "Transferencia", vendedorId = "v1", vendedorNombre = "Juan", almacenId = "a1", fecha = System.currentTimeMillis(), horaDispositivo = System.currentTimeMillis(), horaVerificada = System.currentTimeMillis(), alertaTiempo = false, latitudVenta = 0.0, longitudVenta = 0.0, fueraDeRango = false, fotoEvidenciaVisita = null, sincronizado = true, firestoreId = null))
    val dummySellers = listOf(SellerSummary("v1", "Juan Pérez", "Ruta 1 Delisa", "", 2430.0, 12, 202.5, dummyVentas))
    val uiState = DashboardUiState(isLoading = false, totalVentasDia = 15450.0, totalTicketsDia = 45, totalClientesDia = 38, ticketPromedioGlobal = 343.33, resumenVendedores = dummySellers, todasLasVentasHoy = dummyVentas)
    DeliveryTheme { DashboardContent(uiState = uiState, onDateRangeSelected = { _, _ -> }, onNavigate = {}, onAnalyticsClick = { _, _ -> }, onSanearAlmacen = {}, onSanearCliente = {}, onResetMsg = {}) }
}

@Preview(showBackground = true, showSystemUi = true, name = "Admin Dashboard - Cargando")
@Composable
fun DashboardCargandoPreview() {
    DeliveryTheme { DashboardContent(uiState = DashboardUiState(isLoading = true), onDateRangeSelected = { _, _ -> }, onNavigate = {}, onAnalyticsClick = { _, _ -> }, onSanearAlmacen = {}, onSanearCliente = {}, onResetMsg = {}) }
}

@Preview(showBackground = true, showSystemUi = true, name = "Admin Dashboard - Vacío")
@Composable
fun DashboardVacioPreview() {
    DeliveryTheme { DashboardContent(uiState = DashboardUiState(isLoading = false, todasLasVentasHoy = emptyList(), resumenVendedores = emptyList()), onDateRangeSelected = { _, _ -> }, onNavigate = {}, onAnalyticsClick = { _, _ -> }, onSanearAlmacen = {}, onSanearCliente = {}, onResetMsg = {}) }
}
