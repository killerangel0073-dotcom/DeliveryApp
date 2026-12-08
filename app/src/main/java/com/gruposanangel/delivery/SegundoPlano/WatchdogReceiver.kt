package com.gruposanangel.delivery.SegundoPlano

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.gruposanangel.delivery.data.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class WatchdogReceiver : BroadcastReceiver() {

    companion object {
        private const val WATCHDOG_REQUEST_CODE = 1001
        // ⏱ Intervalo más sano: suficiente protección sin molestar al GPS
        private const val WATCHDOG_INTERVAL_MS = 20 * 60 * 1000L
    }

    override fun onReceive(context: Context, intent: Intent) {
        Log.d("Watchdog", "🐶 Watchdog check...")

        // 🛡️ Blindaje: Antes de intentar cualquier inicio de servicio, validamos permisos.
        // Esto evita crashes si el usuario revocó permisos.
        val hasLocation = ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        
        if (!hasLocation) {
            Log.w("Watchdog", "🐶 Abortando: Sin permisos de ubicación.")
            return
        }

        // 🔹 Solo reinicia si el usuario es Vendedor de Ruta
        CoroutineScope(Dispatchers.IO).launch {
            val db = AppDatabase.getDatabase(context)
            val usuario = db.usuarioDao().obtenerUsuarioActual()
            
            val puesto = usuario?.puestoTrabajo?.trim() ?: ""
            val requiereRastreo = puesto == "Vendedor de Ruta" || puesto == "Suplente de Ruta" || usuario?.ultimaRutaId != null
            if (requiereRastreo) {
                // 🔥 Auto-cierre de jornada si ocurrió cambio de día en segundo plano
                usuario?.uid?.let { uid ->
                    val prefs = context.getSharedPreferences("jornada_vendedor_$uid", Context.MODE_PRIVATE)
                    val enRuta = prefs.getBoolean("enRuta", false)
                    val horaInicio = if (prefs.contains("horaInicioRuta")) {
                        prefs.getLong("horaInicioRuta", 0L).takeIf { it > 1704067200000L }
                    } else null
                    val now = System.currentTimeMillis()
                    if (enRuta && horaInicio != null) {
                        val calInicio = java.util.Calendar.getInstance().apply { timeInMillis = horaInicio }
                        val calNow = java.util.Calendar.getInstance().apply { timeInMillis = now }
                        val esMismoDia = calInicio.get(java.util.Calendar.YEAR) == calNow.get(java.util.Calendar.YEAR) &&
                                        calInicio.get(java.util.Calendar.DAY_OF_YEAR) == calNow.get(java.util.Calendar.DAY_OF_YEAR)
                        if (!esMismoDia) {
                            Log.i("Watchdog", "🌙 Cambio de día detectado en Watchdog. Auto-cerrando jornada de $uid")
                            prefs.edit().putBoolean("enRuta", false).remove("horaInicioRuta").apply()
                            try {
                                val firestore = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                                val data = mapOf(
                                    "activo" to false,
                                    "horaFin" to com.google.firebase.Timestamp(java.util.Date(now)),
                                    "vendedorId" to uid,
                                    "ultimaActualizacion" to com.google.firebase.Timestamp(java.util.Date(now)),
                                    "cierreAutomatico" to true,
                                    "motivoCierre" to "CAMBIO_DE_DIA_WATCHDOG"
                                )
                                firestore.collection("jornadas").document(uid)
                                    .set(data, com.google.firebase.firestore.SetOptions.merge())
                            } catch (e: Exception) {
                                Log.e("Watchdog", "Error cerrando jornada en Firestore", e)
                            }
                        }
                    }
                }

                val serviceIntent = Intent(context, LocationService::class.java).apply {
                    action = LocationService.ACTION_START
                }
                ContextCompat.startForegroundService(context, serviceIntent)
            } else {
                Log.d("Watchdog", "🐶 Ignorado: Usuario no requiere rastreo activo ($puesto)")
            }
        }

        // 🔹 Preparamos alarma del Watchdog
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val alarmIntent = Intent(context, WatchdogReceiver::class.java)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            WATCHDOG_REQUEST_CODE,
            alarmIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val triggerAt = System.currentTimeMillis() + WATCHDOG_INTERVAL_MS

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (alarmManager.canScheduleExactAlarms()) {
                    val alarmClockInfo = AlarmManager.AlarmClockInfo(triggerAt, pendingIntent)
                    alarmManager.setAlarmClock(alarmClockInfo, pendingIntent)
                    Log.d("Watchdog", "⏰ Watchdog exact alarm programada")
                } else {
                    Log.w("Watchdog", "Permiso exact alarm no concedido, degradando...")
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAt,
                        pendingIntent
                    )
                    Log.d("Watchdog", "⏰ Watchdog degradada con setExactAndAllowWhileIdle")
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent
                )
                Log.d("Watchdog", "⏰ Watchdog programada con setExactAndAllowWhileIdle (M+)")
            } else {
                alarmManager.setExact(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent
                )
                Log.d("Watchdog", "⏰ Watchdog programada con setExact (<M)")
            }
        } catch (e: Exception) {
            Log.e("Watchdog", "❌ Error al reactivar Watchdog", e)
        }
    }


}
