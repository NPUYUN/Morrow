import { expect, test, type Page } from '@playwright/test'
import type { Quote, QuoteInput, QuoteRecoveryStatus } from '../../src/api/trade'
import { fixtures, success } from './fixtures'

async function checkoutFixtures(page: Page) {
  await fixtures(page)
  await page.addInitScript(() => sessionStorage.setItem('morrow.accessToken', 'test-session'))
  const quotes: QuoteInput[] = []
  const submissions: { quoteId: string; key: string }[] = []
  let recovery: QuoteRecoveryStatus = 'VALID'
  let lastQuote: Quote
  await page.route('**/api/mall4cloud_user/user_addr/list', (route) =>
    route.fulfill({
      status: 200,
      json: success([
        {
          addrId: '501',
          consignee: '演示收件人甲',
          mobile: '19900000001',
          province: '陕西省',
          city: '西安市',
          area: '长安区',
          addr: '演示地址甲',
          isDefault: 1,
        },
        {
          addrId: '502',
          consignee: '演示收件人乙',
          mobile: '19900000002',
          province: '陕西省',
          city: '西安市',
          area: '雁塔区',
          addr: '演示地址乙',
          isDefault: 0,
        },
      ]),
    }),
  )
  await page.route('**/api/mall4cloud_order/a/checkout/**', async (route) => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/quote')) {
      quotes.push(route.request().postDataJSON() as QuoteInput)
      const fees = { goodsFee: 5980, discountFee: 0, pointsFee: 0, freightFee: 0, payableFee: 5980 }
      lastQuote = {
        ...fees,
        quoteId: `quote-${quotes.length}`,
        createdAt: '2026-11-29T02:00:00Z',
        expiresAt: '2026-11-29T02:05:00Z',
        serverTime: '2026-11-29T02:00:00Z',
        availableCoupons: [],
        availablePoints: 0,
        pointsUsed: 0,
        allocations: [{ shopId: '1', ...fees }],
        replacementOf: null,
        shops: [
          {
            shopId: '1',
            shopName: '生活用品店',
            ...fees,
            items: [
              {
                skuId: '201',
                name: '轻量保温杯',
                skuName: '米白色',
                count: 2,
                unitPriceFee: 2990,
                itemTotalFee: 5980,
                imgUrl: '',
              },
            ],
          },
        ],
      }
      await route.fulfill({ status: 200, json: success(lastQuote) })
    } else if (path.endsWith('/submit')) {
      submissions.push({
        quoteId: route.request().postDataJSON().quoteId,
        key: route.request().headers()['idempotency-key'],
      })
      await route.abort('failed')
    } else if (path.includes('/quotes/')) {
      await route.fulfill({
        status: 200,
        json: success({
          quote: recovery === 'VALID' ? lastQuote : null,
          status: recovery,
          trade: null,
        }),
      })
    } else throw new Error(`Unexpected checkout test request ${path}`)
  })
  return {
    quotes,
    submissions,
    setRecovery: (value: QuoteRecoveryStatus) => {
      recovery = value
    },
  }
}

test('checkout invalidates changed input and sends complete ordinary/VAT invoice fields', async ({
  page,
}) => {
  const api = await checkoutFixtures(page)
  await page.goto('/checkout')
  await page.getByRole('button', { name: '获取报价', exact: true }).click()
  await expect(page.getByRole('button', { name: '提交本次报价', exact: true })).toBeVisible()

  await page.getByRole('radio').nth(1).check()
  await expect(page.getByRole('button', { name: '提交本次报价', exact: true })).toBeHidden()
  await page.getByLabel('发票类型').selectOption('ORDINARY')
  await page.getByLabel('发票抬头', { exact: true }).fill('演示企业')
  await page.getByLabel('纳税人识别号', { exact: true }).fill('EXAMPLE123456789')
  await page.getByRole('button', { name: '获取报价', exact: true }).click()
  await expect.poll(() => api.quotes.length).toBe(2)
  expect(api.quotes[1]).toMatchObject({
    addressId: '502',
    invoice: { type: 'ORDINARY', title: '演示企业', taxNumber: 'EXAMPLE123456789' },
  })
  await expect(page.getByRole('button', { name: '提交本次报价', exact: true })).toBeVisible()

  await page.getByLabel('发票类型').selectOption('VAT')
  await expect(page.getByRole('button', { name: '提交本次报价', exact: true })).toBeHidden()
  await page.getByLabel('开户银行', { exact: true }).fill('演示银行')
  await page.getByLabel('银行账户', { exact: true }).fill('000123456')
  await page.getByLabel('企业地址', { exact: true }).fill('演示注册地址')
  await page.getByLabel('企业电话', { exact: true }).fill('01000000000')
  await page.getByRole('button', { name: '获取报价', exact: true }).click()
  await expect.poll(() => api.quotes.length).toBe(3)
  expect(api.quotes[2].invoice).toEqual({
    type: 'VAT',
    title: '演示企业',
    taxNumber: 'EXAMPLE123456789',
    bankName: '演示银行',
    bankAccount: '000123456',
    companyAddress: '演示注册地址',
    companyPhone: '01000000000',
  })
})

test('unknown submission freezes new quotes and input, survives reload and retries the same key', async ({
  page,
}) => {
  const api = await checkoutFixtures(page)
  await page.goto('/checkout')
  await page.getByRole('radio').nth(1).check()
  await page.getByRole('button', { name: '获取报价', exact: true }).click()
  await page.getByRole('button', { name: '提交本次报价', exact: true }).click()
  await expect(page.getByRole('button', { name: '重试原提交', exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '获取报价', exact: true })).toBeDisabled()
  await expect(page.getByRole('radio').nth(1)).toBeDisabled()
  await expect(page.getByLabel('发票类型')).toBeDisabled()
  await expect(page.getByLabel('平台券实例ID', { exact: true })).toBeDisabled()
  expect(api.quotes).toHaveLength(1)
  expect(api.submissions).toHaveLength(1)

  await page.reload()
  await expect(page.getByRole('button', { name: '重试原提交', exact: true })).toBeEnabled()
  await expect(page.getByRole('button', { name: '获取报价', exact: true })).toBeDisabled()
  await expect(page.getByRole('radio').nth(1)).toBeChecked()
  await expect(page.getByRole('radio').nth(1)).toBeDisabled()
  await page.getByRole('button', { name: '重试原提交', exact: true }).click()
  await expect.poll(() => api.submissions.length).toBe(2)
  expect(api.submissions[1]).toEqual(api.submissions[0])
  expect(api.quotes).toHaveLength(1)

  api.setRecovery('REJECTED')
  await page.getByRole('button', { name: '查询同一报价状态', exact: true }).click()
  await expect(page.getByRole('button', { name: '获取报价', exact: true })).toBeEnabled()
  await expect(page.getByRole('radio').nth(1)).toBeEnabled()
  expect(
    await page.evaluate(() => sessionStorage.getItem('morrow.checkout.pendingSubmission')),
  ).toBeNull()
  await page.getByRole('button', { name: '获取报价', exact: true }).click()
  await expect.poll(() => api.quotes.length).toBe(2)
})
