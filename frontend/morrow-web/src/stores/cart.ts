import { ref } from 'vue'
import { defineStore } from 'pinia'
import { shopApi, type Cart } from '../api/shop'
import { tokenKey } from '../lib/site'

export const useCart = defineStore('cart', () => {
  const count = ref<number>()
  let generation = 0
  function set(cart: Cart) {
    generation++
    count.value = cart.shopCarts
      .flatMap((shop) => shop.shopCartItem)
      .reduce((n, item) => n + item.count, 0)
  }
  function clear() {
    generation++
    count.value = undefined
  }
  async function refresh() {
    const current = ++generation
    const token = sessionStorage.getItem(tokenKey)
    if (!token) {
      clear()
      return
    }
    try {
      const cart = await shopApi.cart()
      if (generation === current && sessionStorage.getItem(tokenKey) === token) set(cart)
    } catch {
      if (generation === current) count.value = undefined
    }
  }
  return { count, set, clear, refresh }
})
