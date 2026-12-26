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

function sendTally(ws, device, state, fallbackSourceName) {
  if (!ws || ws.readyState !== WebSocket.OPEN) return false;
  ws.send(JSON.stringify({
    type: 'tally',
    tallyState: state,
    sourceName: getDeviceSourceName(device, fallbackSourceName),
  }));
  return true;
}

module.exports = { createSceneItemCache, decideTally, sendTally };
