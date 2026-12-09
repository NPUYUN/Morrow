import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath, URL } from 'node:url'

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  return {
    plugins: [vue()],
    publicDir: fileURLToPath(new URL('../morrow-consumer/public', import.meta.url)),
    define: { __MORROW_SITE__: JSON.stringify('unified') },
    resolve: {
      alias: {
        '@prototype/toolbar': fileURLToPath(
          new URL(
            mode === 'prototype'
              ? './src/prototype/Toolbar.vue'
              : './src/lib/no-preview-component.ts',
            import.meta.url,
          ),
        ),
        '@prototype/directory-link': fileURLToPath(
          new URL(
            mode === 'prototype'
              ? './src/prototype/DirectoryLink.vue'
              : './src/lib/no-preview-component.ts',
            import.meta.url,
          ),
        ),
        '@site/routes': fileURLToPath(new URL('./src/sites/routes/unified.ts', import.meta.url)),
        '@site/resources': fileURLToPath(
          new URL('./src/sites/resources/unified.ts', import.meta.url),
        ),
        '@prototype/adapter': fileURLToPath(
          new URL(
            mode === 'prototype' ? './src/prototype/adapter.ts' : './src/lib/no-prototype.ts',
            import.meta.url,
          ),
        ),
      },
    },
    server: {
      port: 5173,
      strictPort: true,
      proxy: {
        '/api': {
          target: env.MORROW_API_TARGET || 'http://127.0.0.1:8000',
          changeOrigin: true,
          rewrite: (path) => path.replace(/^\/api/, ''),
        },
      },
    },
    build: { sourcemap: false },
  }
})
