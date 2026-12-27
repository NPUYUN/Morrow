import { defineConfig } from '@playwright/test'
import base from './playwright.config'

export default defineConfig({
  ...base,
  outputDir: './test-results/address-regression/run',
  use: { ...base.use, baseURL: 'http://127.0.0.1:5179' },
  webServer: process.env.MORROW_ADDRESS_EXTERNAL_SERVER
    ? undefined
    : {
        command: 'node node_modules/vite/bin/vite.js --host 127.0.0.1 --port 5179 --strictPort',
        url: 'http://127.0.0.1:5179',
        reuseExistingServer: false,
      },
})
