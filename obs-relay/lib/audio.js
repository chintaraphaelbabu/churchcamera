const WebSocket = require('ws');

// About three 4096-byte PCM chunks after base64 encoding. One last frame
// can cross this threshold, including a larger chunk from another sender.
const AUDIO_HIGH_WATER_BYTES = 16 * 1024;

function broadcastAudio(sockets, data) {
  let sent = 0;
  let message;
  for (const ws of sockets) {
    if (ws.readyState !== WebSocket.OPEN || ws.bufferedAmount >= AUDIO_HIGH_WATER_BYTES) continue;
    message ??= JSON.stringify({ type: 'audio', data });
    ws.send(message);
    sent++;
  }
  return sent;
}

module.exports = { broadcastAudio };
