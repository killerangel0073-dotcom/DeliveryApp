package com.gruposanangel.delivery

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkManager
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.HistoryToggleOff
import androidx.compose.material.icons.filled.Dangerous
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.firebase.firestore.FirebaseFirestore
import com.gruposanangel.delivery.data.*
import com.gruposanangel.delivery.VentaRepository
import com.gruposanangel.delivery.model.Plantilla_Producto
import com.gruposanangel.delivery.SegundoPlano.LocationService
import com.gruposanangel.delivery.SegundoPlano.scheduleSyncWorkers
import com.gruposanangel.delivery.ui.screens.*
import com.gruposanangel.delivery.ui.theme.*
import com.gruposanangel.delivery.utilidades.FcmUtils
import com.gruposanangel.delivery.utilidades.HardLockPermissionWrapper
import com.gruposanangel.delivery.utilidades.hayInternet
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import org.json.JSONObject

class MainActivity : ComponentActivity() {

    private lateinit var usuarioDao: UsuarioDao
    private lateinit var repositoryUsuario: RepositoryUsuario
    private lateinit var inventarioRepo: RepositoryInventario
    private lateinit var ventaRepository: VentaRepository
    private lateinit var repository: RepositoryCliente
    private lateinit var syncManager: SyncManager
    private var syncJob: Job? = null
    private var immediateSyncJob: Job? = null
    private var locationServiceStarted = false
    private var statusListener: com.google.firebase.firestore.ListenerRegistration? = null
    private var isLoggingOut by mutableStateOf(false)

    private lateinit var lightThemeController: AmbientLightThemeController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        ThemeConfig.loadTheme(this)
        lightThemeController = AmbientLightThemeController(this) { isDark ->
            ThemeConfig.updateSensorDark(isDark)
        }
        ThemeConfig.hasLightSensor.value = lightThemeController.hasLightSensor
        lightThemeController.setAutoEnabled(ThemeConfig.isAutoMode)
        com.gruposanangel.delivery.utilidades.TimeManager.init(this)
        scheduleSyncWorkers(this)
        try {
            FirebaseApp.initializeApp(this)
        } catch (e: Exception) {
            Log.e("INIT", "⚠️ Error en inicialización de Firebase: ${e.message}")
        }

        val db = AppDatabase.getDatabase(this)
        usuarioDao = db.usuarioDao(); repositoryUsuario = RepositoryUsuario(FirebaseDataSource(), usuarioDao)
        repository = RepositoryCliente(db.clienteDao())
        inventarioRepo = RepositoryInventario(
            FirebaseDataSource(),
            db.productoDao(),
            db.VentaDao(),
            db.movimientoInventarioDao(),
            db.ordenTransferenciaDao()
        )
        ventaRepository = VentaRepository(db.VentaDao(), db.productoDao())

        syncManager = SyncManager(
            ventaRepository = ventaRepository,
            gastoRepository = RepositoryGasto(db.gastoDao()),
            clienteRepository = repository,
            inventarioRepository = inventarioRepo,
            usuarioRepository = repositoryUsuario,
            context = this
        )

        WindowCompat.setDecorFitsSystemWindows(window, true)
        setContent {
            val isAutoTheme = ThemeConfig.isDarkTheme.value == null
            LaunchedEffect(isAutoTheme) {
                lightThemeController.setAutoEnabled(isAutoTheme)
            }

            DeliveryTheme {
                val usuarioActual by repositoryUsuario.getUsuarioActual().collectAsState(initial = null)
                val context = LocalContext.current
                
                var initialCheckDone by remember { mutableStateOf(false) }
                val firebaseUser = remember { FirebaseAuth.getInstance().currentUser }

                // 🎯 Decisión de pantalla ultra-rápida y silenciosa
                LaunchedEffect(usuarioActual) {
                    if (usuarioActual != null) {
                        initialCheckDone = true
                    } else if (firebaseUser == null) {
                        initialCheckDone = true
                    } else {
                        // El usuario existe en Firebase, esperamos a que Room lo cargue (máx 500ms)
                        delay(500)
                        initialCheckDone = true
                    }
                }

                var navAction by remember { mutableStateOf<String?>(null) }
                var navExtras by remember { mutableStateOf<Bundle?>(null) }

                val procesarIntent: (Intent?) -> Unit = { i ->
                    val extras = i?.extras
                    val tipo = extras?.getString("tipo")
                    val ventaId = extras?.getString("ventaId")
                    val ordenId = extras?.getString("ordenId")
                    val refId = extras?.getString("referenciaId")
                    
                    if (tipo != null || ventaId != null || ordenId != null || refId != null || (i?.action != null && i.action != Intent.ACTION_MAIN)) {
                        navAction = when {
                            tipo == "JORNADA" -> "OPEN_DASHBOARD_ADMIN"
                            tipo == "VENTA_NUEVA" || tipo == "VISITA_SIN_VENTA" || (!ventaId.isNullOrEmpty() && ventaId != "0") -> "OPEN_VENTA_DETALLE"
                            tipo == "CARGA_NUEVA" && (ordenId != null || refId != null) -> "OPEN_DETALLE_CARGA"
                            tipo == "ARQUEO" || tipo == "LIQUIDACION" -> "OPEN_DETALLE_ARQUEO"
                            tipo == "CLIENTE_NUEVO" -> "OPEN_CLIENTE_DETALLE"
                            tipo == "CARGA_NUEVA" -> "OPEN_NOTIFICACIONES"
                            else -> i?.action
                        }
                        navExtras = extras
                    }
                }

                LaunchedEffect(Unit) { procesarIntent(intent) }
                
                var blockReason by remember { mutableStateOf<String?>(null) }
                var appGlobalBloqueada by remember { mutableStateOf(false) }
                val timeManager = com.gruposanangel.delivery.utilidades.TimeManager
                var showTimeError by remember { mutableStateOf(!timeManager.esHoraAutomaticaActivada(context)) }
                var needsSync by remember { mutableStateOf(timeManager.requiereSincronizacion()) }

                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            showTimeError = !timeManager.esHoraAutomaticaActivada(context)
                            needsSync = timeManager.requiereSincronizacion()
                            if (!showTimeError && needsSync && usuarioActual != null) { iniciarSincronizacionInmediata() }
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                DisposableEffect(intent) { procesarIntent(intent); onDispose { } }

                LaunchedEffect(Unit) {
                    FirebaseFirestore.getInstance().collection("config").document("app")
                        .addSnapshotListener { snapshot, _ -> appGlobalBloqueada = snapshot?.getBoolean("bloqueada") ?: false }
                }

                LaunchedEffect(usuarioActual?.uid, appGlobalBloqueada, isLoggingOut) {
                    if (isLoggingOut) {
                        statusListener?.remove()
                        statusListener = null
                        return@LaunchedEffect
                    }
                    val uid = usuarioActual?.uid ?: FirebaseAuth.getInstance().currentUser?.uid
                    if (uid != null) {
                        statusListener?.remove()
                        statusListener = FirebaseFirestore.getInstance().collection("users").document(uid)
                            .addSnapshotListener { snapshot, _ ->
                                if (isLoggingOut) return@addSnapshotListener
                                if (snapshot != null && snapshot.exists()) {
                                    lifecycleScope.launch(Dispatchers.IO) {
                                        if (isLoggingOut || FirebaseAuth.getInstance().currentUser?.uid != uid) return@launch
                                        try { repositoryUsuario.syncUsuario(this@MainActivity, uid) } catch (_: Exception) {}
                                    }

                                    val activo = snapshot.getBoolean("activo") ?: true
                                    val status = snapshot.getString("status") ?: "ACTIVO"
                                    val estadoLicencia = snapshot.getString("licenciaEstado") ?: "VIGENTE"
                                    val puesto = snapshot.getString("puestoTrabajo") ?: ""
                                    val esJefe = puesto == "CEO" || puesto == "Gerente General" || puesto == "Supervisor" || puesto == "Administración"
                                    val esDirectivoMaximo = puesto == "CEO" || puesto == "Gerente General"
                                    blockReason = when {
                                        esDirectivoMaximo -> null
                                        appGlobalBloqueada -> "GLOBAL_BLOCK"
                                        !activo || status == "SUSPENDIDO" || status == "BAJA" -> "ACCOUNT_DISABLED"
                                        estadoLicencia == "VENCIDA" && !esJefe -> "LICENSE_EXPIRED"
                                        else -> null
                                    }
                                    if ((status == "SUSPENDIDO" || status == "BAJA") && !esDirectivoMaximo) { cerrarSesion(context) }
                                }
                            }
                    } else {
                        blockReason = if (appGlobalBloqueada) "GLOBAL_BLOCK" else null
                        statusListener?.remove()
                        statusListener = null
                    }
                }

                Box(Modifier.fillMaxSize()) {
                    if (!initialCheckDone) {
                        // 🔹 Fondo acorde al tema actual para evitar destello blanco en modo oscuro
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                    } else if (blockReason != null) {
                        Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
                            if (blockReason == "ACCOUNT_DISABLED" || blockReason == "GLOBAL_BLOCK") {
                                Image(painter = painterResource(id = R.drawable.appbloqueada), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                            } else {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
                                    Icon(Icons.Default.Dangerous, null, tint = DelisaRed, modifier = Modifier.size(100.dp))
                                    Spacer(Modifier.height(24.dp))
                                    Text("LICENCIA VENCIDA", fontSize = 24.sp, fontWeight = FontWeight.Black, color = Color.White)
                                    Spacer(Modifier.height(16.dp))
                                    Text("Tu licencia de conducir ha expirado. Por seguridad y cumplimiento legal, no puedes iniciar jornada hasta que un administrador valide tu nueva licencia.", color = Color.LightGray, textAlign = TextAlign.Center, fontSize = 16.sp)
                                    Spacer(Modifier.height(40.dp))
                                    Text("Contacta a tu supervisor para la actualización.", color = DelisaRed, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    } else if (showTimeError || (needsSync && usuarioActual != null)) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
                                Icon(Icons.Default.HistoryToggleOff, null, tint = DelisaRed, modifier = Modifier.size(80.dp))
                                Spacer(Modifier.height(24.dp))
                                Text("CONFIGURACIÓN DE HORA INCORRECTA", fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center)
                                Spacer(Modifier.height(16.dp))
                                Text(if (showTimeError) "Para continuar, debes activar la 'Hora Automática' en los ajustes de tu teléfono." else "Se requiere conexión a internet para validar el reloj del sistema.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, fontSize = 14.sp)
                                Spacer(Modifier.height(32.dp))
                                Button(onClick = { 
                                    if (showTimeError) { context.startActivity(Intent(android.provider.Settings.ACTION_DATE_SETTINGS)) } 
                                    else { showTimeError = !timeManager.esHoraAutomaticaActivada(context); needsSync = timeManager.requiereSincronizacion(); if (!showTimeError && needsSync) iniciarSincronizacionInmediata() }
                                }, colors = ButtonDefaults.buttonColors(containerColor = DelisaRed), shape = RoundedCornerShape(12.dp)) { Text(if (showTimeError) "IR A AJUSTES" else "REINTENTAR", fontWeight = FontWeight.Bold) }
                            }
                        }
                    } else {
                        Box(Modifier.fillMaxSize().background(DelisaRed)) {
                            HardLockPermissionWrapper(
                                onLockActive = {
                                    try { stopService(Intent(context, LocationService::class.java)) } catch (_: Exception) { }
                                    locationServiceStarted = false
                                    syncJob?.cancel(); syncJob = null
                                },
                                onLockCleared = {
                                    if (!isLoggingOut) {
                                        if (syncJob == null) syncJob = startForegroundSyncLoop()
                                        iniciarSincronizacionInmediata()
                                    }
                                }
                            ) {
                                LaunchedEffect(
                                    usuarioActual?.uid,
                                    usuarioActual?.ultimaRutaId,
                                    usuarioActual?.puestoTrabajo,
                                    isLoggingOut
                                ) {
                                    if (!isLoggingOut) {
                                        startLocationService(usuarioActual)
                                    }
                                }
                                LaunchedEffect(usuarioActual?.uid, isLoggingOut) {
                                    if (!isLoggingOut && usuarioActual != null) {
                                        if (syncJob == null) syncJob = startForegroundSyncLoop()
                                        iniciarSincronizacionInmediata()
                                    }
                                }
                                if (usuarioActual != null) { 
                                    Navegador(repository = repository, onLogout = { cerrarSesion(context) }, intentAction = navAction, intentExtras = navExtras)
                                    if (navAction != null) { navAction = null; navExtras = null }
                                } else {
                                    PantallaLoginPro {
                                        if (syncJob == null) syncJob = startForegroundSyncLoop()
                                        iniciarSincronizacionInmediata()
                                    }
                                }
                            }
                        }
                    }

                    // ✨ OVERLAY DE CIERRE DE SESIÓN (INMEDIATO Y CON HALO LUMINOSO)
                    OverlayCerrandoSesion(visible = isLoggingOut)
                }
            }
        }
    }

    private fun iniciarSincronizacionInmediata() {
        if (isLoggingOut) return
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        immediateSyncJob?.cancel()
        immediateSyncJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (isLoggingOut || FirebaseAuth.getInstance().currentUser?.uid != uid) return@launch
                try {
                    val conn = java.net.URL("https://www.google.com").openConnection() as java.net.HttpURLConnection
                    conn.requestMethod = "HEAD"
                    conn.connectTimeout = 4000
                    conn.readTimeout = 4000
                    val serverDateMs = conn.date
                    conn.disconnect()
                    if (serverDateMs > com.gruposanangel.delivery.utilidades.TimeManager.MIN_TIMESTAMP_VALIDO) {
                        com.gruposanangel.delivery.utilidades.TimeManager.sincronizar(serverDateMs, this@MainActivity)
                    }
                } catch (_: Exception) { }
                if (isLoggingOut || FirebaseAuth.getInstance().currentUser?.uid != uid) return@launch
                launch { FcmUtils.updateFcmToken(uid) }
                repositoryUsuario.sincronizarVendedorLocal(this@MainActivity, uid)
                if (isLoggingOut || FirebaseAuth.getInstance().currentUser?.uid != uid) return@launch
                val usuario = repositoryUsuario.obtenerUsuarioLocal(uid)
                val puesto = usuario?.puestoTrabajo?.trim() ?: ""
                val esAlmacen = SyncManager.esRolAlmacenSolo(puesto)

                if (esAlmacen) {
                    // 📦 Perfil Almacén: solo catálogo/inventario y sincronización ligera (sin clientes, ventas 90d ni gastos)
                    inventarioRepo.escucharCatalogoFirebase()
                    inventarioRepo.escucharCambiosFirebase(uid)
                    syncManager.lanzarSincronizacionMaestraWorker(uid, esAdmin = false, esAlmacen = true)
                } else {
                    val idParaSync = if (puesto == "Vendedor de Ruta" || puesto == "Suplente de Ruta") uid else ""
                    val effectivelyAdmin = puesto != "Vendedor de Ruta" && puesto != "Suplente de Ruta"

                    repository.escucharCambiosFirebase(this@MainActivity)
                    inventarioRepo.escucharCambiosFirebase(uid)
                    
                    // 🔥 DELEGACIÓN A WORKMANAGER (Blindaje Pesado)
                    syncManager.lanzarSincronizacionMaestraWorker(uid, effectivelyAdmin)

                    // Mantener escuchas de tiempo real activas
                    launch { 
                        ventaRepository.escucharVentasFirebase(idParaSync) 
                    }
                }
            } catch (_: CancellationException) {
                // Cancelación limpia al cerrar sesión
            } catch (e: Exception) { Log.e("SYNC", "Error: ${e.message}") }
        }
    }

    private fun startForegroundSyncLoop(): Job = lifecycleScope.launch(Dispatchers.IO) {
        while (isActive) {
            val user = FirebaseAuth.getInstance().currentUser
            if (!isLoggingOut && user != null && hayInternet(this@MainActivity)) {
                try {
                    val usuarioLocal = repositoryUsuario.obtenerUsuarioActual()
                    if (SyncManager.esRolAlmacenSolo(usuarioLocal?.puestoTrabajo)) {
                        // 📦 Almacén no genera clientes, ventas ni rastreo GPS: solo drenar ajustes de inventario pendientes si hubiera
                        val db = AppDatabase.getDatabase(this@MainActivity)
                        val ajustesPendientes = db.movimientoInventarioDao().obtenerMovimientosPendientes()
                        ajustesPendientes.forEach { ajuste ->
                            try { inventarioRepo.sincronizarMovimiento(ajuste) } catch (_: Exception) {}
                        }
                        delay(15000)
                        continue
                    }

                    // Sincronizar clientes pendientes PRIMERO para garantizar que existan en Firestore antes que sus ventas
                    try { repository.sincronizarConFirebase(this@MainActivity) } catch (_: Exception) {}

                    val db = AppDatabase.getDatabase(this@MainActivity)
                    val pendientes = ventaRepository.obtenerVentasPendientes()
                    if (pendientes.isNotEmpty()) {
                        val uid = user.uid
                        val nombreVendedor = usuarioLocal?.nombre ?: user.displayName ?: "Vendedor"
                        val almacenLocalUsuario = usuarioLocal?.ultimoAlmacenNombre?.takeIf { it.isNotBlank() }
                        var almacenRemotoFallback: String? = null
                        var consultoAlmacenRemoto = false

                        pendientes.forEach { v ->
                            val almacenEfectivo = v.almacenId?.takeIf { it.isNotBlank() }
                                ?: almacenLocalUsuario
                                ?: run {
                                    if (!consultoAlmacenRemoto) {
                                        consultoAlmacenRemoto = true
                                        almacenRemotoFallback = try {
                                            inventarioRepo.getAlmacenVendedor(uid)?.takeIf { it.isNotBlank() }
                                        } catch (_: Exception) { null }
                                    }
                                    almacenRemotoFallback
                                }

                            if (almacenEfectivo != null) {
                                val prods = ventaRepository.obtenerDetallesDeVenta(v.id).map { Plantilla_Producto(it.productoId, it.nombre, it.precio, it.cantidad) }
                                val (exito, msg) = ventaRepository.sincronizarConServidor(
                                    ventaLocalId = v.id,
                                    clienteId = v.clienteId,
                                    clienteNombre = v.clienteNombre,
                                    productos = prods,
                                    metodoPago = v.metodoPago,
                                    vendedorId = v.vendedorId,
                                    vendedorNombre = nombreVendedor,
                                    almacenVendedorId = almacenEfectivo,
                                    rutaId = v.rutaId,
                                    rutaNombre = v.rutaNombre,
                                    fotoEvidenciaUrl = null,
                                    fueraDeRango = v.fueraDeRango,
                                    latitudVenta = v.latitudVenta,
                                    longitudVenta = v.longitudVenta,
                                    fecha = v.fecha,
                                    motivoVisita = v.motivoVisita,
                                    distanciaAlClienteMetros = v.distanciaAlClienteMetros,
                                    precisionGpsMetros = v.precisionGpsMetros,
                                    tiempoPermanenciaSeg = v.tiempoPermanenciaSeg,
                                    horaLlegadaLocal = v.horaLlegadaLocal,
                                    origenValidacion = v.origenValidacion,
                                    alertaMockGps = v.alertaMockGps,
                                    visitaId = v.visitaId
                                )
                                if (exito) {
                                    val fId = try { JSONObject(msg).optString("ventaId") } catch (_: Exception) { null }
                                    if (!fId.isNullOrEmpty()) {
                                        ventaRepository.marcarVentaConFirestoreId(v.id, fId)
                                        if (!v.fotoEvidenciaVisita.isNullOrEmpty()) {
                                            val exitoFoto = ventaRepository.actualizarFotoEvidencia(v.id, fId, v.fotoEvidenciaVisita)
                                            if (exitoFoto) db.VentaDao().marcarFotoSincronizada(v.id)
                                        } else {
                                            db.VentaDao().marcarFotoSincronizada(v.id)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Reintentar subida de fotos de evidencia pendientes de ventas ya sincronizadas
                    val fotosPendientes = db.VentaDao().obtenerVentasConFotoPendiente()
                    fotosPendientes.forEach { v ->
                        val docId = v.firestoreId?.takeIf { it.isNotBlank() } ?: v.id
                        val pathFoto = v.fotoEvidenciaVisita
                        if (!pathFoto.isNullOrBlank()) {
                            val exitoFoto = ventaRepository.actualizarFotoEvidencia(v.id, docId, pathFoto)
                            if (exitoFoto) db.VentaDao().marcarFotoSincronizada(v.id)
                        }
                    }

                    // Drenar ubicaciones/visitas atrasadas solo si realmente hay pendientes en Room
                    val hayUbicacionesPendientes = db.locationDao().obtenerConteoPendientes() > 0
                    val hayVisitasPendientes = db.visitaDao().obtenerPendientesSync().isNotEmpty()
                    if (hayUbicacionesPendientes || hayVisitasPendientes) {
                        com.gruposanangel.delivery.SegundoPlano.LocationSyncWorker.enqueue(this@MainActivity)
                    }
                } catch (e: Exception) { }
            }
            delay(10000)
        }
    }

    private fun startLocationService(usuario: UsuarioEntity?) {
        val p = usuario?.puestoTrabajo?.trim()?.uppercase() ?: ""
        val hasRoute = usuario?.ultimaRutaId != null
        
        // 🔥 Decisión de Rastreo: 
        // 1. Foreground (Tracking Activo) SOLO para quien tiene ruta.
        // 2. Pasivo (Sin notificación) para Admins para que funcione el mapa (Almacén no tiene mapa/velocímetro).
        val requiereForeground = hasRoute
        val requierePassive = p.contains("CEO") || p.contains("GERENTE") || p.contains("SUPERVISOR") || p.contains("ADMIN")

        val hasLocation = ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        
        if (hasLocation) {
            if (requiereForeground) {
                try { 
                    ContextCompat.startForegroundService(this, Intent(this, LocationService::class.java).apply { action = LocationService.ACTION_START })
                    locationServiceStarted = true 
                } catch (e: Exception) { Log.e("LOC", "Error starting foreground service: ${e.message}") }
            } else if (requierePassive) {
                try { 
                    startService(Intent(this, LocationService::class.java).apply { action = LocationService.ACTION_START_PASSIVE })
                    locationServiceStarted = true 
                } catch (e: Exception) { Log.e("LOC", "Error starting passive service: ${e.message}") }
            } else {
                if (locationServiceStarted) { 
                    try { stopService(Intent(this, LocationService::class.java)) } catch (_: Exception) { }
                    locationServiceStarted = false 
                }
            }
        } else {
            if (locationServiceStarted) { 
                try { stopService(Intent(this, LocationService::class.java)) } catch (_: Exception) { }
                locationServiceStarted = false 
            }
        }
    }

    override fun onResume() {
        super.onResume()
        lightThemeController.onResume()
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED && !LocationService.isRunning) locationServiceStarted = false
    }
    override fun onPause() {
        super.onPause()
        lightThemeController.onPause()
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent) }
    override fun onDestroy() {
        super.onDestroy()
        lightThemeController.release()
        repository.stopEscuchaFirebase()
        inventarioRepo.stopEscuchaFirebase()
        ventaRepository.stopEscuchaFirebase() // 🚀 Detener escucha de ventas
        immediateSyncJob?.cancel()
        syncJob?.cancel()
        statusListener?.remove()
    }

    fun cerrarSesion(context: Context) {
        if (isLoggingOut) return
        val startedAt = System.currentTimeMillis()
        isLoggingOut = true

        // 1️⃣ Detener de inmediato todos los listeners, sincronizaciones y rastreo para evitar re-inserciones en Room
        statusListener?.remove()
        statusListener = null
        immediateSyncJob?.cancel()
        immediateSyncJob = null
        syncJob?.cancel()
        syncJob = null
        try { repository.stopEscuchaFirebase() } catch (_: Exception) {}
        try { inventarioRepo.stopEscuchaFirebase() } catch (_: Exception) {}
        try { ventaRepository.stopEscuchaFirebase() } catch (_: Exception) {}
        try { stopService(Intent(this@MainActivity, LocationService::class.java)) } catch (_: Exception) {}
        locationServiceStarted = false

        val auth = FirebaseAuth.getInstance()
        val uid = auth.currentUser?.uid
        val prefs = context.getSharedPreferences("fcm_prefs", Context.MODE_PRIVATE)
        val db = AppDatabase.getDatabase(context)

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                // 2️⃣ Cancelar workers pendientes de sincronización maestra
                try {
                    val wm = WorkManager.getInstance(context)
                    wm.cancelAllWorkByTag("MasterSync")
                    if (uid != null) wm.cancelUniqueWork("MasterSync_$uid")
                } catch (_: Exception) {}
                SyncManager.limpiarEstadoSesion(context, uid)

                // 3️⃣ Remover token FCM con timeout estricto (si no hay red o está lenta, nunca bloquea el cierre)
                if (uid != null && hayInternet(context)) {
                    withTimeoutOrNull(1500L) {
                        try {
                            val token = com.google.firebase.messaging.FirebaseMessaging.getInstance().token.await()
                            FcmUtils.removeTokenFromArray(uid, token)
                        } catch (e: Exception) {
                            Log.w("LOGOUT", "No se pudo remover token FCM: ${e.message}")
                        }
                    }
                }

                // 4️⃣ Cerrar sesión en Firebase Auth ANTES de vaciar Room para que ningún listener reactive la sesión
                try { repositoryUsuario.cerrarSesion() } catch (_: Exception) {}
                try { auth.signOut() } catch (_: Exception) {}

                // 5️⃣ Limpiar base de datos local y preferencias de sesión
                try { db.clearAllTables() } catch (e: Exception) {
                    Log.e("LOGOUT", "Error limpiando tablas locales: ${e.message}")
                }
                try { prefs.edit().clear().apply() } catch (_: Exception) {}

                // Asegurar feedback visual legible mínimo (450ms) sin retrasar si la red ya consumió ese tiempo
                val elapsed = System.currentTimeMillis() - startedAt
                val minVisibleMs = 450L
                if (elapsed < minVisibleMs) {
                    delay(minVisibleMs - elapsed)
                }
            } finally {
                withContext(Dispatchers.Main) {
                    isLoggingOut = false
                }
            }
        }
    }
}

@Composable
private fun OverlayCerrandoSesion(visible: Boolean) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(240)),
        modifier = Modifier
            .fillMaxSize()
            .zIndex(100f)
    ) {
        val isDark = LocalIsDarkTheme.current
        val infiniteTransition = rememberInfiniteTransition(label = "logoutOverlay")
        val beamAngle by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1500, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "logoutBeamAngle"
        )
        val textPulse by infiniteTransition.animateFloat(
            initialValue = 0.70f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 700, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "logoutTextPulse"
        )

        val beamColors = remember {
            listOf(
                Color.Transparent,
                DelisaRed.copy(alpha = 0.30f),
                DelisaRed,
                Color(0xFFFF5252),
                Color(0xFFFFB74D),
                Color.White.copy(alpha = 0.92f),
                Color(0xFFFF5252),
                DelisaRed,
                DelisaRed.copy(alpha = 0.25f),
                Color.Transparent,
                Color.Transparent,
                Color.Transparent
            )
        }

        val cardBg = if (isDark) Color(0xFF14161B) else Color(0xFFFDFDFE)
        val titleColor = if (isDark) Color.White else Color(0xFF1A1C1E)
        val subtitleColor = if (isDark) Color.White.copy(alpha = 0.65f) else Color(0xFF5F6368)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.66f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
            contentAlignment = Alignment.Center
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.90f, animationSpec = tween(220)),
                exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.94f, animationSpec = tween(180))
            ) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 32.dp)
                        .widthIn(min = 250.dp, max = 310.dp)
                        .shadow(
                            elevation = 24.dp,
                            shape = RoundedCornerShape(26.dp),
                            ambientColor = DelisaRed.copy(alpha = 0.55f),
                            spotColor = DelisaRed.copy(alpha = 0.55f)
                        )
                        .clip(RoundedCornerShape(26.dp))
                        .background(DelisaRed.copy(alpha = 0.28f))
                ) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .graphicsLayer {
                                rotationZ = beamAngle
                                scaleX = 2.6f
                                scaleY = 2.6f
                            }
                            .background(Brush.sweepGradient(beamColors))
                    )

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(2.5.dp),
                        shape = RoundedCornerShape(24.dp),
                        color = cardBg
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 26.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(DelisaRed.copy(alpha = if (isDark) 0.18f else 0.11f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Logout,
                                    contentDescription = null,
                                    tint = DelisaRed,
                                    modifier = Modifier.size(28.dp)
                                )
                            }

                            Text(
                                text = "Cerrando sesión...",
                                color = titleColor.copy(alpha = textPulse),
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Black,
                                textAlign = TextAlign.Center
                            )

                            Text(
                                text = "Desconectando y limpiando datos locales",
                                color = subtitleColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    }
}
