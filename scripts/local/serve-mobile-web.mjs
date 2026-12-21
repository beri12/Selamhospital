// Serves a Flutter web build and forwards its API calls to the gateway from the same address, so the
// browser makes no cross-origin request (the gateway has no CORS rules, on purpose). Local use only.
//
//   cd mobile/apps/selam_nurse
//   flutter build web --no-web-resources-cdn --dart-define=SELAM_GATEWAY=http://localhost:5100
//   node ../../../scripts/local/serve-mobile-web.mjs build/web 5100
//
// Then open http://localhost:5100. GATEWAY overrides where calls go (default http://localhost:8080).
import { createReadStream, existsSync, statSync } from 'node:fs';
import { createServer, request } from 'node:http';
import { extname, join, normalize, resolve } from 'node:path';

const root = resolve(process.argv[2] ?? 'build/web');
const port = Number(process.argv[3] ?? 5100);
const gateway = new URL(process.env.GATEWAY ?? 'http://localhost:8080');
if (!existsSync(join(root, 'index.html'))) {
  console.error(`no index.html in ${root}: run flutter build web first`);
  process.exit(1);
}

const types = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.mjs': 'text/javascript',
  '.json': 'application/json', '.wasm': 'application/wasm', '.css': 'text/css', '.png': 'image/png',
  '.ico': 'image/x-icon', '.svg': 'image/svg+xml', '.ttf': 'font/ttf', '.otf': 'font/otf', '.bin': 'application/octet-stream' };

createServer((req, res) => {
  if (req.url.startsWith('/api/') || req.url.startsWith('/mobile/')) {
    const upstream = request({ host: gateway.hostname, port: gateway.port || 80, path: req.url, method: req.method,
      headers: { ...req.headers, host: gateway.host } }, (up) => {
      res.writeHead(up.statusCode ?? 502, up.headers);
      up.pipe(res);
    });
    upstream.on('error', () => { res.writeHead(502); res.end('the gateway did not answer'); });
    req.pipe(upstream);
    return;
  }
  // A path inside the build, or index.html for the app's own routes.
  const path = normalize(join(root, decodeURIComponent(req.url.split('?')[0])));
  const file = path.startsWith(root) && existsSync(path) && statSync(path).isFile() ? path : join(root, 'index.html');
  res.writeHead(200, { 'Content-Type': types[extname(file)] ?? 'application/octet-stream' });
  createReadStream(file).pipe(res);
}).listen(port, () => console.log(`serving ${root} on http://localhost:${port}, API calls to ${gateway.origin}`));
