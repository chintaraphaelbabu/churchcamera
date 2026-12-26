// Pure, side-effect-free helpers extracted from relay.js.
// Nothing in this module reads env vars, the filesystem, the clock, or the network.

const DEFAULT_SOURCE_NAME = 'Browser Full';

function normalizeObsUrl(address) {
  if (/^wss?:\/\//i.test(address)) return address;
  return `ws://${address}`;
}

function summarizeSceneMatch(items, sourceName) {
  return items.some((item) => item.sourceName === sourceName && item.sceneItemEnabled !== false);
}

function getTallyState(programItems, previewItems, sourceName) {
  const inProgram = summarizeSceneMatch(programItems, sourceName);
  const inPreview = summarizeSceneMatch(previewItems, sourceName);
  return { state: inProgram ? 'PROGRAM' : inPreview ? 'PREVIEW' : 'IDLE', inProgram, inPreview };
}

// Extract the proxy device id if the browser source URL points to the relay proxy:
// e.g. http://localhost:3000/api/stream/dev123 or https://192.168.1.10:3443/api/stream/dev123?token=xyz
function proxyDeviceIdFromUrl(rawUrl) {
  if (!rawUrl) return '';
  try {
    const parsed = new URL(String(rawUrl));
    const match = /^\/api\/stream\/([^/?#]+)/i.exec(parsed.pathname);
    return match ? decodeURIComponent(match[1]) : '';
  } catch (_) {
    return '';
  }
}

// Extract the hostname used to identify which browser source shows a phone.
function hostFromUrl(rawUrl) {
  if (!rawUrl) return '';
  try {
    return new URL(String(rawUrl)).hostname.toLowerCase();
  } catch (_) {
    return '';
  }
}

// Registration only needs the callback origin/path for source matching. Strip
// credentials and query/hash data before a URL is persisted or returned to the
// admin UI so tokenized URLs cannot become relay state.
function sanitizeDeviceUrl(rawUrl) {
  if (!rawUrl) return '';
  try {
    const parsed = new URL(String(rawUrl));
    parsed.username = '';
    parsed.password = '';
    parsed.search = '';
    parsed.hash = '';
    return parsed.toString();
  } catch (_) {
    return '';
  }
}

// A source name is "default" until a human (or auto-match) gives it a real
// OBS input name. Phones send their Android model on every heartbeat.
function isDefaultSourceName(device, sourceName, fallbackSourceName = DEFAULT_SOURCE_NAME) {
  const value = sourceName !== undefined
    ? (sourceName ? String(sourceName).trim() : '')
    : (device && device.sourceName ? String(device.sourceName).trim() : '');
  if (!value) return true;
  if (value === fallbackSourceName) return true;
  const deviceName = device && device.name ? String(device.name).trim() : '';
  if (deviceName && value === deviceName) return true;
  return false;
}

function hasAutoMatchCandidate(devices, fallbackSourceName) {
  return Object.values(devices).some(device =>
    device && (device.sourceNameAuto || isDefaultSourceName(device, undefined, fallbackSourceName))
  );
}

function getDeviceSourceName(device, fallbackSourceName = DEFAULT_SOURCE_NAME) {
  const sourceName = device && device.sourceName ? String(device.sourceName).trim() : '';
  if (sourceName) return sourceName;
  return fallbackSourceName;
}

// Returns null when lastSeen is missing, zero, negative, or not a number so
// callers cannot mistake an unknown device for a fresh one.
function getDeviceAgeMs(device, now) {
  const lastSeen = Number(device && device.lastSeen);
  if (!Number.isFinite(lastSeen) || lastSeen <= 0) return null;
  return now - lastSeen;
}

// A device is fresh while its age is strictly less than staleMs. At exactly
// staleMs (or older) it is already stale. A missing/invalid lastSeen (null,
// 0, NaN) is never fresh.
function isDeviceFresh(device, now, staleMs) {
  const ageMs = getDeviceAgeMs(device, now);
  return ageMs !== null && ageMs < staleMs;
}

// Return stored device ids whose last heartbeat is older than the GC window.
// Missing or invalid timestamps are left for an operator to inspect instead
// of being silently removed by an automated cleanup pass.
function getStaleDeviceIds(devices, now, gcAgeMs) {
  return Object.entries(devices || {})
    .filter(([, device]) => {
      const ageMs = getDeviceAgeMs(device, now);
      return ageMs !== null && ageMs > gcAgeMs;
    })
    .map(([id]) => id);
}

// Pure equivalent of the old upsertDevice record-building logic. `previous`
// is the already-resolved stored record (including its id); this function
// only decides the new field values and never touches storage.
function buildDeviceRecord(payload, previous, now, sourceNameFallback = DEFAULT_SOURCE_NAME) {
  const incoming = payload || {};
  const prev = previous || {};
  const incomingId = incoming.id ? String(incoming.id) : null;
  const incomingUrl = incoming.url ? sanitizeDeviceUrl(incoming.url) : null;
  const incomingName = incoming.name ? String(incoming.name) : null;
  const incomingSourceName = incoming.sourceName ? String(incoming.sourceName) : null;

  // ponytail: rtt from phone (previous cycle), half is one-way latency — no clock drift
  let latencyMs = null;
  if (incoming.rtt !== undefined) {
    const rtt = Number(incoming.rtt);
    if (Number.isFinite(rtt) && rtt > 0) latencyMs = Math.round(rtt / 2);
  }

  // Phones heartbeat with their Android model as sourceName. Never let that
  // clobber a name the relay auto-matched to an OBS browser source.
  const incomingIsDefault = !incomingSourceName
    || (incomingName && incomingSourceName === incomingName)
    || incomingSourceName === sourceNameFallback;

  let sourceName;
  let sourceNameAuto;
  if (prev.sourceNameAuto && incomingIsDefault) {
    sourceName = prev.sourceName;
    sourceNameAuto = true;
  } else {
    sourceName = incomingSourceName || prev.sourceName || '';
    sourceNameAuto = false;
  }

  const recordId = prev.id !== undefined && prev.id !== null
    ? prev.id
    : (incomingId || '');

  return {
    id: recordId,
    name: incomingName || prev.name || '',
    sourceName,
    sourceNameAuto,
    url: incomingUrl || prev.url || '',
    lastSeen: now,
    latencyMs,
    batteryLevel: incoming.batteryLevel !== undefined
      ? Number(incoming.batteryLevel)
      : (prev.batteryLevel !== undefined ? prev.batteryLevel : -1),
  };
}

// Keep registration and heartbeat request handling on the same device shape.
function buildRegistrationHeartbeatPayload(body) {
  const { id, name, sourceName, url, batteryLevel, rtt } = body || {};
  return { id, name, sourceName, url, batteryLevel, rtt };
}

function validateDevicePayload(payload, { requireUrl = false } = {}) {
  const value = payload || {};
  const boundedString = (field, max) => {
    if (value[field] === undefined) return null;
    if (typeof value[field] !== 'string' || value[field].trim().length === 0 || value[field].length > max) {
      return `${field} must be a non-empty string of at most ${max} characters`;
    }
    return null;
  };

  if (value.id !== undefined && (typeof value.id !== 'string' || !/^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$/.test(value.id))) {
    return { ok: false, error: 'id must contain only bounded identifier characters' };
  }
  for (const [field, max] of [['name', 120], ['sourceName', 120]]) {
    const error = boundedString(field, max);
    if (error) return { ok: false, error };
  }
  if (requireUrl && (typeof value.url !== 'string' || value.url.trim() === '')) {
    return { ok: false, error: 'url required' };
  }
  if (value.url !== undefined) {
    try {
      const parsed = new URL(value.url);
      if (!['http:', 'https:'].includes(parsed.protocol) || !parsed.hostname || value.url.length > 2048) {
        return { ok: false, error: 'url must be an HTTP(S) URL with a host' };
      }
    } catch (_) {
      return { ok: false, error: 'url must be an HTTP(S) URL with a host' };
    }
  }
  if (value.batteryLevel !== undefined && (value.batteryLevel === null || typeof value.batteryLevel !== 'number' || !Number.isFinite(value.batteryLevel) || value.batteryLevel < -1 || value.batteryLevel > 100)) {
    return { ok: false, error: 'batteryLevel must be between -1 and 100' };
  }
  if (value.rtt !== undefined && (typeof value.rtt !== 'number' || !Number.isFinite(value.rtt) || value.rtt < 0)) {
    return { ok: false, error: 'rtt must be a finite nonnegative number' };
  }
  return { ok: true };
}

module.exports = {
  DEFAULT_SOURCE_NAME,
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
};
