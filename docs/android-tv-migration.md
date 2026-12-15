# One.tv · Auditoría y migración de Android TV

Punto de recuperación en main: `2e840bce0f861b4b454f5c8f986b96b82b65f33d`, versión 0.2.95, Actions 95. La referencia tiene compilación y publicación correctas. Queda pendiente la validación del televisor físico.

## Inventario inicial

- Report.java
- TvTheme.java
- Artwork.java
- Transfer.java
- Navigation.java
- LauncherIcon.java
- UpdateActivity.kt
- TdtSelection.java
- StockDexReader.java
- RtveScalePolicy.java
- DeviceAccess.java
- ExperimentalAuthorization.java
- MainActivity.java
- hbbtv/nativebridge/NativeUA.java
- Channels.java
- EpgMatcher.java
- TvArtwork.java
- NativeHbb.java
- SourceCatalog.java
- Sources.java
- hbbtv/nativebridge/NativeSection.java
- Catalog.java
- hbbtv/nativebridge/NativeSectionReplacement.java
- TvDashboard.kt
- StreamActivity.kt
- TvSettingsView.java
- BrowserGeometry.java

## Dependencias y límites

Android 11, SDK 37, Java 17, JDK de CI 21, AGP 9.4.0, Kotlin integrado y plugin Compose 2.2.10. Compose BOM 2025.10.01, TV Material 1.0.1, Activity Compose 1.10.1, Media3 1.8.0, ZXing 3.5.3, HiddenApiBypass 4.3. Pruebas JUnit 4.13.2 y Robolectric 4.15.1.

- MainActivity controla el ciclo de vida de TvView, TIF, teclas y puente TCL. TvDashboard usa Compose para Inicio, TV y biblioteca. El buscador es un diálogo de Android. StreamActivity combina Compose y PlayerView para vídeo local y listas. No hay un catálogo VOD remoto.
- TvSettingsView y Sources usan vistas imperativas y diálogos. Las preferencias home_ui, app_launch, tdt_selection y las privadas de MainActivity conservan el inicio, icono, categorías, clasificación manual y último canal.
- SourceCatalog usa source_catalog para documentos, SMB, Xtream y guías de TDT. EpgMatcher asocia nombres. Guardar credenciales no implica reproducción de un catálogo Xtream o NAS. Catalog gestiona SQLite catalog (sources, channels y shows) y preferencias sources para listas de red y XMLTV. No intercambiar identificadores entre ambos almacenes.
- Transfer sirve el formulario QR temporal. El refresco ocurre al abrir la aplicación. La mezcla de programas respeta el intervalo y el título. Artwork descarga miniaturas y un logotipo alternativo para IPTV. La guía visual completa y el selector de logotipos quedan fuera. OneTV-Assets ofrece manifest-import.json y rutas relativas. No se redistribuyen recursos de licencia sin verificar.
- UpdateActivity usa preferencias updates y PackageInstaller. El flujo valida versión, firma y SHA-256. No cambiar identificador, certificado ni puentes HbbTV. Mantener el comportamiento de Atrás y flechas con foco restaurado por fila.

## Compatibilidad

Conservar esquema, claves y archivos en su ubicación original. No copiar a Room/DataStore sin verificar lectura bidireccional con versiones previas. Ante regresión revertir el cambio en main mediante git revert y publicar otra compilación con versionCode mayor. No instalar una APK antigua sobre una más reciente.

## Validación física pendiente

En TCL RT51A comprobar arranque en frío, foco y regreso a cada categoría, escaneo TV/radio, cambio de canal y salida sin audio residual, teclas HbbTV, QR desde otro equipo, reproducción IPTV y radio, guía, imágenes, caché y actualización desde la 0.2.95 conservando datos.
