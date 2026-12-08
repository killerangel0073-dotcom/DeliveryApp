package com.gruposanangel.delivery

import com.gruposanangel.delivery.ui.screens.EstadoComercialCliente
import com.gruposanangel.delivery.ui.screens.VisitaHistorialSlotPdf

class Plantilla_Cliente (
    val id: String,
    val nombreNegocio: String,
    val nombreDueno: String,
    val fotografiaCliente: String,
    val activo: Boolean,
    val distanciaMetros: Float = -1f,
    val distanciaTexto: String = "",
    val rutaId: String? = null,
    val visitadoAnteriormente: Boolean = false, // 🔥 Guía de ciclo / itinerario de hoy
    val montoCompraPasada: Double = 0.0,          // 🔥 Última compra histórica
    val valor: String = "medio",                  // 🔥 Nivel de cliente (alto, medio, bajo)
    val yaVisitadoHoy: Boolean = false,           // ✅ Feedback visual inmediato
    val montoCompraHoy: Double = 0.0,             // 💵 Lo que compró hoy realmente
    val horaUltimaVenta: Long = 0,                // 🕒 Ordenamiento cronológico al final
    val motivoNoVentaHoy: String? = null,         // 📝 Motivo si fue visitado hoy sin venta
    val ordenVisita: Int = 0,                     // #️⃣ Orden de visita en el itinerario del día
    val metaInteligenteCliente: Double = 0.0,     // 🎯 Meta Inteligente proyectada para este cliente hoy
    val probabilidadCompraPct: Int? = null,       // 📊 Probabilidad de compra hoy (0..100)
    val promedioCompra: Double = 0.0,             // 📈 Promedio real de compras (respaldo offline)
    val etiquetaInteligente: String = "",         // 🏷️ Etiqueta corta accionable (URGENTE, EN RIESGO, +25%, etc.)
    val nivelEtiqueta: Int = 0,                   // 0=neutral, 1=verde, 2=teal, 3=naranja, 4=rojo
    val ultimasVisitas: List<VisitaHistorialSlotPdf> = emptyList(), // 🎨 Tira unificada de hasta 8 visitas
    val notaIntroGomitas: String = "",            // 🌶️ Guía de introducción Gomitas Enchiladas (sin historial)
    val montoIntroGomitas: Double = 0.0,          // 💵 Monto estimado si coloca el paquete intro (ej. 8 pzas = $136)
    val estadoComercial: EstadoComercialCliente? = null, // 🎯 Estado comercial unificado (Urgente, En Riesgo, Nuevo, etc.)
    val diagnosticoEstado: String = ""            // 🔎 Contexto corto del estado (ej. Últ. compra: 12 ene (hace 82d))
)
