<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { ElInputNumber, ElMessageBox } from 'element-plus'
import 'element-plus/es/components/input-number/style/css'
import 'element-plus/es/components/message-box/style/css'
import { shopApi, type Cart, type CartItem } from '../api/shop'
import { errorMessage, request } from '../api/client'
import { useSession } from '../stores/session'
import { useCart } from '../stores/cart'
import { money } from '../lib/money'
import ProductImage from '../components/ProductImage.vue'
import PageState from '../components/PageState.vue'
import ConsumerProductCard from '../components/ConsumerProductCard.vue'
import ConsumerSectionHeading from '../components/ConsumerSectionHeading.vue'

const recommend = ref<any[]>([])
const cartStore = useCart()
const removed = ref<CartItem>()
let undoTimer: ReturnType<typeof setTimeout> | undefined
onUnmounted(() => clearTimeout(undoTimer))
const cart = ref<Cart>({ shopCarts: [], totalMoney: 0 }),
  loading = ref(true),
  busy = ref(false),
  error = ref(''),
  actionError = ref('')
const items = computed(() => cart.value.shopCarts.flatMap((shop) => shop.shopCartItem))
const selected = computed(() => items.value.filter((item) => item.isChecked === 1))
const allChecked = computed(
  () => items.value.length > 0 && selected.value.length === items.value.length,
)
async function load() {
  loading.value = true
  error.value = ''
  try {
    cart.value = await shopApi.cart()
    cartStore.set(cart.value)
    return true
  } catch (reason) {
    error.value = errorMessage(reason)
  } finally {
    loading.value = false
  }
}
async function mutate(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  actionError.value = ''
  try {
    await action()
    cart.value = await shopApi.cart()
    cartStore.set(cart.value)
    return true
  } catch (reason) {
    actionError.value = errorMessage(reason)
    await load()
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
async function remove(rows: CartItem[]) {
  if (busy.value) return
  if (rows.length > 1) {
    try {
      await ElMessageBox.confirm(`删除选中的 ${rows.length} 件商品？`, '删除商品', {
        confirmButtonText: '删除',
        cancelButtonText: '保留',
        type: 'warning',
      })
    } catch {
      return
    }
  }
  removed.value = undefined
  clearTimeout(undoTimer)
  const snapshot = rows.length === 1 ? { ...rows[0] } : undefined
  if (await mutate(() => shopApi.deleteCart(rows.map((item) => item.cartItemId)))) {
    removed.value = snapshot
    undoTimer = setTimeout(() => {
      removed.value = undefined
    }, 5000)
  }
}
async function undo() {
  if (!removed.value || busy.value) return
  const item = removed.value
  removed.value = undefined
  clearTimeout(undoTimer)
  await mutate(async () => {
    await shopApi.changeCart({ spuId: item.spuId, skuId: item.skuId, count: item.count })
    const fresh = await shopApi.cart()
    const restored = fresh.shopCarts
      .flatMap((shop) => shop.shopCartItem)
      .find((row) => String(row.skuId) === String(item.skuId))
    if (restored)
      await shopApi.checkCart([{ shopCartItemId: restored.cartItemId, isChecked: item.isChecked }])
  })
}
onMounted(load)
type FreightHint = { shopId: string; status: string; basisFee: number; thresholdFee: number | null; differenceFee: number | null; freightFee: number | null }
const hints = ref<FreightHint[]>([])
const hintError = ref('')
const session = useSession()
let hintsRequest: AbortController | undefined
watch(() => [session.sessionId, ...selected.value.map(item => `${item.cartItemId}:${item.count}`)], async () => {
  hintsRequest?.abort()
  hints.value = []
  hintError.value = ''
  if (!session.sessionId || !selected.value.length) return
  const controller = new AbortController()
  hintsRequest = controller
  const owner = session.sessionId
  try {
    const result = await request<{ shops: FreightHint[] }>('POST', '/mall4cloud_order/a/cart/promotion-hints', {
      data: { cartItemIds: selected.value.map(item => String(item.cartItemId)) }, signal: controller.signal,
    })
    if (!controller.signal.aborted && session.sessionId === owner && Array.isArray(result?.shops)) hints.value = result.shops
  } catch {
    if (!controller.signal.aborted && session.sessionId === owner) hintError.value = '配送提示暂不可用'
  }
}, { immediate: true })
onUnmounted(() => hintsRequest?.abort())
onMounted(async () => {
  try {
    const result = await shopApi.search({ pageNum: 1, pageSize: 5 })
    recommend.value = (result.list || []).flatMap((group) => group.spus || []).slice(0, 5)
  } catch {
    recommend.value = []
  }
})
</script>
<template>
  <div class="results-heading">
    <h1>购物车</h1>
    <span v-if="!loading && !error">{{ items.length }} 件商品</span>
  </div>
  <p v-if="removed" class="undo-notice" role="status">
    已移除 {{ removed.spuName
    }}<button class="text-button" :disabled="busy" @click="undo">撤销删除</button>
  </p>
  <p v-if="actionError" class="field-error" role="alert">{{ actionError }}</p>
  <div v-if="loading" class="detail-loading" role="status">正在加载购物车…</div>
  <PageState v-else-if="error" title="购物车暂时无法加载" :message="error" error @retry="load" />
  <PageState v-else-if="!items.length" title="购物车还是空的"
    ><RouterLink to="/" class="button primary">去逛逛</RouterLink></PageState
  >
  <template v-else
    ><section v-for="shop in cart.shopCarts" :key="shop.shopId" class="cart-shop">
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
      <p v-for="hint in hints.filter(item => item.shopId === String(shop.shopId))" :key="hint.shopId" class="cx-cart-tip">
        <template v-if="hint.thresholdFee !== null && hint.differenceFee !== null && hint.differenceFee > 0">再买 {{ money(hint.differenceFee) }}，本店满 {{ money(hint.thresholdFee) }} 包邮；运费以收货地址为准。</template>
        <template v-else-if="hint.thresholdFee !== null && hint.differenceFee === 0">已达到本店包邮门槛。</template>
        <template v-else-if="hint.status === 'NOT_CONFIGURED'">本店配送规则尚未配置。</template>
        <template v-else-if="hint.status === 'SERVICE_UNAVAILABLE'">配送提示暂不可用。</template>
      </p>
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
          </div></RouterLink
        >
        <div class="cart-quantity">
          <ElInputNumber
            :model-value="item.count"
            :min="1"
            :max="999"
            :precision="0"
            :disabled="busy"
            :aria-label="`${item.spuName} 数量`"
            @change="(value) => count(item, value)"
          /><span v-if="item.count > 1" class="cart-unit-price"
            >单价 {{ money(item.skuPriceFee) }}</span
          >
        </div>
        <strong class="price">{{ money(item.totalAmount) }}</strong><button
          class="text-button"
          :disabled="busy"
          @click="remove([item])"
        >
          删除
        </button>
      </div>
    </section>
    <p v-if="hintError" role="status">{{ hintError }}</p>
    <div class="cart-summary">
      <label class="check-label"
        ><input
          type="checkbox"
          :checked="allChecked"
          :disabled="busy"
          @change="check(items, ($event.target as HTMLInputElement).checked)"
        />全选</label
      ><button class="text-button" :disabled="busy || !selected.length" @click="remove(selected)">
        删除所选</button
      ><span class="cart-total"
        >已选 {{ selected.length }} 件
        <strong class="price">{{ money(cart.totalMoney) }}</strong></span
      ><RouterLink
        to="/checkout"
        class="button primary"
        :class="{ disabled: busy || !selected.length }"
        :aria-disabled="busy || !selected.length"
        @click="
          (event) => {
            if (busy || !selected.length) event.preventDefault()
          }
        "
        >去结算</RouterLink
      >
    </div>
    <section v-if="recommend.length" class="cx-related">
      <ConsumerSectionHeading title="为你推荐" to="/search" action="全部商品" />
      <div class="product-grid">
        <ConsumerProductCard v-for="item in recommend" :key="item.spuId" :product="item" />
      </div>
    </section></template
  >
</template>
