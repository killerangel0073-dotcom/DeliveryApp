package com.gruposanangel.delivery.SegundoPlano

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import kotlin.math.sqrt
import android.media.MediaPlayer
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationCompat
import com.google.android.gms.location.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.gruposanangel.delivery.R
import com.gruposanangel.delivery.data.AppDatabase
import com.gruposanangel.delivery.data.RepositoryLocation
import com.gruposanangel.delivery.utilidades.GoogleServicesUtils
import com.gruposanangel.delivery.utilidades.TimeManager
import com.gruposanangel.delivery.utilidades.hayInternet
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.coroutineContext

object LocationConfig {
    const val LIMITE_VELOCIDAD = 70f
    const val MARGEN_APAGADO_ALERTA = 68f
    const val VELOCIDAD_MAX_SALTO = 250f
    const val DISTANCIA_MAX_SALTO = 2000f
    const val WAKELOCK_TIMEOUT = 10 * 60 * 1000L // 10 minutos
    const val NOTIFY_THROTTLE_MS = 120_000L

    // Batching Audit (Firestore)
    const val BATCH_MIN_POINTS = 50
    const val BATCH_MAX_WAIT_TIME_MS = 15 * 60 * 1000L // 15 minutos
}

class LocationService : Service() {

    private var batteryReceiverRegistered = false
    private var lastUploadedLocation: Location? = null
    private var lastUploadTimestamp: Long = 0
    private var lastBatchSyncTimestamp: Long = 0
    private var lastBatchAttemptTimestamp: Long = 0
    private var batchBackoffMs: Long = 30_000L

    private val DISTANCIA_MINIMA_CARRETERA = 15f
    private val DISTANCIA_MINIMA_BAJA_VEL = 5f
    private val INTERVALO_SUBIDA_MOVIMIENTO_MS = 5000L
    private val INTERVALO_MAX_QUIETO_MS = 30_000L

    private var lastLocation: Location? = null
    private var lastFusedFixRealtimeMs: Long = 0L
    private var nativeFallbackActive = false
    private var locationManager: LocationManager? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private val TAG = "LocationService"
    private val RTDB_URL = "https://appventas--san-angel-default-rtdb.firebaseio.com/"

    private var fusedLocationClient: FusedLocationProviderClient? = null
    private val firebaseUser get() = FirebaseAuth.getInstance().currentUser
    private val firestore = FirebaseFirestore.getInstance()
    private val rtdb = FirebaseDatabase.getInstance(RTDB_URL).reference
    private lateinit var repoLocation: RepositoryLocation
    private lateinit var visitEngine: VisitDetectionEngine
    private lateinit var db: AppDatabase

    @Volatile
    private var rutaNombreCache: String? = null
    private var ultimaRecargaRutaMs: Long = 0L

    // Límite de velocidad sincronizado con Firebase
    private var limiteVelocidadActual = 70f
    private var configListener: ListenerRegistration? = null

    val velocidadActual = mutableStateOf(0f)

    // ===============================
    // DOBLE VELOCIDAD (UI vs LÓGICA)
    // ===============================
    private var velocidadUIInterna = 0f
    val velocidadUI = mutableStateOf(0f)

    private var velocidadLogicaInterna = 0f
    val velocidadLogica = mutableStateOf(0f)

    val alertaVelocidad = mutableStateOf<Float?>(null)

    private var alarmaActiva = false
    private var mediaPlayer: MediaPlayer? = null

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(serviceJob + Dispatchers.IO)

    private var lastSupervisorNotifyAt = 0L
    private val supervisorNotifyThrottleMs = 120_000L
    private var lastMockAlertAt = 0L

    // Telemetría de conducción independiente de orientación (frenones, acelerones y baches/topes)
    private var sensorManager: SensorManager? = null
    private var linearAccelSensor: Sensor? = null
    private var gravitySensor: Sensor? = null
    private var rawAccelSensor: Sensor? = null
    private var accelListenerRegistered = false
    private val gravityVec = FloatArray(3)
    @Volatile private var hasGravityFix = false
    @Volatile private var horizEmaG = 0f
    @Volatile private var picoHorizSostenidoG = 0f
    @Volatile private var picoHorizTs = 0L
    @Volatile private var picoVertBacheG = 0f
    @Volatile private var picoVertBacheTs = 0L
    private var prevSpeedKmhRaw: Float? = null
    private var prevSpeedElapsedMs: Long = 0L
    private var lastDrivingEventMs: Long = 0L
    private var lastBumpEventMs: Long = 0L

    private val CHANNEL_LOCATION = "location_channel_v1"
    private val CHANNEL_ALERTS = "velocidad_alert_channel_v1"

    override fun onCreate() {
        super.onCreate()
        isRunning = true

        if (!tienePermisosUbicacion()) {
            Log.e(TAG, "❌ Permisos ausentes en onCreate. Abortando servicio.")
            stopSelf()
            return
        }

        try {
            createLocationChannelIfNeeded()
            createAlertsChannelIfNeeded()
            iniciarForegroundSeguro()
        } catch (e: Exception) {
            Log.e(TAG, "❌ Crash fatal al iniciar startForeground: ${e.message}")
            stopSelf()
            return
        }

        try {
            if (GoogleServicesUtils.isGooglePlayServicesAvailable(this)) {
                fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
            } else {
                Log.w(TAG, "⚠️ Huawei/Sin GMS detectado: activando LocationManager nativo.")
            }
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error instanciando FusedLocation: ${e.message}")
        }

        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        linearAccelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        rawAccelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        db = AppDatabase.getDatabase(this)
        repoLocation = RepositoryLocation(db.locationDao(), db.visitaDao())
        visitEngine = VisitDetectionEngine(db.clienteDao(), db.visitaDao())

        val prefs = getSharedPreferences("config_gps", Context.MODE_PRIVATE)
        limiteVelocidadActual = prefs.getFloat("limite_velocidad", 70f)
        rutaNombreCache = prefs.getString("ruta_cache", null)

        renovarWakeLock()
        requestLocationUpdates()
        registrarBatteryReceiver()
        iniciarWatchdog()
        iniciarEscuchaConfiguracion()

        serviceScope.launch {
            visitEngine.refrescarClientesSiNecesario(forzar = true)
            firebaseUser?.uid?.let { cargarRutaConCache(it, forzar = true) }
            iniciarLoopDeSincronizacionUnificado()
        }
    }

    private fun iniciarForegroundSeguro() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(1, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(1, buildNotification())
        }
    }

    // ==========================================
    // MOTOR ÚNICO DE SINCRONIZACIÓN (SIN POLLING A FIRESTORE)
    // ==========================================
    private suspend fun iniciarLoopDeSincronizacionUnificado() {
        while (coroutineContext.isActive) {
            delay(2000) // Revisión cada 2s; las lecturas GPS alimentan VisitEngine en tiempo real

            val user = firebaseUser ?: continue
            val ruta = cargarRutaConCache(user.uid, forzar = false)

            // Respaldo GNSS nativo si Fused lleva > 15s sin entregar señal (zonas rurales / túneles)
            val tiempoSinFused = SystemClock.elapsedRealtime() - lastFusedFixRealtimeMs
            if (fusedLocationClient == null || (lastFusedFixRealtimeMs > 0 && tiempoSinFused > 15_000L)) {
                withContext(Dispatchers.Main) { activarFallbackNativo() }
            }

            val loc = lastLocation ?: continue

            if (ruta == null) {
                LocationState.updateUbicacion(loc)
                continue
            }

            val now = System.currentTimeMillis()
            val tiempoSinSubir = now - lastUploadTimestamp
            val distanciaDesdeUltimaSubida = lastUploadedLocation?.distanceTo(loc) ?: Float.MAX_VALUE

            val velocidad = velocidadActual.value
            val statusActual = if (velocidad > 1.5f) "MOVING" else "ONLINE"

            // Muestreo adaptativo: alta resolución cerca de clientes o a baja velocidad
            val altaResolucion = velocidad <= 15f || visitEngine.estaCercaDeAlgunCliente(loc)
            val umbralDistancia = if (altaResolucion) DISTANCIA_MINIMA_BAJA_VEL else DISTANCIA_MINIMA_CARRETERA

            val debeSubirPorMovimiento = distanciaDesdeUltimaSubida >= umbralDistancia &&
                    tiempoSinSubir >= INTERVALO_SUBIDA_MOVIMIENTO_MS

            val debeSubirPorTiempo = tiempoSinSubir >= INTERVALO_MAX_QUIETO_MS

            if (debeSubirPorMovimiento || debeSubirPorTiempo) {
                val gpsTimestamp = if (loc.time > TimeManager.MIN_TIMESTAMP_VALIDO) loc.time else now
                val esMock = LocationCompat.isMock(loc)

                repoLocation.guardarUbicacion(
                    lat = loc.latitude,
                    lng = loc.longitude,
                    accuracy = loc.accuracy,
                    speed = velocidad,
                    battery = BatteryState.state.value.level,
                    ruta = ruta,
                    status = statusActual,
                    timestampMs = gpsTimestamp,
                    isMock = esMock
                )

                if (hayInternet(this@LocationService)) {
                    actualizarRealtimeLive(
                        uid = user.uid,
                        lat = loc.latitude,
                        lng = loc.longitude,
                        accuracy = loc.accuracy,
                        speed = velocidad,
                        bearing = loc.bearing,
                        battery = BatteryState.state.value.level,
                        isCharging = BatteryState.state.value.isCharging,
                        status = statusActual,
                        ruta = ruta
                    )
                }

                lastUploadTimestamp = now
                lastUploadedLocation = Location(loc)
            }

            // ==========================================
            // PASO 2: BATCHING INTELIGENTE CON BACKOFF + WORKMANAGER
            // ==========================================
            val tiempoDesdeUltimoBatch = now - lastBatchSyncTimestamp
            val tiempoDesdeUltimoIntento = now - lastBatchAttemptTimestamp
            val conteoPendientes = repoLocation.obtenerConteoPendientes()

            val debeSincronizarBatch = conteoPendientes >= LocationConfig.BATCH_MIN_POINTS ||
                    (conteoPendientes > 0 && tiempoDesdeUltimoBatch >= LocationConfig.BATCH_MAX_WAIT_TIME_MS)

            if (debeSincronizarBatch && tiempoDesdeUltimoIntento >= batchBackoffMs) {
                lastBatchAttemptTimestamp = now
                if (hayInternet(this@LocationService)) {
                    val exitoLoc = repoLocation.sincronizarLoteAFirestore()
                    val exitoVisitas = repoLocation.sincronizarVisitasPendientes()
                    if (exitoLoc && exitoVisitas) {
                        lastBatchSyncTimestamp = now
                        batchBackoffMs = 30_000L
                    } else {
                        batchBackoffMs = (batchBackoffMs * 2).coerceAtMost(300_000L)
                        LocationSyncWorker.enqueue(this@LocationService)
                    }
                } else {
                    // Sin red: delegamos a WorkManager para que suba automáticamente al recuperar señal
                    batchBackoffMs = (batchBackoffMs * 2).coerceAtMost(300_000L)
                    LocationSyncWorker.enqueue(this@LocationService)
                }
            }
        }
    }

    private fun actualizarRealtimeLive(
        uid: String,
        lat: Double,
        lng: Double,
        accuracy: Float,
        speed: Float,
        bearing: Float,
        battery: Int,
        isCharging: Boolean,
        status: String,
        ruta: String
    ) {
        val data = mapOf(
            "latitude" to lat,
            "longitude" to lng,
            "accuracy" to accuracy,
            "speed" to speed,
            "bearing" to bearing,
            "battery" to battery,
            "isCharging" to isCharging,
            "status" to status,
            "ruta" to ruta,
            "timestamp" to System.currentTimeMillis()
        )
        rtdb.child("vendedores_en_vivo").child(uid).setValue(data)
            .addOnFailureListener { e -> Log.w(TAG, "RTDB Error en setValue: ${e.message}") }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!tienePermisosUbicacion()) {
            Log.e(TAG, "❌ Sin permisos en onStartCommand")
            stopSelf()
            return START_NOT_STICKY
        }

        isRunning = true

        if (intent == null || intent.action == null) {
            Log.d(TAG, "Reinicio por el sistema detectado")
            iniciarForegroundSeguro()
            renovarWakeLock()
            requestLocationUpdates()
            iniciarWatchdog()
        } else {
            when (intent.action) {
                ACTION_START -> {
                    iniciarForegroundSeguro()
                    renovarWakeLock()
                    requestLocationUpdates()
                }
                ACTION_START_PASSIVE -> {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    renovarWakeLock()
                    requestLocationUpdates()
                    Log.i(TAG, "🛰️ Iniciando en modo PASIVO (Sin notificación)")
                }
                ACTION_STOP -> {
                    detenerTodo()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun registrarBatteryReceiver() {
        if (batteryReceiverRegistered) return
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        registerReceiver(batteryReceiver, filter)
        batteryReceiverRegistered = true
    }

    private fun tienePermisosUbicacion(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val background = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        } else true

        return fine && background
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: return
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            if (scale <= 0) return

            val porcentaje = ((level * 100f) / scale).toInt()
            val isCharging =
                status == BatteryManager.BATTERY_STATUS_CHARGING ||
                        status == BatteryManager.BATTERY_STATUS_FULL
            val isPlugged = plugged != 0

            BatteryState.update(
                level = porcentaje,
                isCharging = isCharging,
                isPlugged = isPlugged
            )
        }
    }

    private fun requestLocationUpdates() {
        val client = fusedLocationClient
        if (client == null) {
            activarFallbackNativo()
            return
        }

        // Máxima precisión y respuesta inmediata: setWaitForAccurateLocation(false) evita congelamiento bajo techos de lámina
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3000L)
            .setMinUpdateIntervalMillis(1500L)
            .setMaxUpdateDelayMillis(3000L)
            .setWaitForAccurateLocation(false)
            .setMinUpdateDistanceMeters(0f)
            .build()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            try {
                client.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
            } catch (e: Exception) {
                Log.e(TAG, "Error GPS Fused, activando fallback nativo", e)
                activarFallbackNativo()
            }
        }
    }

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            lastFusedFixRealtimeMs = SystemClock.elapsedRealtime()
            if (nativeFallbackActive && fusedLocationClient != null) {
                desactivarFallbackNativo()
            }
            result.locations.forEach { procesarNuevaUbicacion(it) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun activarFallbackNativo() {
        if (nativeFallbackActive) return
        val lm = locationManager ?: return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 3000L, 0f, nativeLocationListener, Looper.getMainLooper())
                nativeFallbackActive = true
                Log.i(TAG, "🛰️ Fallback GNSS nativo activado")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error activando fallback nativo: ${e.message}")
        }
    }

    private fun desactivarFallbackNativo() {
        if (!nativeFallbackActive) return
        try {
            locationManager?.removeUpdates(nativeLocationListener)
        } catch (_: Exception) { }
        nativeFallbackActive = false
        Log.i(TAG, "🛰️ Fallback GNSS nativo desactivado (Fused recuperado)")
    }

    private val nativeLocationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            procesarNuevaUbicacion(location)
        }
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    private fun iniciarWatchdog() {
        val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(this, WatchdogReceiver::class.java)
        val pendingIntent = PendingIntent.getBroadcast(
            this,
            1001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val triggerAt = System.currentTimeMillis() + 20 * 60 * 1000L

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (alarmManager.canScheduleExactAlarms()) {
                    val alarmClockInfo = AlarmManager.AlarmClockInfo(triggerAt, pendingIntent)
                    alarmManager.setAlarmClock(alarmClockInfo, pendingIntent)
                } else {
                    Log.w("Watchdog", "No se puede programar alarma exacta: permiso no concedido")
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
        } catch (se: SecurityException) {
            Log.e("Watchdog", "No se puede programar alarma exacta: ${se.message}")
        }
    }

    private fun iniciarEscuchaConfiguracion() {
        configListener?.remove()
        configListener = firestore.collection("config").document("gps")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.e(TAG, "Error escuchando config", error)
                    return@addSnapshotListener
                }
                if (snapshot != null && snapshot.exists()) {
                    val nuevoLimite = snapshot.getDouble("limite_velocidad")?.toFloat() ?: 70f
                    limiteVelocidadActual = nuevoLimite
                    getSharedPreferences("config_gps", Context.MODE_PRIVATE)
                        .edit().putFloat("limite_velocidad", nuevoLimite).apply()
                    Log.i(TAG, "Límite de velocidad actualizado desde Firebase: $nuevoLimite km/h")
                }
            }
    }

    private fun procesarNuevaUbicacion(location: Location) {
        // --- 0. ESCUDO ANTI-FRAUDE (MOCK GPS) ---
        val esMock = LocationCompat.isMock(location)
        if (esMock) {
            LocationState.updateMockAlert(true)
            val now = System.currentTimeMillis()
            if (now - lastMockAlertAt > 30_000L) {
                lastMockAlertAt = now
                Log.e(TAG, "🚨 UBICACIÓN SIMULADA (MOCK GPS) DETECTADA. Fix bloqueado para validación.")
            }
            // Guardamos evidencia de fraude en Room si tiene ruta, pero NO actualizamos LocationState ni VisitEngine
            serviceScope.launch {
                val ruta = rutaNombreCache ?: return@launch
                repoLocation.guardarUbicacion(
                    lat = location.latitude,
                    lng = location.longitude,
                    accuracy = location.accuracy,
                    speed = 0f,
                    battery = BatteryState.state.value.level,
                    ruta = ruta,
                    status = "MOCK_DETECTED",
                    timestampMs = System.currentTimeMillis(),
                    isMock = true
                )
            }
            return
        } else if (LocationState.alertaMockGps.value) {
            LocationState.updateMockAlert(false)
        }

        // --- 1. FILTRO DE ANTIGÜEDAD INMUNE A CAMBIO DE RELOJ (elapsedRealtimeNanos) ---
        val edadMs = (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000L
        if (edadMs > 90_000L) {
            Log.w(TAG, "Ignorada: Ubicación vieja detectada (${edadMs}ms)")
            return
        }

        // --- 2. FILTRO DE PRECISIÓN ADAPTADO A CAMPO RURAL ---
        if (!location.hasAccuracy() || location.accuracy > 120f) {
            Log.w(TAG, "Ignorada: Precisión demasiado baja (${location.accuracy}m)")
            return
        }

        // --- 3. FILTRO DE SALTOS IMPOSIBLES ---
        lastLocation?.let {
            val distancia = location.distanceTo(it)
            val deltaSegundos = (location.elapsedRealtimeNanos - it.elapsedRealtimeNanos) / 1_000_000_000f

            if (deltaSegundos > 0) {
                val velocidadCalculada = (distancia / deltaSegundos) * 3.6f
                if (velocidadCalculada > LocationConfig.VELOCIDAD_MAX_SALTO && distancia > LocationConfig.DISTANCIA_MAX_SALTO) {
                    Log.e(TAG, "⚠️ Salto detectado ($velocidadCalculada km/h). Reseteando referencia.")
                    lastLocation = null
                    lastUploadedLocation = null
                    return
                }
            }
        }

        renovarWakeLock()
        Log.i(TAG, "✅ GPS OK → Provider: ${location.provider} | Precisión: ${location.accuracy}m")

        // --- 4. CÁLCULO DE VELOCIDAD ---
        val speedKmhRaw = if (location.hasSpeed()) {
            location.speed * 3.6f
        } else {
            lastLocation?.let {
                val d = location.distanceTo(it)
                val t = (location.elapsedRealtimeNanos - it.elapsedRealtimeNanos) / 1_000_000_000f
                if (t > 0) (d / t) * 3.6f else 0f
            } ?: 0f
        }

        velocidadUIInterna = 0.65f * speedKmhRaw + 0.35f * velocidadUIInterna
        val velocidadFinalUI = if (velocidadUIInterna < 0.8f) 0f else velocidadUIInterna
        velocidadUI.value = velocidadFinalUI
        LocationState.updateVelocidad(velocidadFinalUI)

        velocidadLogicaInterna = 0.25f * speedKmhRaw + 0.75f * velocidadLogicaInterna
        val velocidadFinalLogica = if (velocidadLogicaInterna < 1.5f) 0f else velocidadLogicaInterna
        velocidadLogica.value = velocidadFinalLogica
        velocidadActual.value = velocidadFinalLogica

        // Activar sensores inerciales a cualquier velocidad de circulación (>= 3 km/h) para evaluar frenones, acelerones y baches/topes
        actualizarEstadoSensorConduccion(velocidadFinalLogica, speedKmhRaw)
        evaluarEventoConduccion(location, speedKmhRaw)

        // --- 5. CONSERVAR TIMESTAMP REAL DEL FIX GPS ---
        val fixCopia = Location(location)
        lastLocation = fixCopia
        LocationState.updateUbicacion(fixCopia)

        // --- 6. MOTOR AUTOMÁTICO DE VISITAS (PROXIMIDAD + PARADA + 60s) ---
        val user = firebaseUser
        val ruta = rutaNombreCache
        if (user != null && !ruta.isNullOrBlank()) {
            val fixTime = if (fixCopia.time > TimeManager.MIN_TIMESTAMP_VALIDO) fixCopia.time else System.currentTimeMillis()
            serviceScope.launch {
                val visitaCerrada = visitEngine.procesarUbicacion(
                    location = fixCopia,
                    velocidadKmh = velocidadFinalLogica,
                    vendedorId = user.uid,
                    rutaId = ruta,
                    timestampMs = fixTime,
                    esMock = false
                )
                if (visitaCerrada) {
                    if (hayInternet(this@LocationService)) {
                        val ok = repoLocation.sincronizarVisitasPendientes()
                        if (!ok) LocationSyncWorker.enqueue(this@LocationService)
                    } else {
                        LocationSyncWorker.enqueue(this@LocationService)
                    }
                }
            }
        }

        // --- 7. AUTO-DISPARO DE ALERTA DE VELOCIDAD ---
        val limiteMaximo = limiteVelocidadActual
        val margenApagado = limiteMaximo - 2f

        if (velocidadActual.value > limiteMaximo) {
            if (!alarmaActiva) {
                alarmaActiva = true
                lanzarAlertaExceso(velocidadActual.value)
                Log.w(TAG, "🚨 ALERTA: Exceso detectado (>${limiteMaximo.toInt()} km/h)")
            }
        } else if (velocidadActual.value < margenApagado) {
            if (alarmaActiva) {
                alarmaActiva = false
                detenerAlarma()
                alertaVelocidad.value = null
                Log.i(TAG, "✅ Velocidad normalizada (<${margenApagado.toInt()} km/h)")
            }
        }
    }

    private fun lanzarAlertaExceso(velocidad: Float) {
        alertaVelocidad.value = velocidad
        reproducirAlarma()
        mostrarNotificacionLocal("⚠️ Exceso de velocidad", "Vas a ${velocidad.toInt()} km/h")

        val now = System.currentTimeMillis()
        if (now - lastSupervisorNotifyAt >= supervisorNotifyThrottleMs) {
            lastSupervisorNotifyAt = now
            serviceScope.launch {
                try {
                    val user = firebaseUser ?: return@launch
                    val ruta = cargarRutaConCache(user.uid, forzar = false) ?: return@launch
                    val token = obtenerTokenSupervisor() ?: return@launch
                    enviarNotificacionSupervisorVelocidad(token, velocidad.toInt(), ruta, user.uid)
                } catch (e: Exception) { Log.e(TAG, "Error Supervisor Alerta", e) }
            }
        }
    }

    private suspend fun obtenerTokenSupervisor(): String? {
        return try {
            val snap = firestore.collection("users")
                .whereEqualTo("puestoTrabajo", "CEO")
                .whereEqualTo("activo", true)
                .get().await()

            val tokens = snap.documents.firstOrNull()?.get("fcmTokens") as? List<*>
            tokens?.firstOrNull() as? String
        } catch (e: Exception) { null }
    }

    private val httpClient = OkHttpClient()

    private fun enviarNotificacionSupervisorVelocidad(
        token: String,
        velocidad: Int,
        ruta: String,
        userId: String
    ) {
        val json = JSONObject().apply {
            put("token", token)
            put("titulo", "Alerta de velocidad")
            put("mensaje", "🚨 Exceso en $ruta: $velocidad km/h")
            put("imagen", "https://upload.wikimedia.org/wikipedia/commons/thumb/7/74/Dominos_pizza_logo.svg/768px-Dominos_pizza_logo.svg.png")
            put("click_action", "OPEN_MAPA")
            put("ventaId", "velocidad-$userId-${System.currentTimeMillis()}")
        }

        val request = Request.Builder()
            .url("https://us-central1-appventas--san-angel.cloudfunctions.net/enviarNotificacion")
            .post(json.toString().toRequestBody("application/json".toMediaType()))
            .build()

        httpClient.newCall(request).enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) {
                Log.e(TAG, "Error red supervisor", e)
            }
            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                response.close()
            }
        })
    }

    private var vibrando = false

    private fun gestionarVibracion(encender: Boolean) {
        if (encender && vibrando) return
        if (!encender && !vibrando) return

        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as android.os.VibratorManager
                vibratorManager.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator
            }

            if (encender) {
                vibrando = true
                val timings = longArrayOf(0, 500, 500)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val amplitudes = intArrayOf(0, 255, 0)
                    val effect = android.os.VibrationEffect.createWaveform(timings, amplitudes, 0)
                    vibrator.vibrate(effect)
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(timings, 0)
                }
            } else {
                vibrando = false
                vibrator.cancel()
            }
        } catch (e: Exception) {
            vibrando = false
            Log.e(TAG, "❌ Error en motor de vibración: ${e.message}")
        }
    }

    private fun reproducirAlarma() {
        try {
            if (mediaPlayer?.isPlaying == true) return
            detenerAlarma()
            gestionarVibracion(true)

            mediaPlayer = MediaPlayer.create(applicationContext, R.raw.aaaeee)?.apply {
                setOnErrorListener { _, what, extra ->
                    Log.e(TAG, "MediaPlayer error what=$what extra=$extra")
                    detenerAlarma()
                    true
                }
                isLooping = true
                setVolume(1.0f, 1.0f)
                start()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error al reproducir sonido: ${e.message}")
        }
    }

    private fun detenerAlarma() {
        try {
            gestionarVibracion(false)
            mediaPlayer?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error al liberar MediaPlayer: ${e.message}")
        } finally {
            mediaPlayer = null
        }
    }

    private fun renovarWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Delisa::WakeLock").apply {
                    setReferenceCounted(false)
                }
            }
            // Adquisición con timeout acotado (10 min), renovada automáticamente mientras hay fixes activos
            wakeLock?.acquire(LocationConfig.WAKELOCK_TIMEOUT)
        } catch (e: Exception) {
            Log.e(TAG, "WakeLock Error", e)
        }
    }

    /**
     * Obtiene el nombre de la ruta desde caché en memoria / Room / SharedPreferences,
     * consultando Firestore como máximo cada 30 minutos (no cada segundo).
     */
    private suspend fun cargarRutaConCache(userId: String, forzar: Boolean): String? {
        val now = System.currentTimeMillis()
        if (!forzar && rutaNombreCache != null && (now - ultimaRecargaRutaMs) < 30 * 60_000L) {
            return rutaNombreCache
        }

        // 1. Intentar desde Room (0 ms, offline-safe)
        try {
            val userLocal = db.usuarioDao().obtenerPorId(userId)
            val rutaLocal = userLocal?.ultimaRutaNombre ?: userLocal?.ultimaRutaId
            if (!rutaLocal.isNullOrBlank()) {
                rutaNombreCache = rutaLocal
                getSharedPreferences("config_gps", Context.MODE_PRIVATE)
                    .edit().putString("ruta_cache", rutaLocal).apply()
            }
        } catch (_: Exception) { }

        // 2. Refrescar desde Firestore solo si hay red y toca refresco
        if (hayInternet(this) && (forzar || (now - ultimaRecargaRutaMs) >= 30 * 60_000L)) {
            try {
                val userDoc = firestore.collection("users").document(userId).get().await()
                val rutaRef = userDoc.getDocumentReference("rutaAsignada")
                val nombreRemoto = if (rutaRef != null) {
                    val snapshot = rutaRef.get().await()
                    snapshot.getString("nombre") ?: rutaRef.id
                } else {
                    null
                }
                rutaNombreCache = nombreRemoto
                ultimaRecargaRutaMs = now
                getSharedPreferences("config_gps", Context.MODE_PRIVATE).edit().apply {
                    if (nombreRemoto != null) putString("ruta_cache", nombreRemoto) else remove("ruta_cache")
                    apply()
                }
            } catch (_: Exception) {
                ultimaRecargaRutaMs = now - 25 * 60_000L // reintenta en 5 min si falló
            }
        }
        return rutaNombreCache
    }

    private fun buildNotification(): Notification {
        createLocationChannelIfNeeded()
        return NotificationCompat.Builder(this, CHANNEL_LOCATION)
            .setContentTitle("App Delisa")
            .setContentText("Rastreo y validación de ruta activos")
            .setSmallIcon(R.drawable.ic_transparent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun mostrarNotificacionLocal(titulo: String, mensaje: String) {
        createAlertsChannelIfNeeded()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return

        val noti = NotificationCompat.Builder(this, CHANNEL_ALERTS)
            .setContentTitle(titulo)
            .setContentText(mensaje)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        NotificationManagerCompat.from(this).notify(888, noti)
    }

    private fun createLocationChannelIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm?.getNotificationChannel(CHANNEL_LOCATION) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL_LOCATION, "Ubicación", NotificationManager.IMPORTANCE_LOW))
            }
        }
    }

    private fun createAlertsChannelIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm?.getNotificationChannel(CHANNEL_ALERTS) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL_ALERTS, "Alertas", NotificationManager.IMPORTANCE_HIGH))
            }
        }
    }

    private fun detenerTodo() {
        if (batteryReceiverRegistered) {
            try { unregisterReceiver(batteryReceiver) } catch (_: Exception) { }
            batteryReceiverRegistered = false
        }

        isRunning = false
        configListener?.remove()
        configListener = null
        desregistrarSensorConduccion()
        try { fusedLocationClient?.removeLocationUpdates(locationCallback) } catch (_: Exception) { }
        desactivarFallbackNativo()
        detenerAlarma()

        // Cerrar visita en curso y encolar sync antes de cancelar el job
        runBlocking(Dispatchers.IO) {
            try {
                if (::visitEngine.isInitialized) {
                    visitEngine.cerrarVisitaPendienteAlDetener()
                }
                LocationSyncWorker.enqueue(this@LocationService)
            } catch (_: Exception) { }
        }

        serviceJob.cancel()
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) { }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.d(TAG, "Cierre por swipe detectado. Activando Watchdog de emergencia.")
        val intent = Intent(applicationContext, WatchdogReceiver::class.java)
        val pendingIntent = PendingIntent.getBroadcast(
            applicationContext,
            1001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + 5_000,
                pendingIntent
            )
        } else {
            alarmManager.set(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 5_000, pendingIntent)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        super.onDestroy()
        detenerTodo()
    }

    // ==========================================
    // TELEMETRÍA DE CONDUCCIÓN 3D (INDEPENDIENTE DE ORIENTACIÓN)
    // Proyecta la aceleración sobre el vector gravedad real del teléfono para separar:
    //  - Componente VERTICAL (topes / baches / impactos de suspensión)
    //  - Componente HORIZONTAL sostenida (frenones y acelerones bruscos)
    // ==========================================
    private val drivingSensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            if (event == null) return
            when (event.sensor.type) {
                Sensor.TYPE_GRAVITY -> {
                    gravityVec[0] = event.values[0]
                    gravityVec[1] = event.values[1]
                    gravityVec[2] = event.values[2]
                    hasGravityFix = true
                }
                Sensor.TYPE_LINEAR_ACCELERATION -> {
                    procesarVectorLineal(event.values[0], event.values[1], event.values[2])
                }
                Sensor.TYPE_ACCELEROMETER -> {
                    // Respaldo universal para equipos sin sensor virtual TYPE_LINEAR_ACCELERATION / TYPE_GRAVITY
                    val alpha = 0.85f
                    if (!hasGravityFix) {
                        gravityVec[0] = event.values[0]
                        gravityVec[1] = event.values[1]
                        gravityVec[2] = event.values[2]
                        hasGravityFix = true
                        return
                    }
                    gravityVec[0] = alpha * gravityVec[0] + (1f - alpha) * event.values[0]
                    gravityVec[1] = alpha * gravityVec[1] + (1f - alpha) * event.values[1]
                    gravityVec[2] = alpha * gravityVec[2] + (1f - alpha) * event.values[2]
                    val lx = event.values[0] - gravityVec[0]
                    val ly = event.values[1] - gravityVec[1]
                    val lz = event.values[2] - gravityVec[2]
                    procesarVectorLineal(lx, ly, lz)
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private fun procesarVectorLineal(ax: Float, ay: Float, az: Float) {
        val nowMs = SystemClock.elapsedRealtime()
        val gNorm = sqrt(
            gravityVec[0] * gravityVec[0] +
                    gravityVec[1] * gravityVec[1] +
                    gravityVec[2] * gravityVec[2]
        )

        val vertG: Float
        val horizG: Float
        if (hasGravityFix && gNorm in 6.0f..14.0f) {
            val ux = gravityVec[0] / gNorm
            val uy = gravityVec[1] / gNorm
            val uz = gravityVec[2] / gNorm
            // Proyección escalar sobre el eje vertical real de la Tierra (inmune a rotación del celular)
            val dot = ax * ux + ay * uy + az * uz
            vertG = kotlin.math.abs(dot) / 9.81f
            // Vector residual paralelo al plano de la calle
            val hx = ax - dot * ux
            val hy = ay - dot * uy
            val hz = az - dot * uz
            horizG = sqrt(hx * hx + hy * hy + hz * hz) / 9.81f
        } else {
            val totalG = sqrt(ax * ax + ay * ay + az * az) / 9.81f
            vertG = totalG * 0.7f
            horizG = totalG * 0.7f
        }

        // Suavizado horizontal: filtra golpes instantáneos de 1 muestra y retiene frenados/aceleraciones reales
        horizEmaG = 0.45f * horizG + 0.55f * horizEmaG
        if (nowMs - picoHorizTs > 3_500L || horizEmaG > picoHorizSostenidoG) {
            picoHorizSostenidoG = horizEmaG
            picoHorizTs = nowMs
        }

        // Impacto vertical dominante -> candidato a bache / tope (solo si domina claramente sobre el plano horizontal)
        if (vertG >= 0.85f && vertG >= horizG * 1.15f) {
            if (nowMs - picoVertBacheTs > 3_000L || vertG > picoVertBacheG) {
                picoVertBacheG = vertG
                picoVertBacheTs = nowMs
            }
        }
    }

    private fun actualizarEstadoSensorConduccion(velocidadLogicaKmh: Float, velocidadRawKmh: Float) {
        val sm = sensorManager ?: return
        val enMovimiento = velocidadLogicaKmh >= 3f || velocidadRawKmh >= 3f
        if (enMovimiento && !accelListenerRegistered) {
            try {
                val usarFusionNativa = linearAccelSensor != null && gravitySensor != null
                if (usarFusionNativa) {
                    sm.registerListener(drivingSensorListener, gravitySensor, SensorManager.SENSOR_DELAY_UI)
                    sm.registerListener(drivingSensorListener, linearAccelSensor, SensorManager.SENSOR_DELAY_UI)
                    accelListenerRegistered = true
                } else if (rawAccelSensor != null) {
                    sm.registerListener(drivingSensorListener, rawAccelSensor, SensorManager.SENSOR_DELAY_UI)
                    accelListenerRegistered = true
                }
            } catch (_: Exception) { }
        } else if (velocidadLogicaKmh < 1.5f && velocidadRawKmh < 1.5f && accelListenerRegistered) {
            desregistrarSensorConduccion()
        }
    }

    private fun desregistrarSensorConduccion() {
        if (!accelListenerRegistered) return
        try {
            sensorManager?.unregisterListener(drivingSensorListener)
        } catch (_: Exception) { }
        accelListenerRegistered = false
        horizEmaG = 0f
        picoHorizSostenidoG = 0f
        picoVertBacheG = 0f
        hasGravityFix = false
    }

    private fun evaluarEventoConduccion(location: Location, speedKmhRaw: Float) {
        val nowElapsed = SystemClock.elapsedRealtime()
        val prevV = prevSpeedKmhRaw
        val prevT = prevSpeedElapsedMs
        prevSpeedKmhRaw = speedKmhRaw
        prevSpeedElapsedMs = nowElapsed

        if (prevV == null || prevT <= 0L) return
        val maxAccPermitida = if (location.hasSpeed()) 25f else 15f
        if (!location.hasAccuracy() || location.accuracy > maxAccPermitida) return

        val dtSec = (nowElapsed - prevT) / 1000f
        if (dtSec !in 0.8f..4.5f) return

        val dv = speedKmhRaw - prevV
        val tasa = dv / dtSec
        val ruta = rutaNombreCache ?: return
        val fixTime = if (location.time > TimeManager.MIN_TIMESTAMP_VALIDO) location.time else System.currentTimeMillis()

        // 1. Evaluar FRENÓN o ACELERÓN BRUSCO (a cualquier velocidad, incluso maniobras bruscas a baja velocidad)
        val tieneFuerzaHorizSostenida = (nowElapsed - picoHorizTs) <= 3_500L && picoHorizSostenidoG >= 0.30f
        val tipoManiobra = if (nowElapsed - lastDrivingEventMs >= 8_000L) {
            when {
                (dv <= -20f && tasa <= -12.5f) || (dv <= -14f && tasa <= -9.0f && tieneFuerzaHorizSostenida) -> "HARD_BRAKE"
                (dv >= 20f && tasa >= 11.5f) || (dv >= 14f && tasa >= 8.5f && tieneFuerzaHorizSostenida) -> "HARD_ACCEL"
                else -> null
            }
        } else null

        if (tipoManiobra != null) {
            lastDrivingEventMs = nowElapsed
            picoVertBacheG = 0f // Evitar duplicar como bache si la sacudida fue parte del frenón/acelerón
            val gHorizLog = picoHorizSostenidoG
            serviceScope.launch {
                repoLocation.guardarUbicacion(
                    lat = location.latitude,
                    lng = location.longitude,
                    accuracy = location.accuracy,
                    speed = speedKmhRaw,
                    battery = BatteryState.state.value.level,
                    ruta = ruta,
                    status = tipoManiobra,
                    timestampMs = fixTime,
                    isMock = false
                )
            }
            Log.w(TAG, "🚗 Evento $tipoManiobra: Δv=${dv.toInt()} km/h en ${"%.1f".format(dtSec)}s (tasa=${"%.1f".format(tasa)} km/h/s, horizG=${"%.2f".format(gHorizLog)})")
            return
        }

        // 2. Evaluar IMPACTO POR BACHE O TOPE (pico vertical real en movimiento sin frenada violenta)
        val hayImpactoVertical = (nowElapsed - picoVertBacheTs) <= 3_000L && picoVertBacheG >= 0.85f
        val circulando = speedKmhRaw >= 8f && prevV >= 8f
        val sinFrenadaBrusca = kotlin.math.abs(dv) < 12f
        if (hayImpactoVertical && circulando && sinFrenadaBrusca &&
            (nowElapsed - lastBumpEventMs) >= 10_000L &&
            (nowElapsed - lastDrivingEventMs) >= 3_500L
        ) {
            val gVertLog = picoVertBacheG
            picoVertBacheG = 0f
            lastBumpEventMs = nowElapsed
            serviceScope.launch {
                repoLocation.guardarUbicacion(
                    lat = location.latitude,
                    lng = location.longitude,
                    accuracy = location.accuracy,
                    speed = speedKmhRaw,
                    battery = BatteryState.state.value.level,
                    ruta = ruta,
                    status = "BUMP_DETECTED",
                    timestampMs = fixTime,
                    isMock = false
                )
            }
            Log.w(TAG, "🚧 Bache/Tope detectado a ${speedKmhRaw.toInt()} km/h (vertG=${"%.2f".format(gVertLog)})")
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        var isRunning = false
        const val ACTION_START = "ACTION_START"
        const val ACTION_START_PASSIVE = "ACTION_START_PASSIVE"
        const val ACTION_STOP = "ACTION_STOP"
        const val ACTION_TEST_ALERT = "ACTION_TEST_ALERT"
    }
}
