const admin = require('firebase-admin');

// Inicializar una sola vez para todo el proyecto
if (admin.apps.length === 0) {
    admin.initializeApp();
}

// IMPORTACIONES DE FUNCIONES
const { registrarVenta } = require('./registrarVenta');
const { enviarNotificacion } = require('./enviarNotificacion');
const { enviarNotificacionUniversal } = require('./enviarNotificacionUniversal');
const { onOrdenTransferenciaAceptadaConDetalle } = require('./onOrdenTransferenciaAceptadaConDetalle');
const { notificarNuevaVenta } = require('./notificarNuevaVenta');
const { procesarAjusteInventario } = require('./procesarAjusteInventario');
const { notificarNuevaOrdenCarga } = require('./notificarNuevaOrdenCarga');
const { auditarCambiosInventario } = require('./auditarCambiosInventario');
const { anularVenta } = require('./anularVenta');
const { onProductoUpdated } = require('./syncProductoNombre');
const { actualizarValorClientes } = require('./actualizarValorClientes');
const { notificarNuevoCliente } = require('./notificarNuevoCliente');
const { notificarReporteArqueo, notificarReporteLiquidacion } = require('./notificarReportes');
const { generarResumenAuditoriaIa } = require('./generarResumenAuditoriaIa');
const { recalcularMetasInteligentes, programarMetasInteligentes } = require('./metasInteligentes');
const { generarSugerenciaCarga } = require('./sugerenciaCarga');

// EXPORTACIONES OFICIALES
exports.registrarVenta = registrarVenta;
exports.enviarNotificacion = enviarNotificacion;
exports.enviarNotificacionUniversal = enviarNotificacionUniversal;
exports.onOrdenTransferenciaAceptadaConDetalle = onOrdenTransferenciaAceptadaConDetalle;
exports.procesarAjusteInventario = procesarAjusteInventario;
exports.notificarNuevaVenta = notificarNuevaVenta;
exports.notificarNuevaOrdenCarga = notificarNuevaOrdenCarga;
exports.auditarCambiosInventario = auditarCambiosInventario;
exports.anularVenta = anularVenta;
exports.onProductoUpdated = onProductoUpdated;
exports.actualizarValorClientes = actualizarValorClientes;
exports.notificarNuevoCliente = notificarNuevoCliente;
exports.notificarReporteArqueo = notificarReporteArqueo;
exports.notificarReporteLiquidacion = notificarReporteLiquidacion;
exports.generarResumenAuditoriaIa = generarResumenAuditoriaIa;
exports.recalcularMetasInteligentes = recalcularMetasInteligentes;
exports.programarMetasInteligentes = programarMetasInteligentes;
exports.generarSugerenciaCarga = generarSugerenciaCarga;
