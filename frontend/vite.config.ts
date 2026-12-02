import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import path from 'path';

const proxyTarget = process.env.VITE_PROXY_TARGET || 'http://127.0.0.1:8088';

// https://vitejs.dev/config/
export default defineConfig({
  plugins: [react()],
  resolve: {
    alias: {
      '@': path.resolve(__dirname, './src'),
    },
  },
  build: {
    rollupOptions: {
      output: {
        manualChunks: {
          'vendor-react': ['react', 'react-dom', 'react-router-dom'],
          'vendor-query': ['@tanstack/react-query'],
          'vendor-icons': ['lucide-react'],
        },
      },
    },
  },
  server: {
    port: 5173,
    host: '127.0.0.1',
    proxy: {
      '/ms/v1/identity': {
        target: proxyTarget,
        changeOrigin: true,
      },
      '/ms/v1/contents': {
        target: proxyTarget,
        changeOrigin: true,
      },
      '/ms/v1/attempts': {
        target: proxyTarget,
        changeOrigin: true,
      },
      '/api/v1/memberships': {
        target: proxyTarget,
        changeOrigin: true,
      },
      '/api/v1/interactions': {
        target: proxyTarget,
        changeOrigin: true,
      },
      '/ms/v1/vocabulary': {
        target: proxyTarget,
        changeOrigin: true,
      },
    },
  },
});
