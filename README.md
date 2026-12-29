# Faro

Pasa documentos, fotos, vídeos y otros archivos desde un Android a otro móvil o tableta Android o a un iPad por Wi-Fi. Solo el dispositivo que envía necesita Faro. El que recibe utiliza su navegador. No hace falta una cuenta ni conexión a Internet para transferir archivos locales.

## Instalación y actualizaciones

Descarga el APK enlazado en las notas de la [última versión estable](https://github.com/JuanMber/Faro/releases/latest) en Android. Si tienes Faro 1.0, instala la versión 1.1.0 o posterior sobre la anterior una sola vez. No desinstales la aplicación.

Desde Faro 1.3.0, la pantalla principal muestra un aviso cuando hay una versión más reciente. Pulsa **Instalar actualización** para descargarla o **Más tarde** para ocultar el aviso hasta que vuelvas a abrir la app o aparezca una versión posterior. El aviso se oculta durante los envíos. No hace falta activar notificaciones del sistema.

Si usas Faro 1.1 o 1.2, pulsa **Buscar actualizaciones** una vez para obtener esta función. La opción manual sigue disponible. Si hay una nueva versión, Android puede pedirte que autorices **Instalar aplicaciones desconocidas** para Faro. Vuelve a la app, pulsa **Descargar e instalar** y confirma **Actualizar** en el instalador de Android. Puedes retirar el permiso después.

Faro consulta el [índice de actualizaciones](https://raw.githubusercontent.com/JuanMber/Faro/updates/latest.json) por HTTPS al abrir la pantalla principal, al volver a ella y cada cinco minutos mientras esté visible sin envíos activos. También puedes buscar actualizaciones a mano. Solo se descarga el APK si lo solicitas. El APK se descarga en la caché privada de la aplicación. Faro verifica el tamaño y el SHA-256 del índice, el identificador de la app, la versión y la firma de la instalación actual antes de abrir el instalador. Una consulta sin Internet o con el límite de solicitudes agotado se puede reintentar más tarde. Las transferencias locales siguen funcionando sin Internet.

## Primer envío

1. Instala el APK de Faro en el **Android que envía** (versión 8.0 o posterior). Si Android lo pide, permite instalar aplicaciones desde el navegador o gestor que usaste. Puedes retirar ese permiso al terminar.
2. Conecta ambos dispositivos a la misma Wi-Fi privada.
3. En Faro, pulsa **Elegir archivos**. Mantén pulsado el primero para seleccionar varios. También puedes usar **Compartir → Faro** desde otra aplicación.
4. En el dispositivo que recibe, escanea el QR con la cámara o el lector de QR del sistema. Toca el enlace para abrirlo en Chrome, Safari u otro navegador. Si el sistema lo solicita, permite el acceso a la red local.
5. Pulsa **Descargar** o **Descargar todo en ZIP** y confirma. En Android, abre **Chrome → ⋮ → Descargas** o busca **Descargas** en Archivos o Mis archivos. En el iPad, busca **Descargas** en Safari o en Archivos.
6. Espera a que todos los dispositivos terminen de descargar antes de pulsar **Finalizar envío**. Puedes usar el mismo QR en varios dispositivos de la red durante una sesión.

Si la cámara no detecta el QR, pulsa **Compartir enlace** en Faro y elige cómo enviar el enlace temporal al otro dispositivo. La aplicación que elijas podrá ver el enlace. Los archivos se descargan directamente desde el móvil por la Wi-Fi. Utiliza el QR si prefieres evitar otras aplicaciones.

## Qué se comparte

Faro solo sirve los archivos elegidos. El servidor escucha en la dirección IPv4 privada de la Wi-Fi del móvil y crea un enlace aleatorio por sesión. El QR y el enlace son equivalentes. Cualquier persona con acceso a la red y al enlace puede descargar la selección. Se usa HTTP local sin cifrado. Evita las redes públicas o compartidas con desconocidos.

La sesión caduca tras 15 minutos sin actividad y se detiene si se pierde o cambia la dirección Wi-Fi. El servicio puede seguir funcionando en segundo plano. Si quitas la app de recientes, Android detiene el servicio. Faro mantiene encendida la pantalla mientras muestra el QR. En Android 15 y posteriores, el sistema limita el tiempo en segundo plano de los servicios de sincronización.

Faro no guarda una copia de la selección ni la sube a un servidor externo. Si eliges un documento solo disponible en la nube, su proveedor puede necesitar Internet para leerlo. Para mantener la transferencia local, usa archivos ya descargados y revisa si Safari guarda en **En mi iPad** o en **iCloud Drive**.

## Archivos grandes

La app no impone un máximo de bytes por archivo. Lee por bloques y usa tamaños de 64 bits. Para archivos individuales de tamaño conocido admite solicitudes HTTP Range de un intervalo, si el navegador las utiliza durante la misma sesión. El ZIP se genera sobre la marcha y se descarga de una vez. Para vídeos muy grandes conviene la descarga individual. El espacio libre, el proveedor de archivos, el sistema operativo, el navegador y la estabilidad de la red pueden limitar el envío. Para extraer un ZIP necesitarás espacio también para los archivos extraídos.

Si el QR no abre la página, revisa que ambos dispositivos estén en la misma red, fuera de la red de invitados. Algunos routers aíslan los dispositivos y algunas VPN bloquean la conexión local. Si el envío se interrumpe, mantén Faro visible, conserva los originales sin cambios y vuelve a descargar. Si el enlace caducó, crea un QR nuevo.

## Desarrollo

Proyecto Java para Android Studio. Usa JDK 17, SDK de Android 35, Build Tools 35.0.0 y el Gradle Wrapper incluido.

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug
```

El APK de desarrollo se genera en `app/build/outputs/apk/debug/app-debug.apk`. En Windows utiliza `gradlew.bat`. Para probar también el envío completo de 5 GiB y 19 bytes sintéticos a través de la interfaz de bucle local, sin almacenarlos en disco, ejecuta lo siguiente.

```sh
FARO_BIG_TEST=1 ./gradlew testDebugUnitTest
```

Las pruebas cubren la lectura del QR, el enlace con y sin barra final, dos receptores en la misma sesión, los rangos, las interrupciones, los archivos sin tamaño conocido, los nombres duplicados y el cierre de sesión. Son pruebas en la JVM. Para validar una versión en dispositivos, prueba un PDF y un vídeo local, comprueba los tamaños en Archivos, abre un ZIP de varios documentos y verifica que el enlace deja de responder al finalizar.

Para generar una versión de distribución usa `./gradlew assembleRelease` y firma el APK con Android Studio o `apksigner`. Conserva la misma clave para actualizar instalaciones existentes. La clave y la contraseña deben mantenerse fuera del repositorio.

### Publicación de actualizaciones

1. Incrementa `versionCode` y `versionName` en `app/build.gradle`. Usa tres componentes numéricos para la versión, por ejemplo `1.2.0`.
2. Ejecuta las pruebas, compila el APK de distribución y fírmalo con la clave original. Comprueba la firma con `apksigner verify --print-certs`.
3. Sube el código a `main`. En la rama independiente `updates`, añade el APK firmado con el nombre `Faro-1.2.0.apk` y actualiza `latest.json` en el mismo commit. Sustituye la versión del ejemplo y conserva los APK anteriores para clientes que tengan el índice en caché. Los campos del JSON son `version` (texto), `size` (bytes) y `sha256` (64 dígitos hexadecimales en minúsculas). La aplicación solo acepta versiones estables numéricas y construye la URL directamente desde la versión.
4. Publica las notas en GitHub Releases con la etiqueta correspondiente, por ejemplo `v1.2.0`, y enlaza el APK firmado desde la rama `updates`. Verifica la actualización desde la versión anterior en un teléfono Android.

Faro usa ZXing Core para generar códigos QR y AndroidX Core para dar acceso de lectura al APK al instalador. Véase [el aviso de licencia](app/src/main/assets/NOTICE.txt).
