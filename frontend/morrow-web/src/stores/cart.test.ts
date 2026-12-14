import { afterEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import type { Cart } from '../api/shop'
import { tokenKey } from '../lib/site'
import { cartBadgeLabel, useCart } from './cart'

vi.mock('../api/shop', () => ({ shopApi: { cart: vi.fn() } }))
import { shopApi } from '../api/shop'

function storage() {
  const values = new Map<string, string>()
  return {
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => values.set(key, value),
    removeItem: (key: string) => values.delete(key),
  }
}
function sample(counts: number[]): Cart {
  return {
    shopCarts: counts.map((count, index) => ({
      shopId: String(index + 1),
      shopName: `店铺${index + 1}`,
      shopCartItem: [{ count } as Cart['shopCarts'][number]['shopCartItem'][number]],
    })),
    totalMoney: 0,
  }
}

afterEach(() => {
  vi.resetAllMocks()
  vi.unstubAllGlobals()
})

describe('consumer cart badge', () => {
  it('sums item quantities and formats 99+', () => {
    vi.stubGlobal('sessionStorage', storage())
    setActivePinia(createPinia())
    const cart = useCart()
    sessionStorage.setItem(tokenKey, 'user-a')
    cart.set(sample([5, 97]))
    expect(cart.count).toBe(102)
    expect(cartBadgeLabel(cart.count)).toBe('99+')
    expect(cartBadgeLabel(99)).toBe('99')
    expect(cartBadgeLabel(undefined)).toBe('')
  })

  it('clears failures and ignores responses from a prior account', async () => {
    vi.stubGlobal('sessionStorage', storage())
    setActivePinia(createPinia())
    const cart = useCart()
    sessionStorage.setItem(tokenKey, 'user-a')
    vi.mocked(shopApi.cart).mockRejectedValueOnce(new Error('offline'))
    await cart.refresh()
    expect(cart.count).toBeUndefined()

    let resolve!: (value: Cart) => void
    vi.mocked(shopApi.cart).mockReturnValueOnce(new Promise((done) => (resolve = done)))
    const pending = cart.refresh()
    sessionStorage.setItem(tokenKey, 'user-b')
    cart.clear()
    resolve(sample([8]))
    await pending
    expect(cart.count).toBeUndefined()
  })
})
