<script setup lang="ts">
import OrderProgress from '../components/OrderProgress.vue'
import { computed, onUnmounted, ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import 'element-plus/es/components/message-box/style/css'
import { useRoute, useRouter } from 'vue-router'
import { ApiError, errorMessage, operationState } from '../api/client'
import { tradeApi, type OrderDetail } from '../api/trade'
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
import OrderInvoicePanel from '../components/OrderInvoicePanel.vue'
import OrderAddressChange from '../components/OrderAddressChange.vue'
import ProductImage from '../components/ProductImage.vue'
import PageState from '../components/PageState.vue'
import { useSession } from '../stores/session'
import { orderAllocation, orderFees, orderGoodsAmount } from '../lib/order-snapshots'
import { needsPostPaymentProjectionRefresh } from '../lib/order-refresh'

const route = useRoute(),
  router = useRouter(),
  session = useSession(),
  order = ref<OrderDetail>(),
  loading = ref(true),
  busy = ref(false),
  error = ref(''),
  message = ref('')
const postPaymentSyncing = ref(false)
const dialogHost = ref<HTMLElement>()
type PaidCancelUiState = 'PROCESSING' | 'UNKNOWN' | 'COMPLETED'
const paidCancelUiState = ref<PaidCancelUiState | null>(null)
const receiptKey = () => siteStorageKey(`receipt.unknown.${String(route.params.id)}`)
const receiptUnknown = ref(sessionStorage.getItem(receiptKey()) === '1')
const fees = computed(() => orderFees(order.value))
const goodsAmount = computed(() => {
  const current = order.value
  if (!current) return null
  if (fees.value) return fees.value.goodsFee
  return orderGoodsAmount(current)
})
let disposed = false
let controller: AbortController | undefined
let confirming = false
let contextVersion = 0
const context = () => `${session.sessionId}:${route.params.id}:${contextVersion}`
const isCurrent = (value: string) => !disposed && value === context()
function savedPaidCancelUiState(orderId: string): PaidCancelUiState | null {
  const scope = `paid-cancel-${session.sessionId}-${orderId}`
  try {
    const stored = JSON.parse(
      sessionStorage.getItem(siteStorageKey(`idempotency.${scope}`)) || 'null',
    ) as { state?: unknown } | null
    return stored?.state === 'PROCESSING' ||
      stored?.state === 'UNKNOWN' ||
      stored?.state === 'COMPLETED'
      ? stored.state
      : null
  } catch {
    return null
  }
}
const paidCancelStatusText = computed(() => {
  const status = order.value?.cancelRefundStatus
  if (status) {
    return (
      {
        PENDING: '取消已受理，退款等待处理。',
        REFUNDING: '退款处理中。',
        COMPLETED: '退款成功。',
        FAILED: '退款未完成，请查询退款记录。',
      } as const
    )[status]
  }
  if (paidCancelUiState.value === 'COMPLETED') return '取消退款已由服务端确认完成。'
  if (paidCancelUiState.value === 'PROCESSING') return '取消申请处理中，退款结果尚未完成确认。'
  if (paidCancelUiState.value === 'UNKNOWN') return '取消退款结果待确认，请查询订单状态后再操作。'
  return ''
})
async function load() {
  controller?.abort()
  const current = new AbortController()
  controller = current
  postPaymentSyncing.value = false
  const owner = context(),
    requestedId = String(route.params.id)
  loading.value = true
  error.value = ''
  order.value = undefined
  if (!session.loggedIn) {
    loading.value = false
    return
  }
  try {
    const value = await tradeApi.order(requestedId, current.signal)
    if (current.signal.aborted || !isCurrent(owner)) return
    if (!value || value.orderId !== requestedId)
      throw new ApiError('返回的订单与当前页面不一致，请重新加载。', 'INVALID_RESPONSE', 502)
    order.value = value
    loading.value = false
    if (!hasOrderAction(order.value, 'CONFIRM_RECEIPT')) {
      sessionStorage.removeItem(receiptKey())
      receiptUnknown.value = false
    } else receiptUnknown.value = sessionStorage.getItem(receiptKey()) === '1'
    const paidGroupId = typeof route.query.paidGroup === 'string' ? route.query.paidGroup : ''
    if (paidGroupId && needsPostPaymentProjectionRefresh(value, paidGroupId)) {
      postPaymentSyncing.value = true
      for (let attempt = 0; attempt < 5; attempt++) {
        const continued = await waitForRefresh(500 + attempt * 250, current.signal)
        if (!continued || !isCurrent(owner)) break
        try {
          const refreshed = await tradeApi.order(requestedId, current.signal)
          if (current.signal.aborted || !isCurrent(owner)) break
          if (!refreshed || refreshed.orderId !== requestedId)
            throw new ApiError('返回的订单与当前页面不一致，请重新加载。', 'INVALID_RESPONSE', 502)
          order.value = refreshed
          if (!needsPostPaymentProjectionRefresh(refreshed, paidGroupId)) break
        } catch (reason) {
          if (!current.signal.aborted && isCurrent(owner))
            message.value = `订单状态同步暂时中断：${errorMessage(reason)} 可手动查询订单状态。`
          break
        }
      }
    }
  } catch (reason) {
    if (!current.signal.aborted && isCurrent(owner)) error.value = errorMessage(reason)
  } finally {
    if (!current.signal.aborted && isCurrent(owner)) {
      loading.value = false
      postPaymentSyncing.value = false
    }
  }
}

function waitForRefresh(delay: number, signal: AbortSignal) {
  return new Promise<boolean>((resolve) => {
    if (signal.aborted) return resolve(false)
    const timer = setTimeout(() => {
      signal.removeEventListener('abort', abort)
      resolve(true)
    }, delay)
    const abort = () => {
      clearTimeout(timer)
      signal.removeEventListener('abort', abort)
      resolve(false)
    }
    signal.addEventListener('abort', abort, { once: true })
  })
}

function stopPostPaymentRefresh() {
  postPaymentSyncing.value = false
  controller?.abort()
  loading.value = false
}
async function mutate(action: 'cancel' | 'receipt' | 'delete') {
  const current = order.value
  const actionMeta = {
    cancel: ['CANCEL_UNPAID', '取消此未付款订单？', '取消订单'],
    receipt: ['CONFIRM_RECEIPT', '确认已收到该订单的全部商品？', '确认收货'],
    delete: [
      'DELETE_RECORD',
      '从我的订单中移除这条记录？交易和售后记录会继续保存。',
      '删除订单记录',
    ],
  } as const
  const [permission, prompt, title] = actionMeta[action]
  if (
    !current ||
    busy.value ||
    !hasOrderAction(current, permission) ||
    (action === 'receipt' && receiptUnknown.value)
  )
    return
  const owner = context()
  busy.value = true
  confirming = true
  try {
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
  error.value = ''
  message.value = ''
  const scope = `order-${action}-${current.orderId}`
  try {
    if (action === 'delete') {
      await tradeApi.deleteOrderRecord(current.orderId, current.version)
      if (isCurrent(owner)) await router.replace({ name: 'orders' })
      return
    }
    if (action === 'cancel') {
      const input = { version: current.version, reason: '消费者取消未付款订单' }
      const key = idempotencyKey(scope, input)
      markIntentState(scope, 'PROCESSING')
      await tradeApi.cancel(current.orderId, input, key)
      if (!isCurrent(owner)) return
      markIntentState(scope, 'COMPLETED')
    } else {
      const updated = await tradeApi.receipt(current.orderId, { version: current.version })
      if (!isCurrent(owner)) return
      if (
        !updated ||
        updated.orderId !== current.orderId ||
        updated.status !== 5 ||
        !Number.isSafeInteger(updated.version) ||
        updated.version <= current.version ||
        !Array.isArray(updated.orderItems) ||
        !Array.isArray(updated.availableActions)
      )
        throw new ApiError('收货结果暂未确认，请查询订单状态。', 'INVALID_RESPONSE', 502)
      order.value = updated
      sessionStorage.removeItem(receiptKey())
      receiptUnknown.value = false
      message.value = '订单已按服务端返回状态更新。'
    }
    if (action === 'cancel') await load()
  } catch (reason) {
    if (!isCurrent(owner)) return
    if (action !== 'delete') markIntentState(scope, operationState(reason) || 'UNKNOWN')
    if (
      action === 'receipt' &&
      (operationState(reason) === 'UNKNOWN' || operationState(reason) === 'PROCESSING')
    ) {
      sessionStorage.setItem(receiptKey(), '1')
      receiptUnknown.value = true
    } else if (action === 'receipt') {
      sessionStorage.removeItem(receiptKey())
      receiptUnknown.value = false
    }
    message.value =
      operationState(reason) === 'UNKNOWN' || operationState(reason) === 'PROCESSING'
        ? '操作结果暂未确认，已改查订单详情。请等待状态刷新，不要重复操作。'
        : errorMessage(reason)
    await load()
  } finally {
    if (isCurrent(owner)) busy.value = false
  }
}
async function cancelPaid() {
  const current = order.value
  if (!current || busy.value || !hasOrderAction(current, 'CANCEL_PAID')) return
  const owner = context()
  busy.value = true
  confirming = true
  const scope = `paid-cancel-${session.sessionId}-${current.orderId}`
  const storage = siteStorageKey(`${scope}.input`)
  try {
    await ElMessageBox.confirm(
      '取消全部未发货商品并申请原路退还商品实付及相应权益？运费按当前售后规则不退。处理期间禁止发货。',
      '取消并退款',
      { appendTo: dialogHost.value, confirmButtonText: '确认取消', cancelButtonText: '返回' },
    )
  } catch {
    if (isCurrent(owner)) busy.value = false
    return
  } finally {
    if (isCurrent(owner)) confirming = false
  }
  if (!isCurrent(owner)) return
  try {
    const saved = sessionStorage.getItem(storage)
    const input = saved
      ? (JSON.parse(saved) as { version: number; reason: string })
      : { version: current.version, reason: '消费者取消已付未发货订单' }
    sessionStorage.setItem(storage, JSON.stringify(input))
    const key = idempotencyKey(scope, input)
    markIntentState(scope, 'PROCESSING')
    paidCancelUiState.value = 'PROCESSING'
    const result = await tradeApi.cancelPaid(current.orderId, input, key)
    if (!isCurrent(owner)) return
    paidCancelUiState.value = result.operationState === 'COMPLETED' ? 'COMPLETED' : 'PROCESSING'
    markIntentState(scope, paidCancelUiState.value)
    message.value =
      result.operationState === 'COMPLETED'
        ? '取消退款已完成。'
        : '取消申请已受理，退款与权益正在原路恢复。可在售后记录查看进度。'
    await load()
  } catch (reason) {
    if (!isCurrent(owner)) return
    const state = operationState(reason) || 'UNKNOWN'
    paidCancelUiState.value = state === 'UNKNOWN' || state === 'PROCESSING' ? state : null
    markIntentState(scope, state)
    message.value = errorMessage(reason)
    await load()
  } finally {
    if (isCurrent(owner)) busy.value = false
  }
}
function actionReason(name: string) {
  return order.value?.unavailableReasons?.[name] || '该操作当前不可用。'
}
watch(
  () => [route.params.id, session.sessionId],
  () => {
    contextVersion++
    if (confirming) {
      ElMessageBox.close()
      confirming = false
    }
    busy.value = false
    message.value = ''
    paidCancelUiState.value =
      typeof route.params.id === 'string' ? savedPaidCancelUiState(route.params.id) : null
    void load()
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
  <Teleport to="body"><div ref="dialogHost" class="detail-dialogs"></div></Teleport>
  <nav class="breadcrumb">
    <RouterLink to="/orders">我的订单</RouterLink><span>/</span><span>订单详情</span>
  </nav>
  <h1>订单详情</h1>
  <p v-if="message" class="payment-note" role="status">{{ message }}</p>
  <p
    v-if="paidCancelStatusText"
    class="payment-note"
    data-testid="paid-cancel-status"
    role="status"
  >
    {{ paidCancelStatusText }}
  </p>
  <div v-if="loading" class="detail-loading" role="status">正在加载订单…</div>
  <PageState v-else-if="error" title="订单暂时无法查看" :message="error" error @retry="load" />
  <template v-else-if="order">
    <section class="trade-section">
      <OrderProgress :status="order.status" />
      <div class="payment-heading">
        <h2 class="cx-order-status">{{ orderStatus(order.status) }}</h2>
        <div class="order-amounts">
          <span v-if="goodsAmount !== null"
            >商品金额 <strong>{{ money(goodsAmount) }}</strong></span
          ><span v-else class="muted">商品金额暂不可用</span
          ><span v-if="actualPaidTotal(order.actualTotal) !== null"
            >实付金额 <strong class="price">{{ money(order.actualTotal!) }}</strong></span
          ><span v-else class="muted">实付金额暂不可用</span>
        </div>
      </div>
      <p v-if="postPaymentSyncing" class="payment-note" role="status">
        支付组已确认成功，订单状态仍在同步。页面正在短时重新读取服务端状态。
        <button class="text-button" @click="stopPostPaymentRefresh">停止自动刷新</button>
      </p>
      <p class="order-number">订单号 {{ order.orderId }} · 店铺 {{ order.shopName }}</p>
      <nav class="product-extra-actions">
        <button class="button" :disabled="busy || loading" @click="load">查询订单状态</button>
        <button
          v-if="hasOrderAction(order, 'CANCEL_PAID')"
          class="button"
          :disabled="busy"
          @click="cancelPaid"
        >
          取消并退款
        </button>
        <RouterLink
          v-if="hasOrderAction(order, 'APPEND_REVIEW')"
          to="/account/reviews"
          class="button"
          >查看与追加评价</RouterLink
        >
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
          :title="actionReason('PAY')"
        >
          支付单信息暂缺
        </button>
        <button
          v-if="!hasOrderAction(order, 'CANCEL_UNPAID') && order.unavailableReasons?.CANCEL_UNPAID"
          class="button"
          disabled
          :title="actionReason('CANCEL_UNPAID')"
        >
          取消订单（不可用）
        </button>
        <button
          v-if="hasOrderAction(order, 'CANCEL_UNPAID')"
          class="button"
          :disabled="busy"
          @click="mutate('cancel')"
        >
          取消订单
        </button>
        <button
          v-if="
            !hasOrderAction(order, 'CONFIRM_RECEIPT') && order.unavailableReasons?.CONFIRM_RECEIPT
          "
          class="button"
          disabled
          :title="actionReason('CONFIRM_RECEIPT')"
        >
          确认收货（不可用）
        </button>
        <button
          v-if="hasOrderAction(order, 'CONFIRM_RECEIPT') && !receiptUnknown"
          class="button primary"
          :disabled="busy"
          @click="mutate('receipt')"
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
          @click="mutate('delete')"
        >
          删除订单记录
        </button>
        <RouterLink
          v-if="hasOrderAction(order, 'VIEW_LOGISTICS')"
          :to="`/orders/${encodeURIComponent(order.orderId)}/logistics`"
          class="button"
          >查看物流</RouterLink
        >
      </nav>
      <dl class="payment-meta">
        <div
          v-for="entry in [
            { label: '创建时间', value: order.createTime },
            { label: '付款时间', value: order.payTime },
            { label: '发货时间', value: order.deliveryTime },
            { label: '完成时间', value: order.finallyTime },
            { label: '取消时间', value: order.cancelTime },
          ].filter((item) => item.value)"
          :key="entry.label"
        >
          <dt>{{ entry.label }}</dt>
          <dd>{{ displayTime(entry.value) }}</dd>
        </div>
      </dl>
    </section>
    <section v-if="order.orderAddr" class="trade-section">
      <h2>收货信息</h2>
      <p>
        {{ order.orderAddr.consignee || '收货人待确认' }}　{{
          order.orderAddr.mobile || '联系方式待确认'
        }}
      </p>
      <p>
        {{ order.orderAddr.province }} {{ order.orderAddr.city }} {{ order.orderAddr.area }}
        {{ order.orderAddr.addr }}
      </p>
      <p v-if="order.orderAddr.unavailableReason" class="muted">
        {{ order.orderAddr.unavailableReason }}
      </p>
    </section>
    <section v-else class="trade-section">
      <h2>收货信息</h2>
      <p class="muted">{{ order.unavailableReasons?.orderAddr || '收货信息暂不可用' }}</p>
    </section>
    <section class="trade-section">
      <h2>{{ order.shopName }}</h2>
      <div v-for="item in order.orderItems" :key="item.orderItemId" class="trade-item">
        <ProductImage :src="item.pic" :alt="item.spuName" />
        <div>
          <h3>{{ item.spuName }}</h3>
          <p>{{ item.skuName }}</p>
          <p
            v-if="
              hasOrderAction(order, 'APPLY_AFTERSALE') &&
              item.refundableFee != null &&
              item.refundableQuantity != null
            "
          >
            本行可退 {{ money(item.refundableFee) }} · {{ item.refundableQuantity }} 件
          </p>
          <p v-else-if="hasOrderAction(order, 'APPLY_AFTERSALE')" class="muted">
            本行可退金额和数量待服务端确认
          </p>
          <p class="muted" v-if="item.paidGoodsFee == null">商品实付金额暂不可用</p>
          <p v-else>商品实付 {{ money(item.paidGoodsFee) }}</p>
          <details v-if="orderAllocation(order, item.orderItemId)" class="order-allocation">
            <summary>查看费用分摊</summary>
            <dl class="payment-meta">
              <div
                v-for="entry in [
                  { label: '商品金额', value: orderAllocation(order, item.orderItemId)!.goodsFee },
                  {
                    label: '商品应付',
                    value: orderAllocation(order, item.orderItemId)!.payableGoodsFee,
                  },
                  {
                    label: '店铺优惠',
                    value: orderAllocation(order, item.orderItemId)!.shopCouponFee,
                  },
                  {
                    label: '平台优惠',
                    value: orderAllocation(order, item.orderItemId)!.platformCouponFee,
                  },
                  { label: '积分抵扣', value: orderAllocation(order, item.orderItemId)!.pointsFee },
                ]"
                :key="entry.label"
              >
                <dt>{{ entry.label }}</dt>
                <dd>{{ entry.value === null ? '暂无明细' : money(entry.value) }}</dd>
              </div>
            </dl>
          </details>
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
    </section>
    <section class="trade-section">
      <h2>费用明细</h2>
      <dl v-if="fees" class="payment-meta order-fees">
        <div
          v-for="entry in [
            { label: '商品金额', value: fees.goodsFee },
            { label: '优惠金额', value: fees.discountFee },
            { label: '积分抵扣', value: fees.pointsFee },
            { label: '运费', value: fees.freightFee },
            { label: '应付金额', value: fees.payableFee },
          ]"
          :key="entry.label"
        >
          <dt>{{ entry.label }}</dt>
          <dd>{{ money(entry.value) }}</dd>
        </div>
      </dl>
      <p v-else class="muted">{{ order.unavailableReasons?.fees || '费用明细暂不可用' }}</p>
    </section>
    <section class="trade-section order-additional">
      <h2>订单备注与发票申请</h2>
      <dl class="payment-meta">
        <div>
          <dt>订单备注</dt>
          <dd>
            {{
              order.remarks == null
                ? order.unavailableReasons?.remarks || '备注暂不可用'
                : order.remarks || '未留言'
            }}
          </dd>
        </div>
        <div>
          <dt>发票申请</dt>
          <dd>
            {{
              order.invoice == null
                ? order.unavailableReasons?.invoice || '发票申请信息暂不可用'
                : order.invoice.type === 'NONE'
                  ? '未申请'
                  : order.invoice.type === 'ORDINARY'
                    ? '普通发票'
                    : order.invoice.type === 'VAT'
                      ? '增值税专用发票'
                      : '发票申请信息暂不可用'
            }}
          </dd>
        </div>
        <template v-if="order.invoice && ['ORDINARY', 'VAT'].includes(order.invoice.type)"
          ><div>
            <dt>发票抬头</dt>
            <dd>{{ order.invoice.title }}</dd>
          </div>
          <div>
            <dt>税号</dt>
            <dd>{{ order.invoice.taxNumber }}</dd>
          </div></template
        >
      </dl>
    </section>
    <OrderAddressChange :order="order" @refresh="load" /><OrderInvoicePanel
      class="order-invoice"
      :order-id="order.orderId"
    />
  </template>
</template>

<style scoped>
.order-allocation {
  margin-top: 12px;
}
.order-allocation summary {
  cursor: pointer;
  padding-block: 8px;
  color: var(--action);
}
.order-allocation .payment-meta {
  margin-top: 8px;
}
.order-additional dd {
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}
@media (max-width: 1024px), (pointer: coarse) {
  .detail-dialogs :deep(.el-message-box button) {
    min-height: 44px;
    min-width: 44px;
  }
  .trade-section .product-extra-actions .button,
  .trade-section .order-allocation summary,
  .order-invoice :deep(.button),
  .route-surface.cx-task-page .breadcrumb a {
    min-height: 44px;
    scroll-margin-block: 88px;
  }
  .route-surface.cx-task-page .breadcrumb a {
    display: inline-flex;
    align-items: center;
  }
  .payment-heading .order-amounts {
    display: flex;
    flex-wrap: wrap;
    gap: 4px 12px;
  }
}
@media (max-width: 900px) {
  .cx-task-page .trade-section .trade-item {
    display: grid;
    grid-template-columns: 64px minmax(0, 1fr);
    align-items: start;
    gap: 6px 12px;
    overflow-wrap: anywhere;
  }
  .cx-task-page .trade-section .trade-item .product-image {
    grid-row: 1 / 3;
    width: 64px;
  }
  .cx-task-page .trade-section .trade-item > span {
    grid-column: 2;
    margin-left: 0;
  }
  .trade-section .trade-item .product-extra-actions {
    grid-column: 1 / -1;
    padding: 0;
    border: 0;
    flex-wrap: wrap;
  }
  .trade-section .trade-item .product-extra-actions:empty {
    display: none;
  }
}
</style>
