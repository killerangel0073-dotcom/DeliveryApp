const { onDocumentCreated } = require("firebase-functions/v2/firestore");
const { enviarNotificacionADirectivos } = require("./utils/notificacionesDirectivos");

/**
 * Notifica a los directivos cuando se crea una nueva orden de transferencia (Carga).
 */
exports.notificarNuevaOrdenCarga = onDocumentCreated("ordenesTransferencia/{ordenId}", async (event) => {
    const data = event.data.data();
    if (!data) return null;

    const { origen, destino, esEmergencia } = data;
    const ordenId = event.params.ordenId;

    const emoji = esEmergencia ? "🚨" : "📦";
    const titulo = `${emoji} NUEVA CARGA SOLICITADA`;
    const mensaje = `De: ${origen}\nPara: ${destino}${esEmergencia ? "\n(CARGA DE EMERGENCIA)" : ""}`;

    await enviarNotificacionADirectivos(titulo, mensaje, {
        ordenId: ordenId,
        tipo: "CARGA_NUEVA"
    });

    return null;
});
