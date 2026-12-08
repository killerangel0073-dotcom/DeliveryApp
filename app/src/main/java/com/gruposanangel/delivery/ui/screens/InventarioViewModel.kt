package com.gruposanangel.delivery.ui.screens

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.gruposanangel.delivery.RepositoryUsuario
import com.gruposanangel.delivery.data.RepositoryInventario
import com.gruposanangel.delivery.data.ProductoEntity
import com.gruposanangel.delivery.model.Plantilla_Producto
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.UUID

data class InventarioUiState(
    val isLoading: Boolean = true,
    val rutaAsignada: String? = null,
    val productos: List<Plantilla_Producto> = emptyList(),
    val productosDanados: List<Plantilla_Producto> = emptyList(),
    val totalPiezas: Int = 0,
    val valorTotal: Double = 0.0,
    val notificaciones: List<Notificacion> = emptyList(),
    val error: String? = null,
    val puestoTrabajo: String? = null,
    val isAdmin: Boolean = false,
    val listaAlmacenes: List<String> = emptyList(),
    val almacenSeleccionado: String? = null,
    val esVistaGlobal: Boolean = false,
    
    // 🔥 PERFILES DE INVENTARIO (ESPEJO DE VENTAS)
    val perfilesDisponibles: List<com.gruposanangel.delivery.data.PerfilVenta> = emptyList(),
    val perfilSeleccionado: com.gruposanangel.delivery.data.PerfilVenta? = null
)

class InventarioViewModel(
    private val inventarioRepo: RepositoryInventario,
    private val usuarioRepo: RepositoryUsuario
) : ViewModel() {

    companion object {
        const val PERFIL_ALL_ID = "ALL"
        const val PERFIL_OTRAS_ID = "OTRAS_LINEAS"
    }

    private val _uiState = MutableStateFlow(InventarioUiState())
    val uiState: StateFlow<InventarioUiState> = _uiState.asStateFlow()

    private val db = FirebaseFirestore.getInstance()
    private var notificationsListener: ListenerRegistration? = null
    private var selectedWarehouseListener: ListenerRegistration? = null 
    
    // 🔥 CACHÉ REACTIVO DEL CATÁLOGO (Room)
    private val _catalogo = MutableStateFlow<Map<String, ProductoEntity>>(emptyMap())
    
    // 🔥 ESTADO DE STOCK REMOTO (Para combinar con catálogo)
    private val _stockRemoto = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val _stockDanadoRemoto = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val _impactoDanadoLocal = MutableStateFlow<Map<String, Int>>(emptyMap())

    // 🔥 PERFILES ASIGNADOS REALES DEL DUEÑO DEL ALMACÉN ACTUAL (sin TODO ni OTRAS)
    private val _perfilesAsignados = MutableStateFlow<List<com.gruposanangel.delivery.data.PerfilVenta>>(emptyList())
    // 🔥 PERFIL ELEGIDO EXPLÍCITAMENTE POR EL USUARIO (null = auto-seleccionar el primero disponible)
    private val _perfilElegidoId = MutableStateFlow<String?>(null)
    private var perfilesUsuarioActual: List<com.gruposanangel.delivery.data.PerfilVenta> = emptyList()
    private var perfilesAuditoriaJob: Job? = null

    private var selectedDanadoListener: ListenerRegistration? = null

    private val formatoFecha = SimpleDateFormat(
        "EEEE, dd 'de' MMMM 'de' yyyy, hh:mm a", 
        Locale("es", "MX")
    )

    init {
        // 1. Observar Catálogo Local (Single Source of Truth para Metadatos)
        inventarioRepo.obtenerProductosLocal()
            .onEach { entities ->
                _catalogo.value = entities.associateBy { it.productoId }
            }
            .launchIn(viewModelScope)

        // 2. Combinar Catálogo + Stock (Remoto o Local) + Perfiles asignados + Selección
        combine(
            _catalogo,
            _stockRemoto,
            _stockDanadoRemoto,
            _impactoDanadoLocal,
            inventarioRepo.obtenerProductosLocal(), // Para stock local de vendedores
            _perfilesAsignados,
            _perfilElegidoId,
            _uiState.map { it.almacenSeleccionado }.distinctUntilChanged(),
            _uiState.map { it.esVistaGlobal }.distinctUntilChanged()
        ) { args: Array<Any?> ->
            @Suppress("UNCHECKED_CAST")
            val catalogo = args[0] as Map<String, ProductoEntity>
            @Suppress("UNCHECKED_CAST")
            val stockRemoto = args[1] as Map<String, Int>
            @Suppress("UNCHECKED_CAST")
            val stockDanadoRemoto = args[2] as Map<String, Int>
            @Suppress("UNCHECKED_CAST")
            val impactoLocal = args[3] as Map<String, Int>
            @Suppress("UNCHECKED_CAST")
            val stockLocal = args[4] as List<ProductoEntity>
            @Suppress("UNCHECKED_CAST")
            val perfilesAsignados = args[5] as List<com.gruposanangel.delivery.data.PerfilVenta>
            val perfilElegidoId = args[6] as? String
            val almacenActual = args[7] as? String
            val esGlobal = args[8] as Boolean

            if (almacenActual == null) return@combine

            val isAdmin = _uiState.value.isAdmin
            
            // --- 1. STOCK COMPLETO DEL ALMACÉN (Sin filtrar por línea para detectar stock residual) ---
            val todosBuenos = if (esGlobal || (isAdmin && almacenActual != _uiState.value.rutaAsignada)) {
                stockRemoto.mapNotNull { (prodId, cant) ->
                    val info = catalogo[prodId] ?: return@mapNotNull null
                    if (almacenActual != "Almacen Huasteca" && !esGlobal && cant <= 0) return@mapNotNull null
                    Plantilla_Producto(
                        id = prodId, nombre = info.nombre, precio = info.precio, cantidad = cant,
                        imagenUrl = info.imagenUrl ?: "", marca = info.marca, categoria = info.categoria
                    )
                }
            } else {
                stockLocal
                    .filter { it.id.contains(almacenActual) }
                    .filter { 
                        val esHuasteca = almacenActual == "Almacen Huasteca"
                        if (esHuasteca) true else it.cantidadDisponible > 0
                    }
                    .map { entity ->
                        Plantilla_Producto(
                            id = entity.id, nombre = entity.nombre, precio = entity.precio,
                            cantidad = entity.cantidadDisponible, imagenUrl = entity.imagenUrl ?: "",
                            marca = entity.marca, categoria = entity.categoria
                        )
                    }
            }

            val todosDanados = if (esGlobal) emptyList() else {
                val combinedDanado = stockDanadoRemoto.toMutableMap()
                impactoLocal.forEach { (id, cant) ->
                    combinedDanado[id] = (combinedDanado[id] ?: 0) + cant
                }

                combinedDanado.mapNotNull { (prodId, cant) ->
                    val info = catalogo[prodId] ?: return@mapNotNull null
                    if (almacenActual != "Almacen Huasteca" && cant <= 0) return@mapNotNull null
                    Plantilla_Producto(
                        id = prodId, nombre = info.nombre, precio = info.precio, cantidad = cant,
                        imagenUrl = info.imagenUrl ?: "", marca = info.marca, categoria = info.categoria
                    )
                }
            }

            // --- 2. DETECTAR PRODUCTOS EN STOCK DE LÍNEAS YA NO ASIGNADAS ---
            val tieneProductosOtrasLineas = if (esGlobal || perfilesAsignados.isEmpty()) {
                false
            } else {
                (todosBuenos + todosDanados)
                    .filter { it.cantidad > 0 }
                    .any { prod ->
                        perfilesAsignados.none { asignado ->
                            cumplePerfil(prod.marca, prod.categoria, asignado)
                        }
                    }
            }

            // --- 3. CONSTRUIR SELECTORES DINÁMICOS ---
            // Si solo tiene 1 línea asignada y NO tiene stock de otra línea: mostrar únicamente esa línea (sin TODO).
            // Si tiene stock de otra línea que ya le quitaron: mostrar [TODO | <líneas> | OTRAS] para que siga viéndolo.
            val perfilTodo = com.gruposanangel.delivery.data.PerfilVenta(PERFIL_ALL_ID, "TODO", emptyList())
            val perfilOtras = com.gruposanangel.delivery.data.PerfilVenta(PERFIL_OTRAS_ID, "OTRAS", emptyList())

            val perfilesDisponibles = when {
                esGlobal || perfilesAsignados.isEmpty() -> listOf(perfilTodo)
                perfilesAsignados.size == 1 && !tieneProductosOtrasLineas -> perfilesAsignados
                else -> buildList {
                    add(perfilTodo)
                    addAll(perfilesAsignados)
                    if (tieneProductosOtrasLineas) add(perfilOtras)
                }
            }

            val perfilActivo = perfilElegidoId
                ?.let { id -> perfilesDisponibles.find { it.id == id } }
                ?: perfilesDisponibles.first()

            // --- 4. FILTRAR PRODUCTOS SEGÚN EL SELECTOR ACTIVO ---
            val productosFinales = todosBuenos.filter { prod ->
                coincideConPerfilSeleccionado(prod.marca, prod.categoria, perfilActivo, perfilesAsignados)
            }
            val danadosFinales = todosDanados.filter { prod ->
                coincideConPerfilSeleccionado(prod.marca, prod.categoria, perfilActivo, perfilesAsignados)
            }

            val ordenados = productosFinales.sortedWith(compareBy({ it.categoria }, { it.nombre }))
            val totalPiezas = ordenados.sumOf { it.cantidad }
            val valorTotal = ordenados.sumOf { it.cantidad * it.precio }

            _uiState.update { it.copy(
                productos = ordenados,
                productosDanados = danadosFinales.sortedWith(compareBy({ it.categoria }, { it.nombre })),
                totalPiezas = totalPiezas,
                valorTotal = valorTotal,
                perfilesDisponibles = perfilesDisponibles,
                perfilSeleccionado = perfilActivo,
                isLoading = false 
            ) }
        }.launchIn(viewModelScope)

        usuarioRepo.getUsuarioActual()
            .onEach { usuario ->
                if (usuario != null) {
                    val p = usuario.puestoTrabajo?.trim() ?: ""
                    val adminRoles = listOf("CEO", "GERENTE GENERAL", "ENCARGADO ALMACEN", "AUXILIAR DE ALMACEN", "SUPERVISOR")
                    val esAdmin = p.uppercase() in adminRoles
                    val esAlmacenRol = p.uppercase().contains("ALMACEN") || p.uppercase().contains("BODEGA")
                    val esDirectivo = p.uppercase() == "CEO" || p.uppercase() == "GERENTE GENERAL"
                    
                    val nombreAlmacen = usuario.ultimoAlmacenNombre
                    val perfilesUsuario = parsearPerfilesJson(usuario.perfilesVentaJson)
                    perfilesUsuarioActual = perfilesUsuario

                    val stateActual = _uiState.value
                    // 🛡️ REGLA DE ORO: BLOQUEO DE PERFILES PARA AUDITORÍA ADMIN
                    // Si el Admin está viendo una unidad externa, CONGELAMOS los perfiles para no borrar los del vendedor
                    val esAuditoriaExterna = esAdmin && !stateActual.almacenSeleccionado.isNullOrBlank() && 
                                           stateActual.almacenSeleccionado != "VISTA GLOBAL" && 
                                           stateActual.almacenSeleccionado != nombreAlmacen

                    if (!esAuditoriaExterna && !stateActual.esVistaGlobal) {
                        _perfilesAsignados.value = perfilesUsuario
                    }

                    _uiState.update { state ->
                        state.copy(
                            puestoTrabajo = usuario.puestoTrabajo,
                            rutaAsignada = nombreAlmacen,
                            isAdmin = esAdmin,
                            isLoading = if (state.almacenSeleccionado == null) true else state.isLoading
                        )
                    }
                    
                    if (esAdmin) {
                        cargarListaAlmacenes()
                    }
                    
                    // 🔥 MEJORA DE PERSISTENCIA: Solo auto-seleccionar si no hay nada en memoria
                    if (_uiState.value.almacenSeleccionado == null) {
                        if (esDirectivo) {
                            activarVistaGlobal()
                        } else if (esAlmacenRol) {
                            seleccionarAlmacen(nombreAlmacen ?: "Almacen Huasteca")
                        } else if (!nombreAlmacen.isNullOrEmpty()) {
                            seleccionarAlmacen(nombreAlmacen)
                            escucharNotificaciones(nombreAlmacen)
                            observarMovimientosLocales(nombreAlmacen, usuario.uid)
                        }
                    }
                }
            }
            .launchIn(viewModelScope)

        viewModelScope.launch {
            val uid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
            if (uid != null) {
                inventarioRepo.descargarProductosFirebase(uid)
            }
        }

    }

    private fun parsearPerfilesJson(json: String?): List<com.gruposanangel.delivery.data.PerfilVenta> {
        if (json.isNullOrBlank()) return emptyList()
        val resultado = mutableListOf<com.gruposanangel.delivery.data.PerfilVenta>()
        try {
            val array = org.json.JSONArray(json)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val filtrosArr = obj.getJSONArray("filtros")
                val filtros = mutableListOf<com.gruposanangel.delivery.data.FiltroPerfil>()
                for (j in 0 until filtrosArr.length()) {
                    val fObj = filtrosArr.getJSONObject(j)
                    val catsArr = fObj.optJSONArray("categorias")
                    val cats = if (catsArr != null) (0 until catsArr.length()).map { catsArr.getString(it) } else emptyList()
                    filtros.add(com.gruposanangel.delivery.data.FiltroPerfil(fObj.getString("marca"), cats))
                }
                val id = obj.getString("id")
                val nombre = obj.getString("nombre")
                if (nombre.isNotBlank() && resultado.none { it.id == id }) {
                    resultado.add(com.gruposanangel.delivery.data.PerfilVenta(id, nombre, filtros))
                }
            }
        } catch (e: Exception) {
            Log.e("InventarioVM", "Error parseando perfiles", e)
        }
        return resultado
    }

    private fun coincideConPerfilSeleccionado(
        marca: String,
        categoria: String,
        perfilActivo: com.gruposanangel.delivery.data.PerfilVenta?,
        perfilesAsignados: List<com.gruposanangel.delivery.data.PerfilVenta>
    ): Boolean {
        if (perfilActivo == null || perfilActivo.id == PERFIL_ALL_ID) return true
        if (perfilActivo.id == PERFIL_OTRAS_ID) {
            return perfilesAsignados.none { asignado -> cumplePerfil(marca, categoria, asignado) }
        }
        return cumplePerfil(marca, categoria, perfilActivo)
    }

    private fun cumplePerfil(marca: String, categoria: String, perfil: com.gruposanangel.delivery.data.PerfilVenta?): Boolean {
        if (perfil == null || perfil.id == PERFIL_ALL_ID) return true
        return perfil.filtros.any { filtro ->
            val marcaMatch = filtro.marca.isBlank() || marca.trim().equals(filtro.marca.trim(), ignoreCase = true)
            val categoriaMatch = if (filtro.categorias.isNotEmpty()) {
                filtro.categorias.any { it.trim().equals(categoria.trim(), ignoreCase = true) }
            } else true
            marcaMatch && categoriaMatch
        }
    }

    fun seleccionarPerfil(perfil: com.gruposanangel.delivery.data.PerfilVenta) {
        _perfilElegidoId.value = perfil.id
        _uiState.update { it.copy(perfilSeleccionado = perfil) }
    }

    private fun observarMovimientosLocales(almacen: String, vendedorId: String) {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0)
        val inicioHoy = cal.timeInMillis

        inventarioRepo.obtenerMovimientosDesdeFlow(vendedorId, inicioHoy)
            .onEach { movimientos ->
                val mapaImpacto = mutableMapOf<String, Int>()
                movimientos.forEach { m ->
                    if (m.almacenNombre == almacen && (m.tipo == "ENTRADA_MALO_DEVOLUCION" || m.tipo == "DEVOLUCION_DANIADO")) {
                        val baseId = m.productoId
                        mapaImpacto[baseId] = (mapaImpacto[baseId] ?: 0) + m.cantidad
                    }
                }
                _impactoDanadoLocal.value = mapaImpacto
            }
            .launchIn(viewModelScope)
    }

    private fun cargarListaAlmacenes() {
        viewModelScope.launch {
            val result = inventarioRepo.obtenerAlmacenesParaCargas()
            if (!result.exito) return@launch

            val bodegas = result.bodegas.toMutableList()
            if (bodegas.none { it.equals("Almacen Huasteca", ignoreCase = true) }) {
                bodegas.add(0, "Almacen Huasteca")
            }

            val lista = (bodegas + result.almacenesVendedores)
                .filter { it != "Compra Producto" }
                .distinct()
                .sortedWith(
                    compareBy<String> { !it.equals("Almacen Huasteca", ignoreCase = true) }
                        .thenBy { it in result.almacenesVendedores }
                        .thenBy { it.lowercase() }
                )

            _uiState.update { it.copy(listaAlmacenes = lista) }
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun sobreescribirAdmin(esAdmin: Boolean) {
        _uiState.update { it.copy(isAdmin = esAdmin) }
        if (esAdmin) {
            cargarListaAlmacenes()
        } else {
            // Si deja de ser admin (Modo Ruta), forzar su almacén actual y sus perfiles asignados
            perfilesAuditoriaJob?.cancel()
            _perfilElegidoId.value = null
            viewModelScope.launch {
                val user = usuarioRepo.obtenerUsuarioActual()
                val perfilesPropios = parsearPerfilesJson(user?.perfilesVentaJson)
                perfilesUsuarioActual = perfilesPropios
                _perfilesAsignados.value = perfilesPropios
                val alm = user?.ultimoAlmacenNombre ?: ""
                if (alm.isNotEmpty()) {
                    seleccionarAlmacen(alm)
                }
            }
        }
    }

    fun seleccionarAlmacen(almacen: String) {
        selectedWarehouseListener?.remove() 
        selectedDanadoListener?.remove()
        perfilesAuditoriaJob?.cancel()
        _perfilElegidoId.value = null
        
        _uiState.update { it.copy(isLoading = true, almacenSeleccionado = almacen, esVistaGlobal = false) }

        if (_uiState.value.isAdmin) {
            _stockRemoto.value = emptyMap()
            _stockDanadoRemoto.value = emptyMap()
            _perfilesAsignados.value = if (almacen == _uiState.value.rutaAsignada) perfilesUsuarioActual else emptyList()

            perfilesAuditoriaJob = viewModelScope.launch {
                try {
                    Log.d("InventarioVM", "Iniciando búsqueda de perfiles para auditoría en: $almacen")
                    val perfiles = mutableListOf<com.gruposanangel.delivery.data.PerfilVenta>()

                    val destinoLimpio = almacen.replace("Vendedor ", "").trim()
                    var userDoc: com.google.firebase.firestore.DocumentSnapshot? = null

                    // 1. Intentar por Rutas (como en FirebaseDataSource)
                    val rutasSnap = db.collection("rutas").get().await()
                    for (doc in rutasSnap.documents) {
                        val nom = doc.getString("nombre") ?: ""
                        val almRef = doc.getDocumentReference("almacenAsignado")
                        if (nom.contains(destinoLimpio, true) || (almRef != null && almRef.id.contains(destinoLimpio, true))) {
                            val vendRef = doc.getDocumentReference("vendedorAsignado")
                            if (vendRef != null) {
                                userDoc = vendRef.get().await()
                                break
                            }
                        }
                    }

                    // 2. Fallback: Buscar por nombre en usuarios
                    if (userDoc == null || !userDoc.exists()) {
                        val usersSnap = db.collection("users").whereEqualTo("activo", true).get().await()
                        userDoc = usersSnap.documents.find { 
                            (it.getString("nombre") ?: "").contains(destinoLimpio, true) ||
                            (it.getString("ultimoAlmacenNombre") ?: "").contains(almacen, true)
                        }
                    }

                    if (userDoc != null && userDoc.exists()) {
                        Log.d("InventarioVM", "Dueño encontrado para perfiles: ${userDoc.getString("nombre")}")
                        
                        @Suppress("UNCHECKED_CAST")
                        val arrayRaw = userDoc.get("perfilesVenta") as? List<Map<String, Any>>
                        val json = userDoc.getString("perfilesVentaJson") 

                        if (!arrayRaw.isNullOrEmpty()) {
                            arrayRaw.forEach { pMap ->
                                val id = pMap["id"] as? String ?: UUID.randomUUID().toString()
                                val nom = pMap["nombre"] as? String ?: ""
                                @Suppress("UNCHECKED_CAST")
                                val fRaw = pMap["filtros"] as? List<Map<String, Any>>
                                val filts = fRaw?.map { f ->
                                    val m = f["marca"] as? String ?: ""
                                    val c = (f["categorias"] as? List<*>)?.mapNotNull { it.toString() } ?: emptyList()
                                    com.gruposanangel.delivery.data.FiltroPerfil(m, c)
                                } ?: emptyList()
                                if (nom.isNotEmpty() && perfiles.none { it.id == id }) {
                                    perfiles.add(com.gruposanangel.delivery.data.PerfilVenta(id, nom, filts))
                                }
                            }
                        } else if (!json.isNullOrBlank()) {
                            perfiles.addAll(parsearPerfilesJson(json))
                        }
                    }
                    
                    Log.d("InventarioVM", "Perfiles asignados cargados para auditoría ($almacen): ${perfiles.size}")
                    if (_uiState.value.almacenSeleccionado == almacen && !_uiState.value.esVistaGlobal) {
                        _perfilesAsignados.value = perfiles
                    }
                } catch (e: Exception) { Log.e("InventarioVM", "Error auditoría perfiles", e) }
            }
        }

        selectedWarehouseListener = db.collection("inventarioStock")
            .whereEqualTo("almacenNombre", almacen)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    _uiState.update { it.copy(isLoading = false, error = error.message) }
                    return@addSnapshotListener
                }
                procesarStockSnapshot(snapshot, almacen)
            }

        // 🔥 Listener para Dañados (Reactivo)
        selectedDanadoListener = db.collection("inventarioDanado")
            .whereEqualTo("almacenNombre", almacen)
            .addSnapshotListener { snapshot, error ->
                if (error != null) return@addSnapshotListener
                val stockMap = snapshot?.documents?.associate { 
                    (it.getString("productoId") ?: it.id.substringBeforeLast("_")) to (it.getLong("cantidad")?.toInt() ?: 0)
                } ?: emptyMap()
                _stockDanadoRemoto.value = stockMap
            }

        escucharNotificaciones(almacen)
    }

    private fun procesarStockSnapshot(snapshot: com.google.firebase.firestore.QuerySnapshot?, almacen: String) {
        val stockMap = snapshot?.documents?.associate { 
            (it.getString("productoId") ?: it.id.substringBeforeLast("_Vendedor").substringBeforeLast("_Almacen").substringBeforeLast("_")) to (it.getLong("cantidad")?.toInt() ?: 0)
        } ?: emptyMap()
        
        _stockRemoto.value = stockMap
    }

    fun activarVistaGlobal() {
        perfilesAuditoriaJob?.cancel()
        _perfilesAsignados.value = emptyList()
        _perfilElegidoId.value = null
        val todoPerfil = com.gruposanangel.delivery.data.PerfilVenta(PERFIL_ALL_ID, "TODO", emptyList())
        _uiState.update { it.copy(
            isLoading = true, 
            esVistaGlobal = true, 
            almacenSeleccionado = "VISTA GLOBAL",
            perfilesDisponibles = listOf(todoPerfil),
            perfilSeleccionado = todoPerfil
        ) }
        viewModelScope.launch {
            try {
                val globalStock = inventarioRepo.obtenerStockGlobal()
                _stockRemoto.value = globalStock
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false, error = e.message) }
            }
        }
    }

    private fun escucharNotificaciones(nombreAlmacen: String) {
        notificationsListener?.remove()

        val calLimite = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, -15)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val hace15DiasMillis = calLimite.timeInMillis
        val hace15DiasTs = com.google.firebase.Timestamp(calLimite.time)

        notificationsListener = db.collection("ordenesTransferencia")
            .whereEqualTo("destino", nombreAlmacen)
            .whereGreaterThanOrEqualTo("timestamp", hace15DiasTs)
            .orderBy("timestamp", Query.Direction.DESCENDING)
            .addSnapshotListener { snapshots, error ->
                if (error != null) return@addSnapshotListener
                
                val nuevas = snapshots?.documents?.mapNotNull { doc ->
                    val fecha = doc.getTimestamp("timestamp")?.toDate()
                    val estaEnUltimos15Dias = fecha != null && fecha.time >= hace15DiasMillis
                    if (doc.getString("estado") == "PENDIENTE" && estaEnUltimos15Dias) {
                        Notificacion(
                            id = doc.id,
                            titulo = "Carga de Almacén",
                            mensaje = "Nueva carga pendiente",
                            fecha = formatoFecha.format(fecha),
                            esCarga = true,
                            aceptada = false
                        )
                    } else null
                } ?: emptyList()
                
                _uiState.update { it.copy(notificaciones = nuevas) }
            }
    }

    override fun onCleared() {
        super.onCleared()
        notificationsListener?.remove()
        selectedWarehouseListener?.remove()
        selectedDanadoListener?.remove()
    }
}

class InventarioViewModelFactory(
    private val inventarioRepo: RepositoryInventario,
    private val usuarioRepo: RepositoryUsuario
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return InventarioViewModel(inventarioRepo, usuarioRepo) as T
    }
}
