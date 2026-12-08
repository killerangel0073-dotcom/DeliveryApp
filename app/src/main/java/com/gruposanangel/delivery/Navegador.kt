package com.gruposanangel.delivery

import android.bluetooth.BluetoothDevice
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import com.gruposanangel.delivery.data.AppDatabase
import com.gruposanangel.delivery.data.RepositoryCliente
import com.gruposanangel.delivery.data.RepositoryRuta
import com.gruposanangel.delivery.data.RepositoryInventario
import com.gruposanangel.delivery.data.RepositoryGasto
import com.gruposanangel.delivery.VentaRepository
import com.gruposanangel.delivery.data.FirebaseDataSource
import com.gruposanangel.delivery.model.Plantila_carga
import com.gruposanangel.delivery.ui.screens.*

@Composable
fun Navegador(
    repository: RepositoryCliente?,
    onLogout: () -> Unit = {},
    autoOpenTicketId: String? = null,
    intentAction: String? = null,
    intentExtras: android.os.Bundle? = null
) {
    val navController = rememberNavController()
    // 🔥 ESTADO DE IMPRESORA GLOBAL
    var impresoraBluetooth by remember { mutableStateOf<BluetoothDevice?>(null) }
    val context = LocalContext.current
    
    val setImpresora: (BluetoothDevice) -> Unit = { device ->
        impresoraBluetooth = device
    }

    NavHost(navController = navController, startDestination = "delivery?screen=Inicio") {
        composable(
            "delivery?screen={screen}",
            arguments = listOf(navArgument("screen") { defaultValue = "Inicio" })
        ) { backStackEntry ->
            val screenArg = backStackEntry.arguments?.getString("screen") ?: "Inicio"
            val db = AppDatabase.getDatabase(context)
            val firebaseDataSource = FirebaseDataSource()
            val inventarioRepo = RepositoryInventario(
                firebaseDataSource,
                db.productoDao(),
                db.VentaDao(),
                db.movimientoInventarioDao(),
                db.ordenTransferenciaDao()
            )

            Pantalla_Principal(
                navController = navController,
                startScreen = screenArg,
                repository = repository,
                inventarioRepo = inventarioRepo,
                onLogout = onLogout,
                impresoraBluetooth = impresoraBluetooth,
                onImpresoraSeleccionada = setImpresora
            )
        }

        composable(
            route = "LISTA PRODUCTOS?origen={origen}&destino={destino}&emergency={emergency}&editOrderId={editOrderId}",
            arguments = listOf(
                navArgument("origen") { type = NavType.StringType; nullable = true },
                navArgument("destino") { type = NavType.StringType; nullable = true },
                navArgument("emergency") { type = NavType.BoolType; defaultValue = false },
                navArgument("editOrderId") { type = NavType.StringType; nullable = true }
            )
        ) { backStackEntry ->
            val origen = backStackEntry.arguments?.getString("origen")
            val destino = backStackEntry.arguments?.getString("destino")
            val isEmergency = backStackEntry.arguments?.getBoolean("emergency") ?: false
            val editOrderId = backStackEntry.arguments?.getString("editOrderId")
            
            MovimientosInventarioScreen(
                navController = navController,
                impresoraBluetooth = impresoraBluetooth,
                onImpresoraSeleccionada = { device -> impresoraBluetooth = device },
                preSelectedOrigen = origen,
                preSelectedDestino = destino,
                isEmergency = isEmergency,
                editOrderId = editOrderId
            )
        }

        composable(
            route = "LIQUIDACION_DIRECTA?origen={origen}&destino={destino}",
            arguments = listOf(
                navArgument("origen") { type = NavType.StringType },
                navArgument("destino") { type = NavType.StringType }
            )
        ) { backStackEntry ->
            val origen = backStackEntry.arguments?.getString("origen") ?: ""
            val destino = backStackEntry.arguments?.getString("destino") ?: ""
            PantallaLiquidacionDirecta(navController, origen, destino)
        }

        composable("NOTIFICACIONES") {
            PantallaNotificaciones(navController)
        }

        composable(
            route = "DETALLE_CARGA?cargaId={cargaId}",
            arguments = listOf(navArgument("cargaId") { type = NavType.StringType; nullable = true })
        ) { backStackEntry ->
            val cargaId = backStackEntry.arguments?.getString("cargaId")
            PantallaDetalleCarga(navController, cargaId)
        }

        composable(
            route = "DETALLE_ARQUEO?cargaId={cargaId}",
            arguments = listOf(navArgument("cargaId") { type = NavType.StringType; nullable = true })
        ) { backStackEntry ->
            val cargaId = backStackEntry.arguments?.getString("cargaId")
            PantallaDetalleArqueo(navController, cargaId)
        }

        composable("INVENTARIO_VENDEDOR") {
            val db = AppDatabase.getDatabase(context)
            val firebaseDataSource = FirebaseDataSource()
            val inventarioRepo = RepositoryInventario(firebaseDataSource, db.productoDao(), db.VentaDao(), db.movimientoInventarioDao())
            PantallaInventario(navController, inventarioRepo)
        }

        composable("perfil_usuario") {
            val usuarioDao = AppDatabase.getDatabase(context).usuarioDao()
            PerfilDeUsuarioScreen(
                navController = navController,
                usuarioDao = usuarioDao,
                onLogout = onLogout
            )
        }

        composable(
            route = "crear_cliente?isAdminOverride={isAdminOverride}",
            arguments = listOf(
                navArgument("isAdminOverride") { type = NavType.StringType; nullable = true; defaultValue = null }
            )
        ) { backStackEntry ->
            val isAdminOverride = backStackEntry.arguments?.getString("isAdminOverride")?.toBooleanStrictOrNull()
            CrearClienteScreen(navController, repository!!, isAdminOverride = isAdminOverride)
        }

        composable(
            route = "editar_cliente/{clienteId}",
            arguments = listOf(navArgument("clienteId") { type = NavType.StringType })
        ) { backStackEntry ->
            val clienteId = backStackEntry.arguments?.getString("clienteId") ?: ""
            EditarClienteScreen(navController, clienteId, repository)
        }

        composable("CREAR_PRODUCTO") {
            CrearProductoScreen(navController)
        }

        composable("PRODUCTOS") {
            ListaProductosScreen(navController)
        }

        composable("analitica_productos") {
            PantallaAnaliticaProductos(navController = navController)
        }

        composable(
            route = "historial_producto/{productoId}?nombre={nombre}",
            arguments = listOf(
                navArgument("productoId") { type = NavType.StringType },
                navArgument("nombre") { type = NavType.StringType; defaultValue = ""; nullable = true }
            )
        ) { backStackEntry ->
            val productoId = android.net.Uri.decode(backStackEntry.arguments?.getString("productoId") ?: "")
            val nombre = android.net.Uri.decode(backStackEntry.arguments?.getString("nombre") ?: "")
            PantallaHistorialProducto(
                productoId = productoId,
                nombreInicial = nombre,
                navController = navController
            )
        }

        composable("RESUMEN_OPERATIVO") {
            PantallaResumenOperativo(navController)
        }

        composable(
            "EDITAR_PRODUCTOS/{productoId}",
            arguments = listOf(navArgument("productoId") { type = NavType.StringType })
        ) { backStackEntry ->
            val id = backStackEntry.arguments?.getString("productoId")
            EditarProductoScreen(navController, productoId = id)
        }

        composable("MAPA_SCREEN") {
            if (repository != null) {
                val db = AppDatabase.getDatabase(context)
                val repoRuta = RepositoryRuta(db.rutaDao(), db.clienteDao(), db.itinerarioDao())
                val ventaRepo = VentaRepository(db.VentaDao(), db.productoDao())
                val repoUsuario = RepositoryUsuario(FirebaseDataSource(), db.usuarioDao())
                val mapaViewModel: com.gruposanangel.delivery.ui.screens.MapaViewModel = viewModel(
                    factory = com.gruposanangel.delivery.ui.screens.MapaViewModelFactory(repository, repoRuta, ventaRepo, repoUsuario)
                )
                com.gruposanangel.delivery.ui.screens.MapaScreen(navController = navController, viewModel = mapaViewModel)
            }
        }

        composable("ADMIN_USUARIOS") {
            Pantalla_Usuarios_Admin(navController)
        }

        composable("ADMIN_ALMACENES") {
            Pantalla_Gestion_Almacenes(navController)
        }

        composable(
            "analytics_admin/{start}/{end}",
            arguments = listOf(
                navArgument("start") { type = NavType.LongType },
                navArgument("end") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val start = backStackEntry.arguments?.getLong("start") ?: 0L
            val end = backStackEntry.arguments?.getLong("end") ?: 0L
            Pantalla_Analiticas_Admin(navController, start, end)
        }

        composable(
            route = "camara_escaneo_licencia/{userId}/{userName}",
            arguments = listOf(
                navArgument("userId") { type = NavType.StringType },
                navArgument("userName") { type = NavType.StringType }
            )
        ) { backStackEntry ->
            val userId = backStackEntry.arguments?.getString("userId") ?: ""
            val userName = backStackEntry.arguments?.getString("userName") ?: ""
            val parentEntry = remember(backStackEntry) { navController.getBackStackEntry("ADMIN_USUARIOS") }
            val viewModel: UsuariosAdminViewModel = viewModel(parentEntry)
            
            PantallaCamaraGenerica(
                navController = navController,
                tituloGuia = "Encuadre la Licencia",
                onPhotoCaptured = { file ->
                    viewModel.validarLicenciaConIA(file, userId, userName)
                    navController.popBackStack()
                }
            )
        }

        composable(
            route = "camara_escaneo_ine/{userId}/{userName}",
            arguments = listOf(
                navArgument("userId") { type = NavType.StringType },
                navArgument("userName") { type = NavType.StringType }
            )
        ) { backStackEntry ->
            val userId = backStackEntry.arguments?.getString("userId") ?: ""
            val userName = backStackEntry.arguments?.getString("userName") ?: ""
            val parentEntry = remember(backStackEntry) { navController.getBackStackEntry("ADMIN_USUARIOS") }
            val viewModel: UsuariosAdminViewModel = viewModel(parentEntry)
            
            PantallaCamaraGenerica(
                navController = navController,
                tituloGuia = "Encuadre el INE (Frente)",
                onPhotoCaptured = { file ->
                    viewModel.validarINEConIA(file, userId, userName)
                    navController.popBackStack()
                }
            )
        }

        composable("ADMIN_RUTAS") {
            Pantalla_Gestion_Rutas(navController)
        }

        composable("ADMIN_METAS_INTELIGENTES") {
            PantallaMetasInteligentes(navController)
        }

        composable("HISTORIAL_RUTA") {
            Pantalla_Historial_Ruta(navController)
        }

        composable("HISTORIAL_CARGAS") {
            PantallaHistorialCargas(navController)
        }

        composable("VENDEDOR_INFO_VENTAS") {
            VendedorInfoVentasScreen()
        }

        composable("PANTALLA_ARQUEO") {
            PantallaArqueo(navController)
        }

        composable("MI_RENDIMIENTO") {
            val db = AppDatabase.getDatabase(context)
            val firebaseDataSource = FirebaseDataSource()
            val usuarioRepo = RepositoryUsuario(firebaseDataSource, db.usuarioDao())
            val ventaRepo = VentaRepository(db.VentaDao(), db.productoDao())
            val uid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid ?: ""
            
            Pantalla_Mi_Rendimiento(
                navController = navController,
                ventaRepository = ventaRepo,
                usuarioRepository = usuarioRepo,
                userId = uid
            )
        }

        composable("CIERRE_DIA") {
            val db = AppDatabase.getDatabase(context)
            val firebaseDataSource = FirebaseDataSource()
            val usuarioRepo = RepositoryUsuario(firebaseDataSource, db.usuarioDao())
            val ventaRepo = VentaRepository(db.VentaDao(), db.productoDao())
            val inventarioRepo = RepositoryInventario(firebaseDataSource, db.productoDao(), db.VentaDao(), db.movimientoInventarioDao())
            val gastoRepo = RepositoryGasto(db.gastoDao())
            val uid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid ?: ""

            val viewModel: DashboardVendedorViewModel = viewModel(
                key = "Dashboard_$uid",
                factory = object : androidx.lifecycle.ViewModelProvider.Factory {
                    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = 
                        DashboardVendedorViewModel(ventaRepo, usuarioRepo, inventarioRepo, gastoRepo, uid) as T
                }
            )
            val uiState by viewModel.uiState.collectAsState()

            PantallaCierreDia(
                navController = navController,
                uiState = uiState
            )
        }

        composable(
            route = "REPORTE_SEMANAL?userId={userId}",
            arguments = listOf(navArgument("userId") { type = NavType.StringType; nullable = true })
        ) { backStackEntry ->
            val userIdArg = backStackEntry.arguments?.getString("userId")
            val db = AppDatabase.getDatabase(context)
            val firebaseDataSource = FirebaseDataSource()
            val usuarioRepo = RepositoryUsuario(firebaseDataSource, db.usuarioDao())
            val ventaRepo = VentaRepository(db.VentaDao(), db.productoDao())
            val inventarioRepo = RepositoryInventario(firebaseDataSource, db.productoDao(), db.VentaDao(), db.movimientoInventarioDao())
            val gastoRepo = RepositoryGasto(db.gastoDao())
            val uid = userIdArg ?: com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid ?: ""

            PantallaReporteSemanal(
                navController = navController,
                ventaRepository = ventaRepo,
                usuarioRepository = usuarioRepo,
                inventarioRepository = inventarioRepo,
                gastoRepository = gastoRepo,
                userId = uid
            )
        }

        composable(
            route = "ventas_room?clienteId={clienteId}&isAdminOverride={isAdminOverride}",
            arguments = listOf(
                navArgument("clienteId") { type = NavType.StringType; nullable = true },
                navArgument("isAdminOverride") { type = NavType.BoolType; defaultValue = true }
            )
        ) { backStackEntry ->
            val clienteId = backStackEntry.arguments?.getString("clienteId")
            val isAdminOverride = backStackEntry.arguments?.getBoolean("isAdminOverride") ?: true
            val db = AppDatabase.getDatabase(context)
            val ventaRepository = VentaRepository(db.VentaDao(), db.productoDao())

            VentasRoomScreen(
                context = context,
                navController = navController,
                ventaRepository = ventaRepository,
                clienteId = clienteId,
                isAdminOverride = isAdminOverride
            )
        }

        composable(
            route = "detalle_venta_admin/{ticketId}?mostrarAcciones={mostrarAcciones}",
            arguments = listOf(
                navArgument("ticketId") { type = NavType.StringType },
                navArgument("mostrarAcciones") { type = NavType.BoolType; defaultValue = true }
            )
        ) { backStackEntry ->
            val ticketId = backStackEntry.arguments?.getString("ticketId") ?: ""
            val mostrarAcciones = backStackEntry.arguments?.getBoolean("mostrarAcciones") ?: true
            Pantalla_Detalle_Venta_Admin(navController, ticketId, impresoraBluetooth, mostrarAcciones)
        }

        composable(
            route = "detalle_cliente/{clienteId}?origen={origen}&isAdminOverride={isAdminOverride}",
            arguments = listOf(
                navArgument("clienteId") { type = NavType.StringType },
                navArgument("origen") { type = NavType.StringType; defaultValue = "Clientes"; nullable = true },
                navArgument("isAdminOverride") { type = NavType.StringType; nullable = true; defaultValue = null }
            )
        ) { backStackEntry ->
            val clienteId = backStackEntry.arguments?.getString("clienteId") ?: ""
            val origen = backStackEntry.arguments?.getString("origen") ?: "Clientes"
            val isAdminOverride = backStackEntry.arguments?.getString("isAdminOverride")?.toBooleanStrictOrNull()

            DetalleClienteScreen(
                clienteId = clienteId,
                navController = navController,
                repository = repository,
                origen = origen,
                isAdminOverride = isAdminOverride
            )
        }

        composable(
            route = "historial_cliente/{clienteId}?isAdminOverride={isAdminOverride}",
            arguments = listOf(
                navArgument("clienteId") { type = NavType.StringType },
                navArgument("isAdminOverride") { type = NavType.StringType; nullable = true; defaultValue = null }
            )
        ) { backStackEntry ->
            val clienteId = backStackEntry.arguments?.getString("clienteId") ?: ""
            val isAdminOverride = backStackEntry.arguments?.getString("isAdminOverride")?.toBooleanStrictOrNull()
            PantallaHistorialCliente(
                clienteId = clienteId,
                navController = navController,
                isAdminOverride = isAdminOverride
            )
        }

        composable("ventas_periodo") {
            val db = AppDatabase.getDatabase(context)
            val firebaseDataSource = FirebaseDataSource()
            val viewModel: VentaViewModel = viewModel(
                factory = VentaViewModelFactory(
                    repositoryInventario = RepositoryInventario(firebaseDataSource, db.productoDao(), db.VentaDao(), db.movimientoInventarioDao()),
                    ventaRepository = VentaRepository(db.VentaDao(), db.productoDao()),
                    repositoryUsuario = RepositoryUsuario(firebaseDataSource, db.usuarioDao())
                )
            )

            PantallaVentaPeriodo(
                navController = navController,
                vistaModelo = viewModel
            )
        }




        composable(
            route = "pantalla_ventas/{clienteId}?origen={origen}&isAdminOverride={isAdminOverride}",
            arguments = listOf(
                navArgument("clienteId") { type = NavType.StringType },
                navArgument("origen") { type = NavType.StringType; defaultValue = "Clientes"; nullable = true },
                navArgument("isAdminOverride") { type = NavType.BoolType; defaultValue = false }
            )
        ) { backStackEntry ->
            val clienteId = backStackEntry.arguments?.getString("clienteId") ?: ""
            val origen = backStackEntry.arguments?.getString("origen") ?: "Clientes"
            val isAdminOverride = backStackEntry.arguments?.getBoolean("isAdminOverride") ?: false
            val db = AppDatabase.getDatabase(context)
            val firebaseDataSource = FirebaseDataSource()
            val inventarioRepo = RepositoryInventario(firebaseDataSource, db.productoDao(), db.VentaDao(), db.movimientoInventarioDao())

            PantallaVentas(
                navController = navController,
                clienteId = clienteId,
                repository = repository,
                inventarioRepo = inventarioRepo,
                impresoraBluetooth = impresoraBluetooth,
                origen = origen,
                isAdminOverride = isAdminOverride
            )
        }
    }

    LaunchedEffect(autoOpenTicketId) {
        autoOpenTicketId?.let { id ->
            navController.navigate("detalle_venta_admin/$id") {
                popUpTo(navController.graph.startDestinationId) { inclusive = false }
                launchSingleTop = true
            }
        }
    }

    LaunchedEffect(intentAction, intentExtras) {
        if (intentAction == null) return@LaunchedEffect

        android.util.Log.d("NAV_DEBUG", "Intent recibido: Action=$intentAction, Extras=${intentExtras?.keySet()?.joinToString()}")
        when (intentAction) {
            "OPEN_MAPA" -> {
                navController.navigate("delivery?screen=    Mapa    ") {
                    popUpTo(navController.graph.startDestinationId) { inclusive = false }
                    launchSingleTop = true
                }
            }
            "OPEN_NOTIFICACIONES" -> {
                navController.navigate("NOTIFICACIONES") {
                    popUpTo(navController.graph.startDestinationId) { inclusive = false }
                    launchSingleTop = true
                }
            }
            "OPEN_DETALLE_CARGA" -> {
                val cargaId = intentExtras?.getString("ordenId") ?: intentExtras?.getString("referenciaId")
                if (!cargaId.isNullOrEmpty()) {
                    navController.navigate("DETALLE_CARGA?cargaId=$cargaId") {
                        popUpTo(navController.graph.startDestinationId) { inclusive = false }
                        launchSingleTop = true
                    }
                }
            }
            "OPEN_DETALLE_ARQUEO" -> {
                val cargaId = intentExtras?.getString("referenciaId") ?: intentExtras?.getString("ordenId")
                if (!cargaId.isNullOrEmpty()) {
                    navController.navigate("DETALLE_ARQUEO?cargaId=$cargaId") {
                        popUpTo(navController.graph.startDestinationId) { inclusive = false }
                        launchSingleTop = true
                    }
                }
            }
            "OPEN_VENTA_DETALLE" -> {
                val ventaId = intentExtras?.getString("ventaId")
                android.util.Log.d("NAV_DEBUG", "Tratando de abrir ventaId: $ventaId")
                if (!ventaId.isNullOrEmpty()) {
                    navController.navigate("detalle_venta_admin/$ventaId") {
                        popUpTo(navController.graph.startDestinationId) { inclusive = false }
                        launchSingleTop = true
                    }
                }
            }
            "OPEN_CLIENTE_DETALLE" -> {
                val clienteId = intentExtras?.getString("clienteId")
                if (!clienteId.isNullOrEmpty()) {
                    navController.navigate("detalle_cliente/$clienteId") {
                        popUpTo(navController.graph.startDestinationId) { inclusive = false }
                        launchSingleTop = true
                    }
                }
            }
            "OPEN_DASHBOARD_ADMIN" -> {
                navController.navigate("delivery?screen=Inicio") {
                    popUpTo(navController.graph.startDestinationId) { inclusive = false }
                    launchSingleTop = true
                }
            }
        }
    }
}
