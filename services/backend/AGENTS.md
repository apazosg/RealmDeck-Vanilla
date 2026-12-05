# Instrucciones locales

- Mantén handlers HTTP en `api/` y lógica compartida en `src/` (addons) o `lib/` (rendimiento), respetando la configuración estricta de `tsconfig.json` y el lockfile npm.
- Consulta [convenciones](../../docs/development/conventions.md), [pruebas](../../docs/development/testing.md) y [despliegue](../../docs/development/deployment.md) para comandos, evidencia y configuración de secretos.
- `public/index.html` es la landing de [realmdeck.fyi](https://realmdeck.fyi), con descarga APK y [Ko-fi](https://ko-fi.com/realmdeck). Se publica copiando solo ese HTML a un staging independiente para el proyecto Vercel `realmdeck-website`, separado de `wow-forever-mali-backend`; su ubicación en esta carpeta no implica desplegar las APIs al actualizar la web. Alcance y procedimiento: [spec 009](../../specs/009-public-website/spec.md) y [web pública](../../docs/development/deployment.md#web-pública).
- No registres ni publiques valores de entorno; `.env.example` enumera nombres, no credenciales.
- Las instrucciones globales del repositorio prevalecen; no contradigas sus límites ni amplíes el alcance sin autorización.
