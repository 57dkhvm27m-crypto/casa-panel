# Casa Panel

Pantalla de inicio para una tablet con Android 4 que muestra un panel de Home Assistant. El panel no usa Firefox ni Chrome: se abre con el motor web que ya trae Android.

- Se suspende sola y muestra el panel al encender.
- Se enciende con un golpecito: siempre si está enchufada, y hasta 10 minutos después del último uso con batería.
- Recibe música del iPhone por AirPlay: aparece como «Tablet» con la pantalla prendida o enchufada.
- El casillero AirPlay del panel pausa y cambia de tema en el iPhone.
- Cinco toques en la esquina superior izquierda abren el menú.

## Actualizaciones

1. Subir `versionCode` y `versionName` en `AndroidManifest.xml`.
2. Copiar `firma.jks` a esta carpeta (no está en el repositorio) y ejecutar `CLAVE_FIRMA=... ./publicar.sh`.
3. Subir los cambios a la rama `main`.

El servidor de la casa mira `version.json`. Cuando el número es mayor que el instalado, la tablet baja `Casa-Panel.apk` y ofrece instalarlo. Android 4 siempre pide confirmarlo con un toque.

El decodificador ALAC (`src/com/beatofthedrum`) es de Peter McQuillan y David Hammerton, con licencia BSD.
