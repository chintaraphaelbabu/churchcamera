// Smoke test for relay readiness, registration, and reported RTT-derived latency.
const fs = require('node:fs');
const os = require('node:os');
const http = require('http');
const path = require('path');
const { spawn } = require('child_process');
const WebSocket = require('ws');

const HOST = 'localhost';
const PORT = 3001;
const READY_TIMEOUT_MS = 10000;
const READY_POLL_MS = 100;

const tempDir = fs.mkdtempSync(path.join(os.tmpdir(), 'churchcam-smoke-'));
const relay = spawn('node', [path.join(__dirname, '..', 'relay.js')], {
  stdio: ['ignore', 'pipe', 'pipe'],
  env: {
    ...process.env,
    ADMIN_PORT: String(PORT),
    POLL_ON_START: 'false',
    RELAY_AUTH_TOKEN: 'smoke-relay-token',
    RELAY_DEVICES_FILE: path.join(tempDir, 'devices.json'),
  },
});

let stdout = '';
relay.stdout.on('data', (d) => { stdout += d.toString(); });
relay.stderr.on('data', (d) => { process.stderr.write(d); });

let finished = false;
let childExit = null;

// Kill the relay and only exit once the child is actually gone, so a failing
// test can never leave an orphan holding port 3001.
function finish(code) {
  if (finished) return;
  finished = true;

  if (relay.exitCode !== null || relay.signalCode !== null) {
    process.exit(code);
  }

  const timer = setTimeout(() => process.exit(code), 2000);
  relay.once('exit', () => {
    clearTimeout(timer);
    process.exit(code);
  });
  try {
    relay.kill();
  } catch (_) {
    clearTimeout(timer);
    process.exit(code);
  }
}

relay.on('exit', (code, signal) => {
  childExit = { code, signal };
  if (!finished) {
    console.log(`FAIL: relay exited before the smoke test finished (code=${code}, signal=${signal})`);
    if (stdout.trim()) console.log('--- relay stdout ---\n' + stdout.trim());
    finish(1);
  }
});

relay.on('error', (err) => {
  console.log('FAIL: could not start relay:', err.message);
  finish(1);
});

process.on('SIGINT', () => finish(130));
process.on('SIGTERM', () => finish(143));
process.on('exit', () => {
  try {
    if (relay.exitCode === null && relay.signalCode === null) relay.kill();
  } catch (_) { /* already gone */ }
  fs.rmSync(tempDir, { recursive: true, force: true });
});

function delay(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function openTallySocket(deviceId) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(`ws://${HOST}:${PORT}/tally`);
    const timer = setTimeout(() => reject(new Error('tally websocket did not authenticate')), 3000);
    ws.once('open', () => ws.send(JSON.stringify({ type: 'auth', deviceId, token: 'smoke-relay-token' })));
    ws.once('message', (data) => {
      clearTimeout(timer);
      const message = JSON.parse(data.toString());
      if (message.type !== 'auth' || message.ok !== true) reject(new Error('tally websocket auth was not acknowledged'));
      else resolve(ws);
    });
    ws.once('error', reject);
  });
}

function expectClose(ws, expectedCode) {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('timed out waiting for close ' + expectedCode)), 3000);
    ws.once('close', (code) => {
      clearTimeout(timer);
      if (code !== expectedCode) reject(new Error(`expected close ${expectedCode}, got ${code}`));
      else resolve();
    });
  });
}
function expectRejectedTallySocket(deviceId, token = 'wrong-token') {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(`ws://${HOST}:${PORT}/tally`);
    const timer = setTimeout(() => { ws.terminate(); reject(new Error('unauthorized tally websocket was not closed')); }, 3000);
    ws.once('open', () => ws.send(JSON.stringify({ type: 'auth', deviceId, token })));
    ws.once('close', (code) => {
      clearTimeout(timer);
      if (code !== 1008) reject(new Error(`expected policy close for bad auth, got ${code}`));
      else resolve();
    });
    ws.once('error', () => {
      clearTimeout(timer);
      resolve();
    });
  });
}

function expectTallySocketClose(path, payload, expectedCodes) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(`ws://${HOST}:${PORT}${path}`);
    const timer = setTimeout(() => {
      ws.terminate();
      reject(new Error(`tally websocket was not closed for ${path}`));
    }, 3000);
    ws.once('open', () => ws.send(payload));
    ws.once('close', (code) => {
      clearTimeout(timer);
      if (!expectedCodes.includes(code)) reject(new Error(`unexpected close code ${code} for ${path}`));
      else resolve();
    });
    ws.once('error', () => {
      // The ws client can emit an error before the close event for a 1009 frame.
    });
  });
}

function requestRaw(method, urlPath, body, authenticated = true) {
  return new Promise((resolve, reject) => {
    const headers = body === null
      ? {}
      : { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(body) };
    if (authenticated) headers.Authorization = 'Bearer smoke-relay-token';

    const req = http.request({ hostname: HOST, port: PORT, path: urlPath, method, headers }, (res) => {
      let text = '';
      res.setEncoding('utf8');
      res.on('data', (chunk) => { text += chunk; });
      res.on('end', () => resolve({ statusCode: res.statusCode, body: text }));
    });
    req.on('error', reject);
    if (body !== null) req.write(body);
    req.end();
  });
}

function request(method, urlPath, payload, authenticated = true) {
  const body = payload === undefined ? null : JSON.stringify(payload);
  return requestRaw(method, urlPath, body, authenticated);
}

function openEventStream(authenticated = true) {
  return new Promise((resolve, reject) => {
    const headers = authenticated ? { Authorization: 'Bearer smoke-relay-token' } : {};
    const req = http.request({ hostname: HOST, port: PORT, path: '/events', method: 'GET', headers }, (res) => {
      const timer = setTimeout(() => {
        res.destroy();
        reject(new Error('SSE endpoint did not send a response'));
      }, 3000);
      res.once('data', () => {
        clearTimeout(timer);
        resolve({ req, res });
      });
      res.once('error', (error) => {
        clearTimeout(timer);
        reject(error);
      });
    });
    req.once('error', reject);
    req.end();
  });
}

async function waitForReady() {
  const startedAt = Date.now();
  let checkedAuth = false;
  const deadline = startedAt + READY_TIMEOUT_MS;
  let lastError = 'no response yet';

  while (Date.now() < deadline) {
    if (childExit) {
      throw new Error(`relay exited before listening (code=${childExit.code}, signal=${childExit.signal})`);
    }
    try {
      const unauthenticated = await request('GET', '/api/devices', undefined, false);
      if (unauthenticated.statusCode === 401) checkedAuth = true;
      const res = await request('GET', '/api/devices');
      if (res.statusCode === 200 && checkedAuth) {
        console.log(`PASS: relay ready after ${Date.now() - startedAt}ms (/api/devices returned 200)`);
        return;
      }
      lastError = `HTTP ${res.statusCode}`;
    } catch (err) {
      lastError = err.message;
    }
    await delay(READY_POLL_MS);
  }

  throw new Error(`relay not ready within ${READY_TIMEOUT_MS}ms (last error: ${lastError})`);
}

async function main() {
  await waitForReady();

  const malformed = await requestRaw('POST', '/api/register', '{not-json');
  if (malformed.statusCode !== 400) throw new Error(`malformed JSON returned ${malformed.statusCode}`);
  console.log('PASS: malformed JSON is rejected with 400');
  for (const [method, path] of [
    ['GET', '/events'],
    ['GET', '/api/diagnostics'],
    ['POST', '/api/audio/broadcast'],
    ['DELETE', '/api/devices/unknown'],
  ]) {
    const unauthorized = await request(method, path, method === 'POST' ? { data: 'c21wZQ==' } : undefined, false);
    if (unauthorized.statusCode !== 401) throw new Error(`${method} ${path} returned ${unauthorized.statusCode} without auth`);
    console.log(`PASS: ${method} ${path} rejects missing auth`);
  }
  const authorizedStream = await openEventStream();
  if (authorizedStream.res.statusCode !== 200 || !String(authorizedStream.res.headers['content-type']).startsWith('text/event-stream')) {
    throw new Error(`authorized /events response was ${authorizedStream.res.statusCode}`);
  }
  authorizedStream.req.on('error', () => {});
  authorizedStream.req.destroy();
  console.log('PASS: authorized /events opens an SSE stream');
  const invalidAudio = await request('POST', '/api/audio/broadcast', { data: 'not-base64!' });
  if (invalidAudio.statusCode !== 400) throw new Error(`invalid audio returned ${invalidAudio.statusCode}`);
  console.log('PASS: invalid audio data is rejected with 400');
  await expectRejectedTallySocket('missing-device');
  console.log('PASS: unknown device or token cannot authenticate a tally socket');
  await expectTallySocketClose('/tally', '{not-json', [1003]);
  console.log('PASS: malformed tally WebSocket JSON is rejected');
  await expectTallySocketClose('/wrong-path', JSON.stringify({ type: 'auth' }), [1008]);
  console.log('PASS: non-tally WebSocket paths are rejected');
  await expectTallySocketClose('/tally', 'x'.repeat(16 * 1024 + 1), [1009]);
  console.log('PASS: oversized tally WebSocket frames are rejected');

  const invalidRegistration = await request('POST', '/api/register', {
    id: 'invalid-url',
    name: 'Invalid',
    url: 'file:///etc/passwd',
  });
  if (invalidRegistration.statusCode !== 400) throw new Error(`invalid registration returned ${invalidRegistration.statusCode}`);
  console.log('PASS: invalid registration URL is rejected with 400');

  // Register mock device with rtt so latencyMs is tracked
  const reg = await request('POST', '/api/register', {
    id: 'test-device-05',
    name: 'Smoke',
    url: 'http://test.local/stream?token=phone-secret',
    rtt: 80,
  });
  if (reg.statusCode < 200 || reg.statusCode >= 300) {
    console.log(`FAIL: /api/register returned ${reg.statusCode}: ${reg.body}`);
    finish(1);
    return;
  }
  console.log(`PASS: /api/register returned ${reg.statusCode}`);

  let registeredId = null;
  try {
    registeredId = JSON.parse(reg.body).id || null;
  } catch (_) { /* body check happens below */ }

  // Verify latency via /api/devices (includes latencyMs)
  const res = await request('GET', '/api/devices');
  if (res.statusCode !== 200) {
    console.log('FAIL: expected 200, got', res.statusCode);
    finish(1);
    return;
  }

  let devices;
  try {
    devices = JSON.parse(res.body);
  } catch (e) {
    console.log('FAIL: parse error', e.message);
    finish(1);
    return;
  }

  const device = Array.isArray(devices)
    ? devices.find((d) => d && (registeredId ? d.id === registeredId : d.url === 'http://test.local/stream'))
    : null;
  if (!device) {
    console.log('FAIL: registered device not found in /api/devices', registeredId || reg.body);
    finish(1);
    return;
  }

  console.log('PASS: /api/devices returned 200, device exists, latencyMs=', device.latencyMs);
  if (device.url !== 'http://test.local/stream') {
    throw new Error(`device callback URL was not sanitized: ${device.url}`);
  }
  console.log('PASS: device callback URL does not expose query credentials');

  // This checks the relay's RTT-derived metric, not end-to-end video latency.
  const latencyMs = device.latencyMs;
  if (latencyMs !== 40) {
    console.log('FAIL: expected derived latencyMs=40 for supplied rtt=80, got', latencyMs);
    finish(1);
    return;
  }
  console.log('PASS: /api/devices reports latencyMs=40 for supplied rtt=80');

  const secondReg = await request('POST', '/api/register', {
    id: 'test-device-06',
    name: 'Smoke Two',
    sourceName: 'Cam Two',
    url: 'http://test-two.local/stream',
    batteryLevel: 72,
  });
  if (secondReg.statusCode !== 200) throw new Error(`second registration returned ${secondReg.statusCode}`);
  const listed = JSON.parse((await request('GET', '/api/devices')).body);
  if (!Array.isArray(listed) || listed.length < 2) throw new Error('multiple registered devices were not retained');
  console.log('PASS: multiple devices remain independently registered');

  const firstSocket = await openTallySocket(registeredId);
  const [replacementSocket] = await Promise.all([
    openTallySocket(registeredId),
    expectClose(firstSocket, 4001),
  ]);
  const secondDeviceId = JSON.parse(secondReg.body).id;
  const secondDeviceSocket = await openTallySocket(secondDeviceId);
  const audioOne = new Promise((resolve) => replacementSocket.once('message', (data) => resolve(JSON.parse(data.toString()))));
  const audioTwo = new Promise((resolve) => secondDeviceSocket.once('message', (data) => resolve(JSON.parse(data.toString()))));
  const audio = await request('POST', '/api/audio/broadcast', { data: 'c21wZQ==' });
  if (audio.statusCode !== 200 || JSON.parse(audio.body).sent !== 2) throw new Error(`audio broadcast did not reach both devices: ${audio.body}`);
  for (const message of await Promise.all([audioOne, audioTwo])) {
    if (message.type !== 'audio' || message.data !== 'c21wZQ==') throw new Error('audio broadcast payload was not delivered intact');
  }
  console.log('PASS: authenticated audio broadcast reaches all connected devices');
  console.log('PASS: authenticated tally replacement closes the old socket and receives audio');

  const rejected = expectClose(secondDeviceSocket, 1008);
  secondDeviceSocket.send(JSON.stringify({ type: 'auth', deviceId: registeredId, token: 'smoke-relay-token' }));
  await rejected;
  console.log('PASS: an authenticated socket cannot switch devices');

  const [deleted] = await Promise.all([
    request('DELETE', '/api/devices/' + registeredId),
    expectClose(replacementSocket, 4002),
  ]);
  if (deleted.statusCode !== 200) throw new Error('device deletion failed');
  console.log('PASS: deleting a device closes its tally socket');

  finish(0);
}

main().catch((err) => {
  console.log('FAIL:', err.message);
  finish(1);
});
