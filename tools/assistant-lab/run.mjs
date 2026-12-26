// Run via `npm --prefix services/backend run assistant:lab` (builds the current backend first).
import assert from 'node:assert/strict';
import { spawn, spawnSync, execFileSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { createInterface } from 'node:readline';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../../', import.meta.url));
const args = process.argv.slice(2);
const regression = args.length === 1 && args[0] === '--regression';
if (args.includes('--regression') && !regression) throw new Error('usage: run.mjs --regression');
const query = regression ? '' : args.join(' ').trim();
const live = Boolean(query);
const lua = ['lua', 'texlua'].find(bin => spawnSync(bin, ['-v'], { stdio: 'ignore' }).status === 0);
if (!lua) throw new Error('El laboratorio requiere lua o texlua en PATH.');
const client = spawn(lua, ['tools/assistant-lab/client.lua', 'realmdeck-forever/src/main/assets/assistant/WoWForeverAssistantBridge.lua'], {
  cwd: root, stdio: ['pipe', 'pipe', 'inherit'],
});
const lines = createInterface({ input: client.stdout, crlfDelay: Infinity })[Symbol.asyncIterator]();
let phase = 'carga del addon';
async function key(command) {
  const deadline = setTimeout(() => client.kill('SIGKILL'), 5000);
  try {
    client.stdin.write(command + '\n');
    const { value, done } = await lines.next();
    assert.ok(!done, `El cliente Lua dejó de responder en ${command.split(' ')[0]}`);
    return value;
  } finally {
    clearTimeout(deadline);
  }
}

let id = randomUUID();
async function exchange(wire, nonce, expected) {
  await key('focus');
  await key('paste ' + wire);
  await key('tick 0.2'); // deja llegar el eco del servidor simulado antes de copiar el acuse
  await key('focus');
  const ack = await key('copy');
  await key('tick 0');
  const prefix = `WFBRIDGE:1:${id}:${nonce}:`;
  assert.ok(ack.startsWith(prefix), `Acuse ausente u obsoleto: ${ack}`);
  const payload = ack.slice(prefix.length);
  assert.equal(payload.split('|trace:')[0], expected, `Se esperaba ${expected}; recibido: ${ack}`);
}

async function hexExchange(wire, nonce, terminalCode, target = null) {
  await key('target ' + (target ?? 'none'));
  await key('focushex');
  await key('type ' + Buffer.from(wire, 'utf8').toString('hex') + 'z');
  await key('tick 0.2');
  const pixels = await key('pixels');
  assert.equal(pixels.length, 56, `Marcador hex de longitud incorrecta: ${pixels.length}`);
  const bytes = [];
  for (let i = 0; i < pixels.length; i += 8) bytes.push(parseInt(pixels.slice(i, i + 8), 2));
  assert.equal(bytes[0], 0xD3, 'Prefijo visual incorrecto.');
  assert.equal(bytes.slice(1, 5).map(byte => byte.toString(16).padStart(2, '0')).join(''), nonce.slice(0, 8), 'Nonce visual incorrecto.');
  assert.equal(bytes[5] >> 4, terminalCode, `Código terminal visual incorrecto: ${bytes[5] >> 4}`);
  assert.equal(bytes.slice(0, 6).reduce((checksum, byte) => checksum ^ byte, 0x5A), bytes[6], 'Checksum visual incorrecto.');
  const traces = diagnosticRecords(await key('traces'), 'REALMDECK_TRACE_V1 ')
    .filter(record => record.requestId === id && record.nonce === nonce);
  assert.ok(traces.some(record => record.event.stage === 'hex_transport' && record.event.status === 'payload_received'), 'Falta traza correlacionada del tecleo recibido.');
  assert.ok(traces.some(record => record.event.stage === 'acknowledgement'), 'Falta traza correlacionada del resultado.');
  return bytes;
}

function actionWire(action, nonce) {
  const key = `1|${id}|${nonce}`;
  const hex = text => Buffer.from(text, 'utf8').toString('hex');
  switch (action.type) {
    case 'send_chat': return `chat|${key}|${action.channel}|${hex(action.text)}`;
    case 'game_command': return `command|${key}|${action.command}|${hex(action.argument ?? '')}`;
    case 'add_waypoint': return `payload|${key}|${action.mapId}|${action.x.toFixed(6)}|${action.y.toFixed(6)}|${hex(action.name)}`;
    default: throw new Error(`Acción desconocida: ${action.type}`);
  }
}

function diagnosticRecords(logs, prefix) {
  return logs.split('\t').filter(line => line.startsWith(prefix))
    .map(line => JSON.parse(line.slice(prefix.length)));
}

try {
  phase = 'traza de start malformado';
  const badNonce = randomUUID();
  await key('focus');
  await key(`paste start|bad-version|${id}|${badNonce}`);
  const malformedTraces = diagnosticRecords(await key('traces'), 'REALMDECK_TRACE_V1 ');
  const malformed = malformedTraces.filter(record => record.requestId === id && record.nonce === badNonce);
  assert.equal(malformed.length, 2, 'El start malformado debe producir marcas de entrada y descarte correlacionadas.');
  assert.deepEqual(malformed.map(record => record.event.status), ['started', 'rejected']);
  assert.ok(malformed.every(record => record.event.stage === 'transport_parse' && record.event.data.phase === 'start'));
  assert.deepEqual(malformed.map(record => record.event.data.reason), ['parse_pending', 'invalid_start_fields']);
  assert.ok(malformed.every(record => record.event.seq > 0));
  assert.ok(!JSON.stringify(malformed).includes('bad-version|'), 'La traza no debe incluir el texto de entrada.');
  console.log(`OK: start malformado correlacionado sin falsificar recepción/ready (${id}).`);

  phase = 'start realista con pipes duplicados';
  const doubledNonce = randomUUID();
  await key('focus');
  await key(`paste start||1||${id}||${doubledNonce}`);
  await key('focus');
  const doubledAck = await key('copy');
  assert.ok(doubledAck.startsWith(`WFBRIDGE:1:${id}:${doubledNonce}:ready`), `Start con pipes duplicados no produjo ready: ${doubledAck}`);
  const wireTraces = diagnosticRecords(await key('traces'), 'REALMDECK_TRACE_V1 ');
  const doubled = wireTraces.filter(record => record.requestId === id && record.nonce === doubledNonce);
  assert.deepEqual(doubled.map(record => record.event.stage).filter(stage => stage !== 'focus'),
    ['transport_parse', 'transport_parse', 'transport', 'acknowledgement']);
  assert.deepEqual(doubled.filter(record => record.event.stage === 'transport_parse').map(record => record.event.status),
    ['started', 'accepted']);
  assert.ok(doubled.every(record => record.event.seq > 0));
  assert.equal(new Set(doubled.map(record => record.event.seq)).size, doubled.length, 'Los números de secuencia deben ser únicos.');
  console.log(`OK: start con pipes duplicados normalizado y acuse confirmado (${id}).`);

  phase = 'contexto de personaje desde General.log';
  await key('event PLAYER_ENTERING_WORLD');
  let contextLogs = diagnosticRecords(await key('contexts'), 'REALMDECK_CONTEXT_V1 ');
  assert.equal(contextLogs.length, 1, 'PLAYER_ENTERING_WORLD debe emitir el contexto al log.');
  assert.equal(contextLogs[0].context.name, 'Testhero');
  assert.equal(contextLogs[0].context.class, 'Warrior');
  assert.equal(contextLogs[0].context.race, 'Human');
  assert.equal(contextLogs[0].context.specialization, 'Arms');
  assert.equal(contextLogs[0].context.level, 60);
  assert.equal(contextLogs[0].context.zone, 'Elwynn Forest');
  await key('zone Stormwind City|Trade District');
  await key('event ZONE_CHANGED_NEW_AREA');
  await key('event PLAYER_LEVEL_UP 61');
  contextLogs = diagnosticRecords(await key('contexts'), 'REALMDECK_CONTEXT_V1 ');
  assert.equal(contextLogs.length, 3, 'Los cambios de zona y nivel deben emitir nuevos contextos.');
  assert.equal(contextLogs[1].context.zone, 'Stormwind City');
  assert.equal(contextLogs[1].context.subzone, 'Trade District');
  assert.equal(contextLogs[2].context.level, 61);
  const context = contextLogs.at(-1).context;
  console.log(`OK: contexto plano de personaje desde REALMDECK_CONTEXT_V1: ${JSON.stringify(context)}`);

  const cases = regression
      ? [
        { fixture: 'pvp', expected: '/pvp', backendResult: { type: 'game_command', command: 'pvp' } },
        { fixture: 'roll', expected: '/roll 1-100', backendResult: { type: 'game_command', command: 'roll', argument: '1-100' } },
      ]
    : [{ fixture: null, expected: null }];
  for (const testCase of cases) {
    id = randomUUID();
    phase = 'petición del asistente';
    if (live) console.log(`Consulta real: ${query}`);
    const backend = 'services/backend/test/assistant-lab.mjs';
    const command = live
      ? ['--env-file-if-exists=services/backend/.env.local', backend, '--live', query]
      : testCase.fixture ? [backend, '--fixture', testCase.fixture] : [backend];
    const result = JSON.parse(execFileSync(process.execPath, command, {
      cwd: root, env: { ...process.env, ASSISTANT_LAB_REQUEST_ID: id }, input: JSON.stringify(context),
      encoding: 'utf8', stdio: ['pipe', 'pipe', 'inherit'], timeout: live ? 180000 : 15000,
    }));
    if (!testCase.fixture && !live) assert.deepEqual(result, { type: 'send_chat', channel: 'guild', text: '¡Hola, clan!' });
    if (testCase.fixture) assert.deepEqual(result, testCase.backendResult);
    console.log(`OK: el asistente (${live ? 'modelo real' : 'modelo simulado'}) devolvió ${JSON.stringify(result)}.`);

    if (result.type !== 'answer') {
      phase = `${result.type} / ready`;
      const nonce = randomUUID();
      await exchange(`start|1|${id}|${nonce}`, nonce, 'ready');
      phase = `${result.type} / acuse final`;
      await exchange(actionWire(result, nonce), nonce, 'ok');
      const effect = await key(regression ? 'interpreted' : 'effect');
      if (regression) assert.equal(effect, testCase.expected, `El intérprete recibió ${JSON.stringify(effect)}; se esperaba ${JSON.stringify(testCase.expected)}`);
      else if (!live) assert.equal(effect, `GUILD ${result.text}`);
      console.log(regression ? `OK: intérprete recibió exactamente ${JSON.stringify(effect)}.` : `OK: el addon confirmó la acción. Efecto simulado: ${effect}`);
    }
  }

  id = randomUUID();
  phase = 'transporte hexadecimal waypoint';
  let nonce = randomUUID();
  const waypointWire = `payload|1|${id}|${nonce}|1429|42.000000|61.000000|${Buffer.from('Prueba').toString('hex')}`;
  await hexExchange(waypointWire, nonce, 1);
  assert.equal(await key('effect'), 'WAYPOINT 1429 42.0 61.0 Prueba');
  console.log(`OK: Ctrl+F11 dispatch waypoint real simulado, código visual 1 y nonce ${nonce.slice(0, 8)}.`);

  phase = 'petición de sentar del incidente, sin modelo ni acuse prefabricado';
  id = randomUUID(); nonce = randomUUID();
  const sit = JSON.parse(execFileSync(process.execPath, ['services/backend/test/assistant-lab.mjs', '--sit-incident'], {
    cwd: root, env: { PATH: process.env.PATH, ASSISTANT_LAB_REQUEST_ID: id, ASSISTANT_CREDITS_PER_USD: '1' }, input: JSON.stringify(context), encoding: 'utf8',
  }));
  assert.deepEqual(sit, { type: 'game_command', command: 'sit' });
  await hexExchange(actionWire(sit, nonce), nonce, 1);
  assert.equal(await key('effect'), 'EMOTE SIT');
  console.log('OK: petición original → orden sit → PerformEmote(SIT) simulado → acuse correlacionado.');

  phase = 'transporte hexadecimal reply UTF-8';
  id = randomUUID();
  nonce = randomUUID();
  const reply = '¡Sí, amigo! ¿Qué tal?';
  const replyWire = `chat|1|${id}|${nonce}|reply|${Buffer.from(reply, 'utf8').toString('hex')}`;
  await hexExchange(replyWire, nonce, 1, 'Amigo-Reino');
  assert.equal(await key('effect'), `WHISPER Amigo-Reino ${reply}`);
  console.log(`OK: reply acentuado/puntuado confirmado por eco propio exacto, código visual 1 y nonce ${nonce.slice(0, 8)}.`);

  phase = 'transporte hexadecimal reply sin destino';
  id = randomUUID();
  nonce = randomUUID();
  const missingTargetWire = `chat|1|${id}|${nonce}|reply|${Buffer.from('No debe enviarse').toString('hex')}`;
  await hexExchange(missingTargetWire, nonce, 6);
  assert.equal(await key('effect'), '', 'Un reply sin destino no debe producir ningún envío.');
  console.log(`OK: reply sin destino rechazado sin envío, código visual 6 y nonce ${nonce.slice(0, 8)}.`);

  phase = 'transporte hexadecimal comando inválido';
  id = randomUUID();
  nonce = randomUUID();
  const invalidCommandWire = `command|1|${id}|${nonce}|not_a_command|`;
  await hexExchange(invalidCommandWire, nonce, 13);
  assert.equal(await key('effect'), '', 'Un comando inválido no debe producir efecto.');
  console.log(`OK: comando inválido sin efecto, código visual 13 y nonce ${nonce.slice(0, 8)}.`);
} catch (error) {
  console.error(`FALLO [${phase}]: ${error.message}`);
  process.exitCode = 1;
} finally {
  client.stdin.end();
  client.kill();
}
