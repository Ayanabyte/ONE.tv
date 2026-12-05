# One.tv 0.1.0 — prototipo independiente TDT + HbbTV

Aplicación Android TV para el TCL RT51A / Android 11. Interfaz Android nativa, una Activity, un TvView persistente, lista de canales del proveedor TIF, sin Compose/Koin/Room/MPV/FFmpeg/OTA. Paquete `one.tv`, proceso propio, ABI armeabi-v7a. El pequeño marcador ABI de código propio permite solicitar un proceso de 32 bits; no implementa HbbTV.

## Estado y límites

- Código nuevo, inspirado en la secuencia de integración original: Activity real, vídeo disponible, inicialización de Tbrowser, callback de arranque, seguimiento del sintonizador y teclas del mando.
- El adaptador utiliza las bibliotecas opcionales del firmware TCL y puentes nativos para el entorno compatible. La aplicación conserva su paquete `one.tv`. La compatibilidad con otros firmwares no está garantizada.
- Compilar mediante GitHub Actions o Termux. La rama de limpieza es experimental y no se debe fusionar hasta superar las pruebas de aceptación.
- La lógica de navegación se ha probado con Java (tests/NavigationTest.java). No equivale a una prueba Android ni del mando físico.
- La navegación HbbTV y el escalado se conservan. El botón verde incorpora una acción específica de LOVEStv, pendiente de verificar con una APK compilada de esta revisión.
- La lista incluye TV DVB-T/T2 del proveedor TCL (no IPTV ni radio). El permiso READ_TV_LISTINGS debe estar disponible en el firmware.

## Compilar en Termux

Reutiliza el SDK 37 y Java 21 instalados previamente. No cambies la firma del proyecto entre actualizaciones (Gradle usa el almacén debug del usuario).

```sh
export ANDROID_HOME="$HOME/android-sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties
bash gradlew :app:assembleDebug -Pandroid.aapt2FromMavenOverride="$PREFIX/bin/aapt2" --no-daemon --max-workers=2
```

APK: `app/build/outputs/apk/debug/app-debug.apk`. Instalar mediante Bugjaeger solo si BUILD SUCCESSFUL. Si ya hay una app `one.tv` con firma diferente, no se podrá actualizar sobre ella. No se desinstala ninguna app automáticamente.

## Prueba de aceptación

1. Abrir One.tv, conceder acceso a canales, abrir TV en directo y seleccionar Antena 3.
2. Verificar TDT y CH+/CH−.
3. Esperar señalización HbbTV y probar azul, flechas, OK y BACK.
4. BACK desde televisión abre listado. Seleccionar otro canal no crea otro TvView ni otro adaptador HbbTV.
5. BACK desde listado regresa al menú. Doble BACK en el menú sale; no se permite salir desde el vídeo.
6. Repetir con Telecinco y Boing y salir de LOVEStv mediante EXIT.

Diagnóstico Bugjaeger: `logcat -d -v time -s OneTdt OneHbb AndroidRuntime`. No se registran secretos.

## Prueba local de navegación

```sh
mkdir -p /tmp/one-nav-test
javac -d /tmp/one-nav-test app/src/main/java/one/tv/Navigation.java tests/NavigationTest.java
java -ea -cp /tmp/one-nav-test one.tv.NavigationTest
```
