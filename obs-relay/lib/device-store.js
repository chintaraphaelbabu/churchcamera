const fs = require('fs');
const { setImmediate: nextTurn } = require('node:timers/promises');
function createDeviceStore(file, fsModule = fs) {
  return {
    load() {
      try {
        return JSON.parse(fsModule.readFileSync(file, 'utf8') || '{}');
      } catch (_) {
        return {};
      }
    },
    save(value) {
      const tempFile = `${file}.${process.pid}.${Date.now()}.tmp`;
      const serialized = JSON.stringify(value, null, 2);
      try {
        fsModule.writeFileSync(tempFile, serialized, { encoding: 'utf8', mode: 0o600 });
        fsModule.renameSync(tempFile, file);
        return true;
      } catch (error) {
        try { fsModule.unlinkSync(tempFile); } catch (_) { /* best effort cleanup */ }
        throw error;
      }
    },
  };
}

// Share one save attempt across Heartbeats received in the same I/O turn.
// Always read the live registry at commit time, including intervening deletes.
function createHeartbeatSaver(saveDevices) {
  let pending;
  return function saveHeartbeat() {
    return pending ??= nextTurn().then(() => {
      pending = undefined;
      return saveDevices();
    });
  };
}

module.exports = { createDeviceStore, createHeartbeatSaver };
