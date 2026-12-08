package com.gruposanangel.delivery

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.gruposanangel.delivery.utilidades.FcmUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.net.URL

class MyFirebaseMessagingService : FirebaseMessagingService() {

    companion object {
        private const val TAG = "MyFirebaseMessaging"
        private const val CHANNEL_ID_VENTAS = "ventas_v3"   // Actualizado a v3
        private const val CHANNEL_ID_JORNADA = "jornada_v3" // Actualizado a v3
        private const val CHANNEL_ID = "default_v3"

        private const val CHANNEL_NAME = "Notificaciones"
        private const val PREFS_NAME = "fcm_prefs"
        private const val PREF_TOKEN_KEY = "fcm_token"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    /* ============================================================
       CUANDO SE GENERA UN NUEVO TOKEN FCM
    ============================================================ */
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        Log.d(TAG, "Nuevo token generado = $token")

        val prefs: SharedPreferences = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(PREF_TOKEN_KEY, token).apply()

        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid != null) {
            // Usamos corrutinas para llamar a la función suspendida de guardado atómico
            CoroutineScope(Dispatchers.IO).launch {
                FcmUtils.saveTokenToArray(uid, token)
            }
        }
    }

    /* ============================================================
       CUANDO LLEGA UNA NOTIFICACIÓN
    ============================================================ */
    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)

        val title =
            remoteMessage.notification?.title
                ?: remoteMessage.data["titulo"]
                ?: getString(R.string.app_name)

        val body =
            remoteMessage.notification?.body
                ?: remoteMessage.data["mensaje"]
                ?: ""

        showNotification(title, body, remoteMessage.data)
    }

    /* ============================================================
       MOSTRAR NOTIFICACIÓN
    ============================================================ */
    /* ============================================================
     MOSTRAR NOTIFICACIÓN (CORREGIDO PARA IMÁGENES)
  ============================================================ */
    private fun showNotification(title: String, body: String, data: Map<String, String>) {
        val notificationId = (System.currentTimeMillis() % Int.MAX_VALUE).toInt()

        val intentAction = when (data["tipo"]) {
            "CARGA_NUEVA" -> {
                if (data["ordenId"] != null || data["referenciaId"] != null) "OPEN_DETALLE_CARGA" 
                else "OPEN_NOTIFICACIONES"
            }
            "ARQUEO", "LIQUIDACION" -> "OPEN_DETALLE_ARQUEO"
            "VENTA_NUEVA", "VISITA_SIN_VENTA" -> "OPEN_VENTA_DETALLE"
            "CLIENTE_NUEVA", "CLIENTE_NUEVO" -> "OPEN_CLIENTE_DETALLE"
            "JORNADA" -> "OPEN_DASHBOARD_ADMIN"
            else -> "OPEN_MAPA"
        }

        val intent = Intent(this, MainActivity::class.java).apply {
            action = intentAction
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

        val bundle = Bundle()
        for ((k, v) in data) bundle.putString(k, v)
        intent.putExtras(bundle)

        val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        else
            PendingIntent.FLAG_UPDATE_CURRENT

        val pendingIntent = PendingIntent.getActivity(this, notificationId, intent, pendingFlags)

        val channelToUse = when (data["tipo"]) {
            "VENTA_NUEVA" -> CHANNEL_ID_VENTAS
            "JORNADA" -> CHANNEL_ID_JORNADA
            else -> CHANNEL_ID
        }

        val soundUri = when (data["tipo"]) {
            "VENTA_NUEVA" -> Uri.parse("android.resource://${packageName}/raw/notificacionventa")
            "JORNADA" -> Uri.parse("android.resource://${packageName}/raw/iniciofinruta")
            "CARGA_NUEVA" -> Uri.parse("android.resource://${packageName}/raw/sonidonotificacion")
            else -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        }

        val builder = NotificationCompat.Builder(this, channelToUse)
            .setContentTitle(title)
            .setContentText(body)
            // TODO: Cambiar por R.drawable.ic_notification (Vector XML de color blanco plano con transparencia)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .setDefaults(NotificationCompat.DEFAULT_VIBRATE or NotificationCompat.DEFAULT_LIGHTS)
            .setSound(soundUri)


        val imageUrl = data["imagen"]

        if (!imageUrl.isNullOrEmpty()) {
            try {
                // 1. Descargar la imagen
                val url = URL(imageUrl)
                val connection = url.openConnection()
                connection.doInput = true
                connection.connect()
                val input = connection.getInputStream()
                val bitmap: Bitmap? = BitmapFactory.decodeStream(input)

                if (bitmap != null) {
                    // 2. Aplicar UN SOLO estilo (BigPictureStyle)
                    // Este estilo permite ver la imagen grande y también el texto al contraerse
                    builder.setStyle(
                        NotificationCompat.BigPictureStyle()
                            .bigPicture(bitmap)
                            .bigLargeIcon(null as Bitmap?) // Elimina el icono pequeño al expandir
                            .setSummaryText(body)          // El texto se muestra debajo de la foto
                    )
                    // Agregamos la imagen también como LargeIcon para que se vea en pequeño
                    builder.setLargeIcon(bitmap)
                } else {
                    builder.setStyle(NotificationCompat.BigTextStyle().bigText(body))
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error cargando imagen desde URL: $imageUrl", e)
                builder.setStyle(NotificationCompat.BigTextStyle().bigText(body))
            }
        } else {
            // Si no hay imagen, usamos el estilo de texto largo
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(body))
        }

        // Permisos Android 13+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        NotificationManagerCompat.from(this).notify(notificationId, builder.build())
    }





    /* ============================================================
       CANAL PARA ANDROID 8+
    ============================================================ */
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val audioAttributes = AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .build()

            // Canal General / Cargas con sonido personalizado
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notificaciones generales y de carga"
                setSound(Uri.parse("android.resource://${packageName}/raw/sonidonotificacion"), audioAttributes)
            }

            // Canal Ventas con sonido personalizado
            val ventasChannel = NotificationChannel(
                CHANNEL_ID_VENTAS,
                "Ventas",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notificaciones de ventas realizadas"
                setSound(Uri.parse("android.resource://${packageName}/raw/notificacionventa"), audioAttributes)
            }

            // Canal Jornada con sonido personalizado
            val jornadaChannel = NotificationChannel(
                CHANNEL_ID_JORNADA,
                "Jornada Laboral",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Inicio y fin de ruta de vendedores"
                setSound(Uri.parse("android.resource://${packageName}/raw/iniciofinruta"), audioAttributes)
            }

            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
            manager?.createNotificationChannel(ventasChannel)
            manager?.createNotificationChannel(jornadaChannel)
        }
    }


}
