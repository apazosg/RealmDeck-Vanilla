# 009 — Web pública Realmdeck

Estado: implementada, publicada en https://realmdeck.fyi. Actualizada el 1 de enero de 2027 para anunciar RealmDeck Vanilla 0.4.2 y con autoactualización de versión/fecha/tamaño/enlaces desde la API de releases de GitHub (fallback estático 0.4.2 / 0.1.0): deployment `https://realmdeck-website-78hd1irjc-pelele.vercel.app`, `READY`, HTML SHA-256 `b9819797…`.

## Objetivo y alcance

Preparar la página pública de Realmdeck con descarga de los APK publicados y enlaces a los repositorios públicos, diferenciándola de la documentación técnica interna. La web se mantiene en inglés y presenta el proyecto personal, su origen para jugar con la esposa del autor y su estado en desarrollo, sin prometer compatibilidad universal.

## Requisitos confirmados

- FR-01: mostrar Realmdeck (WoW Forever) y RealmDeck Vanilla (Vanilla 1.12 · OctoWoW), con descarga directa de ambos APK publicados y enlaces a sus README y releases públicos.
- FR-02: explicar brevemente funciones y requisitos actuales de ambos builds, con tono personal y límites experimentales. Mostrar un aviso de proyecto independiente y no oficial, sin afiliación, patrocinio ni respaldo de Blizzard Entertainment ni OctoWoW, con atribución de las marcas de Blizzard.
- FR-03: incluir Vanilla/Classic en la página pública (decisión del usuario del 25 de diciembre de 2026), mencionando Vanilla 1.12/OctoWoW y los perfiles Classic Forever y Forever Plus de Realmdeck, incluidos metadatos y recursos. Esta ampliación pública no cambia los perfiles de la app ni la documentación técnica interna.
- FR-04: publicar la web en `https://realmdeck.fyi`, autorizado por la petición «despliegalo, como lo hacemos?». Usar un proyecto estático separado en Vercel sin desplegar las API del backend ni alterar los registros de correo del dominio.
- FR-05: ofrecer un enlace visible «Support on Ko-fi» junto a la descarga, dirigido a `https://ko-fi.com/realmdeck`, igual que en la app.
- NFR-01: página utilizable en móvil y escritorio, sin dependencias nuevas ni cambios en las API del backend.

## Aceptación y evidencia

| ID | Escenario | Verificación real |
|---|---|---|
| AC-01 | Abrir la portada y descargar las versiones anunciadas (FR-01) | Chromium/CDP: CTA visibles y URLs de descarga de Realmdeck 0.1.0 y RealmDeck Vanilla 0.1.0 correctas. |
| AC-02 | Leer presentación, requisitos y estado (FR-02) | Inspección del HTML y capturas completas: texto en inglés, origen personal y estado en desarrollo; sin promesas universales. Aviso independiente/no oficial visible en el footer del HTML, con referencia a las marcas de Blizzard y OctoWoW. |
| AC-03 | Inspeccionar contenido público (FR-03) | Búsqueda en `services/backend/public/**`: incluye Vanilla 1.12/OctoWoW, Classic Forever y Forever Plus conforme a la decisión del usuario. |
| AC-04 | Abrir en móvil y escritorio (NFR-01) | Chromium/CDP a 390×844, 320×700 y 1440×1000: sin desbordamiento horizontal ni enlaces vacíos; pasos y enlaces en la misma columna. |
| AC-05 | Acceder públicamente al dominio (FR-04) | Vercel `READY` y dominio `configured-correctly`; HTTPS anónimo HTTP 200 con certificado válido y SHA-256 del HTML idéntico al local. Comparación DNS: sólo se sustituyó el ALIAS de parking del apex por dos registros A; correo, NS y wildcard idénticos. Evidencia en [despliegue](../../docs/development/deployment.md#web-pública). |
| AC-06 | Apoyar el proyecto (FR-05) | HTTPS 200 y HTML publicado idéntico al local. Chromium/CDP en el dominio público a 390×844 y 1440×1000: «Support on Ko-fi» visible junto a la descarga, URL idéntica a la usada por la app y sin desbordamiento horizontal. |

**Límites:** la web se publicó como proyecto estático independiente; no se cambian código Android ni contratos de backend. La publicación y el acceso al HTML no constituyen una prueba del APK en dispositivo. Consulta [diseño](design.md) y [tareas](tasks.md).
