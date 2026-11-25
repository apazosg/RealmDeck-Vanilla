# 006 — Diagnósticos y rendimiento

**Estado:** migración a Supabase verificada en producción el 25 de noviembre de 2026. Cambios del cliente verificados en local; prueba en móvil pendiente.

## Objetivo y alcance

Caracterizar captura local, cola y envío eventual de informes y muestreo de rendimiento. No fija SLA, presupuesto de rendimiento, retención legal ni obligación de telemetría.

## Comportamiento implementado (inspección estática)

`Diagnostics.initialize` programa mantenimiento periódico vía WorkManager y limpieza local. Una sesión de juego genera ID/contexto con build, región, modo, GPU/driver y configuración disponible; identidad de driver se calcula como hash de archivos `.so`. El muestreo de performance y los logs gráficos se acotan y acumulan; `report` captura snapshot, eventos, stack y logs/adjuntos en cola local. Worker de subida procesa la cola y worker cleanup poda; la API incluye verificación de acuse, descarte/reintento y el código contiene endpoints/esquemas de envío.

En una sesión, el cliente conserva el primer informe completo de cada error repetido y agrupa las repeticiones que tiene pendientes en informes compactos con `repetition.firstReportId`, `count` y `lastOccurredAt`. Una vez listo para el envío, el informe compacto ya no cambia entre reintentos. Se excluyen las trazas del asistente y los fragmentos de SavedVariables. Un `409` de diagnóstico retira el archivo de la cola activa; en rendimiento se retira solo el informe identificado en el conflicto y se reintenta el resto del lote.

### Contratos HTTP observados

| Ruta | Entrada y validaciones | Salida y errores |
|---|---|---|
| `POST /api/diagnostics/reports` | JSON `schemaVersion:1`; UUID `reportId`/`installationId`/`sessionId`; `occurredAt` UTC; `source` login/launch/install/update/patch/crash/guest; `error.code/message`; `context.device`; array `events` y adjuntos opcionales. Máximo 1 MiB. | Nuevo: 201 `{reportId,stored:true}`; reintento idéntico: 200; conflicto de misma ruta/ID y distinto contenido: 409. JSON/esquema inválido: 400; tipo de contenido: 415; exceso de tamaño: 413. |
| `GET /api/diagnostics/reports` | Bearer `DIAGNOSTICS_READ_TOKEN`; filtros `installationId`, `sessionId`, `reportId` (requiere ambos IDs), `cursor`, `device` y `requestId` (solo asistente). | Reporte individual o lista de hasta 100 con `cursor/hasMore`; IDs/filtros inválidos: 400, token inválido: 401, reporte inexistente: 404. |
| `POST /api/performance/reports` | JSON `schemaVersion:1` y lote de 1–100 reportes: UUID, tiempos ordenados, contexto app/build/device/game y métricas de fuente/duración/frames, FPS/percentiles, histograma de 1002 elementos y contadores consistentes. Máximo 1 MiB. | Acuse `{stored:true,reportIds:[...]}`; conflictos: 409, esquema/lote inválido: 400, exceso de tamaño: 413, tipo de contenido: 415. |
| `GET /api/performance/reports` | Mismo token de lectura; `kind` admite `reports`, `sessions` o `daily`, filtros de instalación/sesión/modelo/tiempo/cursor y comparación `compareSince/compareUntil` con periodos acotados/no solapados. | Datos y paginación/comparación según filtros; token inválido: 401, consulta inválida: 400. |

La ingesta POST no exige token de cliente; GET sí exige el token de lectura. El backend accede al esquema privado `wowforeverassistant` de Supabase con `SUPABASE_URL` y `SUPABASE_SERVICE_ROLE_KEY`; si la configuración falta o falla el almacenamiento, puede devolver 503. Los handlers `/api/diagnostics/purge` y `/api/performance/purge` requieren Bearer `CRON_SECRET`. No cambian las rutas ni los acuses que usan los APK instalados. Las consultas iniciadas con un cursor de Blob deben reiniciarse sin él.

Cada lote de rendimiento y sus contribuciones nuevas a los agregados de sesión y día se guardan en una transacción. Un conflicto revierte el lote entero; los reintentos idénticos no vuelven a sumar métricas. Los crons aplican retención en Postgres sin reconstruir los agregados: 30 días desde la recepción para informes, 90 días desde la última recepción para sesiones y un año para agregados diarios. Los datos brutos de rendimiento retirados solo dejan metadatos de deduplicación hasta que ya no figuren en un agregado. Los crons diarios se programan a las 03:00 UTC para diagnósticos y 03:30 UTC para rendimiento.

`lib/performance.ts` produce agregados descriptivos; la comparación solo clasifica “possible-improvement/regression” si hay al menos dos sesiones y 20 minutos de duración por lado, configuración/driver conocidos y consulta completa. Su nota aclara que no es prueba causal A/B ni rendimiento de GPU.

## Rendimiento observado

Muestreo se abre/cierra durante ventanas relacionadas con estado/foreground/ventana del juego; cambios de configuración cierran ventana en curso sin subirla. La implementación no permite deducir objetivos FPS/CPU ni cobertura de métricas en hardware real.

## Criterios de aceptación de la migración

| Dado / Cuando | Entonces | Referencia |
|---|---|---|
| Un APK existente sube un diagnóstico nuevo | `201 {reportId,stored:true}`; reintento idéntico `200`; contenido distinto con el mismo ID `409`. | [handler de diagnósticos](../../services/backend/api/diagnostics/reports.ts). |
| Se envía un lote de rendimiento y se reintenta | Se confirma el lote completo con los mismos IDs, sin duplicar métricas. Si hay conflicto, no se guarda ningún informe nuevo del lote. | [handler de rendimiento](../../services/backend/api/performance/reports.ts), [migración SQL](../../services/backend/supabase/migrations/202611250001_telemetry_postgres.sql). |
| Se ejecuta mantenimiento | Se respetan los plazos de retención sin recalcular agregados. Sin token válido se devuelve `401`. | [migración SQL](../../services/backend/supabase/migrations/202611250001_telemetry_postgres.sql), [crons](../../services/backend/vercel.json). |
| El APK nuevo detecta el mismo error mientras hay repeticiones en cola, o recibe un `409` | Conserva el primer informe y un contador de repeticiones; un conflicto no bloquea los demás informes. | [`Diagnostics`](../../app/src/main/java/app/gamenative/Diagnostics.kt). |

## Evidencias y pendientes

- **Verificado en local:** TypeScript, migración en PostgreSQL desechable, reversión de un lote por conflicto, retención y reintentos tras purgar datos brutos; compilación `:app:assembleModernDebug` y prueba JVM focalizada de agrupación e inmutabilidad del informe en reintentos.
- **Verificado en producción:** [migración y prueba de ingesta, autenticación y agregados](../../docs/development/deployment.md#backend-en-vercel).
- **Pendiente:** prueba del APK en un móvil, ejecución programada de los crons e importación de los 1.840 objetos históricos reportados en Vercel Blob. Los objetos quedaron intactos y no aparecen en las consultas nuevas.
