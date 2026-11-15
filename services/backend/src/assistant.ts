import { createHmac, timingSafeEqual } from "node:crypto";
import WebSocket from "ws";

export interface AssistantRequest { method?: string; headers: Record<string, string | string[] | undefined>; body?: unknown; }
export interface AssistantResponse { status(code: number): AssistantResponse; setHeader(name: string, value: string): void; json(data: unknown): void; }
type Json = Record<string, unknown>;
type Pack = { id: string; label: string; credits: number; priceId: string };
class AssistantError extends Error { constructor(readonly status: number, readonly code: string) { super(code); } }
const DB = "assistant/v1";
// Base64 expands 3 MiB to 4 MiB, leaving room for JSON under Vercel's 4.5 MiB limit.
const MAX_AUDIO = 3 * 1024 * 1024;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const record = (x: unknown): x is Json => typeof x === "object" && x !== null && !Array.isArray(x);
function env(name: string): string { const v = process.env[name]?.trim(); if (!v) throw new AssistantError(503, "service-not-configured"); return v; }
function packs(): Pack[] {
  try {
    const raw: unknown = JSON.parse(process.env.ASSISTANT_PACKS_JSON ?? "[]");
    if (!Array.isArray(raw)) throw new Error();
    return raw.map((p): Pack => {
      if (!record(p) || typeof p.id !== "string" || !/^[a-zA-Z0-9_-]{1,64}$/.test(p.id) || typeof p.label !== "string" || !Number.isSafeInteger(p.credits) || (p.credits as number) <= 0 || typeof p.priceId !== "string" || !/^price_[A-Za-z0-9]+$/.test(p.priceId)) throw new Error();
      return { id: p.id, label: p.label, credits: p.credits as number, priceId: p.priceId };
    });
  } catch { throw new AssistantError(503, "service-not-configured"); }
}
function send(res: AssistantResponse, status: number, body: unknown): void { res.setHeader("Cache-Control", "no-store"); res.setHeader("X-Content-Type-Options", "nosniff"); res.status(status).json(body); }
function header(req: AssistantRequest, name: string): string { const v = req.headers[name] ?? req.headers[name.toLowerCase()]; return Array.isArray(v) ? v[0] ?? "" : v ?? ""; }
function bearer(req: AssistantRequest): string { const m = /^Bearer ([^ ]+)$/.exec(header(req, "authorization")); if (!m) throw new AssistantError(401, "unauthenticated"); return m[1]!; }
function bodyOf(req: AssistantRequest): Json {
  if (record(req.body)) return req.body;
  if (typeof req.body === "string") { try { const x: unknown = JSON.parse(req.body); if (record(x)) return x; } catch { /* invalid below */ } }
  throw new AssistantError(400, "invalid-request");
}
function config(): { url: string; serviceKey: string } { return { url: env("SUPABASE_URL").replace(/\/$/, ""), serviceKey: env("SUPABASE_SERVICE_ROLE_KEY") }; }
async function supabase(path: string, init: RequestInit = {}, auth?: string): Promise<unknown> {
  const c = config();
  const headers: Record<string, string> = { apikey: c.serviceKey, "Accept-Profile": "wowforeverassistant", "Content-Profile": "wowforeverassistant", "Content-Type": "application/json", ...(init.headers as Record<string, string> | undefined) };
  const bearerToken = auth ?? (c.serviceKey.startsWith("sb_secret_") ? undefined : c.serviceKey);
  if (bearerToken) headers.Authorization = `Bearer ${bearerToken}`;
  const r = await fetch(`${c.url}/${path}`, { ...init, headers });
  const text = await r.text(); let data: unknown;
  try { data = text ? JSON.parse(text) : null; } catch { throw new AssistantError(503, "service-unavailable"); }
  if (!r.ok) {
    const message = record(data) ? String(data.message ?? data.code ?? "") : "";
    if (message.includes("insufficient-credits")) throw new AssistantError(402, "insufficient-credits");
    if (message.includes("request-in-progress")) throw new AssistantError(409, "request-in-progress");
    if (message.includes("request-id-conflict")) throw new AssistantError(409, "request-id-conflict");
    throw new AssistantError(503, "service-unavailable");
  }
  return data;
}
async function rpc(name: string, args: Json): Promise<unknown> { return supabase(`rest/v1/rpc/${name}`, { method: "POST", body: JSON.stringify(args) }); }
async function user(token: string): Promise<{ id: string; email: string }> {
  const c = config();
  const r = await fetch(`${c.url}/auth/v1/user`, { headers: { apikey: env("SUPABASE_ANON_KEY"), Authorization: `Bearer ${token}` } });
  if (!r.ok) throw new AssistantError(401, "unauthenticated");
  const data: unknown = await r.json();
  if (!record(data) || typeof data.id !== "string" || typeof data.email !== "string") throw new AssistantError(401, "unauthenticated");
  return { id: data.id, email: data.email };
}
async function authRequest(path: string, body: Json): Promise<Json> {
  const c = config();
  const r = await fetch(`${c.url}/auth/v1/${path}`, { method: "POST", headers: { apikey: env("SUPABASE_ANON_KEY"), "Content-Type": "application/json" }, body: JSON.stringify(body) });
  const data: unknown = await r.json().catch(() => null);
  if (!r.ok || !record(data)) throw new AssistantError(400, "authentication-failed");
  return data;
}
function session(data: Json): Json {
  const userData = record(data.user) ? data.user : {};
  if (typeof data.access_token !== "string" || typeof data.refresh_token !== "string" || typeof data.expires_at !== "number" || typeof userData.id !== "string" || typeof userData.email !== "string") throw new AssistantError(401, "authentication-failed");
  return { accessToken: data.access_token, refreshToken: data.refresh_token, expiresAt: data.expires_at, user: { id: userData.id, email: userData.email } };
}
async function account(token: string): Promise<unknown> {
  const u = await user(token);
  const data = await rpc("assistant_account", { p_user: u.id });
  if (!record(data) || typeof data.balance !== "number" && typeof data.balance !== "string" || !Array.isArray(data.ledger)) throw new AssistantError(503, "service-unavailable");
  return { user: u, balance: Number(data.balance), packs: packs().map(({ priceId: _priceId, ...p }) => p), ledger: data.ledger };
}
async function checkout(req: AssistantRequest): Promise<unknown> {
  const u = await user(bearer(req)); const b = bodyOf(req); const pack = packs().find((p) => p.id === b.packId);
  if (!pack || typeof b.requestId !== "string" || !UUID.test(b.requestId)) throw new AssistantError(400, "invalid-request");
  const form = new URLSearchParams({ mode: "payment", "line_items[0][price]": pack.priceId, "line_items[0][quantity]": "1", success_url: env("ASSISTANT_SUCCESS_URL"), cancel_url: env("ASSISTANT_CANCEL_URL"), client_reference_id: u.id, "metadata[user_id]": u.id, "metadata[pack_id]": pack.id, "metadata[credits]": String(pack.credits), "metadata[request_id]": b.requestId, "payment_intent_data[metadata][user_id]": u.id, "payment_intent_data[metadata][pack_id]": pack.id });
  const r = await fetch("https://api.stripe.com/v1/checkout/sessions", { method: "POST", headers: { Authorization: `Bearer ${env("STRIPE_SECRET_KEY")}`, "Content-Type": "application/x-www-form-urlencoded", "Idempotency-Key": `${u.id}:${b.requestId}` }, body: form });
  const data: unknown = await r.json().catch(() => null);
  if (!r.ok || !record(data) || typeof data.url !== "string" || !data.url.startsWith("https://checkout.stripe.com/")) throw new AssistantError(503, "payment-unavailable");
  return { url: data.url };
}
function usdCredits(amount: number): number {
  const rate = Number(env("ASSISTANT_CREDITS_PER_USD"));
  if (!Number.isFinite(rate) || rate <= 0) throw new AssistantError(503, "service-not-configured");
  return Math.ceil(Math.max(0, amount) * rate);
}
function requiredRate(key: string): number { const n = Number(env(key)); if (!Number.isFinite(n) || n < 0) throw new AssistantError(503, "service-not-configured"); return n; }
function cost(tokenInput: number, tokenOutput: number, searches: number, audioSeconds: number, realtimeInputText: number, realtimeOutputAudio: number, realtimeOutputText: number): number {
  return usdCredits(audioSeconds / 60 * requiredRate("ASSISTANT_TRANSCRIPTION_USD_PER_MINUTE") + tokenInput / 1e6 * requiredRate("ASSISTANT_INPUT_USD_PER_MILLION_TOKENS") + tokenOutput / 1e6 * requiredRate("ASSISTANT_OUTPUT_USD_PER_MILLION_TOKENS") + searches * requiredRate("ASSISTANT_WEB_SEARCH_USD_PER_CALL") + realtimeInputText / 1e6 * requiredRate("ASSISTANT_REALTIME_INPUT_TEXT_USD_PER_MILLION_TOKENS") + realtimeOutputAudio / 1e6 * requiredRate("ASSISTANT_REALTIME_OUTPUT_AUDIO_USD_PER_MILLION_TOKENS") + realtimeOutputText / 1e6 * requiredRate("ASSISTANT_REALTIME_OUTPUT_TEXT_USD_PER_MILLION_TOKENS"));
}
const SYSTEM = "You are a World of Warcraft Forever assistant. Classify the user as either dictating a message, asking a question, or explicitly requesting navigation/waypoint. Return only JSON: {\"type\":\"send_chat\",\"channel\":\"party|general|whisper|reply|raid|guild\",\"recipient\": optional string,\"text\": original spoken message}, {\"type\":\"answer\"} for a question, or {\"type\":\"add_waypoint\"} when navigation is explicitly requested. Classify questions without answering them; the answer is generated after research. Never create commands, key sequences, or tool actions. Do not search during this classification or invent waypoint details. Preserve original language and WoW proper names.";
async function openAi(path: string, init: RequestInit): Promise<unknown> {
  const r = await fetch(`https://api.openai.com/v1/${path}`, { ...init, headers: { Authorization: `Bearer ${env("OPENAI_API_KEY")}`, ...(init.headers ?? {}) } });
  const data: unknown = await r.json().catch(() => null);
  if (!r.ok || !record(data)) throw new AssistantError(503, "assistant-unavailable");
  return data;
}
async function transcribe(audio: Json): Promise<{ text: string; language: string; seconds: number }> {
  if (typeof audio.base64 !== "string" || typeof audio.mimeType !== "string" || typeof audio.durationSeconds !== "number" || !Number.isFinite(audio.durationSeconds) || audio.durationSeconds <= 0 || audio.durationSeconds > 120) throw new AssistantError(400, "invalid-audio");
  const bytes = Buffer.from(audio.base64, "base64");
  if (!bytes.length || bytes.length > MAX_AUDIO || bytes.toString("base64").replace(/=+$/, "") !== audio.base64.replace(/=+$/, "")) throw new AssistantError(400, "invalid-audio");
  const mimeExt: Record<string, string> = { "audio/wav": "wav", "audio/mpeg": "mp3", "audio/mp4": "m4a", "audio/ogg": "ogg", "audio/webm": "webm", "audio/flac": "flac" };
  const ext = mimeExt[audio.mimeType]; if (!ext) throw new AssistantError(400, "invalid-audio");
  const form = new FormData(); form.set("model", process.env.ASSISTANT_OPENAI_TRANSCRIPTION_MODEL ?? "gpt-transcribe"); form.set("response_format", "json"); form.set("file", new Blob([bytes], { type: audio.mimeType }), `speech.${ext}`); form.set("prompt", "World of Warcraft Forever. Preserve the speaker's original language and wording. Keep character, place, and game names unchanged.");
  const data = await openAi("audio/transcriptions", { method: "POST", body: form });
  if (!record(data) || typeof data.text !== "string" || !data.text.trim()) throw new AssistantError(503, "assistant-unavailable");
  const usage = record(data.usage) ? data.usage : {};
  const seconds = Number(usage.seconds);
  if (!Number.isFinite(seconds) || seconds <= 0 || seconds > 120) throw new AssistantError(503, "assistant-unavailable");
  const langs = Array.isArray(data.languages) ? data.languages : [];
  const lang = record(langs[0]) && typeof langs[0].code === "string" ? langs[0].code : "und";
  return { text: data.text, language: lang, seconds };
}
function extractResponse(data: Json): { text: string; speechText: string; citations: { title: string; url: string }[]; input: number; output: number; searches: number } {
  if (!Array.isArray(data.output)) throw new AssistantError(503, "assistant-unavailable");
  let text = ""; let speechText = ""; const citations = new Map<string, { title: string; url: string }>(); let searches = 0;
  for (const item of data.output) if (record(item)) {
    if (item.type === "web_search_call") searches++;
    if (item.type === "message" && Array.isArray(item.content)) for (const c of item.content) if (record(c)) {
      if (c.type === "output_text" && typeof c.text === "string") {
        text += c.text;
        let spoken = c.text; const citationRanges: { start: number; end: number }[] = [];
        if (Array.isArray(c.annotations)) for (const a of c.annotations) if (record(a) && a.type === "url_citation" && typeof a.url === "string") {
          citations.set(a.url, { title: typeof a.title === "string" ? a.title : a.url, url: a.url });
          if (typeof a.start_index === "number" && typeof a.end_index === "number" && a.start_index >= 0 && a.end_index > a.start_index && a.end_index <= c.text.length) {
            const citation = c.text.slice(a.start_index, a.end_index);
            if (citation.startsWith("([") && citation.endsWith("))") && citation.includes("](") && citation.includes(a.url)) citationRanges.push({ start: a.start_index, end: a.end_index });
          }
        }
        for (const { start, end } of citationRanges.sort((a, b) => b.start - a.start)) spoken = spoken.slice(0, start) + spoken.slice(end);
        speechText += spoken;
      }
    }
  }
  const usage = record(data.usage) ? data.usage : {};
  if (!text.trim()) throw new AssistantError(503, "assistant-unavailable");
  return { text, speechText, citations: [...citations.values()].slice(0, 10), input: Number(usage.input_tokens) || 0, output: Number(usage.output_tokens) || 0, searches };
}
async function responses(input: unknown[], search: boolean): Promise<ReturnType<typeof extractResponse>> {
  const data = await openAi("responses", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ model: process.env.ASSISTANT_OPENAI_RESPONSES_MODEL ?? "gpt-6-luna", reasoning: { effort: search ? "low" : "none" }, max_output_tokens: 900, ...(search ? { tools: [{ type: "web_search", search_context_size: "low" }], tool_choice: "required", max_tool_calls: 3 } : { text: { format: { type: "json_object" } } }), input }) });
  if (!record(data)) throw new AssistantError(503, "assistant-unavailable");
  return extractResponse(data);
}
type ClassifiedIntent = "send_chat" | "answer" | "add_waypoint";
type ClassifiedResponse = ReturnType<typeof extractResponse> & { intent: ClassifiedIntent };
async function classify(transcript: string, detectedLanguage: string): Promise<ClassifiedResponse> {
  const input = [{ role: "system", content: SYSTEM }, { role: "user", content: `Transcription (detected language ${detectedLanguage}; do not translate):\n${transcript}` }];
  const classification = await responses(input, false);
  let parsed: unknown; try { parsed = JSON.parse(classification.text); } catch { throw new AssistantError(503, "assistant-unavailable"); }
  if (!record(parsed) || (parsed.type !== "send_chat" && parsed.type !== "answer" && parsed.type !== "add_waypoint")) throw new AssistantError(503, "assistant-unavailable");
  if (parsed.type === "send_chat") return { ...classification, intent: "send_chat" };
  const waypoint = parsed.type === "add_waypoint";
  const researchInstructions = waypoint
    ? "Research this explicitly requested waypoint for World of Warcraft Forever version 1.60.1 (Forever, not beta or Classic). TomTom and C_Map use UiMapID: return a UiMapID confirmed by a Forever source, never an AreaID, NPC ID, or generic retail ID. The name, map, UiMapID, and percentage coordinates must all describe the same location and version. Prefer Forever guides that provide a /way #UiMapID command. Use web search to verify every field and cite the confirming sources. If any location or UiMapID detail cannot be confirmed, return an answer in the request's language explaining the uncertainty; do not guess or convert IDs."
    : "Answer the question using current web search. Prioritize Blizzard, Wowhead Forever, and Method. Distinguish Forever from beta and Classic explicitly; if not confirmed state uncertainty. Preserve the question's language and WoW proper names, and cite factual sources.";
  const research = await responses([{ role: "system", content: `${researchInstructions} For answers, respond directly in 1-3 short sentences, usually under 60 words. Skip introductions and restating the question; omit extra background, examples, or follow-up offers unless requested. Give more detail only when the user explicitly requests it. Preserve essential facts and uncertainty. If the user asks for a URL, include that URL in the answer itself, outside source citations. Never return send_chat from research. Return only JSON: ${waypoint ? "{\"type\":\"answer\",\"text\":string,\"language\":BCP-47} or, only when all waypoint details are confirmed, {\"type\":\"add_waypoint\",\"name\":string,\"map\":string,\"mapId\":positive UiMapID,\"x\":0..100,\"y\":0..100}" : "{\"type\":\"answer\",\"text\":string,\"language\":BCP-47}"}.` }, { role: "user", content: `Language: ${detectedLanguage}. Request: ${transcript}` }], true);
  return { ...research, intent: parsed.type, input: classification.input + research.input, output: classification.output + research.output };
}
function parseIntent(output: ClassifiedResponse, transcript: string): { result: Json; speechText?: string | undefined } {
  let x: unknown; try { x = JSON.parse(output.text); } catch { throw new AssistantError(503, "assistant-unavailable"); }
  let spoken: unknown; try { spoken = JSON.parse(output.speechText); } catch { /* Use the unchanged answer when annotations are not valid JSON spans. */ }
  const speechText = record(spoken) && typeof spoken.text === "string" && spoken.text.trim() ? spoken.text.trim() : undefined;
  if (!record(x) || typeof x.type !== "string") throw new AssistantError(503, "assistant-unavailable");
  if (output.intent === "send_chat" ? x.type !== "send_chat" : output.intent === "answer" ? x.type !== "answer" : x.type === "send_chat") throw new AssistantError(503, "assistant-unavailable");
  if (x.type === "send_chat") {
    if (!new Set(["party", "general", "whisper", "reply", "raid", "guild"]).has(String(x.channel))) throw new AssistantError(503, "assistant-unavailable");
    if (typeof x.text !== "string" || !x.text.trim() || x.text.length > 500 || (x.channel === "whisper" && (typeof x.recipient !== "string" || !x.recipient.trim()))) throw new AssistantError(503, "assistant-unavailable");
    const result: Json = { type: "send_chat", channel: x.channel, text: x.text };
    if (typeof x.recipient === "string" && x.recipient.trim()) result.recipient = x.recipient.trim().slice(0, 64);
    return { result };
  }
  if (x.type === "add_waypoint") {
    if (typeof x.name === "string" && x.name.trim() && typeof x.map === "string" && x.map.trim() && Number.isSafeInteger(x.mapId) && Number(x.mapId) > 0 && typeof x.x === "number" && x.x >= 0 && x.x <= 100 && typeof x.y === "number" && x.y >= 0 && x.y <= 100 && output.citations.length) return { result: { type: "add_waypoint", name: x.name.trim().slice(0, 100), map: x.map.trim().slice(0, 100), mapId: x.mapId, x: x.x, y: x.y, sources: output.citations } };
    if (typeof x.text === "string" && x.text.trim()) return { result: { type: "answer", text: x.text, language: typeof x.language === "string" ? x.language : "und", sources: output.citations }, speechText };
    throw new AssistantError(503, "assistant-unavailable");
  }
  if (x.type === "answer" && typeof x.text === "string" && x.text.trim() && x.text.length <= 4000) {
    const language = typeof x.language === "string" && /^[a-zA-Z]{2,3}(?:-[a-zA-Z0-9]{2,8})*$/.test(x.language) ? x.language : "und";
    return { result: { type: "answer", text: x.text, language, sources: output.citations }, speechText };
  }
  throw new AssistantError(503, "assistant-unavailable");
}
function b64Audio(bytes: Uint8Array): string { return Buffer.from(bytes).toString("base64"); }
function pcmWav(pcm: Buffer): Buffer {
  const header = Buffer.alloc(44);
  header.write("RIFF", 0);
  header.writeUInt32LE(36 + pcm.length, 4);
  header.write("WAVE", 8);
  header.write("fmt ", 12);
  header.writeUInt32LE(16, 16);
  header.writeUInt16LE(1, 20);
  header.writeUInt16LE(1, 22);
  header.writeUInt32LE(24000, 24);
  header.writeUInt32LE(48000, 28);
  header.writeUInt16LE(2, 32);
  header.writeUInt16LE(16, 34);
  header.write("data", 36);
  header.writeUInt32LE(pcm.length, 40);
  return Buffer.concat([header, pcm]);
}
async function realtimeSpeech(text: string, language: string, userId: string): Promise<{ base64: string; mimeType: string; audioTokens: number; inputTextTokens: number; outputTextTokens: number }> {
  if (typeof WebSocket === "undefined") throw new AssistantError(503, "assistant-unavailable");
  const ws = new WebSocket(`wss://api.openai.com/v1/realtime?model=${encodeURIComponent(process.env.ASSISTANT_OPENAI_REALTIME_MODEL ?? "gpt-realtime-2.1-mini")}`, { headers: { Authorization: `Bearer ${env("OPENAI_API_KEY")}`, "OpenAI-Safety-Identifier": createHmac("sha256", env("ASSISTANT_SAFETY_SALT")).update(userId).digest("hex") } });
  const chunks: Uint8Array[] = []; let done = false; let failure: Error | undefined; let resolve!: () => void; let audioTokens = 0; let inputTextTokens = 0; let outputTextTokens = 0;
  const finished = new Promise<void>((r) => { resolve = r; });
  ws.on("open", () => {
    ws.send(JSON.stringify({ type: "session.update", session: { type: "realtime", model: process.env.ASSISTANT_OPENAI_REALTIME_MODEL ?? "gpt-realtime-2.1-mini", output_modalities: ["audio"], audio: { output: { format: { type: "audio/pcm", rate: 24000 }, voice: "marin" } }, instructions: `Speak the following text exactly as given, in its original language (${language}). Do not add, omit, translate, or paraphrase anything. Text: ${text}` } }));
    ws.send(JSON.stringify({ type: "conversation.item.create", item: { type: "message", role: "user", content: [{ type: "input_text", text: `Read this verbatim in ${language}, without adding anything: ${text}` }] } }));
    ws.send(JSON.stringify({ type: "response.create", response: { output_modalities: ["audio"], max_output_tokens: 6000 } }));
  });
  ws.on("message", (raw) => {
    try { const e: unknown = JSON.parse(String(raw)); if (!record(e)) return;
      if (e.type === "response.output_audio.delta" && typeof e.delta === "string") chunks.push(Buffer.from(e.delta, "base64"));
      if (e.type === "response.done") {
        const response = record(e.response) ? e.response : {};
        const usage = record(response.usage) ? response.usage : {};
        const detailsIn = record(usage.input_token_details) ? usage.input_token_details : {};
        const detailsOut = record(usage.output_token_details) ? usage.output_token_details : {};
        audioTokens = Number(detailsOut.audio_tokens) || 0; inputTextTokens = Number(detailsIn.text_tokens) || 0; outputTextTokens = Number(detailsOut.text_tokens) || 0;
        done = true; resolve(); ws.close();
      }
      if (e.type === "error" || e.type === "response.failed") { failure = new Error("realtime failure"); resolve(); ws.close(); }
    } catch { failure = new Error("realtime failure"); resolve(); ws.close(); }
  });
  ws.on("error", () => { failure = new Error("realtime failure"); resolve(); });
  const timer = setTimeout(() => { failure = new Error("realtime timeout"); resolve(); ws.close(); }, 45_000);
  await finished; clearTimeout(timer);
  if (failure || !done || chunks.length === 0) throw new AssistantError(503, "assistant-unavailable");
  const audio = pcmWav(Buffer.concat(chunks)); return { base64: b64Audio(audio), mimeType: "audio/wav", audioTokens, inputTextTokens, outputTextTokens };
}
async function assistantRequest(req: AssistantRequest): Promise<unknown> {
  const u = await user(bearer(req)); const b = bodyOf(req);
  if (typeof b.requestId !== "string" || !UUID.test(b.requestId) || !["text", "voice"].includes(String(b.responseMode)) || !record(b.audio)) throw new AssistantError(400, "invalid-request");
  const audio = b.audio; if (typeof audio.base64 !== "string" || Buffer.byteLength(audio.base64, "base64") > MAX_AUDIO) throw new AssistantError(400, "invalid-audio");
  const fingerprint = createHmac("sha256", env("ASSISTANT_SAFETY_SALT")).update(JSON.stringify([b.responseMode, audio.base64, audio.mimeType, audio.durationSeconds])).digest("hex");
  const reserve = cost(3000, 1800, 3, 120, b.responseMode === "voice" ? 1500 : 0, b.responseMode === "voice" ? 6000 : 0, b.responseMode === "voice" ? 6000 : 0) + usdCredits(0.001);
  const started: unknown = await rpc("assistant_request_start", { p_user: u.id, p_request_id: b.requestId, p_fingerprint: fingerprint, p_reserve: reserve });
  if (record(started) && started.status === "completed") return started.response;
  if (record(started) && started.status !== "started") throw new AssistantError(409, "request-in-progress");
  if (!record(started) || typeof started.attempt_id !== "string" || !UUID.test(started.attempt_id)) throw new AssistantError(503, "service-unavailable");
  const attemptId = started.attempt_id;
  try {
    const transcription = await transcribe(audio);
    const classified = await classify(transcription.text, transcription.language);
    const parsed = parseIntent(classified, transcription.text);
    const intent = parsed.result;
    let final: Json; let actual: number;
    if (intent.type === "send_chat") {
       final = intent; actual = cost(classified.input, classified.output, classified.searches, transcription.seconds, 0, 0, 0);
    } else {
      const synthesized = intent.type === "answer" && b.responseMode === "voice" ? await realtimeSpeech(parsed.speechText ?? String(intent.text), String(intent.language), u.id) : undefined;
      final = { ...intent }; if (synthesized) final.audio = { base64: synthesized.base64, mimeType: synthesized.mimeType };
       actual = cost(classified.input, classified.output, classified.searches, transcription.seconds, synthesized?.inputTextTokens ?? 0, synthesized?.audioTokens ?? 0, synthesized?.outputTextTokens ?? 0);
    }
    return await rpc("assistant_request_complete", { p_user: u.id, p_request_id: b.requestId, p_attempt_id: attemptId, p_actual: actual, p_response: { requestId: b.requestId, result: final } });
  } catch (error) {
    await rpc("assistant_request_fail", { p_user: u.id, p_request_id: b.requestId, p_attempt_id: attemptId }).catch(() => undefined);
    throw error;
  }
}
async function rawBody(req: AssistantRequest): Promise<string> {
  if (typeof req.body === "string") return req.body;
  if (req.body instanceof Uint8Array) return Buffer.from(req.body).toString("utf8");
  const chunks: Uint8Array[] = []; let size = 0;
  for await (const chunk of req as unknown as AsyncIterable<Uint8Array>) {
    size += chunk.byteLength; if (size > 1024 * 1024) throw new AssistantError(413, "invalid-webhook"); chunks.push(chunk);
  }
  if (size) return Buffer.concat(chunks).toString("utf8");
  throw new AssistantError(400, "invalid-webhook");
}
function verifyStripe(raw: string, signature: string): void {
  const parts = signature.split(",").map((p) => p.split("=", 2)); const timestamp = parts.find((x) => x[0] === "t")?.[1]; const sigs = parts.filter((x) => x[0] === "v1").map((x) => x[1] ?? "");
  if (!timestamp || Math.abs(Date.now() / 1000 - Number(timestamp)) > 300) throw new AssistantError(400, "invalid-webhook-signature");
  const expected = createHmac("sha256", env("STRIPE_WEBHOOK_SECRET")).update(`${timestamp}.${raw}`).digest("hex");
  if (!sigs.some((s) => { const a = Buffer.from(s, "hex"); const b = Buffer.from(expected, "hex"); return a.length === b.length && timingSafeEqual(a, b); })) throw new AssistantError(400, "invalid-webhook-signature");
}
async function webhook(req: AssistantRequest): Promise<unknown> {
  const raw = await rawBody(req); verifyStripe(raw, header(req, "stripe-signature"));
  let event: unknown; try { event = JSON.parse(raw); } catch { throw new AssistantError(400, "invalid-webhook"); }
  if (!record(event) || !record(event.data) || !record(event.data.object)) return { received: true };
  const obj = event.data.object;
  if (event.type === "checkout.session.completed" || event.type === "checkout.session.async_payment_succeeded") {
    if (obj.payment_status !== "paid" || !record(obj.metadata) || typeof obj.id !== "string") return { received: true };
    const metadata = obj.metadata;
    const credits = Number(metadata.credits);
    if (typeof metadata.user_id !== "string" || !UUID.test(metadata.user_id) || !Number.isSafeInteger(credits) || credits <= 0 || typeof metadata.pack_id !== "string" || !/^[a-zA-Z0-9_-]{1,64}$/.test(metadata.pack_id)) return { received: true };
    await rpc("assistant_payment_credit", { p_user: metadata.user_id, p_session: obj.id, p_payment_intent: typeof obj.payment_intent === "string" ? obj.payment_intent : null, p_credits: credits, p_amount: Number(obj.amount_total) || 0 });
  } else if (event.type === "charge.refunded" && typeof obj.id === "string" && typeof obj.payment_intent === "string") {
    const refunds = record(obj.refunds) && Array.isArray(obj.refunds.data) ? obj.refunds.data : [];
    for (const refund of refunds) if (record(refund) && typeof refund.id === "string" && Number(refund.amount) > 0) await rpc("assistant_payment_refund", { p_intent: obj.payment_intent, p_refund: refund.id, p_amount: Number(refund.amount) });
  }
  return { received: true };
}
export async function routeAssistant(route: "auth" | "account" | "checkout" | "requests" | "webhook", req: AssistantRequest, res: AssistantResponse): Promise<void> {
  try {
    let result: unknown;
    if (route === "auth") {
      if (req.method !== "POST") throw new AssistantError(405, "method-not-allowed");
      const b = bodyOf(req);
      if (b.action === "request_code" && typeof b.email === "string" && b.email.length <= 320) { await authRequest("otp", { email: b.email, create_user: true }); result = { sent: true }; }
      else if (b.action === "verify_code" && typeof b.email === "string" && typeof b.code === "string") result = session(await authRequest("verify", { type: "email", email: b.email, token: b.code }));
      else if (b.action === "refresh" && typeof b.refreshToken === "string") result = session(await authRequest("token?grant_type=refresh_token", { refresh_token: b.refreshToken }));
      else if (b.action === "sign_out") { await user(bearer(req)); const c = config(); await fetch(`${c.url}/auth/v1/logout`, { method: "POST", headers: { apikey: env("SUPABASE_ANON_KEY"), Authorization: `Bearer ${bearer(req)}` } }); result = { ok: true }; }
      else throw new AssistantError(400, "invalid-request");
    } else if (route === "account") { if (req.method !== "GET") throw new AssistantError(405, "method-not-allowed"); result = await account(bearer(req)); }
    else if (route === "checkout") { if (req.method !== "POST") throw new AssistantError(405, "method-not-allowed"); result = await checkout(req); }
    else if (route === "requests") { if (req.method !== "POST") throw new AssistantError(405, "method-not-allowed"); result = await assistantRequest(req); }
    else { if (req.method !== "POST") throw new AssistantError(405, "method-not-allowed"); result = await webhook(req); }
    send(res, 200, result);
  } catch (error) {
    if (error instanceof AssistantError) send(res, error.status, { error: error.code });
    else send(res, 503, { error: "service-unavailable" });
  }
}
