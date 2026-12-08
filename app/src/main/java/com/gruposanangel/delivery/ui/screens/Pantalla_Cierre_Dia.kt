package com.gruposanangel.delivery.ui.screens

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.os.Environment
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.navigation.NavController
import com.gruposanangel.delivery.R
import com.gruposanangel.delivery.data.AppDatabase
import com.gruposanangel.delivery.VentaRepository
import com.gruposanangel.delivery.data.FirebaseDataSource
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.data.RepositoryInventario
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import java.io.FileOutputStream
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import android.graphics.Bitmap
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.gruposanangel.delivery.Itinerario
import com.gruposanangel.delivery.data.RepositoryRuta
import com.gruposanangel.delivery.data.VentaEntity
import com.gruposanangel.delivery.ui.theme.*
import androidx.compose.foundation.isSystemInDarkTheme
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlin.math.max

enum class NivelComportamientoPdf {
    ARRIBA,      // Compró > +15% sobre su promedio habitual
    NORMAL,      // Dentro de ±15% de su promedio habitual
    BAJO,        // Compró < -15% debajo de su promedio habitual
    RIESGO,      // Era comprador y hoy $0 / faltó, o acumula 2+ ceros seguidos
    RECUPERADO,  // Venía en $0 y hoy volvió a comprar
    NUEVO        // Sin compras previas en el historial reciente
}

data class VisitaHistorialSlotPdf(
    val monto: Double = 0.0,
    val huboRegistroVisita: Boolean = false, // true si hubo compra o si registraron visita "sin venta" ($0)
    val fueOtroDia: Boolean = false          // true si lo atendieron en un día distinto al que le tocaba
)

data class ComportamientoClientePdf(
    val ultimasVisitas: List<VisitaHistorialSlotPdf> = emptyList(), // Hasta 6 visitas anteriores (Ant -> Rec)
    val promedioConCompra: Double = 0.0,
    val visitasConCompraAnt: Int = 0,
    val cerosConsecutivosRecientes: Int = 0,
    val variacionPct: Int? = null,
    val esCalendarioProgramado: Boolean = true,
    val atendidoOtroDiaCercano: Boolean = false, // true si faltó el día que tocaba pero compró días antes o después
    val montoHoyAcumulado: Double? = null, // Solo si el cliente tuvo 2+ tickets con venta hoy
    val nivel: NivelComportamientoPdf = NivelComportamientoPdf.NUEVO,
    val etiqueta: String = ""
)

data class VentaReporteItem(
    val cliente: String,
    val piezas: Int,
    val monto: Double,
    val hora: Int,
    val minutos: Int = 0,
    val estado: String = "VENTA",
    val clienteId: String = "",
    val fueraDeItinerario: Boolean = false,
    val esDeOtraRuta: Boolean = false,
    val clienteRutaNombre: String? = null,
    val clienteItinerarios: List<String> = emptyList(),
    val comportamiento: ComportamientoClientePdf? = null
)

data class ClienteFaltantePdf(
    val clienteId: String,
    val ordenVisita: Int,
    val nombreNegocio: String,
    val nombreDueno: String,
    val comportamiento: ComportamientoClientePdf? = null
)

data class ContextoItinerarioDiaPdf(
    val itinerarioNombre: String = "",
    val programadosCount: Int = 0,
    val visitadosDelDiaCount: Int = 0,
    val visitadosConVentaCount: Int = 0,
    val visitadosSinVentaCount: Int = 0,
    val clientesFaltantes: List<ClienteFaltantePdf> = emptyList(),
    val ventaItinerarioDinero: Double = 0.0,
    val ventaFueraItinerarioDinero: Double = 0.0,
    val fueraClientesUnicosCount: Int = 0,
    val fueraOtraRutaCount: Int = 0,
    val fueraOtroDiaCount: Int = 0,
    val potencialPerdidoFaltantes: Double = 0.0,
    val clientesArribaCount: Int = 0,
    val clientesNormalCount: Int = 0,
    val clientesBajoCount: Int = 0,
    val clientesRiesgoCount: Int = 0,
    val clientesRecuperadosCount: Int = 0,
    val metaDia: Double = 0.0,
    val esMetaInteligente: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PantallaCierreDia(
    navController: NavController,
    uiState: DashboardVendedorUiState
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = AppDatabase.getDatabase(context)
    val ventaRepo = VentaRepository(db.VentaDao(), db.productoDao())
    val formatoMoneda = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-MX"))
    
    val totalVenta = uiState.ventaDia
    val totalGastos = uiState.totalGastosHoy
    val efectivoNetoAEntregar = totalVenta - totalGastos

    var showCashCounter by remember { mutableStateOf(false) }
    var showExpensesDetail by remember { mutableStateOf(false) } 
    val sheetState = rememberModalBottomSheetState()
    
    val cashState = remember { mutableStateMapOf(
        1000 to 0, 500 to 0, 200 to 0, 100 to 0, 50 to 0, 20 to 0,
        10 to 0, 5 to 0, 2 to 0, 1 to 0
    )}
    val totalContado = cashState.entries.sumOf { it.key * it.value }.toDouble()
    val diferencia = totalContado - efectivoNetoAEntregar

    var showConfirmLiquidation by remember { mutableStateOf(false) }
    var metaDiaInteligente by remember { mutableStateOf(0.0) }
    val uidActualCierre = remember { FirebaseAuth.getInstance().currentUser?.uid }
    val metaVersionCierre by metasInteligentesVersionFlow.collectAsState()
    LaunchedEffect(uidActualCierre, uiState.rutaNombre, uiState.nombreVendedor, metaVersionCierre) {
        val res = resolverMetaInteligenteSemanaYDia(
            fechaMs = System.currentTimeMillis(),
            userId = uidActualCierre,
            rutasPropias = listOf(uiState.rutaNombre),
            nombreVendedor = uiState.nombreVendedor,
            forzarFresco = true
        )
        if (res.esMetaInteligente && res.metaDia > 0.0) {
            metaDiaInteligente = res.metaDia
        }
    }
    val isDark = ThemeConfig.isActuallyDark

    DeliveryTheme(darkTheme = isDark) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("RESUMEN OPERATIVO", fontWeight = FontWeight.Black, fontSize = 18.sp) },
                    navigationIcon = {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(Icons.Rounded.ArrowBackIosNew, contentDescription = "Atrás", tint = DelisaRed)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                    actions = {
                        if (uiState.isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.padding(end = 16.dp).size(24.dp),
                                color = DelisaRed,
                                strokeWidth = 3.dp
                            )
                        }
                    }
                )
            },
            containerColor = MaterialTheme.colorScheme.background
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
            ) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                        .shadow(12.dp, RoundedCornerShape(28.dp)),
                    shape = RoundedCornerShape(28.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.Transparent)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Brush.verticalGradient(listOf(DelisaRed, DelisaRedDark)))
                            .padding(vertical = 28.dp, horizontal = 20.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "LIQUIDACIÓN TOTAL DEL DÍA", 
                                color = Color.White.copy(0.8f), 
                                fontSize = 11.sp, 
                                fontWeight = FontWeight.Black, 
                                letterSpacing = 1.5.sp
                            )
                            
                            Spacer(Modifier.height(4.dp))
                            
                            Text(
                                text = formatoMoneda.format(efectivoNetoAEntregar), 
                                color = Color.White, 
                                fontSize = 44.sp, 
                                fontWeight = FontWeight.Black,
                                letterSpacing = (-1).sp
                            )
                            
                            Spacer(Modifier.height(4.dp))
                            
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Venta: ${formatoMoneda.format(totalVenta)}", color = Color.White.copy(0.9f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text("  |  ", color = Color.White.copy(0.3f))
                                Text("Gastos: -${formatoMoneda.format(totalGastos)}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Black)
                            }

                            if (metaDiaInteligente > 0.0) {
                                val pctMetaHoy = ((totalVenta / metaDiaInteligente) * 100.0).toInt().coerceAtLeast(0)
                                val progMetaHoy = (totalVenta / metaDiaInteligente).coerceIn(0.0, 1.0).toFloat()
                                Spacer(Modifier.height(14.dp))
                                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Meta Inteligente hoy: ${formatoMoneda.format(metaDiaInteligente)}",
                                            color = Color.White.copy(0.88f),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "$pctMetaHoy%",
                                            color = if (pctMetaHoy >= 100) Color(0xFF81C784) else Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Black
                                        )
                                    }
                                    Spacer(Modifier.height(5.dp))
                                    LinearProgressIndicator(
                                        progress = { progMetaHoy },
                                        modifier = Modifier.fillMaxWidth().height(7.dp).clip(CircleShape),
                                        color = if (pctMetaHoy >= 100) Color(0xFF81C784) else Color.White,
                                        trackColor = Color.White.copy(0.22f)
                                    )
                                }
                            }

                            if (totalContado > 0) {
                                Spacer(Modifier.height(20.dp))
                                Surface(
                                    color = Color.White.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(16.dp),
                                    border = BorderStroke(1.dp, Color.White.copy(0.2f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp), 
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text("EFECTIVO CONTADO", color = Color.White.copy(0.7f), fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                            Text(formatoMoneda.format(totalContado), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Black)
                                        }
                                        
                                        Spacer(Modifier.width(16.dp))
                                        Box(Modifier.width(1.dp).height(24.dp).background(Color.White.copy(0.2f)))
                                        Spacer(Modifier.width(16.dp))

                                        val colorDif = when {
                                            Math.abs(diferencia) < 1 -> Color(0xFF81C784) // Verde pastel
                                            diferencia > 0 -> Color(0xFFFFF176) // Amarillo pastel
                                            else -> Color(0xFFFFAB91) // Rojo pastel
                                        }
                                        
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text("DIFERENCIA", color = Color.White.copy(0.7f), fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                            Text(
                                                text = if (Math.abs(diferencia) < 1) "OK" else formatoMoneda.format(diferencia),
                                                color = colorDif,
                                                fontWeight = FontWeight.Black,
                                                fontSize = 16.sp
                                            )
                                        }
                                    }
                                }
                            }
                            
                            Spacer(Modifier.height(20.dp))
                            Surface(
                                color = Color.Black.copy(alpha = 0.2f),
                                shape = CircleShape
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Rounded.CheckCircle, null, tint = Color(0xFF4CAF50), modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("INFORMACIÓN LISTA PARA ENVÍO", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
                                }
                            }
                        }
                    }
                }

                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CierreMiniCard("Clientes", "${uiState.clientesDia}", Icons.Rounded.Groups, DelisaBlue, Modifier.weight(1f))
                    CierreMiniCard("Promedio", formatoMoneda.format(uiState.ticketPromedioDia), Icons.Rounded.Analytics, WarningOrange, Modifier.weight(1f))
                }
                
                Spacer(Modifier.height(12.dp))

                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CierreMiniCard("Venta Bruta", formatoMoneda.format(uiState.ventaDia), Icons.Rounded.Payments, DelisaGreenDark, Modifier.weight(1f))
                    CierreMiniCard(
                        titulo = "Gastos Hoy", 
                        valor = formatoMoneda.format(uiState.totalGastosHoy), 
                        icono = Icons.AutoMirrored.Rounded.ReceiptLong,
                        color = DelisaRed, 
                        modifier = Modifier.weight(1f),
                        onClick = { showExpensesDetail = true }
                    )
                }

                Spacer(Modifier.height(24.dp))

                OutlinedButton(
                    onClick = { showCashCounter = true },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                    border = androidx.compose.foundation.BorderStroke(1.5.dp, DelisaGreenDark),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DelisaGreenDark)
                ) {
                    Icon(Icons.Rounded.Calculate, null)
                    Spacer(Modifier.width(12.dp))
                    Text("CONTADOR DE CAJA", fontWeight = FontWeight.Black)
                }

                Spacer(Modifier.height(24.dp))

                Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("ACCIONES DE FINALIZACIÓN", fontWeight = FontWeight.Black, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.sp)
                    
                    var generandoPdfCierre by remember { mutableStateOf(false) }
                    Button(
                        enabled = !generandoPdfCierre,
                        onClick = {
                            scope.launch {
                                generandoPdfCierre = true
                                try {
                                    val uidActual = FirebaseAuth.getInstance().currentUser?.uid
                                    val (ventasItems, ctxItin) = construirContextoItinerarioDia(
                                        context = context,
                                        rutaNombre = uiState.rutaNombre,
                                        fechaMs = System.currentTimeMillis(),
                                        ventasEntities = uiState.ventasHoy,
                                        ventaRepository = ventaRepo,
                                        userId = uidActual
                                    )
                                    val file = withContext(Dispatchers.IO) {
                                        GenerarPDFCierreCarta(
                                            context = context,
                                            state = uiState,
                                            ventas = ventasItems,
                                            esDemo = false,
                                            fechaManual = null,
                                            contextoItinerario = ctxItin
                                        )
                                    }
                                    abrirPdfCierre(context, file)
                                } finally {
                                    generandoPdfCierre = false
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(64.dp).shadow(4.dp, RoundedCornerShape(16.dp)),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = DelisaRed)
                    ) {
                        if (generandoPdfCierre) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.5.dp
                            )
                            Spacer(Modifier.width(12.dp))
                            Text("GENERANDO REPORTE...", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, color = Color.White)
                        } else {
                            Icon(Icons.Rounded.Description, null, tint = Color.White)
                            Spacer(Modifier.width(12.dp))
                            Text("GENERAR REPORTE PDF", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = Color.White)
                        }
                    }

                    if (totalContado > 0) {
                        Button(
                            onClick = { showConfirmLiquidation = true },
                            modifier = Modifier.fillMaxWidth().height(64.dp).shadow(4.dp, RoundedCornerShape(16.dp)),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = DelisaGreenDark)
                        ) {
                            Icon(Icons.Rounded.CloudUpload, null, tint = Color.White)
                            Spacer(Modifier.width(12.dp))
                            Text("LIQUIDAR Y CERRAR RUTA", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = Color.White)
                        }
                    }

                }
                Spacer(Modifier.height(40.dp))
            }
        }

        // --- HOJA DESLIZABLE: DETALLE DE GASTOS ---
        if (showExpensesDetail) {
            ModalBottomSheet(
                onDismissRequest = { showExpensesDetail = false },
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("DETALLE DE GASTOS", fontWeight = FontWeight.Black, fontSize = 20.sp, color = MaterialTheme.colorScheme.onSurface)
                    Text("Registros realizados hoy", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    
                    Spacer(Modifier.height(24.dp))
                    
                    if (uiState.gastosHoy.isEmpty()) {
                        Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                            Text("No hay gastos registrados hoy.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            uiState.gastosHoy.forEach { gasto ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(12.dp)).padding(14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(gasto.categoria, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                                        if (gasto.descripcion.isNotEmpty()) {
                                            Text(gasto.descripcion, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    Text(formatoMoneda.format(gasto.monto), fontWeight = FontWeight.Black, color = DelisaRed)
                                }
                            }
                        }
                    }
                    
                    Spacer(Modifier.height(32.dp))
                    Button(
                        onClick = { showExpensesDetail = false },
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface)
                    ) {
                        Text("LISTO, VOLVER AL CIERRE", color = MaterialTheme.colorScheme.surface)
                    }
                }
            }
        }

        // --- HOJA DESLIZABLE: CONTADOR DE CAJA ---
        if (showCashCounter) {
            ModalBottomSheet(
                onDismissRequest = { showCashCounter = false },
                sheetState = sheetState,
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(24.dp).verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("ARQUEO DE EFECTIVO", fontWeight = FontWeight.Black, fontSize = 20.sp, color = MaterialTheme.colorScheme.onSurface)
                    Text("Desglose de billetes y monedas", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    
                    Spacer(Modifier.height(24.dp))
                    
                    cashState.keys.sortedByDescending { it }.forEach { den ->
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.width(65.dp)) {
                                Text(text = "$$den", fontWeight = FontWeight.Black, fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
                                Text(text = if (den >= 20) "BILLETE" else "MONEDA", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { if(cashState[den]!! > 0) cashState[den] = cashState[den]!! - 1 }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.RemoveCircleOutline, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(0.4f))
                                }
                                OutlinedTextField(
                                    value = if (cashState[den]!! == 0) "" else "${cashState[den]}",
                                    onValueChange = { newValue ->
                                        val cleanValue = newValue.filter { it.isDigit() }
                                        cashState[den] = if (cleanValue.isEmpty()) 0 else if (cleanValue.length <= 4) cleanValue.toInt() else cashState[den]!!
                                    },
                                    modifier = Modifier.width(75.dp).padding(horizontal = 4.dp),
                                    textStyle = androidx.compose.ui.text.TextStyle(textAlign = TextAlign.Center, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = DelisaGreenDark, unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                                )
                                IconButton(onClick = { if (cashState[den]!! < 9999) cashState[den] = cashState[den]!! + 1 }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.AddCircle, null, tint = DelisaGreenDark)
                                }
                            }
                            Column(modifier = Modifier.width(100.dp), horizontalAlignment = Alignment.End) {
                                Text(text = formatoMoneda.format(den * cashState[den]!!), fontWeight = FontWeight.Black, fontSize = 14.sp, color = if (cashState[den]!! > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(0.3f))
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.05f))
                    }
                    
                    Spacer(Modifier.height(32.dp))
                    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)), shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(16.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Total Contado:", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                                Text(formatoMoneda.format(totalContado), fontWeight = FontWeight.Black, fontSize = 18.sp, color = DelisaGreenDark)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("A Entregar:", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(formatoMoneda.format(efectivoNetoAEntregar), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Diferencia:", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                                Text(formatoMoneda.format(diferencia), fontWeight = FontWeight.Black, color = if (Math.abs(diferencia) < 1) DelisaGreenDark else DelisaRed)
                            }
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                    Button(onClick = { showCashCounter = false }, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface)) {
                        Text("LISTO, VOLVER AL CIERRE", color = MaterialTheme.colorScheme.surface)
                    }
                }
            }
        }

        if (showConfirmLiquidation) {
            val dbV = AppDatabase.getDatabase(context)
            val firebaseDataSource = FirebaseDataSource()
            val viewModelDashboard: DashboardVendedorViewModel = viewModel(
                factory = object : androidx.lifecycle.ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = 
                        DashboardVendedorViewModel(
                            VentaRepository(dbV.VentaDao(), dbV.productoDao()), 
                            RepositoryUsuario(firebaseDataSource, dbV.usuarioDao()), 
                            RepositoryInventario(firebaseDataSource, dbV.productoDao(), dbV.VentaDao(), dbV.movimientoInventarioDao()),
                            com.gruposanangel.delivery.data.RepositoryGasto(dbV.gastoDao()),
                            com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid ?: ""
                        ) as T
                }
            )

            AlertDialog(
                onDismissRequest = { showConfirmLiquidation = false },
                containerColor = MaterialTheme.colorScheme.surface,
                title = { Text("Confirmar Liquidación", fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurface) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Se enviará el reporte de caja a la administración y se cerrará tu jornada.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Efectivo Contado:", color = MaterialTheme.colorScheme.onSurface)
                            Text(formatoMoneda.format(totalContado), fontWeight = FontWeight.Bold, color = DelisaGreenDark)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Diferencia:", color = MaterialTheme.colorScheme.onSurface)
                            Text(formatoMoneda.format(diferencia), fontWeight = FontWeight.Bold, color = if (Math.abs(diferencia) < 1) DelisaGreenDark else DelisaRed)
                        }
                        if (uiState.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = DelisaRed)
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            viewModelDashboard.finalizarJornadaYLiquidar(
                                ventaTotal = efectivoNetoAEntregar,
                                efectivoContado = totalContado,
                                diferencia = diferencia,
                                desgloseEfectivo = cashState.toMap()
                            ) {
                                showConfirmLiquidation = false
                                Toast.makeText(context, "Liquidación enviada con éxito", Toast.LENGTH_LONG).show()
                                navController.popBackStack()
                            }
                        },
                        enabled = !uiState.isLoading,
                        colors = ButtonDefaults.buttonColors(containerColor = DelisaGreenDark),
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("CONFIRMAR Y ENVIAR", color = Color.White, fontWeight = FontWeight.Bold) }
                },
                dismissButton = {
                    TextButton(onClick = { showConfirmLiquidation = false }, enabled = !uiState.isLoading) { 
                        Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant) 
                    }
                },
                shape = RoundedCornerShape(28.dp)
            )
        }
    }
}

@Composable
fun CierreMiniCard(
    titulo: String, 
    valor: String, 
    icono: androidx.compose.ui.graphics.vector.ImageVector, 
    color: Color, 
    modifier: Modifier,
    onClick: (() -> Unit)? = null
) {
    Card(
        modifier = modifier
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .shadow(2.dp, RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(20.dp)) {
            Box(Modifier.background(color.copy(0.1f), CircleShape).padding(8.dp)) {
                Icon(icono, null, tint = color, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.height(12.dp))
            Text(titulo, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text(valor, color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Black)
        }
    }
}

internal fun normClaveRutaPdf(valor: String?): String =
    valor?.trim()?.lowercase()?.replace(Regex("[^a-z0-9]"), "") ?: ""

internal fun formatearRutaLegiblePdf(raw: String, mapaRutas: Map<String, String>): String {
    val limpio = raw.trim()
    if (limpio.isEmpty()) return ""
    mapaRutas[normClaveRutaPdf(limpio)]?.let { return it }
    return limpio
        .replace("_", " ")
        .replace(Regex("([A-Za-zÁÉÍÓÚáéíóúÑñ])(\\d)"), "$1 $2")
        .replace(Regex("(\\d)([A-Za-zÁÉÍÓÚáéíóúÑñ])"), "$1 $2")
        .replace(Regex("\\s+"), " ")
        .trim()
}

private fun formatearCicloLegiblePdf(frec: String): String = when (frec.trim().uppercase()) {
    "A", "PAR", "SEMANA A" -> "Sem A"
    "B", "NON", "SEMANA B" -> "Sem B"
    "TODAS", "SEMANAL" -> "Semanal"
    else -> frec.trim()
}

private fun formatearDiaCortoPdf(dia: String): String = when (dia.trim().lowercase().take(3)) {
    "lun" -> "Lun"
    "mar" -> "Mar"
    "mie", "mié" -> "Mié"
    "jue" -> "Jue"
    "vie" -> "Vie"
    "sab", "sáb" -> "Sáb"
    "dom" -> "Dom"
    else -> dia.trim()
}

private fun formatearItinerarioObjPdf(it: Itinerario, mapaRutas: Map<String, String>): String {
    val rutaSrc = it.rutaId.takeIf { r -> r.isNotBlank() } ?: it.id.substringBefore("_", "")
    val rutaLabel = formatearRutaLegiblePdf(rutaSrc, mapaRutas)
    val diaLabel = formatearDiaCortoPdf(
        it.diaSemana.ifBlank {
            val parts = it.id.split("_")
            if (parts.size >= 3) parts[parts.size - 2] else ""
        }
    )
    val cicloLabel = formatearCicloLegiblePdf(
        it.frecuencia.ifBlank { it.id.substringAfterLast("_", "") }
    )
    val parteDia = listOf(diaLabel, cicloLabel).filter { s -> s.isNotBlank() }.joinToString(" ")
    return listOf(rutaLabel, parteDia).filter { s -> s.isNotBlank() }.joinToString(" • ").ifBlank { it.id }
}

private fun formatearItinerarioIdPdf(itiId: String, mapaRutas: Map<String, String>): String {
    val limpio = itiId.trim()
    if (limpio.isEmpty()) return ""
    val parts = limpio.split("_").filter { it.isNotBlank() }
    if (parts.size >= 3) {
        val ciclo = formatearCicloLegiblePdf(parts.last())
        val dia = formatearDiaCortoPdf(parts[parts.size - 2])
        val rutaRaw = parts.dropLast(2).joinToString(" ")
        val ruta = formatearRutaLegiblePdf(rutaRaw, mapaRutas)
        val parteDia = listOf(dia, ciclo).filter { it.isNotBlank() }.joinToString(" ")
        return listOf(ruta, parteDia).filter { it.isNotBlank() }.joinToString(" • ")
    }
    return limpio.replace("_", " ")
}

private data class ClienteRemotoResumenPdf(
    val nombreNegocio: String?,
    val nombreDueno: String?,
    val activo: Boolean,
    val rutaId: String?,
    val itinerarios: List<String>,
    val fechaDeCreacion: Long? = null
)

// ⚡ Cachés ligeros en memoria (5 min) solo para respaldos remotos cuando Room aún no tiene algún dato
private data class RutaResueltaCachePdf(
    val rutasCandidatas: List<String>,
    val rIdDoc: String?,
    val rEspejo: String?,
    val timestampMs: Long
)

private val cacheRutaUsuarioPdf = java.util.concurrent.ConcurrentHashMap<String, RutaResueltaCachePdf>()
private val cacheRutaNombrePdf = java.util.concurrent.ConcurrentHashMap<String, RutaResueltaCachePdf>()
private const val CACHE_PDF_TTL_MS = 5L * 60L * 1000L

private data class VentaHistCachePdf(
    val id: String,
    val clienteId: String,
    val fecha: Long,
    val total: Double,
    val estado: String
)

@Volatile
private var cacheVentasHistRemotoPdf: Triple<Long, Long, List<VentaHistCachePdf>>? = null

internal fun parsearItinerariosDesdeRoomPdf(entities: List<com.gruposanangel.delivery.data.ItinerarioEntity>): List<Itinerario> {
    return entities.mapNotNull { entity ->
        try {
            val arr = org.json.JSONArray(entity.clientesOrdenadosJson)
            val lista = (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                com.gruposanangel.delivery.ClienteOrdenado(
                    clienteId = obj.optString("clienteId", ""),
                    ordenVisita = obj.optInt("ordenVisita", i + 1)
                )
            }
            Itinerario(
                id = entity.id,
                rutaId = entity.rutaId,
                diaSemana = entity.diaSemana,
                frecuencia = entity.frecuencia,
                activo = entity.activo,
                clientesOrdenados = lista,
                lastUpdated = entity.lastUpdated
            )
        } catch (_: Exception) {
            null
        }
    }
}

internal fun resolverItinerarioDiaEnMemoriaPdf(
    todosItinerarios: List<Itinerario>,
    rutasCandidatas: List<String>,
    dia: String,
    ciclo: String
): Itinerario? {
    if (todosItinerarios.isEmpty()) return null
    val candidatasLimpias = rutasCandidatas
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.replace(" ", "").lowercase() }

    val cicloNorm = when (ciclo.trim().uppercase()) {
        "A", "PAR", "SEMANA A" -> "A"
        "B", "NON", "SEMANA B" -> "B"
        else -> ciclo.trim()
    }
    val sufijos = listOf(cicloNorm, "Todas").distinct()
    val mapaPorIdLower = todosItinerarios.associateBy { it.id.trim().lowercase() }

    for (base in candidatasLimpias) {
        val rutaSinEspacios = base.replace(" ", "")
        val encontrados = mutableListOf<Itinerario>()
        for (sufijo in sufijos) {
            val id = "${rutaSinEspacios}_${dia}_${sufijo}".lowercase()
            val it = mapaPorIdLower[id]
            if (it != null && it.activo && it.clientesOrdenados.isNotEmpty()) {
                encontrados.add(it)
            }
        }
        if (encontrados.isNotEmpty()) {
            if (encontrados.size == 1) return encontrados.first()
            val baseIt = encontrados.first()
            val vistos = LinkedHashSet<String>()
            val combinados = mutableListOf<com.gruposanangel.delivery.ClienteOrdenado>()
            encontrados.forEach { itin ->
                itin.clientesOrdenados
                    .sortedBy { c -> c.ordenVisita }
                    .forEach { c ->
                        if (c.clienteId.isNotBlank() && vistos.add(c.clienteId)) {
                            combinados.add(com.gruposanangel.delivery.ClienteOrdenado(c.clienteId, combinados.size + 1))
                        }
                    }
            }
            return baseIt.copy(clientesOrdenados = combinados)
        }
    }
    return null
}

internal data class MetaInteligenteResueltaPdf(
    val metaSemanal: Double = 0.0,
    val metaDia: Double = 0.0,
    val metaPorDiaIso: Map<String, Double> = emptyMap(),
    val metaPorDiaCorto: Map<String, Double> = emptyMap(),
    val esMetaInteligente: Boolean = false,
    val lunesIso: String = "",
    val diaIso: String = ""
)

private val cacheMetasProyectadasPdf =
    java.util.concurrent.ConcurrentHashMap<String, Pair<Long, com.google.firebase.firestore.DocumentSnapshot>>()
private const val CACHE_METAS_PDF_TTL_MS = 10 * 60_000L

/**
 * 🔔 Flujo reactivo global de versión de Metas Inteligentes.
 * Se incrementa automáticamente cuando el listener en vivo de Firestore recibe cambios en
 * `metas_proyectadas/{lunesIso}` (desde este o cualquier otro dispositivo) o cuando el admin recalcula.
 */
internal val metasInteligentesVersionFlow = kotlinx.coroutines.flow.MutableStateFlow(0L)

private val listenersMetasSemana =
    java.util.concurrent.ConcurrentHashMap<String, com.google.firebase.firestore.ListenerRegistration>()
private val firmasMetasSemana = java.util.concurrent.ConcurrentHashMap<String, String>()

@Suppress("UNCHECKED_CAST")
private fun firmaDocMetaSemana(snap: com.google.firebase.firestore.DocumentSnapshot): String {
    if (!snap.exists()) return "NO_EXISTS"
    val act = snap.getLong("generadoEnMs")
        ?: snap.getLong("actualizadoMultiplicadorEnMs")
        ?: snap.getTimestamp("ultimaActualizacion")?.seconds
        ?: snap.getTimestamp("fechaGeneracion")?.seconds
        ?: snap.getLong("ultimaActualizacionMs")
        ?: 0L
    val multAct = snap.getLong("actualizadoMultiplicadorEnMs") ?: 0L
    val crec = (snap.get("factorCrecimientoPct") as? Number)?.toDouble() ?: 0.0
    val temp = (snap.get("factorTemporada") as? Number)?.toDouble() ?: 1.0
    val orgMap = snap.get("organizacion") as? Map<String, Any?>
    val glob = (orgMap?.get("metaObjetivoSemanal") as? Number)?.toDouble()
        ?: (snap.get("metaSemanalGlobal") as? Number)?.toDouble()
        ?: 0.0
    val vList = snap.get("vendedores") as? List<Map<String, Any?>> ?: emptyList()
    val vHash = vList.joinToString(",") { v ->
        val k = (v["unidadKey"] as? String) ?: (v["vendedorUid"] as? String).orEmpty()
        val m = (v["metaObjetivoSemanal"] as? Number)?.toDouble() ?: 0.0
        val c = (v["cicloEfectivo"] as? String).orEmpty()
        val r = (v["rutaItinerarioId"] as? String).orEmpty()
        "$k:$m:$c:$r"
    }.hashCode()
    return "$act|$multAct|$crec|$temp|$glob|${vList.size}|$vHash"
}

/**
 * Mantiene 1 único `addSnapshotListener` compartido por semana (`metas_proyectadas/{lunesIso}`):
 * - Funciona 100% OFFLINE usando la persistencia en disco de Firestore.
 * - Cuando cambia la Meta Inteligente (reto, temporada o recálculo en cualquier equipo) y hay red,
 *   actualiza la caché al instante y notifica a Ruta, Dashboards y Cierre del Día.
 */
internal fun asegurarListenerMetaSemana(lunesIso: String) {
    if (lunesIso.isBlank() || listenersMetasSemana.containsKey(lunesIso)) return
    val reg = FirebaseFirestore.getInstance()
        .collection("metas_proyectadas")
        .document(lunesIso)
        .addSnapshotListener { snap, error ->
            if (error != null || snap == null) return@addSnapshotListener
            val ahora = System.currentTimeMillis()
            if (snap.exists()) {
                cacheMetasProyectadasPdf[lunesIso] = ahora to snap
            }
            val nuevaFirma = firmaDocMetaSemana(snap)
            val firmaPrevia = firmasMetasSemana.put(lunesIso, nuevaFirma)
            if (firmaPrevia != null && firmaPrevia != nuevaFirma) {
                val prefijo = "${lunesIso}_"
                cacheDetalleClientesMetaRuta.keys.removeAll { it.startsWith(prefijo) }
                metasInteligentesVersionFlow.value = metasInteligentesVersionFlow.value + 1L
            }
        }
    val previa = listenersMetasSemana.putIfAbsent(lunesIso, reg)
    if (previa != null) reg.remove()
}

/**
 * Invalida todas las cachés locales en RAM y dispara recálculo inmediato en toda la app
 * (llamado justo después de guardar/recalcular en Metas Inteligentes).
 */
internal fun invalidarCacheMetasInteligentes() {
    cacheMetasProyectadasPdf.clear()
    cacheDetalleClientesMetaRuta.clear()
    firmasMetasSemana.clear()
    metasInteligentesVersionFlow.value = metasInteligentesVersionFlow.value + 1L
}

/**
 * Lee un documento de Firestore con prioridad offline-safe:
 * - Intenta servidor/default (máx. 3.5 s si la señal es débil) para traer cambios frescos y persistirlos en disco.
 * - Si está offline o la red no responde, cae instantáneamente a `Source.CACHE` (persistencia local en disco).
 */
private suspend fun leerDocMetaOfflineFirst(
    ref: com.google.firebase.firestore.DocumentReference,
    forzarFresco: Boolean = false
): com.google.firebase.firestore.DocumentSnapshot? {
    val timeoutMs = if (forzarFresco) 6_000L else 3_500L
    val desdeRed = try {
        kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
            ref.get(com.google.firebase.firestore.Source.DEFAULT).await()
        }
    } catch (_: Exception) {
        null
    }
    if (desdeRed != null && desdeRed.exists()) return desdeRed
    return try {
        ref.get(com.google.firebase.firestore.Source.CACHE).await().takeIf { it.exists() }
    } catch (_: Exception) {
        desdeRed?.takeIf { it.exists() }
    }
}

internal fun normMetaKeyPdf(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    val sinAcentos = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
    return sinAcentos.trim().lowercase().replace(Regex("[^a-z0-9]"), "")
}

/**
 * Calcula (lunesIso, diaIso, diaCorto) de forma 100% inmune a desfases UTC/zona horaria:
 * - Si [fechaMs] es medianoche local (ej. DiaReporte.fecha o fechaInicioSemana), conserva ese día exacto.
 * - Si [fechaMs] es hora en vivo (ej. System.currentTimeMillis()), usa America/Mexico_City como MetasInteligentes.
 */
internal fun calcularFechasIsoMxPdf(fechaMs: Long): Triple<String, String, String> {
    val calLocal = Calendar.getInstance().apply { timeInMillis = fechaMs }
    val esMedianocheLocal = calLocal.get(Calendar.HOUR_OF_DAY) == 0 &&
        calLocal.get(Calendar.MINUTE) == 0 &&
        calLocal.get(Calendar.SECOND) == 0
    val calBase = if (esMedianocheLocal) {
        calLocal
    } else {
        Calendar.getInstance(java.util.TimeZone.getTimeZone("America/Mexico_City")).apply {
            timeInMillis = fechaMs
        }
    }
    val year = calBase.get(Calendar.YEAR)
    val month = calBase.get(Calendar.MONTH)
    val day = calBase.get(Calendar.DAY_OF_MONTH)

    val calUtc = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(year, month, day, 0, 0, 0)
    }
    val diaIso = String.format(Locale.US, "%04d-%02d-%02d", year, month + 1, day)
    val diaCorto = when (calUtc.get(Calendar.DAY_OF_WEEK)) {
        Calendar.MONDAY -> "lun"
        Calendar.TUESDAY -> "mar"
        Calendar.WEDNESDAY -> "mie"
        Calendar.THURSDAY -> "jue"
        Calendar.FRIDAY -> "vie"
        Calendar.SATURDAY -> "sab"
        else -> "dom"
    }
    val dow = calUtc.get(Calendar.DAY_OF_WEEK)
    val offset = if (dow == Calendar.SUNDAY) -6 else Calendar.MONDAY - dow
    calUtc.add(Calendar.DAY_OF_YEAR, offset)
    val lunesIso = String.format(
        Locale.US,
        "%04d-%02d-%02d",
        calUtc.get(Calendar.YEAR),
        calUtc.get(Calendar.MONTH) + 1,
        calUtc.get(Calendar.DAY_OF_MONTH)
    )
    return Triple(lunesIso, diaIso, diaCorto)
}

/**
 * Resuelve la Meta Inteligente exacta (semanal y por día) desde `metas_proyectadas/{lunesIso}`.
 * Soporta múltiples rutas por vendedor (`uid__rutaId`), rutas espejo (`"Ruta X (Espejo ...)"`),
 * diferencias de formato (`ruta_1` vs `Ruta 1`), suplentes/relevos y filtro por línea de venta.
 * Nunca recurre a metas estáticas.
 */
private fun limpiarSufijoEspejoMetaPdf(raw: String): String =
    raw.substringBefore(" (Espejo").trim()

private fun extraerEspejoDeNombreMetaPdf(raw: String): String {
    val idx = raw.indexOf("(Espejo", ignoreCase = true)
    if (idx < 0) return ""
    return raw.substring(idx + "(Espejo".length)
        .substringBefore(")")
        .trim()
}

/**
 * Selecciona la unidad comercial correcta dentro de `metas_proyectadas/{lunesIso}.vendedores`.
 * - En modo normal, si el usuario (`userId`) tiene unidad propia (ej. Supervisor con ruta espejo
 *   y línea de Gomitas Enchiladas), SIEMPRE prioriza sus propias unidades y jamás roba la unidad
 *   de otro vendedor aunque compartan la misma ruta base (`Ruta 1`).
 * - Con `rutaItinerarioRequerida` (ej. override temporal de itinerario): si el usuario tiene
 *   unidad propia, exige coincidencia dentro de sus propias unidades (misma ruta base del espejo);
 *   si no tiene unidad propia (ej. CEO/Admin), cae a la ruta base solicitada.
 * - Con `priorizarRutaSobreUsuario = true` (cobertura/relevo): la ruta cubierta tiene prioridad.
 */
internal fun seleccionarUnidadVendedorMetaPdf(
    vendedores: List<Map<String, Any?>>,
    userId: String? = null,
    rutasPropias: List<String> = emptyList(),
    almacenesPropios: List<String> = emptyList(),
    nombreVendedor: String? = null,
    priorizarRutaSobreUsuario: Boolean = false,
    rutaItinerarioRequerida: List<String> = emptyList()
): Map<String, Any?>? {
    if (vendedores.isEmpty()) return null

    val targetUid = userId.orEmpty().trim()
    val clavesRuta = rutasPropias
        .flatMap { listOf(it, limpiarSufijoEspejoMetaPdf(it)) }
        .map { normMetaKeyPdf(it) }
        .filter { it.isNotEmpty() }
        .toSet()
    val clavesItinReq = rutaItinerarioRequerida
        .flatMap { listOf(it, limpiarSufijoEspejoMetaPdf(it), extraerEspejoDeNombreMetaPdf(it)) }
        .map { normMetaKeyPdf(it) }
        .filter { it.isNotEmpty() }
        .toSet()
    val clavesAlm = almacenesPropios
        .map { normMetaKeyPdf(it) }
        .filter { it.isNotEmpty() }
        .toSet()
    val nombreNorm = normMetaKeyPdf(nombreVendedor)

    fun coincideRuta(m: Map<String, Any?>): Boolean {
        if (clavesRuta.isEmpty()) return false
        val rId = normMetaKeyPdf(m["rutaId"] as? String)
        val rNomRaw = (m["rutaNombre"] as? String).orEmpty()
        val rNomSinEspejo = normMetaKeyPdf(limpiarSufijoEspejoMetaPdf(rNomRaw))
        val rNomFull = normMetaKeyPdf(rNomRaw)
        return (rId.isNotEmpty() && rId in clavesRuta) ||
            (rNomSinEspejo.isNotEmpty() && rNomSinEspejo in clavesRuta) ||
            (rNomFull.isNotEmpty() && rNomFull in clavesRuta)
    }

    fun coincideRutaItinerario(m: Map<String, Any?>, claves: Set<String>): Boolean {
        if (claves.isEmpty()) return false
        val riId = normMetaKeyPdf(m["rutaItinerarioId"] as? String)
        val riNom = normMetaKeyPdf(m["rutaItinerarioNombre"] as? String)
        val rId = normMetaKeyPdf(m["rutaId"] as? String)
        val rNomRaw = (m["rutaNombre"] as? String).orEmpty()
        val rNomSinEspejo = normMetaKeyPdf(limpiarSufijoEspejoMetaPdf(rNomRaw))
        val rNomEspejo = normMetaKeyPdf(extraerEspejoDeNombreMetaPdf(rNomRaw))
        return (riId.isNotEmpty() && riId in claves) ||
            (riNom.isNotEmpty() && riNom in claves) ||
            (rId.isNotEmpty() && rId in claves) ||
            (rNomSinEspejo.isNotEmpty() && rNomSinEspejo in claves) ||
            (rNomEspejo.isNotEmpty() && rNomEspejo in claves)
    }

    fun coincideAlm(m: Map<String, Any?>): Boolean {
        if (clavesAlm.isEmpty()) return false
        val aId = normMetaKeyPdf(m["almacenId"] as? String)
        return aId.isNotEmpty() && aId in clavesAlm
    }

    val byUid = if (targetUid.isNotEmpty()) {
        vendedores.filter { (it["vendedorUid"] as? String).orEmpty().trim() == targetUid }
    } else emptyList()

    if (clavesItinReq.isNotEmpty()) {
        if (byUid.isNotEmpty()) {
            return byUid.firstOrNull { coincideRuta(it) && coincideRutaItinerario(it, clavesItinReq) }
                ?: byUid.firstOrNull { coincideRutaItinerario(it, clavesItinReq) }
        }
        return vendedores.firstOrNull { coincideRuta(it) }
            ?: vendedores.firstOrNull { coincideRutaItinerario(it, clavesItinReq) }
    }

    if (priorizarRutaSobreUsuario) {
        return byUid.firstOrNull { coincideRuta(it) }
            ?: vendedores.firstOrNull { coincideRuta(it) }
            ?: byUid.firstOrNull { coincideAlm(it) }
            ?: vendedores.firstOrNull { coincideAlm(it) }
            ?: byUid.singleOrNull()
            ?: byUid.firstOrNull()
            ?: if (nombreNorm.isNotEmpty()) {
                vendedores.firstOrNull { normMetaKeyPdf(it["vendedorNombre"] as? String) == nombreNorm }
            } else null
    }

    if (byUid.isNotEmpty()) {
        return byUid.firstOrNull { coincideRuta(it) }
            ?: byUid.firstOrNull { coincideAlm(it) }
            ?: byUid.firstOrNull { coincideRutaItinerario(it, clavesRuta) }
            ?: byUid.firstOrNull { (it["esRutaEspejo"] as? Boolean) == true }
            ?: byUid.singleOrNull()
            ?: byUid.firstOrNull()
    }

    return vendedores.firstOrNull { coincideRuta(it) }
        ?: vendedores.firstOrNull { coincideAlm(it) }
        ?: if (nombreNorm.isNotEmpty()) {
            vendedores.firstOrNull { normMetaKeyPdf(it["vendedorNombre"] as? String) == nombreNorm }
        } else null
}

@Suppress("UNCHECKED_CAST")
internal suspend fun resolverMetaInteligenteSemanaYDia(
    fechaMs: Long,
    userId: String? = null,
    rutasPropias: List<String> = emptyList(),
    almacenesPropios: List<String> = emptyList(),
    nombreVendedor: String? = null,
    perfilId: String? = null,
    perfilNombre: String? = null,
    forzarFresco: Boolean = false,
    priorizarRutaSobreUsuario: Boolean = false,
    rutaItinerarioRequerida: List<String> = emptyList()
): MetaInteligenteResueltaPdf = withContext(Dispatchers.IO) {
    val (lunesIso, diaIso, diaCorto) = calcularFechasIsoMxPdf(fechaMs)
    val ahora = System.currentTimeMillis()
    val firestore = FirebaseFirestore.getInstance()

    asegurarListenerMetaSemana(lunesIso)

    val doc = try {
        val cached = if (!forzarFresco) cacheMetasProyectadasPdf[lunesIso] else null
        if (cached != null && (ahora - cached.first) < CACHE_METAS_PDF_TTL_MS) {
            cached.second
        } else {
            val snap = leerDocMetaOfflineFirst(
                firestore.collection("metas_proyectadas").document(lunesIso),
                forzarFresco = forzarFresco
            )
            if (snap != null && snap.exists()) {
                cacheMetasProyectadasPdf[lunesIso] = ahora to snap
                firmasMetasSemana.putIfAbsent(lunesIso, firmaDocMetaSemana(snap))
                snap
            } else {
                cacheMetasProyectadasPdf[lunesIso]?.second
            }
        }
    } catch (e: Exception) {
        android.util.Log.e("MetasPdfResolver", "Error leyendo metas_proyectadas/$lunesIso", e)
        cacheMetasProyectadasPdf[lunesIso]?.second
    }

    if (doc == null || !doc.exists()) {
        return@withContext MetaInteligenteResueltaPdf(
            esMetaInteligente = false,
            lunesIso = lunesIso,
            diaIso = diaIso
        )
    }

    val factorCrec = (doc.get("factorCrecimientoPct") as? Number)?.toDouble() ?: 8.0
    val factorTemp = (doc.get("factorTemporada") as? Number)?.toDouble() ?: 1.0
    val mult = (1.0 + factorCrec / 100.0) * factorTemp

    fun valorMeta(metaObj: Any?, pronBase: Any?): Double {
        val m = (metaObj as? Number)?.toDouble() ?: 0.0
        if (m > 0.0) return m
        val b = (pronBase as? Number)?.toDouble() ?: 0.0
        return if (b > 0.0) kotlin.math.round(b * mult * 100.0) / 100.0 else 0.0
    }

    val vendedores = doc.get("vendedores") as? List<Map<String, Any?>> ?: emptyList()
    if (vendedores.isEmpty()) {
        return@withContext MetaInteligenteResueltaPdf(
            esMetaInteligente = false,
            lunesIso = lunesIso,
            diaIso = diaIso
        )
    }

    val vendMatch: Map<String, Any?>? = seleccionarUnidadVendedorMetaPdf(
        vendedores = vendedores,
        userId = userId,
        rutasPropias = rutasPropias,
        almacenesPropios = almacenesPropios,
        nombreVendedor = nombreVendedor,
        priorizarRutaSobreUsuario = priorizarRutaSobreUsuario,
        rutaItinerarioRequerida = rutaItinerarioRequerida
    )

    if (vendMatch == null) {
        return@withContext MetaInteligenteResueltaPdf(
            esMetaInteligente = false,
            lunesIso = lunesIso,
            diaIso = diaIso
        )
    }

    val porDiaRaw = vendMatch["porDiaResumen"] as? List<Map<String, Any?>> ?: emptyList()
    val mapaIsoBase = mutableMapOf<String, Double>()
    val mapaCortoBase = mutableMapOf<String, Double>()
    for (d in porDiaRaw) {
        val fIso = (d["fechaIso"] as? String).orEmpty().trim()
        val dCorto = normMetaKeyPdf(d["dia"] as? String).take(3)
        val mDia = valorMeta(d["metaObjetivo"], d["pronosticoBase"])
        if (fIso.isNotEmpty() && mDia > 0.0) mapaIsoBase[fIso] = mDia
        if (dCorto.isNotEmpty() && mDia > 0.0) mapaCortoBase[dCorto] = mDia
    }

    val objetivoGeneral = valorMeta(vendMatch["metaObjetivoSemanal"], vendMatch["pronosticoBaseSemanal"])
        .takeIf { it > 0.0 }
        ?: mapaIsoBase.values.sum()

    val usaPerfilEspecifico = !perfilId.isNullOrBlank() && !perfilId.equals("ALL", ignoreCase = true)
    if (usaPerfilEspecifico) {
        val lineas = vendMatch["porLinea"] as? List<Map<String, Any?>> ?: emptyList()
        val pIdNorm = normMetaKeyPdf(perfilId)
        val pNomNorm = normMetaKeyPdf(perfilNombre)
        val lineaMatch = lineas.firstOrNull { l ->
            val lId = normMetaKeyPdf(l["perfilId"] as? String)
            val lNom = normMetaKeyPdf(l["nombre"] as? String)
            (pIdNorm.isNotEmpty() && lId == pIdNorm) ||
                (pNomNorm.isNotEmpty() && lNom == pNomNorm)
        }
        val metaLinea = valorMeta(lineaMatch?.get("metaObjetivo"), lineaMatch?.get("pronosticoBase"))
        if (metaLinea > 0.0) {
            val ratio = if (objetivoGeneral > 0.0) metaLinea / objetivoGeneral else 0.0
            val mapaIsoPerfil = mapaIsoBase.mapValues { (_, v) -> kotlin.math.round(v * ratio * 100.0) / 100.0 }
            val mapaCortoPerfil = mapaCortoBase.mapValues { (_, v) -> kotlin.math.round(v * ratio * 100.0) / 100.0 }
            val metaDiaPerfil = mapaIsoPerfil[diaIso] ?: mapaCortoPerfil[diaCorto] ?: 0.0
            return@withContext MetaInteligenteResueltaPdf(
                metaSemanal = metaLinea,
                metaDia = metaDiaPerfil,
                metaPorDiaIso = mapaIsoPerfil,
                metaPorDiaCorto = mapaCortoPerfil,
                esMetaInteligente = true,
                lunesIso = lunesIso,
                diaIso = diaIso
            )
        }
        return@withContext MetaInteligenteResueltaPdf(
            esMetaInteligente = false,
            lunesIso = lunesIso,
            diaIso = diaIso
        )
    }

    val metaDiaFinal = mapaIsoBase[diaIso] ?: mapaCortoBase[diaCorto] ?: 0.0
    MetaInteligenteResueltaPdf(
        metaSemanal = objetivoGeneral,
        metaDia = metaDiaFinal,
        metaPorDiaIso = mapaIsoBase,
        metaPorDiaCorto = mapaCortoBase,
        esMetaInteligente = objetivoGeneral > 0.0 || metaDiaFinal > 0.0,
        lunesIso = lunesIso,
        diaIso = diaIso
    )
}

internal data class PlanSemanalUsuarioMeta(
    val semanaId: String,
    val rutaItinerarioId: String,
    val rutaItinerarioNombre: String,
    val cicloEfectivo: String, // "A" o "B"
    val cicloPersonalizado: Boolean,
    val rutaPersonalizada: Boolean
) {
    val tieneAjusteSemanal: Boolean get() = cicloPersonalizado || rutaPersonalizada
    fun rutasCandidatas(): List<String> = listOf(rutaItinerarioNombre, rutaItinerarioId)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
}

@Suppress("UNCHECKED_CAST")
private fun extraerPlanSemanalDesdeDoc(
    doc: com.google.firebase.firestore.DocumentSnapshot?,
    lunesIso: String,
    userId: String?,
    rutasPropias: List<String>
): PlanSemanalUsuarioMeta? {
    if (doc == null || !doc.exists()) return null
    val vendedores = doc.get("vendedores") as? List<Map<String, Any?>> ?: return null
    if (vendedores.isEmpty()) return null

    val vendMatch = seleccionarUnidadVendedorMetaPdf(
        vendedores = vendedores,
        userId = userId,
        rutasPropias = rutasPropias
    ) ?: return null

    val cicloSemana = (doc.getString("ciclo") ?: "").trim().uppercase()
    val cicloEf = (vendMatch["cicloEfectivo"] as? String)?.trim()?.uppercase()
        ?.takeIf { it == "A" || it == "B" }
        ?: cicloSemana.takeIf { it == "A" || it == "B" }
        ?: return null
    val cicloPers = (vendMatch["cicloPersonalizado"] as? Boolean)
        ?: (cicloSemana.isNotEmpty() && cicloEf != cicloSemana)
    val rutaPers = (vendMatch["rutaItinerarioPersonalizada"] as? Boolean) ?: false
    val rItinId = (vendMatch["rutaItinerarioId"] as? String).orEmpty().trim()
    val rItinNom = (vendMatch["rutaItinerarioNombre"] as? String).orEmpty().trim()

    return PlanSemanalUsuarioMeta(
        semanaId = lunesIso,
        rutaItinerarioId = rItinId.ifBlank { rItinNom },
        rutaItinerarioNombre = rItinNom.ifBlank { rItinId },
        cicloEfectivo = cicloEf,
        cicloPersonalizado = cicloPers,
        rutaPersonalizada = rutaPers
    )
}

/**
 * Lectura instantánea (0 ms, sin red) del plan semanal personalizado desde la caché RAM de metas_proyectadas.
 * Activa el listener en tiempo real si la semana aún no está escuchada.
 */
internal fun resolverPlanSemanalUsuarioDesdeCache(
    fechaMs: Long,
    userId: String?,
    rutasPropias: List<String> = emptyList()
): PlanSemanalUsuarioMeta? {
    val (lunesIso, _, _) = calcularFechasIsoMxPdf(fechaMs)
    asegurarListenerMetaSemana(lunesIso)
    val doc = cacheMetasProyectadasPdf[lunesIso]?.second ?: return null
    return extraerPlanSemanalDesdeDoc(doc, lunesIso, userId, rutasPropias)
}

/**
 * Resuelve el plan semanal (ciclo A/B y ruta de itinerario efectivos) del usuario para la semana de `fechaMs`,
 * leyendo `metas_proyectadas/{lunesIso}` de forma 100% offline-first y reactiva.
 */
internal suspend fun resolverPlanSemanalUsuario(
    fechaMs: Long = System.currentTimeMillis(),
    userId: String?,
    rutasPropias: List<String> = emptyList()
): PlanSemanalUsuarioMeta? = withContext(Dispatchers.IO) {
    val (lunesIso, _, _) = calcularFechasIsoMxPdf(fechaMs)
    val ahora = System.currentTimeMillis()
    asegurarListenerMetaSemana(lunesIso)
    val doc = try {
        val cached = cacheMetasProyectadasPdf[lunesIso]
        if (cached != null && (ahora - cached.first) < CACHE_METAS_PDF_TTL_MS) {
            cached.second
        } else {
            val snap = leerDocMetaOfflineFirst(
                FirebaseFirestore.getInstance().collection("metas_proyectadas").document(lunesIso),
                forzarFresco = false
            )
            if (snap != null && snap.exists()) {
                cacheMetasProyectadasPdf[lunesIso] = ahora to snap
                firmasMetasSemana.putIfAbsent(lunesIso, firmaDocMetaSemana(snap))
                snap
            } else {
                cacheMetasProyectadasPdf[lunesIso]?.second
            }
        }
    } catch (_: Exception) {
        cacheMetasProyectadasPdf[lunesIso]?.second
    }
    extraerPlanSemanalDesdeDoc(doc, lunesIso, userId, rutasPropias)
}

internal fun limpiarNotaIntroGomitasPdf(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    return raw
        .replace(Regex("\\s*[•·]\\s*Coloc\\.?\\s*\\d+%?", RegexOption.IGNORE_CASE), "")
        .trim()
}

internal data class MetaClienteProyectadoRuta(
    val clienteId: String,
    val metaObjetivo: Double = 0.0,
    val pronosticoBase: Double = 0.0,
    val probabilidadPct: Int = 0,
    val estado: String = "",
    val notaIntro: String = "",
    val ticketSiCompraTotal: Double = 0.0,
    val piezasSiCompraTotal: Int = 0
)

private val cacheDetalleClientesMetaRuta =
    java.util.concurrent.ConcurrentHashMap<String, Pair<Long, com.google.firebase.firestore.DocumentSnapshot>>()

/**
 * Obtiene el mapa (clienteId -> MetaClienteProyectadoRuta) para un día específico desde
 * `metas_proyectadas/{lunesIso}/vendedores/{unidadKey}` con caché en memoria (60s).
 * Si está offline o no existe proyección, regresa `emptyMap()` sin bloquear la UI.
 */
@Suppress("UNCHECKED_CAST")
internal suspend fun obtenerMetasDetalleClientesDia(
    fechaMs: Long,
    userId: String? = null,
    rutasPropias: List<String> = emptyList(),
    almacenesPropios: List<String> = emptyList(),
    nombreVendedor: String? = null,
    priorizarRutaSobreUsuario: Boolean = false,
    rutaItinerarioRequerida: List<String> = emptyList()
): Map<String, MetaClienteProyectadoRuta> = withContext(Dispatchers.IO) {
    val (lunesIso, diaIso, diaCorto) = calcularFechasIsoMxPdf(fechaMs)
    val ahora = System.currentTimeMillis()
    val firestore = FirebaseFirestore.getInstance()

    asegurarListenerMetaSemana(lunesIso)

    val doc = try {
        val cached = cacheMetasProyectadasPdf[lunesIso]
        if (cached != null && (ahora - cached.first) < CACHE_METAS_PDF_TTL_MS) {
            cached.second
        } else {
            val snap = leerDocMetaOfflineFirst(
                firestore.collection("metas_proyectadas").document(lunesIso),
                forzarFresco = false
            )
            if (snap != null && snap.exists()) {
                cacheMetasProyectadasPdf[lunesIso] = ahora to snap
                firmasMetasSemana.putIfAbsent(lunesIso, firmaDocMetaSemana(snap))
                snap
            } else cacheMetasProyectadasPdf[lunesIso]?.second
        }
    } catch (_: Exception) {
        cacheMetasProyectadasPdf[lunesIso]?.second
    }

    if (doc == null || !doc.exists()) return@withContext emptyMap()

    val factorCrec = (doc.get("factorCrecimientoPct") as? Number)?.toDouble() ?: 8.0
    val factorTemp = (doc.get("factorTemporada") as? Number)?.toDouble() ?: 1.0
    val mult = (1.0 + factorCrec / 100.0) * factorTemp

    val vendedores = doc.get("vendedores") as? List<Map<String, Any?>> ?: emptyList()
    if (vendedores.isEmpty()) return@withContext emptyMap()

    val vendMatch: Map<String, Any?>? = seleccionarUnidadVendedorMetaPdf(
        vendedores = vendedores,
        userId = userId,
        rutasPropias = rutasPropias,
        almacenesPropios = almacenesPropios,
        nombreVendedor = nombreVendedor,
        priorizarRutaSobreUsuario = priorizarRutaSobreUsuario,
        rutaItinerarioRequerida = rutaItinerarioRequerida
    )

    if (vendMatch == null) return@withContext emptyMap()

    val unidadKey = (vendMatch["unidadKey"] as? String).orEmpty().trim()
        .ifBlank { (vendMatch["vendedorUid"] as? String).orEmpty().trim() }
    if (unidadKey.isEmpty()) return@withContext emptyMap()

    val cacheKey = "${lunesIso}_$unidadKey"
    val detalleDoc = try {
        val cachedDet = cacheDetalleClientesMetaRuta[cacheKey]
        if (cachedDet != null && (ahora - cachedDet.first) < CACHE_METAS_PDF_TTL_MS) {
            cachedDet.second
        } else {
            val snap = leerDocMetaOfflineFirst(
                firestore.collection("metas_proyectadas")
                    .document(lunesIso)
                    .collection("vendedores")
                    .document(unidadKey),
                forzarFresco = false
            )
            if (snap != null && snap.exists()) {
                cacheDetalleClientesMetaRuta[cacheKey] = ahora to snap
                snap
            } else cacheDetalleClientesMetaRuta[cacheKey]?.second
        }
    } catch (_: Exception) {
        cacheDetalleClientesMetaRuta[cacheKey]?.second
    }

    if (detalleDoc == null || !detalleDoc.exists()) return@withContext emptyMap()

    val diasRaw = detalleDoc.get("porDiaDetalle") as? List<Map<String, Any?>> ?: emptyList()
    val diaMatch = diasRaw.firstOrNull { d ->
        (d["fechaIso"] as? String).orEmpty().trim() == diaIso
    } ?: diasRaw.firstOrNull { d ->
        normMetaKeyPdf(d["dia"] as? String).take(3) == diaCorto
    } ?: return@withContext emptyMap()

    val clientesRaw = diaMatch["detalleClientes"] as? List<Map<String, Any?>> ?: emptyList()
    val resultado = mutableMapOf<String, MetaClienteProyectadoRuta>()
    for (c in clientesRaw) {
        val cId = (c["clienteId"] as? String).orEmpty().trim()
        if (cId.isEmpty()) continue
        val base = (c["pronosticoBase"] as? Number)?.toDouble() ?: 0.0
        val metaRaw = (c["metaObjetivo"] as? Number)?.toDouble() ?: 0.0
        val metaFinal = if (metaRaw > 0.0) metaRaw else if (base > 0.0) kotlin.math.round(base * mult * 100.0) / 100.0 else 0.0
        resultado[cId] = MetaClienteProyectadoRuta(
            clienteId = cId,
            metaObjetivo = metaFinal,
            pronosticoBase = base,
            probabilidadPct = (c["probabilidadPct"] as? Number)?.toInt() ?: 0,
            estado = (c["estado"] as? String).orEmpty(),
            notaIntro = limpiarNotaIntroGomitasPdf(c["notaIntro"] as? String),
            ticketSiCompraTotal = (c["ticketSiCompraTotal"] as? Number)?.toDouble() ?: 0.0,
            piezasSiCompraTotal = (c["piezasSiCompraTotal"] as? Number)?.toInt() ?: 0
        )
    }
    resultado
}

/**
 * Lectura instantánea (0 ms, solo RAM) del detalle de metas por cliente si ya está en caché.
 * Permite pintar la UI al instante sin esperar red y solo actualizar en segundo plano si faltaba.
 */
@Suppress("UNCHECKED_CAST")
internal fun obtenerMetasDetalleClientesDiaDesdeCache(
    fechaMs: Long,
    userId: String? = null,
    rutasPropias: List<String> = emptyList(),
    almacenesPropios: List<String> = emptyList(),
    nombreVendedor: String? = null,
    priorizarRutaSobreUsuario: Boolean = false,
    rutaItinerarioRequerida: List<String> = emptyList()
): Map<String, MetaClienteProyectadoRuta>? {
    val (lunesIso, diaIso, diaCorto) = calcularFechasIsoMxPdf(fechaMs)
    val ahora = System.currentTimeMillis()
    val cachedParent = cacheMetasProyectadasPdf[lunesIso] ?: return null
    if ((ahora - cachedParent.first) >= CACHE_METAS_PDF_TTL_MS) return null
    val doc = cachedParent.second
    if (!doc.exists()) return null

    val factorCrec = (doc.get("factorCrecimientoPct") as? Number)?.toDouble() ?: 8.0
    val factorTemp = (doc.get("factorTemporada") as? Number)?.toDouble() ?: 1.0
    val mult = (1.0 + factorCrec / 100.0) * factorTemp

    val vendedores = doc.get("vendedores") as? List<Map<String, Any?>> ?: return null
    val vendMatch: Map<String, Any?> = seleccionarUnidadVendedorMetaPdf(
        vendedores = vendedores,
        userId = userId,
        rutasPropias = rutasPropias,
        almacenesPropios = almacenesPropios,
        nombreVendedor = nombreVendedor,
        priorizarRutaSobreUsuario = priorizarRutaSobreUsuario,
        rutaItinerarioRequerida = rutaItinerarioRequerida
    ) ?: return null

    val unidadKey = (vendMatch["unidadKey"] as? String).orEmpty().trim()
        .ifBlank { (vendMatch["vendedorUid"] as? String).orEmpty().trim() }
    if (unidadKey.isEmpty()) return null

    val cachedDet = cacheDetalleClientesMetaRuta["${lunesIso}_$unidadKey"] ?: return null
    if ((ahora - cachedDet.first) >= CACHE_METAS_PDF_TTL_MS) return null
    val detalleDoc = cachedDet.second
    if (!detalleDoc.exists()) return null

    val diasRaw = detalleDoc.get("porDiaDetalle") as? List<Map<String, Any?>> ?: return emptyMap()
    val diaMatch = diasRaw.firstOrNull { d ->
        (d["fechaIso"] as? String).orEmpty().trim() == diaIso
    } ?: diasRaw.firstOrNull { d ->
        normMetaKeyPdf(d["dia"] as? String).take(3) == diaCorto
    } ?: return emptyMap()

    val clientesRaw = diaMatch["detalleClientes"] as? List<Map<String, Any?>> ?: emptyList()
    val resultado = mutableMapOf<String, MetaClienteProyectadoRuta>()
    for (c in clientesRaw) {
        val cId = (c["clienteId"] as? String).orEmpty().trim()
        if (cId.isEmpty()) continue
        val base = (c["pronosticoBase"] as? Number)?.toDouble() ?: 0.0
        val metaRaw = (c["metaObjetivo"] as? Number)?.toDouble() ?: 0.0
        val metaFinal = if (metaRaw > 0.0) metaRaw else if (base > 0.0) kotlin.math.round(base * mult * 100.0) / 100.0 else 0.0
        resultado[cId] = MetaClienteProyectadoRuta(
            clienteId = cId,
            metaObjetivo = metaFinal,
            pronosticoBase = base,
            probabilidadPct = (c["probabilidadPct"] as? Number)?.toInt() ?: 0,
            estado = (c["estado"] as? String).orEmpty(),
            notaIntro = limpiarNotaIntroGomitasPdf(c["notaIntro"] as? String),
            ticketSiCompraTotal = (c["ticketSiCompraTotal"] as? Number)?.toDouble() ?: 0.0,
            piezasSiCompraTotal = (c["piezasSiCompraTotal"] as? Number)?.toInt() ?: 0
        )
    }
    return resultado
}

internal data class RutaHistoricaResuelta(
    val rutaId: String,
    val rutaNombre: String,
    val almacenId: String = "",
    val rutaEspejoId: String? = null
)

/**
 * Resuelve la ruta REAL que trabajó un vendedor/supervisor en un día pasado (o en la semana ya cerrada si hoy es domingo),
 * respetando sus cambios posteriores de ruta (100% offline-first):
 * 1) Prioridad máxima: ventas/visitas reales levantadas por `uid` ese mismo día (en Room o pre-cargadas).
 * 2) Respaldo: snapshot congelado de `metas_proyectadas/{lunesIso}` de esa semana para `uid`.
 * Para hoy (Lun–Sáb) o fechas futuras regresa `null` para usar la asignación vigente.
 */
@Suppress("UNCHECKED_CAST")
internal suspend fun resolverRutaHistoricaVendedorEnFecha(
    context: Context?,
    uid: String,
    fechaMs: Long,
    ventasPreCargadas: List<VentaEntity>? = null,
    permitirEnDomingoSemanaActual: Boolean = false
): RutaHistoricaResuelta? = withContext(Dispatchers.IO) {
    val cleanUid = uid.trim()
    if (cleanUid.isEmpty()) return@withContext null

    val ahoraMs = com.gruposanangel.delivery.utilidades.TimeManager.getHoraReal()
        .takeIf { it > 1704067200000L } ?: System.currentTimeMillis()
    val calHoy = Calendar.getInstance().apply {
        timeInMillis = ahoraMs
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }
    val hoyMedianoche = calHoy.timeInMillis
    val esDomingoHoy = calHoy.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY
    val esFechaPasada = fechaMs < hoyMedianoche

    if (!esFechaPasada && !(permitirEnDomingoSemanaActual && esDomingoHoy)) {
        return@withContext null
    }

    val calDia = Calendar.getInstance().apply {
        timeInMillis = fechaMs
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }
    val diaIni = calDia.timeInMillis
    val diaFin = diaIni + 86_399_999L

    val appDb = context?.let { AppDatabase.getDatabase(it) }
    val rutasLocal = try { appDb?.rutaDao()?.obtenerRutasFlow()?.first().orEmpty() } catch (_: Exception) { emptyList() }

    fun resolverParRuta(rawId: String?, rawNom: String?): Pair<String, String> {
        val idT = rawId.orEmpty().trim()
        val nomT = rawNom.orEmpty().trim()
        val matchRoom = rutasLocal.firstOrNull { r ->
            (idT.isNotEmpty() && (r.id.equals(idT, ignoreCase = true) || r.nombre.equals(idT, ignoreCase = true))) ||
                (nomT.isNotEmpty() && (r.nombre.equals(nomT, ignoreCase = true) || r.id.equals(nomT, ignoreCase = true)))
        }
        val finalId = matchRoom?.id?.takeIf { it.isNotBlank() } ?: idT.ifBlank { nomT }
        val finalNom = matchRoom?.nombre?.takeIf { it.isNotBlank() } ?: nomT.ifBlank { idT }
        return finalId to finalNom
    }

    // 1) Ventas reales levantadas por este vendedor ese día
    val ventasDiaUsuario: List<VentaEntity> = if (ventasPreCargadas != null) {
        ventasPreCargadas.filter { v ->
            v.vendedorId.trim() == cleanUid &&
                v.fecha in diaIni..diaFin &&
                !v.estado.equals("CANCELADA", ignoreCase = true)
        }
    } else if (appDb != null) {
        try {
            appDb.VentaDao().obtenerVentasPorPeriodo(cleanUid, diaIni, diaFin)
                .filter { !it.estado.equals("CANCELADA", ignoreCase = true) }
        } catch (_: Exception) { emptyList() }
    } else emptyList()

    val ventaRutaDominante = ventasDiaUsuario
        .filter { !it.rutaNombre.isNullOrBlank() || !it.rutaId.isNullOrBlank() }
        .groupBy { normMetaKeyPdf(it.rutaNombre?.ifBlank { it.rutaId }) }
        .maxByOrNull { it.value.size }
        ?.value
        ?.firstOrNull()

    // 2) Leer snapshot de metas_proyectadas/{lunesIso} (offline-first + caché RAM)
    val (lunesIso, _, _) = calcularFechasIsoMxPdf(fechaMs)
    val docMeta = try {
        val cached = cacheMetasProyectadasPdf[lunesIso]
        if (cached != null && (System.currentTimeMillis() - cached.first) < CACHE_METAS_PDF_TTL_MS) {
            cached.second
        } else {
            asegurarListenerMetaSemana(lunesIso)
            val snap = leerDocMetaOfflineFirst(
                FirebaseFirestore.getInstance().collection("metas_proyectadas").document(lunesIso),
                forzarFresco = false
            )
            if (snap != null && snap.exists()) {
                cacheMetasProyectadasPdf[lunesIso] = System.currentTimeMillis() to snap
                snap
            } else cacheMetasProyectadasPdf[lunesIso]?.second
        }
    } catch (_: Exception) {
        cacheMetasProyectadasPdf[lunesIso]?.second
    }

    val vendedoresMeta = docMeta?.get("vendedores") as? List<Map<String, Any?>> ?: emptyList()
    val metaPorUid = vendedoresMeta.filter { (it["vendedorUid"] as? String).orEmpty().trim() == cleanUid }

    if (ventaRutaDominante != null) {
        val (rId, rNom) = resolverParRuta(ventaRutaDominante.rutaId, ventaRutaDominante.rutaNombre)
        val alm = ventaRutaDominante.almacenId.orEmpty().trim()
        val claveR = normMetaKeyPdf(rNom)
        val claveId = normMetaKeyPdf(rId)
        val metaMatch = metaPorUid.firstOrNull { m ->
            val mrId = normMetaKeyPdf(m["rutaId"] as? String)
            val mrNom = normMetaKeyPdf((m["rutaNombre"] as? String).orEmpty().substringBefore("("))
            (claveR.isNotEmpty() && (mrNom == claveR || mrId == claveR)) ||
                (claveId.isNotEmpty() && (mrId == claveId || mrNom == claveId))
        } ?: vendedoresMeta.firstOrNull { m ->
            val mrId = normMetaKeyPdf(m["rutaId"] as? String)
            val mrNom = normMetaKeyPdf((m["rutaNombre"] as? String).orEmpty().substringBefore("("))
            (claveR.isNotEmpty() && (mrNom == claveR || mrId == claveR)) ||
                (claveId.isNotEmpty() && (mrId == claveId || mrNom == claveId))
        }
        val espejo = if (metaMatch?.get("esRutaEspejo") == true) {
            (metaMatch["rutaItinerarioNombre"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        } else null
        val almFinal = alm.ifBlank { (metaMatch?.get("almacenId") as? String).orEmpty().trim() }
        return@withContext RutaHistoricaResuelta(
            rutaId = rId,
            rutaNombre = rNom,
            almacenId = almFinal,
            rutaEspejoId = espejo
        )
    }

    val metaUnica = metaPorUid.singleOrNull() ?: metaPorUid.firstOrNull()
    if (metaUnica != null) {
        val rNomClean = (metaUnica["rutaNombre"] as? String).orEmpty().substringBefore(" (Espejo").trim()
        val rIdRaw = (metaUnica["rutaId"] as? String).orEmpty().trim()
        val (rId, rNom) = resolverParRuta(rIdRaw, rNomClean)
        val alm = (metaUnica["almacenId"] as? String).orEmpty().trim()
        val espejo = if (metaUnica["esRutaEspejo"] == true) {
            (metaUnica["rutaItinerarioNombre"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        } else null
        if (rNom.isNotBlank() || rId.isNotBlank()) {
            return@withContext RutaHistoricaResuelta(
                rutaId = rId,
                rutaNombre = rNom,
                almacenId = alm,
                rutaEspejoId = espejo
            )
        }
    }

    null
}

/**
 * Construye el contexto completo de cumplimiento del itinerario del día (estándar Semana A / B + Todas)
 * en modo LOCAL-FIRST (lee directo de Room en milisegundos y solo consulta Firestore en lote si falta algo).
 * Se reutiliza tanto desde ESTADÍSTICAS ("VER PDF" por día) como desde CIERRE DEL DÍA.
 */
suspend fun construirContextoItinerarioDia(
    context: Context,
    rutaNombre: String,
    fechaMs: Long,
    ventasEntities: List<VentaEntity>,
    ventaRepository: VentaRepository,
    userId: String? = null
): Pair<List<VentaReporteItem>, ContextoItinerarioDiaPdf> = withContext(Dispatchers.IO) {
    val appDb = AppDatabase.getDatabase(context)
    val repoRuta = RepositoryRuta(appDb.rutaDao(), appDb.clienteDao(), appDb.itinerarioDao())
    val firestore = FirebaseFirestore.getInstance()
    val ahoraMs = System.currentTimeMillis()
    val ahoraRealMs = com.gruposanangel.delivery.utilidades.TimeManager.getHoraReal()
        .takeIf { it > 1704067200000L } ?: ahoraMs
    val hoyMedianocheMs = Calendar.getInstance().apply {
        timeInMillis = ahoraRealMs
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val esFechaPasada = fechaMs < hoyMedianocheMs

    // 1. Resolver rutas candidatas LOCAL-FIRST (Room + caché en memoria; Firestore solo si falta)
    val rutasCandidatas = mutableListOf<String>()
    val rutasPropiasMeta = mutableListOf<String>()
    val almacenesPropiosMeta = mutableListOf<String>()
    var nombreVendedorMeta: String? = null
    var rIdDoc: String? = null
    var rEspejo: String? = null
    var rutaResueltaRemota = false

    fun extraerDocOString(raw: Any?): String? = when (raw) {
        is com.google.firebase.firestore.DocumentReference -> raw.id.trim().takeIf { it.isNotEmpty() }
        is String -> raw.trim().takeIf { it.isNotEmpty() }
        else -> null
    }

    // 🕰️ Si es día pasado, respetar la ruta REAL en la que estuvo ese día (por parámetro, ventas o snapshot)
    val rutaHistoricaDia = if (esFechaPasada && !userId.isNullOrBlank()) {
        resolverRutaHistoricaVendedorEnFecha(
            context = context,
            uid = userId,
            fechaMs = fechaMs,
            ventasPreCargadas = ventasEntities
        )
    } else null

    val usarRutaHistorica = esFechaPasada && (rutaNombre.isNotBlank() || rutaHistoricaDia != null)

    if (!userId.isNullOrBlank()) {
        val uLocal = try { appDb.usuarioDao().obtenerPorId(userId) } catch (_: Exception) { null }
        if (uLocal != null) {
            uLocal.nombre.takeIf { it.isNotBlank() }?.let { nombreVendedorMeta = it }
            if (!usarRutaHistorica) {
                uLocal.ultimoAlmacenId?.takeIf { it.isNotBlank() }?.let { almacenesPropiosMeta.add(it) }
                uLocal.ultimoAlmacenNombre?.takeIf { it.isNotBlank() }?.let { almacenesPropiosMeta.add(it) }
            }
        }
        if (usarRutaHistorica) {
            if (rutaHistoricaDia != null) {
                rutaHistoricaDia.rutaEspejoId?.takeIf { it.isNotBlank() }?.let { rutasCandidatas.add(it); rEspejo = it }
                if (rutaHistoricaDia.rutaNombre.isNotBlank()) {
                    rutasCandidatas.add(rutaHistoricaDia.rutaNombre)
                    rutasPropiasMeta.add(rutaHistoricaDia.rutaNombre)
                }
                if (rutaHistoricaDia.rutaId.isNotBlank()) {
                    rutasCandidatas.add(rutaHistoricaDia.rutaId)
                    rutasPropiasMeta.add(rutaHistoricaDia.rutaId)
                    rIdDoc = rutaHistoricaDia.rutaId
                }
                if (rutaHistoricaDia.almacenId.isNotBlank()) {
                    almacenesPropiosMeta.add(rutaHistoricaDia.almacenId)
                }
            }
            if (rutaNombre.isNotBlank()) {
                rutasCandidatas.add(0, rutaNombre)
                rutasPropiasMeta.add(0, rutaNombre)
            }
            // Dejar rutaResueltaRemota = false para que si falta rutaEspejo de la ruta histórica se resuelva por nombre
        } else if (uLocal != null && (!uLocal.ultimaRutaNombre.isNullOrBlank() || !uLocal.ultimaRutaId.isNullOrBlank())) {
            uLocal.rutaEspejoId?.takeIf { it.isNotBlank() }?.let { rutasCandidatas.add(it); rEspejo = it }
            uLocal.ultimaRutaNombre?.takeIf { it.isNotBlank() }?.let { rutasCandidatas.add(it); rutasPropiasMeta.add(it) }
            uLocal.ultimaRutaId?.takeIf { it.isNotBlank() }?.let { rutasCandidatas.add(it); rutasPropiasMeta.add(it); rIdDoc = it }
            rutaResueltaRemota = true
        } else {
            val cachedUser = cacheRutaUsuarioPdf[userId]?.takeIf { (ahoraMs - it.timestampMs) < CACHE_PDF_TTL_MS }
            if (cachedUser != null) {
                rutasCandidatas.addAll(cachedUser.rutasCandidatas)
                rIdDoc = cachedUser.rIdDoc
                rEspejo = cachedUser.rEspejo
                rutaResueltaRemota = true
            } else {
                // Solo 1 consulta remota por sesión si este vendedor no estaba en Room local
                try {
                    val uDoc = firestore.collection("users").document(userId).get().await()
                    if (uDoc.exists()) {
                        var rutaRef: com.google.firebase.firestore.DocumentReference? = when (val raw = uDoc.get("rutaAsignada")) {
                            is com.google.firebase.firestore.DocumentReference -> raw
                            is String -> raw.trim().takeIf { it.isNotEmpty() }?.let { firestore.collection("rutas").document(it) }
                            else -> null
                        }
                        @Suppress("UNCHECKED_CAST")
                        val cob = uDoc.get("coberturaActiva") as? Map<String, Any>
                        val exp = (cob?.get("expiracion") as? com.google.firebase.Timestamp)?.toDate()?.time ?: 0L
                        if (cob != null && ahoraMs < exp) {
                            when (val cobRuta = cob["rutaId"]) {
                                is com.google.firebase.firestore.DocumentReference -> rutaRef = cobRuta
                                is String -> cobRuta.trim().takeIf { it.isNotEmpty() }?.let { rutaRef = firestore.collection("rutas").document(it) }
                            }
                        }
                        val rSnap = try { rutaRef?.get()?.await() } catch (_: Exception) { null }
                        if (rSnap != null && rSnap.exists()) {
                            val cands = mutableListOf<String>()
                            rIdDoc = rSnap.id
                            val espejoRemoto = extraerDocOString(rSnap.get("rutaClientesId"))
                                ?: extraerDocOString(rSnap.get("rutaEspejoId"))
                            if (espejoRemoto != null) {
                                rEspejo = espejoRemoto
                                cands.add(espejoRemoto)
                            }
                            rSnap.getString("nombre")?.takeIf { it.isNotBlank() }?.let { cands.add(it) }
                            cands.add(rSnap.id)
                            rutasCandidatas.addAll(cands)
                            cacheRutaUsuarioPdf[userId] = RutaResueltaCachePdf(cands, rIdDoc, rEspejo, ahoraMs)
                            rutaResueltaRemota = true
                        }
                    }
                } catch (_: Exception) { }
            }
        }
    }
    if (rutaNombre.isNotBlank()) rutasCandidatas.add(rutaNombre)

    // Mapa de nombres legibles de rutas desde Room (0 ms)
    val rutasLocal = try { appDb.rutaDao().obtenerRutasFlow().first() } catch (_: Exception) { emptyList() }
    val rutaBaseBuscar = rutaNombre.trim().ifBlank { rutasCandidatas.firstOrNull().orEmpty() }
    val rutaEnRoom = rutasLocal.firstOrNull {
        it.nombre.equals(rutaBaseBuscar, ignoreCase = true) || it.id.equals(rutaBaseBuscar, ignoreCase = true)
    }
    if (rutaEnRoom != null) {
        if (rIdDoc.isNullOrBlank()) rIdDoc = rutaEnRoom.id
        rutasCandidatas.add(rutaEnRoom.nombre)
        rutasCandidatas.add(rutaEnRoom.id)
    }

    // Solo consultar doc de ruta en Firestore si todavía no se resolvió rutaEspejo/rutaClientesId
    if (!rutaResueltaRemota && rEspejo.isNullOrBlank() && rutaBaseBuscar.isNotBlank()) {
        val keyRuta = normClaveRutaPdf(rutaBaseBuscar)
        val cachedRuta = cacheRutaNombrePdf[keyRuta]?.takeIf { (ahoraMs - it.timestampMs) < CACHE_PDF_TTL_MS }
        if (cachedRuta != null) {
            if (cachedRuta.rEspejo != null) {
                rEspejo = cachedRuta.rEspejo
                rutasCandidatas.add(0, cachedRuta.rEspejo)
            }
            if (cachedRuta.rIdDoc != null) rIdDoc = cachedRuta.rIdDoc
            rutasCandidatas.addAll(cachedRuta.rutasCandidatas)
        } else {
            try {
                var rDoc = firestore.collection("rutas")
                    .whereEqualTo("nombre", rutaBaseBuscar)
                    .get().await().documents.firstOrNull()
                if (rDoc == null) {
                    val direct = firestore.collection("rutas").document(rutaBaseBuscar).get().await()
                    if (direct.exists()) rDoc = direct
                }
                val cands = mutableListOf<String>()
                if (rDoc != null) {
                    rIdDoc = rDoc.id
                    val espejoRemoto = extraerDocOString(rDoc.get("rutaClientesId"))
                        ?: extraerDocOString(rDoc.get("rutaEspejoId"))
                    if (espejoRemoto != null) {
                        rEspejo = espejoRemoto
                        rutasCandidatas.add(0, espejoRemoto)
                        cands.add(espejoRemoto)
                    }
                    rDoc.getString("nombre")?.takeIf { it.isNotBlank() }?.let { rutasCandidatas.add(it); cands.add(it) }
                    rutasCandidatas.add(rDoc.id)
                    cands.add(rDoc.id)
                }
                cacheRutaNombrePdf[keyRuta] = RutaResueltaCachePdf(cands, rIdDoc, rEspejo, ahoraMs)
            } catch (_: Exception) { }
        }
    }

    val mapaRutas = buildMap {
        rutasLocal.forEach { r ->
            val nom = r.nombre.trim().ifBlank { r.id.trim() }
            if (nom.isNotEmpty()) {
                put(normClaveRutaPdf(r.id), nom)
                put(normClaveRutaPdf(r.nombre), nom)
            }
        }
        if (rutaNombre.isNotBlank()) put(normClaveRutaPdf(rutaNombre), rutaNombre.trim())
        if (!rIdDoc.isNullOrBlank() && rutaNombre.isNotBlank()) put(normClaveRutaPdf(rIdDoc), rutaNombre.trim())
    }

    // 2. Calcular día de la semana y Semana A / B (referencia Lunes 06-Ene-2025 = Semana A)
    val calDia = Calendar.getInstance().apply { timeInMillis = fechaMs }
    val (diaNom, diaLargo) = when (calDia.get(Calendar.DAY_OF_WEEK)) {
        Calendar.MONDAY -> "Lun" to "Lunes"
        Calendar.TUESDAY -> "Mar" to "Martes"
        Calendar.WEDNESDAY -> "Mie" to "Miércoles"
        Calendar.THURSDAY -> "Jue" to "Jueves"
        Calendar.FRIDAY -> "Vie" to "Viernes"
        Calendar.SATURDAY -> "Sab" to "Sábado"
        else -> "Dom" to "Domingo"
    }
    val refUtcMs = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(2025, Calendar.JANUARY, 6, 0, 0, 0)
    }.timeInMillis
    fun diasDesdeRefPdf(ms: Long): Long {
        val cLoc = Calendar.getInstance().apply { timeInMillis = ms }
        val cUtc = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(cLoc.get(Calendar.YEAR), cLoc.get(Calendar.MONTH), cLoc.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
        }
        return Math.floorDiv(cUtc.timeInMillis - refUtcMs, 86_400_000L)
    }
    val semanas = Math.floorDiv(diasDesdeRefPdf(fechaMs), 7L)
    val cicloCal = if (Math.floorMod(semanas, 2L) == 0L) "A" else "B"

    // 🔄 Respetar cambio temporal de itinerario del día (Supervisor / CEO / Gerente en Modo Ruta)
    val overrideDia = if (!userId.isNullOrBlank()) {
        try {
            com.gruposanangel.delivery.data.ItinerarioDiaOverrideManager.obtenerOverrideParaFecha(context, userId, fechaMs)
        } catch (_: Exception) {
            null
        }
    } else null

    val diaEfectivo = overrideDia?.dia?.ifBlank { diaNom } ?: diaNom
    val ciclo = overrideDia?.ciclo?.ifBlank { cicloCal } ?: cicloCal
    val diaLargoEfectivo = when (diaEfectivo) {
        "Lun" -> "Lunes"
        "Mar" -> "Martes"
        "Mie" -> "Miércoles"
        "Jue" -> "Jueves"
        "Vie" -> "Viernes"
        "Sab" -> "Sábado"
        "Dom" -> "Domingo"
        else -> diaLargo
    }
    val rutasParaItinerario = if (overrideDia != null && overrideDia.rutasCandidatas().isNotEmpty()) {
        overrideDia.rutasCandidatas()
    } else {
        rutasCandidatas
    }
    val etiquetaDiaCiclo = if (overrideDia != null) {
        "${overrideDia.rutaNombre} • $diaLargoEfectivo • Semana $ciclo"
    } else {
        "$diaLargo • Semana $ciclo"
    }

    // 3. Cargar TODOS los itinerarios LOCAL-FIRST desde Room (~3 ms) y resolver itinerarioDia en memoria (0 ms)
    val itinerariosRoomRaw = try { appDb.itinerarioDao().obtenerTodos() } catch (_: Exception) { emptyList() }
    val todosItinerarios = if (itinerariosRoomRaw.isNotEmpty()) {
        parsearItinerariosDesdeRoomPdf(itinerariosRoomRaw)
    } else {
        try { repoRuta.obtenerTodosLosItinerarios() } catch (_: Exception) { emptyList() }
    }

    val itinerarioDia = resolverItinerarioDiaEnMemoriaPdf(todosItinerarios, rutasParaItinerario, diaEfectivo, ciclo)
        ?: try { repoRuta.obtenerItinerarioParaDia(rutasParaItinerario, diaEfectivo, ciclo) } catch (_: Exception) { null }

    val itinerariosPorCliente = mutableMapOf<String, MutableList<Itinerario>>()
    todosItinerarios.filter { it.activo }.forEach { iti ->
        iti.clientesOrdenados.forEach { ord ->
            if (ord.clienteId.isNotBlank()) {
                itinerariosPorCliente.getOrPut(ord.clienteId) { mutableListOf() }.add(iti)
            }
        }
    }

    val clientesLocal = try { repoRuta.obtenerTodosLosClientesLocal() } catch (_: Exception) { emptyList() }
    val mapaClientesLocal = clientesLocal.associateBy { it.id }

    val clavesRutaAuditadaNorm = (rutasCandidatas + rutasParaItinerario + listOfNotNull(rIdDoc, rEspejo, itinerarioDia?.rutaId))
        .map { normClaveRutaPdf(it) }
        .filter { it.isNotEmpty() }
        .toSet()

    // 4. Solo para los clientes que NO estén en Room, bajarlos en LOTES de 30 (1 query en lugar de 30)
    val idsNecesariosRemoto = buildList {
        val vistos = mutableSetOf<String>()
        ventasEntities.forEach { v ->
            if (v.clienteId.isNotBlank() && v.clienteId !in mapaClientesLocal && vistos.add(v.clienteId)) add(v.clienteId)
        }
        itinerarioDia?.clientesOrdenados?.forEach { ord ->
            if (ord.clienteId.isNotBlank() && ord.clienteId !in mapaClientesLocal && vistos.add(ord.clienteId)) add(ord.clienteId)
        }
    }

    val remotosMap: Map<String, ClienteRemotoResumenPdf> = if (idsNecesariosRemoto.isNotEmpty()) {
        coroutineScope {
            idsNecesariosRemoto.chunked(30).map { chunk ->
                async {
                    try {
                        val snap = firestore.collection("clientes")
                            .whereIn(com.google.firebase.firestore.FieldPath.documentId(), chunk)
                            .get().await()
                        snap.documents.map { doc ->
                            val rRaw = doc.get("rutaId") ?: doc.get("rutaRef") ?: doc.get("ruta")
                            val rStr = when (rRaw) {
                                is DocumentReference -> rRaw.id
                                is String -> rRaw.takeIf { it.isNotBlank() }
                                else -> null
                            }
                            val itisRaw = (doc.get("itinerarios") as? List<*>)
                                ?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }
                                .orEmpty()
                            doc.id to ClienteRemotoResumenPdf(
                                nombreNegocio = doc.getString("nombreNegocio"),
                                nombreDueno = doc.getString("nombreDueno"),
                                activo = doc.getBoolean("activo") ?: true,
                                rutaId = rStr,
                                itinerarios = itisRaw,
                                fechaDeCreacion = doc.getTimestamp("fechaDeCreacion")?.toDate()?.time
                            )
                        }
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            }.awaitAll().flatten().toMap()
        }
    } else emptyMap()

    // 5. Determinar clientes activos programados hoy
    val clientesProgramadosActivos = if (itinerarioDia != null && itinerarioDia.clientesOrdenados.isNotEmpty()) {
        itinerarioDia.clientesOrdenados
            .distinctBy { it.clienteId }
            .filter { ord ->
                if (ord.clienteId.isBlank()) return@filter false
                val local = mapaClientesLocal[ord.clienteId]
                val remoto = remotosMap[ord.clienteId]
                when {
                    local != null -> local.activo
                    remoto != null -> remoto.activo
                    else -> true
                }
            }
            .sortedBy { it.ordenVisita }
    } else emptyList()

    val idsProgramados = clientesProgramadosActivos.map { it.clienteId }.toSet()

    // Helper para determinar ruta, itinerarios y si es de otra ruta
    fun resolverOrigen(cid: String): Triple<String?, List<String>, Boolean> {
        val local = mapaClientesLocal[cid]
        val remoto = remotosMap[cid]
        val rutaRaw = local?.rutaId?.takeIf { it.isNotBlank() } ?: remoto?.rutaId
        val itisRaw = local?.itinerarios.orEmpty().ifEmpty { remoto?.itinerarios.orEmpty() }
        val itisObj = itinerariosPorCliente[cid].orEmpty()

        val etiquetas = linkedSetOf<String>()
        val clavesRutasEnItis = mutableSetOf<String>()

        itisObj.forEach { iti ->
            val lbl = formatearItinerarioObjPdf(iti, mapaRutas)
            if (lbl.isNotBlank()) etiquetas.add(lbl)
            val rSrc = iti.rutaId.ifBlank { iti.id.substringBefore("_", "") }
            normClaveRutaPdf(rSrc).takeIf { it.isNotEmpty() }?.let { clavesRutasEnItis.add(it) }
        }
        val idsObjNorm = itisObj.map { it.id.trim().lowercase() }.toSet()
        itisRaw.forEach { rawId ->
            val limpio = rawId.trim()
            if (limpio.isNotEmpty() && limpio.lowercase() !in idsObjNorm) {
                val lbl = formatearItinerarioIdPdf(limpio, mapaRutas)
                if (lbl.isNotBlank()) etiquetas.add(lbl)
                val parts = limpio.split("_").filter { it.isNotBlank() }
                if (parts.size >= 3) {
                    normClaveRutaPdf(parts.dropLast(2).joinToString(" "))
                        .takeIf { it.isNotEmpty() }?.let { clavesRutasEnItis.add(it) }
                }
            }
        }

        val rutaInferida = rutaRaw
            ?: itisObj.firstOrNull()?.let { it.rutaId.ifBlank { it.id.substringBefore("_", "") } }
            ?: itisRaw.firstOrNull()?.let { rawId ->
                val parts = rawId.trim().split("_").filter { it.isNotBlank() }
                if (parts.size >= 3) parts.dropLast(2).joinToString(" ") else null
            }

        val rutaLegible = rutaInferida?.let { formatearRutaLegiblePdf(it, mapaRutas) }?.takeIf { it.isNotBlank() }
        val claveRutaCliente = normClaveRutaPdf(rutaRaw)
        val esDeOtraRuta = when {
            claveRutaCliente.isNotEmpty() -> claveRutaCliente !in clavesRutaAuditadaNorm
            clavesRutasEnItis.isNotEmpty() -> clavesRutasEnItis.none { it in clavesRutaAuditadaNorm }
            else -> false
        }

        return Triple(rutaLegible, etiquetas.toList(), esDeOtraRuta)
    }

    // 5B. Historial inteligente de últimas 6 visitas programadas anteriores — 100% LOCAL-FIRST DESDE ROOM (~15 ms)
    // MasterSyncWorker ya mantiene 90 días de ventas locales en Room (6 quincenas = 84 días <= 90 días).
    // Si se consulta una fecha pasada cuya 6ª visita quincenal queda antes del corte de 90 días de Room,
    // descarga solo ese pequeño tramo faltante en 1 sola consulta cacheada 5 min (y si no hay red, nunca fabrica $0).
    val dayMs = 86_400_000L
    val inicioDiaMs = Calendar.getInstance().apply {
        timeInMillis = fechaMs
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val finDiaMs = inicioDiaMs + dayMs - 1L
    val ventanaHistInicioMs = inicioDiaMs - 110L * dayMs
    val ventanaPostFinMs = kotlin.math.min(ahoraMs, finDiaMs + 4L * dayMs)
    val inicioDiaIndex = diasDesdeRefPdf(inicioDiaMs)

    val idsClientesAnalisis = buildSet {
        ventasEntities.forEach { v -> if (v.clienteId.isNotBlank()) add(v.clienteId) }
        clientesProgramadosActivos.forEach { ord -> if (ord.clienteId.isNotBlank()) add(ord.clienteId) }
    }

    fun normalizarDiaCortoPdf(raw: String): String {
        val clean = raw.trim().lowercase()
            .replace("á", "a").replace("é", "e").replace("í", "i").replace("ó", "o").replace("ú", "u")
        return when {
            clean.startsWith("lun") -> "lun"
            clean.startsWith("mar") -> "mar"
            clean.startsWith("mie") -> "mie"
            clean.startsWith("jue") -> "jue"
            clean.startsWith("vie") -> "vie"
            clean.startsWith("sab") -> "sab"
            clean.startsWith("dom") -> "dom"
            else -> ""
        }
    }

    fun etiquetaDiaCortoDeMs(ms: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = ms }
        return when (c.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> "Lun"
            Calendar.TUESDAY -> "Mar"
            Calendar.WEDNESDAY -> "Mié"
            Calendar.THURSDAY -> "Jue"
            Calendar.FRIDAY -> "Vie"
            Calendar.SATURDAY -> "Sáb"
            else -> "Dom"
        }
    }

    fun normalizarFrecuenciaPdf(raw: String): String {
        val clean = raw.trim().uppercase()
        return when {
            clean.isBlank() || clean == "TODAS" || clean == "SEMANAL" || clean == "AMBAS" -> "TODAS"
            clean == "A" || clean == "SEMANA A" || clean == "PAR" -> "A"
            clean == "B" || clean == "SEMANA B" || clean == "NON" || clean == "IMPAR" -> "B"
            else -> "TODAS"
        }
    }

    // Fuente de verdad: itinerarios activos; solo usa cliente.itinerarios si no aparece en ningún itinerario activo
    fun extraerReglasItinCliente(cid: String): List<Pair<String, String>> {
        val reglas = linkedSetOf<Pair<String, String>>()
        val activos = itinerariosPorCliente[cid].orEmpty()
        if (activos.isNotEmpty()) {
            activos.forEach { iti ->
                val d = normalizarDiaCortoPdf(iti.diaSemana)
                if (d.isNotEmpty()) {
                    reglas.add(d to normalizarFrecuenciaPdf(iti.frecuencia))
                }
            }
        } else {
            val rawList = mapaClientesLocal[cid]?.itinerarios.orEmpty()
                .ifEmpty { remotosMap[cid]?.itinerarios.orEmpty() }
            rawList.forEach { rawId ->
                val parts = rawId.trim().split("_").filter { it.isNotBlank() }
                if (parts.size >= 3) {
                    val d = normalizarDiaCortoPdf(parts[parts.size - 2])
                    if (d.isNotEmpty()) {
                        reglas.add(d to normalizarFrecuenciaPdf(parts.last()))
                    }
                }
            }
        }
        return reglas.toList()
    }

    val reglasPorCliente = idsClientesAnalisis.associateWith { extraerReglasItinCliente(it) }
    val hayQuincenales = reglasPorCliente.values.any { reglas -> reglas.any { it.second == "A" || it.second == "B" } }
    val fechaMinNecesariaMs = inicioDiaMs - (if (hayQuincenales) 88L else 46L) * dayMs

    data class VentaHistSimplePdf(val id: String, val clienteId: String, val fechaMs: Long, val total: Double)

    val registrosHistPorCliente = mutableMapOf<String, MutableList<VentaHistSimplePdf>>()
    val vistosHistIds = mutableSetOf<String>()
    var totalLocalesPrevias = 0
    var minFechaLocalMs: Long? = null

    // 1) Room local (instantáneo y 100% offline)
    try {
        val localesHist = appDb.VentaDao().obtenerTodasVentasPorPeriodo(ventanaHistInicioMs, ventanaPostFinMs)
        localesHist.forEach { v ->
            val curMin = minFechaLocalMs
            if (v.fecha > 0L && (curMin == null || v.fecha < curMin)) {
                minFechaLocalMs = v.fecha
            }
            if (v.fecha < inicioDiaMs) totalLocalesPrevias++
            if (v.clienteId in idsClientesAnalisis &&
                !v.estado.equals("CANCELADA", ignoreCase = true) &&
                vistosHistIds.add(v.id)
            ) {
                registrosHistPorCliente.getOrPut(v.clienteId) { mutableListOf() }
                    .add(VentaHistSimplePdf(v.id, v.clienteId, v.fecha, v.total.coerceAtLeast(0.0)))
            }
        }
    } catch (_: Exception) { }

    // 2) Respaldo remoto ÚNICO (1 query por rango, cacheada 5 min) solo si Room está vacío o no alcanza hasta la 6ª visita
    val minLocalVal = minFechaLocalMs
    val faltaHistorialPrevio = totalLocalesPrevias == 0
    val faltaColaAntigua = !faltaHistorialPrevio &&
        minLocalVal != null &&
        minLocalVal > (fechaMinNecesariaMs + 4L * dayMs)
    var fechaCoberturaHistMs = ventanaHistInicioMs

    if ((faltaHistorialPrevio || faltaColaAntigua) && idsClientesAnalisis.isNotEmpty()) {
        val rangoFinRemoto = if (faltaColaAntigua && minLocalVal != null) minLocalVal else ventanaPostFinMs
        val cached = cacheVentasHistRemotoPdf
        var descargaOk = false
        val ventasRemotas = if (cached != null &&
            (ahoraMs - cached.first) < CACHE_PDF_TTL_MS &&
            cached.second <= ventanaHistInicioMs
        ) {
            descargaOk = true
            cached.third
        } else {
            try {
                val snap = firestore.collection("ventas")
                    .whereGreaterThanOrEqualTo("fecha", com.google.firebase.Timestamp(Date(ventanaHistInicioMs)))
                    .whereLessThanOrEqualTo("fecha", com.google.firebase.Timestamp(Date(rangoFinRemoto)))
                    .get().await()
                val lista = snap.documents.map { doc ->
                    VentaHistCachePdf(
                        id = doc.id,
                        clienteId = doc.getString("clienteId") ?: "",
                        fecha = doc.getTimestamp("fecha")?.toDate()?.time ?: 0L,
                        total = ((doc.get("total") as? Number)?.toDouble() ?: 0.0).coerceAtLeast(0.0),
                        estado = doc.getString("estado") ?: "pagada"
                    )
                }
                if (faltaHistorialPrevio) {
                    cacheVentasHistRemotoPdf = Triple(ahoraMs, ventanaHistInicioMs, lista)
                }
                descargaOk = true
                lista
            } catch (_: Exception) {
                emptyList()
            }
        }
        if (!descargaOk && minLocalVal != null) {
            // Sin red para bajar el tramo antiguo: no fabricar $0 antes de la cobertura real de Room
            fechaCoberturaHistMs = minLocalVal - 2L * dayMs
        }
        ventasRemotas.forEach { v ->
            if (v.clienteId in idsClientesAnalisis &&
                !v.estado.equals("CANCELADA", ignoreCase = true) &&
                v.fecha in ventanaHistInicioMs..ventanaPostFinMs &&
                vistosHistIds.add(v.id)
            ) {
                registrosHistPorCliente.getOrPut(v.clienteId) { mutableListOf() }
                    .add(VentaHistSimplePdf(v.id, v.clienteId, v.fecha, v.total))
            }
        }
    }

    // Detectar bloques de sincronización masiva para distinguir clientes creados hoy vs legacy sin fechaDeCreacion
    val conteoBucketCreacion = mapaClientesLocal.values.groupingBy { it.fechaDeCreacion / 120_000L }.eachCount()

    fun diaCortoDeFechaMs(ms: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = ms }
        return when (c.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> "lun"
            Calendar.TUESDAY -> "mar"
            Calendar.WEDNESDAY -> "mie"
            Calendar.THURSDAY -> "jue"
            Calendar.FRIDAY -> "vie"
            Calendar.SATURDAY -> "sab"
            else -> "dom"
        }
    }

    fun cicloABDeFechaMs(ms: Long): String {
        val sem = Math.floorDiv(diasDesdeRefPdf(ms), 7L)
        return if (Math.floorMod(sem, 2L) == 0L) "A" else "B"
    }

    fun medianocheLocalMs(ms: Long): Long {
        return Calendar.getInstance().apply {
            timeInMillis = ms
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    data class ResumenDiaHistPdf(
        var montoTotal: Double = 0.0,
        var huboRegistro: Boolean = false
    )

    data class ResultadoHistorial6Pdf(
        val slots: List<VisitaHistorialSlotPdf>,
        val esCalendarioProgramado: Boolean,
        val compraAnticipadaHoy: Pair<Long, Double>? = null, // (diaMs, monto) si compró 1-3 días antes de hoy
        val compraReposicionHoy: Pair<Long, Double>? = null  // (diaMs, monto) si faltó hoy pero compró 1-3 días después
    )

    fun calcularHistorial6VisitasCliente(cid: String): ResultadoHistorial6Pdf {
        val regs = registrosHistPorCliente[cid].orEmpty()
        val porDiaPrevio = mutableMapOf<Long, ResumenDiaHistPdf>()
        val porDiaPost = mutableMapOf<Long, ResumenDiaHistPdf>()

        regs.forEach { vh ->
            val dMid = medianocheLocalMs(vh.fechaMs)
            when {
                dMid < inicioDiaMs -> {
                    val acc = porDiaPrevio.getOrPut(dMid) { ResumenDiaHistPdf() }
                    acc.montoTotal += vh.total
                    acc.huboRegistro = true
                }
                dMid > inicioDiaMs -> {
                    val acc = porDiaPost.getOrPut(dMid) { ResumenDiaHistPdf() }
                    acc.montoTotal += vh.total
                    acc.huboRegistro = true
                }
            }
        }

        // Detectar reposición posterior (si se consulta un día pasado y el vendedor pasó 1-3 días después a venderle)
        val primeraVentaPost = porDiaPost.entries
            .filter { it.value.montoTotal > 0.0 && (diasDesdeRefPdf(it.key) - inicioDiaIndex) in 1L..3L }
            .minByOrNull { it.key }
            ?.let { it.key to it.value.montoTotal }

        val reglas = reglasPorCliente[cid].orEmpty()
        if (reglas.isEmpty()) {
            // Cliente sin itinerario asignado: mostrar hasta los últimos 6 días con registro previo
            val slotsLibres = porDiaPrevio.entries
                .sortedBy { it.key }
                .takeLast(6)
                .map { VisitaHistorialSlotPdf(monto = it.value.montoTotal, huboRegistroVisita = true, fueOtroDia = false) }
            return ResultadoHistorial6Pdf(
                slots = slotsLibres,
                esCalendarioProgramado = false,
                compraReposicionHoy = primeraVentaPost
            )
        }

        fun coincideRegla(dMs: Long): Boolean {
            val dCorto = diaCortoDeFechaMs(dMs)
            val cAB = cicloABDeFechaMs(dMs)
            return reglas.any { (rDia, rFrec) ->
                rDia == dCorto && (rFrec == "TODAS" || rFrec == cAB)
            }
        }

        // Fecha de alta confiable del cliente (para no fabricar $0 antes de que existiera)
        val fechaCreacionRaw = mapaClientesLocal[cid]?.fechaDeCreacion ?: remotosMap[cid]?.fechaDeCreacion
        val primeraActividadMs = porDiaPrevio.keys.minOrNull()
        val fechaCreacionConfiable = fechaCreacionRaw?.takeIf { fc ->
            val esLoteMasivoSync = (conteoBucketCreacion[fc / 120_000L] ?: 0) >= 5
            fc > 0L &&
                fc <= finDiaMs &&
                (primeraActividadMs == null || fc <= primeraActividadMs + 2L * dayMs) &&
                (fc < inicioDiaMs - dayMs || !esLoteMasivoSync)
        }

        // Buscar hasta las 7 fechas programadas más recientes estrictamente anteriores a hoy (6 visibles + 1 ancla)
        val pasadasDesc = mutableListOf<Long>()
        val calScan = Calendar.getInstance().apply { timeInMillis = inicioDiaMs }
        for (i in 1..110) {
            calScan.add(Calendar.DAY_OF_MONTH, -1)
            val dMs = calScan.timeInMillis
            if (coincideRegla(dMs)) {
                pasadasDesc.add(dMs)
                if (pasadasDesc.size >= 7) break
            }
        }

        // Recortar fechas programadas anteriores a la creación confiable del cliente o a la cobertura real de Room
        val corteCreacion = fechaCreacionConfiable?.let { medianocheLocalMs(it) - 2L * dayMs }
        val corteEfectivo = listOfNotNull(corteCreacion, fechaCoberturaHistMs).maxOrNull()
        val pasadasValidas = if (corteEfectivo != null) {
            pasadasDesc.filter { it >= corteEfectivo }
        } else {
            pasadasDesc
        }

        val visitas6 = pasadasValidas.take(6).reversed() // Ant -> Rec
        if (visitas6.isEmpty()) {
            val slotsFallback = porDiaPrevio.entries
                .sortedBy { it.key }
                .takeLast(6)
                .map { VisitaHistorialSlotPdf(monto = it.value.montoTotal, huboRegistroVisita = true, fueOtroDia = true) }
            return ResultadoHistorial6Pdf(
                slots = slotsFallback,
                esCalendarioProgramado = false,
                compraReposicionHoy = primeraVentaPost
            )
        }

        val prevAnchor = pasadasDesc.getOrNull(visitas6.size)
        val calNext = Calendar.getInstance().apply { timeInMillis = inicioDiaMs }
        var nextAnchor: Long? = null
        for (i in 0..21) {
            val dMs = calNext.timeInMillis
            if (coincideRegla(dMs)) {
                nextAnchor = dMs
                break
            }
            calNext.add(Calendar.DAY_OF_MONTH, 1)
        }

        val anchors = buildList {
            if (prevAnchor != null) add(prevAnchor)
            addAll(visitas6)
            if (nextAnchor != null) add(nextAnchor)
        }
        val anchorDays = anchors.map { diasDesdeRefPdf(it) }
        val startOffset = if (prevAnchor != null) 1 else 0
        val nextAnchorIdx = if (nextAnchor != null) anchors.lastIndex else -1

        val montos = DoubleArray(visitas6.size)
        val huboReg = BooleanArray(visitas6.size)
        val fueOtroDia = BooleanArray(visitas6.size)
        val fueEnSuDia = BooleanArray(visitas6.size)
        var compraAnticipada: Pair<Long, Double>? = null

        // Ordenar por fecha ascendente para resolver desempates de forma determinística
        porDiaPrevio.entries.sortedBy { it.key }.forEach { (saleDayMs, resumen) ->
            val saleDayIdx = diasDesdeRefPdf(saleDayMs)
            var bestIdx = -1
            var bestDiffDias = Long.MAX_VALUE
            anchorDays.forEachIndexed { idx, ancDay ->
                val diff = kotlin.math.abs(saleDayIdx - ancDay)
                // En empate exacto (justo a la mitad entre 2 visitas), preferir la visita anterior (la que se repuso)
                if (diff < bestDiffDias) {
                    bestDiffDias = diff
                    bestIdx = idx
                }
            }
            if (bestIdx >= 0) {
                val ancDay = anchorDays[bestIdx]
                val diffDias = bestDiffDias.toInt()
                val gapLado = if (saleDayIdx <= ancDay) {
                    if (bestIdx > 0) (ancDay - anchorDays[bestIdx - 1]).toInt() else 14
                } else {
                    if (bestIdx < anchorDays.lastIndex) (anchorDays[bestIdx + 1] - ancDay).toInt() else 14
                }
                // Tolerancia proporcional exacta: cubre hasta la mitad del intervalo (sin huecos en quincenales ni solapes en 2x/sem)
                val maxTolDias = ((gapLado + 1) / 2).coerceIn(1, 7)

                if (diffDias <= maxTolDias) {
                    if (bestIdx == nextAnchorIdx && nextAnchor == inicioDiaMs) {
                        val maxDiasAdelanto = if (gapLado >= 12) 5 else 3
                        if (resumen.montoTotal > 0.0 && diffDias in 1..maxDiasAdelanto) {
                            val prevAnt = compraAnticipada
                            if (prevAnt == null || saleDayMs > prevAnt.first) {
                                compraAnticipada = saleDayMs to resumen.montoTotal
                            }
                        } else if (gapLado >= 12 && diffDias > maxDiasAdelanto && visitas6.isNotEmpty()) {
                            // Quincenal que compró 6-7 días antes de hoy (8 días después de su visita anterior): nunca perder esa venta
                            val lastIdx = visitas6.lastIndex
                            if (montos[lastIdx] <= 0.0) {
                                montos[lastIdx] += resumen.montoTotal
                                huboReg[lastIdx] = true
                                fueOtroDia[lastIdx] = true
                            } else if (resumen.montoTotal > 0.0) {
                                val prevAnt = compraAnticipada
                                if (prevAnt == null || saleDayMs > prevAnt.first) {
                                    compraAnticipada = saleDayMs to resumen.montoTotal
                                }
                            }
                        }
                    } else {
                        val vIdx = bestIdx - startOffset
                        if (vIdx in montos.indices) {
                            montos[vIdx] += resumen.montoTotal
                            huboReg[vIdx] = true
                            if (diffDias == 0) {
                                fueEnSuDia[vIdx] = true
                            } else {
                                fueOtroDia[vIdx] = true
                            }
                        }
                    }
                }
            }
        }

        // Si en la misma ventana hubo compra en su día Y también otro día, priorizamos marcar como día normal;
        // solo marcamos * cuando TODA la atención de ese ciclo fue en otro día distinto al programado.
        val slotsFinal = visitas6.indices.map { i ->
            VisitaHistorialSlotPdf(
                monto = montos[i],
                huboRegistroVisita = huboReg[i],
                fueOtroDia = fueOtroDia[i] && !fueEnSuDia[i]
            )
        }

        // Reposición posterior solo es válida si ocurrió antes de la siguiente fecha programada futura
        val reposicionValida = primeraVentaPost?.takeIf { (postDayMs, _) ->
            val calPostNext = Calendar.getInstance().apply { timeInMillis = inicioDiaMs + dayMs }
            var proxProgDespuesHoy: Long? = null
            for (i in 1..14) {
                if (coincideRegla(calPostNext.timeInMillis)) {
                    proxProgDespuesHoy = calPostNext.timeInMillis
                    break
                }
                calPostNext.add(Calendar.DAY_OF_MONTH, 1)
            }
            proxProgDespuesHoy == null || postDayMs < proxProgDespuesHoy
        }

        return ResultadoHistorial6Pdf(
            slots = slotsFinal,
            esCalendarioProgramado = true,
            compraAnticipadaHoy = compraAnticipada,
            compraReposicionHoy = reposicionValida
        )
    }

    // Total real comprado hoy por cliente (para evaluar correctamente si hubo más de 1 ticket al mismo cliente)
    val totalHoyPorCliente = ventasEntities
        .filter { !it.estado.equals("CANCELADA", ignoreCase = true) && it.total > 0.0 && it.clienteId.isNotBlank() }
        .groupBy { it.clienteId }
        .mapValues { (_, list) -> list.sumOf { it.total } }

    fun evaluarComportamientoCliente(
        cid: String,
        montoHoyEval: Double,
        esFaltante: Boolean,
        esAnulada: Boolean,
        montoHoyAcumulado: Double? = null
    ): ComportamientoClientePdf {
        val hist = calcularHistorial6VisitasCliente(cid)
        val slots = hist.slots
        val comprasAnt = slots.filter { it.monto > 0.0 }
        val prom = if (comprasAnt.isNotEmpty()) comprasAnt.map { it.monto }.average() else 0.0
        val cerosPrevios = slots.reversed().takeWhile { it.monto <= 0.0 }.size
        val cerosHoy = if (montoHoyEval > 0.0) 0 else 1 + cerosPrevios

        if (esAnulada) {
            return ComportamientoClientePdf(
                ultimasVisitas = slots,
                promedioConCompra = prom,
                visitasConCompraAnt = comprasAnt.size,
                cerosConsecutivosRecientes = cerosPrevios,
                esCalendarioProgramado = hist.esCalendarioProgramado,
                nivel = NivelComportamientoPdf.NORMAL,
                etiqueta = "Venta anulada"
            )
        }

        if (esFaltante) {
            // Verificar primero si el cliente ya fue atendido días ANTES (adelanto) o días DESPUÉS (reposición)
            val ant = hist.compraAnticipadaHoy
            if (ant != null) {
                val diaLbl = etiquetaDiaCortoDeMs(ant.first)
                return ComportamientoClientePdf(
                    ultimasVisitas = slots,
                    promedioConCompra = prom,
                    visitasConCompraAnt = comprasAnt.size,
                    cerosConsecutivosRecientes = 0,
                    esCalendarioProgramado = hist.esCalendarioProgramado,
                    atendidoOtroDiaCercano = true,
                    nivel = NivelComportamientoPdf.RECUPERADO,
                    etiqueta = "✓ Adelantó el $diaLbl (${formatearMontoCortoPdf(ant.second)})"
                )
            }
            val rep = hist.compraReposicionHoy
            if (rep != null) {
                val diaLbl = etiquetaDiaCortoDeMs(rep.first)
                return ComportamientoClientePdf(
                    ultimasVisitas = slots,
                    promedioConCompra = prom,
                    visitasConCompraAnt = comprasAnt.size,
                    cerosConsecutivosRecientes = 0,
                    esCalendarioProgramado = hist.esCalendarioProgramado,
                    atendidoOtroDiaCercano = true,
                    nivel = NivelComportamientoPdf.RECUPERADO,
                    etiqueta = "✓ Repuesto el $diaLbl (${formatearMontoCortoPdf(rep.second)})"
                )
            }

            return when {
                prom > 0.0 && comprasAnt.size >= 2 -> ComportamientoClientePdf(
                    ultimasVisitas = slots,
                    promedioConCompra = prom,
                    visitasConCompraAnt = comprasAnt.size,
                    cerosConsecutivosRecientes = cerosHoy,
                    esCalendarioProgramado = hist.esCalendarioProgramado,
                    nivel = NivelComportamientoPdf.RIESGO,
                    etiqueta = "⚠ Constante sin visita (pierde ~${formatearMontoCortoPdf(prom)})"
                )
                prom > 0.0 -> ComportamientoClientePdf(
                    ultimasVisitas = slots,
                    promedioConCompra = prom,
                    visitasConCompraAnt = comprasAnt.size,
                    cerosConsecutivosRecientes = cerosHoy,
                    esCalendarioProgramado = hist.esCalendarioProgramado,
                    nivel = NivelComportamientoPdf.RIESGO,
                    etiqueta = "⚠ Sin visita hoy (prom. ${formatearMontoCortoPdf(prom)})"
                )
                slots.isNotEmpty() -> ComportamientoClientePdf(
                    ultimasVisitas = slots,
                    promedioConCompra = 0.0,
                    visitasConCompraAnt = 0,
                    cerosConsecutivosRecientes = cerosHoy,
                    esCalendarioProgramado = hist.esCalendarioProgramado,
                    nivel = NivelComportamientoPdf.RIESGO,
                    etiqueta = "⚠ $cerosHoy visitas seguidas sin compra"
                )
                else -> ComportamientoClientePdf(
                    ultimasVisitas = emptyList(),
                    esCalendarioProgramado = hist.esCalendarioProgramado,
                    nivel = NivelComportamientoPdf.NUEVO,
                    etiqueta = "Sin historial previo"
                )
            }
        }

        if (montoHoyEval <= 0.0) {
            // Si hoy lo visitaron sin venta porque YA había comprado hace unos días, no marcarlo en riesgo
            val ant = hist.compraAnticipadaHoy
            if (ant != null) {
                val diaLbl = etiquetaDiaCortoDeMs(ant.first)
                return ComportamientoClientePdf(
                    ultimasVisitas = slots,
                    promedioConCompra = prom,
                    visitasConCompraAnt = comprasAnt.size,
                    cerosConsecutivosRecientes = 0,
                    esCalendarioProgramado = hist.esCalendarioProgramado,
                    atendidoOtroDiaCercano = true,
                    nivel = NivelComportamientoPdf.RECUPERADO,
                    etiqueta = "✓ Ya compró el $diaLbl (${formatearMontoCortoPdf(ant.second)})"
                )
            }
            return when {
                prom > 0.0 && cerosHoy >= 2 -> ComportamientoClientePdf(
                    ultimasVisitas = slots,
                    promedioConCompra = prom,
                    visitasConCompraAnt = comprasAnt.size,
                    cerosConsecutivosRecientes = cerosHoy,
                    esCalendarioProgramado = hist.esCalendarioProgramado,
                    nivel = NivelComportamientoPdf.RIESGO,
                    etiqueta = "⚠ En riesgo ($cerosHoy visitas seguidas en \$0)"
                )
                prom > 0.0 -> ComportamientoClientePdf(
                    ultimasVisitas = slots,
                    promedioConCompra = prom,
                    visitasConCompraAnt = comprasAnt.size,
                    cerosConsecutivosRecientes = cerosHoy,
                    esCalendarioProgramado = hist.esCalendarioProgramado,
                    nivel = if (comprasAnt.size >= 3) NivelComportamientoPdf.RIESGO else NivelComportamientoPdf.BAJO,
                    etiqueta = "⚠ No compró hoy (prom. ${formatearMontoCortoPdf(prom)})"
                )
                slots.isNotEmpty() -> ComportamientoClientePdf(
                    ultimasVisitas = slots,
                    promedioConCompra = 0.0,
                    visitasConCompraAnt = 0,
                    cerosConsecutivosRecientes = cerosHoy,
                    esCalendarioProgramado = hist.esCalendarioProgramado,
                    nivel = NivelComportamientoPdf.RIESGO,
                    etiqueta = "⚠ $cerosHoy visitas seguidas en \$0"
                )
                else -> ComportamientoClientePdf(
                    ultimasVisitas = emptyList(),
                    esCalendarioProgramado = hist.esCalendarioProgramado,
                    nivel = NivelComportamientoPdf.NUEVO,
                    etiqueta = "Sin historial previo"
                )
            }
        }

        // Compró hoy (montoHoyEval > 0)
        if (prom <= 0.0) {
            return if (slots.isNotEmpty()) {
                ComportamientoClientePdf(
                    ultimasVisitas = slots,
                    promedioConCompra = 0.0,
                    visitasConCompraAnt = 0,
                    cerosConsecutivosRecientes = 0,
                    esCalendarioProgramado = hist.esCalendarioProgramado,
                    montoHoyAcumulado = montoHoyAcumulado,
                    nivel = NivelComportamientoPdf.RECUPERADO,
                    etiqueta = "★ Recuperado (venía en \$0)"
                )
            } else {
                ComportamientoClientePdf(
                    ultimasVisitas = emptyList(),
                    esCalendarioProgramado = hist.esCalendarioProgramado,
                    montoHoyAcumulado = montoHoyAcumulado,
                    nivel = NivelComportamientoPdf.NUEVO,
                    etiqueta = "★ Cliente nuevo / 1ª compra"
                )
            }
        }

        val pct = kotlin.math.round(((montoHoyEval - prom) / prom) * 100.0).toInt()
        val pctTxt = if (pct >= 0) "+$pct%" else "$pct%"
        val veniaEnCero = slots.size >= 2 && slots.takeLast(2).all { it.monto <= 0.0 }
        return when {
            veniaEnCero -> ComportamientoClientePdf(
                ultimasVisitas = slots,
                promedioConCompra = prom,
                visitasConCompraAnt = comprasAnt.size,
                cerosConsecutivosRecientes = 0,
                variacionPct = pct,
                esCalendarioProgramado = hist.esCalendarioProgramado,
                montoHoyAcumulado = montoHoyAcumulado,
                nivel = NivelComportamientoPdf.RECUPERADO,
                etiqueta = "★ Recuperado ($pctTxt vs prom.)"
            )
            pct >= 15 -> ComportamientoClientePdf(
                ultimasVisitas = slots,
                promedioConCompra = prom,
                visitasConCompraAnt = comprasAnt.size,
                cerosConsecutivosRecientes = 0,
                variacionPct = pct,
                esCalendarioProgramado = hist.esCalendarioProgramado,
                montoHoyAcumulado = montoHoyAcumulado,
                nivel = NivelComportamientoPdf.ARRIBA,
                etiqueta = "▲ $pctTxt vs prom."
            )
            pct <= -15 -> ComportamientoClientePdf(
                ultimasVisitas = slots,
                promedioConCompra = prom,
                visitasConCompraAnt = comprasAnt.size,
                cerosConsecutivosRecientes = 0,
                variacionPct = pct,
                esCalendarioProgramado = hist.esCalendarioProgramado,
                montoHoyAcumulado = montoHoyAcumulado,
                nivel = NivelComportamientoPdf.BAJO,
                etiqueta = "▼ $pctTxt vs prom."
            )
            else -> ComportamientoClientePdf(
                ultimasVisitas = slots,
                promedioConCompra = prom,
                visitasConCompraAnt = comprasAnt.size,
                cerosConsecutivosRecientes = 0,
                variacionPct = pct,
                esCalendarioProgramado = hist.esCalendarioProgramado,
                montoHoyAcumulado = montoHoyAcumulado,
                nivel = NivelComportamientoPdf.NORMAL,
                etiqueta = "● Normal ($pctTxt vs prom.)"
            )
        }
    }

    // 6. Construir lista enriquecida de VentaReporteItem con piezas reales y comportamiento histórico
    val ventasItems = ventasEntities.map { v ->
        val piezas = try {
            ventaRepository.obtenerDetallesDeVenta(v.id).sumOf { it.cantidad }
        } catch (_: Exception) { 0 }
        val cal = Calendar.getInstance().apply { timeInMillis = v.fecha }
        val (rutaLegible, itisLegibles, esOtraRuta) = resolverOrigen(v.clienteId)
        val esFuera = if (idsProgramados.isNotEmpty()) {
            v.clienteId.isNotBlank() && v.clienteId !in idsProgramados
        } else {
            esOtraRuta
        }
        val esAnulada = v.estado.equals("CANCELADA", ignoreCase = true)
        val estadoStr = when {
            esAnulada -> "ANULADA"
            v.total > 0.0 -> "VENTA"
            !v.motivoVisita.isNullOrBlank() -> v.motivoVisita.uppercase()
            else -> "SIN VENTA"
        }
        val montoEvalHoy = if (!esAnulada && v.clienteId.isNotBlank()) {
            totalHoyPorCliente[v.clienteId] ?: v.total
        } else v.total
        val montoAcumHoy = if (!esAnulada && montoEvalHoy > v.total + 0.01) montoEvalHoy else null
        val comp = if (v.clienteId.isNotBlank()) {
            evaluarComportamientoCliente(
                cid = v.clienteId,
                montoHoyEval = montoEvalHoy,
                esFaltante = false,
                esAnulada = esAnulada,
                montoHoyAcumulado = montoAcumHoy
            )
        } else null

        VentaReporteItem(
            cliente = v.clienteNombre.ifBlank {
                mapaClientesLocal[v.clienteId]?.nombreNegocio
                    ?: remotosMap[v.clienteId]?.nombreNegocio
                    ?: "Cliente"
            },
            piezas = piezas,
            monto = v.total,
            hora = cal.get(Calendar.HOUR_OF_DAY),
            minutos = cal.get(Calendar.MINUTE),
            estado = estadoStr,
            clienteId = v.clienteId,
            fueraDeItinerario = esFuera,
            esDeOtraRuta = esOtraRuta,
            clienteRutaNombre = rutaLegible,
            clienteItinerarios = itisLegibles,
            comportamiento = comp
        )
    }.sortedWith(compareBy({ it.hora }, { it.minutos }))

    // 7. Calcular métricas exactas de cumplimiento (visitados + faltaron == programados)
    val ventasNoCanceladas = ventasItems.filter { it.estado != "ANULADA" }
    val idsAtendidos = ventasNoCanceladas.map { it.clienteId }.filter { it.isNotBlank() }.toSet()

    val faltantes = clientesProgramadosActivos.mapNotNull { ord ->
        if (ord.clienteId in idsAtendidos) return@mapNotNull null
        val local = mapaClientesLocal[ord.clienteId]
        val remoto = remotosMap[ord.clienteId]
        val compFaltante = evaluarComportamientoCliente(
            cid = ord.clienteId,
            montoHoyEval = 0.0,
            esFaltante = true,
            esAnulada = false
        )
        ClienteFaltantePdf(
            clienteId = ord.clienteId,
            ordenVisita = ord.ordenVisita,
            nombreNegocio = local?.nombreNegocio?.takeIf { it.isNotBlank() }
                ?: remoto?.nombreNegocio?.takeIf { it.isNotBlank() }
                ?: "Cliente (${ord.clienteId.take(6)})",
            nombreDueno = local?.nombreDueno?.takeIf { it.isNotBlank() }
                ?: remoto?.nombreDueno.orEmpty(),
            comportamiento = compFaltante
        )
    }

    val idsAtendidosProgramados = idsProgramados.intersect(idsAtendidos)
    val idsConVentaProgramados = ventasNoCanceladas
        .filter { it.monto > 0.0 && it.clienteId in idsAtendidosProgramados }
        .map { it.clienteId }
        .toSet()

    val ventaItinDinero = ventasNoCanceladas.filter { !it.fueraDeItinerario && it.monto > 0.0 }.sumOf { it.monto }
    val ventaFueraDinero = ventasNoCanceladas.filter { it.fueraDeItinerario && it.monto > 0.0 }.sumOf { it.monto }
    val extrasPorCliente = ventasNoCanceladas
        .filter { it.fueraDeItinerario }
        .groupBy { it.clienteId.ifBlank { it.cliente } }
    val fueraOtraRuta = extrasPorCliente.values.count { list -> list.any { it.esDeOtraRuta } }
    val fueraOtroDia = (extrasPorCliente.size - fueraOtraRuta).coerceAtLeast(0)

    // Resumen de comportamiento por cliente único del día (atendidos + faltantes)
    val compPorClienteUnico = linkedMapOf<String, ComportamientoClientePdf>()
    ventasNoCanceladas.forEach { v ->
        val k = v.clienteId.ifBlank { v.cliente }
        if (v.comportamiento != null && k !in compPorClienteUnico) {
            compPorClienteUnico[k] = v.comportamiento
        }
    }
    faltantes.forEach { f ->
        if (f.comportamiento != null && f.clienteId !in compPorClienteUnico) {
            compPorClienteUnico[f.clienteId] = f.comportamiento
        }
    }
    // Solo sumar al potencial perdido los faltantes que NO fueron atendidos 1-3 días antes o después
    val potencialPerdido = faltantes
        .filter { it.comportamiento?.atendidoOtroDiaCercano != true }
        .sumOf { it.comportamiento?.promedioConCompra ?: 0.0 }
    val arribaCnt = compPorClienteUnico.values.count { it.nivel == NivelComportamientoPdf.ARRIBA }
    val normalCnt = compPorClienteUnico.values.count { it.nivel == NivelComportamientoPdf.NORMAL }
    val bajoCnt = compPorClienteUnico.values.count { it.nivel == NivelComportamientoPdf.BAJO }
    val riesgoCnt = compPorClienteUnico.values.count { it.nivel == NivelComportamientoPdf.RIESGO }
    val recupCnt = compPorClienteUnico.values.count { it.nivel == NivelComportamientoPdf.RECUPERADO }

    val itinerarioNombre = if (itinerarioDia != null) {
        val rutaItiLbl = formatearRutaLegiblePdf(itinerarioDia.rutaId.ifBlank { rutaNombre }, mapaRutas)
        "$etiquetaDiaCiclo • $rutaItiLbl"
    } else {
        "$etiquetaDiaCiclo (Sin itinerario)"
    }

    if (rutaNombre.isNotBlank()) rutasPropiasMeta.add(rutaNombre)
    if (!rIdDoc.isNullOrBlank()) rutasPropiasMeta.add(rIdDoc)

    val metaDiaResuelta = resolverMetaInteligenteSemanaYDia(
        fechaMs = fechaMs,
        userId = userId,
        rutasPropias = rutasPropiasMeta.distinct(),
        almacenesPropios = almacenesPropiosMeta.distinct(),
        nombreVendedor = nombreVendedorMeta
    )

    val contexto = ContextoItinerarioDiaPdf(
        itinerarioNombre = itinerarioNombre,
        programadosCount = idsProgramados.size,
        visitadosDelDiaCount = idsAtendidosProgramados.size,
        visitadosConVentaCount = idsConVentaProgramados.size,
        visitadosSinVentaCount = (idsAtendidosProgramados.size - idsConVentaProgramados.size).coerceAtLeast(0),
        clientesFaltantes = faltantes,
        ventaItinerarioDinero = ventaItinDinero,
        ventaFueraItinerarioDinero = ventaFueraDinero,
        fueraClientesUnicosCount = extrasPorCliente.size,
        fueraOtraRutaCount = fueraOtraRuta,
        fueraOtroDiaCount = fueraOtroDia,
        potencialPerdidoFaltantes = potencialPerdido,
        clientesArribaCount = arribaCnt,
        clientesNormalCount = normalCnt,
        clientesBajoCount = bajoCnt,
        clientesRiesgoCount = riesgoCnt,
        clientesRecuperadosCount = recupCnt,
        metaDia = metaDiaResuelta.metaDia,
        esMetaInteligente = metaDiaResuelta.esMetaInteligente
    )

    ventasItems to contexto
}

internal fun formatearMontoCortoPdf(monto: Double): String {
    if (monto <= 0.0) return "$0"
    val redondeado = kotlin.math.round(monto * 10.0) / 10.0
    return if (redondeado % 1.0 == 0.0) {
        String.format(Locale.US, "$%,d", redondeado.toLong())
    } else {
        String.format(Locale.US, "$%,.1f", redondeado)
    }
}

private fun formatearSlotHistorialPdf(slot: VisitaHistorialSlotPdf): String {
    val sufijoOtroDia = if (slot.fueOtroDia) "*" else ""
    return when {
        slot.monto > 0.0 -> "${formatearMontoCortoPdf(slot.monto)}$sufijoOtroDia"
        slot.huboRegistroVisita -> "\$0(v)$sufijoOtroDia"
        else -> "\$0"
    }
}

internal fun buildComportamientoTextoPdf(comp: ComportamientoClientePdf?): String? {
    if (comp == null) return null
    val partes = mutableListOf<String>()
    if (comp.ultimasVisitas.isNotEmpty()) {
        val serie = comp.ultimasVisitas.joinToString(" / ") { formatearSlotHistorialPdf(it) }
        val prefijo = if (comp.esCalendarioProgramado) {
            "Últ. ${comp.ultimasVisitas.size}"
        } else {
            "Últ. ${comp.ultimasVisitas.size} (reg.)"
        }
        partes.add("$prefijo: $serie")
    }
    if (comp.promedioConCompra > 0.0) {
        val freqTxt = if (comp.ultimasVisitas.isNotEmpty()) " (${comp.visitasConCompraAnt}/${comp.ultimasVisitas.size})" else ""
        partes.add("Prom: ${formatearMontoCortoPdf(comp.promedioConCompra)}$freqTxt")
    }
    if (comp.montoHoyAcumulado != null) {
        partes.add("Hoy acum: ${formatearMontoCortoPdf(comp.montoHoyAcumulado)}")
    }
    if (comp.etiqueta.isNotBlank()) {
        partes.add(comp.etiqueta)
    }
    return if (partes.isNotEmpty()) "↳ ${partes.joinToString("  •  ")}" else null
}

internal fun buildDestinoItinTextoCierre(v: VentaReporteItem): String {
    val itis = v.clienteItinerarios.filter { it.isNotBlank() }.distinct()
    val ruta = v.clienteRutaNombre?.takeIf { it.isNotBlank() }
    return when {
        itis.isNotEmpty() -> {
            val base = itis.joinToString(", ")
            if (ruta != null && itis.none { it.contains(ruta, ignoreCase = true) }) "$ruta ($base)" else base
        }
        ruta != null -> "$ruta (Sin itinerario asignado)"
        else -> "Sin ruta ni itinerario asignado"
    }
}

internal fun buildStaticLayoutCierre(text: String, paint: TextPaint, widthPx: Int): StaticLayout {
    return StaticLayout.Builder.obtain(text, 0, text.length, paint, max(10, widthPx))
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setLineSpacing(0f, 1.12f)
        .setIncludePad(false)
        .build()
}

internal fun drawEllipsizedCierre(canvas: Canvas, text: String, x: Float, y: Float, maxWidth: Float, paint: TextPaint) {
    val clipped = TextUtils.ellipsize(text, paint, max(8f, maxWidth), TextUtils.TruncateAt.END).toString()
    canvas.drawText(clipped, x, y, paint)
}

fun GenerarPDFCierreCarta(
    context: Context,
    state: DashboardVendedorUiState,
    ventas: List<VentaReporteItem>,
    esDemo: Boolean,
    fechaManual: Long? = null,
    contextoItinerario: ContextoItinerarioDiaPdf? = null
): File {
    val pdfDocument = PdfDocument()
    val pageWidth = 612
    val pageHeight = 792
    val margin = 36f
    val contentW = pageWidth - (margin * 2f) // 540f
    val contentBottomY = 720f
    val nf = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-MX"))
    val fechaReferencia = if (fechaManual != null) Date(fechaManual) else Date()
    val dfLarga = SimpleDateFormat("EEEE dd 'DE' MMMM 'DEL' yyyy", Locale.forLanguageTag("es-MX"))
    val dfGenerado = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.forLanguageTag("es-MX"))

    // Paleta corporativa
    val cRed = android.graphics.Color.rgb(227, 6, 19)
    val cRedDark = android.graphics.Color.rgb(150, 0, 10)
    val cRedLight = android.graphics.Color.rgb(255, 235, 238)
    val cGreen = android.graphics.Color.rgb(46, 125, 50)
    val cGreenLight = android.graphics.Color.rgb(232, 245, 233)
    val cEmerald = android.graphics.Color.rgb(13, 138, 78) // Exclusivo para tienda recuperada / adelantó / repuesto
    val cOrange = android.graphics.Color.rgb(239, 108, 0)
    val cBlue = android.graphics.Color.rgb(0, 119, 204)    // Exclusivo para [OTRO DÍA] en la tabla
    val cBlueLight = android.graphics.Color.rgb(227, 242, 253)
    val cPurple = android.graphics.Color.rgb(106, 27, 154)
    val cPurpleLight = android.graphics.Color.rgb(243, 229, 245)
    val cInk = android.graphics.Color.rgb(26, 28, 30)
    val cMuted = android.graphics.Color.rgb(95, 99, 104)
    val cBorder = android.graphics.Color.rgb(220, 224, 228)
    val cZebra = android.graphics.Color.rgb(248, 249, 250)
    val cCardBg = android.graphics.Color.rgb(246, 247, 249)

    val pTitle = TextPaint().apply { textSize = 18f; color = android.graphics.Color.WHITE; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true }
    val pHeaderSub = TextPaint().apply { textSize = 8.6f; color = android.graphics.Color.rgb(245, 245, 245); typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL); isAntiAlias = true }
    val pSection = TextPaint().apply { textSize = 10.5f; color = cInk; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true }
    val pText = TextPaint().apply { textSize = 8.6f; color = cInk; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL); isAntiAlias = true }
    val pBold = TextPaint().apply { textSize = 8.6f; color = cInk; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true }
    val pMuted = TextPaint().apply { textSize = 7.6f; color = cMuted; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL); isAntiAlias = true }
    val pLine = Paint().apply { color = cBorder; strokeWidth = 0.6f; style = Paint.Style.STROKE; isAntiAlias = true }

    // Métricas financieras y comerciales
    val totalVentaBruta = if (esDemo) 12500.0 else state.ventaDia
    val totalGastos = if (esDemo) 654.50 else state.totalGastosHoy
    val totalVentaNeta = totalVentaBruta - totalGastos
    val ticketsConVenta = ventas.count { it.estado == "VENTA" }
    val totalPiezas = ventas.filter { it.estado != "ANULADA" }.sumOf { it.piezas }
    val ticketPromedio = if (ticketsConVenta > 0) totalVentaBruta / ticketsConVenta else 0.0

    val ctx = contextoItinerario ?: run {
        val noCancel = ventas.filter { it.estado != "ANULADA" }
        val extras = noCancel.filter { it.fueraDeItinerario }
        val extrasUnicos = extras.groupBy { it.clienteId.ifBlank { it.cliente } }
        val otraRuta = extrasUnicos.values.count { list -> list.any { it.esDeOtraRuta } }
        ContextoItinerarioDiaPdf(
            itinerarioNombre = "",
            programadosCount = 0,
            visitadosDelDiaCount = noCancel.map { it.clienteId.ifBlank { it.cliente } }.distinct().size,
            visitadosConVentaCount = noCancel.filter { it.monto > 0.0 }.map { it.clienteId.ifBlank { it.cliente } }.distinct().size,
            visitadosSinVentaCount = noCancel.filter { it.monto <= 0.0 }.map { it.clienteId.ifBlank { it.cliente } }.distinct().size,
            clientesFaltantes = emptyList(),
            ventaItinerarioDinero = noCancel.filter { !it.fueraDeItinerario && it.monto > 0.0 }.sumOf { it.monto },
            ventaFueraItinerarioDinero = noCancel.filter { it.fueraDeItinerario && it.monto > 0.0 }.sumOf { it.monto },
            fueraClientesUnicosCount = extrasUnicos.size,
            fueraOtraRutaCount = otraRuta,
            fueraOtroDiaCount = (extrasUnicos.size - otraRuta).coerceAtLeast(0)
        )
    }

    val hasItinerary = ctx.programadosCount > 0
    val pctCobertura = if (hasItinerary) {
        ((ctx.visitadosDelDiaCount.toFloat() / ctx.programadosCount) * 100f).toInt().coerceIn(0, 100)
    } else 0
    val efectividadVentaPct = if (hasItinerary) {
        (ctx.visitadosConVentaCount.toFloat() / ctx.programadosCount) * 100f
    } else {
        val totalVis = ventas.count { it.estado != "ANULADA" }
        if (totalVis > 0) (ticketsConVenta.toFloat() / totalVis) * 100f else 0f
    }

    var currentPageNumber = 1
    var page = pdfDocument.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, currentPageNumber).create())
    var canvas = page.canvas
    var y = 0f

    fun drawFooter(canv: Canvas, pNum: Int, includeQr: Boolean) {
        val footerY = 732f
        canv.drawLine(margin, footerY, pageWidth - margin, footerY, Paint().apply { color = cRed; strokeWidth = 1f })
        if (includeQr) {
            try {
                val qrContent = "DELISA_CIERRE|${state.nombreVendedor}|RUTA:${state.rutaNombre}|VENTA:$totalVentaBruta|NETO:$totalVentaNeta|COB:${ctx.visitadosDelDiaCount}/${ctx.programadosCount}"
                val bitMatrix = QRCodeWriter().encode(qrContent, BarcodeFormat.QR_CODE, 96, 96)
                val qrBitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.RGB_565)
                for (i in 0 until 96) for (j in 0 until 96) {
                    qrBitmap.setPixel(i, j, if (bitMatrix.get(i, j)) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                }
                canv.drawBitmap(qrBitmap, null, RectF(margin, footerY + 7f, margin + 42f, footerY + 49f), null)
            } catch (_: Exception) { }
        }
        val leftX = if (includeQr) margin + 50f else margin
        canv.drawText("DELISA BOTANAS • GRUPO SAN ÁNGEL", leftX, footerY + 18f, TextPaint(pBold).apply { textSize = 7.6f; color = cInk })
        canv.drawText(
            "Reporte operativo del día • Generado: ${dfGenerado.format(Date())}",
            leftX,
            footerY + 30f,
            TextPaint(pMuted).apply { textSize = 7.2f }
        )
        canv.drawText(
            "Página $pNum",
            pageWidth - margin,
            footerY + 24f,
            TextPaint(pBold).apply { textSize = 8f; color = cMuted; textAlign = Paint.Align.RIGHT }
        )
    }

    fun drawHeader(canv: Canvas, pNum: Int) {
        if (pNum == 1) {
            val headerH = 92f
            val headerGradient = LinearGradient(0f, 0f, pageWidth.toFloat(), headerH, cRed, cRedDark, Shader.TileMode.CLAMP)
            canv.drawRect(0f, 0f, pageWidth.toFloat(), headerH, Paint().apply { shader = headerGradient; isAntiAlias = true })
            canv.drawRect(0f, headerH - 3f, pageWidth.toFloat(), headerH, Paint().apply { color = android.graphics.Color.rgb(110, 0, 8) })

            try {
                val logo = context.getDrawable(R.drawable.logo)
                logo?.let { it.setBounds(pageWidth - 134, 16, pageWidth - 36, 76); it.draw(canv) }
            } catch (_: Exception) { }

            canv.drawText("REPORTE DE DESEMPEÑO DEL DÍA", margin, 30f, pTitle)
            drawEllipsizedCierre(
                canv,
                "Vendedor: ${state.nombreVendedor.uppercase()}   •   Ruta: ${state.rutaNombre.uppercase()}",
                margin,
                48f,
                pageWidth - margin - 144f,
                pHeaderSub
            )
            val itinTxt = ctx.itinerarioNombre.ifBlank { "Sin itinerario asignado" }
            val progSuffix = if (hasItinerary) " (${ctx.programadosCount} clientes)" else ""
            drawEllipsizedCierre(
                canv,
                "Itinerario: $itinTxt$progSuffix",
                margin,
                64f,
                pageWidth - margin - 144f,
                pHeaderSub
            )
            canv.drawText(
                dfLarga.format(fechaReferencia).uppercase(),
                margin,
                79f,
                TextPaint(pHeaderSub).apply { textSize = 7.8f; color = android.graphics.Color.rgb(255, 220, 220) }
            )
        } else {
            val headerH = 42f
            canv.drawRect(0f, 0f, pageWidth.toFloat(), headerH, Paint().apply { color = cInk })
            canv.drawRect(0f, headerH - 2.5f, pageWidth.toFloat(), headerH, Paint().apply { color = cRed })
            canv.drawText(
                "REPORTE DEL DÍA • ${state.rutaNombre.uppercase()} • ${state.nombreVendedor.uppercase()}",
                margin,
                26f,
                TextPaint(pHeaderSub).apply {
                    textSize = 9f
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    color = android.graphics.Color.WHITE
                }
            )
            canv.drawText(
                "Pág. $pNum",
                pageWidth - margin,
                26f,
                TextPaint(pHeaderSub).apply { textSize = 8.4f; textAlign = Paint.Align.RIGHT }
            )
        }
    }

    fun nextPage() {
        drawFooter(canvas, currentPageNumber, includeQr = false)
        pdfDocument.finishPage(page)
        currentPageNumber++
        page = pdfDocument.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, currentPageNumber).create())
        canvas = page.canvas
        drawHeader(canvas, currentPageNumber)
        y = 58f
    }

    fun ensureSpace(needed: Float): Boolean {
        return if (y + needed > contentBottomY) {
            nextPage()
            true
        } else false
    }

    fun drawSectionBanner(title: String, accent: Int = cRed) {
        ensureSpace(34f)
        canvas.drawRoundRect(margin, y, margin + contentW, y + 20f, 5f, 5f, Paint().apply { color = cCardBg })
        canvas.drawRoundRect(margin, y, margin + 4f, y + 20f, 2f, 2f, Paint().apply { color = accent })
        canvas.drawText(title, margin + 10f, y + 13.5f, pSection)
        y += 25f
    }

    fun drawTableHeader(bgColor: Int, cols: List<Triple<String, Float, Float>>) {
        canvas.drawRect(margin, y, margin + contentW, y + 20f, Paint().apply { color = bgColor; isAntiAlias = true })
        val hPaint = TextPaint().apply {
            textSize = 7.5f
            color = android.graphics.Color.WHITE
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            isAntiAlias = true
        }
        cols.forEach { (title, cx, cw) ->
            drawEllipsizedCierre(canvas, title, cx, y + 13f, cw - 4f, hPaint)
        }
        y += 20f
    }

    // ==================== PÁGINA 1 ====================
    drawHeader(canvas, currentPageNumber)
    y = 104f

    // 1. TARJETA PRINCIPAL: QUÉ HICIMOS HOY (DE N QUE TOCABAN -> SE VISITARON X, FALTARON Y, + EXTRAS/OTRA RUTA)
    run {
        val barColor = when {
            !hasItinerary -> cBlue
            pctCobertura >= 85 -> cGreen
            pctCobertura >= 60 -> cOrange
            else -> cRed
        }
        val showMetaBar = ctx.metaDia > 0.0
        val pctMetaDia = if (showMetaBar) ((totalVentaBruta / ctx.metaDia) * 100.0).toInt().coerceAtLeast(0) else 0
        val cardH = when {
            hasItinerary && showMetaBar -> 124f
            hasItinerary || showMetaBar -> 106f
            else -> 90f
        }
        val rect = RectF(margin, y, margin + contentW, y + cardH)
        canvas.drawRoundRect(rect, 9f, 9f, Paint().apply { color = android.graphics.Color.WHITE; isAntiAlias = true })
        canvas.drawRoundRect(rect, 9f, 9f, Paint().apply { color = cBorder; style = Paint.Style.STROKE; strokeWidth = 0.9f; isAntiAlias = true })
        canvas.drawRoundRect(margin, y, margin + contentW, y + 4f, 4f, 4f, Paint().apply { color = barColor })

        canvas.drawText(
            "RESUMEN DE CUMPLIMIENTO DEL DÍA",
            margin + 10f,
            y + 16f,
            TextPaint().apply { textSize = 7.4f; color = cMuted; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true }
        )
        canvas.drawText(
            ctx.itinerarioNombre.ifBlank { "Sin itinerario" },
            margin + contentW - 10f,
            y + 16f,
            TextPaint().apply { textSize = 7.4f; color = cInk; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); textAlign = Paint.Align.RIGHT; isAntiAlias = true }
        )

        val headline = if (hasItinerary) {
            "De ${ctx.programadosCount} clientes que tocaban hoy: se visitaron ${ctx.visitadosDelDiaCount} ($pctCobertura%)  •  Faltaron ${ctx.clientesFaltantes.size}"
        } else {
            val totUnicos = ventas.filter { it.estado != "ANULADA" }.map { it.clienteId.ifBlank { it.cliente } }.distinct().size
            "Sin itinerario asignado para hoy  •  Se atendieron $totUnicos cliente(s)"
        }
        drawEllipsizedCierre(
            canvas,
            headline,
            margin + 10f,
            y + 30.5f,
            contentW - 20f,
            TextPaint().apply { textSize = 10.6f; color = cInk; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true }
        )

        var curBarY = y + 37.5f
        val barL = margin + 138f
        val barR = margin + contentW - 44f
        if (hasItinerary) {
            canvas.drawText("Cobertura ruta:", margin + 10f, curBarY + 6.5f, TextPaint(pBold).apply { textSize = 7.2f; color = cMuted })
            canvas.drawRoundRect(barL, curBarY, barR, curBarY + 7f, 3.5f, 3.5f, Paint().apply { color = android.graphics.Color.rgb(232, 236, 240); isAntiAlias = true })
            val fillW = (barR - barL) * (pctCobertura / 100f)
            if (fillW > 2f) {
                canvas.drawRoundRect(barL, curBarY, barL + fillW, curBarY + 7f, 3.5f, 3.5f, Paint().apply { color = barColor; isAntiAlias = true })
            }
            canvas.drawText(
                "$pctCobertura%",
                margin + contentW - 10f,
                curBarY + 6.5f,
                TextPaint().apply { textSize = 8.0f; color = barColor; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); textAlign = Paint.Align.RIGHT; isAntiAlias = true }
            )
            curBarY += 15f
        }
        if (showMetaBar) {
            val metaColor = when {
                pctMetaDia >= 100 -> cGreen
                pctMetaDia >= 70 -> cOrange
                else -> cRed
            }
            drawEllipsizedCierre(
                canvas,
                "Meta Inteligente (${formatearMontoCortoPdf(ctx.metaDia)}):",
                margin + 10f,
                curBarY + 6.5f,
                124f,
                TextPaint(pBold).apply { textSize = 7.1f; color = cMuted }
            )
            canvas.drawRoundRect(barL, curBarY, barR, curBarY + 7f, 3.5f, 3.5f, Paint().apply { color = android.graphics.Color.rgb(232, 236, 240); isAntiAlias = true })
            val fillW = (barR - barL) * (pctMetaDia.coerceAtMost(100) / 100f)
            if (fillW > 2f) {
                canvas.drawRoundRect(barL, curBarY, barL + fillW, curBarY + 7f, 3.5f, 3.5f, Paint().apply { color = metaColor; isAntiAlias = true })
            }
            canvas.drawText(
                "$pctMetaDia%",
                margin + contentW - 10f,
                curBarY + 6.5f,
                TextPaint().apply { textSize = 8.0f; color = metaColor; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); textAlign = Paint.Align.RIGHT; isAntiAlias = true }
            )
            curBarY += 15f
        }

        val boxesTopY = curBarY + 2f

        val boxGap = 6f
        val boxW = (contentW - 20f - boxGap * 3f) / 4f
        val boxH = (y + cardH - 7f) - boxesTopY

        fun drawMiniBox(idx: Int, title: String, bigVal: String, sub1: String, sub2: String, accent: Int, bg: Int) {
            val bx = margin + 10f + idx * (boxW + boxGap)
            canvas.drawRoundRect(bx, boxesTopY, bx + boxW, boxesTopY + boxH, 6f, 6f, Paint().apply { color = bg; isAntiAlias = true })
            canvas.drawRoundRect(bx, boxesTopY, bx + 3f, boxesTopY + boxH, 2f, 2f, Paint().apply { color = accent })
            drawEllipsizedCierre(canvas, title, bx + 7f, boxesTopY + 10.5f, boxW - 10f, TextPaint().apply { textSize = 6.4f; color = cMuted; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true })
            drawEllipsizedCierre(canvas, bigVal, bx + 7f, boxesTopY + 23.5f, boxW - 10f, TextPaint().apply { textSize = 11.4f; color = accent; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true })
            drawEllipsizedCierre(canvas, sub1, bx + 7f, boxesTopY + 33f, boxW - 10f, TextPaint().apply { textSize = 6.5f; color = cInk; isAntiAlias = true })
            if (sub2.isNotBlank()) {
                drawEllipsizedCierre(canvas, sub2, bx + 7f, boxesTopY + 41.5f, boxW - 10f, TextPaint().apply { textSize = 6.3f; color = cMuted; isAntiAlias = true })
            }
        }

        drawMiniBox(
            0, "TOCABAN HOY", "${ctx.programadosCount}",
            if (hasItinerary) "Clientes en itinerario" else "Sin hoja asignada",
            if (hasItinerary) "Meta cobertura 100%" else "",
            cInk, cCardBg
        )
        drawMiniBox(
            1, "VISITADOS DEL DÍA", "${ctx.visitadosDelDiaCount}",
            "${ctx.visitadosConVentaCount} c/venta • ${ctx.visitadosSinVentaCount} s/venta",
            "Venta: ${nf.format(ctx.ventaItinerarioDinero)}",
            cGreen, cGreenLight
        )
        val faltaronCount = ctx.clientesFaltantes.size
        val subFaltaron2 = when {
            faltaronCount == 0 -> "Cobertura completa"
            ctx.potencialPerdidoFaltantes > 0.0 -> "Potencial: ~${nf.format(ctx.potencialPerdidoFaltantes)}"
            else -> "Ver listado abajo"
        }
        drawMiniBox(
            2, "FALTARON (OMITIDOS)", "$faltaronCount",
            if (faltaronCount > 0) "${100 - pctCobertura}% sin visita" else "Ningún cliente faltó",
            subFaltaron2,
            if (faltaronCount > 0) cRed else cGreen,
            if (faltaronCount > 0) cRedLight else cGreenLight
        )
        val extraAccent = when {
            ctx.fueraOtraRutaCount > 0 -> cPurple
            ctx.fueraClientesUnicosCount > 0 -> cBlue
            else -> cMuted
        }
        val extraBg = when {
            ctx.fueraOtraRutaCount > 0 -> cPurpleLight
            ctx.fueraClientesUnicosCount > 0 -> cBlueLight
            else -> cCardBg
        }
        drawMiniBox(
            3, "OTRA RUTA / EXTRA", "${ctx.fueraClientesUnicosCount}",
            if (ctx.fueraClientesUnicosCount > 0) "${ctx.fueraOtraRutaCount} otra ruta • ${ctx.fueraOtroDiaCount} otro día" else "Solo clientes de hoy",
            if (ctx.fueraClientesUnicosCount > 0) "Venta: ${nf.format(ctx.ventaFueraItinerarioDinero)}" else "$0.00 extra",
            extraAccent, extraBg
        )

        y += cardH + 10f
    }

    // 2. KPIs FINANCIEROS (2 filas x 3)
    run {
        val finGap = 8f
        val finW = (contentW - finGap * 2f) / 3f
        val finH = 44f
        fun drawFinCard(x: Float, label: String, value: String, sub: String, bg: Int, accent: Int) {
            val r = RectF(x, y, x + finW, y + finH)
            canvas.drawRoundRect(r, 7f, 7f, Paint().apply { color = bg; isAntiAlias = true })
            canvas.drawRoundRect(r, 7f, 7f, Paint().apply { color = cBorder; style = Paint.Style.STROKE; strokeWidth = 0.6f; isAntiAlias = true })
            drawEllipsizedCierre(canvas, label.uppercase(), x + 8f, y + 13f, finW - 16f, TextPaint().apply { textSize = 6.7f; color = cMuted; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true })
            drawEllipsizedCierre(canvas, value, x + 8f, y + 28f, finW - 16f, TextPaint().apply { textSize = 11.8f; color = accent; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); isAntiAlias = true })
            drawEllipsizedCierre(canvas, sub, x + 8f, y + 39f, finW - 16f, TextPaint().apply { textSize = 6.7f; color = cMuted; isAntiAlias = true })
        }

        val subBruta = when {
            ctx.ventaFueraItinerarioDinero > 0.0 ->
                "Itin: ${nf.format(ctx.ventaItinerarioDinero)} • Extra: ${nf.format(ctx.ventaFueraItinerarioDinero)}"
            ctx.metaDia > 0.0 -> {
                val pctM = ((totalVentaBruta / ctx.metaDia) * 100.0).toInt().coerceAtLeast(0)
                "Meta día: ${nf.format(ctx.metaDia)} ($pctM%)"
            }
            else -> "$ticketsConVenta tickets con venta"
        }
        drawFinCard(margin, "Venta Bruta", nf.format(totalVentaBruta), subBruta, cCardBg, cInk)
        drawFinCard(margin + finW + finGap, "Gastos del Día", "-${nf.format(totalGastos)}", "${state.gastosHoy.size} gasto(s) registrado(s)", cRedLight, cRed)
        drawFinCard(margin + 2 * (finW + finGap), "Efectivo Neto", nf.format(totalVentaNeta), "A liquidar en caja", cGreenLight, cGreen)
        y += finH + 6f

        drawFinCard(margin, "Ticket Promedio", nf.format(ticketPromedio), "Sobre $ticketsConVenta venta(s)", cCardBg, cBlue)
        drawFinCard(
            margin + finW + finGap,
            "Efectividad de Venta",
            "${"%.1f".format(efectividadVentaPct)}%",
            if (hasItinerary) "${ctx.visitadosConVentaCount} de ${ctx.programadosCount} compraron" else "$ticketsConVenta con compra",
            cCardBg,
            if (efectividadVentaPct >= 75f) cGreen else if (efectividadVentaPct >= 50f) cOrange else cRed
        )
        drawFinCard(margin + 2 * (finW + finGap), "Piezas Vendidas", "$totalPiezas pzas", "Total unidades del día", cCardBg, cInk)
        y += finH + 14f
    }

    // 3. TABLA UNIFICADA: CRONOLÓGICO DE VISITAS/VENTAS + OTRA RUTA/OTRO DÍA + FALTANTES + HISTORIAL (ÚLT. 4)
    val totalFilasTabla = ventas.size + ctx.clientesFaltantes.size
    drawSectionBanner("DETALLE CRONOLÓGICO DEL DÍA — VISITAS, VENTAS Y FALTANTES ($totalFilasTabla)", cRed)

    // Barra compacta de comportamiento del día (si hubo datos históricos)
    val totalConComp = ctx.clientesArribaCount + ctx.clientesNormalCount + ctx.clientesBajoCount + ctx.clientesRiesgoCount + ctx.clientesRecuperadosCount
    if (totalConComp > 0) {
        ensureSpace(22f)
        canvas.drawRoundRect(margin, y, margin + contentW, y + 17f, 4f, 4f, Paint().apply { color = cCardBg })
        val compResumen = buildString {
            append("COMPORTAMIENTO VS PROMEDIO:   ")
            val segs = mutableListOf<String>()
            if (ctx.clientesArribaCount > 0) segs.add("▲ ${ctx.clientesArribaCount} subieron")
            if (ctx.clientesNormalCount > 0) segs.add("● ${ctx.clientesNormalCount} normales")
            if (ctx.clientesBajoCount > 0) segs.add("▼ ${ctx.clientesBajoCount} bajaron")
            if (ctx.clientesRiesgoCount > 0) segs.add("⚠ ${ctx.clientesRiesgoCount} en riesgo/faltó")
            if (ctx.clientesRecuperadosCount > 0) segs.add("★ ${ctx.clientesRecuperadosCount} recuperados")
            append(segs.joinToString("   •   "))
        }
        drawEllipsizedCierre(
            canvas,
            compResumen,
            margin + 8f,
            y + 11.5f,
            contentW - 16f,
            TextPaint(pBold).apply { textSize = 7.3f; color = cInk }
        )
        y += 20f
    }

    // Leyenda compacta de colores y notación de historial (Últ. 6) para lectura instantánea
    run {
        val notaHistLayout = buildStaticLayoutCierre(
            "Últ. 6 visitas previas (Ant→Rec): * atendido otro día  •  \$0(v) visitado s/venta  •  \$0 no visitado  •  Prom (x/6) = prom. solo de visitas con compra",
            TextPaint(pMuted).apply { textSize = 6.8f },
            (contentW - 8f).toInt()
        )
        val leyH = 15f + notaHistLayout.height + 4f
        ensureSpace(leyH + 2f)
        val leyItems = listOf(
            Triple(cGreen, "Venta / Subió", 76f),
            Triple(cEmerald, "Recuperado", 68f),
            Triple(cOrange, "Sin vta / Bajó", 78f),
            Triple(cPurple, "Otra ruta", 58f),
            Triple(cBlue, "Otro día", 54f),
            Triple(cRed, "Faltó / Riesgo", 80f)
        )
        var lx = margin + 4f
        val ly = y + 8.5f
        leyItems.forEach { (col, txt, w) ->
            canvas.drawRoundRect(lx, ly - 5.5f, lx + 6.5f, ly + 1f, 2f, 2f, Paint().apply { color = col; isAntiAlias = true })
            canvas.drawText(txt, lx + 9.5f, ly, TextPaint(pMuted).apply { textSize = 6.9f; color = cInk })
            lx += w
        }
        canvas.save()
        canvas.translate(margin + 4f, y + 13.5f)
        notaHistLayout.draw(canvas)
        canvas.restore()
        y += leyH
    }

    fun colorComportamientoPdf(comp: ComportamientoClientePdf?): Int {
        return when (comp?.nivel) {
            NivelComportamientoPdf.ARRIBA -> cGreen
            NivelComportamientoPdf.NORMAL -> cMuted
            NivelComportamientoPdf.BAJO -> cOrange
            NivelComportamientoPdf.RIESGO -> cRed
            NivelComportamientoPdf.RECUPERADO -> cEmerald
            else -> cMuted
        }
    }

    if (ventas.isEmpty() && ctx.clientesFaltantes.isEmpty()) {
        ensureSpace(24f)
        canvas.drawText("No se registraron ventas, visitas ni clientes programados en esta fecha.", margin + 6f, y + 13f, pMuted)
        y += 22f
    } else {
        val ventaCols = listOf(
            Triple("#", margin + 4f, 26f),
            Triple("HORA", margin + 30f, 40f),
            Triple("CLIENTE / ESTABLECIMIENTO", margin + 70f, 232f),
            Triple("ESTADO", margin + 302f, 108f),
            Triple("PZAS", margin + 410f, 46f),
            Triple("TOTAL", margin + 456f, 80f)
        )
        fun drawVentasHead() = drawTableHeader(cInk, ventaCols)
        ensureSpace(44f)
        drawVentasHead()

        // 3A. VISITAS Y VENTAS EN ORDEN CRONOLÓGICO (incluye [OTRA RUTA] / [OTRO DÍA] + sublínea de comportamiento)
        ventas.forEachIndexed { index, v ->
            val subOrigen = if (v.fueraDeItinerario) {
                val tipoTxt = if (v.esDeOtraRuta) "Otra ruta" else "Otro día de esta ruta"
                "↳ $tipoTxt • Corresponde a: ${buildDestinoItinTextoCierre(v)}"
            } else null
            val subHist = buildComportamientoTextoPdf(v.comportamiento)
            val accentExtra = if (v.esDeOtraRuta) cPurple else cBlue
            val histColor = colorComportamientoPdf(v.comportamiento)

            val subOrigenLayout = subOrigen?.let {
                buildStaticLayoutCierre(it, TextPaint(pMuted).apply { textSize = 7.2f; color = accentExtra }, (contentW - 36f).toInt())
            }
            val subHistLayout = subHist?.let {
                buildStaticLayoutCierre(
                    it,
                    TextPaint(pMuted).apply {
                        textSize = 7.1f
                        color = histColor
                        typeface = if (
                            v.comportamiento?.nivel == NivelComportamientoPdf.RIESGO ||
                            v.comportamiento?.nivel == NivelComportamientoPdf.ARRIBA ||
                            v.comportamiento?.nivel == NivelComportamientoPdf.RECUPERADO
                        ) {
                            Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                        } else Typeface.SANS_SERIF
                    },
                    (contentW - 36f).toInt()
                )
            }

            val baseRowH = 18.5f
            val extraH = (subOrigenLayout?.let { it.height + 3f } ?: 0f) +
                (subHistLayout?.let { it.height + 3f } ?: 0f) +
                (if (subOrigenLayout != null || subHistLayout != null) 2f else 0f)
            val totalRowH = baseRowH + extraH
            if (ensureSpace(totalRowH + 3f)) drawVentasHead()

            val bgC = when {
                v.estado == "ANULADA" -> android.graphics.Color.rgb(245, 245, 245)
                v.fueraDeItinerario && v.esDeOtraRuta -> android.graphics.Color.rgb(250, 244, 253)
                v.fueraDeItinerario -> android.graphics.Color.rgb(241, 247, 255)
                v.estado == "VENTA" -> if (index % 2 == 0) android.graphics.Color.rgb(242, 250, 243) else android.graphics.Color.WHITE
                else -> android.graphics.Color.rgb(255, 248, 238)
            }
            canvas.drawRect(margin, y, margin + contentW, y + totalRowH, Paint().apply { color = bgC })

            val ty = y + 13f
            canvas.drawText("${index + 1}", ventaCols[0].second, ty, pMuted)
            drawEllipsizedCierre(canvas, String.format(Locale.US, "%02d:%02d", v.hora, v.minutos), ventaCols[1].second, ty, ventaCols[1].third - 4f, pText)
            val nombreMostrar = when {
                v.fueraDeItinerario && v.esDeOtraRuta -> "[OTRA RUTA] ${v.cliente}"
                v.fueraDeItinerario -> "[OTRO DÍA] ${v.cliente}"
                else -> v.cliente
            }
            drawEllipsizedCierre(
                canvas,
                nombreMostrar,
                ventaCols[2].second,
                ty,
                ventaCols[2].third - 6f,
                TextPaint(pBold).apply { color = if (v.fueraDeItinerario) accentExtra else cInk }
            )

            val estColor = when (v.estado) {
                "VENTA" -> cGreen
                "ANULADA" -> cMuted
                else -> cOrange
            }
            drawEllipsizedCierre(canvas, v.estado, ventaCols[3].second, ty, ventaCols[3].third - 4f, TextPaint(pBold).apply { textSize = 7.7f; color = estColor })
            drawEllipsizedCierre(canvas, "${v.piezas}", ventaCols[4].second, ty, ventaCols[4].third - 4f, pText)
            drawEllipsizedCierre(
                canvas,
                nf.format(v.monto),
                ventaCols[5].second,
                ty,
                ventaCols[5].third - 4f,
                TextPaint(pBold).apply { color = if (v.estado == "ANULADA") cMuted else cInk }
            )

            var curSubY = y + baseRowH
            if (subOrigenLayout != null) {
                canvas.save()
                canvas.translate(margin + 28f, curSubY)
                subOrigenLayout.draw(canvas)
                canvas.restore()
                curSubY += subOrigenLayout.height + 3f
            }
            if (subHistLayout != null) {
                canvas.save()
                canvas.translate(margin + 28f, curSubY)
                subHistLayout.draw(canvas)
                canvas.restore()
            }

            y += totalRowH
            canvas.drawLine(margin, y, margin + contentW, y, pLine)
        }

        // 3B. CLIENTES QUE FALTARON HOY (OMITIDOS DEL ITINERARIO) DENTRO DE LA MISMA TABLA + HISTORIAL
        if (ctx.clientesFaltantes.isNotEmpty()) {
            if (ensureSpace(44f)) drawVentasHead()
            canvas.drawRect(margin, y, margin + contentW, y + 18f, Paint().apply { color = cRedLight })
            val sepTitulo = buildString {
                if (hasItinerary) {
                    append("NO VISITADOS DEL ITINERARIO DE HOY — FALTANTES (${ctx.clientesFaltantes.size} DE ${ctx.programadosCount})")
                } else {
                    append("NO VISITADOS — FALTANTES (${ctx.clientesFaltantes.size})")
                }
                if (ctx.potencialPerdidoFaltantes > 0.0) {
                    append("   •   Potencial estimado perdido: ~${nf.format(ctx.potencialPerdidoFaltantes)}")
                }
            }
            drawEllipsizedCierre(
                canvas,
                sepTitulo,
                margin + 8f,
                y + 12.2f,
                contentW - 16f,
                TextPaint(pBold).apply { textSize = 7.6f; color = cRedDark }
            )
            y += 18f
            canvas.drawLine(margin, y, margin + contentW, y, Paint().apply { color = cRed; strokeWidth = 0.6f })

            ctx.clientesFaltantes.forEachIndexed { idx, om ->
                val subHistOm = buildComportamientoTextoPdf(om.comportamiento)
                val histColorOm = colorComportamientoPdf(om.comportamiento)
                val subHistOmLayout = subHistOm?.let {
                    buildStaticLayoutCierre(
                        it,
                        TextPaint(pMuted).apply {
                            textSize = 7.1f
                            color = histColorOm
                            typeface = if (
                                om.comportamiento?.nivel == NivelComportamientoPdf.RIESGO ||
                                om.comportamiento?.nivel == NivelComportamientoPdf.RECUPERADO
                            ) {
                                Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                            } else Typeface.SANS_SERIF
                        },
                        (contentW - 36f).toInt()
                    )
                }
                val baseOmH = 18.5f
                val totalOmH = baseOmH + (subHistOmLayout?.let { it.height + 5f } ?: 0f)
                if (ensureSpace(totalOmH + 3f)) drawVentasHead()

                val bgOm = if (idx % 2 == 0) android.graphics.Color.rgb(255, 243, 244) else android.graphics.Color.rgb(255, 249, 249)
                canvas.drawRect(margin, y, margin + contentW, y + totalOmH, Paint().apply { color = bgOm })

                val ty = y + 13f
                canvas.drawText("#${om.ordenVisita}", ventaCols[0].second, ty, TextPaint(pBold).apply { color = cRed; textSize = 7.6f })
                drawEllipsizedCierre(canvas, "--:--", ventaCols[1].second, ty, ventaCols[1].third - 4f, pMuted)
                val etiquetaCli = if (om.nombreDueno.isNotBlank() && !om.nombreDueno.equals(om.nombreNegocio, ignoreCase = true)) {
                    "${om.nombreNegocio} • ${om.nombreDueno}"
                } else {
                    om.nombreNegocio
                }
                drawEllipsizedCierre(canvas, etiquetaCli, ventaCols[2].second, ty, ventaCols[2].third - 6f, pBold)
                drawEllipsizedCierre(canvas, "FALTÓ (SIN VISITA)", ventaCols[3].second, ty, ventaCols[3].third - 4f, TextPaint(pBold).apply { color = cRed; textSize = 7.5f })
                drawEllipsizedCierre(canvas, "0", ventaCols[4].second, ty, ventaCols[4].third - 4f, pMuted)
                drawEllipsizedCierre(canvas, nf.format(0.0), ventaCols[5].second, ty, ventaCols[5].third - 4f, TextPaint(pBold).apply { color = cRed })

                if (subHistOmLayout != null) {
                    canvas.save()
                    canvas.translate(margin + 28f, y + baseOmH)
                    subHistOmLayout.draw(canvas)
                    canvas.restore()
                }

                y += totalOmH
                canvas.drawLine(margin, y, margin + contentW, y, pLine)
            }
        } else if (hasItinerary) {
            if (ensureSpace(22f)) drawVentasHead()
            canvas.drawRect(margin, y, margin + contentW, y + 20f, Paint().apply { color = cGreenLight })
            canvas.drawText(
                "✓ Cumplimiento 100%: los ${ctx.programadosCount} clientes programados en el itinerario de hoy fueron visitados.",
                margin + 10f,
                y + 13.5f,
                TextPaint(pBold).apply { color = cGreen; textSize = 8.1f }
            )
            y += 20f
            canvas.drawLine(margin, y, margin + contentW, y, pLine)
        }

        // Fila totales unificada al pie de la tabla
        ensureSpace(34f)
        canvas.drawRect(margin, y, margin + contentW, y + 30f, Paint().apply { color = cCardBg })
        val resumenLinea1 = buildString {
            append("TOTALES DEL DÍA: $ticketsConVenta venta(s)  •  $totalPiezas pza(s)")
            if (hasItinerary) append("  •  Faltaron: ${ctx.clientesFaltantes.size}/${ctx.programadosCount}")
        }
        drawEllipsizedCierre(
            canvas,
            resumenLinea1,
            margin + 8f,
            y + 12f,
            ventaCols[5].second - margin - 14f,
            pBold
        )
        val detalleExtraTxt = buildString {
            append("Itinerario hoy: ${nf.format(ctx.ventaItinerarioDinero)}   |   Fuera de itinerario / Otra ruta: ${nf.format(ctx.ventaFueraItinerarioDinero)}")
            if (ctx.fueraClientesUnicosCount > 0) {
                append(" (${ctx.fueraOtraRutaCount} otra ruta, ${ctx.fueraOtroDiaCount} otro día)")
            }
        }
        drawEllipsizedCierre(
            canvas,
            detalleExtraTxt,
            margin + 8f,
            y + 23.5f,
            ventaCols[5].second - margin - 14f,
            TextPaint(pMuted).apply { textSize = 7.3f }
        )
        canvas.drawText(
            nf.format(totalVentaBruta),
            ventaCols[5].second,
            y + 19f,
            TextPaint(pBold).apply { textSize = 9.5f; color = cGreen }
        )
        y += 36f
    }

    // 4. DETALLE DE GASTOS DEL DÍA
    if (state.gastosHoy.isNotEmpty()) {
        drawSectionBanner("DETALLE DE GASTOS DEL DÍA (${state.gastosHoy.size})", cOrange)
        val gastoCols = listOf(
            Triple("CATEGORÍA", margin + 6f, 134f),
            Triple("DESCRIPCIÓN", margin + 140f, 316f),
            Triple("MONTO", margin + 456f, 80f)
        )
        fun drawGastoHead() = drawTableHeader(android.graphics.Color.rgb(70, 75, 82), gastoCols)
        ensureSpace(42f)
        drawGastoHead()

        state.gastosHoy.forEachIndexed { idx, gasto ->
            if (ensureSpace(20f)) drawGastoHead()
            if (idx % 2 == 0) canvas.drawRect(margin, y, margin + contentW, y + 19f, Paint().apply { color = cZebra })
            val ty = y + 13f
            drawEllipsizedCierre(canvas, gasto.categoria.uppercase(), gastoCols[0].second, ty, gastoCols[0].third - 6f, pBold)
            drawEllipsizedCierre(canvas, gasto.descripcion, gastoCols[1].second, ty, gastoCols[1].third - 6f, pText)
            drawEllipsizedCierre(canvas, "-${nf.format(gasto.monto)}", gastoCols[2].second, ty, gastoCols[2].third - 4f, TextPaint(pBold).apply { color = cRed })
            y += 19f
            canvas.drawLine(margin, y, margin + contentW, y, pLine)
        }
        ensureSpace(24f)
        canvas.drawRect(margin, y, margin + contentW, y + 21f, Paint().apply { color = cRedLight })
        canvas.drawText("TOTAL GASTOS DEL DÍA", margin + 8f, y + 14f, TextPaint(pBold).apply { color = cRed })
        canvas.drawText("-${nf.format(totalGastos)}", gastoCols[2].second, y + 14f, TextPaint(pBold).apply { color = cRed })
        y += 26f
    }

    drawFooter(canvas, currentPageNumber, includeQr = true)
    pdfDocument.finishPage(page)

    val folder = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
    if (folder?.exists() == false) folder.mkdirs()
    val safeRuta = state.rutaNombre.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "Ruta" }
    val name = "Cierre_${safeRuta}_${SimpleDateFormat("ddMMyy_HHmmss", Locale.US).format(fechaReferencia)}.pdf"
    val file = File(folder, name)
    FileOutputStream(file).use { out ->
        pdfDocument.writeTo(out)
    }
    pdfDocument.close()
    return file
}

fun abrirPdfCierre(context: Context, file: File) {
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply { setDataAndType(uri, "application/pdf"); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        context.startActivity(Intent.createChooser(intent, "Abrir Reporte"))
    } catch (e: Exception) { }
}
