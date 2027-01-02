import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';
import { publicAssets } from '../../packages/ui/public-assets.js';
export default defineConfig({
  plugins: [vue(), publicAssets('admin')],
  server: {
    host: '127.0.0.1', port: 5174, strictPort: true,
    proxy: { '/api': 'http://127.0.0.1:8082' }
  },
  preview: { proxy: { '/api': 'http://127.0.0.1:8082' } }
});
