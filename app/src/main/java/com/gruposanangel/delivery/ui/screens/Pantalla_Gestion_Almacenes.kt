package com.gruposanangel.delivery.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.gruposanangel.delivery.data.RutaEntity
import com.gruposanangel.delivery.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Pantalla_Gestion_Almacenes(navController: NavController) {
    val viewModel: AlmacenViewModel = viewModel()
    val uiState by viewModel.uiState.collectAsState()
    
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Almacenes", "Rutas Base")
    
    var showAddAlmacenDialog by remember { mutableStateOf(false) }
    var showAddRutaDialog by remember { mutableStateOf(false) }
    
    var showEditAlmacenDialog by remember { mutableStateOf<AlmacenEntity?>(null) }
    var showDeleteAlmacenDialog by remember { mutableStateOf<String?>(null) }
    
    var showEditRutaDialog by remember { mutableStateOf<RutaEntity?>(null) }
    var showDeleteRutaDialog by remember { mutableStateOf<String?>(null) }
    
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { 
                        Text(if (selectedTab == 0) "Gestión de Almacenes" else "Gestión de Rutas Base", fontWeight = FontWeight.Black) 
                    },
                    navigationIcon = {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "Atrás")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground
                    )
                )
                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = MaterialTheme.colorScheme.background,
                    contentColor = DelisaRed,
                    indicator = { tabPositions ->
                        TabRowDefaults.SecondaryIndicator(
                            Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                            color = DelisaRed
                        )
                    }
                ) {
                    tabs.forEachIndexed { index, title ->
                        Tab(
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            text = { 
                                Text(
                                    title, 
                                    fontWeight = if (selectedTab == index) FontWeight.Black else FontWeight.Medium,
                                    color = if (selectedTab == index) DelisaRed else MaterialTheme.colorScheme.onSurfaceVariant
                                ) 
                            }
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { 
                    if (selectedTab == 0) showAddAlmacenDialog = true 
                    else showAddRutaDialog = true 
                },
                containerColor = DelisaRed,
                contentColor = Color.White,
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = "Añadir")
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (uiState.isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = DelisaRed
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (selectedTab == 0) {
                        // VISTA DE ALMACENES
                        item {
                            Text(
                                "Almacenes Registrados",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Black,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                        }
                        
                        items(uiState.almacenes) { almacen ->
                            AlmacenCard(
                                nombre = almacen.nombre,
                                tipo = almacen.tipo ?: "Sin tipo",
                                onEdit = { showEditAlmacenDialog = almacen },
                                onDelete = { showDeleteAlmacenDialog = almacen.nombre }
                            )
                        }
                        
                        if (uiState.almacenes.isEmpty()) {
                            item {
                                EmptyStateMessage("No hay almacenes registrados")
                            }
                        }
                    } else {
                        // VISTA DE RUTAS
                        item {
                            Text(
                                "Rutas Comerciales",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Black,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                        }
                        
                        items(uiState.rutas) { ruta ->
                            val almacenVinculado = uiState.rutaToAlmacen[ruta.id] ?: "Sin almacén"
                            val heredaDe = uiState.rutaToClientesId[ruta.id]
                            RutaBaseCard(
                                nombre = ruta.nombre,
                                almacen = almacenVinculado,
                                heredaDe = heredaDe,
                                onEdit = { showEditRutaDialog = ruta },
                                onDelete = { showDeleteRutaDialog = ruta.id }
                            )
                        }
                        
                        if (uiState.rutas.isEmpty()) {
                            item {
                                EmptyStateMessage("No hay rutas registradas")
                            }
                        }
                    }
                }
            }
        }
    }
    
    // --- DIÁLOGOS DE ALMACÉN ---
    if (showAddAlmacenDialog) {
        var nombre by remember { mutableStateOf("") }
        var tipoSeleccionado by remember { mutableStateOf(uiState.tiposDisponibles.firstOrNull() ?: "ALMACEN VEHICULAR") }
        var expandedTipo by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showAddAlmacenDialog = false },
            title = { Text("Nuevo Almacén", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    OutlinedTextField(
                        value = nombre,
                        onValueChange = { nombre = it },
                        label = { Text("Nombre del Almacén") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = DelisaRed, focusedLabelColor = DelisaRed)
                    )

                    Text("Tipo de Almacén", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = DelisaRed)

                    ExposedDropdownMenuBox(
                        expanded = expandedTipo,
                        onExpandedChange = { expandedTipo = !expandedTipo }
                    ) {
                        OutlinedTextField(
                            value = tipoSeleccionado,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Tipo") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expandedTipo) },
                            modifier = Modifier.menuAnchor().fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = DelisaRed, focusedLabelColor = DelisaRed)
                        )
                        ExposedDropdownMenu(
                            expanded = expandedTipo,
                            onDismissRequest = { expandedTipo = false }
                        ) {
                            uiState.tiposDisponibles.forEach { tipo ->
                                DropdownMenuItem(
                                    text = { Text(tipo) },
                                    onClick = { 
                                        tipoSeleccionado = tipo
                                        expandedTipo = false 
                                    }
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
                            viewModel.crearAlmacen(nombre, tipoSeleccionado) { 
                                showAddAlmacenDialog = false 
                            } 
                        } 
                    }, 
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed)
                ) { Text("CREAR") }
            },
            dismissButton = {
                TextButton(onClick = { showAddAlmacenDialog = false }) { Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        )
    }

    showEditAlmacenDialog?.let { entity ->
        var nombre by remember { mutableStateOf(entity.nombre) }
        AlertDialog(
            onDismissRequest = { showEditAlmacenDialog = null },
            title = { Text("Editar Almacén", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = nombre,
                    onValueChange = { nombre = it },
                    label = { Text("Nombre del Almacén") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = DelisaGreen, focusedLabelColor = DelisaGreen)
                )
            },
            confirmButton = {
                Button(onClick = { if (nombre.isNotBlank() && nombre != entity.nombre) { viewModel.editarAlmacen(entity.nombre, nombre) { showEditAlmacenDialog = null } } else { showEditAlmacenDialog = null } }, colors = ButtonDefaults.buttonColors(containerColor = DelisaGreen)) { Text("GUARDAR") }
            },
            dismissButton = {
                TextButton(onClick = { showEditAlmacenDialog = null }) { Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        )
    }

    showDeleteAlmacenDialog?.let { nombre ->
        AlertDialog(
            onDismissRequest = { showDeleteAlmacenDialog = null },
            title = { Text("¿Eliminar Almacén?", fontWeight = FontWeight.Bold) },
            text = { Text("¿Estás seguro de que deseas eliminar el almacén '$nombre'? Esta acción no se puede deshacer.") },
            confirmButton = {
                Button(onClick = { viewModel.eliminarAlmacen(nombre); showDeleteAlmacenDialog = null }, colors = ButtonDefaults.buttonColors(containerColor = DelisaRed)) { Text("ELIMINAR") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAlmacenDialog = null }) { Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        )
    }

    // --- DIÁLOGOS DE RUTA ---
    if (showAddRutaDialog) {
        var nombreRuta by remember { mutableStateOf("") }
        var almacenSeleccionado by remember { mutableStateOf(uiState.almacenes.firstOrNull()?.nombre ?: "") }
        var isComplementaria by remember { mutableStateOf(false) }
        var rutaReferencia by remember { mutableStateOf(uiState.rutas.firstOrNull()?.nombre ?: "") }
        
        var expandedAlmacen by remember { mutableStateOf(false) }
        var expandedRutaRef by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showAddRutaDialog = false },
            title = { Text("Nueva Ruta Base", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    OutlinedTextField(
                        value = nombreRuta,
                        onValueChange = { nombreRuta = it },
                        label = { Text("Nombre de la Ruta (ej: Ruta 1C)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = DelisaRed, focusedLabelColor = DelisaRed)
                    )

                    Text("Suministro de Inventario", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = DelisaRed)

                    ExposedDropdownMenuBox(
                        expanded = expandedAlmacen,
                        onExpandedChange = { expandedAlmacen = !expandedAlmacen }
                    ) {
                        OutlinedTextField(
                            value = almacenSeleccionado,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Almacén") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expandedAlmacen) },
                            modifier = Modifier.menuAnchor().fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = DelisaRed, focusedLabelColor = DelisaRed)
                        )
                        ExposedDropdownMenu(
                            expanded = expandedAlmacen,
                            onDismissRequest = { expandedAlmacen = false }
                        ) {
                            uiState.almacenes.forEach { alm ->
                                DropdownMenuItem(
                                    text = { Text(alm.nombre) },
                                    onClick = { 
                                        almacenSeleccionado = alm.nombre
                                        expandedAlmacen = false 
                                    }
                                )
                            }
                        }
                    }

                    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { isComplementaria = !isComplementaria }
                    ) {
                        Checkbox(
                            checked = isComplementaria,
                            onCheckedChange = { isComplementaria = it },
                            colors = CheckboxDefaults.colors(checkedColor = DelisaRed)
                        )
                        Text("¿Es ruta complementaria?", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }

                    if (isComplementaria) {
                        Text("Heredar Clientes de:", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = DelisaRed)
                        
                        ExposedDropdownMenuBox(
                            expanded = expandedRutaRef,
                            onExpandedChange = { expandedRutaRef = !expandedRutaRef }
                        ) {
                            OutlinedTextField(
                                value = rutaReferencia,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Ruta Principal") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expandedRutaRef) },
                                modifier = Modifier.menuAnchor().fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = DelisaRed, focusedLabelColor = DelisaRed)
                            )
                            ExposedDropdownMenu(
                                expanded = expandedRutaRef,
                                onDismissRequest = { expandedRutaRef = false }
                            ) {
                                uiState.rutas.forEach { r ->
                                    DropdownMenuItem(
                                        text = { Text(r.nombre) },
                                        onClick = { 
                                            rutaReferencia = r.nombre
                                            expandedRutaRef = false 
                                        }
                                    )
                                }
                            }
                        }
                        Text(
                            "Los clientes asignados a '$rutaReferencia' se verán también en esta nueva ruta.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 14.sp
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { 
                        if (nombreRuta.isNotBlank() && almacenSeleccionado.isNotBlank()) { 
                            val finalRutaClientesId = if (isComplementaria) rutaReferencia else null
                            viewModel.crearRuta(nombreRuta, almacenSeleccionado, finalRutaClientesId) { 
                                showAddRutaDialog = false 
                            } 
                        } 
                    }, 
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaRed)
                ) { Text("CREAR RUTA") }
            },
            dismissButton = {
                TextButton(onClick = { showAddRutaDialog = false }) { Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        )
    }

    // Diálogo para Editar Ruta
    showEditRutaDialog?.let { ruta ->
        val currentRefId = uiState.rutaToClientesId[ruta.id]
        var nombreRuta by remember { mutableStateOf(ruta.nombre) }
        var almacenSeleccionado by remember { mutableStateOf(uiState.rutaToAlmacen[ruta.id] ?: uiState.almacenes.firstOrNull()?.nombre ?: "") }
        var isComplementaria by remember { mutableStateOf(!currentRefId.isNullOrBlank()) }
        var rutaReferencia by remember { mutableStateOf(currentRefId ?: uiState.rutas.firstOrNull { it.id != ruta.id }?.nombre ?: "") }
        
        var expandedAlmacen by remember { mutableStateOf(false) }
        var expandedRutaRef by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showEditRutaDialog = null },
            title = { Text("Editar Ruta Base", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    OutlinedTextField(
                        value = nombreRuta,
                        onValueChange = { nombreRuta = it },
                        label = { Text("Nombre de la Ruta") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = DelisaRed, focusedLabelColor = DelisaRed)
                    )

                    Text("Suministro de Inventario", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = DelisaRed)

                    ExposedDropdownMenuBox(
                        expanded = expandedAlmacen,
                        onExpandedChange = { expandedAlmacen = !expandedAlmacen }
                    ) {
                        OutlinedTextField(
                            value = almacenSeleccionado,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Almacén") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expandedAlmacen) },
                            modifier = Modifier.menuAnchor().fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = DelisaRed, focusedLabelColor = DelisaRed)
                        )
                        ExposedDropdownMenu(
                            expanded = expandedAlmacen,
                            onDismissRequest = { expandedAlmacen = false }
                        ) {
                            uiState.almacenes.forEach { alm ->
                                DropdownMenuItem(
                                    text = { Text(alm.nombre) },
                                    onClick = { 
                                        almacenSeleccionado = alm.nombre
                                        expandedAlmacen = false 
                                    }
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { isComplementaria = !isComplementaria }
                    ) {
                        Checkbox(
                            checked = isComplementaria,
                            onCheckedChange = { isComplementaria = it },
                            colors = CheckboxDefaults.colors(checkedColor = DelisaRed)
                        )
                        Text("¿Es ruta complementaria?", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }

                    if (isComplementaria) {
                        Text("Heredar Clientes de:", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = DelisaRed)
                        
                        ExposedDropdownMenuBox(
                            expanded = expandedRutaRef,
                            onExpandedChange = { expandedRutaRef = !expandedRutaRef }
                        ) {
                            OutlinedTextField(
                                value = rutaReferencia,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Ruta Principal") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expandedRutaRef) },
                                modifier = Modifier.menuAnchor().fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = DelisaRed, focusedLabelColor = DelisaRed)
                            )
                            ExposedDropdownMenu(
                                expanded = expandedRutaRef,
                                onDismissRequest = { expandedRutaRef = false }
                            ) {
                                uiState.rutas.filter { it.id != ruta.id }.forEach { r ->
                                    DropdownMenuItem(
                                        text = { Text(r.nombre) },
                                        onClick = { 
                                            rutaReferencia = r.nombre
                                            expandedRutaRef = false 
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { 
                        if (nombreRuta.isNotBlank()) {
                            val finalRef = if (isComplementaria) rutaReferencia else null
                            viewModel.editarRuta(ruta.id, nombreRuta, almacenSeleccionado, finalRef) {
                                showEditRutaDialog = null
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DelisaGreen)
                ) { Text("GUARDAR CAMBIOS") }
            },
            dismissButton = {
                TextButton(onClick = { showEditRutaDialog = null }) { Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        )
    }

    showDeleteRutaDialog?.let { id ->
        AlertDialog(
            onDismissRequest = { showDeleteRutaDialog = null },
            title = { Text("¿Eliminar Ruta Base?", fontWeight = FontWeight.Bold) },
            text = { Text("¿Estás seguro de eliminar la ruta '$id'? Esta acción desvinculará a cualquier vendedor asignado.") },
            confirmButton = {
                Button(onClick = { viewModel.eliminarRuta(id); showDeleteRutaDialog = null }, colors = ButtonDefaults.buttonColors(containerColor = DelisaRed)) { Text("ELIMINAR") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteRutaDialog = null }) { Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        )
    }
}

@Composable
fun EmptyStateMessage(message: String) {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(
            message,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun RutaBaseCard(nombre: String, almacen: String, heredaDe: String? = null, onEdit: () -> Unit, onDelete: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(2.dp, RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    Icons.AutoMirrored.Filled.AltRoute,
                    contentDescription = null,
                    tint = DelisaRed,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(
                        text = nombre,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Warehouse, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = almacen,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    if (!heredaDe.isNullOrBlank()) {
                        Surface(
                            color = DelisaRed.copy(alpha = 0.1f),
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.padding(top = 4.dp)
                        ) {
                            Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Group, null, tint = DelisaRed, modifier = Modifier.size(12.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "Clientes de: $heredaDe",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black,
                                    color = DelisaRed
                                )
                            }
                        }
                    }
                }
            }
            
            Row {
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = "Editar", tint = DelisaGreen)
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Eliminar", tint = DelisaRed)
                }
            }
        }
    }
}

@Composable
fun AlmacenCard(nombre: String, tipo: String, onEdit: () -> Unit, onDelete: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(2.dp, RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    Icons.Default.Warehouse,
                    contentDescription = null,
                    tint = DelisaRed,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(
                        text = nombre,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = tipo,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            
            Row {
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = "Editar", tint = DelisaGreen)
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Eliminar", tint = DelisaRed)
                }
            }
        }
    }
}
