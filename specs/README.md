# Especificaciones y trabajo SDD

## Estado y fuentes

Este catálogo caracteriza el sistema existente mediante ingeniería inversa. Las siete specs iniciales son **baselines descriptivas**, no una aprobación de todos los comportamientos del código ni compromisos de producto. No se implementan mejoras en esta fase ni se crean tareas de implementación ficticias.

Las etiquetas comunes están en [evidencia y compatibilidad](../docs/domain/compatibility-evidence.md#etiquetas): **Implementado (inspección estática)**, **Verificado en ejecución**, **Reportado**, **Inferido**, **Pendiente** e **Inconsistente**. Los tests enlazados no se han ejecutado para esta documentación. Un resultado histórico debe conservar proyecto, revisión/dispositivo, fecha y alcance disponibles.

El código y configuración son la fuente principal de lo implementado; una petición o requisito confirmado determina lo deseado. Si difieren, registra la discrepancia y resuelve la decisión relevante antes de implementar: no elijas silenciosamente uno ni conviertas un posible defecto en criterio obligatorio.

## Catálogo del sistema existente

| ID | Capacidad | Puntos de entrada / pruebas |
|---|---|---|
| [001](001-client-installation-update/spec.md) | Detección, instalación y actualización del cliente | `GamePath`, `WowClientDownloader`; `WowClientDownloaderTest` |
| [002](002-runtime-launch-graphics/spec.md) | Preparación del contenedor, Wine/DXVK y gráficos | `prepareLaunch`, `WowGraphicsProfile`, `PanvkRuntimeFiles`; `GameConfigTest`, `WowGraphicsProfileTest` |
| [003](003-login-classic-forever/spec.md) | Credenciales oficial/Classic Forever, login y parcheo | `BattleNetSignIn`, `ForeverPatchWorker`, `ForeverPatchBridge`, core Rust; tests JVM de login y Rust |
| [004](004-input-controls/spec.md) | Teclado/IME, táctil, gamepad y controles de sesión | `XServerScreen`, `IMEInputReceiver`, `PhysicalControllerHandler`; tests de controles |
| [005](005-addons/spec.md) | Inventario e instalación local, CurseForge y WowUp | `ForeverAddons`, `ForeverAddonsService`, `services/backend/src/addons.ts`; `addons-search.test.mjs` cubre solo búsqueda backend |
| [006](006-diagnostics-performance/spec.md) | Captura, colas, envío, consulta y retención de informes | `Diagnostics`, handlers de reportes/purge, `lib/performance.ts`; sin suite específica de diagnósticos/performance |
| [007](007-apk-update/spec.md) | Comprobación y descarga de APK mediante releases | `AppUpdater`, callbacks del launcher; release 0.0.4 y asset corregido verificados; instalación Android pendiente; `AppUpdaterTest` |
| [008](008-ai-assistant/spec.md) | Chat de voz en WoW: agente con contexto social, búsquedas de jugadores, cuenta y saldo; sin lectura entrante | `wow/assistant`, `services/backend/src/assistant.ts`; compilación y sondas locales, validación en juego y despliegue pendientes |
| [009](009-public-website/spec.md) | Web pública Realmdeck | Landing estática publicada en `realmdeck.fyi`, proyecto Vercel separado y HTTPS verificado |
| [012](012-realmdeck-vanilla/spec.md) | RealmDeck Vanilla (OctoWoW / Vanilla 1.12): launcher, client download, touch addon, OctoWoW catalog and touch chat | `RealmDeckVanillaScreen`, `VanillaClientDownloader`, `VanillaAddonsScreen`, `VanillaChat`; no dedicated test suite |
| [013](013-realmdeck-monorepo/spec.md) | Monorepo: shared core, independent Forever and Vanilla applications | [Module boundaries](013-realmdeck-monorepo/design.md) · [Migration and verification](013-realmdeck-monorepo/tasks.md) — migration in progress |

**[010 — Experiencia móvil nativa](010-mobile-experience/spec.md).** Fase 1 cerrada: controles, addon y dictado local en lugar del flujo de chat de 008. [Diseño](010-mobile-experience/design.md) · [Tareas](010-mobile-experience/tasks.md). Fase 2 en observación: TFG, menú lateral y telemetría energética. [Pendientes](../TODO.md).

**[011 — ClassicAPI for Vanilla](011-classicapi/spec.md).** Direct WoW launch with ClassicAPI through Ultimate ASI Loader.

**[012 — RealmDeck Vanilla](012-realmdeck-vanilla/spec.md).** Separate `app.realmdeck.vanilla` build for Vanilla 1.12 on OctoWoW: client download, launch preparation, touch addon/HUD, OctoWoW add-on catalog, touch chat, settings, updates and feedback. Baseline from static inspection.

Las specs enlazan fuentes y pruebas concretas. El mapa transversal está en [arquitectura](../docs/architecture/overview.md), [datos](../docs/architecture/data-model.md), [integraciones](../docs/architecture/integrations.md) y [reglas observadas](../docs/domain/business-rules.md).

## Flujo para un cambio

For Android changes, use [013](013-realmdeck-monorepo/spec.md) to identify the owning module. Keep one spec per capability, not one copy per app. Record the shared behavior once, client differences where they apply, and verification results separately for Forever and Vanilla.

1. **Analizar la solicitud:** objetivo, resultado visible, alcance y decisiones ya tomadas. No ampliar el encargo ni volver a confirmar lo autorizado.
2. **Consultar contexto:** spec de la capacidad, instrucciones de [AGENTS.md](../AGENTS.md) y del módulo, código actual, callers, contratos y tests enlazados.
3. **Crear o actualizar `spec.md`:** separar baseline observada del cambio solicitado, asignar IDs a requisitos/escenarios y registrar dudas con consecuencias concretas.
4. **Resolver ambigüedades relevantes:** si cambian el comportamiento o criterio de aceptación, preguntar de forma breve antes de implementar esa parte. Registrar las decisiones del usuario y obtener autorización cuando corresponda a alcance nuevo o riesgo real; no introducir una aprobación ritual para cada paso.
5. **Diseñar en `design.md`:** solución mínima, componentes, datos/contratos y compatibilidad. No inventar capas, dependencias ni métricas objetivo.
6. **Descomponer en `tasks.md`:** tareas pequeñas con dependencias, archivos conocidos, escenarios que cubren y verificación concreta. No asignar escritura concurrente de los mismos archivos.
7. **Implementar:** respetar convenciones y alcance. Una baseline descriptiva no autoriza arreglar todos los comportamientos sospechosos que se encuentren.
8. **Validar:** pruebas existentes pertinentes y comprobaciones del cambio según [testing](../docs/development/testing.md). Nuevas pruebas solo si forman parte del encargo; no añadir suites ni herramientas por rutina. Diferenciar pasar una prueba unitaria, compilar y validar en dispositivo/servicio real.
9. **Actualizar documentación:** comportamiento final, contratos, decisiones y trazabilidad; conservar como pendientes los casos realmente no comprobados.
10. **Presentar evidencias:** archivos cambiados, escenarios verificados, comandos/cwd/resultados y límites. No declarar completada una tarea con un criterio no satisfecho; explicar bloqueos sin inventar éxito.

## Organización de especificaciones futuras

Actualiza la spec existente cuando cambie la misma capacidad; crea `NNN-nombre-corto/` con el siguiente ID libre para una capacidad distinta. No renombres IDs existentes. Junto a `spec.md`, crea `design.md` y `tasks.md` cuando haya un cambio que diseñar/implementar; las baselines no necesitan archivos vacíos. No se requiere herramienta o servicio SDD adicional.

Los siguientes esquemas se reutilizan proporcionalmente: si un apartado no aplica, explica por qué en lugar de inventar contenido.

### Specification — `spec.md`

```markdown
# NNN — Capacidad

Estado: baseline descriptiva / propuesta / requisitos confirmados / implementada.
Referencia de la solicitud o decisión y fecha; evidencia de ejecución, si existe.

## Objetivo y contexto
Problema, usuario/actor y resultado observable; alcance y exclusiones.

## Baseline y cambio solicitado
Qué hace hoy, con fuentes; qué debe cambiar según la solicitud.
Etiquetar hechos, inferencias, inconsistencias y pendientes por separado.

## Requisitos
FR-01: comportamiento funcional confirmado y origen de la decisión.
NFR-01: restricción no funcional confirmada, medible cuando corresponda.
Reglas de negocio y casos de uso; no deducir SLA/FPS/soporte universal.

## Contratos y errores
Entradas, salidas, modelos, validaciones, autorización y errores observables.

## Aceptación y casos límite
AC-01 (FR-01): Dado…, cuando…, entonces…; cómo comprobarlo.
Vincular escenarios normales, límites y errores a verificaciones pertinentes.
Distinguir caracterización existente de comportamiento deseado aprobado.

## Evidencias y decisiones pendientes
Fuentes reales y tests; decisión necesaria, su impacto y estado.
```

### Design — `design.md`

```markdown
# Diseño de NNN

## Enfoque y componentes
Requisitos cubiertos; archivos/componentes afectados y responsabilidades.
Decisiones y motivos específicos; no inventar alternativas descartadas.

## Modelos, contratos e integraciones
Cambios concretos en archivos/prefs/JSON/HTTP/JNI y extremos afectados.
Dependencias reales y tratamiento de errores/cancelación cuando aplique.

## Seguridad y rendimiento
Consecuencias del cambio, recursos y límites conocidos; dudas explícitas.

## Compatibilidad y migraciones
Compatibilidad de cliente, backend, runtime y datos según el área.
Migración o reversión cuando sea necesaria, con autorización correspondiente.

## Verificación
Escenario AC-xx → test/comando/ensayo; requisitos de entorno y límites.
```

### Tasks — `tasks.md`

```markdown
# Tareas de NNN

| ID / estado | Resultado y alcance | Depende de | Archivos conocidos | AC cubiertos | Verificación y finalización |
|---|---|---|---|---|---|
| T-01 / pendiente | Cambio implementable concreto | Ninguna o T-xx | Rutas reales | AC-01 | Comando o ensayo y resultado exigido |

## Evidencia de ejecución
Tarea, revisión cuando se conozca, cwd, comando/ensayo, resultado y limitaciones.
Marcar completada solo con evidencia; identificar bloqueos y decisiones abiertas.
```

## Mantenimiento y criterio de finalización

- Mantener trazabilidad solicitud → requisito → escenario → tarea → evidencia; los IDs ayudan, no requieren automatización nueva.
- Revisar referencias al cambiar símbolos/contratos y sincronizar documentación entre módulos afectados sin duplicarla.
- No declarar vulnerabilidad, defecto confirmado ni compatibilidad de hardware a partir de una sospecha o test no ejecutado.
- En cambios solo documentales, comprobar contenido contra fuentes, enlaces relativos y diff basta; no ejecutar descargas, parches de memoria, ADB ni despliegues para validar Markdown.
- Auditoría técnica, evaluación agéntica y roadmap quedan para las fases 3 y 4; este catálogo no las sustituye.
