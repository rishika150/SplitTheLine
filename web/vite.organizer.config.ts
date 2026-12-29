import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

// The organizer's workspace is a page of its own, with a service of its own. It shares only looks with the
// simulator, and nothing of it is in the simulator's build.
const backend = process.env['ORGANIZER_URL'] ?? 'http://127.0.0.1:8090';
const proxy = { '/v1': { target: backend } };

export default defineConfig({
  root: 'organizer',
  publicDir: '../public',
  plugins: [react()],
  server: { host: '127.0.0.1', port: 5174, strictPort: true, proxy, fs: { allow: ['..'] } },
  preview: { host: '127.0.0.1', port: 4174, strictPort: true, proxy },
  build: { outDir: '../dist-organizer', emptyOutDir: true, assetsInlineLimit: 0, license: { fileName: 'licenses.md' } },
});
