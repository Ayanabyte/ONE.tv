# One.tv

**Televisión en directo, radio y vídeo local para Android TV**, con navegación mediante el mando y acceso a los servicios interactivos de los canales compatibles.

[**Descargar OneTV.apk**](https://github.com/Ayanabyte/ONE.tv/releases/latest/download/OneTV.apk) · [Versiones y novedades](https://github.com/Ayanabyte/ONE.tv/releases) · [Informar de un problema](https://github.com/Ayanabyte/ONE.tv/issues)

[![Última versión](https://img.shields.io/github/v/release/Ayanabyte/ONE.tv?label=One.tv)](https://github.com/Ayanabyte/ONE.tv/releases/latest)
[![Compilación](https://github.com/Ayanabyte/ONE.tv/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/Ayanabyte/ONE.tv/actions/workflows/build.yml)
![Android TV 11 o superior](https://img.shields.io/badge/Android_TV-11%2B-3DDC84)

## Primeros pasos

1. Descarga [OneTV.apk](https://github.com/Ayanabyte/ONE.tv/releases/latest/download/OneTV.apk) e instálala en el televisor.
2. Para ver la TDT, sintoniza los canales desde el televisor y concede a One.tv acceso a la lista de canales cuando lo solicite.
3. Para añadir tus propias listas o guías, abre **Ajustes → Fuentes**. Puedes usar una URL, elegir un archivo o enviar los datos desde el móvil.

| Quiero… | Dónde encontrarlo |
| --- | --- |
| Ver la TDT | **TV** → selecciona un canal con el mando |
| Ver una lista IPTV | **TV → IPTV** |
| Escuchar emisoras de internet | **Música → Radio IPTV** |
| Abrir un archivo de vídeo | **Películas** o **Series → Abrir vídeo local** |
| Consultar las emisoras de radio del sintonizador | **Ajustes → Fuentes → Radio TDT** |
| Configurar la guía de programación | **Ajustes → Fuentes → EPG** |

One.tv utiliza las fuentes que configures. Las secciones de películas y series abren archivos locales mediante el selector del dispositivo.

## Fuentes y guía de programación

| Fuente | Formatos |
| --- | --- |
| Televisión IPTV | M3U y M3U8 |
| Radio IPTV | M3U, M3U8 y PLS |
| Guía EPG | XMLTV en XML o XML.GZ |

### Enviar una lista desde el móvil

Conecta el móvil y el televisor a la misma red privada. En **Ajustes → Fuentes**, entra en **Televisión IPTV**, **Radio IPTV** o **EPG** y selecciona **Añadir mediante QR**. Escanea el código y abre la página en el navegador del móvil. Introduce una URL, pega el contenido o selecciona un archivo. Pulsa **Importar** y espera la confirmación.

El QR caduca a los cinco minutos. La sesión se cierra al importar o cancelar. La transferencia local usa HTTP sin cifrar, así que utiliza una red de confianza. Si envías un archivo o pegas texto desde el móvil, tendrás que volver a enviarlo cuando cambie. Para actualizar periódicamente una lista, añade su URL.

### Combinar varias guías

Cada fuente XMLTV puede aportar horarios, descripciones, miniaturas y logotipos. Puedes ordenar las fuentes por separado para cada tipo de dato.

Por ejemplo, si una guía tiene los mejores horarios y otra ofrece mejores imágenes, activa **Programación** en la primera y únicamente **Miniaturas** en la segunda. One.tv conserva los horarios de la primera y comprueba el canal, el título y el solapamiento horario antes de asociar una imagen.

En **Televisión IPTV**, abre una lista para elegir su EPG principal y su fuente de miniaturas. Si un canal queda sin identificar, entra en **Canales y asignación EPG** para vincularlo manualmente. La integración visual de la guía completa sigue en desarrollo.

## TDT, HbbTV y LOVEStv

El equipo de referencia es un **TCL RT51A con Android TV 11**. La APK requiere Android 11 o superior y compatibilidad con bibliotecas ARM de 32 bits (`armeabi-v7a`). El acceso a la TDT depende del proveedor de canales de TCL y del permiso `READ_TV_LISTINGS`. La disponibilidad de HbbTV y LOVEStv también depende del firmware y del canal.

| Mando | Acción en TDT |
| --- | --- |
| CH+ / CH− | Cambiar de canal |
| Izquierda | Abrir la lista cuando el portal interactivo está cerrado |
| Azul | Acceder a LOVEStv cuando el canal lo ofrece |
| Flechas y OK | Navegar y seleccionar opciones del portal |
| Atrás | Retroceder en el portal o volver al listado de canales |

Desde el inicio, pulsa **Atrás** dos veces para cerrar la aplicación.

## Actualizaciones

Descarga la [última APK firmada](https://github.com/Ayanabyte/ONE.tv/releases/latest/download/OneTV.apk) e instálala sobre la versión anterior para conservar tus fuentes y ajustes. Las versiones publicadas desde **v0.2.91** utilizan la misma firma permanente.

Si vienes de una compilación de pruebas con otra firma, Android puede exigir que desinstales la anterior. **La desinstalación borra los datos locales.** Guarda tus listas y URL antes de hacerlo.

## Desarrollo

- **TDT y servicios interactivos** · Java, Android TV Input Framework, `TvView` persistente y puentes nativos de TCL.
- **IPTV, radio por internet y vídeo local** · Kotlin, Compose para TV y Media3 ExoPlayer.
- **Fuentes y EPG** · SQLite, preferencias locales y procesamiento en segundo plano.
- **Distribución** · El [flujo de GitHub Actions](.github/workflows/build.yml) ejecuta las pruebas, compila la APK de Android TV y comprueba el certificado antes de publicar en Releases. Cada versión incluye la suma SHA-256 de la APK y la huella del certificado.

<details>
<summary>Compilar y ejecutar pruebas</summary>

Usa JDK 21, Android SDK 37 y Build Tools 37.0.0. Desde la raíz del repositorio ejecuta

```sh
bash gradlew :app:testDebugUnitTest :app:assembleDebug
```

La APK de desarrollo se genera en `app/build/outputs/apk/debug/app-debug.apk`. Su firma local es distinta de la de Releases.

### Termux

Con el SDK instalado en `$HOME/android-sdk` y `aapt2` disponible en Termux, ejecuta

```sh
export ANDROID_HOME="$HOME/android-sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties
bash gradlew :app:assembleDebug -Pandroid.aapt2FromMavenOverride="$PREFIX/bin/aapt2" --no-daemon --max-workers=2
```

### Prueba de navegación

```sh
mkdir -p "${TMPDIR:-/tmp}/one-nav-test"
javac -d "${TMPDIR:-/tmp}/one-nav-test" app/src/main/java/one/tv/Navigation.java tests/NavigationTest.java
java -ea -cp "${TMPDIR:-/tmp}/one-nav-test" one.tv.NavigationTest
```

### Comprobación en el televisor

Prueba el cambio de canal, la apertura y salida de LOVEStv, el regreso al listado y el cierre de la aplicación. Comprueba que el audio se detiene al salir. Repite la prueba con IPTV y radio.

Para recopilar el registro desde una consola ADB del televisor, ejecuta `logcat -d -v time -s OneTdt OneHbb AndroidRuntime`. Elimina credenciales, URL privadas y datos personales antes de compartirlo.

</details>
