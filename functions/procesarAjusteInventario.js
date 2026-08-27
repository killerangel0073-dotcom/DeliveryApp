const { onDocumentCreated } = require("firebase-functions/v2/firestore");
const admin = require('firebase-admin');
const { enviarNotificacionADirectivos } = require("./utils/notificacionesDirectivos");

/**
 * Cloud Function para procesar ajustes de inventario (Cambios, Devoluciones y Arqueos)
 * Trigger: onCreate en ajustes_inventario/{ajusteId}
 */
exports.procesarAjusteInventario = onDocumentCreated('ajustes_inventario/{ajusteId}', async (event) => {
    const db = admin.firestore();
    const data = event.data.data();
    const ajusteId = event.params.ajusteId;

    if (!data) return null;

    const { productoId, cantidad, tipo, almacenNombre, vendedorId, nombreProducto, referenciaId, metodoAuditoria, cantidadFisica, almacenDestino } = data;

    if (!productoId || !tipo || !almacenNombre) {
      console.error('⚠️ Datos incompletos en ajuste:', ajusteId);
      return null;
    }

    const stockId = `${productoId}_${almacenNombre}`.trim();
    const stockRef = db.collection('inventarioStock').doc(stockId);

    console.log(`📦 Procesando ajuste para: ${stockId} | Tipo: ${tipo} | Método: ${metodoAuditoria}`);

    try {
      // 🛡️ MODIFICACIÓN QUIRÚRGICA: Mover 'enviarAviso' al retorno de la transacción
      // para evitar duplicados en caso de reintentos por concurrencia.
      const result = await db.runTransaction(async (transaction) => {
        let shouldNotify = false;
        const esLiquidacion = metodoAuditoria === 'LIQUIDACION';
        const esArqueo = tipo.includes('ARQUEO') || (metodoAuditoria && metodoAuditoria.includes('ARQUEO'));
        const esCargaManual = tipo === 'CARGA_INVENTARIO' && (!referenciaId || !referenciaId.startsWith("TRANSFER"));

        // Primero leemos el control de notificaciones si aplica
        let snapControl = null;
        if (esLiquidacion || esArqueo || esCargaManual) {
            const idLote = referenciaId || ajusteId;
            snapControl = await transaction.get(db.collection('control_notificaciones').doc(idLote));
        }

        // Luego leemos el stock actual
        const stockSnap = await transaction.get(stockRef);

        // --- 2. ESCRITURAS (WRITES AFTER ALL READS) ---

        // Control de notificaciones único por lote
        if (snapControl && !snapControl.exists) {
            transaction.set(db.collection('control_notificaciones').doc(referenciaId || ajusteId), {
                enviado: true,
                at: admin.firestore.FieldValue.serverTimestamp()
            });
            shouldNotify = true;
        }

        let cantidadActual = stockSnap.exists ? (stockSnap.data().cantidad || 0) : 0;
        let nuevaCantidad = cantidadActual;
        let actualizaStockBueno = false;

        // 1. LÓGICA DE LIQUIDACIÓN (Retorno total a bodega)
        if (metodoAuditoria === 'LIQUIDACION') {
            console.log(`🚚 Procesando LIQUIDACIÓN para ${stockId}. Origen -> 0.`);
            nuevaCantidad = 0; // El camión queda vacío
            actualizaStockBueno = true;

            // Sumar al almacén destino (Huasteca)
            const destino = almacenDestino || "Almacen Huasteca";
            const stockDestinoId = `${productoId}_${destino}`.trim();
            const stockDestinoRef = db.collection('inventarioStock').doc(stockDestinoId);

            // Usamos increment para que sea atómico en el destino
            transaction.set(stockDestinoRef, {
                productoId: productoId,
                productoNombre: nombreProducto || 'Producto',
                almacenNombre: destino,
                cantidad: admin.firestore.FieldValue.increment(cantidadFisica || 0),
                ultimaActualizacion: admin.firestore.FieldValue.serverTimestamp()
            }, { merge: true });

            console.log(`✅ Sumado ${cantidadFisica} a ${stockDestinoId}`);
        }
        // 2. LÓGICA DE ARQUEO O AJUSTES NORMALES
        else {
            // 🔥 MEJORA DE ROBUSTEZ: Si es Arqueo y tenemos el valor físico contado, lo usamos como Verdad Absoluta.
            if (esArqueo && typeof cantidadFisica === 'number') {
                console.log(`🔍 Aplicando Arqueo Absoluto para ${stockId}: Nueva cantidad -> ${cantidadFisica}`);
                nuevaCantidad = cantidadFisica;
                actualizaStockBueno = true;
            } else {
                switch (tipo) {
                  case 'CARGA_INVENTARIO':
                  case 'ENTRADA_CAMBIO_BUENO':
                  case 'AJUSTE_ARQUEO_SOBRANTE':
                    nuevaCantidad = cantidadActual + (cantidad || 0);
                    actualizaStockBueno = true;
                    break;
                  case 'AJUSTE_ARQUEO_FALTANTE':
                  case 'SALIDA_CAMBIO_BUENO':
                  case 'SALIDA_REPOSICION_BUENO':
                    nuevaCantidad = Math.max(0, cantidadActual - (cantidad || 0));
                    actualizaStockBueno = true;
                    break;
                  case 'ENTRADA_MALO_DEVOLUCION':
                    const danadoRef = db.collection('inventarioDanado').doc(stockId);
                    transaction.set(danadoRef, {
                        cantidad: admin.firestore.FieldValue.increment(cantidad || 0),
                        ultimaActualizacion: admin.firestore.FieldValue.serverTimestamp(),
                        almacenNombre: almacenNombre,
                        productoId: productoId,
                        productoNombre: nombreProducto || 'Producto'
                    }, { merge: true });
                    break;
                }
            }
        }

        if (actualizaStockBueno) {
          transaction.set(stockRef, {
            cantidad: nuevaCantidad,
            ultimaActualizacion: admin.firestore.FieldValue.serverTimestamp(),
            almacenNombre: almacenNombre.trim(),
            productoId: productoId,
            productoNombre: nombreProducto || 'Producto',
            productoRef: db.collection('producto').doc(productoId),
            almacenRef: db.collection('almacenes').doc(almacenNombre.trim())
          }, { merge: true });
        }

        return { shouldNotify };
      });

      console.log(`✅ Inventario ajustado exitosamente para: ${stockId}`);

      // 🔥 ENVIAR NOTIFICACIÓN SOLO SI ES CARGA MANUAL
      // Arqueos y Liquidaciones ahora tienen sus propias funciones de reporte detallado.
      if (result && result.shouldNotify) {
          const esCargaManual = tipo === 'CARGA_INVENTARIO' && (!referenciaId || !referenciaId.startsWith("TRANSFER"));
          console.log(`📢 Evaluación Notificación: esCargaManual=${esCargaManual}, tipo=${tipo}, ref=${referenciaId}`);

          if (esCargaManual) {
              console.log("🚀 Enviando notificación de CARGA MANUAL");
              await enviarNotificacionADirectivos(
                  "⚡ CARGA MANUAL",
                  `Se ha registrado una carga manual en ${almacenNombre}.`,
                  { tipo: "CARGA_NUEVA", referenciaId: referenciaId || ajusteId }
              );
          } else {
              console.log("ℹ️ No se envía notificación desde procesarAjusteInventario (Se delega a reportes o no aplica)");
          }
      }

    } catch (error) {
      console.error(`❌ Error en transacción de ajuste:`, error.message);
    }
    return null;
  });
