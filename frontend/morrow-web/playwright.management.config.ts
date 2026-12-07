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
      use: { baseURL: 'http://127.0.0.1:5181' },
    },
    {
      name: 'platform',
      testMatch: /platform\.spec\.ts$/,
      use: { baseURL: 'http://127.0.0.1:5182' },
    },
  ],
  webServer: [
    {
      command: 'pnpm --dir ../morrow-merchant dev',
      url: 'http://127.0.0.1:5181',
      reuseExistingServer: !process.env.CI,
    },
    {
      command: 'pnpm --dir ../morrow-platform dev',
      url: 'http://127.0.0.1:5182',
      reuseExistingServer: !process.env.CI,
    },
  ],
})
