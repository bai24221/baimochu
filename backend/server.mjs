// 智慧校园后端代理示例（Node.js 18+）
// 作用：把平台 Basic 凭据留在服务端，客户端公开版只配置 API_BASE 指向这里。
// 必填环境变量：AUTH_BASIC_U（学校平台 OAuth 客户端 Basic 认证串）
// 可选：UPSTREAM（默认 https://zhxy.ylzy.edu.cn）、PORT（默认 8787）
import http from 'node:http';

const UPSTREAM = (process.env.UPSTREAM || 'https://zhxy.ylzy.edu.cn').replace(/\/$/, '');
const PORT = Number(process.env.PORT || 8787);
const BASIC = process.env.AUTH_BASIC_U || '';
const ALLOWED = ['/uis/oauth2/token', '/dianda/'];
const MAX_BODY = 1024 * 1024;

if (!BASIC) {
  console.error('缺少 AUTH_BASIC_U 环境变量');
  process.exit(1);
}

function allowed(pathname) {
  if (pathname === '/uis/oauth2/token') return true;
  return pathname.startsWith('/dianda/');
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on('data', c => {
      size += c.length;
      if (size > MAX_BODY) { reject(new Error('请求体过大')); req.destroy(); return; }
      chunks.push(c);
    });
    req.on('end', () => resolve(Buffer.concat(chunks)));
    req.on('error', reject);
  });
}

const server = http.createServer(async (req, res) => {
  try {
    const u = new URL(req.url, 'http://localhost');
    if (!allowed(u.pathname)) {
      res.writeHead(404, {'content-type': 'text/plain; charset=utf-8'});
      res.end('not found');
      return;
    }
    if (u.pathname === '/uis/oauth2/token' && req.method !== 'POST') {
      res.writeHead(405, {'content-type': 'text/plain; charset=utf-8'});
      res.end('method not allowed');
      return;
    }
    const body = (req.method === 'GET' || req.method === 'HEAD') ? undefined : await readBody(req);
    const headers = {};
    for (const [k, v] of Object.entries(req.headers)) {
      const lk = k.toLowerCase();
      if (lk === 'host' || lk === 'content-length' || lk === 'connection') continue;
      headers[k] = v;
    }
    if (u.pathname === '/uis/oauth2/token') {
      headers['authorization'] = BASIC;
    }
    const upstream = UPSTREAM + u.pathname + u.search;
    const r = await fetch(upstream, { method: req.method, headers, body });
    const buf = Buffer.from(await r.arrayBuffer());
    const out = {
      'content-type': r.headers.get('content-type') || 'application/octet-stream',
      'cache-control': 'no-store'
    };
    const setCookie = r.headers.get('set-cookie');
    if (setCookie) out['set-cookie'] = setCookie;
    res.writeHead(r.status, out);
    res.end(buf);
  } catch (e) {
    res.writeHead(502, {'content-type': 'text/plain; charset=utf-8'});
    res.end('upstream error');
  }
});

server.listen(PORT, '0.0.0.0', () => {
  console.log('backend listening on ' + PORT);
});
