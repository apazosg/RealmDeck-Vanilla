import assert from "node:assert/strict";
import test from "node:test";
import { randomUUID } from "node:crypto";
import { routeAssistant } from "../dist/src/assistant.js";

async function invoke(text, agentReply, context, outcome, characterContext, creditsPerUsd = "1", logCharacterContext, chatContext, audio, inputRate = "0") {
  const priorFetch = globalThis.fetch;
  const requests = [];
  const starts = [];
  const completions = [];
  const diagnostics = [];
  Object.assign(process.env, {
    SUPABASE_URL: "https://assistant-test.invalid",
    SUPABASE_SERVICE_ROLE_KEY: "service-test",
    SUPABASE_ANON_KEY: "anon-test",
    ASSISTANT_SAFETY_SALT: "test-salt",
    OPENROUTER_API_KEY: "mock-provider-key",
    ASSISTANT_CREDITS_PER_USD: creditsPerUsd,
    ASSISTANT_INPUT_USD_PER_MILLION_TOKENS: inputRate,
    ASSISTANT_OUTPUT_USD_PER_MILLION_TOKENS: "0",
    ASSISTANT_TRANSCRIPTION_USD_PER_MINUTE: "0",
  });
  globalThis.fetch = async (input, init = {}) => {
    const url = String(input);
    if (url.endsWith("/auth/v1/user")) return Response.json({ id: "00000000-0000-4000-8000-000000000001", email: "test@example.invalid" });
    if (url.includes("/rest/v1/rpc/assistant_request_start")) { starts.push(JSON.parse(init.body)); return Response.json({ status: "started", attempt_id: "00000000-0000-4000-8000-000000000002" }); }
    if (url.includes("/rest/v1/rpc/assistant_request_complete")) { completions.push(JSON.parse(init.body)); return Response.json(JSON.parse(init.body).p_response); }
    if (url.includes("/rest/v1/rpc/assistant_request_fail")) return Response.json({ ok: true });
    if (url.includes("/rest/v1/assistant_diagnostics")) { if (init.method === "POST") diagnostics.push(JSON.parse(init.body)); return Response.json(null); }
    if (url.startsWith("https://foreverdb.net/api/v1/")) return Response.json({ data: { name: "Treacherous Cold", sources: [] }, meta: {} });
    if (url === "https://openrouter.ai/api/v1/responses") {
      requests.push(JSON.parse(init.body));
      return Response.json(Array.isArray(agentReply) ? agentReply.shift() : agentReply);
    }
    throw new Error(`Unexpected mocked request: ${url}`);
  };
  const response = { statusCode: 200, body: undefined, status(code) { this.statusCode = code; return this; }, setHeader() {}, json(body) { this.body = body; } };
  try {
    await routeAssistant("requests", { method: "POST", headers: { authorization: "Bearer test-token" }, body: { requestId: randomUUID(), responseMode: "text", ...(audio ? { audio } : { text }), ...(chatContext ? { scope: "chat", chatContext } : {}), ...(context ? { context } : {}), ...(outcome ? { outcome } : {}), ...(characterContext ? { characterContext } : {}), ...(logCharacterContext !== undefined ? { logCharacterContext } : {}) } }, response);
     return { response, requests, starts, completions, diagnostics };
  } finally { globalThis.fetch = priorFetch; }
}

test("conversational chat preserves the exact model-provided body while measuring prefixed lines", async () => {
  const chatContext = { defaultChannel: "general", generalChannelId: 7, contacts: [] };
  const fixture = (channel, recipient, text) => ({ output: [{ type: "message", content: [{ type: "output_text", text: JSON.stringify({ type: "send_chat", channel, recipient, text, language: "es" }) }] }], usage: { input_tokens: 10, output_tokens: 2 } });
  const { response } = await invoke("dile a Ana que no voy", fixture("whisper", "Ana", "no voy"), undefined, undefined, undefined, "1", undefined, chatContext);
  assert.equal(response.statusCode, 200);
  assert.deepEqual(response.body.result, { type: "send_chat", channel: "whisper", text: "no voy", recipient: "Ana" });

  const general = await invoke("di hola", fixture("general", null, "hola"), undefined, undefined, undefined, "1", undefined, chatContext);
  assert.equal(general.response.body.result.text, "hola");
  const fallback = await invoke("di hola", fixture("general", null, "hola"), undefined, undefined, undefined, "1", undefined, { defaultChannel: "general", contacts: [] });
  assert.equal(fallback.response.body.result.text, "hola");
});

test("conversational chat enforces the 255-byte UTF-8 limit without truncating", async () => {
  const chatContext = { defaultChannel: "say", contacts: [] };
  const message = "á".repeat(126);
  const fixture = { output: [{ type: "message", content: [{ type: "output_text", text: JSON.stringify({ type: "send_chat", channel: "say", recipient: null, text: message, language: "es" }) }] }], usage: { input_tokens: 10, output_tokens: 2 } };
  const { response } = await invoke(message, fixture, undefined, undefined, undefined, "1", undefined, chatContext);
  assert.equal(response.statusCode, 200);
  assert.equal(response.body.result.type, "answer");
  assert.match(response.body.result.text, /255 bytes UTF-8/);
});

test("audio conversational chat classifies native audio once and supports audio-based /who follow-up", async () => {
  const audio = { base64: Buffer.from("wav fixture").toString("base64"), mimeType: "audio/wav", durationSeconds: 2 };
  const firstContext = { defaultChannel: "say", contacts: [] };
  const findPlayer = { output: [{ type: "message", content: [{ type: "output_text", text: JSON.stringify({ type: "find_player", channel: null, recipient: "Ana", text: "", language: "es", transcript: "busca a Ana" }) }] }], usage: { input_tokens: 10, output_tokens: 2, cost: 0.02 } };
  const first = await invoke("", findPlayer, undefined, undefined, undefined, "1000000", undefined, firstContext, audio, "1");
  assert.equal(first.response.statusCode, 200);
  assert.deepEqual(first.response.body.result, { type: "find_player", recipient: "Ana" });
  assert.equal(first.requests.length, 1);
  assert.equal(first.requests[0].model, "google/gemini-2.5-flash");
  assert.deepEqual(first.requests[0].input.at(-1).content.at(-1), { type: "input_audio", input_audio: { data: audio.base64, format: "wav" } });
  assert.equal(first.completions[0].p_actual, 20000);
  const contextTokens = Math.ceil(Buffer.byteLength(JSON.stringify(firstContext), "utf8") / 4);
  assert.equal(first.starts[0].p_reserve, 3000 + Math.ceil(audio.durationSeconds * 32) + contextTokens + 1000);

  const whoContext = { defaultChannel: "say", contacts: [{ name: "Ana", sources: ["who"], online: true }], whoQuery: "Ana" };
  const whoAnswer = { output: [{ type: "message", content: [{ type: "output_text", text: JSON.stringify({ type: "answer", channel: null, recipient: null, text: "Ana está conectada.", language: "es", transcript: "¿Está conectada?" }) }] }], usage: { input_tokens: 10, output_tokens: 2, cost: 0.02 } };
  const second = await invoke("", whoAnswer, undefined, undefined, undefined, "100", undefined, whoContext, audio);
  assert.deepEqual(second.response.body.result, { type: "answer", text: "Ana está conectada.", language: "es" });
  assert.equal(second.requests.length, 1);
  assert.deepEqual(second.requests[0].input.at(-1).content.at(-1), { type: "input_audio", input_audio: { data: audio.base64, format: "wav" } });
});

test("provider request requires a protocol tool and exposes the existing catalog without preselecting an action", async () => {
  const fixture = { output: [{ type: "message", content: [{ type: "output_text", text: JSON.stringify({ type: "answer", text: "Puedo enviar chat y usar comandos compatibles.", language: "es" }) }] }], usage: { input_tokens: 20, output_tokens: 10 } };
  const { response, requests } = await invoke("¿Qué puedes hacer?", fixture);
  const call = requests[0];
  assert.equal(requests.length, 1);
  assert.equal(call.model, process.env.ASSISTANT_OPENROUTER_RESPONSES_MODEL ?? "deepseek/deepseek-v4-flash");
  assert.equal(call.tool_choice, "required");
  assert.equal(call.tools.some((tool) => tool.type === "function" && tool.name === "answer"), true);
  assert.equal(call.tools.some((tool) => tool.type === "function" && tool.name === "game_command" && tool.parameters.properties.command.enum.includes("pvp")), true);
  assert.equal(call.tools.some((tool) => tool.type === "function" && tool.name === "send_chat" && tool.parameters.properties.channel.enum.includes("reply")), true);
  assert.equal(call.tools.some((tool) => tool.type === "function" && tool.name === "get_character_context"), true);
  assert.equal(response.body.result.type, "answer");
});

test("the exact sit request dispatches sit even when the model would return an empty promise", async () => {
  const emptyPromise = { output: [{ type: "message", content: [{ type: "output_text", text: JSON.stringify({ type: "answer", text: "Voy a ejecutarla ahora", language: "es" }) }] }], usage: { input_tokens: 20, output_tokens: 5 } };
  const { response, requests, completions } = await invoke("¿Puedes sentar a mi personaje?", emptyPromise);
  assert.equal(response.statusCode, 200);
  assert.equal(requests.length, 0, "the explicit incident intent is resolved deterministically");
  assert.deepEqual(response.body.result, { type: "game_command", command: "sit" });
  assert.match(response.body.continuation.requestId, /^[0-9a-f-]{36}$/i);
  assert.match(response.body.continuation.callId, /^call_[0-9a-f-]{36}$/i);
  assert.equal(completions[0].p_response.continuation.callId, response.body.continuation.callId);
  assert.equal(completions[0].p_response.continuationContext.transcript, "¿Puedes sentar a mi personaje?");
  assert.equal("continuationContext" in response.body, false);
  const repeat = await invoke("Sienta a mi personaje, por favor.", emptyPromise, "game_command command=pvp outcome=failed reason=command_error");
  assert.deepEqual(repeat.response.body.result, { type: "game_command", command: "sit" });
});

test("the sit request phrased as making me sit is deterministic and never sends invented chat", async () => {
  const inventedChat = { output: [{ type: "function_call", name: "send_chat", call_id: "invented-chat", arguments: JSON.stringify({ channel: "general", text: "Hello, world!" }) }], usage: { input_tokens: 20, output_tokens: 5 } };
  const sit = await invoke("¿Puedes hacer que me siente?", inventedChat);
  assert.deepEqual(sit.response.body.result, { type: "game_command", command: "sit" });
  const unrelated = await invoke("¿Qué puedes hacer?", inventedChat);
  assert.equal(unrelated.response.body.result.type, "answer");
  assert.notEqual(unrelated.response.body.result.type, "send_chat");
});

test("malformed classifier and research answer formats recover with localized answers and diagnostics", async () => {
  const malformed = { output: [{ type: "message", content: [{ type: "output_text", text: "{not valid answer json" }] }], usage: { input_tokens: 20, output_tokens: 5 } };
  const classified = await invoke("¿Qué sabes de los rifles de Treacherous Cold?", malformed);
  assert.equal(classified.response.statusCode, 200);
  assert.equal(classified.response.body.result.type, "answer");
  assert.match(classified.response.body.result.text, /No he podido responder/);
  assert.equal(classified.completions.length, 1, "format recovery follows the normal settlement path");
  assert.equal(classified.diagnostics[0].classification_data.format_recovery && JSON.parse(classified.diagnostics[0].classification_data.format_recovery).branch, "classify-direct-answer");

  process.env.FOREVERDB_API_KEY = "mock-foreverdb-key";
  const providerReplies = [
    { output: [{ type: "function_call", name: "research", call_id: "research-call", arguments: JSON.stringify({ kind: "item_source" }) }], usage: { input_tokens: 10, output_tokens: 2 } },
    { output: [{ type: "function_call", name: "foreverdb_get", call_id: "db-call", arguments: JSON.stringify({ path: "items?q=Treacherous%20Cold&limit=2" }) }], usage: { input_tokens: 10, output_tokens: 2 } },
    { output: [{ type: "message", content: [{ type: "output_text", text: "Los rifles son un objeto de WoW Forever." }] }], usage: { input_tokens: 10, output_tokens: 2 } },
  ];
  const researched = await invoke("¿Qué sabes de los rifles de Treacherous Cold?", providerReplies);
  assert.equal(researched.response.statusCode, 200);
  assert.equal(researched.response.body.result.type, "answer");
  assert.equal(researched.response.body.result.text, "Los rifles son un objeto de WoW Forever.");
  assert.deepEqual(researched.response.body.result.sources, []);
  assert.equal(researched.completions.length, 1, "recovered research completes and settles normally");
  assert.equal(JSON.parse(researched.diagnostics[0].classification_data.format_recovery).reason, "invalid-json-recovered-prose");
});

test("character identity returns only validated snapshot data or temporary unavailability without model-shaped JSON", async () => {
  const malformedModelShape = { output: [{ type: "message", content: [{ type: "output_text", text: JSON.stringify({}) }] }], usage: { input_tokens: 20, output_tokens: 5 } };
  const snapshot = { v: 1, player: { class: [1, "Warrior"], race: [1, "Human"], level: 60 } };
  const withSnapshot = await invoke("¿Sabes cuál es mi personaje?", malformedModelShape, undefined, undefined, snapshot);
  assert.equal(withSnapshot.response.statusCode, 200);
  assert.equal(withSnapshot.requests.length, 0);
  assert.equal(withSnapshot.response.body.result.type, "answer");
  assert.match(withSnapshot.response.body.result.text, /clase Warrior/);
  assert.match(withSnapshot.response.body.result.text, /raza Human/);
  assert.match(withSnapshot.response.body.result.text, /nivel 60/);
  assert.match(withSnapshot.response.body.result.text, /nombre del personaje no está incluido/);

  const withoutSnapshot = await invoke("¿Sabes cuál es mi personaje?", malformedModelShape);
  assert.equal(withoutSnapshot.response.statusCode, 200);
  assert.equal(withoutSnapshot.requests.length, 0);
  assert.equal(withoutSnapshot.response.body.result.type, "answer");
  assert.match(withoutSnapshot.response.body.result.text, /Ahora mismo no tengo una captura/);
});

test("negation, capability questions, and quoted mentions do not match the deterministic sit intent", async () => {
  const answer = { output: [{ type: "message", content: [{ type: "output_text", text: JSON.stringify({ type: "answer", text: "Entendido.", language: "es" }) }] }], usage: { input_tokens: 10, output_tokens: 4 } };
  for (const text of ["No quiero sentar a mi personaje.", "¿Sabes qué hace el comando sentar?", "Solo cito: «¿Puedes sentar a mi personaje?»."]) {
    const { response, requests } = await invoke(text, answer);
    assert.equal(response.statusCode, 200, text);
    assert.equal(requests.length, 1, text);
    assert.equal(response.body.result.type, "answer", text);
  }
});

test("provider response tool produces a normal Android-compatible answer", async () => {
  const fixture = { output: [{ type: "function_call", name: "answer", call_id: "answer-call", arguments: JSON.stringify({ text: "Puedo usar los comandos compatibles.", language: "es" }) }], usage: { input_tokens: 12, output_tokens: 4 } };
  const { response, requests } = await invoke("¿Qué puedes hacer?", fixture);
  assert.equal(requests[0].tool_choice, "required");
  assert.deepEqual(response.body.result, { type: "answer", text: "Puedo usar los comandos compatibles.", language: "es", sources: [] });
});

test("provider-selected command tool maps to the existing Android action result", async () => {
  const fixture = { output: [{ type: "function_call", name: "game_command", call_id: "call-test", arguments: JSON.stringify({ command: "pvp" }) }], usage: { input_tokens: 12, output_tokens: 4 } };
  const { response, completions } = await invoke("Actívame PvP", fixture);
  assert.deepEqual(response.body.result, { type: "game_command", command: "pvp" });
  assert.equal(completions[0].p_response.continuationContext.transcript, "Actívame PvP");
  assert.equal("continuationContext" in response.body, false, "internal continuation context is not returned to Android");
  assert.match(response.body.continuation.requestId, /^[0-9a-f-]{36}$/i);
  assert.equal(response.body.continuation.callId, "call-test");
  assert.notEqual(response.body.continuation.requestId, response.body.requestId);
});

test("follow-up provider input includes terminal action outcome", async () => {
  const fixture = { output: [{ type: "message", content: [{ type: "output_text", text: JSON.stringify({ type: "answer", text: "No se pudo confirmar.", language: "es" }) }] }], usage: { input_tokens: 10, output_tokens: 5 } };
  for (const outcome of ["failed", "confirmed", "unconfirmed"]) {
    const { requests } = await invoke("¿Lo hiciste?", fixture, `previous action context from Android ${"action.followUpContext()"} outcome=${outcome} reason=bridge-result`);
    assert.match(requests[0].input[0].content, new RegExp(`outcome=${outcome}`));
    assert.match(requests[0].input[0].content, /previous action context from Android action\.followUpContext\(\) outcome=/);
    assert.match(requests[0].input[0].content, /reason=bridge-result/);
    assert.match(requests[0].input[0].content, /do not claim an unobserved effect/i);
  }
});

test("character-context tool resumes the same agent with the real snapshot and no tools", async () => {
  const characterContext = {
    v: 1,
    player: { class: [1, "Warrior"], level: 60, race: [1, "Human"] },
    location: { map: 1429, zone: "Elwynn Forest", subzone: "Goldshire", x: 42, y: 61 },
    state: { combat: false, group: ["solo", 1], health: [100, 100], power: [1, 100, 100] },
    equipment: [], items: [], unavailable: ["player.spec", "professions", "recipes", "quests", "bags"],
  };
  const providerReplies = [
    { output: [{ type: "function_call", name: "get_character_context", call_id: "context-call", arguments: "{}" }], usage: { input_tokens: 10, output_tokens: 2, cost: 0.002 } },
    { output: [{ type: "message", content: [{ type: "output_text", text: JSON.stringify({ type: "answer", text: "Eres un guerrero humano de nivel 60, en Goldshire.", language: "es" }) }] }], usage: { input_tokens: 20, output_tokens: 8, cost: 0.003 } },
  ];
  const { response, requests, completions } = await invoke("¿Qué clase y nivel tengo?", providerReplies, undefined, undefined, characterContext, "1000");
  assert.equal(requests.length, 2);
  assert.deepEqual(requests[1].input.at(-1), { type: "function_call_output", call_id: "context-call", output: JSON.stringify({ available: true, snapshot: characterContext }) });
  assert.equal(requests[1].tools, undefined);
  assert.equal(requests[1].input.some((item) => item.type === "function_call" && item.name === "get_character_context"), true);
  assert.deepEqual(response.body.result, { type: "answer", text: "Eres un guerrero humano de nivel 60, en Goldshire.", language: "es", sources: [] });
  assert.equal(completions[0].p_actual, 5, "Both provider response costs must be included in settlement.");
});

test("character-context tool returns explicit unavailability when Android supplied no snapshot", async () => {
  const providerReplies = [
    { output: [{ type: "function_call", name: "get_character_context", call_id: "context-missing", arguments: "{}" }], usage: { input_tokens: 5, output_tokens: 1 } },
    { output: [{ type: "message", content: [{ type: "output_text", text: JSON.stringify({ type: "answer", text: "No tengo una captura actual de tu personaje.", language: "es" }) }] }], usage: { input_tokens: 9, output_tokens: 4 } },
  ];
  const { response, requests } = await invoke("¿Qué nivel tengo?", providerReplies);
  assert.equal(requests.length, 2);
  assert.deepEqual(JSON.parse(requests[1].input.at(-1).output), { available: false, reason: "Character context is not available in this request; no current character snapshot was supplied by Android." });
  assert.equal(requests[1].tools, undefined);
  assert.equal(response.body.result.language, "es");
});

test("General.log character context is used only after request classification and labeled as the last record", async () => {
  const logCharacter = { name: "Aelwyn", class: "Druid", race: "Night Elf", specialization: "Restoration", level: 60, zone: "Ashenvale", subzone: "Astranaar" };
  const replies = [
    { output: [{ type: "function_call", name: "get_character_context", call_id: "log-context-call", arguments: "{}" }], usage: { input_tokens: 8, output_tokens: 2 } },
    { output: [{ type: "message", content: [{ type: "output_text", text: JSON.stringify({ type: "answer", text: "Según el último registro, Aelwyn estaba en Astranaar.", language: "es" }) }] }], usage: { input_tokens: 12, output_tokens: 4 } },
  ];
  const { response, requests } = await invoke("¿Dónde estaba mi personaje?", replies, undefined, undefined, undefined, "1", logCharacter);
  assert.equal(requests.length, 2);
  assert.equal(JSON.stringify(requests[0].input).includes(JSON.stringify(logCharacter)), false, "the log record is not sent to classification");
  assert.deepEqual(JSON.parse(requests[1].input.at(-1).output), { available: true, source: "last_log_record", snapshot: logCharacter });
  assert.match(requests[1].input[0].content, /last log record, not current\/live state/i);
  assert.equal(response.body.result.type, "answer");
});

test("identity uses a valid General.log record and malformed log data is ignored without rejecting the request", async () => {
  const identity = await invoke("¿Cómo se llama mi personaje?", {}, undefined, undefined, { v: 1, player: { class: [1, "Warrior"], level: 10 } }, "1", { name: "Aelwyn", zone: "Ashenvale" });
  assert.match(identity.response.body.result.text, /último registro/);
  assert.match(identity.response.body.result.text, /Aelwyn/);
  assert.match(identity.response.body.result.text, /Ashenvale/);
  assert.doesNotMatch(identity.response.body.result.text, /Warrior/);
  const answer = { output: [{ type: "function_call", name: "get_character_context", call_id: "legacy-call", arguments: "{}" }], usage: { input_tokens: 5, output_tokens: 1 } };
  const legacy = { v: 1, player: { class: [1, "Warrior"], level: 60 } };
  const malformed = await invoke("¿Qué clase tengo?", [answer, { output: [{ type: "message", content: [{ type: "output_text", text: JSON.stringify({ type: "answer", text: "Eres guerrero.", language: "es" }) }] }] }], undefined, undefined, legacy, "1", { name: "", event: "forbidden" });
  assert.equal(malformed.response.statusCode, 200);
  assert.deepEqual(JSON.parse(malformed.requests[1].input.at(-1).output), { available: true, snapshot: legacy });
});

test("action continuation resumes the original call with outcome, answers only, and deduplicates without another model call", async () => {
  const priorFetch = globalThis.fetch;
  const parentId = randomUUID(); const continuationId = randomUUID(); const callId = "original-tool-call";
  const providerCalls = []; const reservations = []; const completions = []; const completionArgs = []; let diagnosticReads = 0;
  const parentResponse = { requestId: parentId, continuation: { requestId: continuationId, callId }, continuationContext: { transcript: "Actívame PvP", language: "es" }, result: { type: "game_command", command: "pvp" } };
  Object.assign(process.env, {
    SUPABASE_URL: "https://assistant-test.invalid", SUPABASE_SERVICE_ROLE_KEY: "service-test", SUPABASE_ANON_KEY: "anon-test",
    ASSISTANT_SAFETY_SALT: "test-salt", OPENROUTER_API_KEY: "mock-provider-key", ASSISTANT_CREDITS_PER_USD: "1000",
    ASSISTANT_INPUT_USD_PER_MILLION_TOKENS: "10000", ASSISTANT_OUTPUT_USD_PER_MILLION_TOKENS: "20000",
  });
  globalThis.fetch = async (input, init = {}) => {
    const url = String(input);
    if (url.endsWith("/auth/v1/user")) return Response.json({ id: "00000000-0000-4000-8000-000000000001", email: "test@example.invalid" });
    if (url.includes("/rest/v1/assistant_requests?")) return Response.json([{ status: "completed", response: parentResponse }]);
    if (url.includes("/rest/v1/assistant_diagnostics?")) { diagnosticReads++; return Response.json({ message: "diagnostics unavailable" }, { status: 503 }); }
    if (url.includes("/rest/v1/rpc/assistant_request_start")) {
      const args = JSON.parse(init.body); reservations.push(args);
      return Response.json(completions.length ? { status: "completed", response: completions[0] } : { status: "started", attempt_id: "00000000-0000-4000-8000-000000000002" });
    }
    if (url.includes("/rest/v1/rpc/assistant_request_complete")) {
      const args = JSON.parse(init.body); completionArgs.push(args); completions.push(args.p_response); return Response.json(args.p_response);
    }
    if (url.includes("/rest/v1/rpc/assistant_request_fail")) return Response.json({ ok: true });
    if (url.includes("/rest/v1/assistant_diagnostics")) return Response.json(null);
    if (url === "https://openrouter.ai/api/v1/responses") {
      providerCalls.push(JSON.parse(init.body));
      return Response.json({ output: [{ type: "message", content: [{ type: "output_text", text: JSON.stringify({ type: "answer", text: "No se pudo confirmar el cambio de PvP.", language: "es" }) }] }], usage: { input_tokens: 10, output_tokens: 5, cost: 0.012 } });
    }
    throw new Error(`Unexpected mocked request: ${url}`);
  };
  const input = { requestId: continuationId, parentRequestId: parentId, responseMode: "text", toolResult: { callId, outcome: "failed", bridgeStatus: "returned-false" } };
  const invoke = async () => {
    const response = { statusCode: 200, body: undefined, status(code) { this.statusCode = code; return this; }, setHeader() {}, json(body) { this.body = body; } };
    await routeAssistant("requests", { method: "POST", headers: { authorization: "Bearer test-token" }, body: input }, response);
    return response;
  };
  try {
    const first = await invoke(); const retry = await invoke();
    assert.equal(first.body.result.text, "No se pudo confirmar el cambio de PvP.");
    assert.equal(first.body.result.type, "answer");
    assert.equal(providerCalls.length, 1);
    assert.equal(diagnosticReads, 0, "continuation does not depend on best-effort diagnostics");
    assert.equal(completionArgs[0].p_actual, 12, "reported provider cost is not added to token-rate estimates");
    assert.equal(reservations.length, 2);
    assert.equal(reservations[0].p_fingerprint, reservations[1].p_fingerprint);
    assert.equal(providerCalls[0].tools, undefined);
    assert.deepEqual(providerCalls[0].input.slice(-2), [
      { type: "function_call", name: "game_command", call_id: callId, arguments: JSON.stringify({ command: "pvp" }) },
      { type: "function_call_output", call_id: callId, output: JSON.stringify(input.toolResult) },
    ]);
    assert.equal(retry.body.result.text, first.body.result.text);
  } finally { globalThis.fetch = priorFetch; }
});

test("voice continuation streams PCM and terminal answer while retaining JSON/WAV fallback", async () => {
  const priorFetch = globalThis.fetch; const parentId = randomUUID(); const continuationId = randomUUID(); const callId = "voice-tool-call";
  const parentResponse = { requestId: parentId, continuation: { requestId: continuationId, callId }, continuationContext: { transcript: "Siéntate", language: "es" }, result: { type: "game_command", command: "sit" } };
  let completed; let actualCredits;
  Object.assign(process.env, { SUPABASE_URL: "https://assistant-test.invalid", SUPABASE_SERVICE_ROLE_KEY: "service-test", SUPABASE_ANON_KEY: "anon-test", ASSISTANT_SAFETY_SALT: "test-salt", OPENROUTER_API_KEY: "mock-provider-key", ASSISTANT_CREDITS_PER_USD: "1000", ASSISTANT_INPUT_USD_PER_MILLION_TOKENS: "10000", ASSISTANT_OUTPUT_USD_PER_MILLION_TOKENS: "20000" });
  globalThis.fetch = async (input, init = {}) => {
    const url = String(input);
    if (url.endsWith("/auth/v1/user")) return Response.json({ id: "00000000-0000-4000-8000-000000000001", email: "test@example.invalid" });
    if (url.includes("/rest/v1/assistant_requests?")) return Response.json([{ status: "completed", response: parentResponse }]);
    if (url.includes("/rest/v1/rpc/assistant_request_start")) return Response.json({ status: "started", attempt_id: "00000000-0000-4000-8000-000000000002" });
    if (url === "https://openrouter.ai/api/v1/responses") return Response.json({ output: [{ type: "message", content: [{ type: "output_text", text: JSON.stringify({ type: "answer", text: "No se confirmó que te sentaras.", language: "es" }) }] }], usage: { input_tokens: 10, output_tokens: 5 } });
    if (url === "https://openrouter.ai/api/v1/audio/speech") return new Response(new Uint8Array([1, 2, 3, 4]), { headers: { "x-generation-id": "speech-generation" } });
    if (url.includes("/api/v1/generation?id=speech-generation")) return Response.json({ data: { total_cost: 0.001 } });
    if (url.includes("/rest/v1/rpc/assistant_request_complete")) { const request = JSON.parse(init.body); completed = request.p_response; actualCredits = request.p_actual; return Response.json(completed); }
    if (url.includes("/rest/v1/rpc/assistant_request_fail")) return Response.json({ ok: true });
    if (url.includes("/rest/v1/assistant_diagnostics")) return Response.json(null);
    throw new Error(`Unexpected mocked request: ${url}`);
  };
  const writes = [];
  const response = { statusCode: 200, body: undefined, status(code) { this.statusCode = code; return this; }, setHeader(name, value) { this.headers ??= {}; this.headers[name] = value; }, json(body) { this.body = body; }, write(chunk) { writes.push(chunk); return true; }, end() { this.ended = true; }, flushHeaders() {} };
  try {
    await routeAssistant("requests", { method: "POST", headers: { authorization: "Bearer test-token", accept: "application/x-ndjson" }, body: { requestId: continuationId, parentRequestId: parentId, responseMode: "voice", toolResult: { callId, outcome: "unconfirmed", bridgeStatus: "timeout" } } }, response);
    assert.equal(response.headers["Content-Type"], "application/x-ndjson; charset=utf-8");
    const events = writes.map((line) => JSON.parse(line));
    assert.equal(events[0].type, "audio");
    assert.equal(Buffer.from(events[0].data, "base64").length, 4);
    assert.equal(events.at(-1).type, "result");
    assert.equal(events.at(-1).response.result.text, "No se confirmó que te sentaras.");
    assert.equal("audio" in events.at(-1).response.result, false);
    assert.equal(response.ended, true);
    assert.equal(typeof completed.result.audio.base64, "string", "completed response preserves the JSON/WAV fallback");
    assert.equal(actualCredits, 201, "token-rate estimate and reported TTS cost are both settled once");
  } finally { globalThis.fetch = priorFetch; }
});
