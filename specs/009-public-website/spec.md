# 009 — Web pública Realmdeck

Estado: implementada, publicada en https://realmdeck.fyi y verificada el 2 de diciembre de 2026.

## Objetivo y alcance

Preparar la página pública de Realmdeck con descarga del APK 0.0.4 y enlaces al repositorio público, diferenciándola de la documentación técnica interna. La web se mantiene en inglés y presenta el proyecto personal, su origen para jugar con la esposa del autor y su estado en desarrollo, sin prometer compatibilidad universal.

## Requisitos confirmados

- FR-01: mostrar Realmdeck, descarga directa del APK publicado y enlaces al README y releases públicos.
- FR-02: explicar brevemente funciones y requisitos actuales, con tono personal y límites experimentales. Mostrar un aviso de proyecto independiente y no oficial, sin afiliación, patrocinio ni respaldo de Blizzard Entertainment, con atribución de sus marcas.
- FR-03: no hablar de servidores privados ni mencionar Classic Forever o Forever Plus en la página pública, incluidos metadatos y recursos. Esta restricción no cambia los perfiles de la app ni la documentación interna.
- FR-04: publicar la web en `https://realmdeck.fyi`, autorizado por la petición «despliegalo, como lo hacemos?». Usar un proyecto estático separado en Vercel sin desplegar las API del backend ni alterar los registros de correo del dominio.
- FR-05: ofrecer un enlace visible «Support on Ko-fi» junto a la descarga, dirigido a `https://ko-fi.com/realmdeck`, igual que en la app.
- NFR-01: página utilizable en móvil y escritorio, sin dependencias nuevas ni cambios en las API del backend.

## Aceptación y evidencia

| ID | Escenario | Verificación real |
|---|---|---|
| AC-01 | Abrir la portada y descargar la versión anunciada (FR-01) | Chromium/CDP: CTA visible y URL `https://github.com/apazosg/Realmdeck-Android/releases/download/v0.0.4/Realmdeck-Android-0.0.4.apk` correcta. El asset actual de v0.0.4 fue sustituido y su descarga/hash se verificaron; la publicación se documenta en [despliegue](../../docs/development/deployment.md#apk-android) y [spec 007](../007-apk-update/spec.md). |
| AC-02 | Leer presentación, requisitos y estado (FR-02) | Inspección del HTML y capturas completas: texto en inglés, origen personal y estado en desarrollo; sin promesas universales. Aviso independiente/no oficial visible en el footer del HTML, con referencia a las marcas de Blizzard. |
| AC-03 | Inspeccionar contenido público (FR-03) | Búsqueda en `services/backend/public/**`: sin menciones a servidores privados ni a los dos nombres excluidos. |
| AC-04 | Abrir en móvil y escritorio (NFR-01) | Chromium/CDP a 390×844 y 1440×1000: HTTP 200, sin desbordamiento horizontal, errores de consola ni solicitudes fallidas; pasos y enlaces en la misma columna. |
| AC-05 | Acceder públicamente al dominio (FR-04) | Vercel `READY` y dominio `configured-correctly`; HTTPS anónimo HTTP 200 con certificado válido y SHA-256 del HTML idéntico al local. Comparación DNS: sólo se sustituyó el ALIAS de parking del apex por dos registros A; correo, NS y wildcard idénticos. Evidencia en [despliegue](../../docs/development/deployment.md#web-pública). |
| AC-06 | Apoyar el proyecto (FR-05) | HTTPS 200 y HTML publicado idéntico al local. Chromium/CDP en el dominio público a 390×844 y 1440×1000: «Support on Ko-fi» visible junto a la descarga, URL idéntica a la usada por la app y sin desbordamiento horizontal. |

**Límites:** la web se publicó como proyecto estático independiente; no se cambian código Android ni contratos de backend. La publicación y el acceso al HTML no constituyen una prueba del APK en dispositivo. Consulta [diseño](design.md) y [tareas](tasks.md).
