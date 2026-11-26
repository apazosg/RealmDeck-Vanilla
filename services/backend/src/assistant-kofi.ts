import { timingSafeEqual } from "node:crypto";

export interface KofiRequest {
  method?: string;
  headers: Record<string, string | string[] | undefined>;
  body?: unknown;
  [Symbol.asyncIterator]?: () => AsyncIterator<Uint8Array>;
}

export interface KofiResponse {
  status(code: number): KofiResponse;
  setHeader(name: string, value: string): void;
  json(data: unknown): void;
}

type Json = Record<string, unknown>;
const record = (value: unknown): value is Json => typeof value === "object" && value !== null && !Array.isArray(value);

function send(res: KofiResponse, status: number, message: string): void {
  res.setHeader("Cache-Control", "no-store");
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.status(status).json({ message });
}

function header(req: KofiRequest, name: string): string {
  const value = req.headers[name] ?? req.headers[name.toLowerCase()];
  return Array.isArray(value) ? value[0] ?? "" : value ?? "";
}

async function rawBody(req: KofiRequest): Promise<string> {
  if (typeof req.body === "string") return req.body;
  if (req.body instanceof Uint8Array) return new TextDecoder().decode(req.body);
  const iterator = req[Symbol.asyncIterator]?.();
  if (iterator) {
    const chunks: Uint8Array[] = [];
    while (true) {
      const { done, value } = await iterator.next();
      if (done) break;
      chunks.push(value);
    }
    return new TextDecoder().decode(Buffer.concat(chunks));
  }
  throw new Error("invalid-body");
}

function donation(data: Json): Json | undefined {
  const { message_id, kofi_transaction_id, email, amount, currency, timestamp } = data;
  if (typeof message_id !== "string" || !message_id || typeof kofi_transaction_id !== "string" || !kofi_transaction_id ||
      typeof email !== "string" || typeof currency !== "string" || typeof timestamp !== "string" || !timestamp ||
      !(typeof amount === "string" && /^\d+(?:\.\d+)?$/.test(amount) || typeof amount === "number" && Number.isFinite(amount) && amount >= 0)) return undefined;
  return { message_id, kofi_transaction_id, email, amount, currency, occurred_at: timestamp };
}

export async function handleKofiWebhook(req: KofiRequest, res: KofiResponse): Promise<void> {
  if (req.method !== "POST") { send(res, 405, "method-not-allowed"); return; }
  if (!/^application\/x-www-form-urlencoded(?:\s*;|$)/i.test(header(req, "content-type"))) { send(res, 415, "unsupported-media-type"); return; }

  let data: Json;
  try {
    const form = new URLSearchParams(await rawBody(req));
    const rawData = form.get("data");
    const parsed: unknown = rawData === null ? null : JSON.parse(rawData);
    if (!record(parsed)) throw new Error("invalid-data");
    data = parsed;
  } catch {
    send(res, 400, "invalid-request");
    return;
  }

  const expected = process.env.KOFI_VERIFICATION_TOKEN;
  if (!expected) { send(res, 503, "service-not-configured"); return; }
  if (typeof data.verification_token !== "string") { send(res, 401, "unauthorized"); return; }
  const expectedBytes = Buffer.from(expected);
  const suppliedBytes = Buffer.from(data.verification_token);
  if (expectedBytes.length !== suppliedBytes.length || !timingSafeEqual(expectedBytes, suppliedBytes)) { send(res, 401, "unauthorized"); return; }
  if (data.type !== "Donation") { send(res, 200, "accepted"); return; }

  const row = donation(data);
  if (!row) { send(res, 400, "invalid-donation"); return; }
  const baseUrl = process.env.SUPABASE_URL?.replace(/\/$/, "");
  const serviceKey = process.env.SUPABASE_SERVICE_ROLE_KEY;
  if (!baseUrl || !serviceKey) { send(res, 503, "service-not-configured"); return; }

  try {
    const headers: Record<string, string> = {
      apikey: serviceKey,
      "Accept-Profile": "wowforeverassistant",
      "Content-Profile": "wowforeverassistant",
      "Content-Type": "application/json",
      Prefer: "resolution=ignore-duplicates,return=minimal",
    };
    if (!serviceKey.startsWith("sb_secret_")) headers.Authorization = `Bearer ${serviceKey}`;
    const response = await fetch(`${baseUrl}/rest/v1/kofi_donations?on_conflict=message_id`, {
      method: "POST",
      headers,
      body: JSON.stringify(row),
    });
    if (!response.ok) { send(res, 503, "storage-unavailable"); return; }
  } catch {
    send(res, 503, "storage-unavailable");
    return;
  }
  send(res, 200, "accepted");
}
