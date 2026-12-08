package com.gruposanangel.delivery.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.DocumentReference
import com.gruposanangel.delivery.data.RutaEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

data class AlmacenEntity(
    val id: String,
    val nombre: String,
    val tipo: String? = null,
    val activo: Boolean = true
)

data class AlmacenUiState(
    val almacenes: List<AlmacenEntity> = emptyList(),
    val rutas: List<RutaEntity> = emptyList(),
    val rutaToAlmacen: Map<String, String> = emptyMap(),
    val rutaToClientesId: Map<String, String> = emptyMap(), // 🔥 Nuevo: Mapeo para UI sin cambiar Room
    val tiposDisponibles: List<String> = listOf("ALMACEN VEHICULAR", "BODEGA_REGIONAL"),
    val isLoading: Boolean = true,
    val error: String? = null
)

class AlmacenViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(AlmacenUiState())
    val uiState: StateFlow<AlmacenUiState> = _uiState.asStateFlow()

    private val db = FirebaseFirestore.getInstance()

    init {
        cargarTodo()
    }

    fun cargarTodo() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                // 1. Cargar Almacenes
                val snapshotAlm = db.collection("almacenes").get().await()
                val listaAlm = snapshotAlm.documents.map { doc ->
                    AlmacenEntity(
                        id = doc.id,
                        nombre = doc.getString("nombre") ?: doc.id,
                        tipo = doc.getString("tipo"),
                        activo = doc.getBoolean("activo") ?: true
                    )
                }.sortedBy { it.nombre }

                // 2. Cargar Rutas
                val snapshotRutas = db.collection("rutas").get().await()
                val mapaRutaAlmacen = mutableMapOf<String, String>()
                val mapaRutaClientes = mutableMapOf<String, String>()
                
                val listaRutas = snapshotRutas.documents.map { doc ->
                    val almRef = doc.get("almacenAsignado") as? DocumentReference
                    if (almRef != null) {
                        mapaRutaAlmacen[doc.id] = almRef.id
                    }
                    
                    doc.getString("rutaClientesId")?.let { 
                        mapaRutaClientes[doc.id] = it 
                    }
                    
                    RutaEntity(
                        id = doc.id,
                        nombre = doc.getString("nombre") ?: doc.id,
                        diasVisita = doc.getString("diasVisita") ?: "",
                        frecuencia = doc.getString("frecuencia") ?: "Semanal",
                        activo = doc.getBoolean("activo") ?: true
                    )
                }.sortedBy { it.nombre }

                _uiState.update { it.copy(
                    almacenes = listaAlm, 
                    rutas = listaRutas,
                    rutaToAlmacen = mapaRutaAlmacen,
                    rutaToClientesId = mapaRutaClientes,
                    isLoading = false 
                ) }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false, error = e.message) }
            }
        }
    }

    fun cargarAlmacenes() { cargarTodo() }

    fun crearAlmacen(nombre: String, tipo: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            try {
                val data = mapOf(
                    "nombre" to nombre,
                    "tipo" to tipo,
                    "activo" to true,
                    "createdAt" to com.google.firebase.Timestamp.now()
                )
                db.collection("almacenes").document(nombre).set(data).await()
                cargarTodo()
                onSuccess()
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun eliminarAlmacen(nombre: String) {
        viewModelScope.launch {
            try {
                db.collection("almacenes").document(nombre).delete().await()
                cargarTodo()
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun crearRuta(nombre: String, almacenId: String, rutaClientesId: String? = null, onSuccess: () -> Unit) {
        viewModelScope.launch {
            try {
                val rutaRef = db.collection("rutas").document(nombre)
                val almacenRef = db.collection("almacenes").document(almacenId)
                
                val data = mutableMapOf(
                    "nombre" to nombre,
                    "almacenAsignado" to almacenRef,
                    "activo" to true,
                    "frecuencia" to "Semanal",
                    "diasVisita" to "Lunes,Martes,Miercoles,Jueves,Viernes,Sabado"
                )
                
                if (!rutaClientesId.isNullOrBlank()) {
                    data["rutaClientesId"] = rutaClientesId
                }
                
                rutaRef.set(data).await()
                cargarTodo()
                onSuccess()
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun eliminarRuta(rutaId: String) {
        viewModelScope.launch {
            try {
                db.collection("rutas").document(rutaId).delete().await()
                cargarTodo()
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun editarRuta(idOriginal: String, nuevoNombre: String, nuevoAlmacenId: String, nuevaReferenciaClientes: String?, onSuccess: () -> Unit) {
        viewModelScope.launch {
            try {
                val almacenRef = db.collection("almacenes").document(nuevoAlmacenId)
                val refClientes = if (nuevaReferenciaClientes.isNullOrBlank()) null else nuevaReferenciaClientes
                
                if (idOriginal == nuevoNombre) {
                    val updates = mutableMapOf<String, Any?>(
                        "almacenAsignado" to almacenRef,
                        "rutaClientesId" to refClientes
                    )
                    db.collection("rutas").document(idOriginal).update(updates).await()
                } else {
                    db.runTransaction { transaction ->
                        val oldRef = db.collection("rutas").document(idOriginal)
                        val newRef = db.collection("rutas").document(nuevoNombre)
                        
                        // Obtenemos los datos actuales para no perder otros campos (frecuencia, dias, etc)
                        val oldDoc = transaction.get(oldRef)
                        val currentData = oldDoc.data?.toMutableMap() ?: mutableMapOf()
                        
                        currentData["nombre"] = nuevoNombre
                        currentData["almacenAsignado"] = almacenRef
                        currentData["rutaClientesId"] = refClientes
                        
                        transaction.set(newRef, currentData)
                        transaction.delete(oldRef)
                    }.await()
                }
                
                cargarTodo()
                onSuccess()
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun editarAlmacen(
        nombreAnterior: String,
        nuevoNombre: String,
        nuevoTipo: String? = null,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            try {
                if (nombreAnterior == nuevoNombre) {
                    if (nuevoTipo != null) {
                        db.collection("almacenes").document(nombreAnterior)
                            .update("tipo", nuevoTipo)
                            .await()
                    }
                } else {
                    // Firestore no permite renombrar documentos: copiamos todos los campos existentes y borramos el anterior.
                    db.runTransaction { transaction ->
                        val oldRef = db.collection("almacenes").document(nombreAnterior)
                        val newRef = db.collection("almacenes").document(nuevoNombre)
                        val oldDoc = transaction.get(oldRef)
                        val currentData = oldDoc.data?.toMutableMap() ?: mutableMapOf()
                        currentData["nombre"] = nuevoNombre
                        if (nuevoTipo != null) {
                            currentData["tipo"] = nuevoTipo
                        }
                        transaction.set(newRef, currentData)
                        transaction.delete(oldRef)
                    }.await()
                }

                cargarAlmacenes()
                onSuccess()
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }
}
