import {defineConfig} from 'vite';
import react from '@vitejs/plugin-react';
export default defineConfig({
  plugins: [react()],
  server: {proxy: {'/api': 'http://localhost:8080'}},
  // The locked optimizer stalls on this module graph. Minification remains enabled.
  // Revisit tree shaking after an optimizer upgrade and regression check.
  build: {rollupOptions: {treeshake: false}},
});
