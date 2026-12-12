import { defineConfig } from '@playwright/test'
const roles = ['consumer', 'merchant', 'platform'] as const
const matrix = [
  { name: 'chrome-1440', channel: 'chrome', width: 1440, height: 900 },
  { name: 'edge-1280', channel: 'msedge', width: 1280, height: 800 },
  { name: 'chrome-390', channel: 'chrome', width: 390, height: 844 },
  { name: 'edge-360', channel: 'msedge', width: 360, height: 800 },
]
export default defineConfig({
  testDir: './tests/sites',
  testMatch: '**/production.spec.ts',
  workers: 1,
  outputDir: '../../infra/local/.runtime/ui-regression',
  reporter: [['json', { outputFile: '../../infra/local/.runtime/ui-regression-results.json' }]],
  use: { trace: 'retain-on-failure' },
  projects: roles.flatMap((role, index) =>
    matrix.map((view) => ({
      name: role + '-' + view.name,
      use: {
        baseURL: `http://127.0.0.1:${5180 + index}`,
        channel: view.channel,
        viewport: { width: view.width, height: view.height },
      },
    })),
  ),
})
