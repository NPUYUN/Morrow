import { defineConfig, devices } from '@playwright/test'
const roles = ['consumer', 'merchant', 'platform'] as const
const productionBasePort = Number(process.env.MORROW_SITES_TEST_BASE_PORT || 5280)
const prototypeBasePort = Number(process.env.MORROW_SITES_TEST_PROTOTYPE_BASE_PORT || 5190)
const productionOnly = process.env.MORROW_SITES_TEST_PRODUCTION_ONLY === '1'
export default defineConfig({
  testDir: './tests/sites',
  outputDir: process.env.MORROW_SITES_TEST_OUTPUT_DIR || './test-results/sites',
  fullyParallel: true,
  workers: 2,
  reporter: process.env.CI ? 'github' : 'list',
  use: {
    ...devices['Desktop Chrome'],
    viewport: { width: 1440, height: 900 },
    trace: 'retain-on-failure',
    launchOptions: process.env.PLAYWRIGHT_EXECUTABLE_PATH
      ? { executablePath: process.env.PLAYWRIGHT_EXECUTABLE_PATH }
      : undefined,
  },
  projects: roles.flatMap((role, index) => [
    {
      name: role + '-production',
      testMatch:
        role === 'merchant'
          ? ['**/production.spec.ts', '**/merchant.spec.ts', '**/management.spec.ts']
          : role === 'platform'
            ? ['**/production.spec.ts', '**/management.spec.ts']
            : '**/production.spec.ts',
      use: { baseURL: `http://127.0.0.1:${productionBasePort + index}` },
    },
    {
      name: role + '-prototype',
      testMatch:
        role === 'consumer'
          ? [
              '**/prototype.spec.ts',
              '**/consumer-ux.spec.ts',
              '**/audit.spec.ts',
              '**/followup.spec.ts',
            ]
          : role === 'merchant'
            ? [
                '**/prototype.spec.ts',
                '**/merchant-ux.spec.ts',
                '**/audit.spec.ts',
                '**/followup.spec.ts',
              ]
            : ['**/prototype.spec.ts', '**/audit.spec.ts', '**/followup.spec.ts'],
      use: { baseURL: `http://127.0.0.1:${prototypeBasePort + index}` },
    },
  ]),
  webServer: roles.flatMap((role, index) => {
    const production = {
      command: `node node_modules/vite/bin/vite.js preview --port ${productionBasePort + index} --strictPort --host 127.0.0.1`,
      cwd: `../morrow-${role}`,
      url: `http://127.0.0.1:${productionBasePort + index}`,
      reuseExistingServer: false,
      env: { MORROW_API_TARGET: 'http://127.0.0.1:1' },
    }
    const prototype = {
      command: `node node_modules/vite/bin/vite.js preview --mode prototype --outDir dist-prototype --port ${prototypeBasePort + index} --strictPort --host 127.0.0.1`,
      cwd: `../morrow-${role}`,
      url: `http://127.0.0.1:${prototypeBasePort + index}`,
      reuseExistingServer: false,
    }
    return productionOnly ? [production] : [production, prototype]
  }),
})
