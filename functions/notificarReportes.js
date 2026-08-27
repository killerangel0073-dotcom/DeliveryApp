const { onDocumentCreated } = require("firebase-functions/v2/firestore");
const { enviarNotificacionADirectivos } = require("./utils/notificacionesDirectivos");

/**
 * Notifica a directivos cuando se crea un reporte de arqueo detallado.
 * Trigger: onCreate en reportes_arqueo/{id}
 */
exports.notificarReporteArqueo = onDocumentCreated('reportes_arqueo/{id}', async (event) => {
    console.log(`🔔 Trigger Arqueo Detectado: ${event.params.id}`);
    const data = event.data.data();
    if (!data) {
        console.warn("⚠️ No hay datos en el reporte de arqueo");
        return null;
    }

    const { vendedorNombre, almacen, diferenciaMonetaria, referenciaId } = data;
    console.log(`📊 Procesando Arqueo: Vendedor=${vendedorNombre}, Almacen=${almacen}, Dif=${diferenciaMonetaria}`);

    let titulo = "🔍 AUDITORÍA FINALIZADA";
    let mensaje = `Arqueo de ${vendedorNombre} en ${almacen}. `;

    // Consideramos cuadrado si la diferencia es menor a 0.1 (evitar ruidos por decimales)
    if (Math.abs(diferenciaMonetaria || 0) < 0.1) {
        titulo = "✅ ARQUEO CUADRADO";
        mensaje += "El inventario coincide perfectamente con el sistema.";
    } else if (diferenciaMonetaria < 0) {
        titulo = "⚠️ FALTANTE EN ARQUEO";
        mensaje += `Se detectó un faltante de -$${Math.abs(diferenciaMonetaria).toFixed(2)}.`;
    } else {
        titulo = "📈 EXCEDENTE EN ARQUEO";
        mensaje += `Se detectó un excedente de +$${diferenciaMonetaria.toFixed(2)}.`;
    }

    try {
        await enviarNotificacionADirectivos(titulo, mensaje, {
            tipo: "ARQUEO",
            referenciaId: referenciaId || event.params.id
        });
    } catch (error) {
        console.error("Error enviando notificación de arqueo:", error);
    }
    return null;
});

/**
 * Notifica a directivos cuando se crea un reporte de liquidación.
 * Trigger: onCreate en reportes_liquidacion/{id}
 */
exports.notificarReporteLiquidacion = onDocumentCreated('reportes_liquidacion/{id}', async (event) => {
    console.log(`🔔 Trigger Liquidación Detectado: ${event.params.id}`);
    const data = event.data.data();
    if (!data) {
        console.warn("⚠️ No hay datos en el reporte de liquidación");
        return null;
    }

    const { vendedorNombre, almacenOrigen, almacenDestino, totalPiezas, diferenciaMonetaria, referenciaId } = data;
    console.log(`📊 Procesando Liquidación: Vendedor=${vendedorNombre}, Origen=${almacenOrigen}, Total=${totalPiezas}`);

    const titulo = "🚚 LIQUIDACIÓN COMPLETADA";
    let mensaje = `${vendedorNombre} retornó ${totalPiezas} piezas desde ${almacenOrigen} a ${almacenDestino}.`;

    if (diferenciaMonetaria && diferenciaMonetaria < -0.1) {
        mensaje += ` ⚠️ Faltante previo: -$${Math.abs(diferenciaMonetaria).toFixed(2)}.`;
    }

    try {
        await enviarNotificacionADirectivos(titulo, mensaje, {
            tipo: "LIQUIDACION",
            referenciaId: referenciaId || event.params.id
        });
    } catch (error) {
        console.error("Error enviando notificación de liquidación:", error);
    }
    return null;
});
