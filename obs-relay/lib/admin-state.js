function createAdminState(collectDiagnostics) {
  const clients = new Set();
  let lastPayload = null;
  let generation = 0;
  let timer = null;

  function remove(client) {
    if (!clients.delete(client) || clients.size) return;
    clearTimeout(timer);
    timer = null;
    lastPayload = null;
    generation++;
  }

  async function send() {
    const current = generation;
    try {
      const diagnostics = await collectDiagnostics();
      // A new first subscriber must never receive a previous session's result.
      if (current !== generation) return;
      const publishedAt = Date.now();
      lastPayload = `event: state\nid: ${publishedAt}\ndata: ${JSON.stringify({...diagnostics, publishedAt})}\n\n`;
      for (const client of clients) {
        if (client.destroyed) { remove(client); continue; }
        try { client.write(lastPayload); } catch (_) { remove(client); }
      }
    } catch (error) {
      console.warn('publishAdminState error', error.message || error);
    }
  }

  function add(client) {
    clients.add(client);
    if (lastPayload) client.write(lastPayload);
    else if (clients.size === 1) void send();
  }

  function publish() {
    if (!clients.size) return;
    clearTimeout(timer);
    timer = setTimeout(send, 50);
  }

  return { add, remove, publish };
}

module.exports = { createAdminState };
