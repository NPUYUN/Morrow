import { expect, it } from 'vitest'
import { ambiguousResult, ApiError } from './client'

it.each(['NETWORK', '500', 'A00005', 'INVALID_RESPONSE', '409', 'UNRECOGNIZED'])(
  'keeps %s results ambiguous',
  (code) => expect(ambiguousResult(new ApiError('failure', code))).toBe(true),
)
it.each(['QUOTE_EXPIRED', 'OUT_OF_STOCK', 'PAYMENT_CHANNEL_UNAVAILABLE', '401', 'A00004'])(
  'allows recovery after explicit %s rejection',
  (code) => expect(ambiguousResult(new ApiError('rejected', code))).toBe(false),
)
