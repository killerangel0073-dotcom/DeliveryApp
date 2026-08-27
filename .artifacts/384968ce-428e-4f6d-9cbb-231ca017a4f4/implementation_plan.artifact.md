# Corregir visualización de SelectorCard deshabilitado

El usuario reporta que el selector de almacén (preseleccionado como "Almacen Huasteca") se ve con un "recuadro blanco rodeado de otro gris". Esto ocurre porque para los encargados de almacén, el selector de Origen está deshabilitado, lo que activa un color de fondo con transparencia (`alpha = 0.5f`) que permite ver la sombra y el fondo de la pantalla a través de la tarjeta.

## Cambios Propuestos

### Componentes de UI

#### [MODIFY] [Pantalla_Cargas.kt](file:///C:/APLICACIONES%20ANDROID/delivery/app/src/main/java/com/gruposanangel/delivery/ui/screens/Pantalla_Cargas.kt)

- Modificar el Composable `SelectorCard` para que el color de fondo sea siempre sólido (`MaterialTheme.colorScheme.surface`), eliminando la transparencia cuando está deshabilitado. Esto asegurará que se vea totalmente blanco en el modo claro, como solicita el usuario.

## Plan de Verificación

### Verificación Manual
- Abrir la pantalla de "Surtir" con un usuario que tenga el rol de "Encargado de Almacén" (o forzar el rol en el código para pruebas).
- Verificar que el selector de "ORIGEN / VENDEDOR" se vea totalmente blanco y no con el efecto grisáceo anterior.
- Asegurarse de que el selector siga sin ser interactivo para este rol.
