const { getFirestore } = require("firebase-admin/firestore");
const { getMessaging } = require("firebase-admin/messaging");

/**
 * Busca a todos los directivos (CEO, Gerente General, Supervisor) y les envía una notificación push.
 * @param {string} titulo - Título de la notificación.
 * @param {string} mensaje - Cuerpo del mensaje.
 * @param {object} dataExtra - Datos adicionales para el payload.
 */
async function enviarNotificacionADirectivos(titulo, mensaje, dataExtra = {}) {
    const db = getFirestore();
    try {
        // 1. Buscar Directivos activos
        const usuariosSnapshot = await db.collection("users")
            .where("puestoTrabajo", "in", ["CEO", "Gerente General", "Supervisor"])
            .where("activo", "==", true)
            .get();

        if (usuariosSnapshot.empty) {
            console.warn("⚠️ No se encontraron directivos activos para notificar.");
            return;
        }

        let tokens = [];
        usuariosSnapshot.forEach(doc => {
            const data = doc.data();
            if (Array.isArray(data.fcmTokens)) {
                data.fcmTokens.forEach(t => {
                    if (typeof t === 'string') tokens.push(t);
                    else if (t && t.token) tokens.push(t.token);
                });
            }
        });

        const tokensUnicos = [...new Set(tokens)].filter(t => t);
        if (tokensUnicos.length === 0) {
            console.warn("⚠️ No se encontraron tokens FCM válidos para los directivos.");
            return;
        }

        // 2. Construir el mensaje (Compatible con la versión actual de la App)
        const message = {
            notification: {
                title: titulo,
                body: mensaje,
            },
            data: {
                ...dataExtra,
                titulo: titulo,
                mensaje: mensaje,
                tipo: dataExtra.tipo || "CARGA_NUEVA", // Default para que abra historial
                click_action: "OPEN_NOTIFICACIONES"
            },
            android: {
                priority: "high",
                notification: {
                    channelId: "default_v3",
                }
            },
            tokens: tokensUnicos,
        };

        // 3. Envío masivo
        const response = await getMessaging().sendEachForMulticast(message);
        console.log(`✅ Notificación [${titulo}] enviada. Éxitos: ${response.successCount}, Fallos: ${response.failureCount}`);

    } catch (error) {
        console.error("❌ Error crítico enviando notificación a directivos:", error);
    }
}

module.exports = { enviarNotificacionADirectivos };
