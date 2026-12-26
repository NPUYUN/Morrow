import { defineConfig, devices } from '@playwright/test'
const roles = ['consumer', 'merchant', 'platform'] as const
export default defineConfig({
  testDir: './tests/sites',
  outputDir: './test-results/sites',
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
      use: { baseURL: `http://127.0.0.1:${5280 + index}` },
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
      use: { baseURL: `http://127.0.0.1:${5190 + index}` },
    },
  ]),
  webServer: roles.flatMap((role, index) => [
    {
      command: `pnpm --dir ../morrow-${role} preview`,
      url: `http://127.0.0.1:${5280 + index}`,
      reuseExistingServer: false,
      env: { MORROW_API_TARGET: 'http://127.0.0.1:1' },
    },
    {
      command: `pnpm --dir ../morrow-${role} preview:prototype`,
      url: `http://127.0.0.1:${5190 + index}`,
      reuseExistingServer: false,
    },
  ]),
})
