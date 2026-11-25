import { cursorId, databaseCursor, telemetry, telemetryRpc } from "../../lib/telemetry-store.js";
import { comparison, digest } from "../../lib/performance.js";

interface Request {
  method?: string;
  headers: Record<string, string | string[] | undefined>;
  query: Record<string, string | string[] | undefined>;
  body?: unknown;
}
interface Response {
  status(code: number): Response;
  setHeader(name: string, value: string): void;
  json(data: unknown): void;
}

const MAX_BODY_BYTES = 1024 * 1024;
const PAGE_SIZE = 100;
const HISTOGRAM_SIZE = 1002;

function respond(res: Response, status: number, data: unknown): void {
  res.setHeader("Cache-Control", "no-store");
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.status(status).json(data);
}
function query(req: Request, name: string): string | undefined {
  const value = req.query[name];
  return typeof value === "string" ? value : undefined;
}
function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}
function validUuid(value: unknown): value is string {
  return typeof value === "string" && /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);
}
function validTimestamp(value: unknown): value is string {
  return typeof value === "string" && /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d+)?Z$/.test(value) && Number.isFinite(Date.parse(value));
}
function validReport(value: unknown): value is Record<string, any> {
  if (!isRecord(value) || value.schemaVersion !== 1 || !validUuid(value.reportId) || !validUuid(value.installationId) || !validUuid(value.sessionId)) return false;
  if (!validTimestamp(value.startedAt) || !validTimestamp(value.endedAt) || Date.parse(value.endedAt) <= Date.parse(value.startedAt)) return false;
  if (!isRecord(value.context) || !isRecord(value.context.device) || !isRecord(value.context.game) || !isRecord(value.metrics)) return false;
  const context = value.context as Record<string, any>;
  if (!["app", "build"].every((key) => typeof context[key] === "string")) return false;
  const device = context.device;
  if (!["manufacturer", "brand", "model", "device", "androidVersion"].every((key) => typeof device[key] === "string") || !Number.isInteger(device.sdkInt)) return false;
  const metrics = value.metrics as Record<string, any>;
  if (typeof metrics.source !== "string" || !metrics.source || metrics.source.length > 80) return false;
  if (!["durationMs", "frameCount", "intervalCount", "totalFrameTimeNs", "stuttersOver50ms", "stuttersOver100ms"].every((key) => Number.isSafeInteger(metrics[key]) && metrics[key] >= 0)) return false;
  if (!Number.isFinite(metrics.fps) || metrics.fps < 0 || !Number.isFinite(metrics.p50Ms) || metrics.p50Ms < 0 || !Number.isFinite(metrics.p95Ms) || metrics.p95Ms < 0 || !Number.isFinite(metrics.p99Ms) || metrics.p99Ms < 0) return false;
  if (!Array.isArray(metrics.histogram) || metrics.histogram.length !== HISTOGRAM_SIZE || !metrics.histogram.every((n: unknown) => Number.isSafeInteger(n) && (n as number) >= 0)) return false;
  if (metrics.intervalCount > metrics.frameCount || metrics.histogram.reduce((sum: number, n: number) => sum + n, 0) !== metrics.intervalCount || metrics.stuttersOver100ms > metrics.stuttersOver50ms || metrics.stuttersOver50ms > metrics.intervalCount) return false;
  return metrics.totalFrameTimeNs === 0 ? metrics.intervalCount === 0 && metrics.fps === 0 : metrics.intervalCount > 0 && Math.abs(metrics.fps - metrics.intervalCount * 1e9 / metrics.totalFrameTimeNs) <= Math.max(0.01, metrics.fps * 0.01);
}
export default async function handler(req: Request, res: Response): Promise<void> {
  if (!process.env.SUPABASE_URL || !process.env.SUPABASE_SERVICE_ROLE_KEY) { respond(res, 503, { error: "performance-storage-not-configured" }); return; }
  if (req.method === "POST") {
    const contentType = req.headers["content-type"];
    if (typeof contentType !== "string" || !contentType.toLowerCase().startsWith("application/json")) { respond(res, 415, { error: "content-type-must-be-json" }); return; }
    try {
      const text = typeof req.body === "string" ? req.body : JSON.stringify(req.body);
      if (text === undefined) { respond(res, 400, { error: "invalid-json" }); return; }
      if (Buffer.byteLength(text, "utf8") > MAX_BODY_BYTES) { respond(res, 413, { error: "batch-too-large" }); return; }
      const body: unknown = JSON.parse(text);
      if (!isRecord(body) || body.schemaVersion !== 1 || !Array.isArray(body.reports) || body.reports.length < 1 || body.reports.length > 100 || !body.reports.every(validReport)) { respond(res, 400, { error: "invalid-report-batch" }); return; }
      const reports = body.reports as Record<string, any>[];
      if (new Set(reports.map((r) => r.reportId)).size !== reports.length) { respond(res, 400, { error: "duplicate-report-id" }); return; }
      await telemetryRpc("performance_reports_store", { p_reports: reports.map((report) => ({
        report,
        storage: {
          payloadHash: digest(report),
          reportKey: digest(report.reportId),
          sessionKey: digest([report.installationId, report.sessionId]),
          contextKey: digest(report.context),
        },
      })) });
      respond(res, 200, { stored: true, reportIds: reports.map((r) => r.reportId) });
    } catch (error) {
      const conflict = error instanceof Error && error.message === "report-id-conflict";
      respond(res, error instanceof SyntaxError ? 400 : conflict ? 409 : 503, { error: error instanceof SyntaxError ? "invalid-json" : conflict ? "report-id-conflict" : "performance-storage-failed", ...(conflict && typeof (error as Error & { reportId?: unknown }).reportId === "string" ? { reportId: (error as Error & { reportId: string }).reportId } : {}) });
    }
    return;
  }
  if (req.method !== "GET") { res.setHeader("Allow", "GET, POST"); respond(res, 405, { error: "method-not-allowed" }); return; }
  const secret = process.env.DIAGNOSTICS_READ_TOKEN;
  if (!secret) { respond(res, 503, { error: "performance-read-not-configured" }); return; }
  if (req.headers.authorization !== `Bearer ${secret}`) { respond(res, 401, { error: "unauthorized" }); return; }
  const installationId = query(req, "installationId"), sessionId = query(req, "sessionId"), model = query(req, "model"), since = query(req, "since"), until = query(req, "until"), cursor = query(req, "cursor");
  const kind = query(req, "kind") ?? "reports";
  if (!["reports", "sessions", "daily"].includes(kind) || (kind === "daily" && (installationId || sessionId))) { respond(res, 400, { error: "invalid-kind-or-anonymous-filter" }); return; }
  if ((installationId && !validUuid(installationId)) || (sessionId && !validUuid(sessionId)) || (since && !validTimestamp(since)) || (until && !validTimestamp(until)) || (since && until && Date.parse(since) > Date.parse(until)) || (cursor && cursor.length > 2048)) { respond(res, 400, { error: "invalid-filter" }); return; }
  try {
    const baseline = query(req, "compareSince"), comparisonEnd = query(req, "compareUntil");
    const comparing = !!(baseline || comparisonEnd);
    if (comparing && (cursor || (!installationId && !model) || !baseline || !comparisonEnd || !validTimestamp(baseline) || !validTimestamp(comparisonEnd) || Date.parse(baseline) > Date.parse(comparisonEnd))) { respond(res, 400, { error: "comparison-requires-installation-or-model-and-valid-period-without-cursor" }); return; }
    if (comparing && (!since || !until || !(Date.parse(until) <= Date.parse(baseline!) || Date.parse(comparisonEnd!) <= Date.parse(since)))) { respond(res, 400, { error: "comparison-requires-bounded-nonoverlapping-periods" }); return; }
    const lastId = cursorId(cursor);
    const params = new URLSearchParams({ select: kind === "reports" ? "id,payload" : "id,context,installation_id,session_id,started_at,ended_at,last_received_at,day,report_day,report_ids,session_keys,metrics", order: "id.asc", limit: String(comparing ? 1000 : PAGE_SIZE + 1) });
    if (lastId) params.set("id", `gt.${lastId}`);
    if (installationId) params.set("installation_id", `eq.${installationId}`);
    if (sessionId) params.set("session_id", `eq.${sessionId}`);
    if (kind === "reports") {
      params.set("payload", "not.is.null");
      if (model) params.set("payload->context->device->>model", `eq.${model}`);
      if (!comparing && since) params.set("ended_at", `gte.${since}`);
      if (!comparing && until) params.set("started_at", `lte.${until}`);
    } else {
      if (model) params.set("context->device->>model", `eq.${model}`);
      if (kind === "daily") {
        if (!comparing && since) params.set("ended_at", `gte.${since}`);
        if (!comparing && until) params.set("started_at", `lte.${until}`);
      }
    }
    const table = kind === "reports" ? "performance_reports" : "performance_rollups";
    if (kind !== "reports") params.set("kind", `eq.${kind}`);
    const rows: { id: number; payload?: unknown; [key: string]: unknown }[] = [];
    if (comparing) {
      for (;;) {
        const page = await telemetry(`${table}?${params}`, { headers: { Range: "0-999" } }) as { id: number; payload?: unknown; [key: string]: unknown }[];
        rows.push(...page);
        if (page.length < 1000) break;
        params.set("id", `gt.${page.at(-1)!.id}`);
      }
    } else rows.push(...await telemetry(`${table}?${params}`) as { id: number; payload?: unknown; [key: string]: unknown }[]);
    const hasMore = !comparing && rows.length > PAGE_SIZE;
    const selectedRows = hasMore ? rows.slice(0, PAGE_SIZE) : rows;
    const reports = selectedRows.map((row) => row.payload ?? ({
      schemaVersion: 1, kind, context: row.context,
      ...(kind === "sessions" ? { installationId: row.installation_id, sessionId: row.session_id } : {}),
      startedAt: row.started_at, endedAt: row.ended_at, lastReceivedAt: row.last_received_at,
      day: typeof row.report_day === "string" ? row.report_day.slice(0, 10) : typeof row.day === "string" ? row.day.slice(0, 10) : row.day,
      reportKeys: row.report_ids, sessionKeys: row.session_keys, metrics: row.metrics,
    }));
    const visible = reports.filter((r) => isRecord(r) && (!sessionId || r.sessionId === sessionId) && (!model || (isRecord(r.context) && isRecord(r.context.device) && r.context.device.model === model)));
    const inPeriod = (r: any, start?: string, end?: string) => comparing
      ? Date.parse(r.startedAt) >= Date.parse(start!) && Date.parse(r.endedAt) <= Date.parse(end!)
      : (!start || Date.parse(r.endedAt) >= Date.parse(start)) && (!end || Date.parse(r.startedAt) <= Date.parse(end));
    const current = visible.filter(r => inPeriod(r, since, until));
    const next = hasMore ? databaseCursor(selectedRows.at(-1)?.id) : null;
    const paging = { cursor: next, hasMore, complete: !cursor && !hasMore, scope: comparing ? "all-pages" : "page", kind };
    if (baseline || comparisonEnd) {
      if ((!installationId && !model) || !baseline || !comparisonEnd || !validTimestamp(baseline) || !validTimestamp(comparisonEnd)) { respond(res, 400, { error: "comparison-requires-installation-or-model-and-valid-period" }); return; }
      const reference = visible.filter(r => inPeriod(r, baseline, comparisonEnd));
      respond(res, 200, { reports: current, ...paging, comparison: comparison(current, reference, paging.complete) });
    } else respond(res, 200, { reports: current, ...paging });
  } catch (error) {
    if (error instanceof Error && error.message === "invalid-cursor") { respond(res, 400, { error: "invalid-filter" }); return; }
    respond(res, 503, { error: "performance-storage-failed" });
  }
}
