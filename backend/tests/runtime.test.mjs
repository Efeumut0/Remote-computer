import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { build } from 'esbuild';
import { Miniflare } from 'miniflare';

function nextMessage(ws, predicate) {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => { ws.removeEventListener('message', listener); reject(new Error('Timed out waiting for WebSocket event')); }, 8000);
    const listener = event => {
      const payload = JSON.parse(event.data);
      if (!predicate(payload)) return;
      clearTimeout(timer);
      ws.removeEventListener('message', listener);
      resolve(payload);
    };
    ws.addEventListener('message', listener);
  });
}

test('workerd: owner auth, real D1/DO sockets, ack/result event and REST fallback', { timeout: 30000 }, async () => {
  const bundle = await build({ entryPoints: [fileURLToPath(new URL('../src/index.ts', import.meta.url))], bundle: true,
    write: false, format: 'esm', platform: 'browser', external: ['cloudflare:workers'] });
  const mf = new Miniflare({ modules: true, script: bundle.outputFiles[0].text, compatibilityDate: '2026-03-17',
    d1Databases: ['DEVICE_DB'], durableObjects: {
      SESSION_HUB: { className: 'AgentSessionHub', useSQLite: true },
      P2P_SESSION_HUB: { className: 'P2PSessionHub', useSQLite: true },
    } });
  let agent, owner;
  try {
    const health = await (await mf.dispatchFetch('http://local/health')).json();
    assert.equal(health.capabilities.commandEvents, true);
    const unauthorized = await mf.dispatchFetch('http://local/api/mobile/events?pcId=pc');
    assert.equal(unauthorized.status, 401);
    await unauthorized.text();
    const db = await mf.getD1Database('DEVICE_DB');
    const hash = value => createHash('sha256').update(value).digest('hex');
    await db.prepare('INSERT INTO owners VALUES (?, ?, 0, 0)').bind('o', hash('owner-token')).run();
    await db.prepare('INSERT INTO owners VALUES (?, ?, 0, 0)').bind('other', hash('other-token')).run();
    await db.prepare(`INSERT INTO pc_devices (id, machine_id, name, platform, secret_hash, owner_id, status, created_at, updated_at)
      VALUES ('pc', 'machine', 'PC', 'windows', ?, 'o', 'offline', 0, 0)`).bind(hash('agent-secret')).run();
    const forbidden = await mf.dispatchFetch('http://local/api/mobile/events?pcId=pc', {
      headers: { Authorization: 'Bearer other-token' } });
    assert.equal(forbidden.status, 404);
    await forbidden.text();
    const ownerResponse = await mf.dispatchFetch('http://local/api/mobile/events?pcId=pc', {
      headers: { Authorization: 'Bearer owner-token', Upgrade: 'websocket' } });
    assert.equal(ownerResponse.status, 101);
    owner = ownerResponse.webSocket;
    owner.accept();
    const pcState = nextMessage(owner, e => e.type === 'pc-state');
    const agentResponse = await mf.dispatchFetch('http://local/api/pc/connect', {
      headers: { 'x-pc-id': 'pc', 'x-agent-secret': 'agent-secret', Upgrade: 'websocket' } });
    assert.equal(agentResponse.status, 101);
    agent = agentResponse.webSocket;
    agent.accept();
    assert.deepEqual(await pcState, { type: 'pc-state', pcId: 'pc' });
    const incoming = nextMessage(agent, e => e.type === 'command');
    const queued = await (await mf.dispatchFetch('http://local/api/mobile/commands', {
      method: 'POST', headers: { Authorization: 'Bearer owner-token', 'Content-Type': 'application/json' },
      body: JSON.stringify({ pcId: 'pc', type: 'system-info', clientCommandId: 'runtime-test', expiresAt: Date.now() + 60000 }),
    })).json();
    const command = await incoming;
    assert.equal(command.commandId, queued.commandId);
    assert.ok(command.expiresAt > Date.now());
    agent.send(JSON.stringify({ type: 'command-ack', commandId: command.commandId }));
    const updated = nextMessage(owner, e => e.type === 'command-updated' && e.commandId === command.commandId);
    agent.send(JSON.stringify({ type: 'command-result', commandId: command.commandId, success: true, payload: { value: 42 } }));
    await updated;
    const result = await (await mf.dispatchFetch(`http://local/api/mobile/commands/${command.commandId}`, {
      headers: { Authorization: 'Bearer owner-token' },
    })).json();
    assert.equal(result.command.status, 'completed');
    assert.equal(result.command.result.payload.value, 42);
    assert.ok(result.command.ackedAt > 0);
    const stopping = nextMessage(owner, e => e.type === 'pc-state');
    agent.send(JSON.stringify({ type: 'agent-event', eventType: 'agent-stop', payload: {} }));
    await stopping;
  } finally {
    await Promise.all([owner, agent].filter(Boolean).map(ws => new Promise(resolve => {
      ws.addEventListener('close', resolve, { once: true });
      ws.close();
    })));
    // The public close event precedes Miniflare's underlying TCP close flush.
    await new Promise(resolve => setTimeout(resolve, 100));
    await mf.dispose();
  }
});
