const WebSocket = require('ws');
const { summarizeSceneMatch, getDeviceSourceName } = require('./pure');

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

module.exports = { decideTally, sendTally };
