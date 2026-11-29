import { describe, expect, it } from 'vitest'
import {
  ApiError,
  apiErrorFrom,
  mayStartCorrectedIntent,
  operationState,
  requiresSameIntentRecovery,
} from './client'

describe('v1 API error handling', () => {
  it('keeps HTTP status, code, message, field errors, and rejection state', () => {
    const body = {
      code: 'OUT_OF_STOCK',
      msg: '库存不足',
      requestId: 'REQ_1',
      details: {
        fieldErrors: [{ field: 'count', message: '超过可售数量' }],
        relatedIds: ['9910001'],
        retryable: false,
        operationState: 'REJECTED',
      },
    }
    const error = apiErrorFrom(409, body)
    expect(error).toMatchObject({
      status: 409,
      code: 'OUT_OF_STOCK',
      message: '库存不足',
      requestId: 'REQ_1',
    })
    expect(error.details.fieldErrors?.[0].field).toBe('count')
    expect(mayStartCorrectedIntent(error)).toBe(true)
    expect(requiresSameIntentRecovery(error)).toBe(false)
  })

  it.each(['UNKNOWN', 'PROCESSING'] as const)('requires same-intent recovery for %s', (state) => {
    const error = apiErrorFrom(503, {
      code: 'SERVICE_UNAVAILABLE',
      msg: '结果待查询',
      details: { operationState: state, retryable: true },
    })
    expect(operationState(error)).toBe(state)
    expect(requiresSameIntentRecovery(error)).toBe(true)
    expect(mayStartCorrectedIntent(error)).toBe(false)
  })

  it('treats legacy A00005 as uncertain even before services emit the v1 details block', () => {
    const error = apiErrorFrom(200, { code: 'A00005', msg: '服务错误' })
    expect(error.details.operationState).toBe('UNKNOWN')
  })

  it('does not claim a definite rejection for a missing network response', () => {
    const error = apiErrorFrom(0, null)
    expect(error).toBeInstanceOf(ApiError)
    expect(error.details.operationState).toBe('UNKNOWN')
  })
})
