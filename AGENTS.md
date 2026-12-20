# Entrada para agentes

Realmdeck (WoW Forever Mali) es un launcher Android para el cliente Windows ARM64 de WoW Forever sobre Wine/Proton y DXVK, con perfiles Mali/PanVK y Adreno/Turnip, modos opcionales Classic Forever y Forever Plus, backend Vercel y web pública en [realmdeck.fyi](https://realmdeck.fyi). El soporte de dispositivos es experimental: configuración implementada no significa juego verificado.

## Mapa y contexto mínimo

| Ruta | Responsabilidad / documento de entrada |
|---|---|
| `app/src/main/java/app/gamenative/ui/screen/wow/` | Launcher, instalación, login y addons; [dominio](docs/domain/overview.md) |
| `app/src/main/java/app/gamenative/ui/screen/xserver/`, `app/src/main/java/com/winlator/` | Sesión, contenedores, entrada y presentación; [componentes](docs/architecture/components.md) |
| `app/src/main/cpp/`, `app/src/{main,modern}/jniLibs/` | Fuentes nativas y binarios empaquetados; [runtime](docs/architecture/runtime-native.md) |
| `native/forever-patcher/` | Rust JNI/core y contrato Classic Forever; [instrucciones locales](native/forever-patcher/AGENTS.md) |
| `services/backend/` | APIs de addons, asistente e informes, con Supabase; [instrucciones locales](services/backend/AGENTS.md) |
| `services/backend/public/index.html` | Landing pública, descarga APK y Ko-fi; proyecto estático Vercel `realmdeck-website`, separado del backend; [spec 009](specs/009-public-website/spec.md) y [despliegue](docs/development/deployment.md#web-pública) |
| `tools/` | Preparación de runtime, build JNI y sincronización ADB |
| `app/src/test/`, `app/src/androidTest/` | Pruebas JVM e instrumentadas; [pruebas](docs/development/testing.md) |
| `specs/` | [Catálogo, plantillas y procedimiento SDD](specs/README.md) |
| `docs/architecture/`, `docs/domain/`, `docs/development/` | [Arquitectura](docs/architecture/overview.md), [reglas observadas](docs/domain/business-rules.md), [puesta en marcha](docs/development/getting-started.md) |

`README.md`, `MALI_PORT.md`, `PRUEBAS_Y_PROBLEMAS.md` y `.agents/planning/` contienen antecedentes con estados diferentes; consulta [evidencia de compatibilidad](docs/domain/compatibility-evidence.md). No tomes un plan histórico como instrucción vigente ni una baseline como requisito aprobado.

## Tecnologías y comandos

Kotlin 2.1.21/Java 17, Compose/Hilt, Gradle 8.12.1/AGP 8.8.0; variante `modern`, ARM64, API mínima 29 y target 36. Rust JNI se construye aparte; backend TypeScript con lockfile npm. Requisitos, preparación y ejecución Android: [getting-started](docs/development/getting-started.md).

Desde la raíz, después de preparar SDK y componentes:

```bash
./gradlew assembleModernDebug
./gradlew :app:testModernDebugUnitTest --tests 'app.gamenative.ui.screen.wow.WowGraphicsProfileTest'
cargo test --manifest-path native/forever-patcher/core/Cargo.toml --locked
```

Desde `services/backend/`: `npm ci`, `npm run typecheck`, `npm run build`. Son comandos documentados, no resultados de esta fase. Lint, instrumentación y límites de pruebas: [testing](docs/development/testing.md). Firma y publicación: [deployment](docs/development/deployment.md).

## Convenciones y límites arquitectónicos

- **Criterio permanente de RealmDeck:** Forever y Classic (Vanilla) deben compartir una única base de código en la medida de lo posible. Implementa una sola vez el launcher, la interfaz táctil, los ajustes, el chat, los addons y cualquier lógica común. Reutiliza lo existente en ambos clientes; separa únicamente lo que exijan diferencias reales del cliente (arranque, API de Lua, CVars). Este criterio también se aplica al código ya existente.

- Sigue [las convenciones configuradas](docs/development/conventions.md), `.editorconfig` y los patrones del área afectada; cambios mínimos sin refactors, herramientas o dependencias ajenos al encargo.
- Distingue APK, archivos del juego y componentes del runtime. Gradle empaqueta JNI precompilado; no está configurado para reconstruir automáticamente CMake ni Rust.
- No confundas el renderer Android/XServer con el driver Vulkan del juego, ni el parcheador Classic Forever con el driver gráfico.
- Conserva la separación de credenciales oficial/Classic Forever y contrasta cambios de contrato en ambos extremos Android/backend o Kotlin/Rust.
- Documenta en español esta base SDD, conservando símbolos técnicos. La exigencia histórica de inglés del README no cambia el idioma expresamente solicitado para estos entregables.
- Distingue inspección estática, ejecución con evidencia, reportes, inferencias y pendientes según [las etiquetas](docs/domain/compatibility-evidence.md#etiquetas); no inventes requisitos, soporte ni resultados.

## Procedimiento y finalización

1. Acota la solicitud; localiza la spec, fuentes y pruebas del área sin releer todo el repositorio.
2. Sigue [el flujo SDD](specs/README.md#flujo-para-un-cambio): especificación, ambigüedades relevantes resueltas, diseño y tareas proporcionales al cambio.
3. Implementa solo lo autorizado. En fases documentales, no cambies código funcional, tests ni dependencias.
4. Ejecuta las comprobaciones pertinentes al cambio, no suites ajenas por rutina. Para documentación, revisa enlaces, referencias y diff; para código, usa las pruebas del área y build/lint pertinentes descritos en la guía.
5. Actualiza spec/docs afectadas; comprueba `git diff --check` y que no haya cambios ajenos. Informa cambios, comandos/resultados reales y límites no verificados, sin atribuirte ensayos históricos.

## Operaciones con consecuencias

No publiques APKs, despliegues, notas de release ni cambios de seguridad fuera de la autorización del usuario; las notas públicas requieren aprobación expresa según README. Explica y confirma migraciones incompatibles o acciones con riesgo real de pérdida de datos, dinero o producción si no están ya autorizadas. No reconfirmes trabajo local incluido en el encargo.

`tools/sync_wow_to_device.sh` **borra archivos remotos de `Data/` ausentes en el origen**; desinstalar para cambiar firma puede perder datos locales. No ejecutes esas acciones como parte implícita de una comprobación. No publiques credenciales, claves de firma, valores de entorno ni archivos del juego. Detalles y configuración: [despliegue](docs/development/deployment.md).
