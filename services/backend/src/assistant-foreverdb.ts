export interface ForeverDbResult { data: unknown; meta: unknown; source: { title: string; url: string }; }

export async function foreverdbGet(path: string): Promise<ForeverDbResult> {
  const base = "https://foreverdb.net/api/v1/";
  const url = new URL(path.replace(/^\/+/, ""), base);
  if (url.origin !== "https://foreverdb.net" || !url.pathname.startsWith("/api/v1/")) throw new Error("Invalid ForeverDB API path");
  const key = process.env.FOREVERDB_API_KEY?.trim();
  if (!key) throw new Error("ForeverDB API is not configured");
  const response = await fetch(url, { method: "GET", redirect: "error", headers: { "User-Agent": "WoWForeverMali/1.0", Accept: "application/json", "X-API-Key": key } });
  const payload: unknown = await response.json();
  if (!response.ok) throw new Error(`ForeverDB API returned HTTP ${response.status}`);
  const root = typeof payload === "object" && payload !== null && !Array.isArray(payload) ? payload as Record<string, unknown> : {};
  const meta = root.meta ?? null;
  const data = root.data ?? payload;
  const dataUrl = typeof data === "object" && data !== null && !Array.isArray(data) ? (data as Record<string, unknown>).url : undefined;
  const metaUrl = typeof meta === "object" && meta !== null && !Array.isArray(meta) ? (meta as Record<string, unknown>).url : undefined;
  const urlValue = typeof root.url === "string" ? root.url : typeof dataUrl === "string" ? dataUrl : typeof metaUrl === "string" ? metaUrl : "https://foreverdb.net";
  return { data, meta, source: { title: "Datos de ForeverDB.net", url: urlValue } };
}
