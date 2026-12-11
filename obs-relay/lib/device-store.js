const fs = require('fs');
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

module.exports = { createDeviceStore };
