import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

// The page and the API share one origin, as they would in a deployment. The session cookie and the
// server's check for other sites then work as they are, and no CORS rule is needed.
const backend = process.env['SIMULATOR_URL'] ?? 'http://127.0.0.1:8080';
const proxy = { '/v1': { target: backend } };

export default defineConfig({
  plugins: [react()],
  server: { host: '127.0.0.1', port: 5173, strictPort: true, proxy },
  preview: { host: '127.0.0.1', port: 4173, strictPort: true, proxy },
  // The licences of the font and of React go out with the page. Fonts stay files, so that
  // the content security policy does not have to allow any that come from somewhere else.
  build: { assetsInlineLimit: 0, license: { fileName: 'licenses.md' } },
  test: {
    environment: 'jsdom',
    include: ['src/**/*.test.{ts,tsx}', 'organizer/**/*.test.{ts,tsx}'],
    setupFiles: ['src/test/setup.ts'],
  },
});
