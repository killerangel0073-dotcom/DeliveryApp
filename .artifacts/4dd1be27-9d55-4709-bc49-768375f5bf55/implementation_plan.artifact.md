# Mostrar Fecha de Creación y Modificación en Editar Cliente

Este plan detalla los cambios necesarios para mostrar la fecha de creación y la última fecha de modificación de un cliente en la pantalla de edición. Actualmente, estos datos existen en la base de datos local y en Firestore, pero no se visualizan en la interfaz de usuario.

## User Review Required

> [!NOTE]
> Las fechas se mostrarán como campos de solo lectura dentro de una nueva sección llamada "Información de Registro" al final del formulario, antes del botón de guardar.

## Proposed Changes

### Interfaz de Usuario (UI)

#### [MODIFY] [Pantalla_Editar_Cliente.kt](file:///C:/APLICACIONES ANDROID/delivery/app/src/main/java/com/gruposanangel/delivery/ui/screens/Pantalla_Editar_Cliente.kt)

- Importar `java.text.SimpleDateFormat` y `java.util.Locale` para formatear las fechas.
- Agregar una función auxiliar interna o lógica dentro de `EditarClienteContent` para convertir los valores `Long` (`fechaDeCreacion` y `lastModified`) a un formato legible (ej. `dd/MM/yyyy HH:mm`).
- Añadir un bloque visual (puede ser un `Column` con `Text` fields estilizados o una nueva `Card`) que muestre:
    - **Fecha de creación**: `uiState.cliente.fechaDeCreacion`
    - **Última modificación**: `uiState.cliente.lastModified`
- Estos campos serán informativos y no editables.

## Verification Plan

### Manual Verification
- Abrir la pantalla de edición de cualquier cliente.
- Verificar que al final del formulario aparezcan las fechas de creación y modificación.
- Confirmar que el formato sea legible (ej. "Creado el: 18/12/2025 13:09").
- Guardar un cambio y verificar que la "Fecha de modificación" se actualice (esto ocurre porque el ViewModel ya actualiza `lastModified` al guardar).
