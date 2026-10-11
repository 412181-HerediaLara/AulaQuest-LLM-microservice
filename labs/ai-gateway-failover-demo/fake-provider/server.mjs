import http from 'node:http';

const port = Number(process.env.FAKE_PROVIDER_PORT ?? 9090);
const aliases = ['demo-a', 'demo-b', 'demo-c'];
const success = () => ({mode: 'success'});
const state = { programs: Object.fromEntries(aliases.map(alias => [alias, success()])), calls: Object.fromEntries(aliases.map(alias => [alias, 0])), remainingFailures: {} };

function reset() {
  state.programs = Object.fromEntries(aliases.map(alias => [alias, success()]));
  state.calls = Object.fromEntries(aliases.map(alias => [alias, 0]));
  state.remainingFailures = {};
}
function send(response, status, body) { response.writeHead(status, {'content-type': 'application/json', 'cache-control': 'no-store'}); response.end(JSON.stringify(body)); }
function read(request) { return new Promise(resolve => { let raw = ''; request.on('data', chunk => { raw += chunk; }); request.on('end', () => { try { resolve(raw ? JSON.parse(raw) : {}); } catch { resolve({}); } }); }); }
function modelFrom(body) { return aliases.includes(body?.model) ? body.model : ''; }
function completion(model) { return {id: `demo-${Date.now()}`, object: 'chat.completion', created: Math.floor(Date.now() / 1000), model, choices: [{index: 0, message: {role: 'assistant', content: `Respuesta local controlada de ${model}.`}, finish_reason: 'stop'}], usage: {prompt_tokens: 4, completion_tokens: 7, total_tokens: 11}}; }
async function handle(request, response) {
  const url = new URL(request.url ?? '/', `http://${request.headers.host}`);
  if (request.method === 'GET' && url.pathname === '/v1/models') return send(response, 200, {object: 'list', data: aliases.map(id => ({id, object: 'model'}))});
  if (request.method === 'GET' && url.pathname === '/control/state') return send(response, 200, {programs: state.programs, calls: state.calls});
  if (request.method === 'POST' && url.pathname === '/control/reset') { reset(); return send(response, 200, {ok: true}); }
  if (request.method === 'PUT' && url.pathname === '/control/scenario') {
    const body = await read(request); const programs = body.programs ?? {};
    for (const alias of aliases) { if (programs[alias]) { state.programs[alias] = programs[alias]; state.remainingFailures[alias] = Number(programs[alias].failures ?? 0); } }
    return send(response, 200, {ok: true, programs: state.programs});
  }
  if (request.method === 'POST' && url.pathname === '/v1/chat/completions') {
    const body = await read(request); const model = modelFrom(body);
    if (!model) return send(response, 400, {error: {message: 'Modelo demo desconocido'}});
    state.calls[model] += 1;
    const program = state.programs[model] ?? success();
    if (program.mode === 'failThenSuccess' && (state.remainingFailures[model] ?? 0) > 0) { state.remainingFailures[model] -= 1; return send(response, Number(program.status ?? 500), {error: {message: 'Fallo controlado'}}); }
    if (program.mode === 'http') return send(response, Number(program.status ?? 500), {error: {message: `HTTP ${program.status ?? 500} controlado`}});
    if (program.mode === 'delay') await new Promise(resolve => setTimeout(resolve, Number(program.delayMs ?? 3000)));
    return send(response, 200, completion(model));
  }
  return send(response, 404, {error: {message: 'Ruta no encontrada'}});
}

const server = http.createServer((request, response) => { void handle(request, response).catch(() => send(response, 500, {error: {message: 'Error local'}})); });
server.listen(port, '127.0.0.1', () => console.log(`Fake provider listening on http://127.0.0.1:${port}`));
