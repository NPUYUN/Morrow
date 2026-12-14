import { platformResources } from './schema'
import { describe, expect, it } from 'vitest'
import { merchantAction, csvText, validateResource } from './resource-ux'
import type { Resource } from './schema'
describe('merchant operations', () => {
  it('only allows shipping paid orders and exposes the next aftersale step', () => {
    for (const status of ['待付款', '待收货', '已完成', '已关闭'])
      expect(merchantAction('orders', { id: '1', status })).toBe('')
    expect(merchantAction('orders', { id: '1', status: '待发货' })).toBe('发货')
    expect(merchantAction('aftersales', { id: '1', status: '待验收' })).toBe('验收')
    expect(merchantAction('products', { id: '1', status: '待审核' })).toBe('')
  })
  it('rejects incomplete shipping and invalid campaign dates', () => {
    const schema = { key: 'activities', fields: [] } as unknown as Resource
    expect(validateResource(schema, {}, '发货')).toContain('承运商')
    expect(
      validateResource(schema, { carrier: '圆通速递', tracking: 'YD202611290001' }, '发货'),
    ).toBe('')
    expect(
      validateResource(schema, {
        product: '耳机',
        discount: 199,
        start: '2026-12-02',
        expiry: '2026-12-01',
      }),
    ).toContain('结束日期')
  })
  it('exports quoted CSV without allowing spreadsheet formulas', () => {
    const text = csvText(
      [{ key: 'name', label: '名称' }],
      [
        { id: '1', name: '=HYPERLINK("x")' },
        { id: '2', name: '含,逗号\n换行' },
      ],
    )
    expect(text).toContain('"\'=HYPERLINK(""x"")"')
    expect(text).toContain('"含,逗号\n换行"')
  })
})

it('platform activity validates its visible fields without a merchant-only price', () => {
  const schema = platformResources.find((r) => r.key === 'activities')!
  expect(
    validateResource(schema, {
      name: '通勤活动',
      product: '耳机',
      start: '2026-11-30',
      expiry: '2026-12-15',
      status: '启用',
    }),
  ).toBe('')
  expect(
    validateResource(schema, {
      name: '通勤活动',
      product: '耳机',
      start: '2026-12-15',
      expiry: '2026-11-30',
      status: '启用',
    }),
  ).toContain('结束日期')
})
