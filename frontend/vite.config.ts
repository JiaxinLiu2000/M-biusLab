// Vite config: React, /api proxy (SSE-friendly), and the staged-extension preview harness (see preview/README.md).
import { defineConfig, type Plugin } from 'vite';
import react from '@vitejs/plugin-react';
import fs from 'node:fs';
import path from 'node:path';
import http from 'node:http';
import type { Socket } from 'node:net';

const mobiusHome = path.resolve(import.meta.dirname, process.env.MOBIUS_HOME ?? '../runtime');
const stagingRoot = path.join(mobiusHome, 'uiext', 'staging');
const ID = /^[A-Za-z0-9_-]{1,80}$/;
const VIRTUAL = 'virtual:mobius-preview/';

/** Locates the single staged extension folder of a proposal, or null. */
function findStaged(proposalId: string): { dir: string; extensionId: string; slot: string } | null {
  if (!ID.test(proposalId)) return null;
  const root = path.join(stagingRoot, proposalId);
  if (!fs.existsSync(root)) return null;
  const sub = fs.readdirSync(root, { withFileTypes: true }).find(
    (d) => d.isDirectory() && !d.name.startsWith('.') && fs.existsSync(path.join(root, d.name, 'index.tsx')),
  );
  if (!sub) return null;
  const dir = path.join(root, sub.name);
  let slot = 'panel';
  try {
    slot = JSON.parse(fs.readFileSync(path.join(dir, 'manifest.json'), 'utf8')).slot ?? 'panel';
  } catch {
    /* manifest optional for rendering */
  }
  return { dir, extensionId: sub.name, slot };
}

/** Dev-server plugin answering /__preview__/<proposalId> with the shell around exactly one staged extension. */
function mobiusPreview(): Plugin {
  return {
    name: 'mobius-preview',
    config: () => ({ server: { fs: { allow: [import.meta.dirname, mobiusHome] } } }),
    resolveId(id) {
      if (!id.startsWith(VIRTUAL)) return null;
      const hit = findStaged(id.slice(VIRTUAL.length));
      return hit ? path.join(hit.dir, 'index.tsx') : null;
    },
    configureServer(server) {
      // Clients like Java's default HttpClient send "Upgrade: h2c"; Node routes those to the upgrade listeners (Vite's
      // HMR socket ignores them), so the request would hang. Serve them as ordinary HTTP/1.1 requests instead.
      server.httpServer?.prependListener('upgrade', (req: http.IncomingMessage, socket) => {
        if (String(req.headers.upgrade ?? '').toLowerCase() !== 'h2c') return;
        const res = new http.ServerResponse(req);
        res.shouldKeepAlive = false;
        res.assignSocket(socket as Socket);
        res.on('finish', () => socket.end());
        server.httpServer?.emit('request', req, res);
      });
      server.middlewares.use(async (req, res, next) => {
        const t = /^\/__preview__\/theme\/([A-Za-z0-9_-]{1,80})\/?(?:\?.*)?$/.exec(req.url ?? '');
        if (t) {
          // Theme proposal preview: the normal shell with the proposal's tokens applied (see core/styles/README.md).
          const html = fs.readFileSync(path.join(import.meta.dirname, 'index.html'), 'utf8').replace(
            '<script type="module"',
            `<script>window.__MOBIUS_THEME_PREVIEW__=${JSON.stringify(t[1])}</script><script type="module"`,
          );
          res.setHeader('Content-Type', 'text/html');
          res.end(await server.transformIndexHtml(req.url ?? '/', html));
          return;
        }
        const m = /^\/__preview__\/([^/?#]+)\/?(?:\?.*)?$/.exec(req.url ?? '');
        if (!m) return next();
        const hit = findStaged(decodeURIComponent(m[1]));
        if (!hit) {
          res.statusCode = 404;
          res.end('Unknown proposal');
          return;
        }
        const entry = '/@fs/' + path.join(hit.dir, 'index.tsx').replace(/\\/g, '/').replace(/^\//, '');
        const html = `<!doctype html><html lang="en"><head><meta charset="UTF-8" /><title>Preview ${hit.extensionId}</title></head>
<body><div id="root"></div><script type="module">
import { mountPreview } from '/src/core/preview/mountPreview.tsx';
import Ext from '${entry}';
mountPreview(Ext, ${JSON.stringify({ slot: hit.slot, extensionId: hit.extensionId, proposalId: m[1] })});
</script></body></html>`;
        res.setHeader('Content-Type', 'text/html');
        res.end(await server.transformIndexHtml(req.url ?? '/', html));
      });
    },
  };
}

export default defineConfig({
  plugins: [react(), mobiusPreview()],
  resolve: { dedupe: ['react', 'react-dom', 'react/jsx-runtime', 'zustand', '@xyflow/react'] },
  server: {
    port: 55173,
    // Bind every interface: a browser that resolves localhost to ::1 gets a refused connection from an
    // IPv4-only bind, while the backend screenshotter and other lab machines come in over 127.0.0.1 / the LAN.
    host: true,
    strictPort: true,
    proxy: {
      '/api': {
        target: 'http://localhost:58080',
        changeOrigin: true,
        // Keep SSE streams unbuffered.
        configure: (proxy) => {
          proxy.on('proxyRes', (res) => {
            if (String(res.headers['content-type'] ?? '').includes('text/event-stream')) {
              res.headers['cache-control'] = 'no-cache';
              res.headers['x-accel-buffering'] = 'no';
            }
          });
        },
      },
    },
  },
  build: { chunkSizeWarningLimit: 4000 },
});
