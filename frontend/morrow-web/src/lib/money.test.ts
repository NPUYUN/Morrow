import { describe, expect, it } from 'vitest'
import { money, toCents } from './money'
import { mediaUrl } from './media'

describe('integer-cent money boundary', () => {
  it.each([
    [0, '¥0.00'],
    [1, '¥0.01'],
    [10001, '¥100.01'],
    [123456, '¥1,234.56'],
  ])('formats %s cents', (input, expected) => expect(money(input as number)).toBe(expected))
  it.each([undefined, null, NaN, -1, 0.1, Number.MAX_SAFE_INTEGER + 1])(
    'does not invent a price for %s',
    (value) => expect(money(value)).toBe('—'),
  )
  it.each([
    ['0.01', 1],
    ['1.1', 110],
    ['0002.30', 230],
    [' 99 ', 9900],
  ])('parses %s exactly', (input, expected) => expect(toCents(String(input))).toBe(expected))
  it.each(['-1', '1.001', '1e2', 'Infinity', '', '.1', '999999999'])(
    'rejects invalid input %s',
    (input) => expect(toCents(input)).toBeUndefined(),
  )
})
describe('media URL trust boundary', () => {
  it.each(['javascript:alert(1)', 'data:image/svg+xml,x', '//elsewhere.example/x', 'file:///x'])(
    'rejects %s',
    (value) => expect(mediaUrl(value)).toBe(''),
  )
  it('allows http images and same-origin paths', () => {
    expect(mediaUrl('https://example.com/a.png')).toBe('https://example.com/a.png')
    expect(mediaUrl('a.png')).toBe('/a.png')
  })
})
