import assert from 'node:assert/strict'

export async function ready(page) {
  assert(page, 'Page was not opened')
  for (let attempt = 0; attempt < 60; attempt++) {
    const data = await page.data()
    if (!data.loading && !data.busy) {
      assert(!data.error, 'Page reported an error')
      return data
    }
    await page.waitFor(200)
  }
  throw new Error('Page did not finish loading')
}

// Only the offline view has cart lines. Remote buy-now quotes are requested
// explicitly and never pass through the submit/retry/recover actions.
export async function checkCheckout(page, skuId, requireQuote = false) {
  const data = await ready(page)
  if (data.remoteMode === false) {
    assert(!requireQuote, 'Real quote requires remote mode')
    assert(
      data.lines?.length === 1 && data.lines[0].skuId === skuId && data.lines[0].count === 1,
      'Offline preview does not match the selected SKU',
    )
    return { mode: 'prototype', state: 'PREVIEW', quote: 'NOT_RUN' }
  }
  assert(data.remoteMode === true, 'Unexpected checkout mode')
  assert(!data.pending, 'Pending order exists. Smoke will not recover or retry it.')
  if (data.loginRequired) {
    assert(!data.quote && !data.enabled, 'Guest checkout must be disabled')
    await page.waitFor('.empty-title')
    const title = await page.$('.empty-title')
    assert((await title?.text()) === '登录后结算', 'Expected a checkout login prompt')
    assert(!requireQuote, 'Sign in with a test account before requesting a quote')
    return { mode: 'remote', state: 'LOGIN_REQUIRED', quote: 'NOT_RUN' }
  }
  assert(data.enabled && data.choices?.[data.addressIndex]?.usable, 'A usable address is required')
  assert(!data.quote, 'Expected a fresh checkout without a previous quote')
  await page.callMethod('requestQuote')
  const result = await ready(page)
  const quote = result.quote
  assert(!result.pending && !result.loginRequired && quote?.id, 'No current quote')
  const line = quote.shops?.[0]?.items?.[0]
  assert(
    quote.shops?.length === 1 &&
      quote.shops[0].items?.length === 1 &&
      line?.id === skuId &&
      line.count === 1,
    'Quote does not match the selected SKU',
  )
  assert(/^¥[0-9]+\.[0-9]{2}$/.test(quote.fees?.payable), 'Missing quoted payable amount')
  await page.waitFor('.checkout-fees .price')
  const price = await page.$('.checkout-fees .price')
  assert((await price?.text()) === quote.fees.payable, 'Displayed payable differs from the quote')
  return { mode: 'remote', state: 'QUOTED', quote: 'PASS' }
}
