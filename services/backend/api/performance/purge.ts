import { telemetryRpc } from "../../lib/telemetry-store.js";

export default async function handler(req: any, res: any): Promise<void> {
  res.setHeader("Cache-Control", "no-store");
  if (!process.env.CRON_SECRET || req.headers.authorization !== `Bearer ${process.env.CRON_SECRET}`) { res.status(401).json({ error: "unauthorized" }); return; }
  if (!process.env.SUPABASE_URL || !process.env.SUPABASE_SERVICE_ROLE_KEY) { res.status(503).json({ error: "performance-storage-not-configured" }); return; }
  try {
    const deleted = await telemetryRpc("performance_reports_purge", {}) as number;
    res.status(200).json({ deleted });
  } catch { res.status(503).json({ error: "performance-rollup-failed", deleted: 0 }); }
}
