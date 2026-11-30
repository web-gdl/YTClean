# Historial de cambios

## 0.12.0 — 2026-11-30

- Android, **búsquedas recientes y sugerencias**: al tocar el buscador aparecen tus últimas 20 búsquedas (solo en el teléfono; pulsación larga para quitar una). Mientras escribes, las que coinciden y las **sugerencias de YouTube** (250 ms después de la última tecla; no se envían enlaces). La flecha ↖ completa el buscador sin buscar. Las dos cosas se desactivan en Ajustes → Privacidad, y «Borrar historial» borra también las búsquedas.
- Android, **filtros de búsqueda** bajo el buscador: **Ordenar** (relevancia, más vistos, más recientes), **Fecha** (última hora a este año), **Tipo** (vídeos, en directo, canales, listas) y **Duración** (< 4, 4-20, > 20 min). Se mantienen entre búsquedas mientras la app está abierta y el filtro activo se ve marcado.
  - «Más recientes» ordena en el teléfono los resultados más relevantes (YouTube retiró el orden por fecha en 2025); la fecha se vuelve a comprobar en el teléfono porque YouTube deja pasar resultados antiguos.
  - **Canales y listas** en los resultados, con su insignia (CANAL / LISTA) y suscriptores o número de vídeos; se abren en su pantalla, y la pulsación larga ofrece suscribirse o ir al canal. Las mezclas automáticas («Mix») no se muestran.
- Los valores de los filtros son los que comprueba cada semana contra YouTube real la prueba de contrato de YT Clean para Roku; pruebas de la lógica en la JVM (`./gradlew testReleaseUnitTest`), ejecutadas en CI antes de compilar.

## 0.11.0 — 2026-11-30

- Android, **Enviar a Roku → YT Clean para Roku**: si la Roku tiene instalada [YT Clean para Roku](https://github.com/web-gdl/RokuYTclean), aparece como primera opción («sin anuncios»). Con la app abierta en la tele el vídeo va directo a ella (su servidor en el puerto 9087), sin depender del control por apps móviles de la Roku; con la app cerrada, la Roku la abre (ECP `launch/dev`). La tele sigue desde el punto en que iba el vídeo en el teléfono (salvo directos o cerca del final).
- **Corregido**: si la Roku no respondía (por ejemplo, porque cambió de IP), «Enviar a Roku» mostraba un error técnico cortado («failed to connect to … port 8060 …»). Ahora:
  - si la IP guardada ya no responde, la busca de nuevo en la Wi-Fi (YT Clean abierta o la Roku con el mismo nombre) y actualiza la IP guardada;
  - comprueba la Roku antes de mostrar las opciones y solo ofrece las que puede usar (la app de YouTube y el reproductor de la Roku necesitan el control por apps móviles);
  - si nada funciona, explica en un diálogo qué revisar: tele encendida, misma Wi-Fi, IP nueva o el ajuste **Control por aplicaciones móviles → Acceso a la red: «Activado»** (Roku OS 14.1+; «Limitado» no permite pulsar teclas).

## 0.10.0 — 2026-11-15

- Android: **«Vistos recientemente» en la pantalla de inicio**. Al abrir la app se muestran debajo del buscador los últimos 30 vídeos reproducidos (cuadrícula en el autoestéreo), con «Ver todo» para el historial completo. Al buscar se sustituyen por los resultados y vuelven al borrar el texto del buscador.
- El historial pasa a estar **activado por defecto** (sigue guardándose solo en el teléfono; se desactiva o se borra en Ajustes → Privacidad). Si está desactivado, el inicio ofrece «Activar historial».

## 0.9.1 — 2026-11-03

- Android, **Enviar a Roku**: si la app de YouTube de la Roku estaba cerrada, al abrirse se quedaba en «Agregar una cuenta» y no reproducía el vídeo. Ahora YT Clean **entra como invitado** con las teclas del control (Abajo → OK en «Mirar como invitado») y vuelve a enviar el vídeo. Antes de pulsar nada comprueba si la Roku ya está reproduciendo (`query/media-player`), y si la app ya estaba abierta no pulsa ninguna tecla. Si la Roku no confirma la reproducción, explica qué hacer.

## 0.9.0 — 2026-11-03

- Android: **Enviar a Roku**. Desde «Más» en el reproductor o con la pulsación larga de cualquier vídeo, busca las Roku de la red Wi-Fi (SSDP) o acepta su IP, y recuerda la última usada.
  - **En la app de YouTube de la Roku** (recomendado): abre ese vídeo allí (ECP `launch/837`). Puede mostrar anuncios, porque es la app oficial de la Roku.
  - **Sin anuncios, con el reproductor de la Roku** (experimental): la Roku reproduce directamente el MP4 combinado del vídeo (normalmente 360p) o el HLS de los directos.
  - Al enviar, el vídeo se pausa en el teléfono. La comunicación es solo local (IPv4 privadas, puerto 8060), con sockets propios para no permitir HTTP sin cifrar al resto de la app. Si la Roku rechaza el control, la app explica qué ajuste cambiar en ella.
- Permisos nuevos: estado de la red y multidifusión Wi-Fi (para encontrar la Roku).

## 0.8.1 — 2026-10-30

- Android: **YT Clean puede abrir cualquier enlace de YouTube por defecto**: todas las rutas de youtube.com, www/m/music.youtube.com, youtu.be y youtube-nocookie.com (http y https) y los enlaces `vnd.youtube:`. Las búsquedas (`/results?search_query=`) se abren como búsqueda y el texto compartido sin enlace se busca.
- Nuevo ajuste **Enlaces → Abrir enlaces de YouTube con YT Clean** que muestra si está activado y lleva a «Abrir de forma predeterminada» (Android 12+ solo permite activarlo al usuario). Al abrir la app por primera vez se ofrece una vez.

## 0.8.0 — 2026-10-29

- Android: **descarga en MP3** de vídeos y listas de reproducción, convertida en el propio teléfono (sin servidor ni FFmpeg): el audio se decodifica con MediaCodec y se codifica con **LAME 3.100** (nativo, ARM). Etiqueta ID3v2.3 con título, canal (artista), lista (álbum) y portada; se guarda en **Música/YTClean** (y en una subcarpeta con el nombre de la lista), visible para los reproductores de música.
  - Desde el botón Descargar del reproductor, la pulsación larga de cualquier vídeo, el icono de descarga de Guardados, Historial y las listas locales, y la nueva pantalla de **listas de YouTube** (abre enlaces `playlist?list=` compartidos o pegados) con «Reproducir todo» y «Descargar MP3».
  - Los MP3 se convierten **de uno en uno** en una cola en segundo plano (pensado para equipos con 1 GB de RAM como el 8227L); un vídeo que falle no detiene el resto.
  - Calidad configurable en Ajustes → Descargas: 128, 192 (por defecto), 256 o 320 kbps.

## 0.7.0 — 2026-10-29

- Android: **diseño para pantallas anchas en horizontal**, pensado para autoestéreos alps **8227L** (área de 1024×534 dp con 1 dp = 1 px); también se aplica a tabletas en horizontal (≥ 900×480 dp, `res/*-w900dp-h480dp`).
  - Navegación en un **riel lateral** en lugar de la barra inferior (gana 80 dp de alto) y listas de vídeos en **cuadrícula de 4 columnas**.
  - **Reproductor en dos paneles**: vídeo de 660×371 con la barra de acciones y la cola debajo, y título, canal y descripción a la derecha. Todo a la vista sin desplazar; la pantalla completa se activa con su botón.
- Iconos vectoriales propios para Buscar, Suscripciones y Biblioteca.

## 0.6.0 — 2026-10-29

- Android: nueva **barra de acciones del reproductor**. Sustituye la fila de botones que había que deslizar (muchos usuarios no veían «Descargar», «A una lista» ni «Compartir») por cinco acciones fijas con icono y texto, todas visibles: Guardar · Calidad · Audio · Descargar · Más. «Más» abre una hoja inferior con Añadir a una lista, Compartir, Ver la cola e Ir al canal. Guardado y Solo audio se marcan con el color de acento cuando están activos.

## 0.5.1 — 2026-10-29

- Android: **país o región** del contenido en Ajustes (como en LibreTube): automático (país del teléfono) o cualquiera de los países que admite YouTube. Afecta a los resultados de búsqueda, novedades y textos de fecha; se aplica al momento.

## 0.5.0 — 2026-10-29

- Android: el vídeo en horizontal queda centrado y ocupa la pantalla; APK de 12,2 a 4,2 MB (R8, recursos solo es/en, sin metadatos de dependencias); limpieza de código; README con descarga directa e ilustraciones.

## 0.4.0 — 2026-10-29

App Android, funciones al estilo LibreTube:
- **Segundo plano**: el reproductor vive en un servicio con MediaSession; controles en la notificación y la pantalla de bloqueo (anterior/reproducir/siguiente).
- **Suscripciones locales** sin cuenta y pestaña de novedades (pestaña «Vídeos» de cada canal, en paralelo).
- **SponsorBlock** con consulta por prefijo de hash (privacidad); salta patrocinios, autopromoción, recordatorios y partes sin música. Desactivable.
- **Listas locales** (crear, añadir, quitar, reproducir todo, aleatorio) y **cola** (reproducir a continuación, añadir a la cola, ver/saltar, avance automático).
- **Subtítulos** (VTT/TTML) seleccionables en el reproductor; opción para activarlos por defecto.
- **Descargas** de audio (M4A) o vídeo MP4 hasta la calidad elegida (vídeo + audio unidos sin recodificar) a Descargas/YTClean, con progreso en la notificación.
- **Shorts** ocultables (por defecto ocultos) e **historial** opcional (desactivado por defecto).
- Navegación inferior: Buscar · Suscripciones · Biblioteca; pantalla de ajustes.

## 0.3.0 — 2026-10-29

- **App Android nativa** (`android/`, Kotlin): sustituye al envoltorio Capacitor, que no era práctico (sin fuente configurada no buscaba). Busca y reproduce al instalarla: NewPipeExtractor en el teléfono, ExoPlayer/Media3 con manifiestos DASH, PoToken por WebView y peticiones como las de NewPipe. Canales, guardados, calidad, solo audio, pantalla completa, imagen en imagen y enlaces compartidos. Licencia GPL-3.0-or-later para la app Android.

## 0.2.0 — 2026-10-29

- **APK Android** (Capacitor 8): flujo `android.yml` que compila y publica un APK firmado en Releases; botón Atrás nativo; icono propio; CSP del APK con acceso solo a `http://127.0.0.1:8787`; `npm run local:android` para el servicio en Termux. Pages pasa a ejecución manual (repositorio privado).

- **Modo local** (`local/`, `npm run local`): servicio Node sin dependencias que sirve la web y expone `/local/*` con yt-dlp como motor: búsqueda, canales y listas sin clave ni terceros; resolución de flujos; proxy con Range para reproducción inmediata y solo audio; descarga a caché en alta calidad (ffmpeg) con progreso; subtítulos VTT; miniaturas reenviadas.
- **Reproductor local** con `<video>` nativo: calidad, solo audio, descarga y reproducción, subtítulos, velocidad, imagen en imagen, Media Session; cambio por vídeo entre reproductor local y oficial.
- Nuevo proveedor «Servicio local (yt-dlp)» y ajustes de dirección del servicio, modo de reproductor y caché.
- CSP: `media-src 'self'` (antes `'none'`). Inventario y página de privacidad actualizados con el servicio local.
- Pruebas: servicio local completo con yt-dlp simulado (sin red), proveedor y reproductor local. 64 pruebas unitarias.
- Correcciones de la revisión independiente: la Data API envía solo el origen como referrer (las claves restringidas por sitio web fallaban); la fachada ya no pide miniaturas a Google con Invidious/Piped/servicio local; palabras de 11 letras («programador») ya no se toman por IDs; rutas con codificación inválida y errores de render no dejan la pantalla en blanco (ErrorBoundary); `color-scheme` sigue al tema forzado; el historial se registra al reproducir (también en modo enlace directo); guardados sin URL de miniatura persistida; deduplicación de la primera página; listas en `watch?list=`; errores 403/429 con mensajes correctos; `<noscript>` sin estilo en línea; sin `interest-cohort` en Permissions-Policy; foco al cambiar de página; Node ≥ 20.19.
- Correcciones menores: entrada de enlace directo sin validación `type=url`; respaldo de `color-mix` y `:has` para navegadores antiguos.

## 0.1.0 — 2026-10-29

Primera versión.

- Portada con búsqueda (solo al enviar) y apertura de enlaces directos sin configuración.
- Fuentes de datos intercambiables: YouTube Data API v3 (clave propia), Invidious y Piped, con prueba de conexión desde Ajustes.
- Páginas de resultados, vídeo, canal (incluidos `@handles`), lista de reproducción, guardados, ajustes y privacidad.
- Reproductor: fachada que no carga nada hasta pulsar ▶; iframe de `youtube-nocookie.com` con sandbox y permisos mínimos; reproducción de listas completas en el reproductor oficial; avisos de vídeo privado, no insertable, con restricción de edad o geográfica.
- Datos locales: ajustes, guardados e historial opcional (desactivado por defecto) en `localStorage`, con borrado total.
- Tema claro/oscuro/sistema, miniaturas desactivables, subtítulos e idioma del reproductor.
- Seguridad: CSP estricta en producción, cabeceras en `_headers`, peticiones sin credenciales ni referrer, inventario de conexiones verificado en la compilación.
- Pruebas unitarias (Vitest) y de extremo a extremo (Playwright), CI y publicación en GitHub Pages.
