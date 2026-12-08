package com.gruposanangel.delivery

import ProductoTicketDetalle
import TicketVentaCompleto
import android.util.Log
import com.gruposanangel.delivery.data.VentaDao
import com.gruposanangel.delivery.data.VentaEntity
import com.gruposanangel.delivery.data.VentaDetalleEntity
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import com.gruposanangel.delivery.model.Plantilla_Producto
import kotlinx.coroutines.tasks.await
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Date
import java.util.UUID

class VentaRepository(
    private val ventaDao: VentaDao,
    private val productoDao: com.gruposanangel.delivery.data.ProductoDao
) {

    private var salesListener: ListenerRegistration? = null
    private val repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        // 🔥 Cache compartido entre pantallas/instancias con clave compuesta "rutaId|almacenId" (1 hora de validez)
        private val rutasRecientes = java.util.concurrent.ConcurrentHashMap<String, Long>()
        private val ultimasDescargasDia = java.util.concurrent.ConcurrentHashMap<String, Long>()
        private val descargasDiaMutexes = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()
        private const val CACHE_TIME_LIMIT_MS = 60 * 60 * 1000L // 1 hora
        private const val COOLDOWN_VENTAS_DIA_MS = 2L * 60 * 1000L // 2 minutos
        private const val OVERLAP_INCREMENTAL_MS = 3L * 24 * 60 * 60 * 1000L // Traslape de 3 días

        fun claveRutaAlmacen(rutaId: String, almacenId: String): String {
            return "${rutaId.trim()}|${almacenId.trim()}"
        }

        fun marcarRutaSincronizada(
            rutaId: String,
            almacenId: String,
            timestampMs: Long = System.currentTimeMillis()
        ) {
            val r = rutaId.trim()
            val a = almacenId.trim()
            if (r.isEmpty() && a.isEmpty()) return
            rutasRecientes[claveRutaAlmacen(r, a)] = timestampMs
        }

        fun rutaSincronizadaRecientemente(
            rutaId: String,
            almacenId: String,
            nowMs: Long = System.currentTimeMillis()
        ): Boolean {
            val last = rutasRecientes[claveRutaAlmacen(rutaId, almacenId)] ?: return false
            return (nowMs - last) < CACHE_TIME_LIMIT_MS
        }

        fun rutaPadreSincronizadaRecientemente(
            rutaIdPadre: String,
            nowMs: Long = System.currentTimeMillis()
        ): Boolean {
            val limpio = rutaIdPadre.trim()
            if (limpio.isEmpty()) return false
            val directo = rutasRecientes[limpio]
            if (directo != null && (nowMs - directo) < CACHE_TIME_LIMIT_MS) return true
            val prefijo = "$limpio|"
            return rutasRecientes.entries.any { (k, ts) ->
                k.startsWith(prefijo) && (nowMs - ts) < CACHE_TIME_LIMIT_MS
            }
        }

        fun limpiarCacheRutasRecientes() {
            rutasRecientes.clear()
            ultimasDescargasDia.clear()
        }
    }

    fun escucharVentasFirebase(vendedorId: String) {
        salesListener?.remove()
        
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        val inicioHoy = cal.time

        var query = FirebaseFirestore.getInstance().collection("ventas")
            .whereGreaterThanOrEqualTo("fecha", inicioHoy)

        if (vendedorId.isNotEmpty()) {
            val userRef = FirebaseFirestore.getInstance().collection("users").document(vendedorId)
            // Soporte para búsqueda híbrida (ID o Referencia)
            // Nota: En SnapshotListener complejo a veces da error de índices, usamos la más simple
            query = query.whereIn("vendedorId", listOf(vendedorId, userRef))
        }

        salesListener = query.addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.e("VentaRepo", "Error en listener de ventas: ${error.message}")
                return@addSnapshotListener
            }
            if (snapshot != null) {
                repositoryScope.launch {
                    for (change in snapshot.documentChanges) {
                        if (change.type == com.google.firebase.firestore.DocumentChange.Type.ADDED ||
                            change.type == com.google.firebase.firestore.DocumentChange.Type.MODIFIED) {
                            procesarDocumentoVenta(change.document, FirebaseFirestore.getInstance(), vendedorId)
                        }
                    }
                }
            }
        }
        Log.d("VentaRepo", "📡 Escuchando ventas en tiempo real (Vendedor: ${vendedorId.ifEmpty { "TODOS" }})")
    }

    fun stopEscuchaFirebase() {
        salesListener?.remove()
        salesListener = null
    }

    suspend fun obtenerVentasPorPeriodo(vendedorId: String, inicio: Long, fin: Long): List<VentaEntity> =
        withContext(Dispatchers.IO) {
            if (vendedorId.isEmpty()) {
                ventaDao.obtenerTodasVentasPorPeriodo(inicio, fin)
            } else {
                ventaDao.obtenerVentasPorPeriodo(vendedorId, inicio, fin)
            }
        }

    suspend fun obtenerVentasPorAlmacenPeriodo(almacenId: String, inicio: Long, fin: Long): List<VentaEntity> =
        withContext(Dispatchers.IO) {
            ventaDao.obtenerVentasPorAlmacenPeriodo(almacenId, inicio, fin)
        }

    fun obtenerVentasPorPeriodoFlow(vendedorId: String, inicio: Long, fin: Long): kotlinx.coroutines.flow.Flow<List<VentaEntity>> {
        return if (vendedorId.isEmpty()) {
            ventaDao.obtenerTodasVentasPorPeriodoFlow(inicio, fin)
        } else {
            ventaDao.obtenerVentasPorPeriodoFlow(vendedorId, inicio, fin)
        }
    }

    fun obtenerVentasPorUnidadPeriodoFlow(almacenId: String, rutaId: String, rutaIdReal: String, inicio: Long, fin: Long): kotlinx.coroutines.flow.Flow<List<VentaEntity>> {
        return ventaDao.obtenerVentasPorUnidadPeriodoFlow(almacenId, rutaId, rutaIdReal, inicio, fin)
    }

    suspend fun obtenerVentasPorUnidadPeriodo(almacenId: String, rutaId: String, rutaIdReal: String, inicio: Long, fin: Long): List<VentaEntity> =
        withContext(Dispatchers.IO) {
            ventaDao.obtenerVentasPorUnidadPeriodo(almacenId, rutaId, rutaIdReal, inicio, fin)
        }

    fun obtenerDetallesPorPeriodoFlow(vendedorId: String, inicio: Long, fin: Long): kotlinx.coroutines.flow.Flow<List<VentaDetalleEntity>> {
        return ventaDao.obtenerDetallesPorPeriodoFlow(vendedorId, inicio, fin)
    }

    fun obtenerDetallesPorUnidadPeriodoFlow(almacenId: String, rutaId: String, rutaIdReal: String, inicio: Long, fin: Long): kotlinx.coroutines.flow.Flow<List<VentaDetalleEntity>> {
        return ventaDao.obtenerDetallesPorUnidadPeriodoFlow(almacenId, rutaId, rutaIdReal, inicio, fin)
    }

    suspend fun obtenerTicketCompleto(ticketId: String): TicketVentaCompleto? {
        val ventaLocal = ventaDao.obtenerVentaPorId(ticketId)
        val detalles = ventaDao.obtenerDetallesPorVenta(ticketId)

        // 🛡️ LÓGICA DE RECUPERACIÓN: 
        // Solo usamos el ticket local si tenemos los productos O si es una visita de $0 (que no lleva productos).
        // Si es una venta > $0 pero no tiene detalles en Room, forzamos la descarga desde Firestore.
        if (ventaLocal != null && (detalles.isNotEmpty() || ventaLocal.total == 0.0)) {
            val productos = detalles.map {
                ProductoTicketDetalle(
                    nombre = it.nombre,
                    cantidad = it.cantidad,
                    precio = it.precio,
                    categoria = it.categoria
                )
            }

            // 🛡️ OPTIMIZACIÓN: Usamos los datos que ya tenemos en Room para velocidad instantánea
            val fotoFinal = ventaLocal.clienteImagenUrl ?: ""
            val vendedorNombre = ventaLocal.vendedorNombre ?: "Vendedor"
            var evidenciaFinal = ventaLocal.fotoEvidenciaVisita

            // 🔥 Recuperar foto de evidencia desde Firestore si falta en local o si apunta a archivo local inexistente (ej. vista desde Admin)
            val necesitaEvidenciaNube = evidenciaFinal.isNullOrBlank() ||
                (evidenciaFinal.startsWith("/") && !java.io.File(evidenciaFinal).exists())
            if (necesitaEvidenciaNube && ventaLocal.sincronizado) {
                try {
                    val docId = ventaLocal.firestoreId?.takeIf { it.isNotBlank() } ?: ventaLocal.id
                    val remoteDoc = withTimeoutOrNull(3000L) {
                        FirebaseFirestore.getInstance().collection("ventas").document(docId).get().await()
                    }
                    val remoteEvidencia = remoteDoc?.getString("fotoEvidenciaVisita")?.takeIf { it.isNotBlank() }
                    if (remoteEvidencia != null) {
                        evidenciaFinal = remoteEvidencia
                        ventaDao.actualizarVenta(
                            ventaLocal.copy(
                                fotoEvidenciaVisita = remoteEvidencia,
                                fotoSincronizada = true
                            )
                        )
                    }
                } catch (_: Exception) { }
            }

            // 🔥 SEGUNDO PLANO: Si la foto del cliente está vacía, intentamos recuperarla de la nube sin bloquear la pantalla
            if (fotoFinal.isEmpty()) {
                GlobalScope.launch(Dispatchers.IO) {
                    try {
                        val firestore = FirebaseFirestore.getInstance()
                        val clienteDoc = firestore.collection("clientes").document(ventaLocal.clienteId).get().await()
                        val fotoRemota = clienteDoc.getString("FotografiaCliente") ?: clienteDoc.getString("fotografiaUrl") ?: ""
                        if (fotoRemota.isNotEmpty()) {
                            // Guardamos en Room para que la próxima vez ya esté ahí
                            ventaDao.actualizarVenta(ventaLocal.copy(clienteImagenUrl = fotoRemota))
                        }
                    } catch (e: Exception) { }
                }
            }

            return TicketVentaCompleto(
                numeroTicket = ventaLocal.id,
                cliente = ventaLocal.clienteNombre,
                total = ventaLocal.total,
                fecha = Date(ventaLocal.fecha),
                sincronizado = ventaLocal.sincronizado,
                fotoCliente = fotoFinal,
                productos = productos,
                vendedorNombre = vendedorNombre,
                fueraDeRango = ventaLocal.fueraDeRango,
                fotoEvidenciaUrl = evidenciaFinal,
                estado = ventaLocal.estado,
                motivoCancelacion = ventaLocal.motivoCancelacion,
                motivoVisita = ventaLocal.motivoVisita,
                origenDatos = "LOCAL",
                distanciaAlClienteMetros = ventaLocal.distanciaAlClienteMetros,
                precisionGpsMetros = ventaLocal.precisionGpsMetros,
                tiempoPermanenciaSeg = ventaLocal.tiempoPermanenciaSeg,
                horaLlegadaLocal = ventaLocal.horaLlegadaLocal,
                origenValidacion = ventaLocal.origenValidacion,
                alertaMockGps = ventaLocal.alertaMockGps
            )
        }

        return obtenerTicketCompletoFirestore(ticketId)
    }

    suspend fun obtenerTicketCompletoFirestorePorCliente(clienteId: String): TicketVentaCompleto? = withContext(Dispatchers.IO) {
        val firestore = FirebaseFirestore.getInstance()
        try {
            val q = firestore.collection("ventas")
                .whereEqualTo("clienteId", clienteId)
                .orderBy("fecha", com.google.firebase.firestore.Query.Direction.DESCENDING)
                .limit(1)
                .get().await()
            
            val doc = q.documents.firstOrNull() ?: return@withContext null
            obtenerTicketCompletoFirestore(doc.id)
        } catch (e: Exception) {
            Log.e("VentaRepo", "Error buscando historial cloud del cliente", e)
            null
        }
    }

    suspend fun obtenerTicketCompletoFirestore(ticketId: String): TicketVentaCompleto? = withContext(Dispatchers.IO) {
        val firestore = FirebaseFirestore.getInstance()
        try {
            val doc = firestore.collection("ventas").document(ticketId).get().await()
            if (!doc.exists()) {
                Log.w("VentaRepo", "El ticket $ticketId no existe en Firestore")
                return@withContext null
            }

            val clienteId = when (val clienteRaw = doc.get("clienteId") ?: doc.get("clienteRef") ?: doc.get("id_cliente")) {
                is com.google.firebase.firestore.DocumentReference -> clienteRaw.id
                else -> clienteRaw?.toString() ?: ""
            }

            val vendedorId = when (val vendRaw = doc.get("vendedorId") ?: doc.get("vendedorRef")) {
                is com.google.firebase.firestore.DocumentReference -> vendRaw.id
                else -> vendRaw?.toString() ?: ""
            }

            val clienteNombre = doc.getString("clienteNombre") ?: "Cliente"
            val total = (doc.get("total") as? Number)?.toDouble() ?: 0.0
            val fecha = doc.getTimestamp("fecha")?.toDate() ?: Date()

            var fotoUrl = doc.getString("clienteImagenUrl") ?: doc.getString("FotografiaCliente") ?: ""

            if (fotoUrl.isEmpty() && clienteId.isNotEmpty()) {
                try {
                    val clienteDoc = firestore.collection("clientes").document(clienteId).get().await()
                    if (clienteDoc.exists()) {
                        fotoUrl = clienteDoc.getString("FotografiaCliente") ?: ""
                    }
                } catch (e: Exception) { }
            }

            var vendedorNombre = doc.getString("vendedorNombre") ?: "Vendedor"
            if ((vendedorNombre == "Vendedor") && vendedorId.isNotEmpty()) {
                try {
                    val vendedorDoc = firestore.collection("users").document(vendedorId).get().await()
                    if (vendedorDoc.exists()) {
                        vendedorNombre = vendedorDoc.getString("nombre") ?: "Vendedor"
                    }
                } catch (e: Exception) { }
            }

            var prodsSnap = firestore.collection("ventas").document(ticketId).collection("productos").get().await()
            if (prodsSnap.isEmpty) {
                prodsSnap = firestore.collection("ventas").document(ticketId).collection("detalles").get().await()
            }
            
            val productos = prodsSnap.documents.map { pDoc ->
                val nombre = pDoc.getString("nombre") ?: "Producto"
                val pId = pDoc.id
                val baseId = pId.split("_")[0]
                
                // 🔥 BÚSQUEDA INTELIGENTE DE CATEGORÍA
                val catFirestore = pDoc.getString("categoria")
                val catFinal = if (catFirestore.isNullOrBlank() || catFirestore == "General") {
                    val prodLocal = productoDao.getProductoById(baseId) ?: productoDao.getProductoById(pId)
                    prodLocal?.categoria ?: "General"
                } else catFirestore

                ProductoTicketDetalle(
                    nombre = nombre,
                    cantidad = (pDoc.get("cantidad") as? Number)?.toInt() ?: 0,
                    precio = (pDoc.get("precio") as? Number)?.toDouble() ?: 0.0,
                    categoria = catFinal
                )
            }

            TicketVentaCompleto(
                numeroTicket = ticketId,
                cliente = clienteNombre,
                total = total,
                fecha = fecha,
                sincronizado = true,
                fotoCliente = fotoUrl,
                productos = productos,
                vendedorNombre = vendedorNombre,
                fueraDeRango = doc.getBoolean("fueraDeRango") ?: false,
                fotoEvidenciaUrl = doc.getString("fotoEvidenciaVisita"),
                estado = doc.getString("estado") ?: "pagada",
                motivoCancelacion = doc.getString("motivoCancelacion"),
                motivoVisita = doc.getString("motivoVisita"),
                origenDatos = "NUBE", // 🔥 Marcado como nube
                distanciaAlClienteMetros = (doc.get("distanciaAlClienteMetros") as? Number)?.toFloat() ?: -1f,
                precisionGpsMetros = (doc.get("precisionGpsMetros") as? Number)?.toFloat() ?: -1f,
                tiempoPermanenciaSeg = (doc.get("tiempoPermanenciaSeg") as? Number)?.toLong() ?: 0L,
                horaLlegadaLocal = (doc.get("horaLlegadaLocal") as? Number)?.toLong() ?: 0L,
                origenValidacion = doc.getString("origenValidacion") ?: "NO_VERIFICADO",
                alertaMockGps = doc.getBoolean("alertaMockGps") ?: false
            )
        } catch (e: Exception) {
            Log.e("VentaRepo", "Error crítico buscando ticket en Firestore", e)
            null
        }
    }

    /**
     * Sincroniza ventas de una RUTA/ALMACÉN (últimos 90 días en primera carga o traslape de 3 días si la base ya está cubierta).
     * Atribución por rutaId (nuevo) y almacenId (actual/legacy), con caché compartido por clave compuesta "rutaId|almacenId".
     */
    suspend fun sincronizarRuta90Dias(
        rutaId: String,
        almacenId: String,
        forzar: Boolean = false,
        base90DiasCubierta: Boolean = false,
        ultimaSyncMs: Long = 0L
    ) = withContext(Dispatchers.IO) {
        val rutaLimpia = rutaId.trim()
        val almacenLimpio = almacenId.trim()
        if (rutaLimpia.isEmpty() && almacenLimpio.isEmpty()) return@withContext

        val ahoraMs = System.currentTimeMillis()
        val cacheKey = claveRutaAlmacen(rutaLimpia, almacenLimpio)

        // Verificamos si ya sincronizamos esta combinación ruta|almacén recientemente
        if (!forzar && rutaSincronizadaRecientemente(rutaLimpia, almacenLimpio, ahoraMs)) {
            Log.d("VentaRepo", "⚡ Omitiendo sincronización de $cacheKey (Recientemente actualizada)")
            return@withContext
        }

        val firestore = FirebaseFirestore.getInstance()
        val noventaDiasAtras = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, -90)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.time

        val usarIncremental = !forzar &&
            base90DiasCubierta &&
            ultimaSyncMs > 0L &&
            ventaDao.obtenerVentasPorUnidadPeriodo(
                almacenId = almacenLimpio,
                rutaId = rutaLimpia,
                rutaIdReal = rutaLimpia,
                inicio = noventaDiasAtras.time,
                fin = ahoraMs + 86_400_000L
            ).isNotEmpty()

        val fechaInicio = if (usarIncremental) {
            Date(maxOf(noventaDiasAtras.time, ultimaSyncMs - OVERLAP_INCREMENTAL_MS))
        } else {
            noventaDiasAtras
        }

        try {
            Log.d(
                "VentaRepo",
                "📡 Sincronizando $cacheKey (${if (usarIncremental) "INC 3d desde $fechaInicio" else "FULL 90d"})"
            )

            // 🛡️ Consulta Maestra: Buscamos ventas que pertenezcan a la ruta
            // y al almacén que la ruta usa (soporte para historial actual y legacy)
            val queryRuta = if (rutaLimpia.isNotEmpty()) {
                firestore.collection("ventas")
                    .whereEqualTo("rutaId", rutaLimpia)
                    .whereGreaterThanOrEqualTo("fecha", com.google.firebase.Timestamp(fechaInicio))
                    .get().await()
            } else null

            val queryAlmacen = if (almacenLimpio.isNotEmpty()) {
                firestore.collection("ventas")
                    .whereEqualTo("almacenId", almacenLimpio)
                    .whereGreaterThanOrEqualTo("fecha", com.google.firebase.Timestamp(fechaInicio))
                    .get().await()
            } else null

            val docsVentas = LinkedHashMap<String, com.google.firebase.firestore.DocumentSnapshot>()
            queryRuta?.documents?.forEach { docsVentas[it.id] = it }
            queryAlmacen?.documents?.forEach { docsVentas[it.id] = it }

            Log.i("VentaRepo", "✅ Se encontraron ${docsVentas.size} ventas únicas para $cacheKey")

            docsVentas.values.forEach { doc ->
                procesarDocumentoVenta(doc, firestore, doc.getString("vendedorId") ?: "")
            }

            // Marcamos como sincronizada solo si las lecturas vinieron del servidor (no caché offline)
            val desdeServidor = (queryRuta == null || !queryRuta.metadata.isFromCache) &&
                (queryAlmacen == null || !queryAlmacen.metadata.isFromCache)
            if (desdeServidor) {
                rutasRecientes[cacheKey] = System.currentTimeMillis()
            }
        } catch (e: Exception) {
            Log.e("VentaRepo", "❌ Error sincronizando ruta $cacheKey: ${e.message}")
        }
    }

    suspend fun descargarVentasDia(
        vendedorId: String,
        almacenId: String = "",
        forzar: Boolean = false
    ): List<VentaEntity> =
        withContext(Dispatchers.IO) {
            val firestore = FirebaseFirestore.getInstance()
            
            val calendar = Calendar.getInstance()
            calendar.add(Calendar.DAY_OF_MONTH, -1)
            calendar.set(Calendar.HOUR_OF_DAY, 0); calendar.set(Calendar.MINUTE, 0); calendar.set(Calendar.SECOND, 0); calendar.set(Calendar.MILLISECOND, 0)
            val inicio = calendar.time

            val calendarFin = Calendar.getInstance()
            calendarFin.add(Calendar.DAY_OF_MONTH, 1)
            calendarFin.set(Calendar.HOUR_OF_DAY, 23); calendarFin.set(Calendar.MINUTE, 59); calendarFin.set(Calendar.SECOND, 59); calendarFin.set(Calendar.MILLISECOND, 999)
            val fin = calendarFin.time

            val claveDia = "${vendedorId.trim()}|${almacenId.trim()}"
            val mutex = descargasDiaMutexes[claveDia] ?: run {
                val nuevo = kotlinx.coroutines.sync.Mutex()
                descargasDiaMutexes.putIfAbsent(claveDia, nuevo) ?: nuevo
            }

            mutex.withLock {
                val ahora = System.currentTimeMillis()
                val ultimaSync = ultimasDescargasDia[claveDia] ?: 0L
                if (!forzar && ultimaSync > 0L && (ahora - ultimaSync) < COOLDOWN_VENTAS_DIA_MS) {
                    val restantesSeg = ((COOLDOWN_VENTAS_DIA_MS - (ahora - ultimaSync)) / 1000L).coerceAtLeast(1L)
                    Log.d("VentaRepo", "⚡ descargarVentasDia omitido por cooldown (${restantesSeg}s restantes) para '$claveDia'")
                    return@withLock
                }

                Log.d("VentaRepo", "📡 VentaRepo: Sincronizando por Unidad. Almacén: $almacenId, Vendedor: $vendedorId")

                try {
                    val docsVentas = mutableMapOf<String, com.google.firebase.firestore.DocumentSnapshot>()
                    var recibioDesdeServidor = false

                    // 1. Prioridad: Sincronizar por Almacén (Unidad de Negocio/Ruta)
                    if (almacenId.isNotEmpty()) {
                        val snapAlmacen = firestore.collection("ventas")
                            .whereGreaterThanOrEqualTo("fecha", inicio)
                            .whereLessThanOrEqualTo("fecha", fin)
                            .whereEqualTo("almacenId", almacenId)
                            .get().await()
                        
                        if (!snapAlmacen.metadata.isFromCache) recibioDesdeServidor = true
                        Log.i("VentaRepo", "📡 VentaRepo: Se encontraron ${snapAlmacen.size()} ventas para el almacén $almacenId")
                        snapAlmacen.documents.forEach { doc ->
                            docsVentas[doc.id] = doc
                        }
                    }

                    // 2. Respaldo: Sincronizar por Vendedor SOLO si el almacén no devolvió nada o está vacío
                    if (vendedorId.isNotEmpty() && docsVentas.isEmpty()) {
                        val userRef = firestore.collection("users").document(vendedorId)
                        val snapVendedor = firestore.collection("ventas")
                            .whereGreaterThanOrEqualTo("fecha", inicio)
                            .whereLessThanOrEqualTo("fecha", fin)
                            .whereIn("vendedorId", listOf(vendedorId, userRef))
                            .get().await()

                        if (!snapVendedor.metadata.isFromCache) recibioDesdeServidor = true
                        Log.i("VentaRepo", "📡 VentaRepo: Se encontraron ${snapVendedor.size()} ventas adicionales para el vendedor $vendedorId")
                        snapVendedor.documents.forEach { doc ->
                            docsVentas[doc.id] = doc
                        }
                    }
                    
                    if (vendedorId.isEmpty() && almacenId.isEmpty()) {
                        val snapshot = firestore.collection("ventas")
                            .whereGreaterThanOrEqualTo("fecha", inicio)
                            .whereLessThanOrEqualTo("fecha", fin)
                            .get().await()
                        
                        if (!snapshot.metadata.isFromCache) recibioDesdeServidor = true
                        Log.i("VentaRepo", "📡 VentaRepo: Se encontraron ${snapshot.size()} ventas para sincronización global")
                        snapshot.documents.forEach { doc ->
                            docsVentas[doc.id] = doc
                        }
                    }

                    // Procesamos cada documento único una sola vez
                    docsVentas.values.forEach { doc ->
                        procesarDocumentoVenta(doc, firestore, vendedorId)
                    }

                    if (recibioDesdeServidor) {
                        ultimasDescargasDia[claveDia] = System.currentTimeMillis()
                    }
                } catch (e: Exception) {
                    Log.e("VentaRepo", "❌ Error Firebase descargarVentasDia: ${e.message}")
                }
            }

            return@withContext if (almacenId.isNotEmpty()) {
                ventaDao.obtenerVentasPorAlmacenPeriodo(almacenId, inicio.time, fin.time)
            } else if (vendedorId.isNotEmpty()) {
                ventaDao.obtenerVentasPorPeriodo(vendedorId, inicio.time, fin.time)
            } else {
                ventaDao.obtenerTodasVentasPorPeriodo(inicio.time, fin.time)
            }
        }

    private suspend fun fallbackSincronizacion(vendedorId: String, inicio: Date, fin: Date, firestore: FirebaseFirestore) {
        try {
            Log.w("VentaRepo", "⚠️ Fallback: Buscando solo por fecha y filtrando en local...")
            val snapshot = firestore.collection("ventas")
                .whereGreaterThanOrEqualTo("fecha", inicio)
                .whereLessThanOrEqualTo("fecha", fin)
                .get().await()
            
            snapshot.documents.forEach { doc ->
                val vIdDoc = vIdFromRaw(doc.get("vendedorId") ?: doc.get("vendedorRef"))
                if (vIdDoc == vendedorId) {
                    procesarDocumentoVenta(doc, firestore, vendedorId)
                }
            }
        } catch (e: Exception) {
            Log.e("VentaRepo", "❌ Error en Fallback Sync: ${e.message}")
        }
    }

    suspend fun sincronizarVentasPeriodo(vendedorId: String, inicioManual: Long? = null, finManual: Long? = null) =
        withContext(Dispatchers.IO) {
            val firestore = FirebaseFirestore.getInstance()
            try {
                val noventaDiasAtras = System.currentTimeMillis() - (90L * 24 * 60 * 60 * 1000)
                val fechaInicioBusqueda = inicioManual ?: noventaDiasAtras
                val inicioDate = Date(fechaInicioBusqueda)

                val userRef = firestore.collection("users").document(vendedorId)
                
                val task = firestore.collection("ventas")
                    .whereIn("vendedorId", listOf(vendedorId, userRef))
                    .whereGreaterThanOrEqualTo("fecha", com.google.firebase.Timestamp(inicioDate))
                    .get()

                val snapshot = task.await()
                Log.d("VentaRepo", "Sincronizando ${snapshot.size()} ventas históricas para $vendedorId")

                snapshot.documents.forEach { doc ->
                    procesarDocumentoVenta(doc, firestore, vendedorId)
                }
            } catch (e: Exception) {
                Log.e("VentaRepo", "Error en sincronización periodo: ${e.message}")
                if (inicioManual != null) {
                    fallbackSincronizacion(vendedorId, Date(inicioManual), Date(), firestore)
                }
            }
        }

    suspend fun procesarDocumentoVenta(
        doc: com.google.firebase.firestore.DocumentSnapshot, 
        firestore: FirebaseFirestore,
        vendedorIdAsignado: String // 🔥 UID forzado para asegurar Room
    ) {
        try {
            val localId = doc.getString("localId") ?: doc.id
            val estadoFirestore = doc.getString("estado") ?: "pagada"
            val fotoNube = doc.getString("fotoEvidenciaVisita")?.takeIf { it.isNotBlank() }

            // 🛡️ OPTIMIZACIÓN DE CARGA: Si la venta ya existe en local
            val ventaExistente = ventaDao.obtenerVentaPorId(localId) ?: ventaDao.obtenerVentaPorId(doc.id)
            if (ventaExistente != null) {
                val tieneDetalles = ventaDao.obtenerDetallesPorVenta(ventaExistente.id).isNotEmpty()
                if (tieneDetalles || ventaExistente.total == 0.0) {
                    val fotoCambio = fotoNube != null && ventaExistente.fotoEvidenciaVisita != fotoNube
                    // Si el estado, firestoreId, foto de evidencia o sincronización necesitan actualizarse, lo hacemos en local sin tocar subcolecciones
                    if (!ventaExistente.sincronizado || ventaExistente.firestoreId.isNullOrEmpty() || ventaExistente.estado != estadoFirestore || fotoCambio) {
                        ventaDao.actualizarVenta(ventaExistente.copy(
                            sincronizado = true,
                            firestoreId = doc.id,
                            estado = estadoFirestore,
                            fotoEvidenciaVisita = fotoNube ?: ventaExistente.fotoEvidenciaVisita,
                            fotoSincronizada = if (fotoNube != null) true else ventaExistente.fotoSincronizada,
                            motivoCancelacion = doc.getString("motivoCancelacion") ?: ventaExistente.motivoCancelacion,
                            canceladoPorNombre = doc.getString("canceladoPorNombre") ?: ventaExistente.canceladoPorNombre,
                            fechaCancelacion = doc.getTimestamp("fechaCancelacion")?.toDate()?.time ?: ventaExistente.fechaCancelacion
                        ))
                    }
                    return
                }
            }

            val fRaw = doc.get("fecha")
            val fechaFinal = when(fRaw) {
                is com.google.firebase.Timestamp -> fRaw.toDate().time
                is Number -> fRaw.toLong()
                else -> System.currentTimeMillis()
            }

            val cId = when (val cRaw = doc.get("clienteId") ?: doc.get("clienteRef")) {
                is com.google.firebase.firestore.DocumentReference -> cRaw.id
                else -> cRaw?.toString() ?: ""
            }

            // 🔥 ATRIBUCIÓN CORRECTA: Intentamos leer primero el vendedor real del documento.
            // Solo si no existe (raro), usamos el ID que el sistema nos pasó como sugerencia.
            // Soporte para: vendedorId (String), vendedorRef (Reference), vendedor (String)
            val vIdDoc = vIdFromRaw(doc.get("vendedorId") ?: doc.get("vendedorRef") ?: doc.get("vendedor"))
            val vId = if (vIdDoc.isNotEmpty()) vIdDoc else vendedorIdAsignado

            if (vId.isEmpty()) {
                Log.w("VentaRepo", "⚠️ Venta ${doc.id} sin vendedorId. Se omitirá para evitar atribución errónea.")
                return
            }

            val almacenIdVenta = doc.getString("almacenId") ?: doc.getString("almacenVendedorId") ?: ""
            val rutaIdVenta = doc.getString("rutaId") ?: ""
            val rutaNombreVenta = doc.getString("rutaNombre") ?: ""

            val venta = VentaEntity(
                id = localId,
                clienteId = cId,
                clienteNombre = doc.getString("clienteNombre") ?: "Cliente",
                clienteImagenUrl = doc.getString("clienteImagenUrl"),
                total = (doc.get("total") as? Number)?.toDouble() ?: 0.0,
                metodoPago = doc.getString("metodoPago") ?: "Efectivo",
                vendedorId = vId,
                vendedorNombre = doc.getString("vendedorNombre"),
                almacenId = almacenIdVenta,
                rutaId = rutaIdVenta,
                rutaNombre = rutaNombreVenta,
                fecha = fechaFinal,
                horaDispositivo = doc.getLong("horaDispositivo") ?: fechaFinal,
                horaVerificada = doc.getLong("horaVerificada") ?: fechaFinal,
                alertaTiempo = doc.getBoolean("alertaTiempo") ?: false,
                latitudVenta = doc.getDouble("latitudVenta") ?: 0.0,
                longitudVenta = doc.getDouble("longitudVenta") ?: 0.0,
                fueraDeRango = doc.getBoolean("fueraDeRango") ?: false,
                fotoEvidenciaVisita = fotoNube ?: ventaExistente?.fotoEvidenciaVisita,
                fotoSincronizada = fotoNube != null || (ventaExistente?.fotoSincronizada == true),
                distanciaAlClienteMetros = (doc.get("distanciaAlClienteMetros") as? Number)?.toFloat() ?: -1f,
                precisionGpsMetros = (doc.get("precisionGpsMetros") as? Number)?.toFloat() ?: -1f,
                tiempoPermanenciaSeg = (doc.get("tiempoPermanenciaSeg") as? Number)?.toLong() ?: 0L,
                horaLlegadaLocal = (doc.get("horaLlegadaLocal") as? Number)?.toLong() ?: 0L,
                origenValidacion = doc.getString("origenValidacion") ?: "NO_VERIFICADO",
                alertaMockGps = doc.getBoolean("alertaMockGps") ?: false,
                visitaId = doc.getString("visitaId"),
                sincronizado = true,
                firestoreId = doc.id,
                estado = estadoFirestore,
                motivoCancelacion = doc.getString("motivoCancelacion"),
                canceladoPorNombre = doc.getString("canceladoPorNombre"),
                fechaCancelacion = doc.getTimestamp("fechaCancelacion")?.toDate()?.time,
                motivoVisita = doc.getString("motivoVisita")
            )

            // Descargar detalles
            var prodsSnap = firestore.collection("ventas").document(doc.id).collection("productos").get().await()
            if (prodsSnap.isEmpty) {
                prodsSnap = firestore.collection("ventas").document(doc.id).collection("detalles").get().await()
            }
            
            val detalles = prodsSnap.documents.map { pDoc ->
                val pId = pDoc.id
                val baseId = pId.split("_")[0]
                val prodLocal = productoDao.getProductoById(baseId) ?: productoDao.getProductoById(pId)
                
                VentaDetalleEntity(
                    ventaId = localId,
                    productoId = baseId,
                    stockId = if (almacenIdVenta.isNotEmpty()) "${baseId}_$almacenIdVenta" else pId,
                    nombre = pDoc.getString("nombre") ?: prodLocal?.nombre ?: "Producto",
                    precio = (pDoc.get("precio") as? Number)?.toDouble() ?: prodLocal?.precio ?: 0.0,
                    cantidad = (pDoc.getLong("cantidad") ?: 0L).toInt(),
                    marca = pDoc.getString("marca") ?: prodLocal?.marca ?: "Delisa",
                    categoria = pDoc.getString("categoria") ?: prodLocal?.categoria ?: "General"
                )
            }
            ventaDao.refrescarVentaCompleta(venta, detalles)
        } catch (e: Exception) {
            Log.e("VentaRepo", "Error procesando venta ${doc.id}", e)
        }
    }

    private fun vIdFromRaw(raw: Any?): String {
        return if (raw is com.google.firebase.firestore.DocumentReference) raw.id else raw?.toString() ?: ""
    }

    suspend fun guardarVentaLocal(
        clienteId: String,
        clienteNombre: String,
        clienteImagenUrl: String?,
        productos: List<Plantilla_Producto>,
        total: Double, // Se ignora para el cálculo, se recalcula por seguridad
        metodoPago: String,
        vendedorId: String,
        vendedorNombre: String? = null,
        almacenId: String? = null,
        rutaId: String? = null,
        rutaNombre: String? = null,
        latitud: Double = 0.0,
        longitud: Double = 0.0,
        fueraDeRango: Boolean = false,
        fotoEvidencia: String? = null,
        motivoVisita: String? = null,
        distanciaAlClienteMetros: Float = -1f,
        precisionGpsMetros: Float = -1f,
        tiempoPermanenciaSeg: Long = 0L,
        horaLlegadaLocal: Long = 0L,
        origenValidacion: String = "NO_VERIFICADO",
        alertaMockGps: Boolean = false,
        visitaId: String? = null
    ): String = withContext(Dispatchers.IO) {
        val idLocal = UUID.randomUUID().toString()
        val horaDispositivo = System.currentTimeMillis()
        val horaRealVerificada = com.gruposanangel.delivery.utilidades.TimeManager.getHoraReal()
        val alertaTiempo = Math.abs(horaRealVerificada - horaDispositivo) > 300_000

        val detalles = productos.map { p ->
            val productoDB = productoDao.getProductoById(p.id)
            val precioReal = productoDB?.precio ?: 0.0
            val idLimpio = p.id.split("_")[0] 
            
            VentaDetalleEntity(
                ventaId = idLocal,
                productoId = idLimpio,
                stockId = p.id,
                nombre = productoDB?.nombre ?: p.nombre,
                precio = precioReal,
                cantidad = p.cantidad,
                marca = productoDB?.marca ?: p.marca,
                categoria = productoDB?.categoria ?: p.categoria
            )
        }

        val totalReal = detalles.sumOf { it.precio * it.cantidad }

        val venta = VentaEntity(
            id = idLocal,
            clienteId = clienteId,
            clienteNombre = clienteNombre,
            clienteImagenUrl = clienteImagenUrl,
            total = totalReal,
            metodoPago = metodoPago,
            vendedorId = vendedorId,
            vendedorNombre = vendedorNombre,
            almacenId = almacenId,
            rutaId = rutaId,
            rutaNombre = rutaNombre,
            fecha = horaRealVerificada, 
            horaDispositivo = horaDispositivo,
            horaVerificada = horaRealVerificada,
            alertaTiempo = alertaTiempo,
            latitudVenta = latitud,
            longitudVenta = longitud,
            fueraDeRango = fueraDeRango,
            fotoEvidenciaVisita = fotoEvidencia,
            distanciaAlClienteMetros = distanciaAlClienteMetros,
            precisionGpsMetros = precisionGpsMetros,
            tiempoPermanenciaSeg = tiempoPermanenciaSeg,
            horaLlegadaLocal = horaLlegadaLocal,
            origenValidacion = origenValidacion,
            alertaMockGps = alertaMockGps,
            visitaId = visitaId,
            sincronizado = false,
            motivoVisita = motivoVisita
        )

        ventaDao.insertarVentaYActualizarStock(venta, detalles)
        idLocal
    }

    suspend fun marcarVentaConFirestoreId(ventaLocalId: String, firestoreId: String) = withContext(Dispatchers.IO) {
        val venta = ventaDao.obtenerVentaPorId(ventaLocalId)
        if (venta != null) {
            val ventaActualizada = venta.copy(firestoreId = firestoreId, sincronizado = true)
            ventaDao.actualizarVenta(ventaActualizada)
        }
    }

    suspend fun obtenerVentasPendientes(): List<VentaEntity> = withContext(Dispatchers.IO) {
        ventaDao.obtenerVentasPendientes()
    }

    suspend fun obtenerDetallesDeVenta(ventaId: String): List<VentaDetalleEntity> = withContext(Dispatchers.IO) {
        ventaDao.obtenerDetallesPorVenta(ventaId)
    }

    suspend fun obtenerVentaPorId(ventaId: String): VentaEntity? {
        return ventaDao.obtenerVentaPorId(ventaId)
    }

    suspend fun insertarVentas(ventas: List<VentaEntity>) = withContext(Dispatchers.IO) {
        ventaDao.insertAllVentas(ventas)
    }

    suspend fun insertarDetalles(detalles: List<VentaDetalleEntity>) = withContext(Dispatchers.IO) {
        detalles.forEach { ventaDao.insertarDetalle(it) }
    }

    suspend fun sincronizarVentasPeriodoAlmacen(almacenId: String, inicio: Long, fin: Long) = withContext(Dispatchers.IO) {
        val firestore = FirebaseFirestore.getInstance()
        try {
            val snapshot = firestore.collection("ventas")
                .whereEqualTo("almacenId", almacenId)
                .whereGreaterThanOrEqualTo("fecha", com.google.firebase.Timestamp(java.util.Date(inicio)))
                .whereLessThanOrEqualTo("fecha", com.google.firebase.Timestamp(java.util.Date(fin)))
                .get().await()

            snapshot.documents.forEach { doc ->
                procesarDocumentoVenta(doc, firestore, "")
            }
        } catch (e: Exception) {
            Log.e("VentaRepo", "Error sincronizando periodo almacen: ${e.message}")
        }
    }

    suspend fun obtenerUltimaVentaConProductosPorCliente(clienteId: String): VentaEntity? = withContext(Dispatchers.IO) {
        ventaDao.obtenerUltimaVentaConProductosPorCliente(clienteId)
    }

    suspend fun obtenerTodoHistorialCliente(clienteId: String): List<VentaEntity> = withContext(Dispatchers.IO) {
        ventaDao.obtenerTodoHistorialCliente(clienteId)
    }

    /**
     * Descarga y guarda en Room el historial de un cliente específico de los últimos 90 días.
     */
    suspend fun descargarHistorialCliente90Dias(clienteId: String, rutaIdPadre: String? = null) = withContext(Dispatchers.IO) {
        // 🛡️ BLINDAJE LOCAL-FIRST:
        // Si el cliente ya tiene historial registrado en Room, NO consultar Firestore
        val tieneVentasLocales = ventaDao.obtenerTodoHistorialCliente(clienteId).isNotEmpty()
        if (tieneVentasLocales) {
            Log.d("VentaRepo", "⚡ Omitiendo descarga cloud para cliente $clienteId: ya cubierto localmente en Room")
            return@withContext
        }

        // Si se indicó ruta padre y la ruta fue sincronizada recientemente, tampoco consultar
        if (!rutaIdPadre.isNullOrEmpty() && rutaPadreSincronizadaRecientemente(rutaIdPadre)) {
            Log.d("VentaRepo", "⚡ Omitiendo historial de cliente $clienteId (Ya cubierto por ruta $rutaIdPadre)")
            return@withContext
        }

        val firestore = FirebaseFirestore.getInstance()
        val noventaDiasAtras = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, -90)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
        }.time

        try {
            Log.d("VentaRepo", "☁️ Descargando historial cloud de 90 días para cliente: $clienteId")
            val snap = firestore.collection("ventas")
                .whereEqualTo("clienteId", clienteId)
                .whereGreaterThanOrEqualTo("fecha", com.google.firebase.Timestamp(noventaDiasAtras))
                .limit(20)
                .get().await()

            Log.i("VentaRepo", "✅ Se encontraron ${snap.size()} ventas históricas para el cliente")
            snap.documents.forEach { doc ->
                procesarDocumentoVenta(doc, firestore, doc.getString("vendedorId") ?: "")
            }
        } catch (e: Exception) {
            Log.e("VentaRepo", "❌ Error descargando historial cliente: ${e.message}")
        }
    }

    /**
     * Sube una foto de evidencia para una venta que ya fue registrada financieramente.
     */
    suspend fun actualizarFotoEvidencia(ventaLocalId: String, firestoreId: String, pathLocal: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val docId = firestoreId.ifBlank { ventaLocalId }
            if (pathLocal.startsWith("http", ignoreCase = true)) {
                ventaDao.marcarFotoSincronizada(ventaLocalId)
                return@withContext true
            }

            val file = java.io.File(pathLocal)
            if (!file.exists()) {
                // Si el archivo local ya no existe, verificamos si ya fue subida a Firestore
                val remoteSnap = FirebaseFirestore.getInstance().collection("ventas").document(docId).get().await()
                val remoteUrl = remoteSnap.getString("fotoEvidenciaVisita")?.takeIf { it.isNotBlank() }
                if (remoteUrl != null) {
                    ventaDao.obtenerVentaPorId(ventaLocalId)?.let { local ->
                        ventaDao.actualizarVenta(local.copy(fotoEvidenciaVisita = remoteUrl, fotoSincronizada = true))
                    }
                } else {
                    ventaDao.marcarFotoSincronizada(ventaLocalId)
                }
                return@withContext true
            }

            val storageRef = com.google.firebase.storage.FirebaseStorage.getInstance().reference
                .child("evidencias_visita/${ventaLocalId}.jpg")

            val fileUri = android.net.Uri.fromFile(file)
            storageRef.putFile(fileUri).await()
            val urlDescarga = storageRef.downloadUrl.await().toString()

            FirebaseFirestore.getInstance().collection("ventas").document(docId)
                .update("fotoEvidenciaVisita", urlDescarga).await()

            // Guardamos la URL pública también en Room para que se muestre sin depender del archivo temporal
            val ventaLocal = ventaDao.obtenerVentaPorId(ventaLocalId)
            if (ventaLocal != null) {
                ventaDao.actualizarVenta(
                    ventaLocal.copy(
                        fotoEvidenciaVisita = urlDescarga,
                        fotoSincronizada = true
                    )
                )
            } else {
                ventaDao.marcarFotoSincronizada(ventaLocalId)
            }

            // Limpieza inmediata del archivo local temporal tras confirmar sincronización en nube y Room
            try {
                if (file.exists() && file.parentFile?.name == "evidencias") {
                    file.delete()
                }
            } catch (e: Exception) {
                Log.w("VentaRepo", "No se pudo borrar archivo local ya sincronizado: ${e.message}")
            }

            true
        } catch (e: Exception) {
            Log.e("VentaRepo", "Error en actualizacion tardia de foto: ${e.message}")
            false
        }
    }

    /**
     * Limpia fotografías locales en filesDir/evidencias que tengan más de [maxEdadDias] días
     * y que ya no pertenezcan a ninguna venta pendiente de sincronización.
     */
    suspend fun limpiarEvidenciasLocalesAntiguas(context: android.content.Context, maxEdadDias: Int = 7) = withContext(Dispatchers.IO) {
        try {
            val dir = java.io.File(context.filesDir, "evidencias")
            if (!dir.exists() || !dir.isDirectory) return@withContext

            val pendientesVenta = ventaDao.obtenerVentasPendientes()
            val pendientesFoto = ventaDao.obtenerVentasConFotoPendiente()
            val rutasProtegidas = (pendientesVenta + pendientesFoto)
                .mapNotNull { it.fotoEvidenciaVisita }
                .filter { !it.startsWith("http", ignoreCase = true) }
                .toSet()

            val limiteMs = System.currentTimeMillis() - (maxEdadDias * 24L * 60L * 60L * 1000L)
            dir.listFiles()?.forEach { archivo ->
                if (archivo.isFile &&
                    archivo.absolutePath !in rutasProtegidas &&
                    archivo.lastModified() < limiteMs
                ) {
                    archivo.delete()
                }
            }
        } catch (e: Exception) {
            Log.w("VentaRepo", "Error limpiando evidencias locales antiguas: ${e.message}")
        }
    }

    suspend fun sincronizarConServidor(
        ventaLocalId: String,
        clienteId: String,
        clienteNombre: String,
        productos: List<Plantilla_Producto>,
        metodoPago: String,
        vendedorId: String,
        vendedorNombre: String,
        almacenVendedorId: String,
        rutaId: String? = null,
        rutaNombre: String? = null,
        fotoEvidenciaUrl: String? = null, // 🔥 Ahora recibe directamente la URL (o nulo)
        fueraDeRango: Boolean = false,
        latitudVenta: Double = 0.0,
        longitudVenta: Double = 0.0,
        fecha: Long = System.currentTimeMillis(), 
        motivoVisita: String? = null,
        distanciaAlClienteMetros: Float = -1f,
        precisionGpsMetros: Float = -1f,
        tiempoPermanenciaSeg: Long = 0L,
        horaLlegadaLocal: Long = 0L,
        origenValidacion: String = "NO_VERIFICADO",
        alertaMockGps: Boolean = false,
        visitaId: String? = null
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val url = "https://registrarventa-ffx6p2iwrq-uc.a.run.app"
        val client = OkHttpClient()

        try {
            val json = JSONObject().apply {
                put("ventaLocalId", ventaLocalId)
                put("clienteId", clienteId)
                put("clienteNombre", clienteNombre)
                put("vendedorNombre", vendedorNombre)
                put("fotoEvidenciaVisita", fotoEvidenciaUrl ?: "") // 🔥 Usamos la URL recibida
                put("fueraDeRango", fueraDeRango)
                put("latitudVenta", latitudVenta)
                put("longitudVenta", longitudVenta)
                put("fecha", fecha) // 🔥 Enviamos la fecha original al servidor
                put("motivoVisita", motivoVisita)
                put("rutaId", rutaId)
                put("rutaNombre", rutaNombre)
                put("distanciaAlClienteMetros", distanciaAlClienteMetros)
                put("precisionGpsMetros", precisionGpsMetros)
                put("tiempoPermanenciaSeg", tiempoPermanenciaSeg)
                put("horaLlegadaLocal", horaLlegadaLocal)
                put("origenValidacion", origenValidacion)
                put("alertaMockGps", alertaMockGps)
                put("visitaId", visitaId)
                put("productos", JSONArray().apply {
                    productos.forEach { p ->
                        put(
                            JSONObject().apply {
                                put("id", p.id)
                                put("nombre", p.nombre)
                                put("precio", p.precio)
                                put("cantidad", p.cantidad)
                                put("imagenUrl", p.imagenUrl)
                                put("marca", p.marca)
                                put("categoria", p.categoria)
                            }
                        )
                    }
                })
                put("metodoPago", metodoPago)
                put("vendedorId", vendedorId)
                put("almacenVendedorId", almacenVendedorId)
            }
            val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val request = Request.Builder().url(url).post(body).build()
            val response = client.newCall(request).execute()
            val respBody = response.body?.string() ?: ""
            Pair(response.isSuccessful, respBody)
        } catch (e: Exception) {
            Log.e("VentaRepo", "Error sincronizando con servidor", e)
            Pair(false, e.message ?: "Error desconocido")
        }
    }

    suspend fun anularVenta(
        ventaId: String,
        motivo: String,
        adminNombre: String,
        adminUid: String
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val url = "https://anularventa-ffx6p2iwrq-uc.a.run.app" // URL tras desplegar
        val client = OkHttpClient()

        try {
            val json = JSONObject().apply {
                put("ventaId", ventaId)
                put("motivo", motivo)
                put("adminNombre", adminNombre)
                put("adminUid", adminUid)
            }
            val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val request = Request.Builder().url(url).post(body).build()
            val response = client.newCall(request).execute()
            val respBody = response.body?.string() ?: ""
            
            if (response.isSuccessful) {
                // Actualizar localmente si existe
                val ventaLocal = ventaDao.obtenerVentaPorId(ventaId)
                if (ventaLocal != null) {
                    // 1. Marcar como cancelada
                    ventaDao.actualizarVenta(ventaLocal.copy(
                        estado = "CANCELADA",
                        motivoCancelacion = motivo,
                        canceladoPorNombre = adminNombre,
                        fechaCancelacion = System.currentTimeMillis()
                    ))

                    // 2. Reponer stock en la tabla local de productos
                    val detalles = ventaDao.obtenerDetallesPorVenta(ventaId)
                    val almacenId = ventaLocal.almacenId
                    
                    detalles.forEach { d ->
                        // Intentamos usar el stockId guardado, 
                        // si no, lo reconstruimos usando el almacenId de la venta
                        val idParaStock = d.stockId ?: if (!almacenId.isNullOrEmpty()) "${d.productoId}_$almacenId" else d.productoId
                        ventaDao.reponerStockLocal(idParaStock, d.cantidad)
                    }
                }
            }
            
            Pair(response.isSuccessful, respBody)
        } catch (e: Exception) {
            Log.e("VentaRepo", "Error anulando venta", e)
            Pair(false, e.message ?: "Error desconocido")
        }
    }
}
