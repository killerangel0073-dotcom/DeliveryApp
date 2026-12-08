package com.gruposanangel.delivery.SegundoPlano

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.firebase.auth.FirebaseAuth
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.VentaRepository
import com.gruposanangel.delivery.data.AppDatabase
import com.gruposanangel.delivery.data.RepositoryInventario
import com.gruposanangel.delivery.data.FirebaseDataSource
import com.gruposanangel.delivery.model.Plantilla_Producto
import org.json.JSONObject

class SincronizarVentasWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val db = AppDatabase.getDatabase(applicationContext)
        val ventaRepo = VentaRepository(db.VentaDao(), db.productoDao())
        val firebaseDataSource = FirebaseDataSource()
        val inventarioRepo = RepositoryInventario(firebaseDataSource, db.productoDao(), db.VentaDao(), db.movimientoInventarioDao())
        val repoUsuario = RepositoryUsuario(firebaseDataSource, db.usuarioDao())

        return try {
            // 🔥 1. Obtener UID de forma segura (Prioridad Room para modo Offline)
            val usuarioActual = repoUsuario.obtenerUsuarioActual()
            val uidVendedor = usuarioActual?.uid ?: FirebaseAuth.getInstance().currentUser?.uid

            if (uidVendedor.isNullOrEmpty()) {
                Log.w("SyncWorker", "No se encontró UID del vendedor")
                return Result.failure()
            }

            // 🔥 1.1. Sincronizar Ajustes de Inventario (NUEVO)
            val ajustesPendientes = db.movimientoInventarioDao().obtenerMovimientosPendientes()
            for (ajuste in ajustesPendientes) {
                if (isStopped) return Result.retry()
                try {
                    // Reutilizamos la lógica del repo para subir a Firestore
                    inventarioRepo.sincronizarMovimiento(ajuste)
                } catch (e: Exception) {
                    Log.e("SyncWorker", "Error sincronizando ajuste ${ajuste.id}")
                }
            }

            // 🔥 2. Consulta Eficiente de Pendientes
            val pendientes = db.VentaDao().obtenerVentasPendientes()
            
            // 🔥 2.1. Buscar todas las ventas sincronizadas con foto pendiente (sin límite de 24h)
            val ventasSinFoto = db.VentaDao().obtenerVentasConFotoPendiente()

            // Aseguramos también drenar ubicaciones y visitas pendientes solo si realmente existen en Room
            val hayUbicacionesPendientes = db.locationDao().obtenerConteoPendientes() > 0
            val hayVisitasPendientes = db.visitaDao().obtenerPendientesSync().isNotEmpty()
            if (hayUbicacionesPendientes || hayVisitasPendientes) {
                LocationSyncWorker.enqueue(applicationContext)
            }

            if (pendientes.isEmpty() && ventasSinFoto.isEmpty()) return Result.success()

            // 🔥 2.2. Procesar Actualización de Fotos Pendientes
            for (v in ventasSinFoto) {
                if (isStopped) return Result.retry()
                val docId = v.firestoreId?.takeIf { it.isNotBlank() } ?: v.id
                val pathFoto = v.fotoEvidenciaVisita
                if (!pathFoto.isNullOrBlank()) {
                    val exito = ventaRepo.actualizarFotoEvidencia(v.id, docId, pathFoto)
                    if (exito) db.VentaDao().marcarFotoSincronizada(v.id)
                }
            }

            // 🔥 3. Subida en Ráfaga de Ventas Nuevas
            for (venta in pendientes) {
                if (isStopped) return Result.retry()

                // 🛡️ VALIDACIÓN DE IDEMPOTENCIA: Si ya tiene firestoreId pero está como pendiente,
                // significa que la subida fue exitosa en un intento previo pero falló la marca local.
                if (!venta.firestoreId.isNullOrEmpty()) {
                    Log.i("SyncWorker", "Ticket ${venta.id} ya tiene firestoreId (${venta.firestoreId}). Marcando como sincronizado localmente.")
                    ventaRepo.marcarVentaConFirestoreId(venta.id, venta.firestoreId)
                    continue
                }

                val detalles = ventaRepo.obtenerDetallesDeVenta(venta.id)
                val productos = detalles.map {
                    Plantilla_Producto(
                        id = it.productoId, // Ya está limpio desde guardarVentaLocal
                        nombre = it.nombre,
                        precio = it.precio,
                        cantidad = it.cantidad
                    )
                }

                // Usamos los metadatos persistidos en la venta
                val almacenId = venta.almacenId ?: ""
                val nombreVendedor = venta.vendedorNombre ?: "Vendedor"

                if (almacenId.isEmpty()) {
                    Log.e("SyncWorker", "Ticket ${venta.id} no tiene almacenId asignado. Saltando para evitar error en nube.")
                    continue
                }

                val (exitoServidor, mensaje) = try {
                    // 🔥 SINCRONIZACIÓN INSTANTÁNEA (DATOS PRIMERO)
                    // Ya no esperamos a la foto en este paso para que el reporte sea veloz.
                    ventaRepo.sincronizarConServidor(
                        ventaLocalId = venta.id,
                        clienteId = venta.clienteId,
                        clienteNombre = venta.clienteNombre,
                        productos = productos,
                        metodoPago = venta.metodoPago,
                        vendedorId = venta.vendedorId,
                        vendedorNombre = nombreVendedor,
                        almacenVendedorId = almacenId,
                        rutaId = venta.rutaId,
                        rutaNombre = venta.rutaNombre,
                        fotoEvidenciaUrl = null, // La enviamos vacía inicialmente
                        fueraDeRango = venta.fueraDeRango,
                        latitudVenta = venta.latitudVenta,
                        longitudVenta = venta.longitudVenta,
                        fecha = venta.fecha,
                        motivoVisita = venta.motivoVisita,
                        distanciaAlClienteMetros = venta.distanciaAlClienteMetros,
                        precisionGpsMetros = venta.precisionGpsMetros,
                        tiempoPermanenciaSeg = venta.tiempoPermanenciaSeg,
                        horaLlegadaLocal = venta.horaLlegadaLocal,
                        origenValidacion = venta.origenValidacion,
                        alertaMockGps = venta.alertaMockGps,
                        visitaId = venta.visitaId
                    )
                } catch (e: java.net.SocketTimeoutException) {
                    val errorMsg = "Tiempo de espera agotado (Timeout)"
                    Log.e("SyncWorker", "Timeout en ticket ${venta.id}")
                    db.VentaDao().registrarIntentoFallido(venta.id, errorMsg)
                    return Result.retry()
                } catch (e: java.io.IOException) {
                    val errorMsg = "Error de red/conectividad: ${e.message}"
                    Log.e("SyncWorker", "IO Error en ticket ${venta.id}: ${e.message}")
                    db.VentaDao().registrarIntentoFallido(venta.id, errorMsg)
                    return Result.retry()
                } catch (e: Exception) {
                    val errorMsg = "Error inesperado: ${e.message ?: "Error desconocido"}"
                    Log.e("SyncWorker", "Error crítico en ticket ${venta.id}: $errorMsg")
                    db.VentaDao().registrarIntentoFallido(venta.id, errorMsg)
                    return Result.retry()
                }

                if (exitoServidor) {
                    val firestoreId = try {
                        val json = JSONObject(mensaje)
                        json.optString("ventaId", "")
                    } catch (e: Exception) { "" }

                    if (firestoreId.isNotEmpty()) {
                        ventaRepo.marcarVentaConFirestoreId(venta.id, firestoreId)
                        
                        // 🔥 INTENTO DE SUBIDA DE FOTO INMEDIATA (Post-Registro)
                        if (!venta.fotoEvidenciaVisita.isNullOrEmpty()) {
                            val exitoFoto = ventaRepo.actualizarFotoEvidencia(venta.id, firestoreId, venta.fotoEvidenciaVisita)
                            if (exitoFoto) db.VentaDao().marcarFotoSincronizada(venta.id)
                        } else {
                            db.VentaDao().marcarFotoSincronizada(venta.id) // No hay foto que subir
                        }

                        Log.d("SyncWorker", "Ticket ${venta.id} sincronizado OK")
                    }
                } else {
                    Log.e("SyncWorker", "Servidor rechazó ticket ${venta.id}: $mensaje")
                    // 🔥 Registramos el error del servidor para el "Semáforo"
                    db.VentaDao().registrarIntentoFallido(venta.id, mensaje)
                }
            }

            // Limpiar evidencias locales huérfanas (> 7 días) no asociadas a envíos pendientes
            ventaRepo.limpiarEvidenciasLocalesAntiguas(applicationContext)

            Result.success()
        } catch (e: Exception) {
            Log.e("SyncWorker", "Falla general en Worker", e)
            Result.retry()
        }
    }
}


