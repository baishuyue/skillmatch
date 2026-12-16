// Use ONLY against the loopback CatalogServer and catalog-browse.sql on a disposable instance.
// Requires Node 22 and playwright-core, not shipped in the application.
'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const { chromium } = require('playwright-core');

const port = process.argv[2];
assert.match(port, /^[1-9][0-9]{3,4}$/);
assert(+port >= 1024 && +port <= 65535);
const origin = 'http://127.0.0.1:' + port;
const directory = origin + '/catalog/';
const policy = 'x-skillmatch-catalog-policy';
const type = 'application/json; charset=utf-8';
const good = { 'content-type': type, [policy]: 'public-jobs-v1' };
const output = 'target/catalog-browser';
const fixture = { id: '9007199254740992', title: '机器视觉工程师', companyName: '青屿智能',
  city: '东莞', employmentType: 'FULL_TIME', workMode: 'ONSITE' };
const pageOne = 'jobs?after=0&limit=20';
const pageTwo = 'jobs?after=9007199254741011&limit=20';

async function validateFixture() {
  const res = await fetch(directory + pageOne, { redirect: 'error', signal: AbortSignal.timeout(8000) });
  assert.equal(res.status, 200);
  assert.equal(res.headers.get(policy), good[policy]);
  const data = await res.json();
  assert.equal(data.items.length, 20);
  assert.equal(data.nextAfter, '9007199254741011');
  assert.deepEqual(data.items[0], fixture);
  const final = await fetch(directory + pageTwo, { redirect: 'error', signal: AbortSignal.timeout(8000) });
  const last = await final.json();
  assert.equal(last.items.length, 1);
  assert.equal(last.items[0].id, '9007199254741012');
  assert.equal(last.nextAfter, null);
  return data;
}

async function smoke(browser, width, height, data) {
  const context = await browser.newContext({ viewport: { width, height }, locale: 'zh-CN' });
  const page = await context.newPage();
  page.setDefaultTimeout(8500);
  const errors = [];
  const queries = [];
  let mocked = null;
  page.on('pageerror', error => errors.push(error.message));
  page.on('console', msg => {
    if (msg.type() === 'error' && !msg.text().startsWith('Failed to load resource:')) errors.push(msg.text());
  });
  await context.route('**/*', async route => {
    const url = route.request().url();
    if (!url.startsWith(directory) || route.request().method() !== 'GET') {
      errors.push('Unexpected request outside directory');
      return route.abort();
    }
    if (url.startsWith(directory + 'jobs?')) {
      queries.push(url.slice(directory.length));
      if (mocked) return mocked(route);
    }
    return route.continue();
  });
  const button = id => page.locator('#' + id);
  const rows = page.getByRole('listitem');
  const wait = async (message, count) => {
    await page.getByRole('status').filter({ hasText: message }).waitFor();
    assert.equal(await rows.count(), count);
    assert.equal(await page.locator('ul').getAttribute('aria-busy'), 'false');
    assert(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
  };
  function reply(status, body, headers = good) {
    mocked = route => route.fulfill({ status, headers, body: JSON.stringify(body) });
  }
  async function refresh(message, count = 0) {
    await button('refresh').click();
    await wait(message, count);
  }
  try {
    await page.goto(directory);
    await wait('本页 20 个岗位', 20);
    assert.match(await rows.first().innerText(), /机器视觉工程师/);
    assert(await button('first').isDisabled());
    assert(await button('back').isDisabled());
    await page.screenshot({ path: output + '/catalog-' + width + '.png' });
    // Drive paging from the keyboard, including the skip link and returning focus.
    await page.keyboard.press('Tab');
    assert(await page.locator('.skip').evaluate(el => el === document.activeElement));
    await page.keyboard.press('Enter');
    await page.keyboard.press('Tab');
    assert(await button('next').evaluate(el => el === document.activeElement));
    await page.keyboard.press('Enter');
    await wait('已到末页', 1);
    assert(await page.locator('#page').evaluate(el => el === document.activeElement));
    assert(await button('next').isDisabled());
    assert.match(await rows.first().innerText(), /数据库工程师/);
    await button('back').click();
    await wait('本页 20 个岗位', 20);
    await refresh('本页 20 个岗位', 20);
    assert.deepEqual(queries, [pageOne, pageTwo, pageOne, pageOne]);
    await page.goto('about:blank');
    await page.goBack();
    await wait('本页 20 个岗位', 20);
    assert.equal(queries.length, 5);
    console.log(width, 'real HTTP: first, keyboard next, previous, refresh, browser return OK');

    // Protocol and network fault injection applies to this disposable page only.
    // Dispatch lifecycle signals separately from the real browser-back test above.
    await page.evaluate(() => window.dispatchEvent(new PageTransitionEvent('pagehide')));
    assert.equal(await rows.count(), 0);
    assert(await button('refresh').isDisabled());
    await page.evaluate(() => window.dispatchEvent(new PageTransitionEvent('pageshow')));
    await wait('本页 20 个岗位', 20);
    assert.equal(queries.length, 6);
    reply(200, { items: [], nextAfter: null });
    await button('next').click();
    await wait('本页没有更多岗位', 0);
    await button('first').click();
    await wait('目前没有可展示', 0);
    reply(200, { items: [{ ...fixture, title: '文字 <b>原样</b> ' + 'A'.repeat(80),
      city: 'C'.repeat(50), companyName: 'B'.repeat(100) }], nextAfter: null });
    await refresh('已到末页', 1);
    assert.match(await rows.first().innerText(), /<b>原样<\/b>/);
    assert.equal(await rows.locator('b').count(), 0);
    const incompatible = '不兼容';
    for (const body of [
      { items: [{ ...fixture, id: 1 }], nextAfter: null },
      { items: [{ ...fixture, id: '01' }], nextAfter: null },
      { items: [{ ...fixture, id: '9223372036854775808' }], nextAfter: null },
      { items: [{ ...fixture, extra: true }], nextAfter: null },
      { items: [{ ...fixture, workMode: 'OTHER' }], nextAfter: null },
      { items: [fixture, fixture], nextAfter: null },
      { items: [fixture], nextAfter: fixture.id },
      { ...data, nextAfter: fixture.id },
      { ...data, items: [...data.items, fixture] },
      { ...data, extra: true }
    ]) {
      reply(200, body);
      await refresh(incompatible);
    }
    reply(200, data, { 'content-type': type });
    await refresh(incompatible);
    reply(200, data, { ...good, 'content-type': 'text/plain' });
    await refresh(incompatible);
    reply(404, { error: 'NOT_FOUND' });
    await refresh('浏览入口未开启');
    reply(503, { error: 'CATALOG_UNAVAILABLE' }, { 'content-type': type });
    await refresh('暂不可用');
    reply(503, { error: 'CATALOG_BUSY' }, { 'retry-after': '1', 'content-type': type });
    await refresh('繁忙');
    assert(await button('refresh').isDisabled());
    const total = queries.length;
    await page.waitForTimeout(1150);
    assert.equal(queries.length, total, 'must not retry automatically');
    assert(await button('refresh').isEnabled());
    mocked = route => route.abort('connectionrefused');
    await refresh('无法连接');
    if (width === 1280) {
      mocked = null;
      await refresh('本页 20 个岗位', 20);
      let release;
      const gate = new Promise(resolve => { release = resolve; });
      mocked = async route => { await gate; await route.fulfill({ status: 200, headers: good, json: data }); };
      await button('refresh').click();
      await page.getByRole('status').filter({ hasText: '正在读取' }).waitFor();
      assert.equal(await rows.count(), 0);
      assert(await button('refresh').isDisabled());
      await wait('读取超时', 0);
      reply(200, { items: [], nextAfter: null });
      await refresh('目前没有可展示');
      release();
      await page.waitForTimeout(200);
      await wait('目前没有可展示', 0);
    }
    assert.deepEqual(errors, []);
    console.log(width, 'synthetic responses: empty, changed, literal text, schema, policy, errors, retry OK');
  } finally {
    await context.close();
  }
}

(async () => {
  assert([undefined, 'msedge', 'chrome'].includes(process.argv[3]));
  assert(!Object.keys(process.env).some(key => key.startsWith('SKILLMATCH_')),
    'Run from a clean shell without SkillMatch variables or DB credentials');
  fs.mkdirSync(output, { recursive: true });
  const data = await validateFixture();
  const browser = await chromium.launch({ channel: process.argv[3], headless: true, chromiumSandbox: true });
  try {
    console.log('Chromium', browser.version());
    await smoke(browser, 1280, 900, data);
    await smoke(browser, 390, 844, data);
  } finally {
    await browser.close();
  }
})().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
