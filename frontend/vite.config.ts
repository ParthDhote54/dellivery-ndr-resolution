import { defineConfig } from 'vite';

export default defineConfig({
  base: '/ui/',
  build: { outDir: 'dist/ui', emptyOutDir: true },
  server: { host: '127.0.0.1', proxy: { '/local': 'http://127.0.0.1:8080', '/customer': 'http://127.0.0.1:8080' } }
});
