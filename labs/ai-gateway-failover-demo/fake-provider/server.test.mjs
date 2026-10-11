import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { request as httpRequest } from 'node:http';

const port = 19090;
const child = spawn(process.execPath, ['fake-provider/server.mjs'], {cwd: new URL('..', import.meta.url), env: {...process.env, FAKE_PROVIDER_PORT: String(port)}});
const base = `http://127.0.0.1:${port}`;
const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
async function request(path, options = {}) {
  return new Promise((resolve, reject) => {
    const request = httpRequest(base + path, {method: options.method ?? 'GET', headers: options.headers}, response => {
      let raw = ''; response.on('data', chunk => { raw += chunk; });
      response.on('end', () => resolve({status: response.statusCode, body: JSON.parse(raw)}));
    });
    request.on('error', reject); if (options.body) { request.write(options.body); } request.end();
  });
}
async function waitForServer() {
  let failure;
  for (let attempt = 0; attempt < 20; attempt += 1) {
    try { return await request('/v1/models'); } catch (error) { failure = error; await wait(50); }
  }
  throw failure;
}
try {
  assert.equal((await waitForServer()).status, 200);
  let response = await request('/v1/chat/completions', {method: 'POST', headers: {'content-type': 'application/json'}, body: JSON.stringify({model: 'demo-a'})});
  assert.equal(response.status, 200);
  await request('/control/scenario', {method: 'PUT', headers: {'content-type': 'application/json'}, body: JSON.stringify({programs: {'demo-a': {mode: 'http', status: 429}}})});
  response = await request('/v1/chat/completions', {method: 'POST', headers: {'content-type': 'application/json'}, body: JSON.stringify({model: 'demo-a'})});
  assert.equal(response.status, 429);
  await request('/control/scenario', {method: 'PUT', headers: {'content-type': 'application/json'}, body: JSON.stringify({programs: {'demo-a': {mode: 'failThenSuccess', status: 500, failures: 1}}})});
  assert.equal((await request('/v1/chat/completions', {method: 'POST', headers: {'content-type': 'application/json'}, body: JSON.stringify({model: 'demo-a'})})).status, 500);
  assert.equal((await request('/v1/chat/completions', {method: 'POST', headers: {'content-type': 'application/json'}, body: JSON.stringify({model: 'demo-a'})})).status, 200);
  await request('/control/scenario', {method: 'PUT', headers: {'content-type': 'application/json'}, body: JSON.stringify({programs: {'demo-a': {mode: 'delay', delayMs: 30}}})});
  const started = Date.now();
  assert.equal((await request('/v1/chat/completions', {method: 'POST', headers: {'content-type': 'application/json'}, body: JSON.stringify({model: 'demo-a'})})).status, 200);
  assert.ok(Date.now() - started >= 20);
  await request('/control/reset', {method: 'POST'});
  const state = await request('/control/state');
  assert.equal(state.body.calls['demo-a'], 0);
  console.log('fake-provider tests passed');
} finally { child.kill(); }
