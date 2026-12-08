package com.gruposanangel.delivery.ui.screens

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.gruposanangel.delivery.ClienteOrdenado
import com.gruposanangel.delivery.Itinerario
import com.gruposanangel.delivery.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class GestionRutasUiState(
    val isLoading: Boolean = true, // 🔥 Empezar en true para evitar parpadeo inicial
    val rutas: List<RutaEntity> = emptyList(),
    val clientesDisponibles: List<ClienteEntity> = emptyList(),
    val clientesSinRuta: List<ClienteEntity> = emptyList(),
    val selectedRutaBase: String? = null,
    val selectedDay: String? = null,
    val selectedWeek: String? = null,
    val selectedClientIds: Set<String> = emptySet(),
    val itinerariosResumen: List<Itinerario> = emptyList(),
    val esRutaExistente: Boolean = false,
    val searchQuery: String = "",
    val searchResetTrigger: Long = 0, // 🔥 Gatillo para limpiar el buscador local en la UI
    val itinerarioLoadVersion: Long = 0L, // 🔥 Gatillo para subir la lista y re-encuadrar mapa al cambiar ruta/día/ciclo
    val error: String? = null,
    val successMessage: String? = null
)

class GestionRutasViewModel(
    private val repositoryRuta: RepositoryRuta,
    private val repositoryCliente: RepositoryCliente
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    private val _uiState = MutableStateFlow(GestionRutasUiState())
    val uiState: StateFlow<GestionRutasUiState> = _uiState.asStateFlow()

    init {
        cargarDatos()
        cargarResumenItinerarios()
    }

    private fun cargarDatos() {
        // No llamamos a update { it.copy(isLoading = true) } aquí porque ya nace en true
        
        // 🚀 Sincronización en paralelo
        viewModelScope.launch {
            try {
                repositoryRuta.descargarRutasDesdeFirebase()
            } catch (e: Exception) {
                Log.e("GestionRutasVM", "Error sync rutas", e)
            }
        }

        viewModelScope.launch {
            // Creamos flujos independientes para evitar disparos accidentales
            val rutasFlow = repositoryRuta.obtenerRutasLocal().distinctUntilChanged()
            val clientesFlow = repositoryCliente.obtenerClientesLocal().distinctUntilChanged()
            val rutaSeleccionadaFlow = _uiState.map { it.selectedRutaBase }.distinctUntilChanged()

            combine(
                rutasFlow,
                clientesFlow,
                _searchQuery,
                rutaSeleccionadaFlow
            ) { rutas, clientes, query, selectedRuta ->
                withContext(Dispatchers.Default) {
                    val q = query.trim().lowercase()
                    val coincideBusqueda: (ClienteEntity) -> Boolean = { c ->
                        q.isEmpty() ||
                            c.nombreNegocio.trim().lowercase().contains(q) ||
                            c.nombreDueno.trim().lowercase().contains(q)
                    }

                    val filtradosPorRuta = if (selectedRuta == null) {
                        clientes
                    } else {
                        clientes.filter { it.rutaId == selectedRuta }
                    }

                    val filtrados = filtradosPorRuta.filter(coincideBusqueda)

                    // Clientes sin itinerario asignado dentro de la ruta seleccionada (o global si no hay ruta)
                    val sinRuta = filtrados.filter { c ->
                        c.itinerarios.isNullOrEmpty()
                    }

                    Triple(Pair(rutas, filtrados), Pair(sinRuta, query), selectedRuta)
                }
            }.let { flow ->
                var primeraEmision = true
                var ultimaRutaEmitida: String? = null
                var ultimaQueryEmitida = ""
                flow.collect { (rutasYFiltrados, sinRutaYQuery, rutaEmitida) ->
                    val (rutas, filtrados) = rutasYFiltrados
                    val (sinRuta, query) = sinRutaYQuery
                    val cambioFiltroPrincipal = !primeraEmision && (rutaEmitida != ultimaRutaEmitida || query != ultimaQueryEmitida)
                    primeraEmision = false
                    ultimaRutaEmitida = rutaEmitida
                    ultimaQueryEmitida = query
                    val itinerarioEnCurso = cargarItinerarioJob?.isActive == true
                    _uiState.update { it.copy(
                        rutas = rutas,
                        clientesDisponibles = filtrados,
                        clientesSinRuta = sinRuta,
                        searchQuery = query,
                        itinerarioLoadVersion = if (cambioFiltroPrincipal) it.itinerarioLoadVersion + 1 else it.itinerarioLoadVersion,
                        isLoading = if (itinerarioEnCurso) it.isLoading else false
                    ) }
                }
            }
        }
    }

    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
    }

    fun cargarResumenItinerarios() {
        viewModelScope.launch {
            val resumen = repositoryRuta.obtenerTodosLosItinerarios()
            _uiState.update { it.copy(itinerariosResumen = resumen) }
        }
    }

    private var cargarItinerarioJob: kotlinx.coroutines.Job? = null

    fun setRutaBase(ruta: String) {
        _uiState.update { state ->
            val nuevaSeleccion = state.selectedClientIds.filter { id ->
                state.clientesDisponibles.find { it.id == id }?.rutaId == ruta
            }.toSet()

            state.copy(
                selectedRutaBase = ruta,
                selectedClientIds = nuevaSeleccion,
                itinerarioLoadVersion = state.itinerarioLoadVersion + 1
            )
        }
        val s = _uiState.value
        actualizarClientesEnRuta(ruta, s.selectedDay, s.selectedWeek)
    }

    fun setDay(day: String) {
        _uiState.update {
            it.copy(
                selectedDay = day,
                itinerarioLoadVersion = it.itinerarioLoadVersion + 1
            )
        }
        val s = _uiState.value
        actualizarClientesEnRuta(s.selectedRutaBase, day, s.selectedWeek)
    }

    fun setWeek(week: String) {
        _uiState.update {
            it.copy(
                selectedWeek = week,
                itinerarioLoadVersion = it.itinerarioLoadVersion + 1
            )
        }
        val s = _uiState.value
        actualizarClientesEnRuta(s.selectedRutaBase, s.selectedDay, week)
    }

    fun seleccionarItinerario(ruta: String, day: String, week: String) {
        _uiState.update {
            it.copy(
                selectedRutaBase = ruta,
                selectedDay = day,
                selectedWeek = week,
                itinerarioLoadVersion = it.itinerarioLoadVersion + 1
            )
        }
        actualizarClientesEnRuta(ruta, day, week)
    }

    /**
     * Mantiene los clientes actualmente seleccionados pero cambia los parámetros de la ruta.
     * Útil para copiar una ruta de un día a otro.
     */
    fun mantenerClientesCambiarParametros(nuevaRuta: String?, nuevoDia: String?, nuevaSemana: String?) {
        _uiState.update { state ->
            val finalRuta = nuevaRuta ?: state.selectedRutaBase
            
            // Si la ruta base cambia, filtramos la selección para conservar solo los que pertenecen a la nueva ruta.
            // Si la ruta es la misma (solo cambia día/semana), conservamos toda la selección.
            val nuevaSeleccion = if (nuevaRuta != null && nuevaRuta != state.selectedRutaBase) {
                state.selectedClientIds.filter { id ->
                    // Buscamos en la lista global de clientes disponibles (antes del filtro de UI si es posible)
                    // Para mayor seguridad, usamos la lista que ya tenemos en el estado.
                    state.clientesDisponibles.find { it.id == id }?.rutaId == nuevaRuta
                }.toSet()
            } else {
                state.selectedClientIds
            }

            state.copy(
                selectedRutaBase = finalRuta,
                selectedDay = nuevoDia ?: state.selectedDay,
                selectedWeek = nuevaSemana ?: state.selectedWeek,
                selectedClientIds = nuevaSeleccion,
                esRutaExistente = false,
                itinerarioLoadVersion = state.itinerarioLoadVersion + 1
            )
        }
    }

    private fun actualizarClientesEnRuta(rb: String?, sd: String?, sw: String?) {
        if (rb == null || sd == null || sw == null) return
        
        // Generamos el ID compuesto: Ruta1_Lun_A (Ahora usando A/B directamente)
        val itinerarioId = "${rb.replace(" ", "")}_${sd}_${sw}"
        
        cargarItinerarioJob?.cancel()
        cargarItinerarioJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val itinerario = repositoryRuta.obtenerItinerario(itinerarioId)
            
            val ids = itinerario?.clientesOrdenados?.map { it.clienteId }?.toSet() ?: emptySet()
            
            _uiState.update { it.copy(
                selectedClientIds = ids,
                esRutaExistente = itinerario != null,
                isLoading = false,
                itinerarioLoadVersion = it.itinerarioLoadVersion + 1
            ) }
        }
    }

    fun toggleSeleccionCliente(clienteId: String) {
        _uiState.update { state ->
            val actuales = state.selectedClientIds.toMutableSet()
            if (actuales.contains(clienteId)) actuales.remove(clienteId)
            else actuales.add(clienteId)
            state.copy(selectedClientIds = actuales)
        }
    }

    fun guardarConfiguracionRuta() {
        val state = _uiState.value
        
        // VALIDACIÓN OBLIGATORIA
        if (state.selectedRutaBase == null || state.selectedDay == null || state.selectedWeek == null) {
            _uiState.update { it.copy(error = "Por favor selecciona Ruta, Día y Ciclo") }
            return
        }

        val rb = state.selectedRutaBase
        val sd = state.selectedDay
        val sw = state.selectedWeek // sw ya será "A" o "B" desde el nuevo selector
        
        // ID Compuesto: Ruta1_Lun_A
        val itinerarioId = "${rb.replace(" ", "")}_${sd}_${sw}"
        
        _uiState.update { it.copy(isLoading = true) }
        
        viewModelScope.launch {
            try {
                // Creamos la lista ordenada (por ahora simplemente el orden en que están en el Set)
                val clientesOrdenados = state.selectedClientIds.mapIndexed { index, id ->
                    ClienteOrdenado(clienteId = id, ordenVisita = index + 1)
                }

                val nuevoItinerario = Itinerario(
                    id = itinerarioId,
                    rutaId = rb,
                    diaSemana = sd,
                    frecuencia = sw,
                    activo = true,
                    clientesOrdenados = clientesOrdenados,
                    lastUpdated = System.currentTimeMillis()
                )
                
                repositoryRuta.guardarItinerario(nuevoItinerario)
                cargarResumenItinerarios() // Actualizar resumen después de guardar
                
                _uiState.update { it.copy(
                    isLoading = false, 
                    successMessage = "Itinerario guardado: $rb ($sd Semana $sw)"
                ) }
            } catch (e: Exception) {
                _uiState.update { it.copy(
                    isLoading = false,
                    error = "Error al guardar: ${e.message}"
                ) }
            }
        }
    }

    fun resetFiltros() {
        _searchQuery.value = ""
        _uiState.update { state ->
            state.copy(
                selectedRutaBase = null,
                selectedDay = null,
                selectedWeek = null,
                selectedClientIds = emptySet(),
                esRutaExistente = false,
                searchQuery = "",
                searchResetTrigger = state.searchResetTrigger + 1,
                itinerarioLoadVersion = state.itinerarioLoadVersion + 1
            )
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(error = null, successMessage = null) }
    }
}

class GestionRutasViewModelFactory(
    private val repositoryRuta: RepositoryRuta,
    private val repositoryCliente: RepositoryCliente
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return GestionRutasViewModel(repositoryRuta, repositoryCliente) as T
    }
}
