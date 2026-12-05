#!/usr/bin/env node
import { existsSync } from "node:fs";
import { pathToFileURL } from "node:url";

if (existsSync(".env.local")) process.loadEnvFile(".env.local");

const PAGE_SIZE = 100;
const DAY = 24 * 60 * 60 * 1000;
const INFORMATIVE_CODES = new Set(["launch.first_wow_frame", "launch.login_visible", "assistant.trace", "launch.attempt", "launch.world_entered"]);
const FAILURE_CODES = new Set(["launch.exited_before_first_wow_frame", "launch_failed", "game_operation_failed", "app_download_failed", "patch_failed"]);
const isRecord = (value) => value !== null && typeof value === "object" && !Array.isArray(value);
const iso = (date) => date.toISOString();
const dateLabel = (date) => iso(date).slice(0, 10);
const driverHash = (value) => typeof value === "string" ? /^(?:sha256:)?([a-f\d]{64})$/i.exec(value)?.[1] : undefined;

function parseWeekArgument(value, now = new Date()) {
  if (value === undefined) {
    const today = Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate());
    const daysSinceMonday = (new Date(today).getUTCDay() + 6) % 7;
    return new Date(today - (daysSinceMonday + 7) * DAY);
  }
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) throw new Error("usage");
  const date = new Date(`${value}T00:00:00.000Z`);
  if (!Number.isFinite(date.getTime()) || dateLabel(date) !== value || date.getUTCDay() !== 1) throw new Error("usage");
  if (date.getTime() + 7 * DAY > now.getTime()) throw new Error("usage");
  return date;
}

async function fetchRows(telemetry, table, start, end, cutoff, { overlap = false, launchCohorts = false } = {}) {
  const rows = [];
  let lastId = 0;
  for (;;) {
    const params = new URLSearchParams({
      select: table === "performance_reports"
        ? overlap
          ? "id,started_at,ended_at,world_foreground:payload->metrics->worldForeground"
          : "id,installation_id,session_id,started_at,ended_at,context:payload->context,metrics:payload->metrics"
        : "id,installation_id,session_id,occurred_at,source:payload->>source,code:payload->error->>code,repetition:payload->repetition",
      order: "id.asc",
      limit: String(PAGE_SIZE),
      id: `gt.${lastId}`,
      received_at: `lt.${iso(cutoff)}`,
    });
    if (table === "performance_reports") {
      params.set("and", overlap
        ? `(ended_at.gt.${iso(start)},started_at.lt.${iso(end)})`
        : `(ended_at.gte.${iso(start)},ended_at.lt.${iso(end)})`);
      params.set("payload", "not.is.null");
    } else if (launchCohorts) {
      params.set("and", `(occurred_at.gte.${iso(start)},occurred_at.lt.${iso(end)},payload->>source.eq.launch,payload->error->>code.in.(launch.attempt,launch.world_entered))`);
    } else {
      params.set("and", `(occurred_at.gte.${iso(start)},occurred_at.lt.${iso(end)})`);
    }
    const page = await telemetry(`${table}?${params}`);
    if (!Array.isArray(page) || page.length > PAGE_SIZE) throw new Error("storage");
    if (!page.length) break;
    for (const row of page) {
      const id = Number(row?.id);
      if (!Number.isSafeInteger(id) || id <= lastId) throw new Error("storage");
      lastId = id;
    }
    rows.push(...page.map((row) => table === "performance_reports" && !overlap
      ? { ...row, payload: { context: row.context, metrics: row.metrics } }
      : row));
  }
  return rows;
}

const display = (value) => value === undefined || value === null || value === "" || value === "unknown" ? "N/D" : String(value).replaceAll("|", "\\|").replace(/[\r\n]+/g, " ");
const round = (value, digits = 2) => Number.isFinite(value) ? value.toFixed(digits) : "N/D";
const metric = (reports, combine) => {
  const result = combine(reports);
  const rate = result.totalFrameTimeNs > 0 ? result.intervalCount / result.totalFrameTimeNs * 1e9 : null;
  const minutes = result.durationMs > 0 ? result.durationMs / 60000 : null;
  return { ...result, rate, stuttersPerMinute: minutes ? result.stuttersOver100ms / minutes : null };
};
const showPercentile = (summary, p, value) => !summary.intervalCount ? "N/D"
  : summary.intervalCount - summary.histogram[1001] < Math.ceil(summary.intervalCount * p) ? ">1000*" : round(value);

function groupedPerformance(rows, canonical) {
  const reports = rows.filter((row) => isRecord(row.payload) && isRecord(row.payload.context) && isRecord(row.payload.context.game) && isRecord(row.payload.metrics));
  const grouped = new Map();
  for (const row of reports) {
    const report = row.payload;
    const game = report.context.game;
    const drivers = Object.fromEntries(Object.entries(game).filter(([key]) => /driver/i.test(key)));
    const conf = { app: report.context.app, build: report.context.build, source: report.metrics.source, device: report.context.device, game: Object.fromEntries(Object.entries(game).filter(([key]) => !/driver/i.test(key))) };
    const key = canonical([conf, drivers]);
    if (!grouped.has(key)) grouped.set(key, { key, conf, drivers, reports: [], installations: new Set(), sessions: new Set() });
    const group = grouped.get(key);
    group.reports.push(report);
    group.installations.add(row.installation_id);
    group.sessions.add(`${row.installation_id}:${row.session_id}`);
  }
  return { reports, grouped };
}

function performanceSection(rows, start, combine, canonical, digest) {
  const { reports, grouped } = groupedPerformance(rows, canonical);
  const installations = new Set(reports.map((row) => row.installation_id));
  const sessions = new Set(reports.map((row) => `${row.installation_id}:${row.session_id}`));
  const crossing = reports.filter((row) => Number.isFinite(Date.parse(row.started_at)) && Date.parse(row.started_at) < start.getTime()).length;
  const durationMs = reports.reduce((sum, row) => sum + (Number(row.payload.metrics.durationMs) || 0), 0);
  const lines = [
    "## Rendimiento X11",
    `- Informes seleccionados en el periodo: **${reports.length}**; instalaciones únicas: **${installations.size}**; parejas instalación+sesión: **${sessions.size}**.`,
    `- Duración capturada agregada: **${round(durationMs / 3600000)} h**. Son bloques enteros asignados al cierre (\`ended_at\`); ${crossing} bloque(s) empezaron antes del límite y cruzan la frontera. No equivale al tiempo exacto jugado.`,
    "- Configuración completa, driver e identidad completos determinan la agrupación; el identificador de tabla es un hash corto de esa clave. No se combinan fuentes.",
    "",
    "| Config. | Modelo / GPU | Driver · identidad | Android | Builds app / cliente | Renderer · DXVK · Proton/Wine | Fuente | Inst./sesiones | Bloques | h | Hz X11 | p95 / p99 ms | >100 ms (# / min) |",
    "|---|---|---|---|---|---|---:|---:|---:|---:|---:|---:|---:|",
  ];
  for (const group of [...grouped.values()].sort((a, b) => canonical(a.conf).localeCompare(canonical(b.conf)) || canonical(a.drivers).localeCompare(canonical(b.drivers)))) {
    const combined = metric(group.reports, combine);
    const game = group.conf.game;
    const config = game.config ?? {};
    const identity = driverHash(group.drivers.driverIdentity);
    const identityPrefix = identity ? `\`${identity.slice(0, 10)}\`` : "N/D";
    const percentiles = combined.intervalCount
      ? `${showPercentile(combined, .95, combined.p95Ms)} / ${showPercentile(combined, .99, combined.p99Ms)}`
      : "N/D";
    lines.push(`| \`${digest(group.key).slice(0, 10)}\` | ${display(group.conf.device.model)} / ${display(game.gpu)} | ${display(group.drivers.driver)} · ${identityPrefix} | ${display(group.conf.device.androidVersion)} (${display(group.conf.device.sdkInt)}) | ${display(group.conf.build)} / ${display(game.clientBuild)} | ${display(config.renderer)} · ${display(config.dxvkVersion)} · ${display(config.protonVersion !== "unknown" ? config.protonVersion : config.wineVersion)} | ${display(group.conf.source)} | ${group.installations.size} / ${group.sessions.size} | ${group.reports.length} | ${round(combined.durationMs / 3600000)} | ${combined.rate === null ? "N/D" : round(combined.rate)} | ${percentiles} | ${combined.intervalCount ? `${combined.stuttersOver100ms} / ${combined.stuttersPerMinute === null ? "N/D" : round(combined.stuttersPerMinute)}` : "N/D"} |`);
  }
  if (!grouped.size) lines.push("| Sin datos | — | — | — | — | — | — | 0 / 0 | 0 | 0 | N/D | N/D | N/D |");
  lines.push("", "Los Hz X11 miden actualizaciones, no FPS presentados en pantalla: `sum(intervalCount) / sum(totalFrameTimeNs) × 1e9`. Los p95/p99 se estiman del histograma agregado; `>1000*` indica su último tramo, sin resolución adicional. Tirones >100 ms/min usa duración capturada.");
  return lines;
}

function diagnosticsSection(rows) {
  const groups = new Map();
  for (const row of rows) {
    const source = String(row.source ?? "unknown");
    const code = String(row.code ?? "unknown");
    const failure = FAILURE_CODES.has(code) || source === "crash" || source === "login" && /^\d+$/.test(code);
    const category = INFORMATIVE_CODES.has(code) ? "Informativo/traza" : failure ? "Fallo" : "Sin clasificar";
    const key = `${category}\0${source}\0${code}`;
    const count = row.repetition?.count;
    const represented = Number.isSafeInteger(count) && count > 0 ? count : 1;
    const group = groups.get(key) ?? { category, source, code, reports: 0, represented: 0, compact: 0 };
    group.reports++;
    group.represented += represented;
    if (isRecord(row.repetition)) group.compact++;
    groups.set(key, group);
  }
  const lines = [
    "## Diagnósticos",
    "| Clase | Origen | Código | Filas/compactos | Ocurrencias representadas* | Compactos |",
    "|---|---|---|---:|---:|---:|",
  ];
  for (const group of [...groups.values()].sort((a, b) => a.category.localeCompare(b.category) || b.represented - a.represented || a.code.localeCompare(b.code))) {
    lines.push(`| ${group.category} | ${display(group.source)} | ${display(group.code)} | ${group.reports} | ${group.represented} | ${group.compact} |`);
  }
  if (!groups.size) lines.push("| Sin datos | — | — | 0 | 0 | 0 |");
  lines.push("", "Solo `launch.first_wow_frame`, `launch.login_visible` y `assistant.trace` se clasifican como informativos; `launch.exited_before_first_wow_frame` es fallo y otros códigos desconocidos quedan sin clasificar. *En compactos se usa `repetition.count` tal cual, sin sumar una ocurrencia original ficticia; puede representar ocurrencias de más de una semana, no es un recuento semanal exacto. Los fallos no son una tasa ni un embudo: no hay denominador de lanzamientos.");
  return lines;
}

function launchCohortSection(rows, start, end) {
  const eligible = rows.filter((row) => row.source === "launch" && row.code === "launch.attempt"
    && typeof row.installation_id === "string" && typeof row.session_id === "string"
    && Number.isFinite(Date.parse(row.occurred_at)));
  const confirmations = new Map();
  for (const row of rows) {
    if (row.source !== "launch" || row.code !== "launch.world_entered"
      || typeof row.installation_id !== "string" || typeof row.session_id !== "string") continue;
    const at = Date.parse(row.occurred_at);
    if (!Number.isFinite(at)) continue;
    const key = `${row.installation_id}\0${row.session_id}`;
    const times = confirmations.get(key) ?? [];
    times.push(at);
    confirmations.set(key, times);
  }
  const attempts = eligible.filter((row) => Date.parse(row.occurred_at) >= start.getTime() && Date.parse(row.occurred_at) < end.getTime());
  const confirmed = attempts.filter((row) => (confirmations.get(`${row.installation_id}\0${row.session_id}`) ?? []).some((at) => at >= Date.parse(row.occurred_at))).length;
  const rate = attempts.length ? `${round(confirmed / attempts.length * 100)}%` : "N/D";
  return ["## Lanzamientos Android — cohorte por intento", `- Intentos de la semana: **${attempts.length || "N/D"}**; con entrada al mundo observada antes del corte común: **${attempts.length ? confirmed : "N/D"}**; tasa de confirmación: **${rate}**. Una confirmación posterior puede cerrar la cohorte mientras sea anterior al corte de extracción; no confirmados no se cuentan como fallos.`, "- Se empareja exclusivamente por installation_id + session_id y se ignoran entradas anteriores al intento. Las ausencias históricas no equivalen a 0%." ];
}

function foregroundSection(rows, start, end) {
  const instrumented = rows.filter((row) => isRecord(row.world_foreground)
    && row.world_foreground.v === 1 && Array.isArray(row.world_foreground.segmentsMs));
  let observed = 0;
  for (const row of instrumented) {
    const base = Date.parse(row.started_at);
    if (!Number.isFinite(base)) continue;
    for (const segment of row.world_foreground.segmentsMs) {
      if (!Array.isArray(segment) || segment.length !== 2 || !Number.isSafeInteger(segment[0]) || !Number.isSafeInteger(segment[1]) || segment[1] <= segment[0]) continue;
      observed += Math.max(0, Math.min(base + segment[1], end.getTime()) - Math.max(base + segment[0], start.getTime()));
    }
  }
  const hasCoverage = instrumented.length > 0;
  const hours = hasCoverage ? round(observed / 3600000) : "N/D";
  return `- ${dateLabel(start)}–${dateLabel(end)}: **${hasCoverage ? `${hours} h` : "N/D"}** de tiempo observado; **${instrumented.length} de ${rows.length}** bloques solapados tienen la métrica.`;
}

function coverageSummary(rows, diagnosticRows, start, end) {
  const withIntervals = rows.filter((row) => Number(row.metrics?.intervalCount) > 0);
  const stutters = rows.reduce((sum, row) => sum + (Number(row.metrics?.stuttersOver100ms) || 0), 0);
  const withTimeline = rows.filter((row) => Array.isArray(row.metrics?.timeline) && row.metrics.timeline.length > 0).length;
  const noIntervals = rows.length - withIntervals.length;
  const note = !rows.length || !diagnosticRows.length ? " La ausencia de informes no demuestra falta de actividad." : "";
  return `- **${dateLabel(start)}–${dateLabel(end)}:** ${rows.length} bloques; tirones >100 ms: **${withIntervals.length ? stutters : "N/D"}**; bloques sin intervalos: **${noIntervals}**; con muestras de cronología: **${withTimeline}/${rows.length}**. Diagnósticos: ${diagnosticRows.length}.${note}`;
}

function comparisonSection(currentRows, previousRows, combine, canonical, digest) {
  const current = groupedPerformance(currentRows, canonical).grouped;
  const previous = groupedPerformance(previousRows, canonical).grouped;
  const shared = [...current.keys()].filter((key) => previous.has(key) && driverHash(current.get(key).drivers.driverIdentity));
  const lines = ["## Comparación X11 — configuraciones idénticas", "", "Solo se comparan configuraciones y fuentes que coinciden y tienen la misma huella de driver. Las diferencias son descriptivas, no causales."];
  if (!shared.length) {
    lines.push("", current.size && previous.size
      ? "No hay configuraciones comparables: no se encontró una coincidencia exacta con huella de driver conocida."
      : "No hay intersección: al menos una semana no tiene informes de rendimiento utilizables.");
    return lines;
  }
  lines.push("", "| Config. | Fuente | Horas actual / anterior | Hz actual / anterior | p95 ms actual / anterior | >100 ms/min actual / anterior |", "|---|---|---:|---:|---:|---:|");
  for (const key of shared.sort()) {
    const now = current.get(key), before = previous.get(key);
    const a = metric(now.reports, combine), b = metric(before.reports, combine);
    const stutters = (value) => value.intervalCount ? round(value.stuttersPerMinute) : "N/D";
    lines.push(`| \`${digest(key).slice(0, 10)}\` | ${display(now.conf.source)} | ${round(a.durationMs / 3600000)} / ${round(b.durationMs / 3600000)} | ${round(a.rate)} / ${round(b.rate)} | ${showPercentile(a, .95, a.p95Ms)} / ${showPercentile(b, .95, b.p95Ms)} | ${stutters(a)} / ${stutters(b)} |`);
  }
  return lines;
}

async function main() {
  const currentStart = parseWeekArgument(process.argv[2]);
  if (process.argv.length > 3) throw new Error("usage");
  const currentEnd = new Date(currentStart.getTime() + 7 * DAY);
  const previousStart = new Date(currentStart.getTime() - 7 * DAY);
  const previousEnd = currentStart;
  const extraction = new Date();
  const cutoff = iso(extraction);
  const { telemetry } = await import("../dist/lib/telemetry-store.js");
  const { combine, canonical, digest } = await import("../dist/lib/performance.js");
  const periods = await Promise.all([
    fetchRows(telemetry, "performance_reports", currentStart, currentEnd, extraction),
    fetchRows(telemetry, "diagnostic_reports", currentStart, currentEnd, extraction),
    fetchRows(telemetry, "performance_reports", previousStart, previousEnd, extraction),
    fetchRows(telemetry, "diagnostic_reports", previousStart, previousEnd, extraction),
    fetchRows(telemetry, "diagnostic_reports", previousStart, extraction, extraction, { launchCohorts: true }),
    fetchRows(telemetry, "performance_reports", currentStart, currentEnd, extraction, { overlap: true }),
    fetchRows(telemetry, "performance_reports", previousStart, previousEnd, extraction, { overlap: true }),
  ]);
  const [performance, diagnostics, previousPerformance, previousDiagnostics, launchRows, currentOverlap, previousOverlap] = periods;
  const lines = [
    `# Informe semanal Realmdeck — ${dateLabel(currentStart)} a ${dateLabel(currentEnd)} UTC`,
    "",
    `- Extracción/corte único: ${cutoff}. Ventanas semiabiertas \`[inicio, fin)\`; el rendimiento X11 se asigna por fin de bloque (\`ended_at\`) y los diagnósticos por fecha del evento (\`occurred_at\`). Se incluyen filas recibidas antes del corte de extracción en ambos periodos.`,
    `- Periodo actual: ${performance.length} informes de rendimiento y ${diagnostics.length} diagnósticos seleccionados; comparación anterior (${dateLabel(previousStart)} a ${dateLabel(previousEnd)}): ${previousPerformance.length} y ${previousDiagnostics.length}, respectivamente.`,
    "- La retención de diagnósticos y payloads detallados de rendimiento es de 30 días. Fuera de la retención, ausencia de filas no demuestra cero actividad histórica; informes con payload ya purgado no se cuentan.",
    coverageSummary(performance, diagnostics, currentStart, currentEnd),
    coverageSummary(previousPerformance, previousDiagnostics, previousStart, previousEnd),
    "",
    ...performanceSection(performance, currentStart, combine, canonical, digest),
    "",
    ...performanceSection(previousPerformance, previousStart, combine, canonical, digest).map((line) => line.replace("## Rendimiento X11", "## Rendimiento X11 — semana anterior")),
    "",
    ...comparisonSection(performance, previousPerformance, combine, canonical, digest),
    "",
    ...launchCohortSection(launchRows, currentStart, currentEnd),
    "",
    ...launchCohortSection(launchRows, previousStart, previousEnd).map((line) => line.replace("## Lanzamientos Android — cohorte por intento", "## Lanzamientos Android — cohorte por intento, semana anterior")),
    "",
    "## Tiempo observado en el mundo en primer plano",
    foregroundSection(currentOverlap, currentStart, currentEnd),
    foregroundSection(previousOverlap, previousStart, previousEnd),
    "- Solo se cuenta el tiempo observado por el marcador, recortado a cada semana UTC. Cero observado no prueba ausencia de juego; N/D significa que no hay bloques con la métrica. La retención y los cierres abruptos pueden dejar datos fuera.",
    "",
    ...diagnosticsSection(diagnostics),
    "",
    ...diagnosticsSection(previousDiagnostics).map((line) => line.replace("## Diagnósticos", "## Diagnósticos — semana anterior")),
    "",
  ];
  process.stdout.write(lines.join("\n"));
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  main().catch((error) => {
    console.error(error?.message === "usage" ? "Uso: npm run --silent report:weekly [-- YYYY-MM-DD] (lunes UTC de semana cerrada)" : "Informe semanal fallido; no se generó salida.");
    process.exitCode = 1;
  });
}

export { fetchRows, parseWeekArgument, performanceSection, diagnosticsSection, launchCohortSection, foregroundSection };
