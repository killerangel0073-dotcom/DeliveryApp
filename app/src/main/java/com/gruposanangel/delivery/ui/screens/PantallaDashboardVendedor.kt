package com.gruposanangel.delivery.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.google.firebase.auth.FirebaseAuth
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.SegundoPlano.BatteryState
import com.gruposanangel.delivery.SegundoPlano.LocationState
import com.gruposanangel.delivery.VentaRepository
import com.gruposanangel.delivery.data.*
import com.gruposanangel.delivery.ui.theme.*
import com.gruposanangel.delivery.utilidades.PantallaSeleccionImpresora
import com.gruposanangel.delivery.utilidades.VendorBatteryIndicator
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val bluetoothPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
} else {
    arrayOf(Manifest.permission.BLUETOOTH, Manifest.permission.BLUETOOTH_ADMIN)
}

@Composable
fun PantallaDashboardVendedor(
    navController: NavController,
    impresoraSeleccionada: BluetoothDevice? = null,
    onImpresoraSeleccionada: (BluetoothDevice) -> Unit = {}
) {
    val context = LocalContext.current
    val isPreview = LocalInspectionMode.current
    val db = AppDatabase.getDatabase(context)
    val ventaRepository = VentaRepository(db.VentaDao(), db.productoDao())
    val firebaseDataSource = FirebaseDataSource()
    val repositoryUsuario = RepositoryUsuario(firebaseDataSource, db.usuarioDao())
    val userId = if (!isPreview) FirebaseAuth.getInstance().currentUser?.uid ?: "" else "preview_user"
    val inventarioRepo = RepositoryInventario(FirebaseDataSource(), db.productoDao(), db.VentaDao(), db.movimientoInventarioDao())
    val gastoRepo = RepositoryGasto(db.gastoDao())

    val viewModel: DashboardVendedorViewModel = viewModel(
        key = "Dashboard_$userId",
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = 
                DashboardVendedorViewModel(context.applicationContext, ventaRepository, repositoryUsuario, inventarioRepo, gastoRepo, userId) as T
        }
    )

    val uiState by viewModel.uiState.collectAsState()
    val estadoVelocidad by LocationState.velocidad.collectAsState()
    val estadoBateria by BatteryState.state.collectAsState()

    var showPrinterDialog by remember { mutableStateOf(false) }
    var pairedDevices by remember { mutableStateOf<List<BluetoothDevice>>(emptyList()) }
    
    val bluetoothManager = remember { context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager }
    val bluetoothAdapter = remember { bluetoothManager.adapter }

    val bluetoothLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { perms ->
        if (perms.values.all { it }) {
            pairedDevices = bluetoothAdapter?.bondedDevices?.toList() ?: emptyList()
            showPrinterDialog = true
        } else {
            Toast.makeText(context, "Se requieren permisos de Bluetooth", Toast.LENGTH_SHORT).show()
        }
    }

    val isDark = ThemeConfig.isActuallyDark

    // 🔥 RESET PROACTIVO AL SALIR
    DisposableEffect(Unit) {
        onDispose { 
            viewModel.resetFiltro()
        }
    }

    DeliveryTheme(darkTheme = isDark) {
        Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            DashboardVendedorView(
                uiState = uiState,
                velocidadKmh = estadoVelocidad.kmh,
                bateriaNivel = estadoBateria.level,
                estaCargando = estadoBateria.isCharging,
                impresoraSeleccionada = impresoraSeleccionada,
                onToggleRuta = { viewModel.toggleRuta(it) },
                onArqueoClick = { navController.navigate("PANTALLA_ARQUEO") },
                onNavigate = { navController.navigate(it) },
                onGastoRegistrado = { m, c, d, cb -> viewModel.registrarGasto(m, c, d, cb) },
                onMetaFriturasChange = { viewModel.actualizarMetaFrituras(it) },
                onFechaFiltroChange = { inicio, fin -> viewModel.actualizarRangoFechas(inicio, fin) },
                onConfigurarImpresora = {
                    val hasPermission = bluetoothPermissions.all {
                        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
                    }
                    if (hasPermission) {
                        pairedDevices = bluetoothAdapter?.bondedDevices?.toList() ?: emptyList()
                        showPrinterDialog = true
                    } else {
                        bluetoothLauncher.launch(bluetoothPermissions)
                    }
                },
                isRefreshing = uiState.isRefreshing,
                onRefresh = { viewModel.refresh(context) }
            )

            if (uiState.isLoading) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface.copy(0.3f)), Alignment.Center) {
                    CircularProgressIndicator(color = DelisaRed)
                }
            }

            if (showPrinterDialog) {
                PantallaSeleccionImpresora(
                    pairedDevices = pairedDevices,
                    onImpresoraSeleccionada = { 
                        onImpresoraSeleccionada(it)
                        showPrinterDialog = false
                        Toast.makeText(context, "Impresora vinculada: ${it.name}", Toast.LENGTH_SHORT).show()
                    },
                    onCancelar = { showPrinterDialog = false }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun DashboardVendedorView(
    uiState: DashboardVendedorUiState,
    velocidadKmh: Float,
    bateriaNivel: Int,
    estaCargando: Boolean = false,
    impresoraSeleccionada: BluetoothDevice? = null,
    onToggleRuta: (Boolean) -> Unit,
    onArqueoClick: () -> Unit,
    onNavigate: (String) -> Unit,
    onGastoRegistrado: (Double, String, String, () -> Unit) -> Unit,
    onMetaFriturasChange: (Int) -> Unit,
    onFechaFiltroChange: (Long, Long) -> Unit,
    onConfigurarImpresora: () -> Unit,
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = {}
) {
    val formatoMoneda = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-MX"))
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var showConfirmDialog by remember { mutableStateOf(false) }
    var showGastoSheet by remember { mutableStateOf(false) }
    var showMetaDialog by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }

    com.gruposanangel.delivery.ui.components.DelisaDateRangePickerSheet(
        show = showDatePicker,
        onDismissRequest = { showDatePicker = false },
        initialStartDateMillis = uiState.fechaInicio,
        initialEndDateMillis = uiState.fechaFin,
        titulo = "FILTRAR POR FECHA",
        onDateRangeSelected = onFechaFiltroChange
    )

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(16.dp))

            // 🎛️ CENTRO DE CONTROL LOGÍSTICO (Jornada, Ruta, Velocidad y Batería)
            CentroControlJornadaCard(
                enRuta = uiState.enRuta,
                tiempoTranscurrido = uiState.tiempoTranscurrido,
                horaInicioRuta = uiState.horaInicioRuta,
                rutaNombre = uiState.rutaNombre,
                velocidadKmh = velocidadKmh,
                bateriaNivel = bateriaNivel,
                estaCargando = estaCargando,
                onActionClick = { showConfirmDialog = true }
            )

            Spacer(Modifier.height(8.dp))

        // 🔹 SECCIÓN DE GESTIÓN Y MÉTRICAS (Centrado en "ESTA SEMANA" y "META BLOQUE")
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = 1)
        val configuration = androidx.compose.ui.platform.LocalConfiguration.current
        
        // 🎯 CENTRADO PERFECTO: 2 tarjetas (160dp c/u) + 12dp de espacio = 332dp
        // El padding lateral exacto centra las tarjetas de forma simétrica en cualquier pantalla desde el arranque.
        val screenWidth = configuration.screenWidthDp.dp
        val horizontalPadding = ((screenWidth - 332.dp) / 2).coerceAtLeast(16.dp)

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "GESTIÓN Y MÉTRICAS DELISA", 
                modifier = Modifier.padding(top = 24.dp, bottom = 12.dp), 
                style = MaterialTheme.typography.labelMedium, 
                fontWeight = FontWeight.Black, 
                color = MaterialTheme.colorScheme.onSurfaceVariant, 
                letterSpacing = 1.5.sp,
                textAlign = TextAlign.Center
            )

            LazyRow(
                state = listState,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = horizontalPadding),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                flingBehavior = androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior(lazyListState = listState)
            ) {
                item {
                    val comisionDia = uiState.ventaDia * (uiState.comisionPctConfig / 100.0)
                    val sueldoTotalHoy = uiState.sueldoBaseConfig + comisionDia
                    
                    BloqueBolso(
                        titulo = "MI BOLSO",
                        montoTotalHoy = sueldoTotalHoy,
                        comisionHoy = comisionDia,
                        formato = formatoMoneda,
                        modifier = Modifier.width(160.dp)
                    ) {
                        onNavigate("MI_RENDIMIENTO")
                    }
                }
                item {
                    VentaSecundariaCard(
                        titulo = "ESTA SEMANA",
                        monto = uiState.ventaSemana,
                        meta = uiState.metaSemanaInteligente ?: (uiState.metaDia * 6),
                        color = MaterialTheme.colorScheme.onSurface,
                        icon = Icons.Default.CalendarMonth,
                        formato = formatoMoneda,
                        modifier = Modifier.width(160.dp).height(125.dp)
                    ) {
                        onNavigate("REPORTE_SEMANAL")
                    }
                }
                item {
                    VentaSecundariaCard(
                        titulo = "META BLOQUE",
                        monto = uiState.ventaBloque,
                        meta = uiState.metaDia * 24,
                        color = DelisaRed,
                        icon = Icons.Default.Flag,
                        formato = formatoMoneda,
                        modifier = Modifier.width(160.dp).height(125.dp)
                    ) {
                    }
                }
                item {
                    AccionCardVendedor(
                        titulo = "ARQUEO",
                        labelSuperior = "Valor de mercancía",
                        valorPrincipal = formatoMoneda.format(uiState.valorInventario),
                        detalle = "Auditoría de Ruta",
                        icon = Icons.Rounded.Analytics,
                        color = DelisaBlue,
                        modifier = Modifier.width(160.dp)
                    ) {
                        onArqueoClick()
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        VentaPrincipalCard(
            monto = uiState.ventaDia, 
            metaBase = uiState.metaDia, 
            visitas = uiState.totalVisitasDia,
            efectividad = uiState.efectividadDia,
            ticketPromedio = uiState.ticketPromedioDia, 
            formato = formatoMoneda,
            fechaInicio = uiState.fechaInicio,
            fechaFin = uiState.fechaFin,
            numDias = uiState.numDiasFiltro,
            metaInteligente = uiState.metaPeriodoInteligente,
            metaInteligenteCargada = uiState.metaInteligenteCargada,
            onCierreClick = { onNavigate("CIERRE_DIA") },
            onGastoClick = { showGastoSheet = true },
            onCalendarClick = { showDatePicker = true }
        )

        // 🔥 NUEVA SECCIÓN: DESGLOSE POR PERFIL (Visible si hay múltiples o si es Frituras para ver la meta)
        val mostrarBreakdown = (uiState.perfilesVenta.size > 1) || 
                              uiState.perfilesVenta.any { it.nombre.trim().equals("Frituras", ignoreCase = true) }
        
        if (mostrarBreakdown && uiState.ventasPorPerfil.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            BreakdownPerfiles(
                breakdown = uiState.ventasPorPerfil,
                formato = formatoMoneda,
                metaFrituras = uiState.metaPiezasFrituras,
                onMetaClick = { showMetaDialog = true }
            )
        }

        Spacer(Modifier.height(16.dp))
        WeeklyMiniChart(
            ventasPorDia = uiState.ventasPorDiaSemana,
            metaDia = uiState.metaDia,
            metaSemana = uiState.metaSemanaInteligente ?: uiState.metaSemanalRuta,
            metasPorDia = uiState.metasDiaSemanaInteligente,
            formato = formatoMoneda
        )

        Spacer(Modifier.height(36.dp))
        
        Text(
            text = "HARDWARE Y CONECTIVIDAD",
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Black,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = 1.5.sp
        )
        
        HardwarePrinterCard(
            selectedPrinter = impresoraSeleccionada,
            onConfigurar = onConfigurarImpresora
        )
        Spacer(Modifier.height(40.dp))
    }
}

    if (showMetaDialog) {
        var tempMeta by remember { mutableStateOf(uiState.metaPiezasFrituras.toString()) }
        AlertDialog(
            onDismissRequest = { showMetaDialog = false },
            title = { Text("Ajustar Meta Frituras", fontWeight = FontWeight.Black) },
            text = {
                OutlinedTextField(
                    value = tempMeta,
                    onValueChange = { if (it.all { c -> c.isDigit() }) tempMeta = it },
                    label = { Text("Meta en piezas") },
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                    shape = RoundedCornerShape(12.dp)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val m = tempMeta.toIntOrNull() ?: 200
                        onMetaFriturasChange(m)
                        showMetaDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed)
                ) {
                    Text("GUARDAR")
                }
            },
            dismissButton = {
                TextButton(onClick = { showMetaDialog = false }) {
                    Text("CANCELAR")
                }
            }
        )
    }

    if (showConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(28.dp),
            icon = {
                Icon(
                    imageVector = if (uiState.enRuta) Icons.Rounded.Flag else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = DelisaRed,
                    modifier = Modifier.size(32.dp)
                )
            },
            title = {
                Text(
                    text = if (uiState.enRuta) "Finalizar Jornada" else "Iniciar Jornada",
                    fontWeight = FontWeight.Black,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Text(
                    text = if (uiState.enRuta) 
                        "¿Estás seguro que deseas terminar tu ruta de hoy?" 
                        else "¿Confirmas que vas a iniciar tu ruta de distribución ahora?",
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { showConfirmDialog = false },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Text(
                            text = "CANCELAR",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }

                    Button(
                        onClick = { 
                            onToggleRuta(!uiState.enRuta)
                            showConfirmDialog = false 
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = DelisaRed),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = "CONFIRMAR",
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        )
    }

    if (showGastoSheet) {
        ModalGastoSheet(
            gastosHoy = uiState.gastosHoy,
            onDismiss = { showGastoSheet = false },
            onGuardar = { monto, cat, desc ->
                onGastoRegistrado(monto, cat, desc) {
                    showGastoSheet = false
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModalGastoSheet(
    gastosHoy: List<Gasto>,
    onDismiss: () -> Unit,
    onGuardar: (Double, String, String) -> Unit
) {
    val context = LocalContext.current
    var monto by remember { mutableStateOf("") }
    var categoria by remember { mutableStateOf("Gasolina") }
    var descripcion by remember { mutableStateOf("") }
    val categorias = listOf("Gasolina", "Papelería", "Otros")
    var expanded by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 40.dp)
        ) {
            Text(
                text = "REGISTRAR GASTO",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Black,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center
            )
            
            Spacer(Modifier.height(24.dp))

            OutlinedTextField(
                value = monto,
                onValueChange = { if (it.all { c -> c.isDigit() || c == '.' }) monto = it },
                label = { Text("Monto ($)") },
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
                shape = RoundedCornerShape(12.dp),
                prefix = { Text("$ ") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = DelisaRed,
                    focusedLabelColor = DelisaRed,
                    focusedTextColor = MaterialTheme.colorScheme.onSurface,
                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                )
            )

            Spacer(Modifier.height(16.dp))

            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = !expanded }
            ) {
                OutlinedTextField(
                    value = categoria,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Categoría") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                    modifier = Modifier.menuAnchor().fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = DelisaRed,
                        focusedLabelColor = DelisaRed,
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                    )
                )
                ExposedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                ) {
                    categorias.forEach { selectionOption ->
                        DropdownMenuItem(
                            text = { Text(selectionOption, color = MaterialTheme.colorScheme.onSurface) },
                            onClick = {
                                categoria = selectionOption
                                expanded = false
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            val esObligatorio = categoria != "Gasolina"
            OutlinedTextField(
                value = descripcion,
                onValueChange = { descripcion = it },
                label = { Text(if (esObligatorio) "Descripción (Obligatoria)" else "Descripción (Opcional)") },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                isError = esObligatorio && descripcion.trim().isEmpty(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = DelisaRed,
                    focusedLabelColor = DelisaRed,
                    focusedTextColor = MaterialTheme.colorScheme.onSurface,
                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                )
            )

            Spacer(Modifier.height(24.dp))

            Button(
                onClick = {
                    val m = monto.toDoubleOrNull() ?: 0.0
                    val esValido = if (esObligatorio) descripcion.trim().isNotEmpty() else true
                    
                    if (m <= 0) {
                        Toast.makeText(context, "Ingresa un monto válido", Toast.LENGTH_SHORT).show()
                    } else if (!esValido) {
                        Toast.makeText(context, "La descripción es obligatoria para $categoria", Toast.LENGTH_LONG).show()
                    } else {
                        onGuardar(m, categoria, descripcion)
                    }
                },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DelisaRed)
            ) {
                Text("GUARDAR GASTO", fontWeight = FontWeight.ExtraBold, color = Color.White)
            }

            if (gastosHoy.isNotEmpty()) {
                Spacer(Modifier.height(32.dp))
                Text(
                    text = "GASTOS DE HOY",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                
                val formatoMoneda = NumberFormat.getCurrencyInstance(Locale("es", "MX"))
                
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    gastosHoy.forEach { gasto ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(gasto.categoria, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                                if (gasto.descripcion.isNotEmpty()) {
                                    Text(gasto.descripcion, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(formatoMoneda.format(gasto.monto), fontWeight = FontWeight.Black, color = DelisaRed)
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
fun HardwarePrinterCard(selectedPrinter: BluetoothDevice?, onConfigurar: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .shadow(4.dp, RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier.size(44.dp),
                shape = CircleShape,
                color = if (selectedPrinter != null) DelisaGreen.copy(0.1f) else MaterialTheme.colorScheme.surfaceVariant
            ) {
                Icon(
                    imageVector = Icons.Default.Print,
                    contentDescription = null,
                    tint = if (selectedPrinter != null) DelisaGreenDark else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(10.dp)
                )
            }
            
            Spacer(Modifier.width(16.dp))
            
            Column(Modifier.weight(1f)) {
                Text(
                    text = "IMPRESORA TÉRMICA",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = selectedPrinter?.name ?: "No vinculada",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (selectedPrinter != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                )
            }
            
            Button(
                onClick = onConfigurar,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (selectedPrinter != null) MaterialTheme.colorScheme.onSurface else DelisaBlue
                ),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(32.dp)
            ) {
                Text(
                    text = if (selectedPrinter != null) "CAMBIAR" else "VINCULAR",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    color = Color.White
                )
            }
        }
    }
}

@Composable
fun BloqueBolso(
    titulo: String,
    montoTotalHoy: Double,
    comisionHoy: Double,
    formato: NumberFormat,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 1.04f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "bolsoScale"
    )
    val shadowElevation by animateDpAsState(
        targetValue = if (isPressed) 8.dp else 4.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "bolsoShadow"
    )

    Card(
        modifier = modifier
            .height(125.dp)
            .zIndex(if (isPressed) 2f else 0f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(shadowElevation, RoundedCornerShape(24.dp))
            .clip(RoundedCornerShape(24.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = DelisaGreen.copy(0.15f)),
                onClick = onClick
            ),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(12.dp), 
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(), 
                horizontalArrangement = Arrangement.SpaceBetween, 
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = titulo, 
                    color = MaterialTheme.colorScheme.onSurfaceVariant, 
                    fontSize = 10.sp, 
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.5.sp
                )
                Icon(
                    Icons.Rounded.Savings, 
                    null, 
                    tint = DelisaGreen.copy(0.6f), 
                    modifier = Modifier.size(14.dp)
                )
            }
            
            Column {
                Text(
                    text = "GANANCIA HOY:", 
                    color = MaterialTheme.colorScheme.onSurfaceVariant, 
                    fontSize = 8.sp, 
                    fontWeight = FontWeight.Black
                )
                Text(
                    text = formato.format(montoTotalHoy), 
                    color = DelisaGreenDark, 
                    fontSize = 19.sp, 
                    fontWeight = FontWeight.Black
                )
            }
            
            Surface(
                color = DelisaGreen.copy(alpha = 0.08f),
                shape = RoundedCornerShape(6.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "COMISIÓN:", 
                        color = MaterialTheme.colorScheme.onSurfaceVariant, 
                        fontSize = 8.sp, 
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = formato.format(comisionHoy), 
                        color = MaterialTheme.colorScheme.onSurface, 
                        fontSize = 11.sp, 
                        fontWeight = FontWeight.Black
                    )
                }
            }
        }
    }
}

@Composable
fun AccionCardVendedor(
    titulo: String,
    labelSuperior: String,
    valorPrincipal: String,
    detalle: String,
    icon: ImageVector,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 1.04f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "accionScale"
    )
    val shadowElevation by animateDpAsState(
        targetValue = if (isPressed) 8.dp else 2.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "accionShadow"
    )

    Card(
        modifier = modifier
            .height(125.dp)
            .zIndex(if (isPressed) 2f else 0f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(shadowElevation, RoundedCornerShape(20.dp))
            .clip(RoundedCornerShape(20.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = color.copy(alpha = 0.15f)),
                onClick = onClick
            ),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Text(text = titulo, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp, fontWeight = FontWeight.Black)
                Icon(icon, null, tint = color.copy(0.4f), modifier = Modifier.size(16.dp))
            }
            
            Column {
                Text(text = labelSuperior, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Text(text = valorPrincipal, color = color, fontSize = 17.sp, fontWeight = FontWeight.Black)
            }
            
            Text(text = detalle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun VentaPrincipalCard(
    monto: Double, 
    metaBase: Double, 
    visitas: Int, 
    efectividad: Double,
    ticketPromedio: Double, 
    formato: NumberFormat,
    fechaInicio: Long,
    fechaFin: Long,
    numDias: Int,
    onCierreClick: () -> Unit,
    onGastoClick: () -> Unit,
    onCalendarClick: () -> Unit,
    metaInteligente: Double? = null,          // 🎯 Meta Inteligente del día/periodo (null = no proyectada)
    metaInteligenteCargada: Boolean = true
) {
    val titulo = remember(fechaInicio, fechaFin) {
        if (fechaInicio <= 0L) {
            "VENTA TOTAL HOY"
        } else {
            val calInicio = Calendar.getInstance().apply { timeInMillis = fechaInicio }
            val calFin = Calendar.getInstance().apply { timeInMillis = fechaFin }
            val calHoy = Calendar.getInstance()

            val esMismoDia = calInicio.get(Calendar.YEAR) == calFin.get(Calendar.YEAR) &&
                            calInicio.get(Calendar.DAY_OF_YEAR) == calFin.get(Calendar.DAY_OF_YEAR)

            if (esMismoDia) {
                val esHoy = calInicio.get(Calendar.YEAR) == calHoy.get(Calendar.YEAR) &&
                           calInicio.get(Calendar.DAY_OF_YEAR) == calHoy.get(Calendar.DAY_OF_YEAR)
                
                if (esHoy) "VENTA TOTAL HOY"
                else {
                    val sdf = SimpleDateFormat("EEEE d 'de' MMM", Locale.forLanguageTag("es-MX"))
                    "VENTA DEL ${sdf.format(Date(fechaInicio))}".uppercase()
                }
            } else {
                val sdf = SimpleDateFormat("d 'de' MMM", Locale.forLanguageTag("es-MX"))
                "VENTA DEL ${sdf.format(Date(fechaInicio))} AL ${sdf.format(Date(fechaFin))}".uppercase()
            }
        }
    }

    val usaMetaInteligente = metaInteligente != null
    val metaAjustada = when {
        !metaInteligenteCargada -> 0.0
        metaInteligente != null -> metaInteligente
        else -> metaBase * numDias
    }
    val progreso = if (metaAjustada > 0) (monto / metaAjustada).coerceIn(0.0, 1.0).toFloat() else 0f
    val pctMeta = if (metaAjustada > 0) (monto / metaAjustada * 100).toInt() else 0

    // 🌊 Animación ligera y suave de llenado
    val progresoAnimado by animateFloatAsState(
        targetValue = progreso,
        animationSpec = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
        label = "progresoMetaAnim"
    )

    // ✨ Destello sutil que viaja por la barra de meta
    val infiniteTransition = rememberInfiniteTransition(label = "metaLineAnim")
    val shimmerOffset by infiniteTransition.animateFloat(
        initialValue = -0.5f,
        targetValue = 1.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "metaShimmerOffset"
    )
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .shadow(8.dp, RoundedCornerShape(24.dp)), 
        shape = RoundedCornerShape(24.dp), 
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(24.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(), 
                horizontalArrangement = Arrangement.SpaceBetween, 
                verticalAlignment = Alignment.Top
            ) {
                // IZQUIERDA: CALENDARIO Y TÍTULO
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onCalendarClick() }
                        .padding(vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CalendarMonth, 
                        contentDescription = "Cambiar Fecha", 
                        tint = DelisaRed, 
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(titulo, fontSize = 11.sp, fontWeight = FontWeight.Black, color = DelisaRed)
                }
                
                // DERECHA: BOTONES DE ACCIÓN (UNO BAJO EL OTRO)
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        onClick = onCierreClick,
                        color = DelisaRed,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(28.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Lock, null, tint = Color.White, modifier = Modifier.size(12.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("CERRAR RUTA", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Black)
                        }
                    }

                    Surface(
                        onClick = onGastoClick,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(28.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.LocalGasStation, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(12.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("GASTOS", color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp, fontWeight = FontWeight.Black)
                        }
                    }
                }
            }

            AnimatedContent(
                targetState = monto,
                transitionSpec = {
                    if (targetState >= initialState) {
                        (slideInVertically(animationSpec = tween(350, easing = FastOutSlowInEasing)) { height -> height / 2 } + fadeIn(animationSpec = tween(350)))
                            .togetherWith(slideOutVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) { height -> -height / 2 } + fadeOut(animationSpec = tween(250)))
                    } else {
                        (slideInVertically(animationSpec = tween(350, easing = FastOutSlowInEasing)) { height -> -height / 2 } + fadeIn(animationSpec = tween(350)))
                            .togetherWith(slideOutVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) { height -> height / 2 } + fadeOut(animationSpec = tween(250)))
                    }.using(SizeTransform(clip = false))
                },
                label = "odometroVenta"
            ) { targetMonto ->
                Text(
                    text = formato.format(targetMonto),
                    fontSize = 40.sp,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            
            Spacer(Modifier.height(12.dp))

            // Subtítulo con Meta del Día y Porcentaje
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 🎯 Meta Inteligente (o meta de referencia si no hay proyección)
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (usaMetaInteligente || !metaInteligenteCargada) Icons.Default.AutoGraph else Icons.Default.Flag,
                            contentDescription = null,
                            tint = if (usaMetaInteligente) Color(0xFF00897B) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = when {
                                !metaInteligenteCargada -> "CALCULANDO META INTELIGENTE..."
                                usaMetaInteligente && numDias > 1 -> "META INTELIGENTE DEL PERIODO"
                                usaMetaInteligente -> "META INTELIGENTE DEL DÍA"
                                numDias > 1 -> "META DEL PERIODO"
                                else -> "META DEL DÍA"
                            },
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (metaInteligenteCargada) {
                        Text(
                            text = formato.format(metaAjustada),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                // 🏆 Micro-Pop y brillo de victoria al rebasar el 100%
                val metaAlcanzada = pctMeta >= 100
                val scaleMetaAnim by animateFloatAsState(
                    targetValue = if (metaAlcanzada) 1.08f else 1.0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessLow
                    ),
                    label = "scaleMetaVictoria"
                )

                Surface(
                    color = if (metaAlcanzada) DelisaRed.copy(alpha = 0.12f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.graphicsLayer {
                        scaleX = scaleMetaAnim
                        scaleY = scaleMetaAnim
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        if (metaAlcanzada) {
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = null,
                                tint = DelisaRed,
                                modifier = Modifier.size(11.dp)
                            )
                        }
                        Text(
                            text = "$pctMeta%",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            color = if (metaAlcanzada) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            
            // 🚀 Barra de meta del día con animación ligera y brillo dinámico
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(CircleShape)
                    .background(DelisaRed.copy(alpha = 0.12f))
            ) {
                if (progresoAnimado > 0.002f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progresoAnimado)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(
                                if (pctMeta >= 100) {
                                    Brush.horizontalGradient(
                                        listOf(
                                            DelisaRed,
                                            Color(0xFFFF5252),
                                            Color(0xFFFF8A80)
                                        )
                                    )
                                } else {
                                    Brush.horizontalGradient(
                                        listOf(
                                            DelisaRed,
                                            Color(0xFFFF5252)
                                        )
                                    )
                                }
                            )
                            .drawWithContent {
                                drawContent()
                                val width = size.width
                                val x = shimmerOffset * width
                                val brush = Brush.horizontalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        if (pctMeta >= 100) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.35f),
                                        Color.Transparent
                                    ),
                                    startX = x - width * 0.25f,
                                    endX = x + width * 0.25f
                                )
                                drawRect(brush = brush)
                            }
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(), 
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 1. VISITAS (1/3 exacto del ancho)
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "VISITAS", 
                        fontSize = 10.sp, 
                        fontWeight = FontWeight.Black, 
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = visitas.toString(), 
                        fontSize = 18.sp, 
                        fontWeight = FontWeight.Black, 
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                // 2. EFECTIVIDAD CON BADGE INTELIGENTE (Centro exacto de la tarjeta)
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "EFECTIVIDAD", 
                        fontSize = 10.sp, 
                        fontWeight = FontWeight.Black, 
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    val (badgeBg, badgeTextColor) = when {
                        visitas == 0 -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f) to MaterialTheme.colorScheme.onSurfaceVariant
                        efectividad >= 80.0 -> Color(0xFFE8F5E9) to Color(0xFF2E7D32)
                        else -> DelisaRed.copy(alpha = 0.12f) to DelisaRed
                    }
                    Surface(
                        color = badgeBg,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = "${efectividad.toInt()}%",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Black,
                            color = badgeTextColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }

                // 3. TICKET PROMEDIO (1/3 exacto del ancho)
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "TICKET PROM.", 
                        fontSize = 10.sp, 
                        fontWeight = FontWeight.Black, 
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = formato.format(ticketPromedio), 
                        fontSize = 18.sp, 
                        fontWeight = FontWeight.Black, 
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
fun VentaSecundariaCard(
    titulo: String, 
    monto: Double, 
    meta: Double, 
    color: Color, 
    icon: androidx.compose.ui.graphics.vector.ImageVector, 
    formato: NumberFormat, 
    modifier: Modifier,
    onClick: () -> Unit = {}
) {
    val progreso = (monto / meta).coerceIn(0.0, 1.0).toFloat()
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 1.04f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "ventaSecScale"
    )
    val shadowElevation by animateDpAsState(
        targetValue = if (isPressed) 8.dp else 2.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "ventaSecShadow"
    )

    Card(
        modifier = modifier
            .height(125.dp)
            .zIndex(if (isPressed) 2f else 0f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(shadowElevation, RoundedCornerShape(20.dp))
            .clip(RoundedCornerShape(20.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = color.copy(alpha = 0.2f)),
                onClick = onClick
            ),
        shape = RoundedCornerShape(20.dp), 
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Text(titulo, fontSize = 9.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(icon, null, tint = color.copy(0.4f), modifier = Modifier.size(16.dp))
            }
            
            Text(formato.format(monto), fontSize = 17.sp, fontWeight = FontWeight.Black, color = color)
            
            Column {
                LinearProgressIndicator(
                    progress = { progreso }, 
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape), 
                    color = color, 
                    trackColor = color.copy(0.1f)
                )
                Spacer(Modifier.height(2.dp))
                Text("${(progreso * 100).toInt()}% de meta", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = color.copy(0.6f))
            }
        }
    }
}

@Composable
fun CentroControlJornadaCard(
    enRuta: Boolean,
    tiempoTranscurrido: String,
    horaInicioRuta: Long?,
    rutaNombre: String,
    velocidadKmh: Float,
    bateriaNivel: Int,
    estaCargando: Boolean,
    onActionClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val horaInicioFormatted = remember(horaInicioRuta) {
        horaInicioRuta?.let {
            SimpleDateFormat("hh:mm a", Locale.forLanguageTag("es-MX")).format(Date(it))
        }
    }

    if (enRuta) {
        // ✨ Luz viva que viaja por el borde estilo Gemini / IA moderna
        val infiniteTransition = rememberInfiniteTransition(label = "geminiBorderTransition")
        val angle by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3500, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "geminiAngle"
        )

        val geminiBeamColors = remember {
            listOf(
                Color.Transparent,
                DelisaRed.copy(alpha = 0.25f),
                Color(0xFFFF3B30),
                Color(0xFFFF7043), // Núcleo brillante
                Color(0xFFFF3B30),
                DelisaRed.copy(alpha = 0.25f),
                Color.Transparent,
                Color.Transparent,
                Color.Transparent,
                Color.Transparent,
                Color.Transparent
            )
        }

        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .shadow(8.dp, RoundedCornerShape(24.dp))
                .clip(RoundedCornerShape(24.dp))
        ) {
            // Capa giratoria que proyecta el haz de luz en el borde
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        rotationZ = angle
                        scaleX = 2.5f
                        scaleY = 2.5f
                    }
                    .background(Brush.sweepGradient(geminiBeamColors))
            )

            // Tarjeta interior limpia y elevada (2dp de margen para revelar únicamente el borde de luz)
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(2.dp),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                ContenidoCentroControl(
                    enRuta = true,
                    tiempoTranscurrido = tiempoTranscurrido,
                    horaInicioFormatted = horaInicioFormatted,
                    rutaNombre = rutaNombre,
                    velocidadKmh = velocidadKmh,
                    bateriaNivel = bateriaNivel,
                    estaCargando = estaCargando,
                    onActionClick = onActionClick
                )
            }
        }
    } else {
        // Estado inactivo: Tarjeta elevada, limpia y nítida
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .shadow(8.dp, RoundedCornerShape(24.dp))
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                    shape = RoundedCornerShape(24.dp)
                ),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            ContenidoCentroControl(
                enRuta = false,
                tiempoTranscurrido = tiempoTranscurrido,
                horaInicioFormatted = horaInicioFormatted,
                rutaNombre = rutaNombre,
                velocidadKmh = velocidadKmh,
                bateriaNivel = bateriaNivel,
                estaCargando = estaCargando,
                onActionClick = onActionClick
            )
        }
    }
}

@Composable
private fun ContenidoCentroControl(
    enRuta: Boolean,
    tiempoTranscurrido: String,
    horaInicioFormatted: String?,
    rutaNombre: String,
    velocidadKmh: Float,
    bateriaNivel: Int,
    estaCargando: Boolean,
    onActionClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        // 🔹 FILA SUPERIOR: ESTADO EN VIVO (IZQ) | VELOCIDAD Y BATERÍA (DER)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Indicador de estado con onda radar en vivo
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (enRuta) {
                    val radarTransition = rememberInfiniteTransition(label = "radarPulse")
                    val radarScale by radarTransition.animateFloat(
                        initialValue = 1f,
                        targetValue = 2.4f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(1800, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Restart
                        ),
                        label = "radarScale"
                    )
                    val radarAlpha by radarTransition.animateFloat(
                        initialValue = 0.65f,
                        targetValue = 0.0f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(1800, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Restart
                        ),
                        label = "radarAlpha"
                    )

                    Box(
                        modifier = Modifier.size(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        // Onda expansiva de radar
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .graphicsLayer {
                                    scaleX = radarScale
                                    scaleY = radarScale
                                    alpha = radarAlpha
                                }
                                .clip(CircleShape)
                                .background(DelisaRed)
                        )
                        // Punto central sólido
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(DelisaRed)
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier.size(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (enRuta) "EN RUTA ACTIVA" else "JORNADA NO INICIADA",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (enRuta) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant.copy(0.6f),
                    letterSpacing = 0.8.sp
                )
            }

            // Telemetría integrada: Velocímetro Circular y Batería Horizontal Clásica
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                VelocimetroCircular(
                    velocidadKmh = velocidadKmh
                )

                BateriaHorizontal(
                    bateriaNivel = bateriaNivel,
                    isCharging = estaCargando
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // 🔹 FILA PRINCIPAL: CRONÓMETRO Y DETALLES (IZQ) | BOTÓN DE ACCIÓN (DER)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                // Cronómetro digital grande
                Text(
                    text = tiempoTranscurrido,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = if (enRuta) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(0.5f),
                    letterSpacing = (-0.5).sp
                )

                Spacer(Modifier.height(2.dp))

                // Subtexto informativo (Hora inicio y Ruta)
                val infoRuta = if (enRuta) {
                    if (horaInicioFormatted != null) "Inició $horaInicioFormatted • $rutaNombre"
                    else "En curso • $rutaNombre"
                } else {
                    "Lista para iniciar • $rutaNombre"
                }
                Text(
                    text = infoRuta,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Botón de acción directo
            if (!enRuta) {
                // Micro-animación limpia: movimiento suave del camioncito y latido muy sutil (sin manchas ni capas raras)
                val btnTransition = rememberInfiniteTransition(label = "iniciarBtnAnim")

                // Micro-latido muy ligero (apenas 2%)
                val microScale by btnTransition.animateFloat(
                    initialValue = 1f,
                    targetValue = 1.025f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(900, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "microScale"
                )

                // Camioncito que avanza hacia adelante invitando a arrancar
                val truckNudge by btnTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = 3f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(900, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "truckNudge"
                )

                Button(
                    onClick = onActionClick,
                    modifier = Modifier.graphicsLayer {
                        scaleX = microScale
                        scaleY = microScale
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DelisaRed,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 2.dp, pressedElevation = 0.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.LocalShipping,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier
                            .size(18.dp)
                            .offset(x = truckNudge.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "INICIAR",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.White,
                        letterSpacing = 0.5.sp
                    )
                }
            } else {
                FilledTonalButton(
                    onClick = onActionClick,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = DelisaRed.copy(alpha = 0.12f),
                        contentColor = DelisaRed
                    ),
                    border = BorderStroke(1.dp, DelisaRed.copy(alpha = 0.35f)),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = null,
                        tint = DelisaRed,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "FINALIZAR",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Black,
                        color = DelisaRed,
                        letterSpacing = 0.5.sp
                    )
                }
            }
        }
    }
}

@Composable
fun VelocimetroCircular(
    velocidadKmh: Float,
    maxVelocidad: Float = 90f,
    modifier: Modifier = Modifier
) {
    val progress = (velocidadKmh / maxVelocidad).coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = progress,
        animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing),
        label = "animVelocidad"
    )

    val isDark = LocalIsDarkTheme.current
    // Gris bien definido y visible para el arco base
    val trackColor = if (isDark) Color(0xFF5A5A5E) else Color(0xFFB0B0B8)
    val density = LocalDensity.current
    val strokeWidth = with(density) { 3.5.dp.toPx() }
    val isZero = velocidadKmh <= 0.5f

    // Arco de velocímetro clásico (abierto abajo, de 8 en punto a 4 en punto)
    val startAngle = 145f
    val totalSweepAngle = 250f

    Box(
        modifier = modifier.size(46.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(4.dp)) {
            val canvasRadius = (size.minDimension - strokeWidth) / 2f
            val arcTopLeft = Offset(center.x - canvasRadius, center.y - canvasRadius)
            val arcSize = Size(canvasRadius * 2f, canvasRadius * 2f)

            // Arco base gris del velocímetro (abierto abajo, con puntas redondeadas)
            drawArc(
                color = trackColor,
                startAngle = startAngle,
                sweepAngle = totalSweepAngle,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
            )

            // Arco activo según velocidad (se enciende en rojo Delisa de izquierda a derecha)
            if (animatedProgress > 0.01f) {
                drawArc(
                    color = DelisaRed,
                    startAngle = startAngle,
                    sweepAngle = totalSweepAngle * animatedProgress,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
            }
        }

        // Lectura central de velocidad (legible y contrastada incluso en 0)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.offset(y = (-1).dp)
        ) {
            Text(
                text = velocidadKmh.roundToInt().toString(),
                fontSize = 12.sp,
                fontWeight = FontWeight.Black,
                color = if (!isZero) MaterialTheme.colorScheme.onSurface else (if (isDark) Color(0xFFD1D1D6) else Color(0xFF48484A)),
                lineHeight = 12.sp
            )
            Text(
                text = "km/h",
                fontSize = 7.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (!isZero) DelisaRed else (if (isDark) Color(0xFF8E8E93) else Color(0xFF636366)),
                lineHeight = 8.sp
            )
        }
    }
}

@Composable
fun BateriaHorizontal(
    bateriaNivel: Int,
    isCharging: Boolean,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "chargingPulse")
    val chargingAlpha by infiniteTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "chargingAlpha"
    )

    // 🎨 Colores desaturados y armónicos:
    // Azul moderno al cargar, verde esmeralda suave (>50%), ámbar cálido (20-49%), rojo suave (<20%)
    val accentColor = when {
        isCharging -> Color(0xFF2979FF)        // Azul eléctrico moderno tipo Tesla/Apple
        bateriaNivel < 20 -> Color(0xFFE53935)   // Rojo alerta suave
        bateriaNivel < 50 -> Color(0xFFF59E0B)   // Ámbar templado
        else -> Color(0xFF2E9456)                // Verde esmeralda suave, elegante y desaturado
    }

    val fillProgress = (bateriaNivel / 100f).coerceIn(0f, 1f)
    val animatedFill by animateFloatAsState(
        targetValue = fillProgress,
        animationSpec = tween(500, easing = FastOutSlowInEasing),
        label = "batteryFill"
    )

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Cuerpo de la batería horizontal
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(width = 22.dp, height = 12.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .border(
                            width = 1.3.dp,
                            color = accentColor.copy(alpha = if (isCharging) chargingAlpha else 0.85f),
                            shape = RoundedCornerShape(3.dp)
                        )
                        .padding(1.5.dp)
                ) {
                    // Nivel de llenado proporcional horizontal
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(animatedFill)
                            .clip(RoundedCornerShape(1.dp))
                            .background(
                                accentColor.copy(alpha = if (isCharging) chargingAlpha else 0.85f)
                            )
                    )
                }

                // Borne / terminal positivo
                Box(
                    modifier = Modifier
                        .size(width = 2.dp, height = 5.dp)
                        .background(
                            accentColor.copy(alpha = if (isCharging) chargingAlpha else 0.5f),
                            RoundedCornerShape(topEnd = 1.dp, bottomEnd = 1.dp)
                        )
                )
            }

            // Rayo de carga y porcentaje
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isCharging) {
                    Icon(
                        imageVector = Icons.Default.Bolt,
                        contentDescription = null,
                        tint = accentColor.copy(alpha = chargingAlpha),
                        modifier = Modifier.size(13.dp)
                    )
                }
                Text(
                    text = "$bateriaNivel%",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    color = accentColor
                )
            }
        }
    }
}

@Composable
fun WeeklyMiniChart(
    ventasPorDia: List<Double>,
    metaDia: Double,
    metaSemana: Double = metaDia * 6.0,
    formato: NumberFormat,
    metasPorDia: List<Double>? = null // 🎯 Meta Inteligente Lun..Sáb (null = usar metaDia fija)
) {
    var diaSeleccionado by remember { mutableStateOf<Int?>(null) }
    val esMetaInteligente = metasPorDia != null
    fun metaDe(i: Int): Double = metasPorDia?.getOrNull(i) ?: metaDia

    // 🌊 Animación de crecimiento en cascada Lunes -> Sábado
    // Se activa en el momento exacto en que la tarjeta entra a la pantalla visible al hacer scroll
    var startBarAnim by remember(ventasPorDia) { mutableStateOf(false) }
    val density = LocalDensity.current
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }
    val triggerOffsetPx = with(density) { 50.dp.toPx() }
    
    // Identificar el día actual (0 = Lun, 1 = Mar, ..., 5 = Sáb, otro = fuera de semana operativa)
    val diaActualIndex = remember {
        val cal = Calendar.getInstance()
        when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> 0
            Calendar.TUESDAY -> 1
            Calendar.WEDNESDAY -> 2
            Calendar.THURSDAY -> 3
            Calendar.FRIDAY -> 4
            Calendar.SATURDAY -> 5
            else -> 6
        }
    }

    val totalSemana = remember(ventasPorDia) { ventasPorDia.sum() }
    val pctSemana = if (metaSemana > 0) (totalSemana / metaSemana).toFloat() else 0f

    // Escala dinámica proporcional: si un día supera la meta, la escala crece para mostrar el exceso correctamente
    val maxEscala = remember(ventasPorDia, metaDia, metasPorDia) {
        val maxVenta = ventasPorDia.maxOfOrNull { it } ?: 0.0
        val maxMeta = metasPorDia?.maxOrNull() ?: metaDia
        maxOf(maxVenta, maxMeta) * 1.15
    }

    val diasAbrev = listOf("LUN", "MAR", "MIÉ", "JUE", "VIE", "SÁB")
    val diasCompletos = listOf("LUNES", "MARTES", "MIÉRCOLES", "JUEVES", "VIERNES", "SÁBADO")

    // Gris suave para la meta (mucho menos pesado, sutil y elegante)
    val colorGrisMeta = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.09f)
    val colorGrisMetaSelected = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    val colorGrisMetaFuturo = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .shadow(3.dp, RoundedCornerShape(24.dp)),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    ) {
        Column(Modifier.padding(20.dp)) {
            // --- HEADER SUPERIOR ---
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Insights,
                            contentDescription = null,
                            tint = DelisaRed,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "DESEMPEÑO SEMANAL",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            letterSpacing = 1.3.sp
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = if (diaSeleccionado != null) "DETALLE ${diasCompletos[diaSeleccionado!!]}" else "TOTAL ACUMULADO",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                // Badge en esquina superior derecha: Meta de Referencia en Rojo con letras Blancas
                Surface(
                    color = DelisaRed,
                    shape = RoundedCornerShape(10.dp),
                    shadowElevation = 1.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (esMetaInteligente) Icons.Default.AutoGraph else Icons.Default.Flag,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(12.dp)
                        )
                        val idxBadge = diaSeleccionado ?: diaActualIndex
                        val textoBadge = when {
                            idxBadge > 5 -> "Meta semana: ${formato.format(metaSemana)}"
                            diaSeleccionado != null -> "Meta ${diasAbrev[idxBadge].lowercase().replaceFirstChar { it.uppercase() }}: ${formato.format(metaDe(idxBadge))}"
                            esMetaInteligente -> "Meta hoy: ${formato.format(metaDe(idxBadge))}"
                            else -> "Meta día: ${formato.format(metaDia)}"
                        }
                        Text(
                            text = textoBadge,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Fila de Monto en Rojo (Venta) vs Meta en Gris y Botón "Ver semana" estable
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Solo las cifras se animan al cambiar de día, sin recrear "Ver semana"
                AnimatedContent(
                    targetState = diaSeleccionado,
                    modifier = Modifier.weight(1f, fill = false),
                    transitionSpec = {
                        (fadeIn(animationSpec = tween(200)) + slideInVertically(animationSpec = tween(200)) { it / 3 })
                            .togetherWith(fadeOut(animationSpec = tween(150)) + slideOutVertically(animationSpec = tween(150)) { -it / 3 })
                    },
                    label = "HeaderTransition"
                ) { selIndex ->
                    val montoMostrar = if (selIndex != null) ventasPorDia[selIndex] else totalSemana
                    val metaComparar = if (selIndex != null) metaDe(selIndex) else metaSemana
                    val pctMostrar = if (metaComparar > 0) (montoMostrar / metaComparar * 100).toInt() else 0
                    val diferencia = montoMostrar - metaComparar
                    val textoDiferencia = if (diferencia >= 0) "+${formato.format(diferencia)}" else "-${formato.format(kotlin.math.abs(diferencia))}"

                    val fontSizeMonto = when {
                        montoMostrar >= 100_000.0 -> 17.sp
                        montoMostrar >= 10_000.0 -> 19.sp
                        else -> 20.sp
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Venta en Rojo
                        Text(
                            text = formato.format(montoMostrar),
                            fontSize = fontSizeMonto,
                            fontWeight = FontWeight.Black,
                            color = DelisaRed,
                            maxLines = 1
                        )
                        // Lo que sobra (+) o lo que falta (-) respecto a la meta
                        Text(
                            text = "/ $textoDiferencia",
                            fontSize = if (kotlin.math.abs(diferencia) >= 100_000.0) 11.sp else 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (diferencia >= 0) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                            maxLines = 1
                        )
                        // Porcentaje alcanzado
                        Surface(
                            color = if (pctMostrar >= 100) DelisaRed.copy(alpha = 0.12f) else colorGrisMeta,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "$pctMostrar%",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (pctMostrar >= 100) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                // Botón "Ver semana" FUERA de AnimatedContent: se mantiene estable sin redibujarse al alternar barras
                AnimatedVisibility(
                    visible = diaSeleccionado != null,
                    enter = fadeIn(animationSpec = tween(150)),
                    exit = fadeOut(animationSpec = tween(150))
                ) {
                    Text(
                        text = "Ver semana",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = DelisaRed,
                        modifier = Modifier
                            .clickable { diaSeleccionado = null }
                            .padding(start = 8.dp)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Barra de progreso semanal: Fondo Gris Suave (Meta) + Relleno Rojo (Venta)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(colorGrisMeta) // 👈 Meta semanal en Gris suave
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(pctSemana.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(3.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(DelisaRed.copy(alpha = 0.85f), DelisaRed)
                            )
                        ) // 👈 Venta semanal en Rojo
                )
            }

            // 🎯 Leyenda de la meta semanal usada
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (esMetaInteligente) "Meta inteligente semanal: ${formato.format(metaSemana)}" else "Meta semanal: ${formato.format(metaSemana)}",
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = if (esMetaInteligente) Color(0xFF00897B) else MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(10.dp))

            // --- ÁREA DE BARRAS LIMPIAS (ESCALA DINÁMICA DE META Y VENTA CON ANIMACIÓN) ---

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .onGloballyPositioned { coordinates ->
                        if (!startBarAnim) {
                            val bounds = coordinates.boundsInWindow()
                            // Se activa cuando la fila de barras ya está dentro de la pantalla visible al hacer scroll
                            if (bounds.top < (screenHeightPx - triggerOffsetPx) && bounds.bottom > 0) {
                                startBarAnim = true
                            }
                        }
                    },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                ventasPorDia.forEachIndexed { i, monto ->
                    val esHoy = (i == diaActualIndex)
                    val esFuturo = (i > diaActualIndex)
                    // 🎯 Meta propia de cada día (Meta Inteligente varía por día)
                    val metaDelDia = metaDe(i)
                    val factorMetaGlobal = if (maxEscala > 0) (metaDelDia / maxEscala).toFloat().coerceIn(0.1f, 1.0f) else 0.8f
                    val factorVenta = if (maxEscala > 0) (monto / maxEscala).toFloat().coerceIn(0.0f, 1.0f) else 0.0f
                    // 🌊 Crecimiento escalonado en cascada Lunes -> Sábado más visible, fluido y rítmico
                    val factorVentaAnimado by animateFloatAsState(
                        targetValue = if (startBarAnim) factorVenta else 0f,
                        animationSpec = tween(
                            durationMillis = 850,
                            delayMillis = i * 110,
                            easing = FastOutSlowInEasing
                        ),
                        label = "factorVentaAnim_$i"
                    )
                    val superoMeta = (!esFuturo && monto > metaDelDia)
                    val isSelected = (diaSeleccionado == i)

                    // Animaciones fluidas estilo banca móvil para el día seleccionado
                    val animAlpha by animateFloatAsState(
                        targetValue = if (diaSeleccionado == null || isSelected) 1f else 0.38f,
                        animationSpec = tween(220),
                        label = "barAlpha_$i"
                    )
                    val animScale by animateFloatAsState(
                        targetValue = if (isSelected) 1.05f else 1f,
                        animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow),
                        label = "barScale_$i"
                    )
                    val animOffsetY by animateFloatAsState(
                        targetValue = if (isSelected) -4f else 0f,
                        animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow),
                        label = "barOffset_$i"
                    )

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .graphicsLayer {
                                alpha = animAlpha
                                scaleX = animScale
                                scaleY = animScale
                                translationY = animOffsetY
                            }
                            .background(
                                if (isSelected) DelisaRed.copy(alpha = 0.08f) else Color.Transparent,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                diaSeleccionado = if (diaSeleccionado == i) null else i
                            }
                            .padding(vertical = 4.dp, horizontal = 1.dp)
                    ) {
                        // 1. Badge superior ("HOY" o "% de logro" animado) con centrado vertical exacto
                        Box(
                            modifier = Modifier.height(18.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (esHoy) {
                                Surface(
                                    color = DelisaRed,
                                    shape = RoundedCornerShape(4.dp),
                                    shadowElevation = 2.dp
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                    ) {
                                        Text(
                                            text = "HOY",
                                            fontSize = 8.sp,
                                            fontWeight = FontWeight.Black,
                                            textAlign = TextAlign.Center,
                                            lineHeight = 9.sp,
                                            style = androidx.compose.ui.text.TextStyle(
                                                platformStyle = androidx.compose.ui.text.PlatformTextStyle(
                                                    includeFontPadding = false
                                                )
                                            ),
                                            color = Color.White
                                        )
                                    }
                                }
                            } else if (isSelected) {
                                val pctBarra = if (metaDelDia > 0) (monto / metaDelDia * 100).toInt() else 0
                                Surface(
                                    color = if (superoMeta) DelisaRed else colorGrisMeta,
                                    shape = RoundedCornerShape(4.dp),
                                    shadowElevation = if (superoMeta) 1.dp else 0.dp
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                    ) {
                                        Text(
                                            text = "$pctBarra%",
                                            fontSize = 8.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            textAlign = TextAlign.Center,
                                            lineHeight = 9.sp,
                                            style = androidx.compose.ui.text.TextStyle(
                                                platformStyle = androidx.compose.ui.text.PlatformTextStyle(
                                                    includeFontPadding = false
                                                )
                                            ),
                                            color = if (superoMeta) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(5.dp))

                        // 2. Contenedor de Altura Dinámica: Barra Gris (Meta) y Barra Roja (Venta)
                        Box(
                            modifier = Modifier
                                .width(28.dp)
                                .height(95.dp),
                            contentAlignment = Alignment.BottomCenter
                        ) {
                            // A) Barra Gris Suave (Representa la Meta del Día)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .fillMaxHeight(factorMetaGlobal)
                                    .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                    .background(
                                        if (esFuturo) colorGrisMetaFuturo
                                        else if (isSelected) colorGrisMetaSelected
                                        else colorGrisMeta
                                    )
                            )

                            // B) Barra Roja (Representa la Venta lograda)
                            // Si supera la meta, crece por encima de la barra gris sin recortarse
                            if (!esFuturo && monto > 0 && factorVentaAnimado > 0f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .fillMaxHeight(factorVentaAnimado)
                                        .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                        .background(
                                            if (esHoy) Brush.verticalGradient(
                                                listOf(Color(0xFFFF5252), DelisaRed)
                                            )
                                            else Brush.verticalGradient(
                                                listOf(DelisaRed.copy(alpha = 0.9f), DelisaRedDark)
                                            )
                                        )
                                ) {
                                    // Si superó la meta, marcamos una línea blanca en el nivel exacto donde estaba la meta
                                    if (superoMeta) {
                                        val ratioMetaEnVenta = (factorMetaGlobal / factorVentaAnimado).coerceIn(0f, 1f)
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .fillMaxHeight(ratioMetaEnVenta)
                                                .align(Alignment.BottomCenter)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(1.5.dp)
                                                    .align(Alignment.TopCenter)
                                                    .background(Color.White.copy(alpha = 0.85f))
                                            )
                                        }
                                    }
                                }
                            }

                            // C) Borde de Iluminación Suave solo para el día de HOY
                            if (esHoy) {
                                val hMaxBorde = maxOf(factorMetaGlobal, factorVentaAnimado)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .fillMaxHeight(hMaxBorde)
                                        .border(
                                            1.5.dp,
                                            Brush.verticalGradient(listOf(Color(0xFFFF5252), DelisaRed)),
                                            RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)
                                        )
                                )
                            }
                        }

                        Spacer(Modifier.height(8.dp))

                        // 3. Día de la semana (LUN, MAR, etc.)
                        Text(
                            text = diasAbrev[i],
                            fontSize = 10.sp,
                            fontWeight = if (esHoy || isSelected) FontWeight.Black else FontWeight.Bold,
                            color = when {
                                isSelected || esHoy -> DelisaRed
                                esFuturo -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                else -> MaterialTheme.colorScheme.onSurface
                            }
                        )

                        Spacer(Modifier.height(2.dp))

                        // 4. Monto de venta debajo de la barra (optimizado para ventas pequeñas y grandes)
                        val textoMonto = remember(monto, esFuturo) {
                            when {
                                esFuturo -> "-"
                                monto <= 0.0 -> "$0"
                                monto >= 1_000_000.0 -> String.format(Locale.US, "$%.1fM", monto / 1_000_000.0).replace(".0M", "M")
                                monto >= 100_000.0 -> "$${(monto / 1000.0).toInt()}k"
                                monto >= 10_000.0 -> "$${(monto / 1000.0).toInt()}k"
                                monto >= 1000.0 -> String.format(Locale.US, "$%.1fk", monto / 1000.0).replace(".0k", "k")
                                else -> "$${monto.toInt()}"
                            }
                        }

                        Text(
                            text = textoMonto,
                            fontSize = 9.sp,
                            fontWeight = if (esHoy || isSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                            color = when {
                                isSelected || esHoy -> DelisaRed
                                esFuturo -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                                monto > 0 -> MaterialTheme.colorScheme.onSurfaceVariant
                                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                            }
                        )

                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, showSystemUi = true, name = "Vendedor Dashboard - Ruta Activa")
@Composable
fun DashboardVendedorActivePreview() {
    val sampleVentas = listOf(4500.0, 3200.0, 5100.0, 4800.0, 2900.0, 1500.0)
    val state = DashboardVendedorUiState(
        enRuta = true, 
        tiempoTranscurrido = "04:15:22", 
        ventaDia = 3450.0, 
        metaDia = 5000.0, 
        clientesDia = 12, 
        ticketPromedioDia = 287.5, 
        ventaSemana = 15000.0, 
        ventaBloque = 60000.0,
        ventasPorDiaSemana = sampleVentas
    )
    DeliveryTheme { DashboardVendedorView(state, 45f, 75, false, null, {}, {}, {}, {_,_,_,_ -> }, {}, {_,_ -> }, {}) }
}
