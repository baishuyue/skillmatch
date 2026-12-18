'use strict';
// Execute the shipped browser entry point. No network, database, user data or elapsed-time sleeps.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const { runInNewContext } = require('node:vm');
const program = readFileSync(join(__dirname, '../src/main/resources/catalog/app.js'), 'utf8');
const PAGE = { items: [{ id: '123', title: '合成岗位', companyName: '合成单位', city: '东莞',
  employmentType: 'INTERNSHIP', workMode: 'REMOTE' }], nextAfter: null };
const EMPTY = { items: [], nextAfter: null };
function element() {
  const listeners = new Map();
  const child = {};
  return { children: [], textContent: '', addEventListener(k, f) { listeners.set(k, f); },
    fire(k) { listeners.get(k)?.(); }, append(...v) { this.children.push(...v); },
    replaceChildren(...v) { this.children = v; }, setAttribute() {}, querySelector: () => child, focus() {} };
}
function harness() {
  let mono = 0, wall = 0, serial = 0;
  const timers = new Map(), replies = [], calls = [], elements = new Map();
  const window = element(), document = element();
  const el = document.getElementById = id => {
    if (!elements.has(id)) elements.set(id, element());
    return elements.get(id);
  };
  document.createElement = element;
  runInNewContext(program, { document, window, AbortController, performance: { now: () => mono },
    Date: { now: () => wall },
    setTimeout: (fn, ms) => { const id = ++serial; timers.set(id, { fn, at: mono + ms }); return id; },
    clearTimeout: id => timers.delete(id),
    fetch: url => { calls.push(url); return new Promise(resolve => replies.push(resolve)); }
  });
  return { el, window, document, calls,
    get rows() { return el('jobs').children.length; },
    get status() { return el('status').textContent; },
    get timer() { return [...timers.values()].at(-1).fn; },
    advance(m, w = m, fire = true) {
      mono += m; wall += w;
      if (fire) for (const [id, item] of [...timers]) {
        if (item.at <= mono && timers.delete(id)) item.fn();
      }
    },
    async reply(data, status = 200) {
      assert(replies.length, 'a request must be pending');
      replies.shift()({ status, headers: { get: k => ({
        'X-SkillMatch-Catalog-Policy': 'public-jobs-v1', 'Content-Type': 'application/json'
      })[k] }, json: async () => data });
      await new Promise(resolve => setImmediate(resolve));
    }
  };
}

test('foreground snapshot is removed exactly at display deadline, without polling or claiming withdrawal', async () => {
  const h = harness(); await h.reply(PAGE);
  h.advance(59999); assert.equal(h.rows, 1);
  h.advance(1); assert.equal(h.rows, 0); assert.match(h.status, /已收起.*刷新本页/);
  assert.doesNotMatch(h.status, /撤回|停止招聘/);
  assert.equal(h.el('refresh').disabled, false);
  h.advance(300000); assert.equal(h.calls.length, 1);
  h.el('refresh').fire('click'); await h.reply(EMPTY);
  assert.match(h.status, /没有可展示/); assert.equal(h.rows, 0); assert.equal(h.calls.length, 2);
});
test('latency consumes the window and old timer cannot clear a subsequently refreshed list', async () => {
  const h = harness(); h.advance(3000); await h.reply(PAGE); const oldCallback = h.timer;
  h.advance(56999); assert.equal(h.rows, 1); h.advance(1); assert.equal(h.rows, 0);
  h.el('refresh').fire('click'); await h.reply(PAGE); oldCallback();
  h.advance(59999); assert.equal(h.rows, 1); h.advance(1); assert.equal(h.rows, 0);
});
test('foreground focus checks both elapsed and wall clocks after OS sleep or clock rollback', async () => {
  for (const [mono, wall] of [[100, 80000], [60000, -5000]]) {
    const h = harness(); await h.reply(PAGE);
    h.advance(mono, wall, false); h.window.fire('focus');
    assert.equal(h.rows, 0); assert.match(h.status, /已收起/); assert.equal(h.calls.length, 1);
  }
});
test('hidden page drops rows immediately; resumption rechecks, and an old timer cannot replace a service error', async () => {
  const h = harness(); await h.reply(PAGE); const oldCallback = h.timer;
  h.document.hidden = true; h.document.fire('visibilitychange'); assert.equal(h.rows, 0);
  h.document.hidden = false; h.document.fire('visibilitychange');
  await h.reply(null, 503); oldCallback(); h.advance(90000);
  assert.equal(h.rows, 0); assert.match(h.status, /暂不可用/); assert.equal(h.calls.length, 2);
});
test('an expired result cannot reappear when response processing resumes after suspension', async () => {
  const h = harness(); h.advance(2, 65000, false); await h.reply(PAGE);
  assert.equal(h.rows, 0); assert.match(h.status, /已收起/); assert.equal(h.calls.length, 1);
});
test('expiring page two preserves its own cursor for a manual refresh', async () => {
  const h = harness();
  const items = Array.from({ length: 20 }, (_, i) => ({ ...PAGE.items[0], id: String(i + 1) }));
  await h.reply({ items, nextAfter: '20' }); h.el('next').fire('click'); await h.reply(PAGE);
  h.advance(60000); assert.equal(h.rows, 0); assert.equal(h.el('back').disabled, false);
  h.el('refresh').fire('click'); await h.reply(EMPTY);
  assert.match(h.status, /本页没有更多/); assert.match(h.calls[2], /after=20&/);
});
