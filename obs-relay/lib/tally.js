const WebSocket = require('ws');
const { summarizeSceneMatch, getDeviceSourceName } = require('./pure');

function createSceneItemCache(load, now = Date.now) {
  const entries = new Map();
  return {
    async get(sceneName) {
      if (!sceneName) return [];
      const cached = entries.get(sceneName);
      if (cached && (cached.at === null || now() - cached.at < 750)) return cached.promise;

      const entry = { promise: load(sceneName), at: null };
      entries.set(sceneName, entry);
      try {
        const items = await entry.promise;
        // Only timestamp this entry. Invalidation can detach it while OBS responds.
        entry.at = now();
        return items;
      } catch (error) {
        if (entries.get(sceneName) === entry) entries.delete(sceneName);
        throw error;
      }
    },
    invalidate(sceneName) { entries.delete(sceneName); },
    clear() { entries.clear(); },
  };
}

function decideTally(programItems, previewItems, sourceName) {
  if (summarizeSceneMatch(programItems, sourceName)) return 'PROGRAM';
  if (summarizeSceneMatch(previewItems, sourceName)) return 'PREVIEW';
  return 'IDLE';
}

const lastTally = new WeakMap();

function requestTallyResync(ws) {
  lastTally.delete(ws);
}

function sendTally(ws, device, state, fallbackSourceName) {
  if (!ws || ws.readyState !== WebSocket.OPEN) return false;
  const sourceName = getDeviceSourceName(device, fallbackSourceName);
  const previous = lastTally.get(ws);
  if (previous?.tallyState === state && previous.sourceName === sourceName) return false;

  const frame = { type: 'tally', tallyState: state, sourceName };
  ws.send(JSON.stringify(frame), (error) => {
    // An older write can fail after a newer frame was queued.
    if (error && lastTally.get(ws) === frame) lastTally.delete(ws);
  });
  lastTally.set(ws, frame);
  return true;
}

module.exports = { createSceneItemCache, decideTally, sendTally, requestTallyResync };
