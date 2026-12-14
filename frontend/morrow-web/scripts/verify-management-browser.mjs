import { chromium, expect } from '@playwright/test'
import { existsSync, writeFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { loadEnv } from 'vite'

// Only the explicit local TEST runner supplies these isolated credentials and journal paths.
const fixture = JSON.parse(process.env.MORROW_MANAGEMENT_UI || '{}')
const report = { result: 'RUNNING', checks: [], fixtureOnly: true, realGateway: true }
let browser,
  phase = 'preflight'
const check = (name, passed) => {
  report.checks.push({ name, passed: Boolean(passed) })
  if (!passed) throw new Error('Check failed')
}
try {
  for (const role of ['consumer', 'merchant', 'platform']) {
    const env = loadEnv(
      'development',
      fileURLToPath(new URL(`../../morrow-${role}/`, import.meta.url)),
      '',
    )
    check(
      `${role} uses the local test gateway`,
      (env.MORROW_API_TARGET || 'http://127.0.0.1:8000') === 'http://127.0.0.1:8000' &&
        (env.VITE_API_BASE_URL || '/api') === '/api',
    )
  }
  check(
    'isolated local fixture',
    ['approve', 'inspect', 'audit', 'reply', 'return-address', 'consumer-refund'].includes(
      fixture.phase,
    ) &&
      /^\d+$/.test(fixture.id) &&
      Boolean(fixture.password) &&
      (fixture.phase === 'consumer-refund'
        ? /^199/.test(fixture.username)
        : /^after_[a-f0-9]{8}(_p)?$/.test(fixture.username)),
  )
  if (fixture.capture && existsSync(fixture.capture))
    throw new Error('Read retained intent before resuming')
  browser = await chromium.launch({
    executablePath: process.env.PLAYWRIGHT_EXECUTABLE_PATH || undefined,
  })
  const page = await browser.newPage({ viewport: { width: 1440, height: 1000 } })
  // Persist the exact business intent before forwarding; never save login payloads or headers.
  if (fixture.capture)
    await page.route(
      (url) => url.pathname === '/api' + fixture.path,
      async (route) => {
        const request = route.request()
        if (request.method() === fixture.method) {
          if (existsSync(fixture.capture)) return route.abort()
          const body = request.postDataJSON(),
            key = request.headers()['idempotency-key'] || null
          writeFileSync(
            fixture.capture,
            JSON.stringify({ body, key, path: fixture.path, method: fixture.method }),
            { flag: 'wx' },
          )
        }
        await route.continue()
      },
    )
  phase = 'login'
  const port = fixture.phase === 'consumer-refund' ? 5180 : fixture.phase === 'audit' ? 5182 : 5181
  const path =
    fixture.phase === 'return-address'
      ? '/return-address'
      : fixture.phase === 'consumer-refund'
        ? `/aftersales/${fixture.id}`
        : ['audit', 'reply'].includes(fixture.phase)
          ? `/reviews/${fixture.id}`
          : `/aftersales/${fixture.id}`
  await page.goto(`http://127.0.0.1:${port}/login?redirect=${encodeURIComponent(path)}`)
  await page
    .getByLabel(port === 5180 ? '手机号' : '登录账号', { exact: true })
    .fill(fixture.username)
  await page.getByLabel('密码', { exact: true }).fill(fixture.password)
  await page.getByRole('button', { name: '登录', exact: true }).click()
  phase = fixture.phase
  if (phase === 'return-address') {
    await page.getByRole('button', { name: '编辑退货地址', exact: true }).click()
    await expect(page.getByRole('combobox', { name: '区县', exact: true })).toHaveValue('610116')
    await expect(page.getByLabel('详细地址', { exact: true })).toHaveValue('校内合成退货接收处')
    await page.getByRole('button', { name: '保存退货地址', exact: true }).click()
    await expect(page.getByText('处理结果已更新。', { exact: true })).toBeVisible()
    check('real return address read and versioned save', existsSync(fixture.capture))
  } else if (phase === 'consumer-refund') {
    const result = page.getByRole('region', { name: '退款结果', exact: true })
    await expect(result.getByText('退款成功', { exact: true })).toBeVisible()
    await expect(result).toContainText((fixture.amountFee / 100).toFixed(2))
    check('consumer displays authoritative partial refund success', true)
  } else {
    if (phase === 'approve' || phase === 'audit') {
      await page
        .getByLabel('审核说明（选填）', { exact: true })
        .fill(phase === 'audit' ? '合成测试' : '合成退款验收')
      await page
        .getByRole('button', { name: phase === 'audit' ? '提交评价审核' : '提交审核', exact: true })
        .click()
    } else if (phase === 'inspect') {
      await page.getByLabel('确认本次售后所列商品均已收到', { exact: true }).check()
      await page.getByLabel(`明细${fixture.orderItemId}可再售数量`, { exact: true }).fill('1')
      await page.getByLabel('验货备注（选填）', { exact: true }).fill('合成完好退货')
      await page.getByRole('button', { name: '确认验货并提交退款处理', exact: true }).click()
    } else {
      await page.getByLabel('回复内容', { exact: true }).fill('合成测试回复')
      await page.getByRole('button', { name: '发布回复', exact: true }).click()
    }
    await expect(page.getByRole('dialog')).toBeVisible()
    check('write waits for explicit confirmation', !existsSync(fixture.capture))
    await page.getByRole('dialog').getByRole('button', { name: '确认提交', exact: true }).click()
    await expect(page.getByText('处理结果已更新。', { exact: true })).toBeVisible()
    check('real management write returned and refreshed', existsSync(fixture.capture))
    if (phase === 'reply')
      await expect(page.getByText('合成测试回复', { exact: true })).toBeVisible()
    else
      await expect(
        page.getByRole('heading', {
          name:
            phase === 'audit'
              ? '已通过'
              : phase === 'inspect'
                ? '退款处理中'
                : fixture.returning
                  ? '等待买家寄回'
                  : '退款处理中',
          exact: true,
        }),
      ).toBeVisible()
  }
  phase = 'logout'
  await page.getByRole('button', { name: '退出登录', exact: true }).click()
  await expect(
    page.getByRole(port === 5180 ? 'link' : 'button', { name: '登录', exact: true }).first(),
  ).toBeVisible()
  check('fixture browser session logged out', true)
  report.result = 'PASS'
} catch (error) {
  report.result = 'FAILED'
  report.phase = phase
  report.failure = error?.name || 'Error'
  process.exitCode = 1
} finally {
  await browser?.close()
}
// Do not print credentials, tokens, request keys, full addresses or raw browser errors.
console.log(JSON.stringify(report))
