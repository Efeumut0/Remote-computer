import { test } from 'node:test';
import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import { readFile } from 'node:fs/promises';
import { transform } from 'esbuild';

async function fixture() {
  const source = (await readFile(new URL('../src/index.ts', import.meta.url), 'utf8'))
    .replace('import { DurableObject } from "cloudflare:workers";', 'class DurableObject { constructor(ctx, env) { this.ctx = ctx; this.env = env; } }');
  const compiled = await transform(source + '\nexport { applyDatabaseSchema, dispatchPendingCommands, completeCommand, getEffectivePcStatus, handleUsageSummary, handleQueueCommand, pruneDatabaseBestEffort, setPcHeartbeat, meterDatabase, observedRuntime };', { loader: 'ts', format: 'esm' });
  const api = await import('data:text/javascript;base64,' + Buffer.from(compiled.code + `\n//${Math.random()}\n//# sourceURL=worker-under-test.mjs`).toString('base64'));
  const sql = new DatabaseSync(':memory:');
  sql.exec(await readFile(new URL('../migrations/0001_initial.sql', import.meta.url), 'utf8'));
  sql.exec(await readFile(new URL('../migrations/0002_notifications.sql', import.meta.url), 'utf8'));
  const db = { prepare(text) {
    let args = [];
    const query = () => {
      const statement = sql.prepare(text.replace(/\?(\d+)/g, ':p$1'));
      const params = Object.fromEntries(args.map((v, i) => [`p${i + 1}`, v]));
      return { statement, params };
    };
    return { bind(...values) { args = values; return this; },
      async run() { const { statement, params } = query(); const r = statement.run(params); return { meta: { changes: Number(r.changes) } }; },
      async all() { const { statement, params } = query(); return { results: statement.all(params) }; },
      async first() { const { statement, params } = query(); return statement.get(params) ?? null; }
    };
  }, async batch(statements) { return Promise.all(statements.map(s => s.run())); } };
  const env = { DEVICE_DB: db, SESSION_HUB: { idFromName: x => x, get: () => ({ fetch: async () => new Response('{}') }) } };
  await api.applyDatabaseSchema(env);
  sql.exec("INSERT INTO owners VALUES ('o','hash',0,0); INSERT INTO pc_devices (id,machine_id,name,platform,secret_hash,owner_id,status,created_at,updated_at) VALUES ('pc','m','PC','windows','hash','o','online',0,0)");
  const add = (id, status = 'queued') => sql.prepare('INSERT INTO commands (id,pc_id,owner_id,type,status,created_at,updated_at) VALUES (?,\'pc\',\'o\',\'shutdown\',?,?,?)').run(id, status, Date.now(), Date.now());
  return { api, sql, env, add };
}

test('persisted heartbeat remains online between 120s writes, but expires at 180s', async () => {
  const { api } = await fixture();
  assert.equal(api.getEffectivePcStatus({ status: 'online', last_seen_at: Date.now() - 150000 }), 'online');
  assert.equal(api.getEffectivePcStatus({ status: 'online', last_seen_at: Date.now() - 181000 }), 'offline');
});

test('concurrent drains claim once and drain more than 25 commands', async () => {
  const { api, env, add } = await fixture();
  for (let i = 0; i < 60; i++) add(`c${i}`);
  const sent = [];
  const socket = { send: s => sent.push(JSON.parse(s)) };
  await Promise.all([api.dispatchPendingCommands(env, 'pc', socket), api.dispatchPendingCommands(env, 'pc', socket)]);
  assert.equal(sent.length, 60);
  assert.equal(new Set(sent.map(s => s.commandId)).size, 60);
  assert.ok(sent.every(s => s.expiresAt > s.createdAt));
});

test('a duplicate result cannot overwrite terminal success', async () => {
  const { api, env, sql, add } = await fixture();
  add('c', 'dispatched');
  await api.completeCommand(env, 'pc', 'c', true, { value: 1 }, null);
  await api.completeCommand(env, 'pc', 'c', false, {}, 'late');
  assert.equal(sql.prepare("SELECT status FROM commands WHERE id='c'").get().status, 'completed');
  assert.equal(sql.prepare("SELECT COUNT(*) AS n FROM events WHERE type='command-result'").get().n, 1);
});

test('retrying a completed command returns the same ID without dispatching', async () => {
  const { api, env, sql } = await fixture();
  let dispatches = 0;
  env.SESSION_HUB.get = () => ({ fetch: async () => {
    dispatches++;
    return new Response('{}');
  } });
  const request = { pcId: 'pc', type: 'screenshot', clientCommandId: 'retry-test' };
  const first = await (await api.handleQueueCommand(env, 'o', request)).json();
  assert.equal(dispatches, 1);
  const queuedRetry = await (await api.handleQueueCommand(env, 'o', request)).json();
  assert.equal(queuedRetry.commandId, first.commandId);
  assert.equal(dispatches, 2);
  sql.prepare("UPDATE commands SET status='completed' WHERE id=?").run(first.commandId);
  const finishedRetry = await (await api.handleQueueCommand(env, 'o', request)).json();
  assert.equal(finishedRetry.commandId, first.commandId);
  assert.equal(finishedRetry.status, 'completed');
  assert.equal(dispatches, 2);
});

test('usage does not present row counts as remaining HTTP quota', async () => {
  const { api, env } = await fixture();
  const body = await (await api.handleUsageSummary(env, 'o')).json();
  assert.equal(body.usage.approxRequestsRemaining, null);
  assert.equal(body.usage.requestBudget, null);
  assert.equal(body.usage.metrics.httpRequests, null);
});

test('explicit expired deadline is never sent', async () => {
  const { api, env, sql } = await fixture();
  await api.handleQueueCommand(env, 'o', { pcId: 'pc', type: 'shutdown', expiresAt: Date.now() - 1 });
  const sent = [];
  await api.dispatchPendingCommands(env, 'pc', { send: s => sent.push(s) });
  assert.equal(sent.length, 0);
  assert.equal(sql.prepare('SELECT status FROM commands').get().status, 'expired');
});

test('schema initialization upgrades an existing database repeatedly', async () => {
  const { api, env, sql } = await fixture();
  await api.applyDatabaseSchema(env);
  assert.ok(sql.prepare('PRAGMA table_info(commands)').all().some(c => c.name === 'expires_at'));
});

test('a result after deadline cannot win merely because maintenance has not run', async () => {
  const { api, env, sql, add } = await fixture();
  add('c', 'dispatched');
  sql.prepare("UPDATE commands SET expires_at = ? WHERE id='c'").run(Date.now() - 1);
  await api.completeCommand(env, 'pc', 'c', true, {}, null);
  assert.equal(sql.prepare("SELECT status FROM commands WHERE id='c'").get().status, 'expired');
});

test('global maintenance expires legacy commands even when PC never reconnects', async () => {
  const { api, env, sql, add } = await fixture();
  add('legacy');
  sql.exec("UPDATE commands SET created_at = 1");
  await api.pruneDatabaseBestEffort(env);
  assert.notEqual(sql.prepare("SELECT status FROM commands WHERE id='legacy'").get()?.status, 'queued');
});

test('heartbeat throttling survives a new hub and does not write every ping', async () => {
  const { api, env, sql } = await fixture();
  sql.prepare("UPDATE pc_devices SET last_seen_at = ? WHERE id='pc'").run(Date.now() - 30000);
  let attachment = { pcId: 'pc' };
  const ws = { deserializeAttachment: () => attachment, serializeAttachment: a => { attachment = a; }, send() {} };
  const ctx = { getWebSockets: () => [ws], storage: {}, waitUntil() {} };
  await new api.AgentSessionHub(ctx, env).webSocketMessage(ws, '{"type":"ping"}');
  const first = sql.prepare("SELECT last_seen_at FROM pc_devices").get().last_seen_at;
  await new api.AgentSessionHub(ctx, env).webSocketMessage(ws, '{"type":"ping"}');
  assert.equal(sql.prepare("SELECT last_seen_at FROM pc_devices").get().last_seen_at, first);
  assert.ok(first < Date.now() - 20000);
});

test('owner event subscriber is revoked after pairing changes', async () => {
  const { api, env, sql } = await fixture();
  const received = [], closed = [];
  const owner = { deserializeAttachment: () => ({ role: 'owner', pcId: 'pc', ownerId: 'o' }),
    send: s => received.push(JSON.parse(s)), close: c => closed.push(c) };
  const ctx = { getWebSockets: tag => tag === 'owner' ? [owner] : [owner] };
  const hub = new api.AgentSessionHub(ctx, env);
  const send = () => hub.fetch(new Request('https://session/internal/event', { method: 'POST', body: '{"type":"command-updated","commandId":"c"}' }));
  await send();
  sql.exec("UPDATE pc_devices SET owner_id = NULL");
  await send();
  assert.deepEqual(received, [{ type: 'command-updated', commandId: 'c' }]);
  assert.deepEqual(closed, [1008]);
});

test('overlapping global maintenance ticks cannot double the bounded batch', async () => {
  const { api, env, sql } = await fixture();
  for (let i = 0; i < 250; i++) sql.prepare("INSERT INTO events VALUES (?, 'pc', 'startup', '{}', 1)").run(`e${i}`);
  await Promise.all([api.pruneDatabaseBestEffort(env), api.pruneDatabaseBestEffort(env)]);
  assert.equal(sql.prepare('SELECT COUNT(*) AS n FROM events').get().n, 240);
  const next=sql.prepare("SELECT next_run_at FROM maintenance_state WHERE id='global'").get().next_run_at;
  assert.ok(next >= Date.now()+599_000);
});

test('an expiry backlog does not starve a fresh command', async () => {
  const { api, env, sql, add } = await fixture();
  for (let i = 0; i < 180; i++) add(`old${i}`);
  sql.exec('UPDATE commands SET created_at = 1, expires_at = 2');
  add('fresh');
  const sent = [];
  await api.dispatchPendingCommands(env, 'pc', { send: s => sent.push(JSON.parse(s).commandId) });
  assert.deepEqual(sent, ['fresh']);
});

test('unacknowledged lease retries same identity, acknowledged command is not resent', async () => {
  const { api, env, sql, add } = await fixture();
  add('c');
  const sent = [];
  const ws = { deserializeAttachment: () => ({ pcId: 'pc' }), send: s => sent.push(JSON.parse(s).commandId) };
  await api.dispatchPendingCommands(env, 'pc', ws);
  await api.dispatchPendingCommands(env, 'pc', ws);
  assert.deepEqual(sent, ['c']);
  sql.exec('UPDATE commands SET lease_expires_at = 0');
  await api.dispatchPendingCommands(env, 'pc', ws);
  assert.deepEqual(sent, ['c', 'c']);
  const hub = new api.AgentSessionHub({ getWebSockets: () => [ws] }, env);
  await hub.webSocketMessage(ws, '{"type":"command-ack","commandId":"c"}');
  sql.exec('UPDATE commands SET lease_expires_at = 0');
  await api.dispatchPendingCommands(env, 'pc', ws);
  assert.deepEqual(sent, ['c', 'c']);
  assert.ok(sql.prepare('SELECT acked_at FROM commands').get().acked_at > 0);
});

test('event persistence failure cannot corrupt success or block independent WS event', async () => {
  const { api, env, sql, add } = await fixture();
  add('c', 'dispatched');
  const events = [];
  env.SESSION_HUB.get = () => ({ fetch: async (_url, init) => { events.push(JSON.parse(init.body)); return new Response('{}'); } });
  sql.exec("CREATE TRIGGER reject_event BEFORE INSERT ON events BEGIN SELECT RAISE(FAIL, 'injected event failure'); END");
  const original = console.error;
  console.error = () => {};
  try { await api.completeCommand(env, 'pc', 'c', true, { value: 42 }, null); }
  finally { console.error = original; }
  assert.equal(sql.prepare('SELECT status FROM commands').get().status, 'completed');
  assert.deepEqual(events, [{ type: 'command-updated', commandId: 'c' }]);
});

test('a skipped heartbeat write uses the actual persisted timestamp after hibernation', async () => {
  const { api, env, sql } = await fixture();
  sql.exec('UPDATE pc_devices SET last_seen_at = 1000');
  let attachment = { pcId: 'pc', lastHeartbeatWriteAt: 0 };
  const ws = { deserializeAttachment: () => attachment, serializeAttachment: a => { attachment = a; }, send() {} };
  const ctx = { getWebSockets: () => [ws] };
  const original = Date.now;
  try {
    Date.now = () => 120000;
    await new api.AgentSessionHub(ctx, env).webSocketMessage(ws, '{"type":"ping"}');
    Date.now = () => 150000;
    await new api.AgentSessionHub(ctx, env).webSocketMessage(ws, '{"type":"ping"}');
    assert.equal(sql.prepare('SELECT last_seen_at FROM pc_devices').get().last_seen_at, 150000);
  } finally { Date.now = original; }
});

test('a failed socket send still schedules durable lease recovery', async () => {
  const { api, env, add } = await fixture();
  add('c');
  const alarms = [];
  const ws = { deserializeAttachment: () => ({ pcId: 'pc' }), send() { throw new Error('socket lost'); } };
  const ctx = { getWebSockets: () => [ws], storage: { setAlarm: async n => alarms.push(n) } };
  const hub = new api.AgentSessionHub(ctx, env);
  const original = console.error;
  console.error = () => {};
  try {
    const result = await hub.fetch(new Request('https://session/internal/dispatch', { method: 'POST', body: '{"pcId":"pc"}' }));
    assert.equal(result.status, 500);
  } finally { console.error = original; }
  assert.equal(alarms.length, 1);
});

test('durable delivery alarm continues a queue larger than the bounded invocation', async () => {
  const { api, env, add } = await fixture();
  for (let i = 0; i < 130; i++) add(`c${i}`);
  const sent = [], alarms = [];
  const ws = { deserializeAttachment: () => ({ pcId: 'pc' }), send: s => sent.push(JSON.parse(s).commandId) };
  const ctx = { getWebSockets: () => [ws], storage: { setAlarm: async n => alarms.push(n), deleteAlarm: async () => {} } };
  const hub = new api.AgentSessionHub(ctx, env);
  await hub.fetch(new Request('https://session/internal/dispatch', { method: 'POST', body: '{"pcId":"pc"}' }));
  assert.equal(sent.length, 100);
  assert.ok(alarms.length > 0);
  await hub.alarm();
  assert.equal(sent.length, 130);
  assert.equal(new Set(sent).size, 130);
});

test('acknowledged long command sleeps until its deadline instead of polling every five seconds', async () => {
  const { api, env, sql, add } = await fixture();
  add('long','dispatched');
  const expiry = Date.now() + 3_600_000;
  sql.prepare("UPDATE commands SET expires_at = ?, acked_at = ?, lease_expires_at = ? WHERE id='long'").run(expiry,Date.now(),expiry);
  const alarms=[];
  const ws={deserializeAttachment:()=>({pcId:'pc'}),send(){throw new Error('Must not resend acknowledged command');}};
  const hub=new api.AgentSessionHub({getWebSockets:()=>[ws],storage:{setAlarm:async n=>alarms.push(n),deleteAlarm:async()=>{}}},env);
  await hub.alarm();
  assert.equal(alarms.at(-1),expiry);
});

test('24 simulated idle hours produce only throttled heartbeats, no commands or events', async () => {
  const { api, env, sql }=await fixture();
  const original=Date.now;
  let now=1_000_000;
  let attachment={pcId:'pc',lastHeartbeatWriteAt:now};
  sql.prepare('UPDATE pc_devices SET last_seen_at = ?').run(now);
  const initial=sql.prepare('SELECT total_changes() AS n').get().n;
  const ws={deserializeAttachment:()=>attachment,serializeAttachment:a=>{attachment=a;},send(){}};
  const ctx={getWebSockets:()=>[ws]};
  try {
    Date.now=()=>now;
    for(let i=0;i<24*60*2;i++) {
      now+=30_000;
      await new api.AgentSessionHub(ctx,env).webSocketMessage(ws,'{"type":"ping"}');
      const pc=sql.prepare('SELECT status,last_seen_at FROM pc_devices').get();
      assert.equal(api.getEffectivePcStatus(pc),'online');
    }
  } finally {Date.now=original;}
  assert.equal(sql.prepare('SELECT total_changes() AS n').get().n-initial,720);
  assert.equal(sql.prepare('SELECT COUNT(*) AS n FROM commands').get().n,0);
  assert.equal(sql.prepare('SELECT COUNT(*) AS n FROM events').get().n,0);
});

test('native D1 metadata is measured separately without inventing account quota', async () => {
  const { api }=await fixture();
  const rawStatement={bind(){return this;},async all(){return {results:[{value:42}],meta:{rows_read:3,rows_written:2}};},
    async run(){return {results:[],meta:{rows_read:1,rows_written:1}};}};
  const raw={prepare(){return rawStatement;},async batch(statements){return Promise.all(statements.map(s=>s.run()));}};
  const db=api.meterDatabase(raw);
  assert.equal(api.meterDatabase(db),db);
  const before={...api.observedRuntime};
  assert.equal(await db.prepare('SELECT').bind(1).first('value'),42);
  await db.batch([db.prepare('UPDATE').bind(2)]);
  assert.equal(api.observedRuntime.d1RowsRead-before.d1RowsRead,4);
  assert.equal(api.observedRuntime.d1RowsWritten-before.d1RowsWritten,3);
  assert.equal(api.observedRuntime.d1Statements-before.d1Statements,2);
  assert.equal(api.observedRuntime.httpRequests-before.httpRequests,0);
});
