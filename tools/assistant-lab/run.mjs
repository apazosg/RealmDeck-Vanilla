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
const client = spawn(lua, ['tools/assistant-lab/client.lua', 'app/src/main/assets/assistant/WoWForeverAssistantBridge.lua'], {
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
  if (expected === 'context') {
    assert.ok(payload.startsWith('context:'), `Contexto no disponible: ${payload}`);
    return JSON.parse(payload.slice(8));
  }
  assert.equal(payload.split('|trace:')[0], expected, `Se esperaba ${expected}; recibido: ${ack}`);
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

try {
  phase = 'contexto / ready';
  await exchange(`start|1|${id}|context-1`, 'context-1', 'ready');
  phase = 'captura de contexto';
  const context = await exchange(`context|1|${id}|context-1`, 'context-1', 'context');
  assert.equal(context.v, 1);
  delete context._trace; // AssistantGameInput tampoco lo envía al backend.
  console.log(`OK: contexto del addon para ${id}: ${JSON.stringify(context)}`);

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
} catch (error) {
  console.error(`FALLO [${phase}]: ${error.message}`);
  process.exitCode = 1;
} finally {
  client.stdin.end();
  client.kill();
}
