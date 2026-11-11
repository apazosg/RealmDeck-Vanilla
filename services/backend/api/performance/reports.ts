import { get, list, put } from "@vercel/blob";
import { comparison } from "../../lib/performance.js";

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
const TIMEOUT_MS = 10_000;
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
function canonicalJson(value: unknown): string {
  if (Array.isArray(value)) return `[${value.map(canonicalJson).join(",")}]`;
  if (isRecord(value)) return `{${Object.keys(value).sort().map((key) => `${JSON.stringify(key)}:${canonicalJson(value[key])}`).join(",")}}`;
  return JSON.stringify(value);
}
function timedSignal(): { signal: AbortSignal; clear: () => void } {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), TIMEOUT_MS);
  return { signal: controller.signal, clear: () => clearTimeout(timer) };
}
async function readBlob(pathname: string, signal: AbortSignal): Promise<unknown | null> {
  const blob = await get(pathname, { access: "private", token: process.env.BLOB_READ_WRITE_TOKEN!, abortSignal: signal });
  return blob ? JSON.parse(await new globalThis.Response(blob.stream).text()) : null;
}
export default async function handler(req: Request, res: Response): Promise<void> {
  const token = process.env.BLOB_READ_WRITE_TOKEN;
  if (!token) { respond(res, 503, { error: "performance-storage-not-configured" }); return; }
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
      const timer = timedSignal();
      try {
        for (const report of reports) {
          const pathname = `performance/reports/${report.installationId}/${report.sessionId}/${report.reportId}.json`;
          const reportText = canonicalJson(report);
          try {
            await put(pathname, reportText, { access: "private", token, addRandomSuffix: false, allowOverwrite: false, contentType: "application/json", abortSignal: timer.signal });
          } catch {
            const existing = await readBlob(pathname, timer.signal);
            if (existing === null) throw new Error("storage-failed");
            if (canonicalJson(existing) !== reportText) { respond(res, 409, { error: "report-id-conflict", reportId: report.reportId }); return; }
          }
        }
        respond(res, 200, { stored: true, reportIds: reports.map((r) => r.reportId) });
      } finally { timer.clear(); }
    } catch (error) {
      respond(res, error instanceof SyntaxError ? 400 : 503, { error: error instanceof SyntaxError ? "invalid-json" : "performance-storage-failed" });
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
  const timer = timedSignal();
  try {
    const baseline = query(req, "compareSince"), comparisonEnd = query(req, "compareUntil");
    const comparing = !!(baseline || comparisonEnd);
    if (comparing && (cursor || (!installationId && !model) || !baseline || !comparisonEnd || !validTimestamp(baseline) || !validTimestamp(comparisonEnd) || Date.parse(baseline) > Date.parse(comparisonEnd))) { respond(res, 400, { error: "comparison-requires-installation-or-model-and-valid-period-without-cursor" }); return; }
    if (comparing && (!since || !until || !(Date.parse(until) <= Date.parse(baseline!) || Date.parse(comparisonEnd!) <= Date.parse(since)))) { respond(res, 400, { error: "comparison-requires-bounded-nonoverlapping-periods" }); return; }
    const fetched: { report: unknown }[] = [];
    let next = cursor;
    let page;
    do {
      page = await list({ prefix: `performance/${kind}/${installationId ? `${installationId}/` : ""}`, ...(next ? { cursor: next } : {}), limit: PAGE_SIZE, token, abortSignal: timer.signal });
      fetched.push(...await Promise.all(page.blobs.map(async (blob) => ({ report: await readBlob(blob.pathname, timer.signal) }))));
      if (page.hasMore && !page.cursor) throw new Error("missing-cursor");
      next = page.hasMore ? page.cursor : undefined;
    } while (comparing && next);
    const reports = fetched.filter(({ report }) => isRecord(report) && (!sessionId || report.sessionId === sessionId) && (!model || (isRecord(report.context) && isRecord(report.context.device) && report.context.device.model === model))).map(({ report }) => report);
    const inPeriod = (r: any, start?: string, end?: string) => comparing
      ? Date.parse(r.startedAt) >= Date.parse(start!) && Date.parse(r.endedAt) <= Date.parse(end!)
      : (!start || Date.parse(r.endedAt) >= Date.parse(start)) && (!end || Date.parse(r.startedAt) <= Date.parse(end));
    const current = reports.filter(r => inPeriod(r, since, until));
    const paging = { cursor: next ?? null, hasMore: !!next, complete: !cursor && !next, scope: comparing ? "all-pages" : "page", kind };
    if (baseline || comparisonEnd) {
      if ((!installationId && !model) || !baseline || !comparisonEnd || !validTimestamp(baseline) || !validTimestamp(comparisonEnd)) { respond(res, 400, { error: "comparison-requires-installation-or-model-and-valid-period" }); return; }
      const reference = reports.filter(r => inPeriod(r, baseline, comparisonEnd));
      respond(res, 200, { reports: current, ...paging, comparison: comparison(current, reference, paging.complete) });
    } else respond(res, 200, { reports: current, ...paging });
  } catch { respond(res, 503, { error: "performance-storage-failed" }); }
  finally { timer.clear(); }
}
