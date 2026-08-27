const { onDocumentCreated } = require("firebase-functions/v2/firestore");
const { getFirestore } = require("firebase-admin/firestore");
const { enviarNotificacionADirectivos } = require("./utils/notificacionesDirectivos");

/**
 * Cloud Function que se dispara cuando se crea un nuevo cliente.
 * Envía una notificación push a los directivos (CEO, Gerente General, Supervisor).
 */
exports.notificarNuevoCliente = onDocumentCreated("clientes/{clienteId}", async (event) => {
    const db = getFirestore();
    const clienteId = event.params.clienteId;
    const nuevoCliente = event.data.data();

    if (!nuevoCliente) {
        console.error(`[Cliente ${clienteId}] Error: No se encontraron datos.`);
        return null;
    }

    const { nombreNegocio, nombreDueno, rutaId, ownerUid } = nuevoCliente;

    try {
        // 1. Obtener nombre del vendedor
        let nombreVendedor = "Vendedor";
        if (ownerUid) {
            const vendedorDoc = await db.collection("users").doc(ownerUid).get();
            if (vendedorDoc.exists) {
                nombreVendedor = vendedorDoc.data().nombre || "Vendedor";
            }
        }

        // 2. Preparar el mensaje
        const titulo = `🆕 NUEVO CLIENTE: ${rutaId || "Ruta General"}`;
        const mensaje = `🏠 Negocio: ${nombreNegocio}\n👤 Dueño: ${nombreDueno}\n🚚 Vendedor: ${nombreVendedor}`;

        // 3. Enviar notificación a directivos
        await enviarNotificacionADirectivos(titulo, mensaje, {
            tipo: "CLIENTE_NUEVO",
            clienteId: clienteId,
            nombreNegocio: nombreNegocio,
            click_action: "OPEN_CLIENTE_DETALLE"
        });

        console.log(`[Cliente ${clienteId}] Notificación de nuevo cliente enviada exitosamente.`);

    } catch (error) {
        console.error(`[Cliente ${clienteId}] Error enviando notificación:`, error);
    }

    return null;
});
