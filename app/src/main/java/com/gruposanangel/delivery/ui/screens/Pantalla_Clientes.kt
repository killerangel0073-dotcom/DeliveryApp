package com.gruposanangel.delivery.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.material3.pulltorefresh.*
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.compose.rememberNavController
import coil.compose.AsyncImage
import com.gruposanangel.delivery.R
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.data.AppDatabase
import com.gruposanangel.delivery.data.FirebaseDataSource
import com.gruposanangel.delivery.Plantilla_Cliente
import com.gruposanangel.delivery.data.RepositoryCliente
import com.gruposanangel.delivery.ui.theme.*
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun PantallaClientes(
    navController: NavController, 
    repository: RepositoryCliente?, 
    ventaRepo: com.gruposanangel.delivery.VentaRepository? = null,
    repoRuta: com.gruposanangel.delivery.data.RepositoryRuta? = null,
    isAdmin: Boolean = false
) {
    val isPreview = LocalInspectionMode.current
    if (isPreview || repository == null) {
        PantallaClientesContent(
            uiState = ClienteUiState(clientes = listOf(
                Plantilla_Cliente("1", "Tienda A", "Juan", "", true, valor = "alto"), 
                Plantilla_Cliente("2", "Abarrotes B", "Mary", "", true, valor = "medio")
            )),
            onSearchQueryChanged = {}, onClienteClick = {}, onCarritoClick = {}, onNuevoCliente = {}, isAdmin = isAdmin, onEditClick = {}, onToggleCiclo = {}
        )
    } else {
        val context = LocalContext.current
        val db = AppDatabase.getDatabase(context)
        val repoUsuario = RepositoryUsuario(FirebaseDataSource(), db.usuarioDao())
        
        val viewModel: ClienteViewModel = viewModel(factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = 
                ClienteViewModel(repository, repoRuta, repoUsuario, ventaRepo) as T
        })
        val uiState by viewModel.uiState.collectAsState()
        val snackbarHostState = remember { SnackbarHostState() }
        val haptic = LocalHapticFeedback.current
        
        // 🔥 Escuchar eventos de sincronización para el Snackbar y Vibración
        LaunchedEffect(Unit) {
            viewModel.syncEvents.collect { event ->
                when(event) {
                    is SyncEvent.Success -> {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        snackbarHostState.showSnackbar(event.message)
                    }
                    is SyncEvent.Error -> {
                        snackbarHostState.showSnackbar(event.message)
                    }
                }
            }
        }
        
        LaunchedEffect(isAdmin) {
            viewModel.configurarModo(isAdmin)
        }
        
        LaunchedEffect(Unit) {
            // Siempre intentamos sincronizar al entrar para asegurar frescura
            viewModel.syncData(context)
        }

        PantallaClientesContent(
            uiState = uiState,
            onSearchQueryChanged = { viewModel.onSearchQueryChanged(it) },
            onClienteClick = { id -> navController.navigate("detalle_cliente/$id?origen=Clientes") },
            onCarritoClick = { id -> navController.navigate("pantalla_ventas/$id?isAdminOverride=$isAdmin") },
            onNuevoCliente = { navController.navigate("crear_cliente") },
            isAdmin = isAdmin,
            onEditClick = { id -> navController.navigate("editar_cliente/$id") },
            onToggleCiclo = { viewModel.toggleFiltroCicloAnterior() },
            onRefresh = { viewModel.syncData(context, forceManual = true) },
            snackbarHostState = snackbarHostState
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PantallaClientesContent(
    uiState: ClienteUiState, 
    onSearchQueryChanged: (String) -> Unit, 
    onClienteClick: (String) -> Unit, 
    onCarritoClick: (String) -> Unit, 
    onNuevoCliente: () -> Unit, 
    isAdmin: Boolean, 
    onEditClick: (String) -> Unit,
    onToggleCiclo: () -> Unit,
    onRefresh: () -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() }
) {
    val fmtMoneda = java.text.NumberFormat.getCurrencyInstance(java.util.Locale.forLanguageTag("es-MX"))
    val isDark = ThemeConfig.isActuallyDark // ✅ Sincronizado con tu configuración de tema

    // 🔥 Colores de fondo optimizados por tema
    val fondoVisitado = if (isDark) Color(0xFF251010) else Color(0xFFFFEBEE)

    // 🔥 FIX DEFINITIVO: Estado local puro para el buscador. 
    // NO sincronizar con el ViewModel para evitar que el cursor salte.
    var textFieldValue by remember { mutableStateOf(TextFieldValue(uiState.searchQuery)) }

    val listState = rememberLazyListState()

    // ✨ AUTO-SCROLL AL PRINCIPIO CUANDO CAMBIEN LOS DATOS (Búsqueda o filtros)
    LaunchedEffect(uiState.clientes.size, uiState.filtrandoSoloCicloAnterior) {
        if (uiState.clientes.isNotEmpty()) {
            listState.animateScrollToItem(0)
        }
    }

    // ✨ RELOJ DE ANIMACIÓN MAESTRO (Optimización de rendimiento)
    val infiniteTransition = rememberInfiniteTransition(label = "masterGlowTransition")
    val masterAlpha by infiniteTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 0.8f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "masterAlpha"
    )

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            FloatingActionButton(onClick = onNuevoCliente, containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary, shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.PersonAdd, null); Spacer(Modifier.width(8.dp)); Text("NUEVO", fontWeight = FontWeight.Black)
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(
            start = 16.dp, 
            end = 16.dp, 
            top = padding.calculateTopPadding(), 
            bottom = padding.calculateBottomPadding()
        )) {
            if (uiState.isSyncing) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .padding(vertical = 2.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                )
            }

            // 🔥 CABECERA DE RUTA DE HOY
            if (uiState.visitasPasadasCount > 0 || uiState.esRutaVacia) {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f))
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.EditNote, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                val textoCabecera = if (uiState.esRutaVacia) "SIN RUTA PROGRAMADA" else "MI RUTA DE HOY"
                                val diaFull = when(uiState.diaHoy) {
                                    "Lun" -> "LUNES"
                                    "Mar" -> "MARTES"
                                    "Mie" -> "MIÉRCOLES"
                                    "Jue" -> "JUEVES"
                                    "Vie" -> "VIERNES"
                                    "Sab" -> "SÁBADO"
                                    "Dom" -> "DOMINGO"
                                    else -> uiState.diaHoy.uppercase()
                                }
                                Column {
                                    Text("$textoCabecera ($diaFull SEMANA ${uiState.cicloHoy})", fontWeight = FontWeight.Black, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                                    // INDICADOR DE TIEMPO REAL
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(6.dp).clip(CircleShape).background(if (uiState.isRealtimeActive) DelisaGreen else Color.Gray))
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = if (uiState.isRealtimeActive) "Conectado en tiempo real" else "Modo Offline",
                                            fontSize = 8.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (uiState.isRealtimeActive) DelisaGreen else Color.Gray
                                        )
                                    }
                                }
                            }

                            // 🔥 BOTÓN DE SINCRONIZACIÓN: Ahora en la mera esquina superior y más grande
                            Column(horizontalAlignment = Alignment.End) {
                                IconButton(
                                    onClick = onRefresh, 
                                    enabled = !uiState.isSyncing,
                                    modifier = Modifier.size(40.dp).offset(x = 8.dp, y = (-8).dp)
                                ) {
                                    val rotation by animateFloatAsState(
                                        targetValue = if (uiState.isSyncing) 360f else 0f,
                                        animationSpec = if (uiState.isSyncing) infiniteRepeatable(tween(1000, easing = LinearEasing)) else tween(0),
                                        label = "syncIconRotation"
                                    )
                                    Icon(
                                        Icons.Default.Refresh, 
                                        null, 
                                        modifier = Modifier.size(24.dp).graphicsLayer { rotationZ = rotation },
                                        tint = if (uiState.isSyncing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                                    )
                                }
                            }
                        }
                        
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                if (!uiState.esRutaVacia) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("${uiState.visitasPasadasCount} CLIENTES", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Spacer(Modifier.width(8.dp))
                                        Surface(
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                                            shape = RoundedCornerShape(4.dp)
                                        ) {
                                            Text(
                                                text = uiState.nombrePerfilActivo.uppercase(),
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Black,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                    
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text(
                                            text = fmtMoneda.format(uiState.ventaHoyPerfil),
                                            fontWeight = FontWeight.Black,
                                            fontSize = 20.sp,
                                            color = if (uiState.ventaHoyPerfil >= uiState.metaVentaPasada && uiState.metaVentaPasada > 0) DelisaGreen else DelisaRed
                                        )
                                        Text(
                                            text = " / OBJETIVO ${fmtMoneda.format(uiState.metaVentaPasada)}", 
                                            fontWeight = FontWeight.Bold, 
                                            fontSize = 12.sp, 
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(bottom = 2.dp, start = 4.dp)
                                        )
                                    }
                                } else {
                                    Text("No tienes clientes asignados para este ciclo.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            
                            // 🔥 FILTRO (Abajo del botón de sincronización)
                            if (!isAdmin) {
                                FilterChip(
                                    selected = uiState.filtrandoSoloCicloAnterior,
                                    onClick = onToggleCiclo,
                                    label = { Text(if (uiState.filtrandoSoloCicloAnterior) "VER TODO" else "VER MI RUTA", fontSize = 10.sp, fontWeight = FontWeight.Black) },
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.height(28.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = textFieldValue, 
                onValueChange = {
                    textFieldValue = it
                    onSearchQueryChanged(it.text)
                },
                placeholder = { 
                    val label = if (uiState.totalClientes > 0) "Buscar Cliente (${uiState.totalClientes} disponibles)" else "Buscar negocio..."
                    Text(label) 
                },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.primary) }, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = MaterialTheme.colorScheme.primary, cursorColor = MaterialTheme.colorScheme.primary)
            )
            Spacer(Modifier.height(16.dp))
            if (uiState.isLoading) { Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = MaterialTheme.colorScheme.primary) } }
            else {
                // 🚀 CÁLCULO DE CONTADORES SEGURO
                val listaActual = uiState.clientes
                val totalRuta = listaActual.count { it.visitadoAnteriormente }
                val completadosRuta = listaActual.count { it.visitadoAnteriormente && it.yaVisitadoHoy }
                val totalVisitadosHoy = listaActual.count { it.yaVisitadoHoy }

                // 🚀 AGRUPAR CLIENTES PARA ENCABEZADOS
                val grupos = remember(listaActual) {
                    listaActual.groupBy { 
                        when {
                            it.visitadoAnteriormente && !it.yaVisitadoHoy -> 0 // Ruta Pendiente
                            it.yaVisitadoHoy -> 1                             // Visitados
                            else -> 2                                         // Globales
                        }
                    }
                }

                PullToRefreshBox(
                    isRefreshing = uiState.isSyncing,
                    onRefresh = { onRefresh() },
                    modifier = Modifier.fillMaxSize()
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(), 
                        verticalArrangement = Arrangement.spacedBy(10.dp), 
                        contentPadding = PaddingValues(bottom = 80.dp)
                    ) {
                        val categoriasOrdenadas = grupos.keys.sorted()
                        
                        categoriasOrdenadas.forEach { categoria ->
                            item(key = "header_section_$categoria") {
                                val (titulo, icono, color) = when(categoria) {
                                    0 -> Triple("MI RUTA DE HOY ($completadosRuta / $totalRuta COMPLETADOS)", Icons.Default.Route, MaterialTheme.colorScheme.primary)
                                    1 -> Triple("VISITADOS / VENTAS DE HOY ( $totalVisitadosHoy )", Icons.Default.CheckCircle, DelisaRed)
                                    else -> Triple("MÁS CLIENTES (SIN PROGRAMAR)", Icons.Default.Public, Color.Gray)
                                }
                                HeaderSeccionCliente(titulo, icono, color)
                            }

                            val itemsEnCategoria = grupos[categoria] ?: emptyList()
                            items(itemsEnCategoria, key = { "item_${it.id}_cat_$categoria" }) { cliente ->
                                val interactionSource = remember { MutableInteractionSource() }
                                val isPressed by interactionSource.collectIsPressedAsState()
                                
                                val scale by animateFloatAsState(
                                    targetValue = if (isPressed) 0.97f else 1f,
                                    animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow),
                                    label = "clientCardScale"
                                )

                                Card(
                                    shape = RoundedCornerShape(24.dp), 
                                    colors = CardDefaults.cardColors(
                                        containerColor = if (cliente.yaVisitadoHoy) fondoVisitado else MaterialTheme.colorScheme.surface
                                    ), 
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer {
                                            scaleX = scale
                                            scaleY = scale
                                        }
                                        .shadow(if (isPressed) 2.dp else 4.dp, RoundedCornerShape(24.dp))
                                        .clickable(
                                            interactionSource = interactionSource,
                                            indication = ripple(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                                            onClick = { onClienteClick(cliente.id) }
                                        )
                                ) {
                                    val colorGlow = if (cliente.yaVisitadoHoy) Color.Transparent else when(cliente.valor.lowercase()) {
                                        "alto" -> DelisaGreen
                                        "medio" -> DelisaYellow
                                        "bajo" -> DelisaRed
                                        else -> Color.Gray
                                    }

                                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        // Foto con Efecto Neon Glow Moderno (Usa alpha maestro)
                                        Box(
                                            modifier = Modifier
                                                .size(80.dp)
                                                .drawBehind {
                                                    if (!cliente.yaVisitadoHoy) {
                                                        drawCircle(
                                                            brush = Brush.radialGradient(
                                                                colors = listOf(colorGlow.copy(alpha = masterAlpha * 0.4f), Color.Transparent),
                                                                center = center,
                                                                radius = size.width * 0.7f
                                                            ),
                                                            radius = size.width * 0.7f
                                                        )
                                                    }
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Surface(
                                                modifier = Modifier.size(70.dp),
                                                shape = RoundedCornerShape(18.dp),
                                                color = if (cliente.yaVisitadoHoy) Color.Transparent else MaterialTheme.colorScheme.surface,
                                                border = BorderStroke(
                                                    width = 1.5.dp,
                                                    brush = Brush.linearGradient(
                                                        0.0f to (if (cliente.yaVisitadoHoy) Color.LightGray.copy(0.4f) else colorGlow).copy(alpha = 0.8f),
                                                        0.5f to (if (cliente.yaVisitadoHoy) Color.LightGray.copy(0.2f) else colorGlow).copy(alpha = 0.2f),
                                                        1.0f to (if (cliente.yaVisitadoHoy) Color.LightGray.copy(0.4f) else colorGlow).copy(alpha = 0.8f)
                                                    )
                                                ),
                                                tonalElevation = if (cliente.yaVisitadoHoy) 0.dp else 2.dp
                                            ) {
                                                AsyncImage(
                                                    model = cliente.fotografiaCliente, 
                                                    contentDescription = null, 
                                                    placeholder = painterResource(R.drawable.repartidor), 
                                                    error = painterResource(R.drawable.repartidor), 
                                                    contentScale = ContentScale.Crop, 
                                                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp))
                                                )
                                            }
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = cliente.nombreNegocio, 
                                                    fontWeight = FontWeight.Black, 
                                                    fontSize = 16.sp, 
                                                    color = if (cliente.yaVisitadoHoy) {
                                                        if (isDark) Color.White.copy(0.7f) else Color.Black.copy(0.7f)
                                                    } else MaterialTheme.colorScheme.onSurface
                                                )
                                                if (cliente.yaVisitadoHoy) {
                                                    Spacer(Modifier.width(6.dp))
                                                    Icon(Icons.Default.CheckCircle, null, tint = DelisaRed, modifier = Modifier.size(16.dp))
                                                } else if (!cliente.yaVisitadoHoy && cliente.visitadoAnteriormente) {
                                                    Spacer(Modifier.width(6.dp))
                                                    Box(Modifier.clip(CircleShape).background(DelisaBlue.copy(alpha = 0.2f)).size(16.dp), contentAlignment = Alignment.Center) {
                                                        Icon(Icons.Default.EditNote, null, tint = DelisaBlueDark, modifier = Modifier.size(10.dp))
                                                    }
                                                }
                                            }
                                            Text(
                                                text = cliente.nombreDueno, 
                                                color = if (cliente.yaVisitadoHoy) {
                                                    if (isDark) Color.White.copy(0.5f) else Color.Black.copy(0.5f)
                                                } else MaterialTheme.colorScheme.onSurfaceVariant, 
                                                fontSize = 13.sp
                                            )
                                            Spacer(Modifier.height(4.dp))
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                // 🟢 NUEVO: MONTO VENDIDO HOY (A la izquierda de Visitado)
                                                if (cliente.yaVisitadoHoy) {
                                                    Box(
                                                        Modifier
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .background(DelisaRed.copy(alpha = 0.12f))
                                                            .padding(horizontal = 8.dp, vertical = 2.dp)
                                                    ) {
                                                        Text(
                                                            text = fmtMoneda.format(cliente.montoCompraHoy),
                                                            color = DelisaRed,
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.ExtraBold
                                                        )
                                                    }
                                                    Spacer(Modifier.width(6.dp))
                                                }

                                                // 🔴 NUEVO BADGE: VISITADO (En Rojo para combinar)
                                                if (cliente.yaVisitadoHoy) {
                                                    Box(
                                                        Modifier
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .background(DelisaRed)
                                                            .padding(horizontal = 8.dp, vertical = 2.dp)
                                                    ) {
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                            Icon(Icons.Default.Check, null, tint = Color.White, modifier = Modifier.size(10.dp))
                                                            Spacer(Modifier.width(4.dp))
                                                            Text("VISITADO", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Black)
                                                        }
                                                    }
                                                }

                                                // 1. BADGE HISTÓRICO (Solo si NO se ha visitado hoy)
                                                if (cliente.visitadoAnteriormente && !cliente.yaVisitadoHoy) {
                                                    val colorBadge = if (cliente.montoCompraPasada > 0) DelisaBlueDark else Color.Gray
                                                    val fondoBadge = if (cliente.montoCompraPasada > 0) DelisaBlue.copy(alpha = 0.12f) else Color.Gray.copy(alpha = 0.1f)
                                                    
                                                    Box(
                                                        Modifier
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .background(fondoBadge)
                                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                                    ) {
                                                        Text(
                                                            text = fmtMoneda.format(cliente.montoCompraPasada),
                                                            color = colorBadge,
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.ExtraBold
                                                        )
                                                    }
                                                    Spacer(Modifier.width(6.dp))
                                                }

                                                // 2. BADGE DE DISTANCIA (Solo si NO se ha visitado hoy)
                                                if (cliente.distanciaTexto.isNotEmpty() && !cliente.yaVisitadoHoy) {
                                                    val enRango = cliente.distanciaMetros in 0f..200f
                                                    val colorTexto = if (enRango) Color(0xFF4CAF50) else MaterialTheme.colorScheme.primary
                                                    val colorFondo = colorTexto.copy(alpha = 0.12f)

                                                    Box(
                                                        Modifier
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .background(colorFondo)
                                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                                    ) {
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                            Icon(
                                                                Icons.Default.LocationOn,
                                                                null,
                                                                tint = colorTexto,
                                                                modifier = Modifier.size(10.dp)
                                                            )
                                                            Spacer(Modifier.width(2.dp))
                                                            Text(
                                                                cliente.distanciaTexto,
                                                                color = colorTexto,
                                                                fontSize = 10.sp,
                                                                fontWeight = FontWeight.Bold
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        Surface(
                                            onClick = { if (isAdmin) onEditClick(cliente.id) else onCarritoClick(cliente.id) },
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                                            modifier = Modifier.size(42.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = if (isAdmin) Icons.Default.EditNote else Icons.Default.ShoppingCart,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(24.dp)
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
        }
    }
}

@Composable
fun HeaderSeccionCliente(titulo: String, icono: androidx.compose.ui.graphics.vector.ImageVector, color: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icono, null, tint = color.copy(alpha = 0.8f), modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = titulo,
            fontSize = 10.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 1.sp,
            color = color.copy(alpha = 0.8f)
        )
        Spacer(Modifier.width(8.dp))
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            thickness = 1.dp,
            color = color.copy(alpha = 0.15f)
        )
    }
}

@Preview(showBackground = true, showSystemUi = true, name = "Clientes - Lista")
@Composable
fun PantallaClientesPreview() {
    val clientes = listOf(Plantilla_Cliente("1", "Abarrotes La Pasadita", "Don Chon", "", true, valor = "alto"))
    DeliveryTheme { PantallaClientesContent(ClienteUiState(clientes = clientes, isLoading = false), {}, {}, {}, {}, true, {}, {}, {}) }
}

@Preview(showBackground = true, showSystemUi = true, name = "Clientes - Cargando")
@Composable
fun PantallaClientesLoadingPreview() {
    DeliveryTheme { PantallaClientesContent(ClienteUiState(isLoading = true), {}, {}, {}, {}, false, {}, {}, {}) }
}
