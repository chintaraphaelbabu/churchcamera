// Unit tests for relay helpers. These do not touch OBS, read devices.json,
// or use an external network or the real clock.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const WebSocket = require('ws');
const { createDeviceStore } = require('../lib/device-store');

const {
  normalizeObsUrl,
  summarizeSceneMatch,
  getTallyState,
  hostFromUrl,
  sanitizeDeviceUrl,
  proxyDeviceIdFromUrl,
  isDefaultSourceName,
  hasAutoMatchCandidate,
  getDeviceSourceName,
  getDeviceAgeMs,
  isDeviceFresh,
  getStaleDeviceIds,
  buildDeviceRecord,
  buildRegistrationHeartbeatPayload,
  validateDevicePayload,
} = require('../lib/pure');
const { publishRelayService } = require('../lib/discovery');
const { createSceneItemCache, decideTally, sendTally } = require('../lib/tally');

const SOURCE_NAME = 'Browser Full';

test('admin UI stores a token and sends bearer-authenticated requests', () => {
  const html = fs.readFileSync(require('node:path').join(__dirname, '..', 'admin', 'index.html'), 'utf8');
  assert.match(html, /localStorage\.setItem\('relay-auth-token'/);
  assert.match(html, /Authorization: `Bearer \$\{relayToken\(\)\}`/);
  assert.match(html, /authFetch\('\/api\/diagnostics'/);
  assert.match(html, /authFetch\('\/api\/audio\/broadcast'/);
  assert.match(html, /escapeHtml\(d\.sourceName/);
});

test('admin polling stops while hidden and refreshes immediately on return', () => {
  const html = fs.readFileSync(require.resolve('../admin/index.html'), 'utf8');
  const document = new EventTarget();
  const elements = {};
  document.getElementById = id => elements[id] ??= { addEventListener() {} };
  const timers = new Set();
  let requests = 0;
  require('node:vm').runInNewContext(html.split('<script>')[1].split('</script>')[0], {
    document,
    localStorage: { getItem() {}, setItem() {} },
    fetch() { requests++; return new Promise(() => {}); },
    setInterval(fn, ms) { assert.equal(ms, 10000); timers.add(fn); return fn; },
    clearInterval(fn) { timers.delete(fn); },
  });
  assert.equal(requests, 1);
  document.hidden = true;
  document.dispatchEvent(new Event('visibilitychange'));
  for (let i = 0; i < 6; i++) timers.forEach(fn => fn());
  assert.equal(requests, 1);
  elements.saveRelayToken.onclick();
  assert.equal(requests, 2);
  document.hidden = false;
  document.dispatchEvent(new Event('visibilitychange'));
  assert.equal(requests, 3);
  timers.forEach(fn => fn());
  assert.equal(requests, 4);
});

for (const worklet of [true, false]) {
  test(`Director PTT keeps only live audio across stalls and releases (worklet=${worklet})`, async () => {
    const html = fs.readFileSync(require.resolve('../admin/index.html'), 'utf8');
    const posts = [];
    const timers = new Set();
    let emit, now = 0;
    const page = {
      document: { hidden: true, addEventListener() {}, getElementById: () => ({
        addEventListener() {}, classList: { add() {}, remove() {} },
      }) },
      localStorage: { getItem: () => 'token' },
      navigator: { mediaDevices: { getUserMedia: async () => ({ getTracks: () => [] }) } },
      AudioContext: class {
        audioWorklet = worklet && { async addModule() {} };
        async resume() {}
        async close() {}
        createMediaStreamSource() { return { connect() {} }; }
        createScriptProcessor() {
          emit = samples => this.onaudioprocess({ inputBuffer: { getChannelData: () => samples } });
          return this;
        }
        connect() {}
      },
      AudioWorkletNode: class {
        constructor() {
          this.port = {};
          emit = samples => this.port.onmessage({ data: samples });
        }
      },
      Blob, URL, AbortController, btoa, performance: { now: () => now },
      setTimeout(fn) { timers.add(fn); return fn; },
      clearTimeout(fn) { timers.delete(fn); },
      fetch(url, options) {
        if (url === '/api/diagnostics') return new Promise(() => {});
        const { signal, body, headers } = options;
        return new Promise((resolve, reject) => {
          signal.addEventListener('abort', () => reject(signal.reason));
          const sample = Buffer.from(JSON.parse(body).data, 'base64').readInt16LE();
          posts.push({ sample, signal, resolve, reject, headers });
        });
      },
    };
    require('node:vm').runInNewContext(html.split('<script>')[1].split('</script>')[0], page);
    const frame = id => Float32Array.of(id / 1024);
    const flush = () => new Promise(resolve => setImmediate(resolve));
    await page.startPtt();
    for (let i = 1; i <= 216; i++) emit(frame(i));
    assert.equal(posts.length, 1);
    assert.equal(posts[0].headers.Authorization, 'Bearer token');
    assert.equal(timers.size, 1);
    timers.forEach(fn => fn());
    await flush();
    assert.ok(posts[0].signal.aborted);
    assert.deepEqual(posts.map(p => p.sample), [48, 216 * 48]);
    emit(frame(217));
    posts[1].reject(new Error('offline'));
    await flush();
    assert.equal(posts[2].sample, 217 * 48);
    emit(frame(218));
    now += 200;
    posts[2].resolve();
    await flush();
    assert.equal(posts.length, 3);

    const oldEmit = emit;
    emit(frame(219));
    emit(frame(220));
    page.stopPtt();
    assert.ok(posts[3].signal.aborted);
    await page.startPtt();
    oldEmit(frame(221));
    emit(frame(222));
    await flush();
    assert.deepEqual(posts.slice(3).map(p => p.sample), [219 * 48, 222 * 48]);
    page.stopPtt();
    await flush();
    assert.equal(timers.size, 0);

    let stopped = false;
    page.navigator.mediaDevices.getUserMedia = async () => ({
      getTracks: () => [{ stop() { stopped = true; } }],
    });
    const opening = page.startPtt();
    page.stopPtt();
    await opening;
    assert.ok(stopped);
  });
}

test('device store round trips atomically through temp file and rename', () => {
  const files = new Map();
  const calls = [];
  const fakeFs = {
    writeFileSync(file, value) { calls.push(['write', file]); files.set(file, value); },
    renameSync(from, to) { calls.push(['rename', from, to]); files.set(to, files.get(from)); files.delete(from); },
    readFileSync(file) { if (!files.has(file)) throw new Error('missing'); return files.get(file); },
    unlinkSync(file) { files.delete(file); },
  };
  const store = createDeviceStore('/devices.json', fakeFs);
  assert.equal(store.save({ phone: { id: 'phone' } }), true);
  assert.deepEqual(store.load(), { phone: { id: 'phone' } });
  assert.equal(calls[0][0], 'write');
  assert.equal(calls[1][0], 'rename');
  assert.equal(calls[1][2], '/devices.json');
});

test('device store cleans up a failed atomic write', () => {
  const files = new Map([['/devices.json', '{"old":true}']]);
  const fakeFs = {
    writeFileSync(file) { files.set(file, '{}'); },
    renameSync() { throw new Error('disk full'); },
    unlinkSync(file) { files.delete(file); },
    readFileSync(file) { return files.get(file); },
  };
  const store = createDeviceStore('/devices.json', fakeFs);
  assert.throws(() => store.save({ next: true }), /disk full/);
  assert.deepEqual(store.load(), { old: true });
  assert.deepEqual([...files.keys()], ['/devices.json']);
});

test('decideTally prioritizes PROGRAM, then PREVIEW, otherwise IDLE', () => {
  assert.equal(decideTally([{ sourceName: 'Cam 1' }], [{ sourceName: 'Cam 1' }], 'Cam 1'), 'PROGRAM');
  assert.equal(decideTally([], [{ sourceName: 'Cam 1' }], 'Cam 1'), 'PREVIEW');
  assert.equal(decideTally([], [], 'Cam 1'), 'IDLE');
});

test('sendTally delivers the public tally message over an in-process WebSocket', async () => {
  const server = new WebSocket.Server({ port: 0 });
  await new Promise((resolve) => server.once('listening', resolve));
  const client = new WebSocket(`ws://127.0.0.1:${server.address().port}`);
  await new Promise((resolve) => client.once('open', resolve));

  const message = new Promise((resolve) => client.once('message', (data) => resolve(JSON.parse(data))));
  sendTally(server.clients.values().next().value, { sourceName: 'Cam 1' }, 'PREVIEW');

  assert.deepEqual(await message, { type: 'tally', tallyState: 'PREVIEW', sourceName: 'Cam 1' });
  client.close();
  await new Promise((resolve) => server.close(resolve));
});

test('buildRegistrationHeartbeatPayload selects the shared device fields', () => {
  const body = {
    id: 'phone-1', name: 'Pixel 8', sourceName: 'OBS Cam',
    url: 'http://phone.local/stream', batteryLevel: 73, rtt: 24,
    ignored: 'extra',
  };
  assert.deepEqual(buildRegistrationHeartbeatPayload(body), {
    id: 'phone-1', name: 'Pixel 8', sourceName: 'OBS Cam',
    url: 'http://phone.local/stream', batteryLevel: 73, rtt: 24,
  });
});

test('buildRegistrationHeartbeatPayload preserves missing fields as undefined', () => {
  assert.deepEqual(buildRegistrationHeartbeatPayload(null), {
    id: undefined, name: undefined, sourceName: undefined,
    url: undefined, batteryLevel: undefined, rtt: undefined,
  });
});

test('validateDevicePayload accepts a bounded phone registration payload', () => {
  assert.deepEqual(validateDevicePayload({
    id: 'phone-1', name: 'Pixel 8', sourceName: 'Cam 1',
    url: 'http://192.168.1.20:8787', batteryLevel: 0, rtt: 0,
  }), { ok: true });
});

test('validateDevicePayload rejects malformed identity, URL, battery, and RTT input', () => {
  for (const payload of [
    { id: '../devices', url: 'http://phone.local' },
    { id: 'phone', url: 'file:///etc/passwd' },
    { id: 'phone', url: 'http://' },
    { id: 'phone', url: 'http://phone.local', batteryLevel: null },
    { id: 'phone', url: 'http://phone.local', batteryLevel: 101 },
    { id: 'phone', url: 'http://phone.local', rtt: -1 },
    { id: 'phone', url: 'http://phone.local', rtt: Infinity },
  ]) {
    assert.equal(validateDevicePayload(payload).ok, false, JSON.stringify(payload));
  }
});

test('validateDevicePayload distinguishes missing battery from null', () => {
  assert.equal(validateDevicePayload({ url: 'http://phone.local' }).ok, true);
  assert.equal(validateDevicePayload({ url: 'http://phone.local', batteryLevel: null }).ok, false);
});

test('publishRelayService advertises the relay as a TCP DNS-SD service', () => {
  let publishedOptions;
  const expectedService = { fqdn: 'ChurchCam Relay._churchcam._tcp.local', port: 3000 };
  const bonjour = {
    publish(options) {
      publishedOptions = options;
      return expectedService;
    },
  };

  assert.equal(publishRelayService(bonjour, '3000'), expectedService);
  assert.deepEqual(publishedOptions, {
    name: 'ChurchCam Relay',
    type: 'churchcam',
    protocol: 'tcp',
    port: 3000,
  });
});

test('normalizeObsUrl adds ws:// only when no ws/wss scheme is present', () => {
  assert.equal(normalizeObsUrl('localhost:4455'), 'ws://localhost:4455');
  assert.equal(normalizeObsUrl('192.168.1.10:4455'), 'ws://192.168.1.10:4455');
  assert.equal(normalizeObsUrl('ws://localhost:4455'), 'ws://localhost:4455');
  assert.equal(normalizeObsUrl('wss://obs.example.com:4455'), 'wss://obs.example.com:4455');
  assert.equal(normalizeObsUrl('WS://LOCALHOST:4455'), 'WS://LOCALHOST:4455');
  assert.equal(normalizeObsUrl('ws://localhost:4455/path'), 'ws://localhost:4455/path');
});

test('summarizeSceneMatch requires a matching item', () => {
  const items = [
    { sourceName: 'Cam A', sceneItemEnabled: true },
    { sourceName: 'Cam B', sceneItemEnabled: false },
    { sourceName: 'Cam C' },
  ];
  assert.equal(summarizeSceneMatch(items, 'Cam A'), true);
  assert.equal(summarizeSceneMatch(items, 'Cam C'), true);
  assert.equal(summarizeSceneMatch(items, 'Missing'), false);
  assert.equal(summarizeSceneMatch([], 'Cam A'), false);
  assert.equal(summarizeSceneMatch(items, 'cam a'), false);
});

test('getTallyState shares Program/Preview precedence for relay paths', () => {
  assert.deepEqual(getTallyState(
    [{ sourceName: 'Cam 1' }],
    [{ sourceName: 'Cam 1' }],
    'Cam 1'
  ), { state: 'PROGRAM', inProgram: true, inPreview: true });
  assert.deepEqual(getTallyState([], [{ sourceName: 'Cam 1' }], 'Cam 1'), {
    state: 'PREVIEW', inProgram: false, inPreview: true,
  });
  assert.deepEqual(getTallyState([], [], 'Cam 1'), {
    state: 'IDLE', inProgram: false, inPreview: false,
  });
});

test('summarizeSceneMatch rejects matching items that are explicitly disabled', () => {
  assert.equal(summarizeSceneMatch([{ sourceName: 'Cam A', sceneItemEnabled: false }], 'Cam A'), false);
});

test('summarizeSceneMatch accepts any enabled matching item', () => {
  const items = [
    { sourceName: 'Cam A', sceneItemEnabled: false },
    { sourceName: 'Cam A', sceneItemEnabled: true },
  ];
  assert.equal(summarizeSceneMatch(items, 'Cam A'), true);
});

const { readBrowserSources } = require('../lib/browser-sources');

test('browser settings use bounded ordered batches and preserve the first successful match', async () => {
  const inputs = Array.from({ length: 17 }, (_, i) => ({ inputName: String(i) }));
  const calls = [];
  const settings = { inputSettings: { url: 'http://relay.local/api/stream/phone' } };
  const obs = {
    async call(type) {
      calls.push(type);
      return type === 'GetInputList' ? { inputs } : settings;
    },
    async callBatch(requests, options) {
      calls.push([requests.length, options]);
      return requests.map(({ requestData }) => ({
        requestStatus: { result: requestData.inputName !== '0' },
        responseData: settings,
      }));
    },
  };
  const hosts = new Map(), proxies = new Map();
  await readBrowserSources(obs, hosts, proxies);
  const batch = [8, { executionType: 0, haltOnFailure: false }];
  assert.deepEqual(calls, ['GetInputList', batch, batch, 'GetInputSettings']);
  assert.equal(hosts.get('relay.local'), '1');
  assert.equal(proxies.get('phone'), '1');
});

test('missing, rejected and incomplete batches fall back to individual settings reads', async () => {
  for (const callBatch of [undefined, async () => { throw Error('unsupported'); }, async () => []]) {
    const hosts = new Map();
    const obs = {
      callBatch,
      async call(type, { inputName }) {
        if (type === 'GetInputList') return { inputs: [{ inputName: 'gone' }, { inputName: 'ok' }] };
        if (inputName === 'gone') throw Error('removed');
        return { inputSettings: { url: 'http://phone.local' } };
      },
    };
    await readBrowserSources(obs, hosts, new Map());
    assert.equal(hosts.get('phone.local'), 'ok');
  }
});

test('hostFromUrl returns a lowercased hostname', () => {
  assert.equal(hostFromUrl('http://Phone.Local:8080/stream'), 'phone.local');
  assert.equal(hostFromUrl('https://192.168.1.20/stream'), '192.168.1.20');
  assert.equal(hostFromUrl('ws://Example.COM:4455'), 'example.com');
});

test('hostFromUrl returns an empty string for missing or invalid URLs', () => {
  assert.equal(hostFromUrl(''), '');
  assert.equal(hostFromUrl(null), '');
  assert.equal(hostFromUrl(undefined), '');
  assert.equal(hostFromUrl('not a url'), '');
  assert.equal(hostFromUrl('://missing-scheme'), '');
  assert.equal(hostFromUrl('http://'), '');
});

test('sanitizeDeviceUrl removes credentials, query, and fragment data', () => {
  assert.equal(
    sanitizeDeviceUrl('http://user:pass@Phone.Local:8787/stream?token=secret#private'),
    'http://phone.local:8787/stream'
  );
  assert.equal(sanitizeDeviceUrl('http://phone.local:8787'), 'http://phone.local:8787/');
  assert.equal(sanitizeDeviceUrl('not a url'), '');
});

test('proxyDeviceIdFromUrl extracts device id from proxy stream URLs', () => {
  assert.equal(proxyDeviceIdFromUrl('http://localhost:3000/api/stream/dev-123'), 'dev-123');
  assert.equal(proxyDeviceIdFromUrl('http://127.0.0.1:3000/api/stream/dev%20456?token=abc'), 'dev 456');
  assert.equal(proxyDeviceIdFromUrl('https://relay.local:3443/api/stream/phone_one#hash'), 'phone_one');
  assert.equal(proxyDeviceIdFromUrl('http://192.168.1.50:8787/stream.mjpg'), '');
  assert.equal(proxyDeviceIdFromUrl('invalid-url'), '');
  assert.equal(proxyDeviceIdFromUrl(''), '');
  assert.equal(proxyDeviceIdFromUrl(null), '');
});

test('auto-match skips empty and manual-only device lists, including missing records', () => {
  const manual = { name: 'Pixel', sourceName: 'Wide' };
  assert.equal(hasAutoMatchCandidate({}, SOURCE_NAME), false);
  assert.equal(hasAutoMatchCandidate({ a: manual, b: null }, SOURCE_NAME), false);
  for (const candidate of [
    { name: 'Phone', sourceName: 'Phone' },
    { sourceName: 'Custom fallback' },
    { sourceName: 'Close', sourceNameAuto: true, lastSeen: 1 },
  ]) {
    assert.equal(hasAutoMatchCandidate({ a: manual, b: candidate }, 'Custom fallback'), true);
  }
});

test('isDefaultSourceName treats blank, device-name, and fallback names as default', () => {
  assert.equal(isDefaultSourceName({ name: 'Pixel 8', sourceName: 'Pixel 8' }), true);
  assert.equal(isDefaultSourceName({ name: 'Pixel 8', sourceName: SOURCE_NAME }), true);
  assert.equal(isDefaultSourceName({ name: 'Pixel 8', sourceName: '   ' }), true);
  assert.equal(isDefaultSourceName({ name: 'Pixel 8' }), true);
  assert.equal(isDefaultSourceName({ name: 'Pixel 8', sourceName: `  ${SOURCE_NAME}  ` }), true);
});

test('isDefaultSourceName trims the device name before comparing', () => {
  assert.equal(isDefaultSourceName({ name: '  Pixel 8  ', sourceName: 'Pixel 8' }), true);
});

test('isDefaultSourceName treats an explicit OBS name as non-default', () => {
  assert.equal(isDefaultSourceName({ name: 'Pixel 8', sourceName: 'OBS Cam 1' }), false);
  assert.equal(isDefaultSourceName({ name: 'Pixel 8', sourceName: '  OBS Cam 1  ' }), false);
});

test('isDefaultSourceName accepts an explicit source name argument', () => {
  const device = { name: 'Pixel 8', sourceName: 'OBS Cam 1' };
  assert.equal(isDefaultSourceName(device, 'Pixel 8'), true);
  assert.equal(isDefaultSourceName(device, SOURCE_NAME), true);
  assert.equal(isDefaultSourceName(device, ''), true);
  assert.equal(isDefaultSourceName(device, 'OBS Cam 1'), false);
});

test('isDefaultSourceName accepts a custom fallback name', () => {
  assert.equal(isDefaultSourceName({ name: 'X', sourceName: 'House Left' }, undefined, 'House Left'), true);
  assert.equal(isDefaultSourceName({ name: 'X', sourceName: 'House Right' }, undefined, 'House Left'), false);
});

test('isDefaultSourceName handles a missing device', () => {
  assert.equal(isDefaultSourceName(null), true);
  assert.equal(isDefaultSourceName(undefined, SOURCE_NAME), true);
  assert.equal(isDefaultSourceName(undefined, 'OBS Cam'), false);
});

test('getDeviceSourceName prefers the trimmed device source name', () => {
  assert.equal(getDeviceSourceName({ sourceName: 'OBS Cam 1' }, 'Fallback'), 'OBS Cam 1');
  assert.equal(getDeviceSourceName({ sourceName: '  OBS Cam 1  ' }, 'Fallback'), 'OBS Cam 1');
});

test('getDeviceSourceName falls back when the device source name is blank', () => {
  assert.equal(getDeviceSourceName({ sourceName: '' }, 'Fallback'), 'Fallback');
  assert.equal(getDeviceSourceName({ sourceName: '   ' }, 'Fallback'), 'Fallback');
  assert.equal(getDeviceSourceName({}, 'Fallback'), 'Fallback');
  assert.equal(getDeviceSourceName(null, 'Fallback'), 'Fallback');
});

test('getDeviceSourceName defaults to Browser Full', () => {
  assert.equal(getDeviceSourceName({}), SOURCE_NAME);
  assert.equal(getDeviceSourceName(null), SOURCE_NAME);
});

test('getDeviceAgeMs computes age from lastSeen', () => {
  assert.equal(getDeviceAgeMs({ lastSeen: 1000 }, 5000), 4000);
  assert.equal(getDeviceAgeMs({ lastSeen: '1000' }, 5000), 4000);
  assert.equal(getDeviceAgeMs({ lastSeen: 5000 }, 5000), 0);
  assert.equal(getDeviceAgeMs({ lastSeen: 6000 }, 5000), -1000);
});

test('getDeviceAgeMs returns null for missing or invalid lastSeen', () => {
  assert.equal(getDeviceAgeMs({}, 5000), null);
  assert.equal(getDeviceAgeMs({ lastSeen: null }, 5000), null);
  assert.equal(getDeviceAgeMs({ lastSeen: 0 }, 5000), null);
  assert.equal(getDeviceAgeMs({ lastSeen: -1 }, 5000), null);
  assert.equal(getDeviceAgeMs({ lastSeen: 'nope' }, 5000), null);
  assert.equal(getDeviceAgeMs(null, 5000), null);
});

test('isDeviceFresh is strict: age must be less than staleMs', () => {
  const staleMs = 10000;
  assert.equal(isDeviceFresh({ lastSeen: 9001 }, 19000, staleMs), true); // age 9999
  assert.equal(isDeviceFresh({ lastSeen: 9000 }, 19000, staleMs), false); // age 10000 == boundary
  assert.equal(isDeviceFresh({ lastSeen: 8999 }, 19000, staleMs), false); // age 10001
  assert.equal(isDeviceFresh({ lastSeen: 19000 }, 19000, staleMs), true); // age 0
});

test('isDeviceFresh rejects missing, zero, and invalid lastSeen', () => {
  const staleMs = 10000;
  assert.equal(isDeviceFresh({}, 19000, staleMs), false);
  assert.equal(isDeviceFresh({ lastSeen: null }, 19000, staleMs), false);
  assert.equal(isDeviceFresh({ lastSeen: 0 }, 19000, staleMs), false);
  assert.equal(isDeviceFresh({ lastSeen: 'nope' }, 19000, staleMs), false);
  assert.equal(isDeviceFresh(null, 19000, staleMs), false);
});

test('isDeviceFresh treats a future lastSeen as fresh', () => {
  assert.equal(isDeviceFresh({ lastSeen: 20000 }, 19000, 10000), true); // age -1000
});

test('buildDeviceRecord creates a new record from a full payload', () => {
  const record = buildDeviceRecord(
    { id: 'phone-1', name: 'Pixel 8', sourceName: 'OBS Cam 1', url: 'http://phone.local/stream', rtt: 81, batteryLevel: 55 },
    { id: 'dev-1' },
    12345,
    SOURCE_NAME
  );

  assert.deepEqual(record, {
    id: 'dev-1',
    name: 'Pixel 8',
    sourceName: 'OBS Cam 1',
    sourceNameAuto: false,
    url: 'http://phone.local/stream',
    lastSeen: 12345,
    latencyMs: 41,
    batteryLevel: 55,
  });
});

test('buildDeviceRecord uses the resolved previous id when present', () => {
  const record = buildDeviceRecord({ id: 'incoming', name: 'N' }, { id: 'resolved' }, 1, SOURCE_NAME);
  assert.equal(record.id, 'resolved');
});

test('buildDeviceRecord falls back to the payload id when there is no previous id', () => {
  assert.equal(buildDeviceRecord({ id: 'incoming', name: 'N' }, {}, 1, SOURCE_NAME).id, 'incoming');
  assert.equal(buildDeviceRecord({}, {}, 1, SOURCE_NAME).id, '');
});

test('buildDeviceRecord preserves previous values when incoming values are missing', () => {
  const previous = {
    id: 'dev-1',
    name: 'Pixel 8',
    sourceName: 'OBS Cam 1',
    sourceNameAuto: false,
    url: 'http://phone.local/stream',
    lastSeen: 111,
    latencyMs: 10,
    batteryLevel: 50,
  };

  assert.deepEqual(buildDeviceRecord({}, previous, 999, SOURCE_NAME), {
    id: 'dev-1',
    name: 'Pixel 8',
    sourceName: 'OBS Cam 1',
    sourceNameAuto: false,
    url: 'http://phone.local/stream',
    lastSeen: 999,
    latencyMs: null,
    batteryLevel: 50,
  });
});

test('buildDeviceRecord handles a null payload like an empty payload', () => {
  const previous = { id: 'dev-1', name: 'Pixel 8', url: 'http://phone.local/stream', batteryLevel: 50 };
  const record = buildDeviceRecord(null, previous, 999, SOURCE_NAME);
  assert.equal(record.name, 'Pixel 8');
  assert.equal(record.url, 'http://phone.local/stream');
  assert.equal(record.batteryLevel, 50);
  assert.equal(record.latencyMs, null);
});

test('buildDeviceRecord always stamps lastSeen with the supplied now', () => {
  const record = buildDeviceRecord({ id: 'x', lastSeen: 1 }, { id: 'x' }, 4242, SOURCE_NAME);
  assert.equal(record.lastSeen, 4242);
});

test('buildDeviceRecord computes half the round-trip latency', () => {
  const cases = [
    [80, 40],
    [81, 41],
    ['80', 40],
    [0, null],
    [-20, null],
    [Number.NaN, null],
    [Infinity, null],
    [undefined, null],
  ];

  for (const [rtt, expected] of cases) {
    const record = buildDeviceRecord({ id: 'x', rtt }, { id: 'x' }, 1, SOURCE_NAME);
    assert.equal(record.latencyMs, expected, `rtt=${String(rtt)}`);
  }
});

test('buildDeviceRecord records battery level, defaults to -1, and preserves previous', () => {
  assert.equal(buildDeviceRecord({ id: 'x', batteryLevel: 0 }, { id: 'x' }, 1, SOURCE_NAME).batteryLevel, 0);
  assert.equal(buildDeviceRecord({ id: 'x', batteryLevel: 77 }, { id: 'x' }, 1, SOURCE_NAME).batteryLevel, 77);
  assert.equal(buildDeviceRecord({ id: 'x', batteryLevel: null }, { id: 'x' }, 1, SOURCE_NAME).batteryLevel, 0);
  assert.equal(buildDeviceRecord({ id: 'x' }, { id: 'x' }, 1, SOURCE_NAME).batteryLevel, -1);
  assert.equal(buildDeviceRecord({ id: 'x' }, { id: 'x', batteryLevel: 33 }, 1, SOURCE_NAME).batteryLevel, 33);
});

test('buildDeviceRecord prefers incoming name and url but preserves them when absent', () => {
  const previous = { id: 'x', name: 'Old Name', url: 'http://old.local/stream' };

  assert.equal(buildDeviceRecord({ id: 'x', name: 'New Name' }, previous, 1, SOURCE_NAME).name, 'New Name');
  assert.equal(buildDeviceRecord({ id: 'x', url: 'http://new.local/stream' }, previous, 1, SOURCE_NAME).url, 'http://new.local/stream');
  assert.equal(buildDeviceRecord({ id: 'x', name: '' }, previous, 1, SOURCE_NAME).name, 'Old Name');
  assert.equal(buildDeviceRecord({ id: 'x', url: '' }, previous, 1, SOURCE_NAME).url, 'http://old.local/stream');
  assert.equal(buildDeviceRecord({ id: 'x' }, previous, 1, SOURCE_NAME).name, 'Old Name');
  assert.equal(buildDeviceRecord({ id: 'x' }, previous, 1, SOURCE_NAME).url, 'http://old.local/stream');
});

test('buildDeviceRecord preserves an auto-matched source name when the phone sends its default again', () => {
  const previous = { id: 'x', name: 'Pixel 8', sourceName: 'OBS Cam 1', sourceNameAuto: true };
  const cases = [
    { name: 'Pixel 8', sourceName: 'Pixel 8' },      // Android model name
    { name: 'Pixel 8', sourceName: '' },              // blank source name
    { name: 'Pixel 8' },                              // missing source name
    { name: 'Pixel 8', sourceName: SOURCE_NAME },     // configured fallback
  ];

  for (const payload of cases) {
    const record = buildDeviceRecord({ id: 'x', ...payload }, previous, 1, SOURCE_NAME);
    assert.equal(record.sourceName, 'OBS Cam 1', JSON.stringify(payload));
    assert.equal(record.sourceNameAuto, true, JSON.stringify(payload));
  }
});

test('buildDeviceRecord lets an explicit source name replace a previous one and clears sourceNameAuto', () => {
  const previous = { id: 'x', name: 'Pixel 8', sourceName: 'OBS Cam 1', sourceNameAuto: true };
  const record = buildDeviceRecord({ id: 'x', name: 'Pixel 8', sourceName: 'OBS Cam 2' }, previous, 1, SOURCE_NAME);

  assert.equal(record.sourceName, 'OBS Cam 2');
  assert.equal(record.sourceNameAuto, false);
});

test('buildDeviceRecord clears sourceNameAuto when the same explicit name is sent', () => {
  const previous = { id: 'x', name: 'Pixel 8', sourceName: 'OBS Cam 1', sourceNameAuto: true };
  const record = buildDeviceRecord({ id: 'x', name: 'Pixel 8', sourceName: 'OBS Cam 1' }, previous, 1, SOURCE_NAME);

  assert.equal(record.sourceName, 'OBS Cam 1');
  assert.equal(record.sourceNameAuto, false);
});

test('buildDeviceRecord uses the provided fallback source name for default detection', () => {
  const previous = { id: 'x', name: 'Pixel 8', sourceName: 'OBS Cam 1', sourceNameAuto: true };
  const record = buildDeviceRecord({ id: 'x', name: 'Pixel 8', sourceName: 'House Left' }, previous, 1, 'House Left');

  assert.equal(record.sourceName, 'OBS Cam 1');
  assert.equal(record.sourceNameAuto, true);
});

test('buildDeviceRecord defaults sourceNameFallback to Browser Full', () => {
  const previous = { id: 'x', name: 'Pixel 8', sourceName: 'OBS Cam 1', sourceNameAuto: true };
  const record = buildDeviceRecord({ id: 'x', name: 'Pixel 8', sourceName: SOURCE_NAME }, previous, 1);

  assert.equal(record.sourceName, 'OBS Cam 1');
  assert.equal(record.sourceNameAuto, true);
});

test('buildDeviceRecord stores an explicit source name on a new device without marking it auto', () => {
  const record = buildDeviceRecord({ id: 'x', name: 'Pixel 8', sourceName: 'OBS Cam 1' }, { id: 'x' }, 1, SOURCE_NAME);

  assert.equal(record.sourceName, 'OBS Cam 1');
  assert.equal(record.sourceNameAuto, false);
});

test('buildDeviceRecord leaves sourceName empty when none is known', () => {
  const record = buildDeviceRecord({ id: 'x', name: 'Pixel 8' }, { id: 'x' }, 1, SOURCE_NAME);

  assert.equal(record.sourceName, '');
  assert.equal(record.sourceNameAuto, false);
});


test('getStaleDeviceIds removes only devices beyond the GC age', () => {
  assert.deepEqual(getStaleDeviceIds({
    old: { lastSeen: 1000 },
    boundary: { lastSeen: 7000 },
    recent: { lastSeen: 9001 },
    unknown: {},
  }, 10000, 3000), ['old']);
});

test('getStaleDeviceIds tolerates missing device maps and invalid timestamps', () => {
  assert.deepEqual(getStaleDeviceIds(null, 10000, 3000), []);
  assert.deepEqual(getStaleDeviceIds({ invalid: { lastSeen: 'never' } }, 10000, 3000), []);
});

test('admin diagnostics run only for current subscribers', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const pending = [];
  const stream = require('../lib/admin-state').createAdminState(
    () => new Promise(resolve => pending.push(resolve))
  );
  const messages = [];
  const first = { write: data => messages.push(data) };
  const second = { write: data => messages.push(data) };
  stream.publish();
  t.mock.timers.tick(100);
  assert.equal(pending.length, 0);
  stream.add(first);
  stream.publish();
  stream.remove(first);
  t.mock.timers.tick(100);
  assert.equal(pending.length, 1);
  stream.add(second);
  pending.shift()({ scene: 'old' });
  await Promise.resolve();
  assert.equal(messages.length, 0);
  pending.shift()({ scene: 'live' });
  await Promise.resolve();
  assert.match(messages[0], /"scene":"live"/);
  stream.add(first);
  assert.equal(messages[1], messages[0]);
  stream.remove(second);
  stream.remove(first);
  stream.add(second);
  assert.equal(messages.length, 2);
  assert.equal(pending.length, 1);
});

test('scene reads share a pending call per name and expire 750ms after completion', async () => {
  let time = 0;
  const calls = [];
  const cache = createSceneItemCache(async name => {
    calls.push(name);
    return [name];
  }, () => time);
  const reads = Array.from({ length: 10 }, () => cache.get('Main'));
  time = 1000;
  assert.deepEqual(await cache.get('Main'), ['Main']);
  assert.deepEqual(await Promise.all(reads), Array(10).fill(['Main']));
  assert.deepEqual(await cache.get('Other'), ['Other']);
  time += 749;
  await cache.get('Main');
  assert.deepEqual(calls, ['Main', 'Other']);
  time++;
  await cache.get('Main');
  assert.deepEqual(calls, ['Main', 'Other', 'Main']);
});

test('late scene replies cannot overwrite a newer scene or OBS session', async () => {
  for (const reset of ['invalidate', 'clear']) {
    const pending = [];
    const cache = createSceneItemCache(() => new Promise(resolve => pending.push(resolve)), () => 0);
    const old = cache.get('Main');
    cache[reset]('Main');
    const fresh = cache.get('Main');
    pending[1](['new']);
    await fresh;
    pending[0](['old']);
    await old;
    assert.deepEqual(await cache.get('Main'), ['new']);
  }
});
