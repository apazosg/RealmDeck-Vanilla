import { del, list } from "@vercel/blob";

interface Request {
  method?: string;
  headers: Record<string, string | string[] | undefined>;
}

interface Response {
  status(code: number): Response;
  setHeader(name: string, value: string): void;
  json(data: unknown): void;
}

const RETENTION_MS = 30 * 24 * 60 * 60 * 1000;
const PAGE_SIZE = 1000;
const TIMEOUT_MS = 25_000;

function respond(res: Response, status: number, data: unknown): void {
  res.setHeader("Cache-Control", "no-store");
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.status(status).json(data);
}

export default async function handler(req: Request, res: Response): Promise<void> {
  const secret = process.env.CRON_SECRET;
  if (!secret) {
    respond(res, 503, { error: "purge-not-configured" });
    return;
  }
  if (req.headers.authorization !== `Bearer ${secret}`) {
    respond(res, 401, { error: "unauthorized" });
    return;
  }
  const token = process.env.BLOB_READ_WRITE_TOKEN;
  if (!token) {
    respond(res, 503, { error: "diagnostics-storage-not-configured" });
    return;
  }

  const cutoff = Date.now() - RETENTION_MS;
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), TIMEOUT_MS);
  let deleted = 0;
  let cursor: string | undefined;
  try {
    do {
      const page = await list({ prefix: "reports/", ...(cursor ? { cursor } : {}), limit: PAGE_SIZE, token, abortSignal: controller.signal });
      const expired = page.blobs
        .filter((blob) => blob.pathname.startsWith("reports/") && blob.uploadedAt instanceof Date && Number.isFinite(blob.uploadedAt.getTime()) && blob.uploadedAt.getTime() < cutoff)
        .map((blob) => blob.pathname);
      if (expired.length > 0) {
        await del(expired, { token, abortSignal: controller.signal });
        deleted += expired.length;
      }
      cursor = page.hasMore ? page.cursor : undefined;
      if (page.hasMore && !cursor) throw new Error("blob-list-cursor-missing");
    } while (cursor);
    respond(res, 200, { deleted, cutoff: new Date(cutoff).toISOString() });
  } catch {
    respond(res, 503, { error: "diagnostics-purge-failed" });
  } finally {
    clearTimeout(timer);
  }
}
