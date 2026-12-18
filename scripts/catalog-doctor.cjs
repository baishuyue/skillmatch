'use strict';
// Read-only preflight for the isolated catalog. Never reads jobs, credentials or proxies.
const http = require('node:http');
const portArg = process.argv[2] ?? '18081';

function read(port, path, cap) {
  return new Promise((resolve, reject) => {
    const req = http.get({ hostname: '127.0.0.1', port, path, agent: false,
      signal: AbortSignal.timeout(6000) }, res => {
      let size = 0;
      const chunks = [];
      res.on('error', reject);
      res.on('data', chunk => {
        size += chunk.length;
        if (size > cap) {
          reject(new Error('protocol'));
          req.destroy();
        } else chunks.push(chunk);
      });
      res.on('end', () => resolve({ status: res.statusCode, headers: res.headers,
        body: Buffer.concat(chunks).toString('utf8') }));
    });
    req.on('error', reject);
  });
}

function exactJson(r, key, expected) {
  if (r.headers['content-type']?.split(';')[0].trim().toLowerCase() !== 'application/json') return false;
  try {
    const data = JSON.parse(r.body);
    return data !== null && typeof data === 'object' && Object.keys(data).length === 1 &&
      Object.hasOwn(data, key) && data[key] === expected;
  } catch { return false; }
}

async function diagnose(port) {
  let stage = '/healthz';
  try {
    const live = await read(port, stage, 1024);
    if (live.status !== 200 || !exactJson(live, 'status', 'UP'))
      return [7, stage + ' 不符合目录契约，请核对端口和服务。'];
    stage = '/readyz';
    const ready = await read(port, stage, 1024);
    if (ready.status === 503 && ready.headers['retry-after'] === '1' && exactJson(ready, 'error', 'CATALOG_BUSY'))
      return [4, '目录繁忙。至少等待 1 秒后手动重试。'];
    if (ready.status === 503 && exactJson(ready, 'error', 'CATALOG_UNAVAILABLE'))
      return [5, '目录未就绪。核对只读账号授权、TLS 和视图依赖，无需切换高权限账号。'];
    if (ready.status !== 200 || !exactJson(ready, 'status', 'READY'))
      return [7, stage + ' 不符合目录契约，请检查运行版本。'];
    stage = '/catalog/';
    const web = await read(port, stage, 65536);
    if (web.status === 404 && exactJson(web, 'error', 'NOT_FOUND'))
      return [6, '目录读取已就绪，浏览入口未开放或不存在。请核对试点开关和服务版本。'];
    if (web.status !== 200 || web.headers['content-type']?.split(';')[0].trim().toLowerCase() !== 'text/html'
        || web.headers['cross-origin-resource-policy'] !== 'same-origin'
        || !web.body.includes('id="catalog-title"') || !web.body.includes('src="./app.js"'))
      return [7, stage + ' 未返回预期的本机目录入口。'];
    return [0, '进程、目录读取和静态入口均就绪：http://127.0.0.1:' + port +
      '/catalog/ 。未检查浏览器渲染、岗位数量或真实性。'];
  } catch (err) {
    if (err?.message === 'protocol') return [7, stage + ' 响应超出预期大小，已停止检查。'];
    return [3, stage + ' 未能完成本机请求。请核对进程、端口或超时后手动重试。'];
  }
}

if (process.argv.length > 3 || !/^[1-9][0-9]{3,4}$/.test(portArg) ||
    Number(portArg) < 1024 || Number(portArg) > 65535) {
  console.error('用法：node scripts/catalog-doctor.cjs [1024–65535 的本机端口]');
  process.exitCode = 2;
} else {
  diagnose(Number(portArg)).then(([code, message]) => {
    console.log(message); process.exitCode = code;
  });
}
