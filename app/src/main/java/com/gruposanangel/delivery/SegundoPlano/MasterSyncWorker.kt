package com.gruposanangel.delivery.SegundoPlano

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.gruposanangel.delivery.SyncManager
import com.gruposanangel.delivery.VentaRepository
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.data.AppDatabase
import com.gruposanangel.delivery.data.FirebaseDataSource
import com.gruposanangel.delivery.data.RepositoryCliente
import com.gruposanangel.delivery.data.RepositoryGasto
import com.gruposanangel.delivery.data.RepositoryInventario
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * MasterSyncWorker - El motor de blindaje offline en segundo plano.
 * Ejecuta la descarga masiva de 90 días de forma resiliente.
 */
class MasterSyncWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    companion object {
        const val PROGRESS_KEY = "progress"
        const val STATUS_KEY = "status"
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val uid = inputData.getString("uid") ?: return@withContext Result.failure()
        val esAdmin = inputData.getBoolean("esAdmin", false)

        try {
            Log.d("MasterSyncWorker", "🛡️ Iniciando Blindaje Maestro para UID: $uid")
            
            // Inicializar Repositorios
            val db = AppDatabase.getDatabase(applicationContext)
            val firebaseDataSource = FirebaseDataSource()
            val ventaRepo = VentaRepository(db.VentaDao(), db.productoDao())
            val inventarioRepo = RepositoryInventario(firebaseDataSource, db.productoDao(), db.VentaDao(), db.movimientoInventarioDao())
            val clienteRepo = RepositoryCliente(db.clienteDao())
            val gastoRepo = RepositoryGasto(db.gastoDao())

            val repoUsuario = RepositoryUsuario(firebaseDataSource, db.usuarioDao())

            val syncManager = SyncManager(
                ventaRepository = ventaRepo,
                gastoRepository = gastoRepo,
                clienteRepository = clienteRepo,
                inventarioRepository = inventarioRepo,
                usuarioRepository = repoUsuario,
                context = applicationContext
            )

            // Reportar inicio
            setProgress(workDataOf(PROGRESS_KEY to 0.1f, STATUS_KEY to "Sincronizando clientes..."))

            // Ejecutar la sincronización maestra
            // Nota: Podríamos refactorizar SyncManager para que reporte progreso paso a paso,
            // pero por ahora invocamos el método existente que ya es robusto.
            syncManager.ejecutarSincronizacionMaestra(uid, esAdmin)

            setProgress(workDataOf(PROGRESS_KEY to 1.0f, STATUS_KEY to "Sincronización completada"))
            
            Log.d("MasterSyncWorker", "✅ Blindaje Maestro Completado Exitosamente")
            Result.success()
        } catch (e: Exception) {
            Log.e("MasterSyncWorker", "❌ Error en Blindaje Maestro: ${e.message}")
            Result.retry()
        }
    }
}
