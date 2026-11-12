# 006 — Diagnósticos y rendimiento

**Estado:** baseline descriptivo de implementación observada; no constituye requisito aprobado.

## Objetivo y alcance

Caracterizar captura local, cola y envío eventual de informes y muestreo de rendimiento. No fija SLA, presupuesto de rendimiento, retención legal ni obligación de telemetría.

## Comportamiento implementado (inspección estática)

`Diagnostics.initialize` programa mantenimiento periódico vía WorkManager y limpieza local. Una sesión de juego genera ID/contexto con build, región, modo, GPU/driver y configuración disponible; identidad de driver se calcula como hash de archivos `.so`. El muestreo de performance y los logs gráficos se acotan y acumulan; `report` captura snapshot, eventos, stack y logs/adjuntos en cola local. Worker de subida procesa la cola y worker cleanup poda; la API incluye verificación de acuse, descarte/reintento y el código contiene endpoints/esquemas de envío.

### Contratos HTTP observados

| Ruta | Entrada y validaciones | Salida y errores |
|---|---|---|
| `POST /api/diagnostics/reports` | JSON `schemaVersion:1`; UUID `reportId`/`installationId`/`sessionId`; `occurredAt` UTC; `source` login/launch/install/update/patch/crash/guest; `error.code/message`; `context.device`; array `events` y adjuntos opcionales. Máximo 1 MiB. | Nuevo: 201 `{reportId,stored:true}`; reintento idéntico: 200; conflicto de misma ruta/ID y distinto contenido: 409. JSON/esquema inválido: 400; tipo de contenido: 415; exceso de tamaño: 413. |
| `GET /api/diagnostics/reports` | Bearer `DIAGNOSTICS_READ_TOKEN`; filtros `installationId`, `sessionId`, `reportId` (requiere ambos IDs), `cursor` y `device`. | Reporte individual o lista de hasta 100 con `cursor/hasMore`; IDs/filtros inválidos: 400, token inválido: 401, reporte inexistente: 404. |
| `POST /api/performance/reports` | JSON `schemaVersion:1` y lote de 1–100 reportes: UUID, tiempos ordenados, contexto app/build/device/game y métricas de fuente/duración/frames, FPS/percentiles, histograma de 1002 elementos y contadores consistentes. Máximo 1 MiB. | Acuse `{stored:true,reportIds:[...]}`; conflictos: 409, esquema/lote inválido: 400, exceso de tamaño: 413, tipo de contenido: 415. |
| `GET /api/performance/reports` | Mismo token de lectura; `kind` admite `reports`, `sessions` o `daily`, filtros de instalación/sesión/modelo/tiempo/cursor y comparación `compareSince/compareUntil` con periodos acotados/no solapados. | Datos y paginación/comparación según filtros; token inválido: 401, consulta inválida: 400. |

La ingesta POST no exige token de cliente; GET sí exige el token de lectura. Almacenamiento privado en Vercel Blob mediante `BLOB_READ_WRITE_TOKEN`; configuración ausente/fallos de almacenamiento pueden devolver 503. Los handlers de mantenimiento `/api/diagnostics/purge` y `/api/performance/purge` requieren Bearer `CRON_SECRET`, no restringen explícitamente el método HTTP en su código y no usan el token de lectura.

Diagnósticos elimina informes después de 30 días desde `uploadedAt`. Performance purge primero agrega reportes a sesiones/días y solo después borra los de más de 30 días; sesiones se retienen 90 días desde `lastReceivedAt` y agregados diarios un año. Vercel configura cron diario a las 03:00 UTC para diagnósticos y 03:30 UTC para rendimiento.

`lib/performance.ts` produce agregados descriptivos; la comparación solo clasifica “possible-improvement/regression” si hay al menos dos sesiones y 20 minutos de duración por lado, configuración/driver conocidos y consulta completa. Su nota aclara que no es prueba causal A/B ni rendimiento de GPU.

## Rendimiento observado

Muestreo se abre/cierra durante ventanas relacionadas con estado/foreground/ventana del juego; cambios de configuración cierran ventana en curso sin subirla. La implementación no permite deducir objetivos FPS/CPU ni cobertura de métricas en hardware real.

No se encontraron suites de tests backend en la preparación inicial; no se ejecutaron tests en ella. La protección posterior de búsqueda de add-ons en [BL-005](../005-addons/spec.md#bl-005--protección-focalizada-de-la-búsqueda-backend) no cubre diagnósticos/performance.

## Criterios de caracterización (no requisitos aprobados)

| Dado / Cuando | Entonces observado en código | Referencia |
|---|---|---|
| Cliente POSTea diagnóstico válido por primera vez / `diagnostics/reports` | Blob privado; 201 `{reportId,stored:true}`; repetición idéntica queda idempotente (200), diferente contenido con mismo key queda 409. | [handler de recepción/GET](../../services/backend/api/diagnostics/reports.ts#L40-L49), [POST](../../services/backend/api/diagnostics/reports.ts#L74-L121). |
| Operador consulta reportes / GET sin Bearer token válido o con filtros válidos | sin token 401; con token puede recuperar un reporte específico o página resumen; `reportId` sin installation/session da 400. | mismo handler, [autorización y GET](../../services/backend/api/diagnostics/reports.ts#L123-L182). |
| Worker manda lote performance con 1–100 registros válidos | backend valida histogram 1002 elementos y consistencia de conteos/FPS; responde `stored` y IDs, o detecta conflict/id duplicado. | [performance reports](../../services/backend/api/performance/reports.ts#L39-L53), [POST](../../services/backend/api/performance/reports.ts#L69-L101). |
| Cron performance purga raws antiguos | primero hace rollups durable session/daily; luego purga raw >30d, session >90d, daily >1 año; config de Vercel agenda crons diarios. | [purge backend](../../services/backend/api/performance/purge.ts#L34-L85), [Vercel crons](../../services/backend/vercel.json#L7-L16). |

Estos son **Implementado (inspección estática)**. Pendiente es la ejecución real de endpoint/Blob/crons y cobertura de test, no el contrato fuente ya descrito.

## Evidencias y pendientes

- [`Diagnostics.initialize`, `beginGameSession`, `setGameContext`, `updatePerformanceConfiguration`](../../app/src/main/java/app/gamenative/Diagnostics.kt#L110-L179); muestreo 205–488; `report`, captura, schema, límites/adjuntos 492–666; cola/pruning/ack 667–732; workers cliente/endpoints 734–806.
- Backend: [diagnostics POST/GET](../../services/backend/api/diagnostics/reports.ts#L16-L183), [diagnostics purge](../../services/backend/api/diagnostics/purge.ts#L14-L64), [performance POST/GET](../../services/backend/api/performance/reports.ts#L16-L139), [performance rollup/purge](../../services/backend/api/performance/purge.ts#L4-L85), [agregación/comparación](../../services/backend/lib/performance.ts#L1-L45), [cron/timeout deploy](../../services/backend/vercel.json#L7-L16).
- **Pendiente:** endpoint, Blob y cron reales ejecutándose, configuración despliegue/secretos y aceptación efectiva del servicio; sin tests específicos de diagnósticos/performance. El código fuente sí determina contrato cliente/servidor y retención configurada.
- **Inferido:** cambios de esquema del payload son cambios de integración; contrastar con receptor antes de editar.
