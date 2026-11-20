import { get, list, put } from "@vercel/blob";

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
const SOURCES = new Set(["login", "launch", "install", "update", "patch", "crash", "guest", "assistant"]);

function respond(res: Response, status: number, data: unknown): void {
  res.setHeader("Cache-Control", "no-store");
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.status(status).json(data);
}

function query(req: Request, name: string): string | undefined {
  const value = req.query[name];
  return typeof value === "string" ? value : undefined;
}

function validUuid(value: unknown): value is string {
  return typeof value === "string" && /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function validAssistant(value: unknown): boolean {
  if (!isRecord(value) || value.v !== 1 || !validUuid(value.requestId) || !validUuid(value.attemptId) || !Array.isArray(value.events)) return false;
  return value.events.every((event) => isRecord(event) && Number.isInteger(event.seq) && (event.seq as number) >= 1 &&
    typeof event.elapsedMs === "number" && Number.isFinite(event.elapsedMs) && event.elapsedMs >= 0 &&
    (event.origin === "android" || event.origin === "lua") && typeof event.stage === "string" && typeof event.status === "string" &&
    (event.bridgeNonce === undefined || validUuid(event.bridgeNonce)) &&
    (event.durationMs === undefined || (typeof event.durationMs === "number" && Number.isFinite(event.durationMs) && event.durationMs >= 0)) &&
    (event.data === undefined || isRecord(event.data)));
}

function validReport(value: unknown): value is Record<string, any> {
  if (!isRecord(value) || value.schemaVersion !== 1 || !validUuid(value.reportId) || !validUuid(value.installationId) || !validUuid(value.sessionId)) return false;
  if (typeof value.occurredAt !== "string" || !/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d+)?Z$/.test(value.occurredAt) || !Number.isFinite(Date.parse(value.occurredAt))) return false;
  if (typeof value.source !== "string" || !SOURCES.has(value.source) || !isRecord(value.error) || typeof value.error.code !== "string" || typeof value.error.message !== "string") return false;
  if (value.source === "assistant" && (value.error.code !== "assistant.trace" || !validAssistant(value.assistant))) return false;
  if (!isRecord(value.context) || !isRecord(value.context.device)) return false;
  const device = value.context.device;
  if (!["manufacturer", "brand", "model", "device", "androidVersion"].every((key) => typeof device[key] === "string") || !Number.isInteger(device.sdkInt)) return false;
  const attachments = value.attachments;
  if (!Array.isArray(value.events) || (attachments !== undefined && (!isRecord(attachments) || !["connectionLog", "wineLog", "appLog"].every((key) => attachments[key] === undefined || typeof attachments[key] === "string")))) return false;
  return true;
}

function normalizeDevice(value: string): string {
  return value.normalize("NFKC").toLocaleLowerCase("en-US").replace(/[\s\p{P}\p{S}]+/gu, "");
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
  if (!blob) return null;
  return JSON.parse(await new globalThis.Response(blob.stream).text());
}

export default async function handler(req: Request, res: Response): Promise<void> {
  if (!process.env.BLOB_READ_WRITE_TOKEN) {
    respond(res, 503, { error: "diagnostics-storage-not-configured" });
    return;
  }
  if (req.method === "POST") {
    const contentType = req.headers["content-type"];
    if (typeof contentType !== "string" || !contentType.toLowerCase().startsWith("application/json")) {
      respond(res, 415, { error: "content-type-must-be-json" });
      return;
    }
    let text: string;
    try {
      text = typeof req.body === "string" ? req.body : JSON.stringify(req.body);
      if (text === undefined) {
        respond(res, 400, { error: "invalid-json" });
        return;
      }
      if (Buffer.byteLength(text, "utf8") > MAX_BODY_BYTES) {
        respond(res, 413, { error: "report-too-large" });
        return;
      }
      const report: unknown = JSON.parse(text);
      if (!validReport(report)) {
        respond(res, 400, { error: "invalid-report" });
        return;
      }
      const pathname = `reports/${report.installationId}/${report.sessionId}/${report.reportId}.json`;
      const timer = timedSignal();
      try {
        await put(pathname, text, { access: "private", token: process.env.BLOB_READ_WRITE_TOKEN!, addRandomSuffix: false, allowOverwrite: false, contentType: "application/json", abortSignal: timer.signal });
        respond(res, 201, { reportId: report.reportId, stored: true });
      } catch {
        const existing = await readBlob(pathname, timer.signal);
        if (existing !== null && canonicalJson(existing) === canonicalJson(report)) respond(res, 200, { reportId: report.reportId, stored: true });
        else if (existing !== null) respond(res, 409, { error: "report-id-conflict" });
        else throw new Error("diagnostics-storage-failed");
      } finally {
        timer.clear();
      }
    } catch (error) {
      if (error instanceof SyntaxError) {
        respond(res, 400, { error: "invalid-json" });
        return;
      }
      respond(res, 503, { error: "diagnostics-storage-failed" });
    }
    return;
  }
  if (req.method !== "GET") {
    res.setHeader("Allow", "GET, POST");
    respond(res, 405, { error: "method-not-allowed" });
    return;
  }
  const secret = process.env.DIAGNOSTICS_READ_TOKEN;
  if (!secret) {
    respond(res, 503, { error: "diagnostics-read-not-configured" });
    return;
  }
  if (req.headers.authorization !== `Bearer ${secret}`) {
    respond(res, 401, { error: "unauthorized" });
    return;
  }
  const installationId = query(req, "installationId");
  const sessionId = query(req, "sessionId");
  const reportId = query(req, "reportId");
  const requestId = query(req, "requestId");
  if ((installationId && !validUuid(installationId)) || (sessionId && !validUuid(sessionId)) || (reportId && !validUuid(reportId)) || (requestId && !validUuid(requestId))) {
    respond(res, 400, { error: "invalid-id" });
    return;
  }
  if (reportId && (!installationId || !sessionId)) {
    respond(res, 400, { error: "reportId-requires-installationId-and-sessionId" });
    return;
  }
  const timer = timedSignal();
  try {
    if (reportId && installationId && sessionId) {
      const report = await readBlob(`reports/${installationId}/${sessionId}/${reportId}.json`, timer.signal);
      if (report === null) respond(res, 404, { error: "report-not-found" });
      else respond(res, 200, report);
      return;
    }
    const cursor = query(req, "cursor");
    const deviceSearch = query(req, "device");
    if (cursor && cursor.length > 2048) {
      respond(res, 400, { error: "invalid-cursor" });
      return;
    }
    const prefix = installationId ? `reports/${installationId}/` : "reports/";
    const page = await list({ prefix, ...(cursor ? { cursor } : {}), limit: PAGE_SIZE, token: process.env.BLOB_READ_WRITE_TOKEN, abortSignal: timer.signal });
    const reports = await Promise.all(page.blobs.map(async (blob) => {
      const pathname = blob.pathname;
      const [, pathInstallation, pathSession, filename] = pathname.split("/");
      if (sessionId && pathSession !== sessionId) return null;
      const report = await readBlob(pathname, timer.signal);
      if (!isRecord(report) || (requestId && (report.source !== "assistant" || !isRecord(report.assistant) || report.assistant.requestId !== requestId))) return null;
      const device = isRecord(report.context) && isRecord(report.context.device) ? report.context.device : {};
      const model = device.model;
      const brand = device.brand;
      const manufacturer = device.manufacturer;
      if (deviceSearch && ![model, brand, manufacturer].some((part) => typeof part === "string" && normalizeDevice(part).includes(normalizeDevice(deviceSearch)))) return null;
      const summary: Record<string, unknown> = { manufacturer, brand, model, installationId: pathInstallation, sessionId: pathSession, occurredAt: report.occurredAt, error: report.error, reportId: filename?.replace(/\.json$/, "") };
      if (typeof report.source === "string") summary.source = report.source;
      if (report.source === "assistant" && isRecord(report.assistant)) {
        summary.requestId = report.assistant.requestId;
        summary.attemptId = report.assistant.attemptId;
      }
      return summary;
    }));
    respond(res, 200, { reports: reports.filter((report) => report !== null), cursor: page.cursor ?? null, hasMore: page.hasMore });
  } catch {
    respond(res, 503, { error: "diagnostics-storage-failed" });
  } finally {
    timer.clear();
  }
}
