import { defineConfig, devices } from '@playwright/test'
export default defineConfig({
  testDir: './tests/management',
  fullyParallel: true,
  workers: 2,
  reporter: process.env.CI ? 'github' : 'list',
  outputDir: 'test-results/management',
  use: {
    ...devices['Desktop Chrome'],
    trace: 'retain-on-failure',
    launchOptions: process.env.PLAYWRIGHT_EXECUTABLE_PATH
      ? { executablePath: process.env.PLAYWRIGHT_EXECUTABLE_PATH }
      : undefined,
  },
  projects: [
    {
      name: 'merchant',
      testMatch: /merchant\.spec\.ts$/,
      use: { baseURL: 'http://127.0.0.1:5201' },
    },
    {
      name: 'platform',
      testMatch: /platform\.spec\.ts$/,
      use: { baseURL: 'http://127.0.0.1:5202' },
    },
  ],
  webServer: [
    {
      command: 'pnpm --dir ../morrow-merchant dev --port 5201 --strictPort',
      url: 'http://127.0.0.1:5201',
      reuseExistingServer: false,
      env: { MORROW_API_TARGET: 'http://127.0.0.1:1' },
    },
    {
      command: 'pnpm --dir ../morrow-platform dev --port 5202 --strictPort',
      url: 'http://127.0.0.1:5202',
      reuseExistingServer: false,
      env: { MORROW_API_TARGET: 'http://127.0.0.1:1' },
    },
  ],
})
