# Instrucciones locales

- Mantén handlers HTTP en `api/` y lógica compartida en `src/` (addons) o `lib/` (rendimiento), respetando la configuración estricta de `tsconfig.json` y el lockfile npm.
- Consulta [convenciones](../../docs/development/conventions.md), [pruebas](../../docs/development/testing.md) y [despliegue](../../docs/development/deployment.md) para comandos, evidencia y configuración de secretos.
- No registres ni publiques valores de entorno; `.env.example` enumera nombres, no credenciales.
- Las instrucciones globales del repositorio prevalecen; no contradigas sus límites ni amplíes el alcance sin autorización.
