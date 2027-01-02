import { defineConfig, loadEnv, type UserConfig } from 'vite'
import type { ProxyOptions } from 'vite'
import vue from '@vitejs/plugin-vue'
import legacy from '@vitejs/plugin-legacy'
import { resolve } from 'node:path'
import { fileURLToPath, URL } from 'node:url'
import { readFileSync } from 'node:fs'

type Site = 'consumer' | 'merchant' | 'platform'
const h5ConsumerRoot = resolve(fileURLToPath(new URL('../../morrow-consumer/', import.meta.url)))
export function createSiteConfig(site: Site, configUrl: string) {
  const root = fileURLToPath(new URL('.', configUrl))
  const shared = (path: string) => fileURLToPath(new URL('../' + path, import.meta.url))
  const offset = ['consumer', 'merchant', 'platform'].indexOf(site)
  const version = JSON.parse(readFileSync(new URL('./package.json', configUrl), 'utf8')).version
  return defineConfig(({ mode }) => {
    const env = loadEnv(mode, root, '')
    const prototype = mode === 'prototype'
    // Only anonymous reads of public ready objects. Never expose the storage service itself.
    const mediaProxy: Record<string, ProxyOptions> = {}
    const h5 = site === 'consumer' && !prototype && resolve(root) === h5ConsumerRoot
    if (h5) {
      mediaProxy[
        '^/mall4cloud/(?:morrow/ready/[0-9]+/[0-9]+/[0-9]+/[a-fA-F0-9-]{36}|morrow-demo/[a-f0-9]{24}\\.(?:jpg|jpeg|png|webp))$'
      ] = {
        target: env.MORROW_PUBLIC_MEDIA_TARGET || 'http://127.0.0.1:9000',
        changeOrigin: true,
        bypass(req, res) {
          if (req.method !== 'GET' && req.method !== 'HEAD') {
            if (res) res.statusCode = 405
            return false
          }
          delete req.headers.authorization
          delete req.headers.cookie
        },
      }
    }
    return {
      root,
      plugins: [
        vue(),
        h5 &&
          legacy({
            // Older Android installations need a browser with Proxy support (Vue 3).
            targets: ['iOS >= 11', 'Chrome >= 57'],
            modernPolyfills: true,
            additionalLegacyPolyfills: [
              'abortcontroller-polyfill/dist/abortcontroller-polyfill-only',
            ],
          }),
        {
          name: 'morrow-site-manifest',
          generateBundle() {
            this.emitFile({
              type: 'asset',
              fileName: 'site-manifest.json',
              source: JSON.stringify({ site, version, mode, prototype }, null, 2) + '\n',
            })
          },
        },
      ],
      define: { __MORROW_SITE__: JSON.stringify(site) },
      resolve: {
        dedupe: ['vue', 'vue-router', 'pinia'],
        alias: {
          '@site/routes': shared(`src/sites/routes/${site}.ts`),
          '@site/resources': shared(`src/sites/resources/${site}.ts`),
          '@prototype/adapter': shared(
            prototype ? 'src/prototype/adapter.ts' : 'src/lib/no-prototype.ts',
          ),
          '@prototype/toolbar': shared('src/lib/no-preview-component.ts'),
          '@prototype/directory-link': shared('src/lib/no-preview-component.ts'),
        },
      },
      server: {
        host: '127.0.0.1',
        port: (prototype ? 5190 : 5180) + offset,
        strictPort: true,
        fs: { allow: [shared('..')] },
        proxy: {
          ...mediaProxy,
          '/api': {
            target: env.MORROW_API_TARGET || 'http://127.0.0.1:8000',
            // Preserve the browser host and port for same-origin gateway checks.
            changeOrigin: false,
            rewrite: (path: string) => path.replace(/^\/api/, ''),
          },
        },
      },
      preview: {
        host: '127.0.0.1',
        port: (prototype ? 5190 : 5280) + offset,
        strictPort: true,
        proxy: {
          ...mediaProxy,
          '/api': {
            target: env.MORROW_API_TARGET || 'http://127.0.0.1:8000',
            // Preserve the browser host and port for same-origin gateway checks.
            changeOrigin: false,
            rewrite: (path: string) => path.replace(/^\/api/, ''),
          },
        },
      },
      build: { outDir: prototype ? 'dist-prototype' : 'dist', sourcemap: false, manifest: true },
    } satisfies UserConfig
  })
}
