import { describe, expect, it } from 'vitest'
import { merchantSnapshotMatches } from './useMerchantContext'

describe('merchant request account guard', () => {
  it('rejects responses after account token, operation generation, or component lifetime changes', () => {
    const original = { token: 'account-one-token', generation: 4 }
    expect(merchantSnapshotMatches(original, 'account-one-token', 4, true)).toBe(true)
    expect(merchantSnapshotMatches(original, 'account-two-token', 5, true)).toBe(false)
    expect(merchantSnapshotMatches(original, 'account-one-token', 5, true)).toBe(false)
    expect(merchantSnapshotMatches(original, 'account-one-token', 4, false)).toBe(false)
  })
})
