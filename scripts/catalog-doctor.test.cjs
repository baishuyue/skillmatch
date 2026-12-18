'use strict';
const { test } = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const { spawn } = require('node:child_process');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const cli = readFileSync(join(__dirname, 'catalog-doctor.cjs'), 'utf8');
const html = readFileSync(join(__dirname, '../src/main/resources/catalog/index.html'), 'utf8');
function run(...args) {
  return new Promise((resolve, reject) => {
    const p = spawn(process.execPath, ['-', ...args.map(String)], { env: {} });
    let output = '';
    p.on('error', reject);
    p.stdout.on('data', c => { output += c; }); p.stderr.on('data', c => { output += c; });
    p.on('close', code => resolve({code, output})); p.stdin.end(cli);
  });
}
const json = (code, obj, headers = {}) => [code, JSON.stringify(obj), {'Content-Type':'application/json', ...headers}];
const up = json(200, {status:'UP'}), ready = json(200, {status:'READY'});
const page = [200, html, {'Content-Type':'text/html; charset=utf-8', 'Cross-Origin-Resource-Policy':'same-origin'}];
const missing = json(404, {error:'NOT_FOUND'});
async function scenario(rows, expected, paths, matches) {
  const seen = [];
  const s = http.createServer((req,res) => {
    seen.push(req.method + ' ' + req.url);
    const [code,body,headers] = rows[seen.length-1] ?? [599,'unexpected',{}];
    res.writeHead(code,headers);res.end(body);
  });
  await new Promise((ok, fail) => {s.once('error',fail);s.listen(0,'127.0.0.1',ok);});
  try {
    const result = await run(s.address().port);
    assert.equal(result.code, expected, result.output);
    assert.match(result.output, matches);
    assert.doesNotMatch(result.output, /fixture-private-string/);
    assert.deepEqual(seen,paths.map(path=>'GET '+path));
  } finally { await new Promise(ok=>s.close(ok)); }
}
const H='/healthz', R='/readyz', W='/catalog/';
test('valid static entry: 3 reads, no job payload and no retries',()=>
  scenario([up, ready, page],0,[H,R,W],/未检查浏览器渲染/));
test('busy is not DB failure; no automatic retry',()=>
  scenario([up,json(503,{error:'CATALOG_BUSY'},{'Retry-After':'1'})],4,[H,R],/手动重试/));
test('unavailable DB/view is distinct',()=>
  scenario([up,json(503,{error:'CATALOG_UNAVAILABLE'})],5,[H,R],/只读账号/));
test('a 503 with no known error code is not evidence of DB failure',()=>
  scenario([up,json(503,{error:'fixture-private-string'})],7,[H,R],/不符合/));
test('closed/missing browser route does not mean DB is down',()=>
  scenario([up,ready,missing],6,[H,R,W],/浏览入口未开放或不存在/));
test('redirect is never followed',()=>
  scenario([[302,'',{'Location':'/must-not-follow'}]],7,[H],/不符合/));
test('non-catalog page is not ready',()=>
  scenario([up,ready,[200,'fixture-private-string',page[2]]],7,[H,R,W],/未返回预期/));
test('oversize response is bounded and not printed',()=>
  scenario([[200,'fixture-private-string'.repeat(200),{'Content-Type':'application/json'}]],7,[H],/超出预期大小/));
test('CLI rejects remote endpoints and out-of-range/extra arguments',async()=>{
  for(const args of [['https://example.invalid'],['80'],['65536'],['18081','--extra']]){
    const r=await run(...args);assert.equal(r.code,2);assert.match(r.output,/用法/);
  }
});
test('unresponsive service times out without retrying',async()=>{
  const seen = [];
  const srv = http.createServer(req=>seen.push(req.url));
  await new Promise((ok,fail)=>{srv.once('error',fail);srv.listen(0,'127.0.0.1',ok);});
  try {
    const r=await run(srv.address().port);assert.equal(r.code,3,r.output);
    assert.match(r.output,/未能完成本机请求/);assert.deepEqual(seen,[H]);
  } finally {srv.closeAllConnections();await new Promise(ok=>srv.close(ok));}
});
