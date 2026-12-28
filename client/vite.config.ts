import { defineConfig } from 'vite';
import { VitePWA } from 'vite-plugin-pwa';

export default defineConfig({
  base: '/app/',
  resolve: {
    extensions: ['.ts', '.mts', '.mjs', '.js', '.json'],
    dedupe: ['lit', 'katex', 'jsxgraph', 'asciimath2tex'],
  },
  server: {
    port: 9000,
    open: '/app/',
    proxy: {
      '/server': {
        target: 'http://localhost:8080',
      },
      '/snappy': {
        target: 'http://localhost:8090',
      },
    },
  },
  preview: {
    port: 9000,
    open: '/app/',
  },
  build: {
    outDir: 'dist',
    emptyOutDir: true,
    sourcemap: false,
    target: 'es2022',
  },
  plugins: [
    VitePWA({
      strategies: 'generateSW',
      registerType: 'prompt',
      injectRegister: 'inline',
      filename: 'sw.js',
      manifest: false,
      workbox: {
        globPatterns: ['**/*.{html,js,css,png,svg,ico,woff2}'],
        navigateFallback: '/app/index.html',
        navigateFallbackDenylist: [/geogebra\.html/, /^\/server\//, /^\/snappy\//],
        cleanupOutdatedCaches: true,
        runtimeCaching: [
          {
            urlPattern: /data/,
            handler: 'StaleWhileRevalidate',
            options: {
              cacheName: 'data',
              broadcastUpdate: {
                channelName: 'data',
                options: {},
              },
            },
          },
          {
            urlPattern: /tests/,
            handler: 'StaleWhileRevalidate',
            options: {
              cacheName: 'tests',
              broadcastUpdate: {
                channelName: 'tests',
                options: {},
              },
            },
          },
          {
            urlPattern: /subjects/,
            handler: 'StaleWhileRevalidate',
            options: {
              cacheName: 'subjects',
            },
          },
        ],
      },
    }),
  ],
});
