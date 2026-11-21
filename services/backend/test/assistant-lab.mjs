#!/usr/bin/env node
import { randomUUID } from "node:crypto";

let phase = "input";
let diagnosticPhase;
const live = process.argv[2] === "--live";
const liveText = process.argv[3];
const fixture = process.argv[2] === "--fixture" ? process.argv[3] : undefined;
const fixtures = {
  pvp: { type: "game_command", command: "pvp", argument: "/PvP" },
  roll: { type: "game_command", command: "roll", argument: "1-100" },
};
const realFetch = globalThis.fetch;
const originalConsole = { info: console.info, warn: console.warn, error: console.error, log: console.log };
for (const name of Object.keys(originalConsole)) console[name] = (...args) => process.stderr.write(`${args.map(String).join(" ")}\n`);

function reply(value, status = 200) {
  return Response.json(value, { status });
}

globalThis.fetch = async (input, init = {}) => {
  const url = String(input);
  if (url.endsWith("/auth/v1/user")) {
    phase = "authentication";
    return reply({ id: "00000000-0000-4000-8000-000000000001", email: "assistant-lab@invalid.local" });
  }
  if (url.includes("/rest/v1/rpc/assistant_request_start")) {
    phase = "reservation";
    return reply({ status: "started", attempt_id: "00000000-0000-4000-8000-000000000002" });
  }
  if (url.includes("/rest/v1/rpc/assistant_request_complete")) {
    phase = "settlement";
    const request = JSON.parse(init.body);
    return reply({ ...request.p_response, balance: 1000000 - Number(request.p_actual || 0) });
  }
  if (url.includes("/rest/v1/rpc/assistant_request_fail")) return reply({ ok: true });
  if (url.includes("/rest/v1/assistant_diagnostics")) {
    try { diagnosticPhase = JSON.parse(init.body).phase; } catch { /* Keep route phase fallback for malformed diagnostics. */ }
    return reply(null);
  }
  if (url.startsWith("https://assistant-lab.invalid/")) return reply(null);
  const parsed = new URL(url);
  const liveHosts = new Set(["openrouter.ai", "api.exa.ai", "api.search.brave.com", "api.tavily.com", "foreverdb.net"]);
  if (live && liveHosts.has(parsed.hostname)) {
    phase = parsed.hostname === "openrouter.ai" ? "model" : parsed.hostname === "foreverdb.net" ? "foreverdb" : "search";
    return realFetch(input, init);
  }
  if (!live && url === "https://openrouter.ai/api/alpha/decisions") {
    phase = "classification";
    return reply({ answers: { intent: { type: "choice", choice: fixture ? "game_command" : "send_chat" }, research_kind: { type: "choice", choice: "other" } }, usage: { input_tokens: 0, output_tokens: 0, cost: 0 } });
  }
  if (!live && url === "https://openrouter.ai/api/v1/responses") {
    phase = "extraction";
    const output = fixtures[fixture] ?? { type: "send_chat", channel: "guild", text: "¡Hola, clan!" };
    return reply({ output: [{ type: "message", content: [{ type: "output_text", text: JSON.stringify(output) }] }], usage: { input_tokens: 0, output_tokens: 0 } });
  }
  throw new Error(`Unexpected fetch in ${phase}: ${parsed.origin}`);
};

async function main() {
  try {
    const raw = await new Promise((resolve, reject) => {
      let data = "";
      process.stdin.setEncoding("utf8");
      process.stdin.on("data", (chunk) => { data += chunk; });
      process.stdin.on("end", () => resolve(data));
      process.stdin.on("error", reject);
    });
    const snapshot = JSON.parse(raw);
    if (!snapshot || typeof snapshot !== "object" || Array.isArray(snapshot) || snapshot.v !== 1) throw new Error("expected snapshot v1 JSON object");
    if (live && (typeof liveText !== "string" || !liveText.trim() || process.argv.length !== 4)) throw new Error("usage: assistant-lab.mjs --live 'consulta libre'");
    if (process.argv[2] === "--fixture" && (!fixtures[fixture] || process.argv.length !== 4)) throw new Error("usage: assistant-lab.mjs --fixture pvp|roll");

    Object.assign(process.env, {
      SUPABASE_URL: "https://assistant-lab.invalid",
      SUPABASE_SERVICE_ROLE_KEY: "assistant-lab-service-key",
      SUPABASE_ANON_KEY: "assistant-lab-anon-key",
      ASSISTANT_SAFETY_SALT: "assistant-lab-salt",
      ...(!live ? {
        OPENROUTER_API_KEY: "assistant-lab-model-key",
        ASSISTANT_CREDITS_PER_USD: "1",
        ASSISTANT_INPUT_USD_PER_MILLION_TOKENS: "0",
        ASSISTANT_OUTPUT_USD_PER_MILLION_TOKENS: "0",
        ASSISTANT_TRANSCRIPTION_USD_PER_MINUTE: "0",
      } : {}),
    });
    const { routeAssistant } = await import("../dist/src/assistant.js");
    const response = {
      statusCode: 200,
      body: undefined,
      status(code) { this.statusCode = code; return this; },
      setHeader() {},
      json(body) { this.body = body; },
    };
    await routeAssistant("requests", {
      method: "POST",
      headers: { authorization: "Bearer assistant-lab-token", "content-type": "application/json" },
      body: { requestId: process.env.ASSISTANT_LAB_REQUEST_ID ?? randomUUID(), responseMode: "text", text: live ? liveText : "Di al clan: ¡Hola, clan!", characterContext: snapshot },
    }, response);

    if (response.statusCode < 200 || response.statusCode >= 300) {
      process.stderr.write(`${JSON.stringify({ status: response.statusCode, phase: diagnosticPhase ?? phase, error: response.body?.error ?? "assistant-request-failed" })}\n`);
      process.exitCode = 1;
      return;
    }
    process.stdout.write(`${JSON.stringify(response.body?.result ?? response.body)}\n`);
  } catch (error) {
    process.stderr.write(`${JSON.stringify({ status: 500, phase, error: error instanceof Error ? error.name : "error" })}\n`);
    process.exitCode = 1;
  }
}

await main();
