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

La captura se abre/cierra según sesión, foreground y ventana del juego; los cambios de configuración cierran el bloque en curso y lo encolan, sin forzar su envío inmediato. La implementación no permite deducir objetivos FPS/CPU ni cobertura de métricas en hardware real.

## Ampliación de telemetría (2026-11-25)

### Diseño implementado

- Desde «Jugar» se usa reloj monotónico por intento: se registran Proton completo, prefijo creado/reutilizado, primera actualización de contenido de la ventana WoW y salida anterior a ella. Esta primera actualización es una proxy, no presentación física. El login visible se mide solo en Classic Forever, reutilizando el detector visual existente; no acredita autenticación. Los informes exitosos de estos hitos no adjuntan logs ni capturas.
- El muestreo anterior de 5 s cada 15 min pasa a captura continua foreground, con bloques de 15 min. Configuración, background o fin de sesión cierran bloques parciales; al continuar se inicia otro sin esperar el intervalo restante. No se incluyen pausas de background en los tiempos de actualización.
- Se conservan histograma de 1002 bins, percentiles y contadores de parones; se añade `maximumFrameGapMs` para intervalos completados. El destino X11 primario se reelige cada 5 s, sin tareas ni informes adicionales; un cambio de destino no genera un intervalo entre ventanas distintas. Una mezcla de fuentes se identifica como `x11_mixed_submission`. El límite de 32 entradas del detalle `captureProbe` no detiene el conteo principal.
- `metrics.timeline` contiene una lectura inicial y lecturas cada 60 s, hasta 16 puntos por bloque: actualizaciones X11 acumuladas, tasa por tramo (`x11UpdatesPerSecond`, inicialmente `null`), edad de la última actualización, temperaturas CPU/GPU/batería, porcentaje de batería, potencia estimada del dispositivo, estado térmico Android y memoria disponible. Los sensores no disponibles se representan con `null`. Se leen en el executor IO, no en el hilo de render/UI; no dependen de mostrar el HUD.
- Las tasas X11 no son FPS físicos ni tiempos de GPU. La potencia es una estimación de toda la batería/dispositivo, no consumo exclusivo de WoW. No se añaden contadores de compilación de shaders, cache hits ni coste directo de copias/presentación. Un bloqueo sin nuevas actualizaciones se refleja en la tasa por tramo y la edad de la última actualización, no necesariamente en un intervalo completado.

### Infraestructura y coste

Se reutilizan cola, endpoint, lotes, acuses y retención existentes. Hay cuatro bloques completos por hora de juego continuo, más parciales por ciclo de vida/configuración; no una petición por lectura ni una fila por punto. Los hitos de lanzamiento y diagnósticos siguen por su canal existente. Las métricas variables van fuera de `context` para no multiplicar claves de agregación SQL.

El backend acepta y conserva los campos nuevos en el JSON bruto sin despliegue ni migración. La cronología no se añade a los agregados de sesión/día: caduca con los datos brutos a los 30 días; los agregados existentes conservan 90 días/un año. Se mantienen las cotas locales de cola de rendimiento de 20 MiB y 7 días. Una muerte abrupta del proceso puede perder el bloque todavía abierto.

Como estimación, informes simulados con 16 puntos sobre siete contextos reales ocuparon unos 8–10 KiB por informe; no son capturas del APK nuevo ni tamaño físico de Postgres. El volumen total de usuarios, otros servicios, reintentos, índices y agregados condiciona las cuotas: no se garantiza Vercel Hobby/Supabase Free para cualquier carga ni se ha medido aquí el consumo global de las cuentas.

### Verificación de esta ampliación

- **Verificado en local:** `./gradlew assembleModernDebug --console=plain -Pkotlin.incremental=false -Pkotlin.compiler.execution.strategy=in-process`, firma con `apksigner verify` y `git diff --check` correctos. `npm run build` del backend correcto; el handler real aceptó informes enriquecidos y un bloque sin actualizaciones, conservando el JSON y la clave de contexto con RPC simulado, sin escrituras en producción.
- **Inspección/simulación, no prueba Android:** continuidad tras configuración/foreground, tasa por tramo 30→0→30, cambio de destino sin intervalo artificial y conteo con el probe lleno. No se añadieron pruebas automatizadas persistentes.
- **Pendiente:** ejecución móvil de estos nuevos informes, coste efectivo de captura y entrega/almacenamiento reales de la cronología. No se verificó la ejecución programada del cron.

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
