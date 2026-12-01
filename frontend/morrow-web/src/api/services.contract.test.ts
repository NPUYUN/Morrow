import { beforeEach, describe, expect, it, vi } from 'vitest'
import { request } from './client'
import { serviceApi } from './services'

vi.mock('./client', async () => {
  const actual = await vi.importActual<typeof import('./client')>('./client')
  return { ...actual, request: vi.fn() }
})

describe('consumer service contract adapters', () => {
  beforeEach(() => vi.mocked(request).mockReset())

  it('reads the frozen eligibility route and preserves an unknown deadline as null', async () => {
    const response = {
      orderId: '9001',
      items: [],
      refundableFreightFee: 0,
      deadline: null,
      serverTime: '2026-12-01T02:00:00Z',
      version: 3,
    }
    vi.mocked(request).mockResolvedValue(response)

    await expect(serviceApi.eligibility('9001')).resolves.toEqual(response)
    expect(request).toHaveBeenCalledWith(
      'GET',
      '/mall4cloud_order/a/orders/9001/aftersale-eligibility',
    )
  })
})
