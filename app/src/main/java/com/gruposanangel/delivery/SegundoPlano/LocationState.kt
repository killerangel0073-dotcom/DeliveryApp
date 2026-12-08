package com.gruposanangel.delivery.SegundoPlano

import android.location.Location
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class VelocidadState(
    val kmh: Float = 0f,
    val timestamp: Long = 0L
)

data class VisitaActivaInfo(
    val visitaId: String,
    val clienteId: String,
    val clienteNombre: String,
    val horaLlegadaMs: Long,
    val distanciaMinimaMetros: Float,
    val mejorPrecisionMetros: Float,
    val latLlegada: Double,
    val lngLlegada: Double
)

object LocationState {

    private val _velocidad = MutableStateFlow(VelocidadState())
    val velocidad = _velocidad.asStateFlow()

    private val _ultimaUbicacion = MutableStateFlow<Location?>(null)
    val ultimaUbicacion = _ultimaUbicacion.asStateFlow()

    // Último fix de alta precisión (<= 35m) no simulado, usado como respaldo si se pierde GPS bajo techo
    private val _ultimoFixFino = MutableStateFlow<Location?>(null)
    val ultimoFixFino = _ultimoFixFino.asStateFlow()

    private val _alertaMockGps = MutableStateFlow(false)
    val alertaMockGps = _alertaMockGps.asStateFlow()

    private val _visitaActiva = MutableStateFlow<VisitaActivaInfo?>(null)
    val visitaActiva = _visitaActiva.asStateFlow()

    fun updateVelocidad(valor: Float) {
        _velocidad.value = VelocidadState(
            kmh = valor,
            timestamp = System.currentTimeMillis()
        )
    }

    fun updateUbicacion(location: Location) {
        _ultimaUbicacion.value = location
        if (location.hasAccuracy() && location.accuracy <= 35f) {
            _ultimoFixFino.value = Location(location)
        }
    }

    fun updateMockAlert(isMock: Boolean) {
        _alertaMockGps.value = isMock
    }

    fun updateVisitaActiva(info: VisitaActivaInfo?) {
        _visitaActiva.value = info
    }

    fun reset() {
        _velocidad.value = VelocidadState(kmh = 0f, timestamp = 0L)
        _ultimaUbicacion.value = null
        _ultimoFixFino.value = null
        _alertaMockGps.value = false
        _visitaActiva.value = null
    }
}
