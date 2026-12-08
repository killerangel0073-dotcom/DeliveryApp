package com.gruposanangel.delivery.data

import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.gruposanangel.delivery.model.Plantilla_Producto
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await
import java.util.Calendar
import java.util.UUID

/**
 * Repositorio de Inventario refactorizado para Delisa Botanas.
 */
class RepositoryInventario(
    private val firebaseDataSource: FirebaseDataSource,
    private val productoDao: ProductoDao,
    private val ventaDao: VentaDao,
    private val movimientoInventarioDao: MovimientoInventarioDao? = null,
    private val ordenTransferenciaDao: OrdenTransferenciaDao? = null
) {

    private val firestore = FirebaseFirestore.getInstance()
    private var listenerRegistration: ListenerRegistration? = null
    private var catalogListener: ListenerRegistration? = null // 🔥 Nuevo listener para catálogo
    private val TAG = "InventarioRepository"
    private val repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun obtenerProductosLocal(): Flow<List<ProductoEntity>> = productoDao.getAllProductosFlow()

    fun escucharCatalogoFirebase() {
        catalogListener?.remove()
        catalogListener = firestore.collection("producto")
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) return@addSnapshotListener
                repositoryScope.launch {
                    try {
                        val entities = snapshot.documents.map { doc ->
                            val id = doc.id
                            val prev = productoDao.getProductoById(id)
                            val remoteUrl = doc.getString("imagenUrl") ?: doc.getString("fotoUrl") ?: ""
                            
                            // Si la URL remota cambió respecto a lo que sabíamos (o si no tenemos foto local),
                            // marcamos para re-descargar.
                            // Nota: prev?.imagenUrl podría ser un path local.
                            
                            ProductoEntity(
                                id = id,
                                productoId = id,
                                nombre = doc.getString("nombre") ?: "",
                                precio = (doc.get("precio") as? Number)?.toDouble() ?: 0.0,
                                cantidadDisponible = prev?.cantidadDisponible ?: 0,
                                imagenUrl = remoteUrl, // Guardamos la URL remota temporalmente
                                syncStatus = true,
                                cantidadUnitario = doc.getLong("cantidadUnitario"),
                                unidadesPorDisplay = doc.getLong("unidadesPorDisplay"),
                                gramosVenta = doc.getLong("gramosVenta"),
                                precioCompra = (doc.get("precioCompra") as? Number)?.toDouble() ?: 0.0,
                                marca = doc.getString("marca") ?: "Delisa",
                                categoria = doc.getString("categoria") ?: "General"
                            )
                        }
                        productoDao.insertAll(entities)
                        
                        // Disparamos la descarga de fotos para los que tengan URL remota
                        val context = com.google.firebase.FirebaseApp.getInstance().applicationContext
                        procesarDescargaFotos(context, entities)
                    } catch (e: Exception) { Log.e(TAG, "Error sync catálogo", e) }
                }
            }
    }

    suspend fun descargarCatalogoProductos() {
        try {
            val data = firebaseDataSource.obtenerProductosCatalog()
            val entities = data.map { map ->
                val id = map["id"] as String
                val prev = productoDao.getProductoById(id)
                val remoteUrl = (map["imagenUrl"] as? String) ?: (map["fotoUrl"] as? String) ?: ""

                ProductoEntity(
                    id = id,
                    productoId = id,
                    nombre = map["nombre"] as? String ?: "",
                    precio = map["precio"] as? Double ?: 0.0,
                    cantidadDisponible = prev?.cantidadDisponible ?: 0,
                    imagenUrl = remoteUrl,
                    syncStatus = true,
                    cantidadUnitario = (map["cantidadUnitario"] as? Number)?.toLong(),
                    unidadesPorDisplay = (map["unidadesPorDisplay"] as? Number)?.toLong(),
                    gramosVenta = (map["gramosVenta"] as? Number)?.toLong(),
                    precioCompra = (map["precioCompra"] as? Number)?.toDouble() ?: 0.0,
                    marca = map["marca"] as? String ?: "Delisa",
                    categoria = map["categoria"] as? String ?: "General"
                )
            }
            productoDao.insertAll(entities)

            val context = com.google.firebase.FirebaseApp.getInstance().applicationContext
            procesarDescargaFotos(context, entities)
        } catch (e: Exception) { Log.e(TAG, "Error catálogo", e) }
    }

    private suspend fun procesarDescargaFotos(context: android.content.Context, productos: List<ProductoEntity>) {
        val storage = com.google.firebase.storage.FirebaseStorage.getInstance()
        productos.forEach { producto ->
            val url = producto.imagenUrl
            // Solo procesamos si la URL es remota (http o gs)
            if (!url.isNullOrBlank() && (url.startsWith("http") || url.startsWith("gs://"))) {
                try {
                    val photosDir = java.io.File(context.filesDir, "productos_photos")
                    if (!photosDir.exists()) photosDir.mkdirs()

                    // Usamos una huella digital de la URL para el nombre del archivo
                    // Esto fuerza la re-descarga si la URL cambia (aunque el ID del producto sea el mismo)
                    val urlHash = url.hashCode().toString()
                    val fileName = "prod_${producto.productoId}_$urlHash.jpg"
                    val file = java.io.File(photosDir, fileName)
                    
                    if (!file.exists()) {
                        // Borrar versiones viejas de este producto para no llenar el disco
                        photosDir.listFiles { _, name -> name.startsWith("prod_${producto.productoId}_") }
                            ?.forEach { it.delete() }
                            
                        storage.getReferenceFromUrl(url).getFile(file).await()
                    }
                    
                    // Actualizamos Room con el PATH LOCAL
                    productoDao.actualizarFotoPorProductoId(producto.productoId, file.absolutePath)
                } catch (e: Exception) {
                    Log.e(TAG, "Error bajando foto producto ${producto.id}", e)
                }
            }
        }
    }

    suspend fun obtenerStockAlmacen(almacen: String): Map<String, Int> = firebaseDataSource.obtenerStockAlmacen(almacen)

    fun obtenerStockAlmacenFlow(almacen: String): Flow<Map<String, Int>> {
        return firebaseDataSource.obtenerStockAlmacenFlow(almacen)
    }

    suspend fun crearOrdenTransferencia(ordenData: Map<String, Any>): String = firebaseDataSource.crearOrdenTransferencia(ordenData)

    suspend fun actualizarCantidadProducto(productoId: String, cantidadVendida: Int) {
        val producto = productoDao.getProductoById(productoId) ?: return
        productoDao.updateCantidadDisponible(producto.id, (producto.cantidadDisponible - cantidadVendida).coerceAtLeast(0))
    }

    suspend fun aplicarCargaLocal(productosCarga: List<Plantilla_Producto>, almacenNombre: String? = null) {
        for (p in productosCarga) {
            var idABuscar = if (almacenNombre != null) "${p.id}_$almacenNombre" else p.id
            var productoLocal = productoDao.getProductoById(idABuscar)
            if (productoLocal == null) {
                productoLocal = productoDao.getProductoById(p.id)
                if (productoLocal != null) idABuscar = p.id
            }
            if (productoLocal != null) {
                productoDao.updateCantidadDisponible(idABuscar, productoLocal.cantidadDisponible + p.cantidad)
            }
        }
    }

    suspend fun limpiarStockAlmacenLocal(almacenNombre: String) {
        val productos = productoDao.getProductosPorAlmacen(almacenNombre)
        productos.forEach { 
            productoDao.updateCantidadDisponible(it.id, 0)
        }
    }

    private suspend fun obtenerAlmacenesConOperacionesPendientes(): Set<String> {
        val almacenesConVentas = ventaDao.obtenerVentasPendientes()
            .mapNotNull { it.almacenId }
        
        val almacenesConMovimientos = movimientoInventarioDao?.obtenerMovimientosPendientes()
            ?.mapNotNull { it.almacenNombre } ?: emptyList()
            
        return (almacenesConVentas + almacenesConMovimientos).toSet()
    }

    suspend fun descargarProductosFirebase(uid: String) {
        try {
            descargarCatalogoProductos()
            var userDoc = firestore.collection("users").document(uid).get().await()
            if (!userDoc.exists()) userDoc = firestore.collection("users").whereEqualTo("uid", uid).get().await().documents.firstOrNull() ?: return
            
            // --- LÓGICA MULTI-ALMACÉN (Sincronizada con RepositoryUsuario) ---
            val listaAlmacenes = mutableListOf<String>()
            
            // 1. Obtener Almacén Base
            val rutaRef = userDoc.getDocumentReference("rutaAsignada")
            var almacenBase: String? = null
            if (rutaRef != null) {
                val rutaSnap = rutaRef.get().await()
                almacenBase = rutaSnap.getString("almacenNombre") ?: rutaSnap.getDocumentReference("almacenAsignado")?.id
            }
            if (almacenBase == null) almacenBase = userDoc.getString("ultimoAlmacenNombre")

            // 2. Revisar Cobertura Activa
            val cobertura = userDoc.get("coberturaActiva") as? Map<String, Any>
            val expiracion = (cobertura?.get("expiracion") as? com.google.firebase.Timestamp)?.toDate()?.time ?: 0L
            val esCoberturaValida = cobertura != null && System.currentTimeMillis() < expiracion

            if (esCoberturaValida) {
                val almacenesCobertura = cobertura!!["almacenes"] as? List<String> ?: emptyList()
                listaAlmacenes.addAll(almacenesCobertura)
                
                val modo = cobertura["modo"] as? String ?: "RELEVO"
                if (modo == "RESPALDO" && almacenBase != null) {
                    if (!listaAlmacenes.contains(almacenBase)) listaAlmacenes.add(almacenBase)
                }
            } else {
                if (almacenBase != null) listaAlmacenes.add(almacenBase)
                // Soporte multi-línea (Delisa + Frituras)
                val adicionales = userDoc.get("almacenesAdicionales") as? List<String>
                adicionales?.forEach { if (!listaAlmacenes.contains(it)) listaAlmacenes.add(it) }
            }

            if (listaAlmacenes.isEmpty()) return

            val snapshot = firestore.collection("inventarioStock")
                .whereIn("almacenNombre", listaAlmacenes)
                .get().await()
            
            // 🔥 CANDADO DE COLA: Identificar almacenes con operaciones locales no sincronizadas
            val almacenesBloqueados = obtenerAlmacenesConOperacionesPendientes()
            
            val entities = snapshot.documents.mapNotNull { doc ->
                val id = doc.id
                val almacenDoc = doc.getString("almacenNombre") ?: ""

                // 🛡️ Si el almacén tiene ventas pendientes, PAUSAMOS la sincronización para este registro.
                // Room conservará el valor que ya tiene (descontado localmente).
                if (almacenesBloqueados.contains(almacenDoc)) {
                    return@mapNotNull null
                }

                val baseId = id.split("_")[0]
                val cat = productoDao.getProductoById(baseId)
                val nombreNube = doc.getString("productoNombre")
                val precioNube = (doc.get("precioUnitario") as? Number)?.toDouble() ?: 0.0

                val nombreFinal = if (!cat?.nombre.isNullOrEmpty()) cat!!.nombre else (nombreNube ?: "Producto")
                val precioFinal = if (cat != null && cat.precio > 0) cat.precio else (if (precioNube > 0) precioNube else 0.0)

                ProductoEntity(
                    id = id, 
                    productoId = baseId, 
                    nombre = nombreFinal, 
                    precio = precioFinal, 
                    cantidadDisponible = (doc.getLong("cantidad") ?: 0L).toInt(),
                    imagenUrl = cat?.imagenUrl ?: doc.getString("imagenUrl") ?: "", 
                    syncStatus = true,
                    cantidadUnitario = cat?.cantidadUnitario ?: doc.getLong("cantidadUnitario"),
                    unidadesPorDisplay = cat?.unidadesPorDisplay ?: doc.getLong("unidadesPorDisplay"),
                    gramosVenta = cat?.gramosVenta ?: doc.getLong("gramosVenta"),
                    precioCompra = cat?.precioCompra ?: doc.getDouble("precioCompra") ?: 0.0,
                    marca = cat?.marca ?: doc.getString("marca") ?: "Delisa",
                    categoria = cat?.categoria ?: doc.getString("categoria") ?: "General"
                )
            }
            if (entities.isNotEmpty()) {
                productoDao.insertAll(entities)
                
                // 🔥 DESCARGA DE FOTOS PARA STOCK (Segundo Plano)
                CoroutineScope(Dispatchers.IO).launch {
                    val context = com.google.firebase.FirebaseApp.getInstance().applicationContext
                    procesarDescargaFotos(context, entities)
                }
            }
        } catch (e: Exception) { Log.e(TAG, "Error descargar stock", e) }
    }

    fun escucharCambiosFirebase(uid: String) {
        listenerRegistration?.remove()
        repositoryScope.launch {
            try {
                var userDoc = firestore.collection("users").document(uid).get().await()
                if (!userDoc.exists()) {
                    userDoc = firestore.collection("users").whereEqualTo("uid", uid).get().await().documents.firstOrNull() ?: return@launch
                }
                
                // --- DETERMINAR LISTA DE ALMACENES PARA ESCUCHA ACTIVA ---
                val listaAlmacenes = mutableListOf<String>()
                
                val rutaRef = userDoc.getDocumentReference("rutaAsignada")
                var almacenBase: String? = null
                if (rutaRef != null) {
                    val rutaSnap = rutaRef.get().await()
                    almacenBase = rutaSnap.getString("almacenNombre") ?: rutaSnap.getDocumentReference("almacenAsignado")?.id
                }
                if (almacenBase == null) almacenBase = userDoc.getString("ultimoAlmacenNombre")

                val cobertura = userDoc.get("coberturaActiva") as? Map<String, Any>
                val expiracion = (cobertura?.get("expiracion") as? com.google.firebase.Timestamp)?.toDate()?.time ?: 0L
                val esCoberturaValida = cobertura != null && System.currentTimeMillis() < expiracion

                if (esCoberturaValida) {
                    val almacenesCobertura = cobertura!!["almacenes"] as? List<String> ?: emptyList()
                    listaAlmacenes.addAll(almacenesCobertura)
                    if ((cobertura["modo"] as? String) == "RESPALDO" && almacenBase != null) {
                        if (!listaAlmacenes.contains(almacenBase)) listaAlmacenes.add(almacenBase)
                    }
                } else {
                    if (almacenBase != null) listaAlmacenes.add(almacenBase)
                    val adicionales = userDoc.get("almacenesAdicionales") as? List<String>
                    adicionales?.forEach { if (!listaAlmacenes.contains(it)) listaAlmacenes.add(it) }
                }

                if (listaAlmacenes.isEmpty()) return@launch
                
                Log.d(TAG, "Escuchando inventario para almacenes: $listaAlmacenes")
                escucharCatalogoFirebase() // 🔥 Escuchar cambios en fotos/precios del catálogo

                listenerRegistration = firestore.collection("inventarioStock")
                    .whereIn("almacenNombre", listaAlmacenes)
                    .addSnapshotListener { snap, error ->
                        if (error != null || snap == null) return@addSnapshotListener

                        repositoryScope.launch {
                            try {
                                // 🔥 CANDADO DE COLA (Sync Reactiva)
                                val almacenesBloqueados = obtenerAlmacenesConOperacionesPendientes()

                                val entities = snap.documents.mapNotNull { d ->
                                    val id = d.id
                                    val almacenDoc = d.getString("almacenNombre") ?: ""

                                    // 🛡️ Si hay ventas locales pendientes para este almacén, ignoramos el aviso de la nube.
                                    // La nube aún no tiene la verdad completa, el teléfono sí.
                                    if (almacenesBloqueados.contains(almacenDoc)) {
                                        return@mapNotNull null
                                    }

                                    val baseId = id.split("_")[0]
                                    val cantNube = (d.getLong("cantidad") ?: 0L).toInt()
                                    
                                    val cat = productoDao.getProductoById(baseId)
                                    val prev = productoDao.getProductoById(id)

                                    val nombreFinal = cat?.nombre ?: d.getString("productoNombre") ?: prev?.nombre ?: "Producto"
                                    val precioFinal = if (cat != null && cat.precio > 0) cat.precio else ((d.get("precioUnitario") as? Number)?.toDouble() ?: prev?.precio ?: 0.0)
                                    val imgFinal = cat?.imagenUrl ?: prev?.imagenUrl ?: d.getString("imagenUrl") ?: d.getString("fotoUrl") ?: ""

                                    ProductoEntity(
                                        id = id,
                                        productoId = baseId,
                                        nombre = nombreFinal,
                                        precio = precioFinal,
                                        cantidadDisponible = cantNube,
                                        imagenUrl = imgFinal,
                                        syncStatus = true,
                                        cantidadUnitario = cat?.cantidadUnitario ?: prev?.cantidadUnitario ?: d.getLong("cantidadUnitario"),
                                        unidadesPorDisplay = cat?.unidadesPorDisplay ?: prev?.unidadesPorDisplay ?: d.getLong("unidadesPorDisplay"),
                                        gramosVenta = cat?.gramosVenta ?: prev?.gramosVenta ?: d.getLong("gramosVenta"),
                                        precioCompra = cat?.precioCompra ?: prev?.precioCompra ?: d.getDouble("precioCompra") ?: 0.0,
                                        marca = cat?.marca ?: prev?.marca ?: d.getString("marca") ?: "Delisa",
                                        categoria = cat?.categoria ?: prev?.categoria ?: d.getString("categoria") ?: "General"
                                    )
                                }
                                
                                if (entities.isNotEmpty()) {
                                    productoDao.insertAll(entities)
                                    
                                    // 🔥 DESCARGA DE FOTOS REACTIVA (Segundo Plano)
                                    val context = com.google.firebase.FirebaseApp.getInstance().applicationContext
                                    procesarDescargaFotos(context, entities)
                                }
                            } catch (e: Exception) { Log.e(TAG, "Error sync reactivo", e) }
                        }
                    }
            } catch (e: Exception) { Log.e(TAG, "Error listener", e) }
        }
    }

    suspend fun getAlmacenVendedor(uid: String): String? {
        val userQuery = firestore.collection("users").whereEqualTo("uid", uid).get().await()
        val userDoc = userQuery.documents.firstOrNull() ?: return null
        val rutaRef = userDoc.getDocumentReference("rutaAsignada") ?: return userDoc.getString("ultimoAlmacenNombre")
        val rutaSnap = rutaRef.get().await()
        return rutaSnap.getString("almacenNombre") ?: rutaSnap.getDocumentReference("almacenAsignado")?.id
    }

    // --- MÉTODOS PARA VISTA ADMINISTRATIVA ---

    suspend fun obtenerListaAlmacenes(): List<String> = firebaseDataSource.obtenerListaAlmacenes()

    suspend fun obtenerAlmacenesParaCargas(): AlmacenesCargasResult = firebaseDataSource.obtenerAlmacenesParaCargas()

    suspend fun obtenerStockDanado(almacen: String): Map<String, Int> {
        val stockNube = firebaseDataSource.obtenerStockDanado(almacen)
        val impactoLocal = obtenerImpactoDanadoPendiente(almacen)
        
        val stockFinal = stockNube.toMutableMap()
        impactoLocal.forEach { (prodId, cant) ->
            stockFinal[prodId] = (stockFinal[prodId] ?: 0) + cant
        }
        return stockFinal
    }

    private suspend fun obtenerImpactoDanadoPendiente(almacen: String): Map<String, Int> {
        val mapaImpacto = mutableMapOf<String, Int>()
        // Tomamos movimientos de hoy para asegurar que se vean las devoluciones recién hechas
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0)
        val inicioHoy = cal.timeInMillis

        val movimientos = movimientoInventarioDao?.obtenerTodosRecientes(inicioHoy) ?: emptyList()
        
        for (m in movimientos) {
            if (m.almacenNombre == almacen && (m.tipo == "ENTRADA_MALO_DEVOLUCION" || m.tipo == "DEVOLUCION_DANIADO")) {
                val baseId = m.productoId
                mapaImpacto[baseId] = (mapaImpacto[baseId] ?: 0) + m.cantidad
            }
        }
        return mapaImpacto
    }

    suspend fun obtenerStockGlobal(): Map<String, Int> = firebaseDataSource.obtenerStockGlobal()

    fun stopEscuchaFirebase() { 
        listenerRegistration?.remove(); listenerRegistration = null 
        catalogListener?.remove(); catalogListener = null
    }

    // --- LÓGICA DE AJUSTES Y ARQUEO (CORREGIDA: SIEMPRE ACTUALIZAR ALMACÉN DEL VENDEDOR) ---

    /**
     * Registra un movimiento de carga y lo sincroniza con Firebase (usado para Cargas de Emergencia/Directas)
     */
    suspend fun registrarMovimientoCarga(movimiento: MovimientoInventarioEntity, plantilla: Plantilla_Producto) {
        withContext(Dispatchers.IO) {
            // 1. Guardar el registro del movimiento para auditoría (Arqueo)
            movimientoInventarioDao?.insertarMovimiento(movimiento)
            
            // 2. Actualizar el stock disponible localmente de inmediato
            val idReal = if (!movimiento.almacenNombre.isNullOrEmpty() && !movimiento.productoId.contains("_")) 
                "${movimiento.productoId}_${movimiento.almacenNombre}" 
            else 
                movimiento.productoId

            // 🔥 CORRECCIÓN: Usar plantilla.cantidad (que trae el signo correcto) 
            // en lugar de movimiento.cantidad (que a veces es absoluto para la Cloud Function)
            sumarStockLocal(idReal, plantilla.cantidad, plantilla, movimiento.productoId)
            
            // 3. Intentar sincronizar (Si falla, el Worker lo hará después)
            if (!movimiento.sincronizado) {
                try {
                    sincronizarMovimiento(movimiento)
                } catch (e: Exception) {
                    Log.w(TAG, "Carga guardada localmente, sincronización pendiente.")
                }
            }
        }
    }

    /**
     * Solo actualiza el stock local sin disparar sincronización extra (usado al aceptar transferencias oficiales)
     */
    suspend fun registrarMovimientoCargaLocal(movimiento: MovimientoInventarioEntity, plantilla: Plantilla_Producto) {
        withContext(Dispatchers.IO) {
            movimientoInventarioDao?.insertarMovimiento(movimiento)
            val idReal = if (!movimiento.almacenNombre.isNullOrEmpty() && !movimiento.productoId.contains("_")) 
                "${movimiento.productoId}_${movimiento.almacenNombre}" 
            else 
                movimiento.productoId
            sumarStockLocal(idReal, movimiento.cantidad, plantilla, movimiento.productoId)
        }
    }

    suspend fun actualizarEstadoOrdenLocal(id: String, estado: String) {
        ordenTransferenciaDao?.actualizarEstado(id, estado)
    }

    suspend fun registrarDobleMovimiento(
        tipoOperacion: String,
        productoEntra: Plantilla_Producto,
        productoSale: Plantilla_Producto,
        cantidad: Int,
        vendedorId: String,
        almacenNombre: String, // Recibido desde ViewModel para mayor rapidez
        clienteId: String?,
        ticketId: String?,
        motivo: String?
    ) {
        withContext(Dispatchers.IO) {
            val timestamp = System.currentTimeMillis()
            
            // Garantizar que usemos los IDs del almacén del vendedor (ej: prod123_Vendedor R2)
            val baseIdEntra = if (productoEntra.id.contains("_")) productoEntra.id.split("_")[0] else productoEntra.id
            val baseIdSale = if (productoSale.id.contains("_")) productoSale.id.split("_")[0] else productoSale.id
            
            val idRealEntra = if (almacenNombre.isNotEmpty()) "${baseIdEntra}_$almacenNombre" else baseIdEntra
            val idRealSale = if (almacenNombre.isNotEmpty()) "${baseIdSale}_$almacenNombre" else baseIdSale

            // 1. Registro de lo que ENTRA
            val movEntrada = MovimientoInventarioEntity(
                id = UUID.randomUUID().toString(),
                productoId = baseIdEntra,
                nombreProducto = productoEntra.nombre,
                cantidad = cantidad,
                tipo = if (tipoOperacion == "CAMBIO") "ENTRADA_CAMBIO_BUENO" else "ENTRADA_MALO_DEVOLUCION",
                motivo = motivo,
                vendedorId = vendedorId,
                almacenNombre = almacenNombre,
                clienteId = clienteId,
                referenciaId = ticketId,
                timestamp = timestamp
            )

            // 2. Registro de lo que SALE
            val movSalida = MovimientoInventarioEntity(
                id = UUID.randomUUID().toString(),
                productoId = baseIdSale,
                nombreProducto = productoSale.nombre,
                cantidad = cantidad,
                tipo = if (tipoOperacion == "CAMBIO") "SALIDA_CAMBIO_BUENO" else "SALIDA_REPOSICION_BUENO",
                motivo = motivo,
                vendedorId = vendedorId,
                almacenNombre = almacenNombre,
                clienteId = clienteId,
                referenciaId = ticketId,
                timestamp = timestamp + 1
            )

            // 3. Persistencia y Actualización de Stock (SOBRE EL ALMACÉN REAL)
            movimientoInventarioDao?.insertarMovimiento(movEntrada)
            movimientoInventarioDao?.insertarMovimiento(movSalida)

            if (tipoOperacion == "CAMBIO") {
                sumarStockLocal(idRealEntra, cantidad, productoEntra, baseIdEntra)
            } 

            actualizarCantidadProducto(idRealSale, cantidad)

            // 4. Sincronizar
            sincronizarMovimiento(movEntrada)
            sincronizarMovimiento(movSalida)
        }
    }

    private suspend fun sumarStockLocal(idPK: String, cantidad: Int, plantilla: Plantilla_Producto, baseId: String) {
        var producto = productoDao.getProductoById(idPK)
        
        if (producto == null) {
            // Si el producto no existe en este almacén, lo creamos
            producto = ProductoEntity(
                id = idPK,
                productoId = baseId,
                nombre = plantilla.nombre,
                precio = plantilla.precio,
                cantidadDisponible = cantidad,
                imagenUrl = plantilla.imagenUrl,
                syncStatus = false,
                cantidadUnitario = plantilla.cantidadUnitario,
                unidadesPorDisplay = plantilla.unidadesPorDisplay,
                gramosVenta = plantilla.gramosVenta,
                precioCompra = plantilla.precioCompra
            )
            productoDao.insertAll(listOf(producto))
        } else {
            productoDao.updateCantidadDisponible(idPK, producto.cantidadDisponible + cantidad)
        }
    }

    suspend fun sincronizarMovimiento(movimiento: MovimientoInventarioEntity) {
        try {
            val data = mutableMapOf(
                "productoId" to movimiento.productoId,
                "nombreProducto" to movimiento.nombreProducto,
                "cantidad" to movimiento.cantidad,
                "tipo" to movimiento.tipo,
                "motivo" to movimiento.motivo,
                "vendedorId" to movimiento.vendedorId,
                "almacenNombre" to movimiento.almacenNombre,
                "clienteId" to movimiento.clienteId,
                "timestamp" to movimiento.timestamp,
                "referenciaId" to movimiento.referenciaId
            )

            // Añadir campos de auditoría si existen
            movimiento.cantidadFisica?.let { data["cantidadFisica"] = it }
            movimiento.cantidadTeorica?.let { data["cantidadTeorica"] = it }

            firestore.collection("ajustes_inventario").document(movimiento.id).set(data).await()
            movimientoInventarioDao?.marcarComoSincronizado(movimiento.id)
        } catch (e: Exception) {
            Log.e(TAG, "Error subiendo ajuste: ${e.message}")
            throw e
        }
    }

    fun obtenerMovimientosDesdeFlow(vendedorId: String, inicio: Long): Flow<List<MovimientoInventarioEntity>> {
        return movimientoInventarioDao?.obtenerMovimientosDesdeFlow(vendedorId, inicio) ?: flowOf(emptyList())
    }

    suspend fun obtenerMovimientosDesde(vendedorId: String, inicio: Long): List<MovimientoInventarioEntity> {
        return movimientoInventarioDao?.obtenerMovimientosDesde(vendedorId, inicio) ?: emptyList()
    }

    suspend fun calcularSaldoTeorico(vendedorId: String, fechaInicio: Long): Map<String, Int> {
        // Implementación simplificada para el Arqueo
        val inventario = productoDao.getAllProductosFlow().first()
        val saldo = mutableMapOf<String, Int>()
        
        inventario.forEach { p ->
            // Saldo Teorico = Inventario Actual (que ya considera Ventas y Cargas)
            saldo[p.nombre] = p.cantidadDisponible
        }
        return saldo
    }

    // --- LÓGICA DE AUDITORÍA OFFLINE-FIRST ---

    fun obtenerOrdenesLocal(vendedorId: String, inicio: Long, fin: Long): Flow<List<OrdenTransferenciaEntity>> {
        return ordenTransferenciaDao?.obtenerOrdenesPorPeriodoFlow(vendedorId, inicio, fin) ?: flowOf(emptyList())
    }

    fun obtenerArqueosLocal(almacen: String, inicio: Long, fin: Long): Flow<List<MovimientoInventarioEntity>> {
        return movimientoInventarioDao?.obtenerArqueosPeriodoFlow(almacen, inicio, fin) ?: flowOf(emptyList())
    }

    suspend fun obtenerDetallesOrdenLocal(ordenId: String): List<OrdenTransferenciaDetalleEntity> {
        return ordenTransferenciaDao?.obtenerDetallesPorOrden(ordenId) ?: emptyList()
    }

    suspend fun obtenerOrdenLocal(ordenId: String): OrdenTransferenciaEntity? {
        return ordenTransferenciaDao?.obtenerOrdenPorId(ordenId)
    }

    fun obtenerMovimientosPorReferenciaLocal(referenciaId: String): Flow<List<MovimientoInventarioEntity>> {
        return movimientoInventarioDao?.obtenerMovimientosPorReferencia(referenciaId) ?: flowOf(emptyList())
    }

    suspend fun sincronizarOrdenesPeriodo(inicio: Long, fin: Long): Boolean {
        return try {
            val snapshot = firestore.collection("ordenesTransferencia")
                .whereGreaterThanOrEqualTo("timestamp", com.google.firebase.Timestamp(java.util.Date(inicio)))
                .whereLessThanOrEqualTo("timestamp", com.google.firebase.Timestamp(java.util.Date(fin)))
                .get().await()

            snapshot.documents.forEach { doc ->
                val data = doc.data ?: return@forEach
                
                // 🔥 LECTURA ROBUSTA: Soporta tanto Long como Timestamp de Firebase
                val tsRaw = data["timestamp"]
                val timestamp = when (tsRaw) {
                    is Number -> tsRaw.toLong()
                    is com.google.firebase.Timestamp -> tsRaw.toDate().time
                    else -> 0L
                }

                if (timestamp == 0L) return@forEach // Ignorar si no tiene fecha válida

                val productosRaw = data["productos"] as? List<Map<String, Any>> ?: emptyList()
                val totalPiezas = productosRaw.sumOf { (it["cantidad"] as? Number)?.toInt() ?: 0 }
                val montoTotal = productosRaw.sumOf { 
                    ((it["cantidad"] as? Number)?.toInt() ?: 0) * ((it["precio"] as? Number)?.toDouble() ?: 0.0)
                }

                val orden = OrdenTransferenciaEntity(
                    id = doc.id,
                    origen = data["origen"] as? String ?: "",
                    destino = data["destino"] as? String ?: "",
                    estado = data["estado"] as? String ?: "PENDIENTE",
                    timestamp = timestamp,
                    esEmergencia = data["esEmergencia"] as? Boolean ?: false,
                    metodoAuditoria = data["metodoAuditoria"] as? String,
                    montoTotal = montoTotal,
                    totalPiezas = totalPiezas
                )

                val detalles = productosRaw.map { p ->
                    OrdenTransferenciaDetalleEntity(
                        ordenId = doc.id,
                        productoId = p["productoId"] as? String ?: "",
                        nombre = p["nombre"] as? String ?: "",
                        precio = (p["precio"] as? Number)?.toDouble() ?: 0.0,
                        cantidad = (p["cantidad"] as? Number)?.toInt() ?: 0
                    )
                }

                ordenTransferenciaDao?.insertarOrdenConDetalles(orden, detalles)
            }
            !snapshot.metadata.isFromCache
        } catch (e: Exception) {
            Log.e(TAG, "Error sincronizando órdenes: ${e.message}")
            false
        }
    }

    suspend fun sincronizarMovimientosPeriodo(inicio: Long, fin: Long, filtroVendedor: String = "Todos"): Boolean {
        return try {
            val tiposInteres = listOf("AJUSTE_ARQUEO_FALTANTE", "AJUSTE_ARQUEO_SOBRANTE", "AJUSTE_ARQUEO_OK", "LIQUIDACION")
            
            // 🔥 ESTRATEGIA ROBUSTA: Consultamos solo por rango de fecha para evitar requerir índices compuestos complejos.
            // Esto replica la lógica que ya funciona con las Cargas.
            val inicioTs = com.google.firebase.Timestamp(java.util.Date(inicio))
            val finTs = com.google.firebase.Timestamp(java.util.Date(fin))

            // 1. Consulta para registros con formato Timestamp (Nuevos)
            val queryTS = firestore.collection("ajustes_inventario")
                .whereGreaterThanOrEqualTo("timestamp", inicioTs)
                .whereLessThanOrEqualTo("timestamp", finTs)
                .get().await()

            // 2. Consulta para registros con formato Long (Legacy/Offline)
            val queryLong = firestore.collection("ajustes_inventario")
                .whereGreaterThanOrEqualTo("timestamp", inicio)
                .whereLessThanOrEqualTo("timestamp", fin)
                .get().await()

            val allDocs = (queryTS.documents + queryLong.documents).distinctBy { it.id }

            // 🛡️ Protección offline-first: nunca sobrescribir movimientos locales pendientes de subir (sincronizado = 0)
            val idsPendientesLocal = movimientoInventarioDao
                ?.obtenerMovimientosPendientes()
                ?.mapTo(HashSet()) { it.id }
                .orEmpty()

            Log.d(TAG, "📥 Sincronización: Se encontraron ${allDocs.size} movimientos totales en el periodo.")

            allDocs.forEach { doc ->
                if (idsPendientesLocal.contains(doc.id)) return@forEach
                val data = doc.data ?: return@forEach
                
                // Filtrado manual en Kotlin (No requiere índices en Firestore)
                val tipo = data["tipo"] as? String ?: ""
                val almacenDoc = data["almacenNombre"] as? String ?: ""
                
                // Si no es un arqueo/liquidación de los que buscamos, o no coincide el vendedor, ignoramos
                if (!tiposInteres.contains(tipo)) return@forEach
                if (filtroVendedor != "Todos" && almacenDoc != filtroVendedor) return@forEach

                val tsRaw = data["timestamp"]
                val timestamp = when (tsRaw) {
                    is Number -> tsRaw.toLong()
                    is com.google.firebase.Timestamp -> tsRaw.toDate().time
                    else -> 0L
                }

                if (timestamp == 0L) return@forEach

                val mov = MovimientoInventarioEntity(
                    id = doc.id,
                    productoId = data["productoId"] as? String ?: "",
                    nombreProducto = data["nombreProducto"] as? String ?: "",
                    cantidad = (data["cantidad"] as? Number)?.toInt() ?: 0,
                    tipo = tipo,
                    motivo = data["motivo"] as? String,
                    vendedorId = data["vendedorId"] as? String ?: "",
                    almacenNombre = almacenDoc,
                    clienteId = data["clienteId"] as? String,
                    timestamp = timestamp,
                    referenciaId = data["referenciaId"] as? String ?: doc.id, 
                    sincronizado = true,
                    cantidadFisica = (data["cantidadFisica"] as? Number)?.toInt(),
                    cantidadTeorica = (data["cantidadTeorica"] as? Number)?.toInt(),
                    metodoAuditoria = data["metodoAuditoria"] as? String
                )
                movimientoInventarioDao?.insertarMovimiento(mov)
            }
            Log.d(TAG, "✅ Sincronización de movimientos completada satisfactoriamente.")
            !queryTS.metadata.isFromCache && !queryLong.metadata.isFromCache
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error crítico sincronizando movimientos: ${e.message}")
            false
        }
    }
}
