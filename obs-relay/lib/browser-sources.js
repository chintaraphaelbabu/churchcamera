const { RequestBatchExecutionType } = require('obs-websocket-js');
const { hostFromUrl, proxyDeviceIdFromUrl } = require('./pure');

const BATCH_SIZE = 8;

async function readSettings(obs, names) {
  if (names.length > 1 && typeof obs.callBatch === 'function') {
    const requests = names.map(inputName => ({ requestType: 'GetInputSettings', requestData: { inputName } }));
    try {
      const results = await obs.callBatch(requests, {
        executionType: RequestBatchExecutionType.SerialRealtime,
        haltOnFailure: false,
      });
      if (Array.isArray(results) && results.length === names.length &&
          results.every(r => r?.requestStatus?.result === false ||
            (r?.requestStatus?.result === true && r.responseData?.inputSettings))) {
        // OBS returns results in request order, including failures.
        return results.map(r => r.requestStatus.result ? r.responseData : null);
      }
    } catch (_) {
      // Fall back to individual requests when OBS rejects the batch.
    }
  }
  const settings = [];
  for (const inputName of names) {
    try {
      settings.push(await obs.call('GetInputSettings', { inputName }));
    } catch (_) {
      settings.push(null);
    }
  }
  return settings;
}

async function readBrowserSources(obs, hosts, proxyIds) {
  const list = await obs.call('GetInputList', { inputKind: 'browser_source' });
  const names = (list?.inputs || []).map(input => input?.inputName).filter(Boolean);
  for (let i = 0; i < names.length; i += BATCH_SIZE) {
    const group = names.slice(i, i + BATCH_SIZE);
    const settings = await readSettings(obs, group);
    settings.forEach((item, index) => {
      if (!item) return console.warn('GetInputSettings failed');
      const rawUrl = item.inputSettings?.url;
      const proxyId = proxyDeviceIdFromUrl(rawUrl);
      if (proxyId && !proxyIds.has(proxyId)) proxyIds.set(proxyId, group[index]);
      const host = hostFromUrl(rawUrl);
      if (host && !hosts.has(host)) hosts.set(host, group[index]);
    });
  }
}

module.exports = { readBrowserSources };
