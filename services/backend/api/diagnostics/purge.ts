import { telemetryRpc } from "../../lib/telemetry-store.js";

interface Request { headers: Record<string, string | string[] | undefined> }
interface Response {
  status(code: number): Response;
  setHeader(name: string, value: string): void;
  json(data: unknown): void;
}

function respond(res: Response, status: number, data: unknown): void {
  res.setHeader("Cache-Control", "no-store");
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.status(status).json(data);
}

export default async function handler(req: Request, res: Response): Promise<void> {
  const secret = process.env.CRON_SECRET;
  if (!secret) { respond(res, 503, { error: "purge-not-configured" }); return; }
  if (req.headers.authorization !== `Bearer ${secret}`) { respond(res, 401, { error: "unauthorized" }); return; }
  if (!process.env.SUPABASE_URL || !process.env.SUPABASE_SERVICE_ROLE_KEY) { respond(res, 503, { error: "diagnostics-storage-not-configured" }); return; }
  const cutoff = Date.now() - 30 * 24 * 60 * 60 * 1000;
  try {
    const deleted = await telemetryRpc("diagnostic_reports_purge", {}) as number;
    respond(res, 200, { deleted, cutoff: new Date(cutoff).toISOString() });
  } catch { respond(res, 503, { error: "diagnostics-purge-failed" }); }
}
