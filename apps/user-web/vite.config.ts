import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';
import { publicAssets } from '../../packages/ui/public-assets.js';

export default defineConfig({
  plugins: [vue(), publicAssets('user')],
  server: {
    host: '127.0.0.1', port: 5173, strictPort: true,
    proxy: { '/api': 'http://127.0.0.1:8081' }
  },
  preview: { proxy: { '/api': 'http://127.0.0.1:8081' } }
});
