import { del, get, list, put, type ListBlobResult } from "@vercel/blob";
import { combine, digest } from "../../lib/performance.js";

// Merge immutable report IDs with compare-and-swap. A retry/concurrent cron can
// never count the same interval twice or replace a newer snapshot.
async function merge(path: string, reports: any[], daily: boolean, token: string, signal: AbortSignal): Promise<void> {
  for (let attempt = 0; attempt < 5; attempt++) {
    const blob = await get(path, { access: "private", token, abortSignal: signal, useCache: false });
    const previous = blob ? JSON.parse(await new Response(blob.stream).text()) : null;
    const seen = new Set<string>(previous?.reportKeys ?? []);
    const fresh = reports.filter(r => !seen.has(digest(r.reportId)));
    if (!fresh.length) return;
    fresh.forEach(r => seen.add(digest(r.reportId)));
    const first = fresh[0];
    const sessionKeys = [...new Set<string>([...(previous?.sessionKeys ?? []), ...fresh.map(r => digest([r.installationId, r.sessionId]))])];
    const result = {
      schemaVersion: 1, kind: daily ? "daily" : "sessions", context: first.context,
      ...(!daily ? { installationId: first.installationId, sessionId: first.sessionId } : {}),
      startedAt: [previous?.startedAt, ...fresh.map(r => r.startedAt)].filter(Boolean).sort()[0],
      endedAt: [previous?.endedAt, ...fresh.map(r => r.endedAt)].filter(Boolean).sort().at(-1),
      lastReceivedAt: [previous?.lastReceivedAt, ...fresh.map(r => r.receivedAt)].filter(Boolean).sort().at(-1),
      day: first.endedAt.slice(0, 10), reportKeys: [...seen].sort(), sessionKeys: sessionKeys.sort(),
      metrics: combine([...(previous ? [previous] : []), ...fresh]),
    };
    try {
      await put(path, JSON.stringify(result), { access: "private", token, addRandomSuffix: false, contentType: "application/json", abortSignal: signal, ...(blob ? { ifMatch: blob.blob.etag } : { allowOverwrite: false }) });
      return;
    } catch (error) {
      if (signal.aborted || attempt === 4) throw error;
    }
  }
}

export default async function handler(req: any, res: any): Promise<void> {
  res.setHeader("Cache-Control", "no-store");
  if (!process.env.CRON_SECRET || req.headers.authorization !== `Bearer ${process.env.CRON_SECRET}`) { res.status(401).json({ error: "unauthorized" }); return; }
  const token = process.env.BLOB_READ_WRITE_TOKEN;
  if (!token) { res.status(503).json({ error: "performance-storage-not-configured" }); return; }
  const controller = new AbortController(), timer = setTimeout(() => controller.abort(), 55_000);
  const now = Date.now(), dayMs = 86400000;
  let deleted = 0;
  try {
    const raw: any[] = [];
    let cursor: string | undefined;
    do {
      const page = await list({ prefix: "performance/reports/", ...(cursor ? { cursor } : {}), limit: 1000, token, abortSignal: controller.signal });
      for (const metadata of page.blobs) {
        const blob = await get(metadata.pathname, { access: "private", token, abortSignal: controller.signal, useCache: false });
        if (!blob) throw new Error("missing-raw-report");
        raw.push({ ...JSON.parse(await new Response(blob.stream).text()), receivedAt: metadata.uploadedAt.toISOString(), pathname: metadata.pathname });
      }
      cursor = page.hasMore ? page.cursor : undefined;
      if (page.hasMore && !cursor) throw new Error("missing-cursor");
    } while (cursor);
    const sessions = new Map<string, any[]>(), days = new Map<string, any[]>();
    for (const r of raw) {
      const group = digest({ context: r.context, source: r.metrics.source });
      const session = `performance/sessions/${r.installationId}/${r.sessionId}/${group}.json`;
      const daily = `performance/daily/${r.endedAt.slice(0, 10)}/${group}.json`;
      for (const [map, key] of [[sessions, session], [days, daily]] as const) { if (!map.has(key)) map.set(key, []); map.get(key)!.push(r); }
    }
    for (const [path, reports] of sessions) await merge(path, reports, false, token, controller.signal);
    for (const [path, reports] of days) await merge(path, reports, true, token, controller.signal);
    // No raw deletions before BOTH durable rollups have succeeded.
    const expiredRaw = raw.filter(r => Date.parse(r.receivedAt) < now - 30 * dayMs).map(r => r.pathname);
    for (let i = 0; i < expiredRaw.length; i += 1000) { const batch = expiredRaw.slice(i, i + 1000); await del(batch, { token, abortSignal: controller.signal }); deleted += batch.length; }
    const dailyCutoff = new Date(now); dailyCutoff.setUTCFullYear(dailyCutoff.getUTCFullYear() - 1);
    for (const kind of ["sessions", "daily"]) {
      cursor = undefined;
      do {
        const page: ListBlobResult = await list({ prefix: `performance/${kind}/`, ...(cursor ? { cursor } : {}), limit: 1000, token, abortSignal: controller.signal });
        for (const metadata of page.blobs) {
          const blob = await get(metadata.pathname, { access: "private", token, abortSignal: controller.signal, useCache: false });
          if (!blob) continue;
          const value = JSON.parse(await new Response(blob.stream).text());
          const expired = kind === "sessions" ? Date.parse(value.lastReceivedAt) < now - 90 * dayMs : value.day < dailyCutoff.toISOString().slice(0, 10);
          if (expired) { await del(metadata.pathname, { token, abortSignal: controller.signal, ifMatch: blob.blob.etag }); deleted++; }
        }
        cursor = page.hasMore ? page.cursor : undefined;
        if (page.hasMore && !cursor) throw new Error("missing-cursor");
      } while (cursor);
    }
    res.status(200).json({ deleted });
  } catch { res.status(503).json({ error: "performance-rollup-failed", deleted }); }
  finally { clearTimeout(timer); }
}
