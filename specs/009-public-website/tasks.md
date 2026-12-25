# Tareas de 009

| ID / estado | Resultado | Archivos | Aceptación / evidencia |
|---|---|---|---|
| T-01 / completada | Landing personal en inglés con descarga y enlaces públicos, sin menciones excluidas | `services/backend/public/index.html` | AC-01–AC-03: inspección y búsqueda del contenido público. |
| T-02 / completada | Verificación local móvil/escritorio y corrección de alineación de los pasos | Mismo HTML | AC-04: Chromium/CDP, HTTP 200, sin desbordamiento ni errores; enlaces inline en su columna. |
| T-03 / completada | Documentar ubicación, alcance y evidencia sin atribuir publicación | Esta spec y `docs/development/deployment.md` | Enlaces relativos y `git diff --check`. |
| T-04 / completada | Publicar en proyecto estático separado y conectar el dominio conservando correo y backend | Staging externo, Vercel y registro DNS raíz | AC-05: despliegue READY, HTTPS 200 con certificado válido y contenido correcto; comparación DNS antes/después. |
| T-05 / completada | Añadir y publicar el enlace de apoyo en Ko-fi junto a la descarga | HTML y proyecto estático existente | AC-06: enlace visible y URL correcta en la web pública, Chromium/CDP móvil/escritorio y HTTPS 200. |
| T-06 / completada | Actualizar la web pública para incluir RealmDeck Vanilla (Vanilla 1.12 · OctoWoW) y los perfiles Classic Forever/Forever Plus, con ambos APK 0.1.0 y funciones actuales | `services/backend/public/index.html`, spec y diseño | AC-01–AC-05: deployment `dpl_DqBvbCkZJmHQq18d9Qd7nMBQjLX5` READY, HTTPS 200 y HTML idéntico al local (`b10130db…`) en móvil, pequeño y escritorio. |

## Evidencia de ejecución

2 de diciembre de 2026, raíz del repositorio: Chromium headless/CDP a 390×844 y 1440×1000 contra servidor HTTP local. Capturas completas en `/tmp/opencode/realmdeck-mobile-full.png` y `/tmp/opencode/realmdeck-desktop-full.png`. La revisión visual detectó enlaces separados por el grid de los pasos; se envolvió cada texto en un `span` y se volvió a verificar ese cambio.

Las tareas T-01–T-03 no incluyeron despliegue ni cambios DNS. Tras la autorización del usuario, T-04 publicó únicamente el HTML en el proyecto separado `realmdeck-website`, deployment `dpl_H4MSiP6Ch1oHmwfB4eY8cKBAVyPJ`. `curl` anónimo a `https://realmdeck.fyi/` devolvió HTTP 200 y `openssl s_client -verify_return_error` validó el certificado. El HTML servido y el local tienen SHA-256 `c15c5fe34b0e4dd965ece739064a711f8583eb14aeb5d5140568e23080eb7a5c`. Las capturas DNS antes/después confirman únicamente el reemplazo del ALIAS de parking del apex por dos A; NS, wildcard y correo idénticos. El backend no se desplegó. Detalles en [despliegue](../../docs/development/deployment.md#web-pública).

T-05 añadió el enlace Ko-fi existente en la app y publicó el deployment `dpl_8XSbdMKTUTrFJyXww8NDWF4UDiET`, `READY`. El HTML público coincidió con el local, SHA-256 `01396d1125b4d6dde6fd978477475ebbc01f727b94b89022c7a9556eab21d61f`, con HTTPS 200. Chromium/CDP verificó el enlace visible sin desbordamiento a 390×844 y 1440×1000; capturas revisadas en `/tmp/opencode/realmdeck-kofi-mobile.png` y `realmdeck-kofi-desktop.png`. No se cambió DNS ni backend para esta actualización.

## Evidencia de ejecución (actualización 25 de diciembre de 2026)

La decisión del usuario del 25 de diciembre de 2026 («aprovechamos para actualizar la web pública? creo que solo hace referencia a forever» → «Incluir Vanilla/Classic») amplía FR-03. Chromium/CDP local a 390×844, 320×700 y 1440×1000: sin desbordamiento horizontal ni enlaces vacíos; las dos tarjetas de versión, los ocho bloques de funciones y ambos CTA de descarga visibles. Capturas completas en `/tmp/opencode/realmdeck-mobile-full.png`, `/tmp/opencode/realmdeck-small-full.png` y `/tmp/opencode/realmdeck-desktop-full.png`.

Se publicó únicamente el HTML en el proyecto estático `realmdeck-website` mediante el deployment `dpl_DqBvbCkZJmHQq18d9Qd7nMBQjLX5` (`READY`, producción). `https://realmdeck.fyi/` respondió HTTP 200 con certificado válido (`Verify return code: 0`) y HTML servido idéntico al local, SHA-256 `b10130db6c4be5c66ba8a09309adc7b38797c7fe20af3e4f453b00165a1a5d1e`. La comprobación Chromium/CDP contra el dominio público a 390×844, 320×700 y 1440×1000 confirmó las dos tarjetas, ambos botones de descarga, ocho funciones, sin desbordamiento horizontal ni enlaces vacíos. No se desplegó el backend ni se cambiaron DNS o correo.

**Estado publicado posterior (2 de diciembre de 2026):** el deployment actual `dpl_7p4fCKS5BD9BKR6TYN2a9S5M9hhy` está `READY`; HTTPS anónimo devolvió 200 y el HTML servido tiene SHA-256 `9d926b7fa3323d853f2f6587bb77746be74da37bdbaa3a6b29e22bfbe0be39a8`. El enlace Ko-fi y la descarga se mantienen; el único cambio visible fue el tamaño anunciado del APK, de ~385 a ~175 MiB tras corregir el asset de v0.0.4. Evidencia completa en [despliegue](../../docs/development/deployment.md#web-pública).
