import { defineConfig, devices } from '@playwright/test'

// Reuse the three new management flows without starting all six site variants.
export default defineConfig({
  testDir: './tests/sites',
  testMatch: '**/management.spec.ts',
  grep: /merchant inspection uploads|merchant reply sends|merchant refund UNKNOWN/,
  workers: 1,
  reporter: process.env.CI ? 'github' : 'list',
  outputDir: './test-results/smoke',
  use: {
    ...devices['Desktop Chrome'],
    baseURL: 'http://127.0.0.1:5281',
    trace: 'retain-on-failure',
    launchOptions: process.env.PLAYWRIGHT_EXECUTABLE_PATH
      ? { executablePath: process.env.PLAYWRIGHT_EXECUTABLE_PATH }
      : undefined,
  },
  projects: [{ name: 'merchant-production' }],
  webServer: {
    command: 'pnpm --dir ../morrow-merchant preview',
    url: 'http://127.0.0.1:5281',
    reuseExistingServer: false,
    env: { MORROW_API_TARGET: 'http://127.0.0.1:1' },
  },
})
