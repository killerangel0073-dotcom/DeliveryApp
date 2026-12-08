package com.gruposanangel.delivery.ui.screens

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.google.firebase.functions.FirebaseFunctions
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.data.RepositoryInventario
import com.gruposanangel.delivery.model.Plantilla_Producto
import com.gruposanangel.delivery.utilidades.enviarNotificacion
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

data class MovimientosUiState(
    val isLoading: Boolean = false,
    val stockOrigen: Map<String, Int> = emptyMap(),
    val stockDestino: Map<String, Int> = emptyMap(),
    val error: String? = null,
    val ordenCreadaExito: Boolean = false,
    val listaAlmacenes: List<String> = emptyList(),
    val bodegas: List<String> = emptyList(),
    val almacenesVendedores: List<String> = emptyList(),
    val origen: String = "Selecciona Origen",
    val destino: String = "Selecciona Destino",
    val cantidades: Map<String, Int> = emptyMap(),
    val isAlmacenRole: Boolean = false,
    val isAdmin: Boolean = false,
    val puedeSugerirCargaRol: Boolean = false,
    val editOrderId: String? = null,
    val loadingMessage: String? = null, // 🔥 NUEVO: Para mensajes contextuales
    val mostrarDialogoExito: Boolean = false, // 🔥 NUEVO: Para flujo de salida
    val isCargandoSugerencia: Boolean = false,
    val isCargandoPronosticoBg: Boolean = false,
    val sugerenciaCarga: SugerenciaCargaResultado? = null,
    val pronosticoDestino: SugerenciaCargaResultado? = null,
    val errorSugerencia: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class MovimientosViewModel(
    private val inventarioRepo: RepositoryInventario,
    private val usuarioRepo: RepositoryUsuario,
    private val prefs: android.content.SharedPreferences
) : ViewModel() {

    private val _uiState = MutableStateFlow(MovimientosUiState())
    val uiState: StateFlow<MovimientosUiState> = _uiState.asStateFlow()

    private val _almacenSeleccionado = MutableStateFlow<String?>(null)
    private val _destinoSeleccionado = MutableStateFlow<String?>(null)
    private var timeoutJob: kotlinx.coroutines.Job? = null // 🔥 Para evitar carga infinita
    private var pronosticoBgJob: kotlinx.coroutines.Job? = null
    private var destinoPreseleccionado: Boolean = false

    val catalogoProductos: StateFlow<List<Plantilla_Producto>> = inventarioRepo.obtenerProductosLocal()
        .map { entities ->
            entities.filter { !it.id.contains("_") }
                .map {
                    Plantilla_Producto(
                        id = it.id,
                        nombre = it.nombre,
                        precio = it.precio,
                        cantidad = 0,
                        imagenUrl = it.imagenUrl ?: "",
                        marca = it.marca,
                        categoria = it.categoria
                    )
                }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    init {
        _almacenSeleccionado
            .filterNotNull()
            .filter { it != "Selecciona Origen" }
            .flatMapLatest { almacen ->
                val almacenConsultar = if (almacen == "Compra Producto") "Almacen Huasteca" else almacen
                
                // 🔥 Iniciar Timer de Seguridad: Si en 12s no hay datos, apagar cargador
                timeoutJob?.cancel()
                timeoutJob = viewModelScope.launch {
                    kotlinx.coroutines.delay(12000)
                    if (_uiState.value.isLoading) {
                        _uiState.update { it.copy(isLoading = false, error = "No se pudo conectar con el almacén. Revisa tu internet.") }
                    }
                }

                inventarioRepo.obtenerStockAlmacenFlow(almacenConsultar)
                    .onStart { 
                        _uiState.update { it.copy(isLoading = true, loadingMessage = "Descargando stock de $almacenConsultar...") } 
                    }
                    .catch { e -> 
                        timeoutJob?.cancel()
                        _uiState.update { it.copy(isLoading = false, error = e.message) } 
                    }
            }
            .onEach { stock ->
                timeoutJob?.cancel()
                _uiState.update { it.copy(stockOrigen = stock, isLoading = false) }
            }
            .launchIn(viewModelScope)

        // Observar stock en vivo de la camioneta/vendedor destino
        _destinoSeleccionado
            .flatMapLatest { dest ->
                val esVendedor = !dest.isNullOrBlank() &&
                    dest != "Selecciona Destino" &&
                    (dest.startsWith("Vendedor") || dest in _uiState.value.almacenesVendedores)
                if (!esVendedor) {
                    flowOf(emptyMap())
                } else {
                    inventarioRepo.obtenerStockAlmacenFlow(dest)
                        .catch { emit(emptyMap()) }
                }
            }
            .onEach { stock ->
                _uiState.update { it.copy(stockDestino = stock) }
            }
            .launchIn(viewModelScope)

        recuperarEstado()
        
        viewModelScope.launch {
            val user = usuarioRepo.obtenerUsuarioActual()
            val puesto = user?.puestoTrabajo?.trim() ?: ""
            val esAlmacen = puesto.contains("Almacen", ignoreCase = true) || puesto.contains("Bodega", ignoreCase = true)
            val esAdmin = puesto == "CEO" || puesto == "Gerente General"
            val puedeSugerir = esAlmacen || esAdmin ||
                puesto.contains("Supervisor", ignoreCase = true) ||
                puesto.contains("Admin", ignoreCase = true) ||
                puesto.contains("Gerente", ignoreCase = true)
            
            _uiState.update { it.copy(
                isAlmacenRole = esAlmacen,
                isAdmin = esAdmin,
                puedeSugerirCargaRol = puedeSugerir
            ) }
            
            // 🔥 Si es de almacén (y no admin), forzar Huasteca y no permitir cambiar
            if (esAlmacen && !esAdmin) {
                actualizarOrigen("Almacen Huasteca")
            } else {
                precargarPronosticoSiAplica()
            }
        }

        viewModelScope.launch {
            inventarioRepo.descargarCatalogoProductos()
        }

        cargarAlmacenes()
    }

    private fun recuperarEstado() {
        val origen = prefs.getString("origen", "Selecciona Origen") ?: "Selecciona Origen"
        val destinoGuardado = prefs.getString("destino", "Selecciona Destino") ?: "Selecciona Destino"
        val destino = when {
            origen == "Compra Producto" && (destinoGuardado == "Selecciona Destino" || destinoGuardado.startsWith("Vendedor")) ->
                "Almacen Huasteca"
            origen == "Almacen Huasteca" && !destinoGuardado.startsWith("Vendedor") ->
                "Selecciona Destino"
            origen != "Selecciona Origen" && destinoGuardado == origen ->
                "Selecciona Destino"
            else -> destinoGuardado
        }
        val cantidadesJson = prefs.getString("cantidades", "{}") ?: "{}"
        val cantidades = mutableMapOf<String, Int>()
        try {
            val clean = cantidadesJson.removeSurrounding("{", "}")
            if (clean.isNotEmpty()) {
                clean.split(",").forEach { pair ->
                    val parts = pair.split(":")
                    if (parts.size == 2) {
                        cantidades[parts[0].trim()] = parts[1].trim().toInt()
                    }
                }
            }
        } catch (e: Exception) { Log.e("MOV_VM", "Error", e) }

        _uiState.update { it.copy(origen = origen, destino = destino, cantidades = cantidades) }
        _almacenSeleccionado.value = origen
        _destinoSeleccionado.value = destino
    }

    private fun guardarEstado() {
        val state = _uiState.value
        val cantidadesJson = state.cantidades.entries.joinToString(",", prefix = "{", postfix = "}") { 
            "${it.key}:${it.value}" 
        }
        prefs.edit().apply {
            putString("origen", state.origen)
            putString("destino", state.destino)
            putString("cantidades", cantidadesJson)
            apply()
        }
    }

    fun actualizarOrigen(nuevo: String) {
        var destinoFinal = ""
        _uiState.update { current ->
            val esDestinoVendedor = current.destino.startsWith("Vendedor") || current.destino in current.almacenesVendedores
            val nuevoDestino = when {
                nuevo == "Compra Producto" -> "Almacen Huasteca"
                nuevo == "Almacen Huasteca" && !esDestinoVendedor -> "Selecciona Destino"
                nuevo != "Selecciona Origen" && current.destino == nuevo -> "Selecciona Destino"
                else -> current.destino
            }
            destinoFinal = nuevoDestino
            val cambioOrigenODest = current.origen != nuevo || current.destino != nuevoDestino
            current.copy(
                origen = nuevo,
                destino = nuevoDestino,
                pronosticoDestino = if (cambioOrigenODest) null else current.pronosticoDestino,
                sugerenciaCarga = if (cambioOrigenODest) null else current.sugerenciaCarga
            )
        }
        _almacenSeleccionado.value = nuevo
        _destinoSeleccionado.value = destinoFinal
        guardarEstado()
        precargarPronosticoSiAplica()
    }

    fun actualizarDestino(nuevo: String, fromNavigation: Boolean = false) {
        if (fromNavigation) {
            destinoPreseleccionado = true
        }
        val cambio = _uiState.value.destino != nuevo
        _uiState.update {
            it.copy(
                destino = nuevo,
                pronosticoDestino = if (cambio) null else it.pronosticoDestino,
                sugerenciaCarga = if (cambio) null else it.sugerenciaCarga
            )
        }
        _destinoSeleccionado.value = nuevo
        guardarEstado()
        precargarPronosticoSiAplica()
    }

    fun actualizarCantidad(productoId: String, cantidad: Int) {
        val nuevasCantidades = _uiState.value.cantidades.toMutableMap()
        if (cantidad <= 0) nuevasCantidades.remove(productoId)
        else nuevasCantidades[productoId] = cantidad
        _uiState.update { it.copy(cantidades = nuevasCantidades) }
        guardarEstado()
    }

    fun limpiarPantalla() {
        val currentState = _uiState.value
        val esAlmacen = currentState.isAlmacenRole
        val isAdmin = currentState.isAdmin
        
        // 🔥 Si es Admin, reseteamos a "Selecciona Origen"
        // 🔥 Si es Almacenista (no admin), forzamos "Almacen Huasteca"
        val nuevoOrigen = if (isAdmin) {
            "Selecciona Origen"
        } else if (esAlmacen) {
            "Almacen Huasteca"
        } else {
            "Selecciona Origen"
        }

        pronosticoBgJob?.cancel()
        _uiState.update { 
            it.copy(
                origen = nuevoOrigen,
                destino = "Selecciona Destino",
                stockDestino = emptyMap(),
                pronosticoDestino = null,
                sugerenciaCarga = null,
                isCargandoPronosticoBg = false,
                cantidades = emptyMap(),
                mostrarDialogoExito = false,
                ordenCreadaExito = false
            ) 
        }
        
        // Actualizar el listener de stock
        _almacenSeleccionado.value = nuevoOrigen
        _destinoSeleccionado.value = "Selecciona Destino"

        guardarEstado()
    }

    fun dismissSuccessDialog() {
        _uiState.update { it.copy(mostrarDialogoExito = false, ordenCreadaExito = false) }
    }

    fun limpiarCantidades() {
        _uiState.update { it.copy(cantidades = emptyMap(), editOrderId = null) }
        guardarEstado()
    }

    /**
     * 🔥 CARGAR ORDEN EXISTENTE PARA EDICIÓN
     */
    fun cargarOrdenParaEditar(orderId: String) {
        _uiState.update { it.copy(isLoading = true, editOrderId = orderId) }
        viewModelScope.launch {
            try {
                val db = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                val doc = db.collection("ordenesTransferencia").document(orderId).get().await()
                
                if (doc.exists()) {
                    val data = doc.data ?: return@launch
                    val estado = data["estado"] as? String ?: "PENDIENTE"
                    
                    if (estado != "PENDIENTE") {
                        _uiState.update { it.copy(isLoading = false, error = "Esta carga ya no se puede editar (Estado: $estado)") }
                        return@launch
                    }

                    val origen = data["origen"] as? String ?: ""
                    val destino = data["destino"] as? String ?: ""
                    val productosRaw = data["productos"] as? List<Map<String, Any>> ?: emptyList()
                    
                    val nuevasCantidades = mutableMapOf<String, Int>()
                    productosRaw.forEach { p ->
                        val id = p["productoId"] as? String ?: ""
                        val cant = (p["cantidad"] as? Number)?.toInt() ?: 0
                        if (id.isNotEmpty()) nuevasCantidades[id] = cant
                    }

                    _uiState.update { it.copy(
                        origen = origen,
                        destino = destino,
                        cantidades = nuevasCantidades,
                        isLoading = false
                    ) }
                    
                    _almacenSeleccionado.value = origen
                    _destinoSeleccionado.value = destino
                    guardarEstado()
                    precargarPronosticoSiAplica()
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false, error = e.message) }
            }
        }
    }

    private fun cargarAlmacenes() {
        viewModelScope.launch {
            val result = inventarioRepo.obtenerAlmacenesParaCargas()
            if (!result.exito) return@launch

            var destinoInvalidoLimpiado = false
            var destinoActualizado = ""
            _uiState.update { current ->
                val esDestinoInvalido = !destinoPreseleccionado &&
                    current.editOrderId == null &&
                    current.destino != "Selecciona Destino" &&
                    current.origen != "Compra Producto" &&
                    current.destino !in result.almacenesVendedores

                if (esDestinoInvalido) {
                    destinoInvalidoLimpiado = true
                }
                destinoActualizado = if (esDestinoInvalido) "Selecciona Destino" else current.destino

                current.copy(
                    listaAlmacenes = (result.bodegas + result.almacenesVendedores).distinct().sorted(),
                    bodegas = result.bodegas,
                    almacenesVendedores = result.almacenesVendedores,
                    destino = destinoActualizado
                )
            }
            _destinoSeleccionado.value = destinoActualizado
            if (destinoInvalidoLimpiado) {
                guardarEstado()
            } else {
                precargarPronosticoSiAplica()
            }
        }
    }

    fun crearOrden(origen: String, destino: String, productosSeleccionados: List<Plantilla_Producto>, cantidades: Map<String, Int>, onSuccess: (String) -> Unit) {
        if (_uiState.value.isLoading) return // 🔥 CANDADO: Evitar múltiples clics
        _uiState.update { it.copy(isLoading = true, loadingMessage = "Enviando carga a la nube...") }
        viewModelScope.launch {
            try {
                val state = _uiState.value
                val db = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                
                // 🛡️ VALIDACIÓN DE SEGURIDAD: Si estamos editando, verificar que siga PENDIENTE
                if (state.editOrderId != null) {
                    val doc = db.collection("ordenesTransferencia").document(state.editOrderId).get().await()
                    val estadoActual = doc.getString("estado") ?: "PENDIENTE"
                    if (estadoActual != "PENDIENTE") {
                        _uiState.update { it.copy(isLoading = false, error = "No se puede guardar: El vendedor ya aceptó esta carga.") }
                        return@launch
                    }
                }

                val uid = usuarioRepo.obtenerUsuarioActual()?.uid ?: ""
                val listaProductos = productosSeleccionados.map { p ->
                    mapOf("productoId" to p.id, "nombre" to p.nombre, "precio" to p.precio, "imagenUrl" to p.imagenUrl, "cantidad" to (cantidades[p.id] ?: 0))
                }
                
                val tipoOrden = when {
                    origen == "Compra Producto" -> "COMPRA_PRODUCTO"
                    destino.startsWith("Vendedor") || destino in state.almacenesVendedores -> "TRANSFERENCIA_VENDEDOR"
                    else -> "TRANSFERENCIA_INTERNA"
                }

                val ordenData = mutableMapOf(
                    "tipo" to tipoOrden,
                    "origen" to origen,
                    "destino" to destino,
                    "productos" to listaProductos,
                    "vendedorId" to uid,
                    "estado" to "PENDIENTE"
                )

                val finalOrderId: String
                if (state.editOrderId != null) {
                    // Mantenemos el timestamp original o añadimos uno de edición
                    ordenData["ultimaModificacion"] = com.google.firebase.firestore.FieldValue.serverTimestamp()
                    db.collection("ordenesTransferencia").document(state.editOrderId).update(ordenData as Map<String, Any>).await()
                    finalOrderId = state.editOrderId
                } else {
                    ordenData["timestamp"] = com.google.firebase.firestore.FieldValue.serverTimestamp()
                    finalOrderId = inventarioRepo.crearOrdenTransferencia(ordenData as Map<String, Any>)
                }

                if (tipoOrden != "COMPRA_PRODUCTO") {
                    val tokens = usuarioRepo.obtenerTokensPorDestino(destino)
                    tokens.forEach { enviarNotificacion(it, "Carga Modificada", "Se ha actualizado tu carga desde $origen.", "CARGA_NUEVA", finalOrderId) }
                }

                limpiarCantidades()
                _uiState.update { it.copy(isLoading = false, ordenCreadaExito = true, mostrarDialogoExito = true, editOrderId = null) }
                onSuccess(finalOrderId)
            } catch (e: Exception) { 
                _uiState.update { it.copy(isLoading = false, error = e.message) } 
            }
        }
    }

    fun confirmarCargaDirecta(origen: String, destino: String, productosSeleccionados: List<Plantilla_Producto>, cantidades: Map<String, Int>, onSuccess: () -> Unit) {
        if (_uiState.value.isLoading) return // 🔥 CANDADO: Evitar múltiples clics
        _uiState.update { it.copy(isLoading = true, loadingMessage = "Procesando carga directa...") }
        viewModelScope.launch {
            try {
                val user = usuarioRepo.obtenerUsuarioActual()
                val uid = user?.uid ?: ""
                val folio = "DIRECT_LOAD_${System.currentTimeMillis()}"
                productosSeleccionados.forEach { p ->
                    val cant = cantidades[p.id] ?: 0
                    val movimiento = com.gruposanangel.delivery.data.MovimientoInventarioEntity(
                        id = java.util.UUID.randomUUID().toString(),
                        productoId = p.id,
                        nombreProducto = p.nombre,
                        cantidad = cant,
                        tipo = "CARGA_INVENTARIO",
                        vendedorId = uid,
                        almacenNombre = destino,
                        clienteId = null,
                        timestamp = System.currentTimeMillis(),
                        referenciaId = folio,
                        sincronizado = false
                    )
                    inventarioRepo.registrarMovimientoCarga(movimiento, p.copy(cantidad = cant))
                }
                limpiarCantidades()
                _uiState.update { it.copy(isLoading = false, ordenCreadaExito = true, mostrarDialogoExito = true) }
                onSuccess()
            } catch (e: Exception) { _uiState.update { it.copy(isLoading = false, error = e.message) } }
        }
    }

    /**
     * Precarga silenciosamente el pronóstico (nivel ALTO por defecto) cuando se selecciona
     * un par válido Bodega -> Vendedor, para mostrar "Trae / Debe traer" en cada producto
     * de Pantalla_Cargas sin abrir el modal automáticamente.
     */
    private fun precargarPronosticoSiAplica() {
        val current = _uiState.value
        if (!current.puedeSugerirCargaRol) return
        if (current.origen == "Selecciona Origen" || current.origen == "Compra Producto") return
        val esVendedor = current.destino != "Selecciona Destino" &&
            (current.destino.startsWith("Vendedor") || current.destino in current.almacenesVendedores)
        if (!esVendedor) return

        val existente = current.pronosticoDestino
        if (existente != null &&
            existente.almacenOrigen.equals(current.origen, ignoreCase = true) &&
            existente.almacenDestino.equals(current.destino, ignoreCase = true)
        ) {
            return
        }

        val origenReq = current.origen
        val destinoReq = current.destino
        pronosticoBgJob?.cancel()
        pronosticoBgJob = viewModelScope.launch {
            _uiState.update { it.copy(isCargandoPronosticoBg = true) }
            try {
                val payload = hashMapOf<String, Any>(
                    "almacenOrigen" to origenReq,
                    "almacenDestino" to destinoReq,
                    "modo" to "AUTO",
                    "nivelCobertura" to "EXTRA"
                )
                val functions = FirebaseFunctions.getInstance("us-central1")
                val result = functions
                    .getHttpsCallable("generarSugerenciaCarga")
                    .withTimeout(60L, TimeUnit.SECONDS)
                    .call(payload)
                    .await()

                @Suppress("UNCHECKED_CAST")
                val map = result.getData() as? Map<String, Any?> ?: return@launch
                val parsed = parsearSugerenciaCarga(map)

                // Solo aplicar si el usuario sigue en el mismo origen/destino
                _uiState.update { st ->
                    if (st.origen == origenReq && st.destino == destinoReq) {
                        st.copy(isCargandoPronosticoBg = false, pronosticoDestino = parsed)
                    } else {
                        st.copy(isCargandoPronosticoBg = false)
                    }
                }
            } catch (e: Exception) {
                Log.w("MOV_VM", "Precarga silenciosa de pronóstico omitida: ${e.message}")
                _uiState.update { it.copy(isCargandoPronosticoBg = false) }
            }
        }
    }

    /**
     * Abre el modal de sugerencia al instante si ya existe el pronóstico precargado
     * para el origen y destino actuales; si no, lo solicita al servidor.
     */
    fun abrirSugerenciaCarga() {
        val current = _uiState.value
        val existente = current.pronosticoDestino
        if (existente != null &&
            existente.almacenOrigen.equals(current.origen, ignoreCase = true) &&
            existente.almacenDestino.equals(current.destino, ignoreCase = true)
        ) {
            _uiState.update { it.copy(sugerenciaCarga = existente, errorSugerencia = null) }
            return
        }
        solicitarSugerenciaCarga(nivelCobertura = "EXTRA")
    }

    /**
     * Solicita la sugerencia inteligente de carga en piezas al servidor en tiempo real.
     * Solo lee y sugiere: no modifica inventario ni crea ninguna orden hasta que el usuario confirme.
     */
    fun solicitarSugerenciaCarga(
        modo: String = "AUTO",
        fechaObjetivoIso: String? = null,
        rutaItinerarioOverride: String? = null,
        nivelCobertura: String = "EXTRA"
    ) {
        val current = _uiState.value
        if (current.isCargandoSugerencia) return
        if (current.origen == "Selecciona Origen" || current.origen == "Compra Producto") return
        if (!current.destino.startsWith("Vendedor") && current.destino !in current.almacenesVendedores) return

        pronosticoBgJob?.cancel()
        viewModelScope.launch {
            _uiState.update { it.copy(isCargandoSugerencia = true, isCargandoPronosticoBg = false, errorSugerencia = null) }
            try {
                val payload = hashMapOf<String, Any>(
                    "almacenOrigen" to current.origen,
                    "almacenDestino" to current.destino,
                    "modo" to modo,
                    "nivelCobertura" to nivelCobertura
                )
                if (!fechaObjetivoIso.isNullOrBlank()) {
                    payload["fechaObjetivoIso"] = fechaObjetivoIso
                }
                if (!rutaItinerarioOverride.isNullOrBlank()) {
                    payload["rutaItinerarioOverride"] = rutaItinerarioOverride
                }

                val functions = FirebaseFunctions.getInstance("us-central1")
                val result = functions
                    .getHttpsCallable("generarSugerenciaCarga")
                    .withTimeout(60L, TimeUnit.SECONDS)
                    .call(payload)
                    .await()

                @Suppress("UNCHECKED_CAST")
                val map = result.getData() as? Map<String, Any?>
                    ?: throw IllegalStateException("Respuesta vacía del servidor")

                val parsed = parsearSugerenciaCarga(map)
                _uiState.update {
                    it.copy(
                        isCargandoSugerencia = false,
                        sugerenciaCarga = parsed,
                        pronosticoDestino = parsed
                    )
                }
            } catch (e: Exception) {
                Log.e("MOV_VM", "Error solicitando sugerencia de carga", e)
                _uiState.update {
                    it.copy(
                        isCargandoSugerencia = false,
                        errorSugerencia = e.localizedMessage ?: e.message ?: "Error al calcular sugerencia"
                    )
                }
            }
        }
    }

    fun cerrarSugerenciaCarga() {
        _uiState.update { it.copy(sugerenciaCarga = null) }
    }

    fun limpiarErrorSugerencia() {
        _uiState.update { it.copy(errorSugerencia = null) }
    }

    /**
     * Rellena las cantidades de la orden con la sugerencia (editada o original).
     * Después de aplicarla, el usuario puede seguir modificando cualquier producto en Pantalla_Cargas.
     */
    fun aplicarSugerenciaACantidades(cantidadesElegidas: Map<String, Int>) {
        val stockDisp = _uiState.value.stockOrigen
        val ajustadas = mutableMapOf<String, Int>()
        cantidadesElegidas.forEach { (prodId, cant) ->
            if (cant > 0) {
                val maxDisp = stockDisp[prodId] ?: cant
                val finalCant = cant.coerceAtMost(maxDisp.coerceAtLeast(0))
                if (finalCant > 0) ajustadas[prodId] = finalCant
            }
        }
        _uiState.update {
            it.copy(
                cantidades = ajustadas,
                sugerenciaCarga = null
            )
        }
        guardarEstado()
    }

    @Suppress("UNCHECKED_CAST")
    private fun parsearSugerenciaCarga(m: Map<String, Any?>): SugerenciaCargaResultado {
        val prodsRaw = m["productos"] as? List<Map<String, Any?>> ?: emptyList()
        val productos = prodsRaw.map { p ->
            SugerenciaCargaProducto(
                productoId = p["productoId"] as? String ?: "",
                nombre = p["nombre"] as? String ?: "Producto",
                marca = p["marca"] as? String ?: "Delisa",
                categoria = p["categoria"] as? String ?: "General",
                precio = (p["precio"] as? Number)?.toDouble() ?: 0.0,
                imagenUrl = p["imagenUrl"] as? String ?: "",
                claseAbc = p["claseAbc"] as? String ?: "C",
                esIntroduccion = p["esIntroduccion"] as? Boolean ?: false,
                clientesEsperados = (p["clientesEsperados"] as? Number)?.toInt() ?: 0,
                demandaEsperada = (p["demandaEsperada"] as? Number)?.toDouble() ?: 0.0,
                colchonPiezas = (p["colchonPiezas"] as? Number)?.toInt() ?: 0,
                stockObjetivo = (p["stockObjetivo"] as? Number)?.toInt() ?: 0,
                stockCamionetaActual = (p["stockCamionetaActual"] as? Number)?.toInt() ?: 0,
                ventaPendienteHoy = (p["ventaPendienteHoy"] as? Number)?.toInt() ?: 0,
                stockRemanenteEst = (p["stockRemanenteEst"] as? Number)?.toInt() ?: 0,
                stockBodega = (p["stockBodega"] as? Number)?.toInt() ?: 0,
                necesarioBruto = (p["necesarioBruto"] as? Number)?.toInt() ?: 0,
                cantidadSugerida = (p["cantidadSugerida"] as? Number)?.toInt() ?: 0,
                faltanteBodega = (p["faltanteBodega"] as? Number)?.toInt() ?: 0
            )
        }

        val pronosticoRaw = m["pronosticoPorSku"] as? Map<String, Any?> ?: emptyMap()
        val pronosticoPorSku = buildMap {
            pronosticoRaw.forEach { (prodId, rawVal) ->
                val d = rawVal as? Map<String, Any?> ?: return@forEach
                put(
                    prodId,
                    PronosticoSkuCarga(
                        stockObjetivo = (d["stockObjetivo"] as? Number)?.toInt() ?: 0,
                        demandaEsperada = (d["demandaEsperada"] as? Number)?.toDouble() ?: 0.0,
                        colchonPiezas = (d["colchonPiezas"] as? Number)?.toInt() ?: 0,
                        stockCamionetaActual = (d["stockCamionetaActual"] as? Number)?.toInt() ?: 0,
                        ventaPendienteHoy = (d["ventaPendienteHoy"] as? Number)?.toInt() ?: 0,
                        stockRemanenteEst = (d["stockRemanenteEst"] as? Number)?.toInt() ?: 0,
                        necesarioBruto = (d["necesarioBruto"] as? Number)?.toInt() ?: 0,
                        cantidadSugerida = (d["cantidadSugerida"] as? Number)?.toInt() ?: 0,
                        claseAbc = d["claseAbc"] as? String ?: "C",
                        esIntroduccion = d["esIntroduccion"] as? Boolean ?: false
                    )
                )
            }
            // Fallback por si el backend anterior aún no envía pronosticoPorSku
            if (isEmpty()) {
                productos.forEach { p ->
                    put(
                        p.productoId,
                        PronosticoSkuCarga(
                            stockObjetivo = p.stockObjetivo,
                            demandaEsperada = p.demandaEsperada,
                            colchonPiezas = p.colchonPiezas,
                            stockCamionetaActual = p.stockCamionetaActual,
                            ventaPendienteHoy = p.ventaPendienteHoy,
                            stockRemanenteEst = p.stockRemanenteEst,
                            necesarioBruto = p.necesarioBruto,
                            cantidadSugerida = p.cantidadSugerida,
                            claseAbc = p.claseAbc,
                            esIntroduccion = p.esIntroduccion
                        )
                    )
                }
            }
        }

        val rutasEspejoList = (m["rutasEspejoDisponibles"] as? List<*>)
            ?.filterIsInstance<String>()
            ?: emptyList()

        return SugerenciaCargaResultado(
            almacenOrigen = m["almacenOrigen"] as? String ?: "",
            almacenDestino = m["almacenDestino"] as? String ?: "",
            rutaId = m["rutaId"] as? String ?: "",
            rutaNombre = m["rutaNombre"] as? String ?: "",
            esRutaEspejo = m["esRutaEspejo"] as? Boolean ?: false,
            rutaItinerarioNombre = m["rutaItinerarioNombre"] as? String ?: "",
            rutaItinerarioActivaHoy = m["rutaItinerarioActivaHoy"] as? String ?: "",
            rutasEspejoDisponibles = rutasEspejoList,
            tieneProductosIntroduccion = m["tieneProductosIntroduccion"] as? Boolean ?: false,
            vendedorUid = m["vendedorUid"] as? String ?: "",
            vendedorNombre = m["vendedorNombre"] as? String ?: "",
            hoyIso = m["hoyIso"] as? String ?: "",
            fechaObjetivoIso = m["fechaObjetivoIso"] as? String ?: "",
            diaObjetivoCorto = m["diaObjetivoCorto"] as? String ?: "",
            diaObjetivoLargo = m["diaObjetivoLargo"] as? String ?: "",
            cicloObjetivo = m["cicloObjetivo"] as? String ?: "A",
            clientesObjetivoCount = (m["clientesObjetivoCount"] as? Number)?.toInt() ?: 0,
            clientesNuevosObjetivoCount = (m["clientesNuevosObjetivoCount"] as? Number)?.toInt() ?: 0,
            modoAplicado = m["modoAplicado"] as? String ?: "EN_RUTA",
            nivelCobertura = m["nivelCobertura"] as? String ?: "EXTRA",
            factorMercadoAplicado = (m["factorMercadoAplicado"] as? Number)?.toDouble() ?: 1.0,
            estadoSenal = m["estadoSenal"] as? String ?: "EN_LINEA",
            mensajeSenal = m["mensajeSenal"] as? String ?: "",
            minutosSinSenal = (m["minutosSinSenal"] as? Number)?.toInt() ?: -1,
            clientesHoyTotal = (m["clientesHoyTotal"] as? Number)?.toInt() ?: 0,
            clientesHoySincronizados = (m["clientesHoySincronizados"] as? Number)?.toInt() ?: 0,
            clientesHoyPendientes = (m["clientesHoyPendientes"] as? Number)?.toInt() ?: 0,
            ventasHoyCount = (m["ventasHoyCount"] as? Number)?.toInt() ?: 0,
            ordenesPendientesCount = (m["ordenesPendientesCount"] as? Number)?.toInt() ?: 0,
            totalPiezasSugeridas = (m["totalPiezasSugeridas"] as? Number)?.toInt() ?: 0,
            totalMontoSugerido = (m["totalMontoSugerido"] as? Number)?.toDouble() ?: 0.0,
            totalSkusFaltanteBodega = (m["totalSkusFaltanteBodega"] as? Number)?.toInt() ?: 0,
            skusCubiertosPorStockCount = (m["skusCubiertosPorStockCount"] as? Number)?.toInt() ?: 0,
            generadoEnMs = (m["generadoEnMs"] as? Number)?.toLong() ?: System.currentTimeMillis(),
            productos = productos,
            pronosticoPorSku = pronosticoPorSku
        )
    }
}

class MovimientosViewModelFactory(private val inventarioRepo: RepositoryInventario, private val usuarioRepo: RepositoryUsuario, context: android.content.Context) : ViewModelProvider.Factory {
    private val appContext = context.applicationContext
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val prefs = appContext.getSharedPreferences("movimientos_prefs", android.content.Context.MODE_PRIVATE)
        return MovimientosViewModel(inventarioRepo, usuarioRepo, prefs) as T
    }
}
