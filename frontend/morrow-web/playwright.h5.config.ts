import { defineConfig } from '@playwright/test'

const baseURL = 'http://127.0.0.1:5286'

export default defineConfig({
  testDir: './tests',
  metadata: { standaloneConsumer: true },
  testMatch: ['**/e2e/mobile-*.spec.ts', '**/h5/*.spec.ts'],
  outputDir: './test-results/h5',
  workers: 2,
  fullyParallel: true,
  use: {
    baseURL,
    isMobile: true,
    hasTouch: true,
    viewport: { width: 390, height: 844 },
    locale: 'zh-CN',
    trace: 'retain-on-failure',
  },
  webServer: {
    command: 'pnpm --dir ../morrow-consumer preview --port 5286 --strictPort',
    env: {
      MORROW_API_TARGET: 'http://127.0.0.1:1',
      MORROW_PUBLIC_MEDIA_TARGET: 'http://127.0.0.1:1',
    },
    url: baseURL,
    reuseExistingServer: false,
  },
  projects: [
    {
      name: 'mobile-chromium',
      use: {
        browserName: 'chromium',
        launchOptions: process.env.PLAYWRIGHT_EXECUTABLE_PATH
          ? { executablePath: process.env.PLAYWRIGHT_EXECUTABLE_PATH }
          : undefined,
      },
    },
    // Chromium's CDP touch-drag sequences have no Playwright WebKit equivalent.
    { name: 'mobile-webkit', use: { browserName: 'webkit' }, grepInvert: /@cdp/ },
  ],
})
