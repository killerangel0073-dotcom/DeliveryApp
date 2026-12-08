package com.gruposanangel.delivery

import android.content.Context
import android.util.Log
import com.gruposanangel.delivery.data.RepositoryCliente
import com.gruposanangel.delivery.data.RepositoryGasto
import com.gruposanangel.delivery.data.RepositoryInventario
import com.google.firebase.firestore.FirebaseFirestore
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager as AndroidWorkManager
import com.gruposanangel.delivery.SegundoPlano.MasterSyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.*

/**
 * SyncManager - Motor de Blindaje Offline.
 * Se encarga de que el teléfono tenga toda la información necesaria para trabajar sin internet.
 */
class SyncManager(
    private val ventaRepository: VentaRepository,
    private val gastoRepository: RepositoryGasto,
    private val clienteRepository: RepositoryCliente,
    private val inventarioRepository: RepositoryInventario,
    private val usuarioRepository: RepositoryUsuario,
    private val context: Context
) {
    private val db = FirebaseFirestore.getInstance()
    private val TAG = "SyncManager"

    companion object {
        private const val PREFS_NAME = "sync_prefs"
        private const val KEY_LAST_MASTER_SYNC = "last_master_sync_timestamp"
        private const val KEY_LAST_BASE90_SYNC = "last_base90_sync_timestamp"
        private const val KEY_LAST_CONTEXT_FINGERPRINT = "last_context_fingerprint"
        private const val KEY_LAST_INV_SYNC = "last_inv_sync_timestamp"
        private const val KEY_LAST_INV_BASE14_SYNC = "last_inv_base14_sync_timestamp"
        private const val KEY_LAST_INV_FINGERPRINT = "last_inv_context_fingerprint"
        private const val KEY_PENDING_FORCE_FULL = "pending_force_full"
        private const val COOLDOWN_MILLIS = 30 * 60 * 1000L // 30 minutos de descanso entre blindajes automáticos
        const val OVERLAP_MILLIS = 3L * 24 * 60 * 60 * 1000L // Traslape de seguridad de 3 días en modo incremental

        // 🚀 Bandera en memoria: Asegura que el blindaje corra SIEMPRE que se abre/inicia la app,
        // pero previene que se re-lance innecesariamente al cambiar de pantalla o navegar entre pestañas.
        private val sesionesConSyncInicial = Collections.synchronizedSet(mutableSetOf<String>())

        fun esRolAlmacenSolo(puesto: String?): Boolean {
            val p = puesto?.trim()?.uppercase() ?: return false
            val esAdmin = p == "CEO" || p == "GERENTE GENERAL" || p == "SUPERVISOR" || p.contains("ADMINISTRACI")
            return !esAdmin && (p.contains("ALMACEN") || p.contains("ALMACÉN") || p.contains("BODEGA"))
        }

        /**
         * Construye la huella exacta del contexto operativo del usuario.
         * Cualquier cambio en rol efectivo, ruta, ruta espejo, almacén, líneas/almacenes adicionales
         * o cobertura activa invalida el modo incremental y fuerza blindaje completo de 90 días.
         */
        fun construirHuellaContexto(
            esAdmin: Boolean,
            usuario: com.gruposanangel.delivery.data.UsuarioEntity?
        ): String {
            return listOf(
                esAdmin.toString(),
                usuario?.ultimaRutaId?.trim().orEmpty(),
                usuario?.rutaEspejoId?.trim().orEmpty(),
                usuario?.ultimoAlmacenId?.trim().orEmpty(),
                usuario?.almacenesConfig?.trim().orEmpty(),
                (usuario?.enCobertura ?: false).toString(),
                (usuario?.expiracionCobertura ?: 0L).toString()
            ).joinToString("|")
        }

        fun tieneBase90DiasCubierta(context: Context, uid: String, huellaActual: String): Boolean {
            if (uid.isBlank() || huellaActual.isBlank()) return false
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val base90 = prefs.getLong("${KEY_LAST_BASE90_SYNC}_$uid", 0L)
            val lastSync = prefs.getLong("${KEY_LAST_MASTER_SYNC}_$uid", 0L)
            val huellaGuardada = prefs.getString("${KEY_LAST_CONTEXT_FINGERPRINT}_$uid", null)
            return base90 > 0L && lastSync > 0L && huellaGuardada == huellaActual
        }

        fun obtenerTimestampUltimaSync(context: Context, uid: String): Long {
            if (uid.isBlank()) return 0L
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong("${KEY_LAST_MASTER_SYNC}_$uid", 0L)
        }

        /**
         * Limpia el estado de sesión de sincronización al cerrar sesión para evitar
         * que el siguiente inicio de sesión omita el blindaje inicial o queden trabajos activos.
         */
        fun limpiarEstadoSesion(context: Context, uid: String?) {
            if (uid != null) {
                sesionesConSyncInicial.remove(uid)
            } else {
                sesionesConSyncInicial.clear()
            }
            VentaRepository.limpiarCacheRutasRecientes()
            com.gruposanangel.delivery.ui.screens.DashboardVendedorViewModel.limpiarCacheSesion()
            try {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
            } catch (_: Exception) {}
        }
    }

    /**
     * Lanza la sincronización pesada mediante WorkManager para que sea resiliente y en segundo plano.
     * @param forzarManual Si es true, ignora el cooldown (ej. pull-to-refresh o cambio de ruta).
     */
    fun lanzarSincronizacionMaestraWorker(
        uid: String,
        esAdmin: Boolean,
        forzarManual: Boolean = false,
        esAlmacen: Boolean = false
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (forzarManual) {
            prefs.edit().putBoolean("${KEY_PENDING_FORCE_FULL}_$uid", true).apply()
        }

        val yaSincronizoAlAbrir = sesionesConSyncInicial.contains(uid)

        // Si ya sincronizó al abrir la app y no es forzado manual, evitamos re-ejecutarlo en navegación interna
        if (!forzarManual && yaSincronizoAlAbrir) {
            val lastSync = prefs.getLong("${KEY_LAST_MASTER_SYNC}_$uid", 0L)
            val now = System.currentTimeMillis()
            if (lastSync > 0 && (now - lastSync) < COOLDOWN_MILLIS) {
                val minsRestantes = ((COOLDOWN_MILLIS - (now - lastSync)) / 60000).toInt()
                Log.d(TAG, "⚡ Blindaje Maestro omitido durante la navegación ($minsRestantes min restantes para UID: $uid).")
                return
            }
        }

        // Marcamos que ya se lanzó la sincronización inicial de esta apertura
        sesionesConSyncInicial.add(uid)

        val data = Data.Builder()
            .putString("uid", uid)
            .putBoolean("esAdmin", esAdmin)
            .putBoolean("esAlmacen", esAlmacen)
            .build()

        val syncRequest = OneTimeWorkRequestBuilder<MasterSyncWorker>()
            .setInputData(data)
            .addTag("MasterSync")
            .build()

        val workPolicy = if (forzarManual) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        AndroidWorkManager.getInstance(context)
            .enqueueUniqueWork(
                "MasterSync_$uid",
                workPolicy, // KEEP evita cancelar el blindaje en curso en ráfagas al arranque; REPLACE respeta forzado manual
                syncRequest
            )
        
        Log.d(TAG, "🚀 MasterSyncWorker encolado para UID: $uid (esAlmacen=$esAlmacen, forzarManual=$forzarManual, policy=$workPolicy)")
    }

    /**
     * Ejecuta una sincronización completa de la unidad operativa.
     * - Si esAlmacen = true: sincronización ligera (solo catálogo de productos/fotos, órdenes de carga y arqueos recientes).
     * - Para Admin/Vendedor: blindaje completo de 90 días cuando es primera vez, Room vacío, forzado manual o cambia
     *   la huella de contexto; incremental con traslape de 3 días cuando la base de 90 días ya está cubierta.
     */
    suspend fun ejecutarSincronizacionMaestra(
        uid: String, 
        esAdmin: Boolean,
        esAlmacen: Boolean = false,
        forzarManual: Boolean = false,
        onProgress: (suspend (progress: Float, status: String) -> Unit)? = null
    ) = withContext(Dispatchers.IO) {
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val pendingForceFull = prefs.getBoolean("${KEY_PENDING_FORCE_FULL}_$uid", false)
            val syncStartTime = System.currentTimeMillis()

            if (esAlmacen) {
                Log.d(TAG, "📦 Iniciando Sincronización Ligera de Almacén para UID: $uid")

                try { usuarioRepository.sincronizarVendedorLocal(context, uid) } catch (_: Exception) {}
                val usuarioAlmacen = usuarioRepository.obtenerUsuarioLocal(uid) ?: usuarioRepository.obtenerUsuarioActual()
                val huellaAlmacen = "ALMACEN|" + construirHuellaContexto(esAdmin, usuarioAlmacen)

                onProgress?.invoke(0.30f, "Actualizando catálogo de productos...")
                inventarioRepository.descargarProductosFirebase(uid)

                onProgress?.invoke(0.70f, "Sincronizando cargas y arqueos...")
                sincronizarOrdenesYMovimientosRecientes(
                    uid = uid,
                    huellaActual = huellaAlmacen,
                    forzarFullExterno = forzarManual || pendingForceFull || usuarioAlmacen == null,
                    syncStartTime = syncStartTime
                )

                onProgress?.invoke(1.0f, "Almacén sincronizado")

                prefs.edit()
                    .putLong("${KEY_LAST_MASTER_SYNC}_$uid", syncStartTime)
                    .putBoolean("${KEY_PENDING_FORCE_FULL}_$uid", false)
                    .apply()

                Log.d(TAG, "✅ Sincronización Ligera de Almacén completada.")
                return@withContext
            }

            // Refrescar usuario local antes de evaluar la huella para detectar cambios de ruta, espejo, líneas o cobertura
            try { usuarioRepository.sincronizarVendedorLocal(context, uid) } catch (_: Exception) {}
            val usuarioLocal = usuarioRepository.obtenerUsuarioLocal(uid) ?: usuarioRepository.obtenerUsuarioActual()
            val huellaActual = construirHuellaContexto(esAdmin, usuarioLocal)

            val cal = Calendar.getInstance()
            cal.add(Calendar.DAY_OF_YEAR, -90)
            cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
            val noventaDiasAtras = cal.time

            val appDb = com.gruposanangel.delivery.data.AppDatabase.getDatabase(context)
            val roomClientesVacio = appDb.clienteDao().getAllClientes().isEmpty()
            val roomVentasVacio = appDb.VentaDao()
                .obtenerTodasVentasPorPeriodo(noventaDiasAtras.time, syncStartTime + 86_400_000L)
                .isEmpty()

            val lastMasterSync = prefs.getLong("${KEY_LAST_MASTER_SYNC}_$uid", 0L)
            val lastBase90Sync = prefs.getLong("${KEY_LAST_BASE90_SYNC}_$uid", 0L)
            val huellaGuardada = prefs.getString("${KEY_LAST_CONTEXT_FINGERPRINT}_$uid", null)

            val forzarFull = forzarManual ||
                pendingForceFull ||
                usuarioLocal == null ||
                lastBase90Sync <= 0L ||
                lastMasterSync <= 0L ||
                huellaGuardada != huellaActual ||
                roomClientesVacio ||
                roomVentasVacio

            val idParaSync = if (esAdmin) "" else uid
            val almidLocal = if (esAdmin) "" else (usuarioLocal?.ultimoAlmacenNombre?.takeIf { it.isNotBlank() } ?: "")

            // Si la base de 90 días está intacta, no cambió la huella y ya sincronizó hace < 30 min (ej. reinicio de proceso),
            // subimos pendientes y refrescamos ventas recientes de la unidad sin re-descargar historial completo.
            if (!forzarFull && (syncStartTime - lastMasterSync) < COOLDOWN_MILLIS) {
                Log.d(TAG, "⚡ Base 90d vigente y huella sin cambios (<30 min): sincronización rápida para UID: $uid")
                onProgress?.invoke(0.40f, "Verificando cambios recientes...")
                try { clienteRepository.sincronizarConFirebase(context) } catch (_: Exception) {}
                try { ventaRepository.descargarVentasDia(idParaSync, almidLocal) } catch (_: Exception) {}
                marcarRutasEnCacheVenta(usuarioLocal, lastMasterSync)
                onProgress?.invoke(1.0f, "Listo para trabajar sin conexión")
                return@withContext
            }

            Log.d(
                TAG,
                "🛡️ Iniciando Sincronización de Blindaje (${if (forzarFull) "FULL 90d" else "INCREMENTAL 3d"}) para UID: $uid"
            )

            // 1. SINCRONIZAR CLIENTES Y RUTAS/ITINERARIOS (Subir pendientes primero y luego bajar cambios)
            onProgress?.invoke(0.15f, "Sincronizando clientes e itinerarios...")
            clienteRepository.sincronizarConFirebase(context)
            clienteRepository.descargarClientesFirebase(context, forceFullSync = forzarFull)
            try {
                val repoRuta = com.gruposanangel.delivery.data.RepositoryRuta(
                    appDb.rutaDao(), appDb.clienteDao(), appDb.itinerarioDao()
                )
                repoRuta.descargarRutasDesdeFirebase()
                repoRuta.obtenerTodosLosItinerarios(forzarNube = true)
            } catch (e: Exception) {
                Log.w(TAG, "No se pudieron cachear itinerarios en SyncManager: ${e.message}")
            }

            // 2. SINCRONIZAR INVENTARIO
            onProgress?.invoke(0.35f, "Actualizando stock y catálogo...")
            inventarioRepository.descargarProductosFirebase(uid)

            // 3. BLINDAJE DE PERFILES (Solo si es Admin para el Dashboard)
            if (esAdmin) {
                onProgress?.invoke(0.50f, "Sincronizando perfiles de equipo...")
                usuarioRepository.sincronizarTodosLosVendedores(context)
            }

            // 4. SINCRONIZAR VENTAS (90 DÍAS EN FULL / TRASLAPE DE 3 DÍAS EN INCREMENTAL)
            onProgress?.invoke(0.60f, "Cargando ventas recientes...")

            // 🔥 CARGA PRIORITARIA DE DETALLES: Antes de la masiva, aseguramos detalles de hoy/ayer
            // Esto corrige el error donde el desglose por línea sale en 0 y la lentitud al abrir tickets
            try {
                val almid = if (esAdmin) {
                    ""
                } else {
                    almidLocal.ifBlank {
                        db.collection("users").document(uid).get().await().getString("ultimoAlmacenNombre") ?: ""
                    }
                }
                
                Log.d(TAG, "🚀 Ejecutando descarga prioritaria (Admin=$esAdmin): Vendedor='$idParaSync', Almacén='$almid'")
                ventaRepository.descargarVentasDia(idParaSync, almid)
            } catch (e: Exception) {
                Log.w(TAG, "Error en carga prioritaria de detalles hoy: ${e.message}")
            }

            onProgress?.invoke(0.75f, "Sincronizando historial de ventas...")
            val fechaInicioSyncMs = if (forzarFull) {
                noventaDiasAtras.time
            } else {
                maxOf(noventaDiasAtras.time, lastMasterSync - OVERLAP_MILLIS)
            }
            val fechaInicioSyncDate = Date(fechaInicioSyncMs)

            val ventasSnap = db.collection("ventas")
                .whereGreaterThanOrEqualTo("fecha", com.google.firebase.Timestamp(fechaInicioSyncDate))
                .get().await()

            Log.i(
                TAG,
                "📦 Procesando ${ventasSnap.size()} ventas (${if (forzarFull) "FULL 90d" else "INC desde $fechaInicioSyncDate"}) para blindaje local..."
            )

            // 🔥 MEJORA OFFLINE-FIRST: Procesamos cada documento para asegurar que bajen los detalles (productos)
            // Esto garantiza que el celular tenga TODA la info lista para trabajar sin internet y mantenga desglose por líneas.
            coroutineScope {
                ventasSnap.documents.forEach { doc ->
                    launch {
                        try {
                            ventaRepository.procesarDocumentoVenta(doc, db, doc.getString("vendedorId") ?: "")
                        } catch (e: Exception) {
                            Log.w(TAG, "Error procesando venta ${doc.id} en sync: ${e.message}")
                        }
                    }
                }
            }
            
            // 5. SINCRONIZAR GASTOS (90d en FULL / traslape de 3 días en INCREMENTAL)
            onProgress?.invoke(0.85f, "Sincronizando gastos...")
            gastoRepository.descargarGastosPeriodo(uid, fechaInicioSyncMs, System.currentTimeMillis())

            // 6. SINCRONIZAR ÓRDENES DE TRANSFERENCIA Y MOVIMIENTOS (14d en FULL / 3d incremental + órdenes PENDIENTE)
            onProgress?.invoke(0.92f, "Verificando órdenes y almacén...")
            sincronizarOrdenesYMovimientosRecientes(
                uid = uid,
                huellaActual = huellaActual,
                forzarFullExterno = forzarFull,
                syncStartTime = syncStartTime
            )

            onProgress?.invoke(1.0f, "Listo para trabajar sin conexión")
            
            // Guardar marca de tiempo y huella solo si la lectura de ventas vino realmente del servidor (evita falso éxito offline)
            if (!ventasSnap.metadata.isFromCache) {
                prefs.edit().apply {
                    putLong("${KEY_LAST_MASTER_SYNC}_$uid", syncStartTime)
                    if (forzarFull && usuarioLocal != null) {
                        putLong("${KEY_LAST_BASE90_SYNC}_$uid", syncStartTime)
                        putString("${KEY_LAST_CONTEXT_FINGERPRINT}_$uid", huellaActual)
                        putBoolean("${KEY_PENDING_FORCE_FULL}_$uid", false)
                    } else if (!forzarFull) {
                        putBoolean("${KEY_PENDING_FORCE_FULL}_$uid", false)
                    }
                    apply()
                }
                marcarRutasEnCacheVenta(usuarioLocal, syncStartTime)
            } else {
                Log.w(TAG, "⚠️ Ventas obtenidas desde caché local (sin red): no se avanza cursor incremental.")
            }

            Log.d(TAG, "✅ Blindaje Completado. El dispositivo está listo para operar 100% Offline.")
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error en Sincronización de Blindaje: ${e.message}")
        }
    }

    private fun marcarRutasEnCacheVenta(
        usuarioLocal: com.gruposanangel.delivery.data.UsuarioEntity?,
        timestampMs: Long
    ) {
        if (usuarioLocal == null) return
        val rutasCandidatas = listOfNotNull(
            usuarioLocal.ultimaRutaId?.trim()?.takeIf { it.isNotEmpty() },
            usuarioLocal.ultimaRutaNombre?.trim()?.takeIf { it.isNotEmpty() }
        ).distinct()
        val almacenesCandidatos = listOfNotNull(
            usuarioLocal.ultimoAlmacenId?.trim()?.takeIf { it.isNotEmpty() },
            usuarioLocal.ultimoAlmacenNombre?.trim()?.takeIf { it.isNotEmpty() }
        ).distinct()

        if (rutasCandidatas.isEmpty() && almacenesCandidatos.isEmpty()) return
        val rutas = rutasCandidatas.ifEmpty { listOf("") }
        val almacenes = almacenesCandidatos.ifEmpty { listOf("") }
        for (r in rutas) {
            for (a in almacenes) {
                if (r.isNotEmpty() || a.isNotEmpty()) {
                    VentaRepository.marcarRutaSincronizada(r, a, timestampMs)
                }
            }
        }
    }

    private suspend fun sincronizarOrdenesYMovimientosRecientes(
        uid: String,
        huellaActual: String,
        forzarFullExterno: Boolean,
        syncStartTime: Long
    ) {
        try {
            val calSync = Calendar.getInstance(Locale("es", "MX"))
            calSync.firstDayOfWeek = Calendar.MONDAY
            calSync.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
            calSync.set(Calendar.HOUR_OF_DAY, 0); calSync.set(Calendar.MINUTE, 0); calSync.set(Calendar.SECOND, 0); calSync.set(Calendar.MILLISECOND, 0)
            if (calSync.timeInMillis > System.currentTimeMillis()) calSync.add(Calendar.DAY_OF_YEAR, -7)
            calSync.add(Calendar.DAY_OF_YEAR, -7) // Dos semanas atrás
            val inicio14Dias = calSync.timeInMillis

            // Hasta el domingo de esta semana
            calSync.add(Calendar.DAY_OF_YEAR, 13)
            calSync.set(Calendar.HOUR_OF_DAY, 23); calSync.set(Calendar.MINUTE, 59); calSync.set(Calendar.SECOND, 59); calSync.set(Calendar.MILLISECOND, 999)
            val finSync = calSync.timeInMillis

            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val lastInvSync = prefs.getLong("${KEY_LAST_INV_SYNC}_$uid", 0L)
            val lastInvBase14 = prefs.getLong("${KEY_LAST_INV_BASE14_SYNC}_$uid", 0L)
            val huellaInvGuardada = prefs.getString("${KEY_LAST_INV_FINGERPRINT}_$uid", null)

            val appDb = com.gruposanangel.delivery.data.AppDatabase.getDatabase(context)
            val ordenesLocales14d = try {
                appDb.ordenTransferenciaDao()
                    .obtenerOrdenesPorPeriodoFlow("Todos", inicio14Dias, finSync)
                    .first()
            } catch (_: Exception) { emptyList() }
            val movsLocales14d = try {
                appDb.movimientoInventarioDao().obtenerTodosRecientes(inicio14Dias)
            } catch (_: Exception) { emptyList() }

            val roomInvVacio = ordenesLocales14d.isEmpty() && movsLocales14d.isEmpty()
            val forzarFullInv = forzarFullExterno ||
                lastInvBase14 <= 0L ||
                lastInvSync <= 0L ||
                huellaInvGuardada != huellaActual ||
                roomInvVacio

            var inicioSync = if (forzarFullInv) {
                inicio14Dias
            } else {
                maxOf(inicio14Dias, lastInvSync - OVERLAP_MILLIS)
            }

            // Si existen órdenes locales aún PENDIENTE más antiguas que la ventana de 3 días, extendemos el inicio
            if (!forzarFullInv) {
                val minTsOrdenPendiente = ordenesLocales14d
                    .filter { it.estado.equals("PENDIENTE", ignoreCase = true) }
                    .minOfOrNull { it.timestamp }
                if (minTsOrdenPendiente != null && minTsOrdenPendiente < inicioSync) {
                    inicioSync = maxOf(inicio14Dias, minTsOrdenPendiente - 60_000L)
                    Log.d(TAG, "⏳ Extendiendo ventana incremental de órdenes hasta ${Date(inicioSync)} por orden PENDIENTE local.")
                }
            }

            Log.d(
                TAG,
                "📦 Inventario/Órdenes (${if (forzarFullInv) "FULL 14d" else "INC 3d"}) desde ${Date(inicioSync)} hasta ${Date(finSync)}"
            )

            val ordenesDesdeServer = inventarioRepository.sincronizarOrdenesPeriodo(inicioSync, finSync)
            val movsDesdeServer = inventarioRepository.sincronizarMovimientosPeriodo(inicioSync, finSync)

            if (ordenesDesdeServer && movsDesdeServer) {
                prefs.edit().apply {
                    putLong("${KEY_LAST_INV_SYNC}_$uid", syncStartTime)
                    if (forzarFullInv) {
                        putLong("${KEY_LAST_INV_BASE14_SYNC}_$uid", syncStartTime)
                        putString("${KEY_LAST_INV_FINGERPRINT}_$uid", huellaActual)
                    }
                    apply()
                }
            } else {
                Log.w(TAG, "⚠️ Órdenes/Movimientos desde caché local o con fallo de red: no se avanza cursor incremental de inventario.")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error sincronizando órdenes/movimientos en sync maestro: ${e.message}")
        }
    }
}
