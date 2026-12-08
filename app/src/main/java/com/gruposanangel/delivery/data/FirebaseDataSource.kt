package com.gruposanangel.delivery.data

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

data class AlmacenesCargasResult(
    val bodegas: List<String> = emptyList(),
    val almacenesVendedores: List<String> = emptyList(),
    val exito: Boolean = false
)

/**
 * Fuente de datos centralizada para Firebase en Delisa Botanas.
 * Maneja la autenticación y la descarga de perfiles desde Firestore.
 */
class FirebaseDataSource {
    private val auth = FirebaseAuth.getInstance()
    private val firestore = FirebaseFirestore.getInstance()

    /**
     * Devuelve un Flow que emite el usuario actual cada vez que cambia el estado de autenticación.
     */
    fun authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            trySend(auth.currentUser)
        }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    suspend fun login(email: String, password: String): String {
        val result = auth.signInWithEmailAndPassword(email.trim(), password.trim()).await()
        return result.user?.uid ?: throw Exception("El inicio de sesión falló: UID nulo")
    }

    suspend fun descargarPerfilUsuario(uid: String): Map<String, Any>? {
        val document = firestore.collection("users").document(uid).get().await()
        return document.data
    }

    fun getUidActual(): String? = auth.currentUser?.uid

    fun cerrarSesion() {
        auth.signOut()
    }

    /**
     * Realiza un Soft Delete (Baja Lógica) de un usuario en Firestore.
     */
    suspend fun desactivarUsuario(uid: String, motivo: String, status: String = "BAJA") {
        val updates = mapOf(
            "activo" to false,
            "status" to status,
            "fechaBaja" to com.google.firebase.Timestamp.now(),
            "motivoBaja" to motivo
        )
        firestore.collection("users").document(uid).update(updates).await()
    }

    suspend fun obtenerUsuariosPorStatus(status: String): List<UsuarioEntity> {
        val snapshot = firestore.collection("users")
            .whereEqualTo("status", status)
            .get()
            .await()
        
        return snapshot.documents.map { doc ->
            UsuarioEntity(
                uid = doc.id,
                nombre = doc.getString("nombre") ?: "",
                status = doc.getString("status") ?: "ACTIVO",
                activo = doc.getBoolean("activo") ?: true
                // Otros campos se pueden mapear aquí o dejar que syncUsuario lo haga
            )
        }
    }

    suspend fun obtenerProductosCatalog(): List<Map<String, Any>> {
        val snapshot = firestore.collection("producto").get().await()
        return snapshot.documents.mapNotNull { it.data?.plus("id" to it.id) }
    }

    suspend fun obtenerStockAlmacen(almacenNombre: String): Map<String, Int> {
        val result = firestore.collection("inventarioStock")
            .whereEqualTo("almacenNombre", almacenNombre)
            .get()
            .await()
        
        val stockMap = mutableMapOf<String, Int>()
        for (doc in result.documents) {
            val productoRef = doc.getDocumentReference("productoRef")
            val cantidad = doc.getLong("cantidad")?.toInt() ?: 0
            productoRef?.id?.let { stockMap[it] = cantidad }
        }
        return stockMap
    }

    fun obtenerStockAlmacenFlow(almacenNombre: String): Flow<Map<String, Int>> = callbackFlow {
        val listener = firestore.collection("inventarioStock")
            .whereEqualTo("almacenNombre", almacenNombre)
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                val stockMap = mutableMapOf<String, Int>()
                snap?.documents?.forEach { doc ->
                    val productoRef = doc.getDocumentReference("productoRef")
                    val productoId = productoRef?.id 
                        ?: doc.getString("productoId")
                        ?: doc.id.split("_")[0]
                    val cantidad = doc.getLong("cantidad")?.toInt() ?: 0
                    if (productoId.isNotEmpty()) {
                        stockMap[productoId] = cantidad
                    }
                }
                trySend(stockMap)
            }
        awaitClose { listener.remove() }
    }

    suspend fun crearOrdenTransferencia(ordenData: Map<String, Any>): String {
        val docRef = firestore.collection("ordenesTransferencia").document()
        docRef.set(ordenData).await()
        return docRef.id
    }

    suspend fun obtenerTokensPorDestino(destino: String): List<String> {
        return try {
            val tokens = mutableListOf<String>()
            // Limpiamos el destino (ej: "Vendedor Delisa R2" -> "Ruta 2 Delisa" o similar)
            val destinoLimpio = destino.replace("Vendedor ", "").trim()
            
            Log.d("NOTIF_SANGEL", "Buscando tokens para destino: $destinoLimpio")

            // 1. Buscar directamente en la colección de rutas por el nombre
            val rutasSnapshot = firestore.collection("rutas")
                .get()
                .await()
            
            var vendedorRef: com.google.firebase.firestore.DocumentReference? = null

            for (doc in rutasSnapshot.documents) {
                val nombreRuta = doc.getString("nombre") ?: ""
                val almacenRef = doc.getDocumentReference("almacenAsignado")
                
                // Si el nombre coincide o el ID del almacén coincide con el destino seleccionado
                if (nombreRuta.contains(destinoLimpio, true) || (almacenRef != null && almacenRef.id.contains(destinoLimpio, true))) {
                    vendedorRef = doc.getDocumentReference("vendedorAsignado")
                    Log.d("NOTIF_SANGEL", "Ruta detectada: $nombreRuta. Vendedor: ${vendedorRef?.id}")
                    break
                }
            }

            // 2. Si encontramos al vendedor, obtenemos sus tokens
            if (vendedorRef != null) {
                val userDoc = vendedorRef.get().await()
                val fcmTokensRaw = userDoc.get("fcmTokens") as? List<*>
                fcmTokensRaw?.forEach { if (it is String && it.isNotBlank()) tokens.add(it) }
            } else {
                // Fallback por si la relación de ruta falla: Buscar por nombre en usuarios
                val usersSnap = firestore.collection("users").whereEqualTo("activo", true).get().await()
                for (doc in usersSnap.documents) {
                    val nombre = doc.getString("nombre") ?: ""
                    if (nombre.contains(destinoLimpio, true)) {
                        val fcmTokensRaw = doc.get("fcmTokens") as? List<*>
                        fcmTokensRaw?.forEach { if (it is String && it.isNotBlank()) tokens.add(it) }
                    }
                }
            }
            
            val resultado = tokens.distinct()
            Log.d("NOTIF_SANGEL", "Dispositivos encontrados: ${resultado.size}")
            resultado
        } catch (e: Exception) {
            Log.e("NOTIF_SANGEL", "Error", e)
            emptyList()
        }
    }

    suspend fun obtenerListaAlmacenes(): List<String> {
        return try {
            val snapshot = firestore.collection("almacenes").get().await()
            snapshot.documents.map { it.id }.sorted()
        } catch (e: Exception) {
            Log.e("FirebaseDataSource", "Error obteniendo lista de almacenes", e)
            emptyList()
        }
    }

    /**
     * Obtiene los almacenes disponibles para la pantalla de cargas:
     * - Bodegas regionales (para compras/origen).
     * - Almacenes de vendedor únicamente si tienen un vendedor activo asignado.
     */
    suspend fun obtenerAlmacenesParaCargas(): AlmacenesCargasResult {
        return try {
            coroutineScope {
                val almacenesDeferred = async { firestore.collection("almacenes").get().await() }
                val rutasDeferred = async { firestore.collection("rutas").get().await() }
                val usersDeferred = async { firestore.collection("users").get().await() }

                val almacenesSnap = almacenesDeferred.await()
                val rutasSnap = rutasDeferred.await()
                val usersSnap = usersDeferred.await()

                val ahora = System.currentTimeMillis()

                // 1. Filtrar usuarios activos (no dados de baja ni suspendidos)
                val usuariosActivos = usersSnap.documents.filter { doc ->
                    val activo = doc.getBoolean("activo") ?: true
                    val status = doc.getString("status") ?: "ACTIVO"
                    activo &&
                        !status.equals("BAJA", ignoreCase = true) &&
                        !status.equals("SUSPENDIDO", ignoreCase = true)
                }

                val usuariosActivosIds = mutableSetOf<String>()
                usuariosActivos.forEach { doc ->
                    usuariosActivosIds.add(doc.id)
                    doc.getString("uid")?.trim()?.takeIf { it.isNotEmpty() }?.let { usuariosActivosIds.add(it) }
                }

                // 2. Determinar todos los almacenes con vendedor activo asignado
                val almacenesConVendedor = mutableSetOf<String>()

                // 2a. Relación por rutas (vendedorAsignado, user.rutaAsignada o coberturaActiva vigente)
                for (rutaDoc in rutasSnap.documents) {
                    val rutaActiva = rutaDoc.getBoolean("activo") ?: true
                    if (!rutaActiva) continue

                    val rutaId = rutaDoc.id
                    val rutaNombre = rutaDoc.getString("nombre")?.trim()?.takeIf { it.isNotEmpty() } ?: rutaId

                    val almacenesDeRuta = mutableSetOf<String>()
                    when (val a = rutaDoc.get("almacenAsignado")) {
                        is DocumentReference -> if (a.id.isNotBlank()) almacenesDeRuta.add(a.id.trim())
                        is String -> if (a.isNotBlank()) almacenesDeRuta.add(a.trim())
                    }
                    rutaDoc.getString("almacenNombre")?.trim()?.takeIf { it.isNotEmpty() }?.let {
                        almacenesDeRuta.add(it)
                    }

                    if (almacenesDeRuta.isEmpty()) continue

                    val vendIdDirecto = when (val v = rutaDoc.get("vendedorAsignado")) {
                        is DocumentReference -> v.id.trim().takeIf { it.isNotEmpty() }
                        is String -> v.trim().takeIf { it.isNotEmpty() }
                        else -> null
                    }
                    val tieneVendedorDirecto = vendIdDirecto != null && usuariosActivosIds.contains(vendIdDirecto)

                    val tieneVendedorEnUsers = usuariosActivos.any { uDoc ->
                        val uRutaId = when (val r = uDoc.get("rutaAsignada")) {
                            is DocumentReference -> r.id.trim().takeIf { it.isNotEmpty() }
                            is String -> r.trim().takeIf { it.isNotEmpty() }
                            else -> null
                        }
                        uRutaId != null && (uRutaId == rutaId || uRutaId.equals(rutaNombre, ignoreCase = true))
                    }

                    val tieneCoberturaEnRuta = usuariosActivos.any { uDoc ->
                        val cob = uDoc.get("coberturaActiva") as? Map<*, *> ?: return@any false
                        val exp = (cob["expiracion"] as? com.google.firebase.Timestamp)?.toDate()?.time ?: 0L
                        if (exp <= ahora) return@any false
                        val cobRutaId = when (val r = cob["rutaId"]) {
                            is DocumentReference -> r.id.trim().takeIf { it.isNotEmpty() }
                            is String -> r.trim().takeIf { it.isNotEmpty() }
                            else -> null
                        }
                        cobRutaId != null && (cobRutaId == rutaId || cobRutaId.equals(rutaNombre, ignoreCase = true))
                    }

                    if (tieneVendedorDirecto || tieneVendedorEnUsers || tieneCoberturaEnRuta) {
                        almacenesConVendedor.addAll(almacenesDeRuta)
                    }
                }

                // 2b. Asignaciones directas en documentos de usuarios activos
                for (uDoc in usuariosActivos) {
                    when (val alm = uDoc.get("almacenAsignado")) {
                        is DocumentReference -> if (alm.id.isNotBlank()) almacenesConVendedor.add(alm.id.trim())
                        is String -> if (alm.isNotBlank()) almacenesConVendedor.add(alm.trim())
                    }
                    (uDoc.get("almacenesAdicionales") as? List<*>)?.forEach { item ->
                        (item as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let { almacenesConVendedor.add(it) }
                    }
                    val cob = uDoc.get("coberturaActiva") as? Map<*, *>
                    val exp = (cob?.get("expiracion") as? com.google.firebase.Timestamp)?.toDate()?.time ?: 0L
                    if (exp > ahora) {
                        (cob?.get("almacenes") as? List<*>)?.forEach { item ->
                            (item as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let { almacenesConVendedor.add(it) }
                        }
                    }
                }

                val almacenesConVendedorLower = almacenesConVendedor.map { it.lowercase() }.toSet()

                // 3. Clasificar los almacenes activos
                val bodegas = mutableListOf<String>()
                val almacenesVendedores = mutableListOf<String>()

                for (doc in almacenesSnap.documents) {
                    val activo = doc.getBoolean("activo") ?: true
                    if (!activo) continue

                    val id = doc.id
                    if (id == "Compra Producto") continue

                    val nombre = doc.getString("nombre")?.trim()?.takeIf { it.isNotEmpty() } ?: id
                    val tipo = doc.getString("tipo")?.trim()?.uppercase()
                    val tieneVendedor = id.lowercase() in almacenesConVendedorLower ||
                        nombre.lowercase() in almacenesConVendedorLower

                    val esBodega = tipo == "BODEGA_REGIONAL" ||
                        id.equals("Almacen Huasteca", ignoreCase = true) ||
                        nombre.equals("Almacen Huasteca", ignoreCase = true)

                    if (esBodega) {
                        bodegas.add(id)
                    } else if (tieneVendedor) {
                        almacenesVendedores.add(id)
                    }
                }

                AlmacenesCargasResult(
                    bodegas = bodegas.distinct().sorted(),
                    almacenesVendedores = almacenesVendedores.distinct().sorted(),
                    exito = true
                )
            }
        } catch (e: Exception) {
            Log.e("FirebaseDataSource", "Error obteniendo almacenes para cargas", e)
            AlmacenesCargasResult(exito = false)
        }
    }

    suspend fun obtenerStockDanado(almacenNombre: String): Map<String, Int> {
        return try {
            val result = firestore.collection("inventarioDanado")
                .whereEqualTo("almacenNombre", almacenNombre)
                .get()
                .await()
            
            val stockMap = mutableMapOf<String, Int>()
            for (doc in result.documents) {
                val productoId = doc.getString("productoId")
                val cantidad = doc.getLong("cantidad")?.toInt() ?: 0
                if (productoId != null) stockMap[productoId] = cantidad
            }
            stockMap
        } catch (e: Exception) {
            Log.e("FirebaseDataSource", "Error obteniendo stock dañado", e)
            emptyMap()
        }
    }

    suspend fun obtenerStockGlobal(): Map<String, Int> {
        return try {
            val result = firestore.collection("inventarioStock").get().await()
            val globalStock = mutableMapOf<String, Int>()
            
            for (doc in result.documents) {
                // 🛡️ Búsqueda robusta del ID del producto
                val productoId = doc.getString("productoId") 
                    ?: doc.getDocumentReference("productoRef")?.id 
                    ?: doc.id.split("_")[0]
                
                val cantidad = doc.getLong("cantidad")?.toInt() ?: 0
                
                if (productoId.isNotEmpty()) {
                    globalStock[productoId] = (globalStock[productoId] ?: 0) + cantidad
                }
            }
            Log.d("FirebaseDataSource", "Stock Global calculado para ${globalStock.size} productos únicos")
            globalStock
        } catch (e: Exception) {
            Log.e("FirebaseDataSource", "Error stock global", e)
            emptyMap()
        }
    }

    suspend fun obtenerTokensDirectivos(): List<String> {
        return try {
            val puestos = listOf("CEO", "Gerente General")
            val tokens = mutableListOf<String>()
            
            for (puesto in puestos) {
                val snapshot = firestore.collection("users")
                    .whereEqualTo("puestoTrabajo", puesto)
                    .whereEqualTo("activo", true)
                    .get()
                    .await()
                
                snapshot.documents.forEach { doc ->
                    val fcmTokensRaw = doc.get("fcmTokens") as? List<*>
                    fcmTokensRaw?.forEach { item ->
                        when (item) {
                            is String -> if (item.isNotBlank()) tokens.add(item)
                            is Map<*, *> -> {
                                val t = item["token"] as? String
                                if (!t.isNullOrBlank()) tokens.add(t)
                            }
                        }
                    }
                }
            }
            tokens.distinct()
        } catch (e: Exception) {
            Log.e("FirebaseDataSource", "Error obteniendo tokens", e)
            emptyList()
        }
    }
}
