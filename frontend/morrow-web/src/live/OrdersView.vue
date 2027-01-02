<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import 'element-plus/es/components/message-box/style/css'
import { ApiError, errorMessage, operationState } from '../api/client'
import { tradeApi, type Order } from '../api/trade'
import {
  actualPaidTotal,
  displayTime,
  hasOrderAction,
  idempotencyKey,
  markIntentState,
  orderStatus,
} from '../lib/trade'
import { money } from '../lib/money'
import { siteStorageKey } from '../lib/site'
import ProductImage from '../components/ProductImage.vue'
import { Shop } from '../consumer/icons'
import PageState from '../components/PageState.vue'
import { useSession } from '../stores/session'
import { orderGoodsAmount } from '../lib/order-snapshots'

const route = useRoute(),
  router = useRouter(),
  session = useSession()
const list = ref<Order[]>([]),
  pages = ref(0),
  loading = ref(true),
  busy = ref(false),
  error = ref(''),
  actionMessage = ref(''),
  keyword = ref('')
const tabs = [
  { value: '', label: '全部订单' },
  { value: '1', label: '待付款' },
  { value: '2', label: '待发货' },
  { value: '3', label: '待收货' },
  { value: '5', label: '已完成' },
  { value: '6', label: '已关闭' },
]
let controller: AbortController | undefined
let disposed = false
let confirming = false
let contextVersion = 0
const context = () => `${session.sessionId}:${route.fullPath}:${contextVersion}`
const isCurrent = (value: string) => !disposed && value === context()
const page = () => Math.max(1, Math.floor(Number(route.query.page) || 1))
const touchLayout = window.matchMedia('(max-width: 1024px), (pointer: coarse)')
const compact = ref(touchLayout.matches)
const feed = computed(() => compact.value && page() === 1)
const loadedPage = ref(1)
const appending = ref(false)
const appendError = ref('')
const nextBatch = ref<HTMLElement>()
const dialogHost = ref<HTMLElement>()
const queryText = (value: unknown): string | undefined => {
  if (typeof value === 'string') return value
  if (Array.isArray(value) && typeof value[0] === 'string') return value[0]
  return undefined
}
const receiptKey = (id: string) => siteStorageKey(`receipt.unknown.${id}`)
const receiptUnknown = (item: Order) => sessionStorage.getItem(receiptKey(item.orderId)) === '1'
const cards = computed(() =>
  list.value.map((order) => ({ order, goodsAmount: orderGoodsAmount(order) })),
)

function requestPage(pageNum: number, signal: AbortSignal) {
  return tradeApi.orders(
    {
      pageNum,
      pageSize: 10,
      status: queryText(route.query.status),
      spuName: queryText(route.query.keyword),
    },
    signal,
  )
}

async function load(append = false) {
  controller?.abort()
  const current = new AbortController()
  controller = current
  const owner = context()
  const target = append ? loadedPage.value + 1 : page()
  appending.value = append
  appendError.value = ''
  if (!append) {
    loading.value = true
    error.value = ''
  }
  if (!session.loggedIn) {
    list.value = []
    loading.value = false
    appending.value = false
    return
  }
  try {
    const response = await requestPage(target, current.signal)
    if (!current.signal.aborted && isCurrent(owner)) {
      const rows = response.list || []
      if (append && response.pageNum !== target) throw new Error('订单页码已变化，请重新加载。')
      // A shifting page boundary must not duplicate an order or its mutation controls.
      if (append) {
        const seen = new Set(list.value.map((order) => order.orderId))
        for (const order of rows) {
          if (!seen.has(order.orderId)) list.value.push(order)
          seen.add(order.orderId)
        }
      } else list.value = rows
      loadedPage.value = target
      pages.value = response.pages || 0
      for (const order of list.value)
        if (!hasOrderAction(order, 'CONFIRM_RECEIPT'))
          sessionStorage.removeItem(receiptKey(order.orderId))
    }
  } catch (reason) {
    if (!current.signal.aborted && isCurrent(owner)) {
      if (append) appendError.value = errorMessage(reason)
      else error.value = errorMessage(reason)
    }
  } finally {
    if (!current.signal.aborted && isCurrent(owner)) {
      loading.value = false
      appending.value = false
    }
  }
}
function appendOrders() {
  if (
    !feed.value ||
    loading.value ||
    appending.value ||
    busy.value ||
    loadedPage.value >= pages.value
  )
    return
  void load(true)
}
function updateLayout() {
  compact.value = touchLayout.matches
  if (!compact.value && page() === 1 && (appending.value || loadedPage.value > 1)) void load()
}
window.addEventListener('resize', updateLayout)
watch(nextBatch, (node, _, onCleanup) => {
  if (!node) return
  if (typeof IntersectionObserver !== 'function') {
    // Older WebViews must see a new downward scroll before requesting another page.
    let previousY = window.scrollY
    const scroll = () => {
      const down = window.scrollY > previousY
      previousY = window.scrollY
      if (!down || appendError.value || node !== nextBatch.value) return
      const rect = node.getBoundingClientRect()
      if (rect.top < window.innerHeight && rect.bottom > 0) appendOrders()
    }
    window.addEventListener('scroll', scroll, { passive: true })
    onCleanup(() => window.removeEventListener('scroll', scroll))
    return
  }
  const observer = new IntersectionObserver(([entry]) => {
    if (entry?.isIntersecting && entry.target === nextBatch.value && !appendError.value)
      appendOrders()
  })
  observer.observe(node)
  onCleanup(() => observer.disconnect())
})
function change(values: Record<string, string | undefined>) {
  router.push({ name: 'orders', query: { ...route.query, page: undefined, ...values } })
}

async function mutate(item: Order, action: 'cancel' | 'receipt' | 'delete') {
  if (busy.value) return
  const owner = context()
  busy.value = true
  confirming = true
  try {
    const prompts = {
      cancel: ['取消此未付款订单？', '取消订单'],
      receipt: ['确认已收到该订单的全部商品？', '确认收货'],
      delete: ['从我的订单中移除这条记录？交易和售后记录会继续保存。', '删除订单记录'],
    } as const
    const [prompt, title] = prompts[action]
    await ElMessageBox.confirm(prompt, title, {
      appendTo: dialogHost.value,
      confirmButtonText: action === 'delete' ? '删除' : '确认',
      cancelButtonText: '返回',
    })
  } catch {
    if (isCurrent(owner)) busy.value = false
    return
  } finally {
    if (isCurrent(owner)) confirming = false
  }
  if (!isCurrent(owner)) return
  actionMessage.value = ''
  const scope = `order-${action}-${item.orderId}`
  try {
    if (action === 'delete') {
      await tradeApi.deleteOrderRecord(item.orderId, item.version)
      if (!isCurrent(owner)) return
      list.value = list.value.filter((order) => order.orderId !== item.orderId)
      actionMessage.value = '订单记录已删除。'
      await load()
      if (isCurrent(owner) && !error.value && page() > Math.max(pages.value, 1)) {
        const lastPage = Math.max(pages.value, 1)
        await router.replace({
          name: 'orders',
          query: { ...route.query, page: lastPage > 1 ? String(lastPage) : undefined },
        })
      }
      return
    }
    if (action === 'cancel') {
      const input = { version: item.version, reason: '消费者取消未付款订单' }
      const key = idempotencyKey(scope, input)
      markIntentState(scope, 'PROCESSING')
      await tradeApi.cancel(item.orderId, input, key)
      if (!isCurrent(owner)) return
      markIntentState(scope, 'COMPLETED')
    } else {
      const updated = await tradeApi.receipt(item.orderId, { version: item.version })
      if (!isCurrent(owner)) return
      if (
        !updated ||
        updated.orderId !== item.orderId ||
        updated.status !== 5 ||
        !Number.isSafeInteger(updated.version) ||
        updated.version <= item.version ||
        !Array.isArray(updated.orderItems) ||
        !Array.isArray(updated.availableActions)
      )
        throw new ApiError('收货结果暂未确认，请查询订单状态。', 'INVALID_RESPONSE', 502)
      list.value = list.value.map((row) => (row.orderId === item.orderId ? updated : row))
      sessionStorage.removeItem(receiptKey(item.orderId))
    }
    if (action === 'cancel') await load()
  } catch (reason) {
    if (!isCurrent(owner)) return
    if (action !== 'delete') markIntentState(scope, operationState(reason) || 'UNKNOWN')
    if (
      action === 'receipt' &&
      (operationState(reason) === 'UNKNOWN' || operationState(reason) === 'PROCESSING')
    )
      sessionStorage.setItem(receiptKey(item.orderId), '1')
    else if (action === 'receipt') sessionStorage.removeItem(receiptKey(item.orderId))
    actionMessage.value =
      operationState(reason) === 'UNKNOWN' || operationState(reason) === 'PROCESSING'
        ? `${errorMessage(reason)} 正在刷新订单状态；请先查询，不要重复确认。`
        : errorMessage(reason)
    await load()
  } finally {
    if (isCurrent(owner)) busy.value = false
  }
}

watch(
  () => [route.fullPath, session.sessionId],
  () => {
    contextVersion++
    if (confirming) {
      ElMessageBox.close()
      confirming = false
    }
    busy.value = false
    list.value = []
    actionMessage.value = ''
    keyword.value = String(route.query.keyword || '')
    load()
  },
  { immediate: true },
)
onUnmounted(() => {
  disposed = true
  window.removeEventListener('resize', updateLayout)
  controller?.abort()
  if (confirming) ElMessageBox.close()
})
</script>

<template>
  <Teleport to="body"><div ref="dialogHost" class="order-dialogs"></div></Teleport>
  <div class="results-heading">
    <h1>我的订单</h1>
    <RouterLink to="/account/reviews" class="button">我的评价</RouterLink>
    <form class="order-search" @submit.prevent="change({ keyword: keyword.trim() || undefined })">
      <label class="sr-only" for="order-keyword">搜索订单商品</label
      ><input
        id="order-keyword"
        v-model="keyword"
        enterkeyhint="search"
        maxlength="100"
        placeholder="输入商品名称"
      /><button class="button" type="submit">搜索订单</button>
    </form>
  </div>
  <nav class="order-tabs" aria-label="订单状态">
    <button
      v-for="tab in tabs"
      :key="tab.value"
      :class="{ selected: String(route.query.status || '') === tab.value }"
      :aria-pressed="String(route.query.status || '') === tab.value"
      @click="change({ status: tab.value || undefined })"
    >
      {{ tab.label }}
    </button>
  </nav>
  <p v-if="actionMessage" class="payment-note" role="status">{{ actionMessage }}</p>
  <div v-if="loading" class="detail-loading" role="status">正在加载订单…</div>
  <PageState v-else-if="error" title="订单暂时无法加载" :message="error" error @retry="load" />
  <PageState v-else-if="!list.length" title="暂无相关订单"
    ><RouterLink to="/" class="button">去逛逛</RouterLink></PageState
  >
  <template v-else>
    <div class="purchase-labels" aria-hidden="true">
      <span>商品信息</span><span>单价与数量</span><span>订单金额</span><span>操作</span>
    </div>
    <article
      v-for="{ order, goodsAmount } in cards"
      :key="order.orderId"
      class="order-card cx-order-card"
    >
      <header>
        <strong
          ><Shop class="small-store" /><RouterLink
            v-if="order.shopId"
            :to="'/shops/' + order.shopId"
            >{{ order.shopName }} ›</RouterLink
          ><template v-else>{{ order.shopName }}</template></strong
        ><span>{{ displayTime(order.createTime) }}</span
        ><span class="order-number">订单号 {{ order.orderId }}</span
        ><strong
          class="order-state"
          :class="{ settled: order.status === 5 || order.status === 6 }"
          >{{ orderStatus(order.status) }}</strong
        >
      </header>
      <div class="purchase-body">
        <p v-if="compact && order.orderItems.length > 1" class="swipe-hint">
          共 {{ order.orderItems.length }} 款商品，左右滑动查看
        </p>
        <div
          class="purchase-goods"
          :class="{ 'swipe-goods': compact && order.orderItems.length > 1 }"
          :role="compact && order.orderItems.length > 1 ? 'region' : undefined"
          :aria-label="
            compact && order.orderItems.length > 1 ? `订单 ${order.orderId} 商品` : undefined
          "
        >
          <div v-for="item in order.orderItems" :key="item.orderItemId" class="trade-item">
            <RouterLink :to="`/products/${item.spuId}`"
              ><ProductImage :src="item.pic" :alt="item.spuName"
            /></RouterLink>
            <div>
              <h2>
                <RouterLink :to="'/products/' + item.spuId">{{ item.spuName }}</RouterLink>
              </h2>
              <p>{{ item.skuName }}</p>
              <p
                v-if="item.refundableFee === null || item.refundableQuantity === null"
                class="muted"
              >
                {{ item.afterSaleUnavailableReason || '该明细的可退金额或数量暂不可用。' }}
              </p>
            </div>
            <span>{{ money(item.price) }} × {{ item.count }}</span>
            <nav class="product-extra-actions">
              <RouterLink
                v-if="
                  hasOrderAction(order, 'APPLY_AFTERSALE') &&
                  item.refundableFee != null &&
                  item.refundableFee >= 0 &&
                  item.refundableQuantity != null &&
                  item.refundableQuantity > 0
                "
                :to="`/aftersales/apply/${encodeURIComponent(order.orderId)}?item=${encodeURIComponent(item.orderItemId)}`"
                class="button"
                >申请此明细售后</RouterLink
              >
              <RouterLink
                v-if="hasOrderAction(order, 'REVIEW') && item.reviewable === true"
                :to="`/orders/${encodeURIComponent(order.orderId)}/review?item=${encodeURIComponent(item.orderItemId)}`"
                class="button"
                >评价此商品</RouterLink
              >
            </nav>
          </div>
        </div>
        <div class="purchase-price">
          <div class="order-amounts">
            <span v-if="goodsAmount !== null"
              >商品金额 <strong>{{ money(goodsAmount) }}</strong></span
            ><span v-else class="muted" title="订单明细不完整，暂不能可靠汇总商品金额。"
              >商品金额暂不可用</span
            ><span v-if="actualPaidTotal(order.actualTotal) !== null"
              >实付金额
              <strong class="price">{{ money(actualPaidTotal(order.actualTotal)!) }}</strong></span
            ><span
              v-else
              class="muted"
              :title="
                order.actualTotalUnavailableReason || order.paymentUnavailableReason || undefined
              "
              >实付金额暂不可用</span
            >
          </div>
          <p
            v-if="order.actualTotalUnavailableReason || order.paymentUnavailableReason"
            class="muted"
          >
            {{ order.actualTotalUnavailableReason || order.paymentUnavailableReason }}
          </p>
        </div>
        <footer class="order-actions">
          <RouterLink
            v-if="hasOrderAction(order, 'PAY') && order.paymentGroupId"
            :to="`/payment/${encodeURIComponent(order.paymentGroupId)}`"
            class="button primary"
            >继续付款</RouterLink
          >
          <button
            v-else-if="hasOrderAction(order, 'PAY')"
            class="button"
            disabled
            :title="order.paymentUnavailableReason || '暂未取得支付单信息，请刷新订单状态。'"
          >
            支付单信息暂缺
          </button>
          <button
            v-if="hasOrderAction(order, 'CANCEL_UNPAID')"
            class="button"
            :disabled="busy"
            @click="mutate(order, 'cancel')"
          >
            取消订单
          </button>
          <button
            v-if="hasOrderAction(order, 'CONFIRM_RECEIPT') && !receiptUnknown(order)"
            class="button primary"
            :disabled="busy"
            @click="mutate(order, 'receipt')"
          >
            确认收货
          </button>
          <button
            v-else-if="hasOrderAction(order, 'CONFIRM_RECEIPT')"
            class="button"
            disabled
            title="收货请求已发出但结果未知；请查询订单状态，不要重复操作。"
          >
            收货结果待核对
          </button>
          <button
            v-if="hasOrderAction(order, 'DELETE_RECORD')"
            class="button"
            :disabled="busy"
            @click="mutate(order, 'delete')"
          >
            删除订单记录
          </button>
          <RouterLink
            v-if="hasOrderAction(order, 'CANCEL_PAID')"
            :to="`/orders/${encodeURIComponent(order.orderId)}`"
            class="button primary"
          >
            前往详情取消并退款
          </RouterLink>
          <RouterLink
            v-if="order.status === 2 && hasOrderAction(order, 'CHANGE_ADDRESS')"
            :to="`/orders/${encodeURIComponent(order.orderId)}`"
            class="button"
            >前往详情修改收货地址</RouterLink
          >
          <RouterLink :to="`/orders/${encodeURIComponent(order.orderId)}`" class="button"
            >订单详情</RouterLink
          >
          <RouterLink
            v-if="hasOrderAction(order, 'APPEND_REVIEW')"
            to="/account/reviews"
            class="button"
            >查看与追加评价</RouterLink
          >
          <RouterLink
            v-if="hasOrderAction(order, 'VIEW_LOGISTICS')"
            :to="`/orders/${encodeURIComponent(order.orderId)}/logistics`"
            class="button"
            >查看物流</RouterLink
          >
        </footer>
      </div>
    </article>
    <div v-if="feed && pages > 1" class="order-more">
      <p v-if="appending" role="status">正在加载更多订单…</p>
      <template v-else-if="loadedPage < pages">
        <p v-if="appendError" role="alert">{{ appendError }}</p>
        <button ref="nextBatch" class="button" :disabled="busy" @click="appendOrders">
          {{ appendError ? '重试加载更多订单' : '加载更多订单' }}
        </button>
      </template>
      <p v-else role="status">已显示全部订单</p>
    </div>
    <nav v-else-if="pages > 1" class="pagination" aria-label="订单分页">
      <button class="button" :disabled="page() <= 1" @click="change({ page: String(page() - 1) })">
        上一页</button
      ><span>{{ page() }} / {{ pages }}</span
      ><button
        class="button"
        :disabled="page() >= pages"
        @click="change({ page: String(page() + 1) })"
      >
        下一页
      </button>
    </nav>
  </template>
</template>

<style scoped>
.order-more {
  text-align: center;
  padding: 12px 0;
  color: var(--muted);
}
.swipe-hint {
  padding: 10px 12px 0;
  font-size: 13px;
  color: var(--muted);
}
.purchase-body .purchase-goods.swipe-goods {
  display: grid;
  grid-auto-flow: column;
  grid-auto-columns: min(92%, 360px);
  gap: 12px;
  overflow-x: auto;
  overscroll-behavior-inline: contain;
  scroll-snap-type: x proximity;
  scroll-padding-inline: 12px;
}
.purchase-body .swipe-goods .trade-item {
  scroll-snap-align: start;
  grid-template-columns: 64px minmax(0, 1fr);
  align-content: start;
  overflow-wrap: anywhere;
}
.purchase-body .swipe-goods .trade-item > span {
  grid-column: 2;
}
.purchase-body .swipe-goods .trade-item > nav {
  grid-column: 1 / -1;
}
@media (max-width: 1024px), (pointer: coarse) {
  .cx-orders-page .order-search input {
    font-size: 16px;
    scroll-margin-block: 88px;
  }
  .cx-orders-page .results-heading .button,
  .cx-orders-page .order-tabs button,
  .cx-orders-page .purchase-body .order-actions .button,
  .cx-orders-page .purchase-account .purchase-body .trade-item .product-extra-actions .button,
  .cx-orders-page .order-more .button {
    min-height: 44px;
    scroll-margin-block: 84px;
  }
  .order-card .order-actions {
    flex-wrap: wrap;
  }
  .order-dialogs :deep(.el-message-box button) {
    min-height: 44px;
    min-width: 44px;
  }
}
@media (max-width: 540px) {
  .route-surface.cx-orders-page .order-tabs[aria-label] {
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 2px 6px;
  }
}
</style>
