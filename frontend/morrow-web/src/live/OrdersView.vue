<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue'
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
const queryText = (value: unknown): string | undefined => {
  if (typeof value === 'string') return value
  if (Array.isArray(value) && typeof value[0] === 'string') return value[0]
  return undefined
}
const receiptKey = (id: string) => siteStorageKey(`receipt.unknown.${id}`)
const receiptUnknown = (item: Order) => sessionStorage.getItem(receiptKey(item.orderId)) === '1'

async function load() {
  controller?.abort()
  const current = new AbortController()
  controller = current
  const owner = context()
  loading.value = true
  error.value = ''
  if (!session.loggedIn) {
    list.value = []
    loading.value = false
    return
  }
  try {
    const response = await tradeApi.orders(
      {
        pageNum: page(),
        pageSize: 10,
        status: queryText(route.query.status),
        spuName: queryText(route.query.keyword),
      },
      current.signal,
    )
    if (!current.signal.aborted && isCurrent(owner)) {
      list.value = response.list || []
      pages.value = response.pages || 0
      for (const order of list.value)
        if (!hasOrderAction(order, 'CONFIRM_RECEIPT'))
          sessionStorage.removeItem(receiptKey(order.orderId))
    }
  } catch (reason) {
    if (!current.signal.aborted && isCurrent(owner)) error.value = errorMessage(reason)
  } finally {
    if (!current.signal.aborted && isCurrent(owner)) loading.value = false
  }
}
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

function unavailableReason(order: Order, action: string) {
  if (action === 'PAY' && order.paymentUnavailableReason) return order.paymentUnavailableReason
  if (action === 'APPLY_AFTERSALE' && order.afterSaleUnavailableReason)
    return order.afterSaleUnavailableReason
  return hasOrderAction(order, action)
    ? '服务端允许此操作，但普通前端尚未接入。'
    : '服务端未提供此操作的可用原因。'
}
const actionLabels: Record<string, string> = {
  CANCEL_PAID: '已付款取消/退款',
  CHANGE_ADDRESS: '修改收货地址',
}
function unsupportedActions(order: Order) {
  const known = Object.keys(actionLabels)
  return [...new Set(order.availableActions)].filter((action) => known.includes(action))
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
  controller?.abort()
  if (confirming) ElMessageBox.close()
})
</script>

<template>
  <div class="results-heading">
    <h1>我的订单</h1>
    <RouterLink to="/account/reviews" class="button">我的评价</RouterLink>
    <form class="order-search" @submit.prevent="change({ keyword: keyword.trim() || undefined })">
      <label class="sr-only" for="order-keyword">搜索订单商品</label
      ><input
        id="order-keyword"
        v-model="keyword"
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
    <article v-for="order in list" :key="order.orderId" class="order-card cx-order-card">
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
        <div class="purchase-goods">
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
            <span
              >商品金额 <strong>{{ money(order.total) }}</strong></span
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
            :title="unavailableReason(order, 'PAY')"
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
          <button
            v-for="action in unsupportedActions(order)"
            :key="action"
            class="button"
            disabled
            :title="unavailableReason(order, action)"
          >
            {{ actionLabels[action] }}（暂不可用）
          </button>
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
    <nav v-if="pages > 1" class="pagination" aria-label="订单分页">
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
