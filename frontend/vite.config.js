import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  server: {
    host: '127.0.0.1',
    port: 3000,
    strictPort: true,
    proxy: {
      '/api': process.env.VITE_GATEWAY_URL ?? 'http://127.0.0.1:8080',
    },
  },
});
