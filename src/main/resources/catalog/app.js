'use strict';

(() => {
  const limit = 20;
  const timeoutMs = 5000;
  // UI display limit, not the employer's deadline or the source permission expiry.
  const displayMs = 60000;
  let display = null;
  const employment = { INTERNSHIP: '实习', FULL_TIME: '全职', BOTH: '实习 / 全职' };
  const modes = { ONSITE: '到岗', REMOTE: '远程', HYBRID: '混合办公' };
  const byId = id => document.getElementById(id);
  const page = byId('page');
  const jobs = byId('jobs');
  const status = byId('status');
  const refresh = byId('refresh');
  const first = byId('first');
  const back = byId('back');
  const next = byId('next');

  // 只保留到达当前页的游标；向前、向后以及重新显示时都不复用旧岗位。
  const cursors = ['0'];
  let nextAfter = null;
  let active = null;
  let retryAt = 0;
  let failed = false;
  let paused = true;

  function exact(value, fields) {
    return value !== null && typeof value === 'object' && !Array.isArray(value)
      && Object.keys(value).length === fields.length && fields.every(f => Object.hasOwn(value, f));
  }

  function validText(text, max) {
    return typeof text === 'string' && text.trim() !== '' && [...text].length <= max;
  }

  function isId(id) {
    return typeof id === 'string' && /^[1-9][0-9]{0,18}$/.test(id)
      && BigInt(id) <= 9223372036854775807n;
  }

  function validPage(data, after) {
    if (!exact(data, ['items', 'nextAfter']) || !Array.isArray(data.items)
        || data.items.length > limit) return false;
    let previous = after;
    for (const row of data.items) {
      if (!exact(row, ['id', 'title', 'companyName', 'city', 'employmentType', 'workMode'])
          || !isId(row.id) || BigInt(row.id) <= BigInt(previous)
          || !validText(row.title, 100) || !validText(row.companyName, 100) || !validText(row.city, 50)
          || typeof row.employmentType !== 'string' || !Object.hasOwn(employment, row.employmentType)
          || typeof row.workMode !== 'string' || !Object.hasOwn(modes, row.workMode)) return false;
      previous = row.id;
    }
    return data.nextAfter === null || (data.items.length === limit
      && data.nextAfter === previous && previous !== '9223372036854775807');
  }

  function node(tag, className, text) {
    const el = document.createElement(tag);
    el.className = className;
    el.textContent = text;
    return el;
  }

  function card(row) {
    const li = node('li', 'job', '');
    const meta = node('div', 'meta', '');
    meta.append(node('span', 'city', row.city),
      node('span', 'tag kind', employment[row.employmentType]),
      node('span', 'tag', modes[row.workMode]));
    li.append(node('h3', '', row.title), node('p', 'company', row.companyName), meta);
    return li;
  }

  function controls() {
    const locked = paused || active !== null || performance.now() < retryAt;
    first.disabled = back.disabled = locked || cursors.length === 1;
    next.disabled = locked || nextAfter === null;
    refresh.disabled = locked;
    refresh.querySelector('span').textContent = failed ? '重试本页' : '刷新本页';
    jobs.setAttribute('aria-busy', String(active !== null));
  }

  function clear() {
    if (display) clearTimeout(display.timer);
    display = null;
    if (active) active.abort();
    active = null;
    nextAfter = null;
    jobs.replaceChildren();
    controls();
  }

  function fail(message) {
    failed = true;
    clear();
    status.className = 'notice failure';
    status.textContent = message;
  }

  function busy() {
    retryAt = performance.now() + 1000;
    fail('目录繁忙，请至少等待 1 秒后手动重试。');
    function unlock() {
      const remaining = retryAt - performance.now();
      if (remaining > 0) setTimeout(unlock, Math.ceil(remaining));
      else controls();
    }
    unlock();
  }

  function checkDisplay(seen) {
    if (!seen || display !== seen) return;
    const remaining = displayMs - Math.max(performance.now() - seen.mono, Date.now() - seen.wall);
    clearTimeout(seen.timer);
    if (remaining > 0) {
      seen.timer = setTimeout(() => checkDisplay(seen), Math.ceil(remaining));
      return;
    }
    clear(); // This is a local display expiry, not proof that a particular job was withdrawn.
    status.className = 'notice';
    status.textContent = '已收起上次读取的岗位。请刷新本页，查看目前仍可展示的岗位。';
  }

  function render(data, seen) {
    active = null;
    nextAfter = data.nextAfter;
    jobs.replaceChildren(...data.items.map(card));
    const count = data.items.length;
    status.className = count ? '' : 'notice';
    if (count) {
      status.textContent = '本页 ' + count + ' 个岗位' + (nextAfter === null ? ' · 已到末页' : '');
    } else {
      status.textContent = cursors.length === 1
        ? '目前没有可展示的岗位。'
        : '目录已更新，本页没有更多岗位。请返回上一页或回到首页。';
    }
    controls();
    if (count) {
      display = seen;
      checkDisplay(seen);
    }
  }

  async function load(moveFocus = false) {
    if (active || paused || performance.now() < retryAt) return;
    failed = false;
    clear();
    const request = new AbortController();
    active = request;
    // Start at request time, not response time; tab suspension must not extend the display.
    const seen = { mono: performance.now(), wall: Date.now(), timer: null };
    const after = cursors.at(-1);
    page.textContent = '第 ' + cursors.length + ' 页';
    if (moveFocus) page.focus();
    status.className = '';
    status.textContent = '正在读取目录…';
    controls();

    // 即使在响应体读取期间超时、切换标签页，旧请求也不得恢复列表。
    const timer = setTimeout(() => {
      if (active === request) fail('读取超时。请检查本机服务后重试。');
    }, timeoutMs);
    const mismatch = '目录响应与页面不兼容，已停止展示。请核对服务版本。';
    try {
      const res = await fetch('./jobs?after=' + after + '&limit=' + limit, {
        mode: 'same-origin', credentials: 'omit', cache: 'no-store', redirect: 'error',
        signal: request.signal
      });
      if (active !== request) return;
      if (res.status === 503) {
        if (res.headers.get('Retry-After') === '1') return busy();
        return fail('目录服务暂不可用，请检查数据库或授权配置后重试。');
      }
      if (res.status === 404 || res.status === 400) {
        return fail('浏览入口未开启或服务版本不兼容。请确认设置后重试。');
      }
      if (res.status !== 200
          || res.headers.get('X-SkillMatch-Catalog-Policy') !== 'public-jobs-v1'
          || res.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase() !== 'application/json') {
        return fail(mismatch);
      }
      const data = await res.json();
      if (active !== request) return;
      if (!validPage(data, after)) return fail(mismatch);
      render(data, seen);
    } catch (error) {
      if (active !== request) return;
      fail(error instanceof SyntaxError ? mismatch : '无法连接本机目录。请确认服务正在运行后重试。');
    } finally {
      clearTimeout(timer);
    }
  }

  function pause() {
    paused = true;
    clear();
    if (!failed) status.textContent = '已暂停显示。';
  }

  function resume() {
    if (!paused || document.hidden) return;
    paused = false;
    if (!failed) load();
    else controls(); // 失败后始终由用户重试，不通过切换标签页自动重试。
  }

  first.addEventListener('click', () => { cursors.length = 1; load(true); });
  back.addEventListener('click', () => { cursors.pop(); load(true); });
  next.addEventListener('click', () => { cursors.push(nextAfter); load(true); });
  refresh.addEventListener('click', () => load(true));
  document.addEventListener('visibilitychange', () => document.hidden ? pause() : resume());
  window.addEventListener('focus', () => checkDisplay(display));
  window.addEventListener('pagehide', pause);
  window.addEventListener('pageshow', resume);
  resume();
})();
