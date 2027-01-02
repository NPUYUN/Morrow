<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { Search, Shop, Bag, Delete, ShoppingCart } from '../consumer/icons'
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
const dialogHost = ref<HTMLElement>()
const undoChecked = ref(false)
const undoSeconds = ref(0)
const countEditorRevision = ref(0)
const cartMutationUnknown = ref(
  sessionStorage.getItem(siteStorageKey('pendingCartUnknown')) === '1',
)
let undoTimer: ReturnType<typeof setInterval> | undefined
let requestGeneration = 0
let undoToken = ''
let disposed = false
const items = computed(() => cart.value.shopCarts.flatMap((shop) => shop.shopCartItem))
const selected = computed(() => items.value.filter((item) => item.isChecked === 1))
const cartQuery = ref('')
const query = computed(() => cartQuery.value.trim().toLowerCase())
const visibleShops = computed(() => {
  if (!query.value) return cart.value.shopCarts
  return cart.value.shopCarts
    .map((shop) => ({
      ...shop,
      shopCartItem: shop.shopCartItem.filter((item) =>
        [shop.shopName, item.spuName, item.skuName].some((name) =>
          name?.toLowerCase().includes(query.value),
        ),
      ),
    }))
    .filter((shop) => shop.shopCartItem.length)
})
const visibleItems = computed(() => visibleShops.value.flatMap((shop) => shop.shopCartItem))
const visibleSelection = computed(() => visibleItems.value.filter((item) => item.isChecked === 1))
const hiddenCount = computed(() => selected.value.length - visibleSelection.value.length)
const allChecked = computed(
  () =>
    visibleItems.value.length > 0 && visibleSelection.value.length === visibleItems.value.length,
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
      const recoveredUnknown = cartMutationUnknown.value
      cart.value = result
      badge.set(result)
      cartMutationUnknown.value = false
      sessionStorage.removeItem(siteStorageKey('pendingCartUnknown'))
      if (recoveredUnknown) actionError.value = ''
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
  if (cartMutationUnknown.value) {
    actionError.value = '上一项购物车操作结果尚未确认，请先重新读取购物车。'
    return
  }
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
      cartMutationUnknown.value = false
      sessionStorage.removeItem(siteStorageKey('pendingCartUnknown'))
    }
  } catch (reason) {
    if (!disposed && generation === requestGeneration && readSessionId() === token) {
      countEditorRevision.value++
      actionError.value =
        operationState(reason) === 'UNKNOWN' || operationState(reason) === 'PROCESSING'
          ? `${errorMessage(reason)} 已刷新购物车状态，请核对数量后再决定下一步。`
          : errorMessage(reason)
      await load()
    }
  } finally {
    if (!disposed && readSessionId() === token) busy.value = false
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
  if (value === undefined || !Number.isInteger(value) || value < 0 || value > 999) return
  if (value === item.count) return
  if (value === 0) {
    void deleteSingle(item, true)
    return
  }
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

function isCurrent(token: string | null, generation: number) {
  return !disposed && generation === requestGeneration && readSessionId() === token
}

function beginUndo(item: CartItem, token: string | null) {
  undoItem.value = { ...item }
  undoChecked.value = item.isChecked === 1
  undoToken = token || ''
  undoSeconds.value = 5
  if (undoTimer) clearInterval(undoTimer)
  undoTimer = setInterval(() => {
    undoSeconds.value--
    if (undoSeconds.value <= 0) clearUndo()
  }, 1000)
}

async function deleteSingle(item: CartItem, confirmZero = false) {
  if (busy.value || cartMutationUnknown.value) {
    if (cartMutationUnknown.value)
      actionError.value = '上一项购物车操作结果尚未确认，请先重新读取购物车。'
    return
  }
  busy.value = true
  actionError.value = ''
  const token = readSessionId()
  const generation = ++requestGeneration
  const current = () => isCurrent(token, generation)
  try {
    if (confirmZero) {
      try {
        await ElMessageBox.confirm(`将 ${item.spuName} 从购物车移除？`, '移除商品', {
          appendTo: dialogHost.value,
          confirmButtonText: '确认移除',
          cancelButtonText: '继续保留',
          type: 'warning',
          customClass: 'cx-consumer-dialog',
        })
      } catch {
        if (current()) countEditorRevision.value++
        return
      }
    }
    if (!current()) return

    const latest = items.value.find((row) => row.cartItemId === item.cartItemId)
    if (!latest || latest.count !== item.count) {
      countEditorRevision.value++
      const refreshed = await shopApi.cart()
      if (!current()) return
      cart.value = refreshed
      badge.set(refreshed)
      cartMutationUnknown.value = false
      sessionStorage.removeItem(siteStorageKey('pendingCartUnknown'))
      actionError.value = '商品数量已变化，已重新读取服务器购物车；请核对后再操作。'
      return
    }

    let actionFailure: unknown
    try {
      await shopApi.deleteCart([item.cartItemId])
    } catch (reason) {
      actionFailure = reason
    }
    if (!current()) return

    try {
      const refreshed = await shopApi.cart()
      if (!current()) return
      cart.value = refreshed
      badge.set(refreshed)
      cartMutationUnknown.value = false
      sessionStorage.removeItem(siteStorageKey('pendingCartUnknown'))
      const stillPresent = refreshed.shopCarts
        .flatMap((shop) => shop.shopCartItem)
        .some((row) => row.cartItemId === item.cartItemId)
      const uncertain =
        !actionFailure ||
        operationState(actionFailure) === 'UNKNOWN' ||
        operationState(actionFailure) === 'PROCESSING'
      if (!stillPresent) {
        if (uncertain) beginUndo(item, token)
        else actionError.value = errorMessage(actionFailure)
        return
      }

      if (uncertain) {
        cartMutationUnknown.value = true
        sessionStorage.setItem(siteStorageKey('pendingCartUnknown'), '1')
        actionError.value = '服务器仍返回该商品，删除结果尚未确认。请重新读取购物车后再操作。'
      } else {
        actionError.value = errorMessage(actionFailure)
      }
    } catch (refreshFailure) {
      if (!current()) return
      const uncertain =
        !actionFailure ||
        operationState(actionFailure) === 'UNKNOWN' ||
        operationState(actionFailure) === 'PROCESSING'
      if (uncertain) {
        cartMutationUnknown.value = true
        sessionStorage.setItem(siteStorageKey('pendingCartUnknown'), '1')
        actionError.value = `${errorMessage(actionFailure || refreshFailure)} 删除结果尚未确认，请重新读取购物车。`
      } else {
        actionError.value = `${errorMessage(actionFailure)} 购物车刷新失败，请重新读取确认。`
      }
    }
  } catch (reason) {
    if (current()) {
      actionError.value = errorMessage(reason)
      countEditorRevision.value++
    }
  } finally {
    if (readSessionId() === token) busy.value = false
  }
}

async function remove(rows: CartItem[], bulk = false) {
  if (rows.length === 1 && !bulk) {
    await deleteSingle(rows[0])
    return
  }
  try {
    await ElMessageBox.confirm(`删除选中的 ${rows.length} 件商品？`, '删除商品', {
      appendTo: dialogHost.value,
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
    if (!restored) throw new Error('商品已恢复，但购物车未返回新条目，请刷新确认。')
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
    if (current()) busy.value = false
    else if (readSessionId() !== token && undoToken === token) clearUndo()
  }
}
watch(
  () => session.sessionId,
  (token) => {
    if (dialogHost.value?.childElementCount) ElMessageBox.close()
    requestGeneration++
    busy.value = false
    cartMutationUnknown.value = false
    sessionStorage.removeItem(siteStorageKey('pendingCartUnknown'))
    clearUndo()
    cartQuery.value = ''
    cart.value = { shopCarts: [], totalMoney: 0 }
    error.value = ''
    actionError.value = ''
    if (!token) badge.clear()
    else void load()
  },
)
onMounted(load)
onBeforeUnmount(() => {
  if (dialogHost.value?.childElementCount) ElMessageBox.close()
})
onUnmounted(() => {
  disposed = true
  requestGeneration++
  clearUndo()
})
</script>
<template>
  <Teleport to="body"><div ref="dialogHost" class="cart-dialogs"></div></Teleport>
  <div class="results-heading">
    <h1 class="market-title"><ShoppingCart />购物车</h1>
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
    ><p v-if="actionError" class="field-error" role="alert">
      {{ actionError }}
      <button
        v-if="cartMutationUnknown"
        class="text-button"
        type="button"
        :disabled="loading || busy"
        @click="load"
      >
        重新读取购物车
      </button>
    </p>
    <p v-if="!items.length" class="payment-note">购物车还是空的，请核对服务端购物车状态。</p>
    <div v-if="undoItem" class="undo-notice" role="status">
      <span
        >已删除 {{ undoItem.spuName }} × {{ undoItem.count }}，{{ undoSeconds }} 秒内可撤销</span
      >
      <button class="text-button" :disabled="busy" @click="undoDelete">撤销删除</button>
    </div>
    <div class="basket-layout">
      <div class="basket-items">
        <div class="basket-tools" v-if="items.length">
          <strong aria-live="polite"
            >{{ query ? '搜索结果' : '全部商品' }} ({{ visibleItems.length }})</strong
          >
          <label class="basket-query">
            <Search aria-hidden="true" />
            <input
              type="search"
              v-model="cartQuery"
              maxlength="80"
              aria-label="搜索购物车内商品、规格或店铺"
              placeholder="搜索商品、规格或店铺"
              @keydown.esc="cartQuery = ''"
            />
          </label>
        </div>
        <div
          class="basket-empty"
          v-if="query && !visibleItems.length && items.length"
          role="status"
        >
          没有匹配的商品 <button class="text-button" @click="cartQuery = ''">查看全部商品</button>
        </div>
        <CartPromotionHints v-if="!query" :shops="cart.shopCarts" />
        <div class="cart-columns" v-if="visibleItems.length" aria-hidden="true">
          <span></span><span>商品信息</span><span>单价</span><span>数量</span><span>小计</span
          ><span>操作</span>
        </div>
        <section v-for="shop in visibleShops" :key="shop.shopId" class="cart-shop">
          <h2>
            <label class="check-label"
              ><input
                type="checkbox"
                :disabled="busy"
                :indeterminate="
                  shop.shopCartItem.some((i) => i.isChecked === 1) &&
                  shop.shopCartItem.some((i) => i.isChecked !== 1)
                "
                :checked="shop.shopCartItem.every((item) => item.isChecked === 1)"
                @change="check(shop.shopCartItem, ($event.target as HTMLInputElement).checked)"
              /><Shop class="small-store" />{{ shop.shopName }}</label
            >
            <RouterLink v-if="shop.shopId" :to="'/shops/' + shop.shopId" class="cart-store"
              >进店逛逛 ›</RouterLink
            >
          </h2>
          <div
            v-for="item in shop.shopCartItem"
            :key="item.cartItemId"
            class="cart-row"
            :class="{ picked: item.isChecked === 1 }"
          >
            <label class="cart-item-choice">
              <input
                type="checkbox"
                :aria-label="`选择 ${item.spuName}`"
                :checked="item.isChecked === 1"
                :disabled="busy"
                @change="check([item], ($event.target as HTMLInputElement).checked)"
              />
            </label>
            <RouterLink :to="`/products/${item.spuId}`" class="cart-product"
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
              :key="`${item.cartItemId}:${countEditorRevision}`"
              :model-value="item.count"
              :min="0"
              :max="999"
              :precision="0"
              inputmode="numeric"
              :disabled="busy"
              :aria-label="`${item.spuName} 数量`"
              @change="(value) => count(item, value)"
            /><strong class="price">{{ money(item.totalAmount) }}</strong
            ><button class="text-button" :disabled="busy" @click="remove([item])">
              <Delete class="basket-delete" />删除
            </button>
          </div>
        </section>
      </div>
      <aside class="cart-summary" v-if="items.length">
        <div class="basket-recap">
          <h2><Bag />结算明细</h2>
          <div v-if="selected.length" class="basket-photos">
            <ProductImage
              v-for="item in selected.slice(0, 4)"
              :key="item.cartItemId"
              :src="item.imgUrl"
              :alt="item.spuName"
            />
            <span v-if="selected.length > 4">+{{ selected.length - 4 }}</span>
          </div>
          <p v-else>勾选商品后即可结算</p>
        </div>
        <div v-if="hiddenCount" class="basket-hidden" role="status">
          另有 {{ hiddenCount }} 款已选商品未显示，合计包含这些商品。
          <button class="text-button" :disabled="busy" @click="cartQuery = ''">查看全部</button>
        </div>
        <label class="check-label"
          ><input
            type="checkbox"
            :indeterminate="!!visibleSelection.length && !allChecked"
            :checked="allChecked"
            :disabled="busy || !visibleItems.length"
            @change="check(visibleItems, ($event.target as HTMLInputElement).checked)"
          />{{ query ? '选中结果' : '全选' }}</label
        ><button
          class="text-button"
          :disabled="busy || !visibleSelection.length || !!hiddenCount"
          @click="remove(visibleSelection, true)"
        >
          删除所选</button
        ><span class="cart-total"
          >已选 {{ selected.reduce((sum, item) => sum + item.count, 0) }} 件
          <strong class="price" aria-live="polite">{{ money(cart.totalMoney) }}</strong></span
        ><button
          class="button primary"
          :disabled="busy || !!hiddenCount || checkoutBlocked"
          @click="router.push('/checkout')"
        >
          去结算
        </button>
      </aside>
    </div>
    <p v-if="selected.some((item) => item.available !== true)" class="checkout-status">
      所选商品包含不可售或状态未知的条目，刷新商品状态后才能结算。
    </p></template
  >
</template>

<style scoped>
.cart-item-choice {
  display: contents;
}
.basket-tools,
.basket-query,
.basket-hidden {
  display: flex;
  align-items: center;
  gap: 10px;
}
.basket-tools {
  justify-content: space-between;
  flex-wrap: wrap;
  margin: 0 0 14px;
}
.basket-tools strong {
  color: #de4200;
  font-size: 16px;
}
.basket-query {
  background: white;
  border: 1px solid #ddd;
  border-radius: 22px;
  padding: 0 14px;
  max-width: 100%;
  width: 310px;
  box-sizing: border-box;
}
.basket-query:focus-within {
  border-color: #ff5000;
}
.basket-query svg {
  width: 17px;
  color: #777;
  flex: none;
}
.basket-query input {
  font: inherit;
  font-size: 14px;
  min-width: 0;
  flex: 1;
  height: 38px;
  border: 0;
  outline: none;
  background: transparent;
}
.basket-empty {
  text-align: center;
  background: white;
  border-radius: 16px;
  padding: 48px 12px;
}
.cart-summary:has(.basket-hidden) {
  flex-wrap: wrap;
}
.basket-hidden {
  flex: 1 0 100%;
  grid-column: 1/-1;
  padding: 7px 10px;
  background: #fff5e9;
  font-size: 13px;
  color: #924000;
  border-radius: 8px;
  box-sizing: border-box;
  white-space: normal;
}
.basket-hidden button {
  flex: none;
}
@media (max-width: 600px) {
  .basket-tools {
    flex-direction: column-reverse;
    align-items: flex-start;
  }
  .basket-query {
    width: 100%;
  }
  .basket-hidden {
    font-size: 12px;
    line-height: 1.5;
  }
}
@media (max-width: 1024px), (pointer: coarse) {
  .cart-dialogs :deep(.el-message-box button) {
    min-height: 44px;
    min-width: 44px;
  }
  .basket-items .basket-query input,
  .basket-items :deep(.cx-freight-panel select),
  .cart-row :deep(.el-input-number .el-input__inner) {
    font-size: 16px;
    min-height: 44px;
    scroll-margin-block: 84px calc(190px + env(safe-area-inset-bottom));
  }
  .cart-item-choice {
    display: grid;
    place-items: center;
    width: 44px;
    height: 44px;
    justify-self: center;
  }
  .cart-shop .cart-store,
  .cart-shop .check-label,
  .basket-layout .cart-summary .check-label,
  .cx-cart-page .basket-layout .cart-summary > button,
  .cx-cart-page .basket-layout .cart-summary > .button.primary,
  .basket-layout .basket-items .cart-shop .cart-row > button,
  .basket-items :deep(.text-button) {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    min-height: 44px;
    min-width: 44px;
  }
  .cx-cart-page .basket-layout .cart-row .el-input-number {
    --el-input-height: 46px;
    width: 140px;
    height: 46px;
  }
  .cart-row :deep(.el-input-number .el-input__wrapper) {
    min-height: 46px;
    padding-inline: 45px;
  }
  .cart-row :deep(.el-input-number__increase),
  .cart-row :deep(.el-input-number__decrease) {
    width: 44px;
    height: 44px;
  }
  .basket-layout .basket-items:has(input:not([type='checkbox']):focus) + .cart-summary {
    position: static;
  }
}
@media (max-height: 480px) and (pointer: coarse) {
  .cx-task-page.cx-cart-page .basket-layout .cart-summary {
    position: static;
  }
}
</style>
