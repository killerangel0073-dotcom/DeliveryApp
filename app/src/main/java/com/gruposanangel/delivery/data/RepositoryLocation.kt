package com.gruposanangel.delivery.data

import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RepositoryLocation(
    private val locationDao: LocationDao,
    private val visitaDao: VisitaDao? = null
) {
    private val firestore = FirebaseFirestore.getInstance()
    private val TAG = "RepoLocation"
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

    /**
     * VÍA DE AUDITORÍA: Guarda localmente en Room con timestamp real del fix GPS.
     */
    suspend fun guardarUbicacion(
        lat: Double,
        lng: Double,
        accuracy: Float,
        speed: Float,
        battery: Int,
        ruta: String,
        status: String,
        timestampMs: Long = System.currentTimeMillis(),
        isMock: Boolean = false
    ) {
        try {
            locationDao.insertar(
                LocationEntity(
                    latitude = lat,
                    longitude = lng,
                    accuracy = accuracy,
                    speed = speed,
                    battery = battery,
                    timestamp = timestampMs,
                    ruta = ruta,
                    status = status,
                    isMock = isMock
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error guardando en Room: ${e.message}")
        }
    }

    /**
     * VÍA DE SINCRONIZACIÓN POR SEGMENTOS (SIN LÍMITE DE 1 MB):
     * Sube bloques de hasta 50 puntos a historial_rutas/{ruta_fecha}/segmentos/{chunkId}.
     * También actualiza la cabecera del documento padre para compatibilidad con consultas existentes.
     */
    suspend fun sincronizarLoteAFirestore(): Boolean {
        val pendientes = locationDao.obtenerPendientes()
        if (pendientes.isEmpty()) return true

        Log.d(TAG, "🚀 Iniciando sync por segmentos de ${pendientes.size} puntos...")

        val agrupados = pendientes.groupBy {
            "${it.ruta}_${dateFormat.format(Date(it.timestamp))}"
        }

        return try {
            val batch = firestore.batch()

            agrupados.forEach { (docId, puntos) ->
                val parentRef = firestore.collection("historial_rutas").document(docId)
                val firstTs = puntos.first().timestamp
                val lastTs = puntos.last().timestamp
                val chunkId = "${firstTs}_${lastTs}_${puntos.size}"
                val segRef = parentRef.collection("segmentos").document(chunkId)

                val rastroData = puntos.map {
                    mapOf(
                        "lat" to it.latitude,
                        "lng" to it.longitude,
                        "vel" to it.speed,
                        "bat" to it.battery,
                        "ts" to Timestamp(Date(it.timestamp)),
                        "acc" to it.accuracy,
                        "st" to it.status,
                        "mock" to it.isMock
                    )
                }

                batch.set(
                    segRef,
                    mapOf(
                        "inicioTs" to Timestamp(Date(firstTs)),
                        "finTs" to Timestamp(Date(lastTs)),
                        "conteo" to puntos.size,
                        "puntos" to rastroData
                    )
                )

                // Cabecera ligera para saber qué días/rutas tienen historial sin explotar 1MB
                batch.set(
                    parentRef,
                    mapOf(
                        "ruta" to puntos.first().ruta,
                        "fecha" to dateFormat.format(Date(firstTs)),
                        "ultimaActualizacion" to Timestamp(Date(lastTs)),
                        "usaSegmentos" to true
                    ),
                    SetOptions.merge()
                )
            }

            batch.commit().await()
            locationDao.eliminar(pendientes)
            Log.d(TAG, "✅ Segmento (${pendientes.size} pts) sincronizado. Room liberado.")
            true
        } catch (e: Exception) {
            Log.e(TAG, "❌ Fallo sync de segmento a Firestore: ${e.message}")
            false
        }
    }

    /**
     * Drena toda la cola pendiente de ubicaciones en chunks de 50 puntos.
     */
    suspend fun sincronizarTodosLosLotesPendientes(): Boolean {
        var safetyIterations = 0
        while (obtenerConteoPendientes() > 0 && safetyIterations < 200) {
            safetyIterations++
            val ok = sincronizarLoteAFirestore()
            if (!ok) return false
        }
        return true
    }

    /**
     * Sincroniza las visitas auditadas automáticamente (llegada, salida, permanencia) a Firestore.
     */
    suspend fun sincronizarVisitasPendientes(): Boolean {
        val dao = visitaDao ?: return true
        val pendientes = dao.obtenerPendientesSync()
        if (pendientes.isEmpty()) return true

        var allOk = true
        for (visita in pendientes) {
            try {
                val data = mapOf(
                    "id" to visita.id,
                    "clienteId" to visita.clienteId,
                    "clienteNombre" to visita.clienteNombre,
                    "vendedorId" to visita.vendedorId,
                    "rutaId" to visita.rutaId,
                    "fechaDia" to visita.fechaDia,
                    "horaLlegada" to Timestamp(Date(visita.horaLlegada)),
                    "horaSalida" to Timestamp(Date(visita.horaSalida)),
                    "tiempoPermanenciaSeg" to visita.tiempoPermanenciaSeg,
                    "distanciaMinimaMetros" to visita.distanciaMinimaMetros,
                    "mejorPrecisionMetros" to visita.mejorPrecisionMetros,
                    "latLlegada" to visita.latLlegada,
                    "lngLlegada" to visita.lngLlegada,
                    "latSalida" to visita.latSalida,
                    "lngSalida" to visita.lngSalida,
                    "estado" to visita.estado,
                    "tipoValidacion" to visita.tipoValidacion,
                    "ventaIdAsociada" to visita.ventaIdAsociada,
                    "alertaMockGps" to visita.alertaMockGps
                )
                firestore.collection("visitas_auditoria").document(visita.id)
                    .set(data, SetOptions.merge()).await()
                dao.marcarSincronizada(visita.id)
            } catch (e: Exception) {
                allOk = false
                dao.registrarErrorSync(visita.id, e.message ?: "Error de red")
                Log.e(TAG, "Error sincronizando visita ${visita.id}: ${e.message}")
            }
        }
        return allOk
    }

    suspend fun obtenerConteoPendientes(): Int = locationDao.obtenerConteoPendientes()
}
