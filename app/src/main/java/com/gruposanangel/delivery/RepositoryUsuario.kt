package com.gruposanangel.delivery

import android.content.Context
import android.util.Log
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.gruposanangel.delivery.data.FirebaseDataSource
import com.gruposanangel.delivery.data.UsuarioDao
import com.gruposanangel.delivery.data.UsuarioEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.URL

/**
 * Repositorio de Usuarios refactorizado para Delisa Botanas.
 * Centraliza la lógica de negocio del perfil con un enfoque Offline-First.
 */
class RepositoryUsuario(
    private val firebaseDataSource: FirebaseDataSource,
    private val usuarioDao: UsuarioDao
) {

    /**
     * Realiza el login en Firebase.
     */
    suspend fun login(email: String, password: String): String {
        return firebaseDataSource.login(email, password)
    }

    /**
     * Sincroniza los datos del usuario desde Firebase a la base de datos local (Room).
     */
    suspend fun syncUsuario(uid: String) {
        // Obtenemos el contexto de alguna manera segura o simplemente usamos uno global
        // Para no romper la firma, buscaremos si podemos obtener el contexto.
        // Pero como es un suspend fun, lo mejor es que quien lo llame pase el contexto si quiere descargar fotos.
        // Por ahora, para no romper nada, haremos que la descarga sea opcional.
        syncUsuarioInterno(null, uid)
    }

    suspend fun syncUsuario(context: Context, uid: String) {
        syncUsuarioInterno(context, uid)
    }

    private suspend fun syncUsuarioInterno(context: Context?, uid: String) {
        try {
            val userData = firebaseDataSource.descargarPerfilUsuario(uid) ?: return

            val nombre = userData["nombre"] as? String ?: "Desconocido"
            val email = userData["email"] as? String
            val photoUrl = userData["photo_url"] as? String
            val puestoTrabajo = userData["puestoTrabajo"] as? String
            val licencia = userData["licenciaConducir"] as? String
            val activo = userData["activo"] as? Boolean
            val status = userData["status"] as? String ?: "ACTIVO"
            val fechaBaja = (userData["fechaBaja"] as? com.google.firebase.Timestamp)?.toDate()?.time
            val motivoBaja = userData["motivoBaja"] as? String

            val createdTime = (userData["created_time"] as? com.google.firebase.Timestamp)?.toDate()?.time
            val credencialElector = userData["credencialElector"] as? String

            // --- BLINDAJE DE IMAGEN OFFLINE ---
            var localPath: String? = usuarioDao.obtenerPorId(uid)?.localPhotoPath
            if (!photoUrl.isNullOrEmpty() && context != null) {
                val currentUrl = usuarioDao.obtenerPorId(uid)?.photoUrl
                
                // Solo descargamos si no existe localmente o si la URL cambió
                if (localPath == null || photoUrl != currentUrl || !File(localPath!!).exists()) {
                    localPath = descargarFotoUsuario(context, photoUrl, uid)
                }
            }

            // jefeDirecto
            val jefeDirectoRef = userData["jefeDirecto"] as? DocumentReference
            var jefeDirectoId: String? = null
            var jefeDirectoNombre: String? = null
            if (jefeDirectoRef != null) {
                jefeDirectoId = jefeDirectoRef.id
                val jefeSnap = jefeDirectoRef.get().await()
                jefeDirectoNombre = jefeSnap.getString("nombre") ?: jefeDirectoId
            }

            // Ruta y Almacen asignado (Base) — soporta tanto DocumentReference como String
            val rutaRef: DocumentReference? = when (val rawRuta = userData["rutaAsignada"]) {
                is DocumentReference -> rawRuta
                is String -> rawRuta.trim().takeIf { it.isNotEmpty() }?.let {
                    FirebaseFirestore.getInstance().collection("rutas").document(it)
                }
                else -> null
            }
            var ultimaRutaId: String? = null
            var ultimaRutaNombre: String? = null
            var rutaEspejoId: String? = null
            var ultimoAlmacenId: String? = null
            var ultimoAlmacenNombre: String? = null

            fun extraerRutaClientesId(snap: com.google.firebase.firestore.DocumentSnapshot): String? {
                return when (val raw = snap.get("rutaClientesId") ?: snap.get("rutaEspejoId")) {
                    is String -> raw.trim().takeIf { it.isNotEmpty() }
                    is DocumentReference -> raw.id.trim().takeIf { it.isNotEmpty() }
                    else -> null
                }
            }

            if (rutaRef != null) {
                val rutaSnap = rutaRef.get().await()
                ultimaRutaId = rutaSnap.id
                // 🔥 IDENTIDAD REAL: El nombre de la ruta que opera el vendedor (ej: R1C)
                ultimaRutaNombre = rutaSnap.getString("nombre") ?: rutaSnap.id
                
                // 🔥 IDENTIDAD COMERCIAL (ESPEJO): De dónde toma los clientes (ej: R1)
                rutaEspejoId = extraerRutaClientesId(rutaSnap)

                val almacenRaw = rutaSnap.get("almacenAsignado")
                when (almacenRaw) {
                    is DocumentReference -> {
                        val almacenSnap = almacenRaw.get().await()
                        ultimoAlmacenId = almacenSnap.id
                        ultimoAlmacenNombre = almacenSnap.getString("nombre") ?: almacenRaw.id
                    }
                    is String -> {
                        if (almacenRaw.isNotBlank()) {
                            ultimoAlmacenId = almacenRaw
                            ultimoAlmacenNombre = rutaSnap.getString("almacenNombre") ?: almacenRaw
                        }
                    }
                    else -> {
                        val almNombre = rutaSnap.getString("almacenNombre")
                        if (!almNombre.isNullOrBlank()) {
                            ultimoAlmacenId = almNombre
                            ultimoAlmacenNombre = almNombre
                        }
                    }
                }
            }

            // --- NUEVA LÓGICA DE COBERTURA Y MULTI-ALMACÉN ---
            val cobertura = userData["coberturaActiva"] as? Map<String, Any>
            val expiracion = (cobertura?.get("expiracion") as? com.google.firebase.Timestamp)?.toDate()?.time ?: 0L
            val esCoberturaValida = cobertura != null && System.currentTimeMillis() < expiracion

            val listaAlmacenesFinal = mutableListOf<String>()

            if (esCoberturaValida) {
                Log.d("RepositoryUsuario", "🚨 Cobertura de emergencia detectada y válida para $uid")
                
                // 1. Sobrescribir Ruta (Para ver los clientes de la ruta que se cubre)
                val rutaCoberturaRaw = cobertura!!["rutaId"]
                val rutaCoberturaRef = when (rutaCoberturaRaw) {
                    is DocumentReference -> rutaCoberturaRaw
                    is String -> rutaCoberturaRaw.trim().takeIf { it.isNotEmpty() }?.let {
                        FirebaseFirestore.getInstance().collection("rutas").document(it)
                    }
                    else -> null
                }
                if (rutaCoberturaRef != null) {
                    val rutaSnap = rutaCoberturaRef.get().await()
                    ultimaRutaId = rutaSnap.id
                    ultimaRutaNombre = rutaSnap.getString("nombre") ?: rutaSnap.id
                    // 🔥 Reemplazamos también rutaEspejoId para no mezclar el espejo de la ruta anterior
                    rutaEspejoId = extraerRutaClientesId(rutaSnap)
                }

                // 2. Determinar Almacenes Permitidos
                val modo = cobertura["modo"] as? String ?: "RELEVO"
                val almacenesCobertura = cobertura["almacenes"] as? List<String> ?: emptyList()
                
                listaAlmacenesFinal.addAll(almacenesCobertura)

                // Si es modo RESPALDO, el vendedor usa su propio stock para cubrir otra ruta
                if (modo == "RESPALDO" && ultimoAlmacenNombre != null) {
                    if (!listaAlmacenesFinal.contains(ultimoAlmacenNombre)) {
                        listaAlmacenesFinal.add(ultimoAlmacenNombre)
                    }
                }
            } else {
                // Modo Normal: Solo su almacén asignado si existe
                if (ultimoAlmacenNombre != null) {
                    listaAlmacenesFinal.add(ultimoAlmacenNombre)
                }
                
                // 🔥 SOPORTE MULTI-LÍNEA (Delisa + Frituras) incluso en modo normal
                val almacenesExtra = userData["almacenesAdicionales"] as? List<String>
                almacenesExtra?.forEach { if (!listaAlmacenesFinal.contains(it)) listaAlmacenesFinal.add(it) }
            }

            // --- CONFIGURACIÓN DE VENTA DINÁMICA ---
            val perfilesRaw = userData["perfilesVenta"] as? List<Map<String, Any>>
            val perfilesJson = if (perfilesRaw != null) {
                org.json.JSONArray(perfilesRaw).toString()
            } else null

            val entity = UsuarioEntity(
                uid = uid,
                nombre = nombre,
                email = email,
                photoUrl = photoUrl,
                localPhotoPath = localPath,
                puestoTrabajo = puestoTrabajo,
                licenciaConducir = licencia,
                activo = activo,
                status = status,
                fechaBaja = fechaBaja,
                motivoBaja = motivoBaja,
                createdTime = createdTime,
                credencialElector = createdTime?.let { "" } ?: credencialElector, // Ajuste menor de compatibilidad
                jefeDirectoId = jefeDirectoId,
                jefeDirectoNombre = jefeDirectoNombre,
                ultimaRutaId = ultimaRutaId,
                ultimaRutaNombre = ultimaRutaNombre,
                rutaEspejoId = rutaEspejoId,
                ultimoAlmacenId = ultimoAlmacenId,
                ultimoAlmacenNombre = ultimoAlmacenNombre,
                almacenesConfig = listaAlmacenesFinal.joinToString(","),
                enCobertura = esCoberturaValida,
                expiracionCobertura = if (esCoberturaValida) expiracion else null,
                perfilesVentaJson = perfilesJson
            )

            // Guardar en Room (Se usa REPLACE en el DAO por lo que no es necesario limpiar la tabla)
            usuarioDao.insertar(entity)
            Log.d("RepositoryUsuario", "Usuario sincronizado y guardado en local: $uid")

        } catch (e: Exception) {
            Log.e("RepositoryUsuario", "Error al sincronizar usuario: ${e.message}", e)
        }
    }

    /**
     * Descarga físicamente la foto del usuario al almacenamiento interno para soporte Offline.
     */
    private suspend fun descargarFotoUsuario(context: Context, urlStr: String, uid: String): String? = withContext(Dispatchers.IO) {
        try {
            val directory = File(context.filesDir, "profile_pics")
            if (!directory.exists()) directory.mkdirs()
            
            val file = File(directory, "${uid}.jpg")
            val url = URL(urlStr)
            
            url.openStream().use { input ->
                FileOutputStream(file).use { output ->
                    input.copyTo(output)
                }
            }
            
            Log.d("RepositoryUsuario", "📸 Foto descargada localmente para $uid: ${file.absolutePath}")
            file.absolutePath
        } catch (e: Exception) {
            Log.e("RepositoryUsuario", "❌ Error descargando foto de $uid: ${e.message}")
            null
        }
    }

    /**
     * Sincroniza todos los vendedores activos para que el Admin tenga el Dashboard blindado.
     */
    suspend fun sincronizarTodosLosVendedores(context: Context) = withContext(Dispatchers.IO) {
        try {
            Log.d("RepositoryUsuario", "🛡️ Sincronizando perfiles de todo el equipo (Admin Mode)")
            val dbFirestore = FirebaseFirestore.getInstance()
            val snap = dbFirestore.collection("users")
                .whereIn("puestoTrabajo", listOf("Vendedor", "Vendedor Suplente", "Vendedor Foráneo", "Suplente"))
                .get().await()
                
            snap.documents.forEach { doc ->
                // Solo sincronizamos si está activo
                if (doc.getString("status") == "ACTIVO") {
                    syncUsuario(context, doc.id)
                }
            }
            Log.d("RepositoryUsuario", "✅ Sincronización masiva de perfiles completada")
        } catch (e: Exception) {
            Log.e("RepositoryUsuario", "Error en sincronización masiva de perfiles: ${e.message}")
        }
    }

    /**
     * Devuelve un Flow del usuario logueado actualmente directamente desde Room.
     * Se mantiene reactivo tanto a cambios en la sesión de Firebase como a actualizaciones en Room.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun getUsuarioActual(): Flow<UsuarioEntity?> {
        return firebaseDataSource.authStateFlow().flatMapLatest { firebaseUser ->
            if (firebaseUser != null) {
                usuarioDao.obtenerPorIdFlow(firebaseUser.uid)
            } else {
                flowOf(null)
            }
        }
    }

    /**
     * Devuelve un Flow de todos los vendedores activos desde Room.
     */
    fun obtenerTodosVendedoresFlow(): Flow<List<UsuarioEntity>> {
        return usuarioDao.obtenerTodosVendedoresFlow()
    }

    /**
     * Obtiene el UID actual (si existe sesión activa en Firebase).
     */
    fun getUidActual(): String? = firebaseDataSource.getUidActual()

    /**
     * Cierra la sesión en Firebase y limpia los datos locales del perfil.
     * Nota: La limpieza total de tablas se realiza en MainActivity.cerrarSesion() para mayor seguridad.
     */
    suspend fun cerrarSesion() {
        try {
            firebaseDataSource.cerrarSesion()
            usuarioDao.limpiarTabla()
            Log.d("RepositoryUsuario", "Sesión cerrada y perfil local eliminado.")
        } catch (e: Exception) {
            Log.e("RepositoryUsuario", "Error durante cerrarSesion: ${e.message}")
        }
    }

    suspend fun obtenerTokensDirectivos(): List<String> {
        return firebaseDataSource.obtenerTokensDirectivos()
    }

    suspend fun obtenerTokenSupervisor(): String? {
        return obtenerTokensDirectivos().firstOrNull()
    }

    suspend fun obtenerTokensPorDestino(destino: String): List<String> {
        return firebaseDataSource.obtenerTokensPorDestino(destino)
    }

    // --- MÉTODOS DE COMPATIBILIDAD ---

    suspend fun obtenerUsuarioActual(): UsuarioEntity? {
        val uid = getUidActual() ?: return null
        return usuarioDao.obtenerPorId(uid)
    }

    suspend fun sincronizarVendedorLocal(context: Context, uid: String) {
        syncUsuario(context, uid)
    }

    suspend fun obtenerUsuarioLocal(uid: String): UsuarioEntity? {
        return usuarioDao.obtenerPorId(uid)
    }

    /**
     * Da de baja lógica a un vendedor.
     */
    suspend fun desactivarVendedor(uid: String, motivo: String, status: String = "BAJA") {
        firebaseDataSource.desactivarUsuario(uid, motivo, status)
        // Opcional: Podrías actualizar localmente si el UID coincide con el usuario actual
    }

    /**
     * Obtiene la lista de vendedores activos desde Firestore (Operacional).
     */
    suspend fun obtenerVendedoresActivos(): List<UsuarioEntity> {
        // Esta lógica podría moverse a FirebaseDataSource para mantener el patrón
        // Por ahora, usaremos una consulta filtrada por status
        return firebaseDataSource.obtenerUsuariosPorStatus("ACTIVO")
    }
}
