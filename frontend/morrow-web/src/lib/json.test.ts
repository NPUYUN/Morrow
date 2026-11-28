import { expect, it } from 'vitest'
import { parseResponse } from './json'
it('preserves Leaf identifiers without rounding and leaves integer cents numeric', () => {
  expect(parseResponse('{"spuId":9223372036854775807,"priceFee":2990}')).toEqual({
    spuId: '9223372036854775807',
    priceFee: 2990,
  })
})
it('rejects duplicate JSON keys and prototype injection', () => {
  expect(() => parseResponse('{"data":1,"data":2}')).toThrow()
  expect(() => parseResponse('{"__proto__":{"x":1}}')).toThrow()
})
