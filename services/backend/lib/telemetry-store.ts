const TIMEOUT_MS = 10_000;

function config(): { url: string; key: string } {
  const url = process.env.SUPABASE_URL;
  const key = process.env.SUPABASE_SERVICE_ROLE_KEY;
  if (!url || !key) throw new Error("telemetry-storage-not-configured");
  return { url: url.replace(/\/$/, ""), key };
}

export async function telemetry(path: string, init: RequestInit = {}): Promise<unknown> {
  const { url, key } = config();
  const headers: Record<string, string> = {
    apikey: key,
    Authorization: `Bearer ${key}`,
    "Accept-Profile": "wowforeverassistant",
    "Content-Profile": "wowforeverassistant",
    "Content-Type": "application/json",
    ...(init.headers as Record<string, string> | undefined),
  };
  const response = await fetch(`${url}/rest/v1/${path}`, {
    ...init, headers, signal: init.signal ?? AbortSignal.timeout(TIMEOUT_MS),
  });
  const text = await response.text();
  let data: unknown;
  try { data = text ? JSON.parse(text) : null; } catch { throw new Error("telemetry-storage-failed"); }
  if (!response.ok) {
    const detail = data && typeof data === "object" ? String((data as Record<string, unknown>).message ?? (data as Record<string, unknown>).code ?? "") : "";
    if (detail.includes("report-id-conflict")) {
      const error = new Error("report-id-conflict") as Error & { reportId?: string };
      const id = detail.match(/[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}/i)?.[0];
      if (id) error.reportId = id;
      throw error;
    }
    throw new Error("telemetry-storage-failed");
  }
  return data;
}

export async function telemetryRpc(name: string, args: Record<string, unknown>): Promise<unknown> {
  return telemetry(`rpc/${name}`, { method: "POST", body: JSON.stringify(args) });
}

export function cursorId(cursor: string | undefined): number | undefined {
  if (!cursor) return undefined;
  if (!/^db:[1-9]\d*$/.test(cursor)) throw new Error("invalid-cursor");
  const id = Number(cursor.slice(3));
  if (!Number.isSafeInteger(id)) throw new Error("invalid-cursor");
  return id;
}

export function databaseCursor(id: number | undefined): string | null { return id ? `db:${id}` : null; }
