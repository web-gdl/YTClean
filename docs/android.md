# App Android nativa (APK)

`android/` es una app nativa en Kotlin, construida como NewPipe:

- **Extracción en el propio teléfono** con [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) (la misma versión que usa NewPipe en desarrollo). Sin servidor, sin clave de API, sin cuenta y sin Termux.
- **Reproducción nativa** con ExoPlayer (Media3): sin el reproductor de YouTube y sin sus anuncios. Los flujos adaptativos se reproducen con manifiestos DASH generados en el teléfono y peticiones como las de NewPipe (POST con `rn`).
- **Tokens de integridad** (PoToken/BotGuard) generados en un WebView local, portado de NewPipe, para que YouTube no corte la reproducción.

## Qué hace

- **Enlaces de YouTube por defecto**: abre cualquier enlace de youtube.com, youtu.be, m./music.youtube.com y youtube-nocookie.com. En Android 12+ hay que activarlo una vez en Ajustes → Enlaces de YouTube (lleva a «Abrir de forma predeterminada» → «Añadir enlace»); si la app oficial de YouTube los tiene asignados, primero hay que desactivar en ella «Abrir enlaces compatibles». En Android 11 o anterior basta con elegir YT Clean y «Siempre».
- **Vistos recientemente** al abrir la app: los últimos 30 vídeos del historial debajo del buscador, con «Ver todo».
- **Buscar** (solo al enviar; sin tendencias ni recomendaciones), con desplazamiento infinito. Abre enlaces compartidos o pegados.
- **Búsquedas recientes y sugerencias**: al tocar el buscador, las últimas 20 búsquedas (solo en el teléfono; pulsación larga para quitar). Al escribir, las que coinciden y las sugerencias de YouTube (desactivables en Ajustes → Privacidad; no se envían enlaces).
- **Filtros** bajo el buscador: Ordenar (relevancia, más vistos, más recientes), Fecha, Tipo (vídeos, en directo, canales, listas) y Duración. «Más recientes» se ordena en el teléfono porque YouTube ya no ordena por fecha.
- **Reproductor nativo**: calidad 144p–2160p, solo audio, subtítulos, pantalla completa, imagen en imagen y **segundo plano con controles en la notificación**.
- **Cola**: «Reproducir a continuación», «Añadir a la cola», ver y saltar en la cola, avance automático.
- **SponsorBlock**: salta patrocinios, autopromoción, recordatorios de suscripción y partes sin música.
- **Suscripciones locales** (sin cuenta) con pestaña de novedades.
- **Biblioteca**: guardados, listas de reproducción locales, canales suscritos, historial (activado por defecto, solo local) y descargas.
- **Descargas** de audio (M4A) o vídeo MP4 (vídeo y audio unidos sin recodificar) a Descargas/YTClean.
- **MP3** de un vídeo o de una lista entera (local o de YouTube): se descarga el audio, se convierte en el teléfono con LAME (nativo) y se guarda con etiqueta ID3 (título, artista, álbum y portada) en Música/YTClean/[lista]. Cola de uno en uno; calidad en Ajustes → Descargas. En Android 9 o anterior pide el permiso de almacenamiento para usar la carpeta pública Música (si no se concede, quedan en la carpeta de la app).
- **Listas de YouTube**: los enlaces `playlist?list=` se abren en una pantalla propia con «Reproducir todo» y «Descargar MP3».
- **Enviar a Roku**: «Más» en el reproductor o pulsación larga → busca las Roku de la Wi-Fi (SSDP, `ST: roku:ecp`) o acepta su IP. Dos modos: abrir el vídeo en la app de YouTube de la Roku (ECP `POST /launch/837?contentId=ID`; puede tener anuncios; si la app estaba cerrada y se queda en «Agregar una cuenta», entra como invitado con `keypress/Down` + `keypress/Select` y reenvía el vídeo, solo si `query/media-player` no indica reproducción) o, experimental, reproducir la URL directa con el canal integrado de la Roku (`POST /input/15985?t=v&u=URL&videoFormat=mp4|hls`; MP4 combinado, normalmente 360p, o HLS en directos). Solo IPv4 privadas y puerto 8060, con sockets propios (la app sigue sin permitir HTTP sin cifrar). Si la Roku responde 403, hay que activar en ella Configuración → Sistema → Configuración avanzada del sistema → Control por aplicaciones móviles → Acceso a la red («Activado»; «Limitado» no permite pulsar teclas).
  - **YT Clean para Roku** (desde 0.11.0; [web-gdl/RokuYTclean](https://github.com/web-gdl/RokuYTclean)): si la tele la tiene, es la primera opción. Con la app abierta en la tele, el vídeo va directo a su servidor propio (`POST http://IP:9087/ytclean/play`, `v=ID&t=SEGUNDOS`; `GET /ytclean` para detectarla), sin el puerto 8060, así que no depende del control por apps móviles. Con la app cerrada, la abre con ECP (`POST /launch/dev?contentId=ID&t=SEGUNDOS`). Sigue desde el punto en que iba el vídeo en el teléfono (salvo directos o cerca del final).
  - **Si la IP guardada ya no responde** (la tele cambió de IP), busca de nuevo: primero YT Clean abierta (SSDP DIAL, cabecera `SERVER` con «YTClean») y luego cualquier Roku (`roku:ecp`) con el mismo nombre; si la encuentra, actualiza la IP guardada. Los errores (no responde, rechaza la conexión, 403) se explican en un diálogo con qué revisar.
- **Shorts** ocultos por defecto (desactivable en Ajustes).
- **País o región** del contenido (Ajustes → Contenido): automático o cualquiera de los que admite YouTube.

Debajo del vídeo, una barra fija muestra las acciones principales (Guardar, Calidad, Audio, Descargar) y «Más» abre el resto en una hoja inferior. En pantallas anchas en horizontal (autoestéreos alps 8227L de 1024×600, tabletas) se usa otro diseño (`res/layout-w900dp-h480dp`): riel de navegación lateral, cuadrícula de 4 columnas y reproductor en dos paneles. En ese diseño la pantalla completa solo se activa con su botón.

Mantén pulsado cualquier vídeo de una lista para ver todas sus acciones.

Lo que **no** hace, a propósito: cuentas, recomendaciones, comentarios, analítica, telemetría ni publicidad. Las notificaciones solo muestran los controles del reproductor y el progreso de las descargas. Permisos: Internet, notificaciones, servicios en primer plano (reproducción y descargas) estado de la red y multidifusión Wi-Fi (para encontrar la Roku) y, solo en Android 9 o anterior, almacenamiento (para Música/YTClean). Los datos (guardados, listas, suscripciones, historial y ajustes) están en las preferencias privadas de la app y no se incluyen en copias de seguridad (`allowBackup=false`).

Privacidad: YouTube recibe la IP del teléfono y los vídeos que consultas, sin cuenta ni cookies de sesión (como con NewPipe). Con **Sugerencias al escribir** activado, `suggestqueries-clients6.youtube.com` recibe además lo que vas escribiendo en el buscador (no si es un enlace); las búsquedas recientes y los filtros no salen del teléfono. Con SponsorBlock activado, sponsor.ajay.app recibe tu IP y los 4 primeros caracteres del hash SHA-256 del ID del vídeo (compartidos por muchos vídeos). Este acceso no es conforme a las condiciones de servicio de YouTube; es un proyecto personal.

## Descargar e instalar

1. **Releases** del repositorio → la más reciente (`YT Clean 0.5.x-N`) → `YTClean.apk`. También queda como artefacto `YTClean-apk` en la ejecución de **Actions → APK Android**.
2. Ábrelo en el teléfono y permite instalar apps de orígenes desconocidos.
3. Para actualizar sin desinstalar, todas las versiones deben firmarse con la misma clave. Configúrala una vez como secreto del repositorio:

   ```bash
   keytool -genkeypair -keystore ytclean.keystore -alias ytclean -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=YT Clean"
   base64 -w0 ytclean.keystore > ytclean.keystore.b64     # en macOS: base64 -i ytclean.keystore
   ```

   En GitHub: **Settings → Secrets and variables → Actions → New repository secret**: `YC_KEYSTORE_BASE64` (contenido de `ytclean.keystore.b64`), `YC_KEYSTORE_PASSWORD` y `YC_KEY_ALIAS` (`ytclean`). Guarda la clave fuera del repositorio. Sin esos secretos, cada APK lleva una clave temporal y hay que desinstalar el anterior.

## Mantenimiento

YouTube cambia a menudo. Si la reproducción deja de funcionar, actualiza la versión de NewPipeExtractor en `android/app/build.gradle.kts` a la que use NewPipe en ese momento (`gradle/libs.versions.toml` del repositorio de NewPipe, clave `teamnewpipe-newpipe-extractor`) y, si cambió, el código de `potoken/` y de `player/YtMedia.kt` con su equivalente en NewPipe.

## Compilar en local

Con el SDK de Android y Java 17+: `cd android && ./gradlew assembleRelease`.

## Licencia

La app incluye LAME 3.100 (`app/src/main/cpp/lame`, LGPL-2.0-or-later, sin modificar; ver `VENDOR.md`), compilado con el NDK como biblioteca compartida.

La app Android incorpora NewPipeExtractor y código portado de NewPipe, ambos GPL-3.0-or-later, por lo que **la app Android se distribuye bajo GPL-3.0-or-later** (ver `android/LICENSE`). La aplicación web conserva su licencia.
