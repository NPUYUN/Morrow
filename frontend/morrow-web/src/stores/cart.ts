import { ref } from 'vue'
import { defineStore } from 'pinia'
import { shopApi, type Cart } from '../api/shop'
import { tokenKey } from '../lib/site'

export function cartBadgeLabel(count: number | undefined) {
  if (!Number.isSafeInteger(count) || !count || Number(count) < 0) return ''
  return Number(count) > 99 ? '99+' : String(count)
}

export const useCart = defineStore('cart', () => {
  const count = ref<number>()
  let generation = 0

  function clear() {
    generation++
    count.value = undefined
  }

  function set(cart: Cart) {
    generation++
    const token = sessionStorage.getItem(tokenKey)
    if (!token) {
      clear()
      return
    }
    count.value = cart.shopCarts
      .flatMap((shop) => shop.shopCartItem)
      .reduce((total, item) => total + item.count, 0)
  }

  async function refresh() {
    const current = ++generation
    const token = sessionStorage.getItem(tokenKey)
    if (!token) {
      count.value = undefined
      return
    }
    try {
      const cart = await shopApi.cart()
      if (generation === current && sessionStorage.getItem(tokenKey) === token)
        count.value = cart.shopCarts
          .flatMap((shop) => shop.shopCartItem)
          .reduce((total, item) => total + item.count, 0)
    } catch {
      if (generation === current && sessionStorage.getItem(tokenKey) === token)
        count.value = undefined
    }
  }

  return { count, set, clear, refresh }
})
