const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const bridge = '../../android-webcam-bridge/app/src/main/java/com/raphael/androidwebcambridge/bridge/BridgeHtmlAssets.kt';
for (const [page, file, start, end] of [
  ['relay', '../admin/index.html', 'let audioCtx =', '</script>'],
  ['phone', bridge, 'let ac =', 'setInterval(updateUI'],
]) {
  test(page + ' stops late microphone grants without disrupting a newer press', async () => {
    const source = fs.readFileSync(path.join(__dirname, file), 'utf8');
    const from = source.indexOf(start);
    const to = source.indexOf(end, from);
    assert.ok(from >= 0 && to > from);
    const button = {
      addEventListener(name, handler) { this['on' + name] = handler; },
      setPointerCapture() {},
      classList: { add() {}, remove() {} },
    };
    const window = { addEventListener: button.addEventListener };
    const grants = [];
    const connected = [];
    class AudioContext {
      async resume() {}
      async close() {}
      createMediaStreamSource(stream) {
        return { connect: () => connected.push(stream) };
      }
      createScriptProcessor() { return { connect() {}, disconnect() {} }; }
    }
    vm.runInNewContext(source.slice(from, to), {
      pttBtn: button, pttStatus: {}, window, AudioContext,
      document: { getElementById: id => id === 'pttBtn' ? button : {} },
      EventSource: class {}, apiUrl: url => url,
      navigator: { mediaDevices: { getUserMedia: () => new Promise(resolve => grants.push(resolve)) } },
    });

    const pointer = () => ({ pointerId: 1, preventDefault() {} });
    const oldTrack = { stop: test.mock.fn() };
    const newTrack = { stop: test.mock.fn() };
    const first = button.onpointerdown(pointer());
    await new Promise(resolve => setImmediate(resolve));
    button.onpointerup(pointer());
    const second = button.onpointerdown(pointer());
    await new Promise(resolve => setImmediate(resolve));
    const current = { getTracks: () => [newTrack] };
    grants[1](current);
    await second;
    grants[0]({ getTracks: () => [oldTrack] });
    await first;

    assert.deepEqual(connected, [current]);
    assert.equal(oldTrack.stop.mock.callCount(), 1);
    assert.equal(newTrack.stop.mock.callCount(), 0);
    window.onblur();
    assert.equal(newTrack.stop.mock.callCount(), 1);
  });
}
