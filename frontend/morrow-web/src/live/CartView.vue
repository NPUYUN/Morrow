<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElInputNumber, ElMessageBox } from 'element-plus'
import 'element-plus/es/components/input-number/style/css'
import 'element-plus/es/components/message-box/style/css'
import { shopApi, type Cart, type CartItem } from '../api/shop'
import { errorMessage, operationState } from '../api/client'
import { money } from '../lib/money'
import ProductImage from '../components/ProductImage.vue'
import CartPromotionHints from '../components/CartPromotionHints.vue'
import PageState from '../components/PageState.vue'
import { useCart } from '../stores/cart'
import { useSession } from '../stores/session'
import { siteStorageKey } from '../lib/site'
import { readSessionId } from '../lib/session-credentials'
const cart = ref<Cart>({ shopCarts: [], totalMoney: 0 }),
  loading = ref(true),
  busy = ref(false),
  error = ref(''),
  actionError = ref('')
const router = useRouter()
const badge = useCart()
const session = useSession()
const undoItem = ref<CartItem>()
const undoChecked = ref(false)
const undoSeconds = ref(0)
let undoTimer: ReturnType<typeof setInterval> | undefined
let requestGeneration = 0
let undoToken = ''
let disposed = false
const items = computed(() => cart.value.shopCarts.flatMap((shop) => shop.shopCartItem))
const selected = computed(() => items.value.filter((item) => item.isChecked === 1))
const allChecked = computed(
  () => items.value.length > 0 && selected.value.length === items.value.length,
)
const checkoutBlocked = computed(
  () => !selected.value.length || selected.value.some((item) => item.available !== true),
)
async function load() {
  const generation = ++requestGeneration
  const token = readSessionId()
  loading.value = true
  error.value = ''
  try {
    const result = await shopApi.cart()
    if (generation === requestGeneration && readSessionId() === token) {
      cart.value = result
      badge.set(result)
      sessionStorage.removeItem(siteStorageKey('pendingCartUnknown'))
    }
  } catch (reason) {
    if (generation === requestGeneration && readSessionId() === token) {
      error.value = errorMessage(reason)
      badge.clear()
    }
  } finally {
    if (generation === requestGeneration) loading.value = false
  }
}
async function mutate(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  actionError.value = ''
  const token = readSessionId()
  const generation = ++requestGeneration
  try {
    await action()
    const result = await shopApi.cart()
    if (generation === requestGeneration && readSessionId() === token) {
      cart.value = result
      badge.set(result)
      sessionStorage.removeItem(siteStorageKey('pendingCartUnknown'))
    }
  } catch (reason) {
    if (generation === requestGeneration && readSessionId() === token) {
      actionError.value =
        operationState(reason) === 'UNKNOWN' || operationState(reason) === 'PROCESSING'
          ? `${errorMessage(reason)} 已刷新购物车状态，请核对数量后再决定下一步。`
          : errorMessage(reason)
      await load()
    }
  } finally {
    busy.value = false
  }
}
function check(rows: CartItem[], checked: boolean) {
  mutate(() =>
    shopApi.checkCart(
      rows.map((item) => ({ shopCartItemId: item.cartItemId, isChecked: checked ? 1 : 0 })),
    ),
  )
}
function count(item: CartItem, value: number | undefined) {
  if (!value || !Number.isInteger(value) || value < 1 || value === item.count) return
  // The upstream endpoint accepts a quantity delta, not an absolute quantity.
  mutate(() =>
    shopApi.changeCart({
      spuId: item.spuId,
      skuId: item.skuId,
      shopCartItemId: item.cartItemId,
      count: value - item.count,
    }),
  )
}
async function remove(rows: CartItem[], bulk = false) {
  if (rows.length === 1 && !bulk) {
    const item = rows[0]
    if (busy.value) return
    busy.value = true
    actionError.value = ''
    const token = readSessionId() || ''
    try {
      await shopApi.deleteCart([item.cartItemId])
      await load()
      if (readSessionId() === token) {
        undoItem.value = { ...item }
        undoChecked.value = item.isChecked === 1
        undoToken = token
        undoSeconds.value = 5
        if (undoTimer) clearInterval(undoTimer)
        undoTimer = setInterval(() => {
          undoSeconds.value--
          if (undoSeconds.value <= 0) clearUndo()
        }, 1000)
      }
    } catch (reason) {
      actionError.value = errorMessage(reason)
      await load()
    } finally {
      busy.value = false
    }
    return
  }
  try {
    await ElMessageBox.confirm(`删除选中的 ${rows.length} 件商品？`, '删除商品', {
      confirmButtonText: '删除',
      cancelButtonText: '保留',
      type: 'warning',
      customClass: 'cx-consumer-dialog',
    })
    await mutate(() => shopApi.deleteCart(rows.map((item) => item.cartItemId)))
  } catch {
    /* User cancelled the confirmation. */
  }
}
function clearUndo() {
  if (undoTimer) clearInterval(undoTimer)
  undoTimer = undefined
  undoItem.value = undefined
  undoSeconds.value = 0
}
async function undoDelete() {
  const item = undoItem.value
  if (!item || busy.value) return
  if (!undoToken || readSessionId() !== undoToken) {
    clearUndo()
    return
  }
  busy.value = true
  actionError.value = ''
  const token = undoToken
  const generation = ++requestGeneration
  const checked = undoChecked.value
  const current = () => !disposed && generation === requestGeneration && readSessionId() === token
  try {
    await shopApi.changeCart({ spuId: item.spuId, skuId: item.skuId, count: item.count })
    if (!current()) return
    const refreshed = await shopApi.cart()
    if (!current()) return
    const restored = refreshed.shopCarts
      .flatMap((shop) => shop.shopCartItem)
      .filter((row) => row.skuId === item.skuId)
      .at(-1)
    if (!restored) throw new Error('商品已恢復，但购物车未返回新条目，请刷新确认。')
    await shopApi.checkCart([{ shopCartItemId: restored.cartItemId, isChecked: checked ? 1 : 0 }])
    if (!current()) return
    const finalCart = await shopApi.cart()
    if (current()) {
      cart.value = finalCart
      badge.set(finalCart)
      clearUndo()
    }
  } catch (reason) {
    if (!current()) return
    actionError.value = `${errorMessage(reason)} 已按服务器购物车状态刷新。`
    clearUndo()
    await load()
  } finally {
    busy.value = false
  }
}
watch(
  () => session.sessionId,
  (token) => {
    requestGeneration++
    clearUndo()
    cart.value = { shopCarts: [], totalMoney: 0 }
    error.value = ''
    actionError.value = ''
    if (!token) badge.clear()
    else void load()
  },
)
onMounted(load)
onUnmounted(() => {
  disposed = true
  requestGeneration++
  clearUndo()
})
</script>
<template>
  <div class="results-heading">
    <h1>购物车</h1>
    <span v-if="!loading && !error"
      >{{ items.reduce((sum, item) => sum + item.count, 0) }} 件商品</span
    >
  </div>
  <div v-if="loading" class="detail-loading" role="status">正在加载购物车…</div>
  <PageState v-else-if="error" title="购物车暂时无法加载" :message="error" error @retry="load" />
  <PageState v-else-if="!items.length && !undoItem && !actionError" title="购物车还是空的"
    ><RouterLink to="/" class="button primary">去逛逛</RouterLink></PageState
  >
  <template v-else
    ><p v-if="actionError" class="field-error" role="alert">{{ actionError }}</p>
    <p v-if="!items.length" class="payment-note">购物车还是空的，请核对服务端购物车状态。</p>
    <div v-if="undoItem" class="undo-notice" role="status">
      <span
        >已删除 {{ undoItem.spuName }} × {{ undoItem.count }}，{{ undoSeconds }} 秒内可撤销</span
      >
      <button class="text-button" :disabled="busy" @click="undoDelete">撤销删除</button>
    </div>
    <CartPromotionHints :shops="cart.shopCarts" />
    <section v-for="shop in cart.shopCarts" :key="shop.shopId" class="cart-shop">
      <h2>
        <label class="check-label"
          ><input
            type="checkbox"
            :disabled="busy"
            :checked="shop.shopCartItem.every((item) => item.isChecked === 1)"
            @change="check(shop.shopCartItem, ($event.target as HTMLInputElement).checked)"
          />{{ shop.shopName }}</label
        >
      </h2>
      <div v-for="item in shop.shopCartItem" :key="item.cartItemId" class="cart-row">
        <input
          type="checkbox"
          :aria-label="`选择 ${item.spuName}`"
          :checked="item.isChecked === 1"
          :disabled="busy"
          @change="check([item], ($event.target as HTMLInputElement).checked)"
        /><RouterLink :to="`/products/${item.spuId}`" class="cart-product"
          ><ProductImage :src="item.imgUrl" :alt="item.spuName" />
          <div>
            <h3>{{ item.spuName }}</h3>
            <p>{{ item.skuName }}</p>
            <p v-if="item.available !== true" class="field-error">
              {{ item.unavailableReason || '当前商品状态未知' }}；可售库存
              {{ item.availableStock ?? '未知' }}
            </p>
          </div></RouterLink
        ><span>{{ money(item.skuPriceFee) }}</span
        ><ElInputNumber
          :model-value="item.count"
          :min="1"
          :max="999"
          :precision="0"
          :disabled="busy"
          :aria-label="`${item.spuName} 数量`"
          @change="(value) => count(item, value)"
        /><strong class="price">{{ money(item.totalAmount) }}</strong
        ><button class="text-button" :disabled="busy" @click="remove([item])">删除</button>
      </div>
    </section>
    <div class="cart-summary">
      <label class="check-label"
        ><input
          type="checkbox"
          :checked="allChecked"
          :disabled="busy"
          @change="check(items, ($event.target as HTMLInputElement).checked)"
        />全选</label
      ><button
        class="text-button"
        :disabled="busy || !selected.length"
        @click="remove(selected, true)"
      >
        删除所选</button
      ><span class="cart-total"
        >已选 {{ selected.reduce((sum, item) => sum + item.count, 0) }} 件
        <strong class="price">{{ money(cart.totalMoney) }}</strong></span
      ><button
        class="button primary"
        :disabled="busy || checkoutBlocked"
        @click="router.push('/checkout')"
      >
        去结算
      </button>
    </div>
    <p v-if="selected.some((item) => item.available !== true)" class="checkout-status">
      所选商品包含不可售或状态未知的条目，刷新商品状态后才能结算。
    </p></template
  >
</template>
