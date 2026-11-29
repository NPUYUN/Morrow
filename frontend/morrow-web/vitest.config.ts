import { defineConfig } from 'vitest/config'
export default defineConfig({
  define: { __MORROW_SITE__: JSON.stringify('unified') },
  test: { include: ['src/**/*.test.ts'] },
})
