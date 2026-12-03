<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import 'element-plus/es/components/message-box/style/css'
import { useRoute } from 'vue-router'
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
import ProductImage from '../components/ProductImage.vue'
import PageState from '../components/PageState.vue'
import { useSession } from '../stores/session'

const route = useRoute(),
  session = useSession(),
  order = ref<OrderDetail>(),
  loading = ref(true),
  busy = ref(false),
  error = ref(''),
  message = ref('')
const receiptKey = () => siteStorageKey(`receipt.unknown.${String(route.params.id)}`)
const receiptUnknown = ref(sessionStorage.getItem(receiptKey()) === '1')
let disposed = false
let controller: AbortController | undefined
let confirming = false
let contextVersion = 0
const context = () => `${session.accessToken}:${route.params.id}:${contextVersion}`
const isCurrent = (value: string) => !disposed && value === context()
async function load() {
  controller?.abort()
  const current = new AbortController()
  controller = current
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
    if (!hasOrderAction(order.value, 'CONFIRM_RECEIPT')) {
      sessionStorage.removeItem(receiptKey())
      receiptUnknown.value = false
    } else receiptUnknown.value = sessionStorage.getItem(receiptKey()) === '1'
  } catch (reason) {
    if (!current.signal.aborted && isCurrent(owner)) error.value = errorMessage(reason)
  } finally {
    if (!current.signal.aborted && isCurrent(owner)) loading.value = false
  }
}
async function mutate(action: 'cancel' | 'receipt') {
  const current = order.value
  if (
    !current ||
    busy.value ||
    !hasOrderAction(current, action === 'cancel' ? 'CANCEL_UNPAID' : 'CONFIRM_RECEIPT') ||
    (action === 'receipt' && receiptUnknown.value)
  )
    return
  const owner = context()
  busy.value = true
  confirming = true
  try {
    await ElMessageBox.confirm(
      action === 'cancel' ? '取消此未付款订单？' : '确认已收到该订单的全部商品？',
      action === 'cancel' ? '取消订单' : '确认收货',
      { confirmButtonText: '确认', cancelButtonText: '返回' },
    )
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
    markIntentState(scope, operationState(reason) || 'UNKNOWN')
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
function actionReason(name: string) {
  return order.value?.unavailableReasons?.[name] || '该操作当前不可用。'
}
watch(
  () => [route.params.id, session.accessToken],
  () => {
    contextVersion++
    if (confirming) {
      ElMessageBox.close()
      confirming = false
    }
    busy.value = false
    message.value = ''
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
  <nav class="breadcrumb">
    <RouterLink to="/orders">我的订单</RouterLink><span>/</span><span>订单详情</span>
  </nav>
  <h1>订单详情</h1>
  <p v-if="message" class="payment-note" role="status">{{ message }}</p>
  <div v-if="loading" class="detail-loading" role="status">正在加载订单…</div>
  <PageState v-else-if="error" title="订单暂时无法查看" :message="error" error @retry="load" />
  <template v-else-if="order">
    <section class="trade-section">
      <div class="payment-heading">
        <h2>{{ orderStatus(order.status) }}</h2>
        <div class="order-amounts">
          <span
            >商品金额 <strong>{{ money(order.total) }}</strong></span
          ><span v-if="actualPaidTotal(order.actualTotal) !== null"
            >实付金额 <strong class="price">{{ money(order.actualTotal!) }}</strong></span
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
      <p class="order-number">订单号 {{ order.orderId }} · 店铺 {{ order.shopName }}</p>
      <nav class="product-extra-actions">
        <button class="button" :disabled="busy || loading" @click="load">查询订单状态</button>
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
    <section v-if="order.orderAddr || order.unavailableReasons?.orderAddr" class="trade-section">
      <h2>下单时收货信息（订单快照）</h2>
      <template v-if="order.orderAddr">
        <p>{{ order.orderAddr.consignee }}　{{ order.orderAddr.mobile }}</p>
        <p>
          {{ order.orderAddr.province }} {{ order.orderAddr.city }} {{ order.orderAddr.area }}
          {{ order.orderAddr.addr }}
        </p>
        <p v-if="order.orderAddr.unavailableReason" class="muted">
          {{ order.orderAddr.unavailableReason }}
        </p>
      </template>
      <p v-else class="muted">{{ order.unavailableReasons?.orderAddr }}</p>
    </section>
    <section class="trade-section">
      <h2>订单金额与明细分摊</h2>
      <dl v-if="order.fees" class="payment-meta">
        <div>
          <dt>商品金额</dt>
          <dd>{{ money(order.fees.goodsFee) }}</dd>
        </div>
        <div>
          <dt>优惠金额</dt>
          <dd>{{ money(order.fees.discountFee) }}</dd>
        </div>
        <div>
          <dt>积分抵扣</dt>
          <dd>{{ money(order.fees.pointsFee) }}</dd>
        </div>
        <div>
          <dt>运费</dt>
          <dd>{{ money(order.fees.freightFee) }}</dd>
        </div>
        <div>
          <dt>应付金额</dt>
          <dd>{{ money(order.fees.payableFee) }}</dd>
        </div>
      </dl>
      <p v-else class="muted">
        {{ order.unavailableReasons?.fees || '该历史订单没有可核验的费用快照。' }}
      </p>
      <article
        v-for="allocation in order.allocations"
        :key="allocation.orderItemId"
        class="order-allocation"
      >
        <h3>订单明细 {{ allocation.orderItemId }} · SKU {{ allocation.skuId }}</h3>
        <p>商品应付分摊 {{ money(allocation.payableGoodsFee) }}</p>
        <dl class="payment-meta">
          <div>
            <dt>商品金额</dt>
            <dd>{{ money(allocation.goodsFee) }}</dd>
          </div>
          <div>
            <dt>店铺券分摊</dt>
            <dd>
              {{ allocation.shopCouponFee === null ? '暂不可用' : money(allocation.shopCouponFee) }}
            </dd>
          </div>
          <div>
            <dt>平台券分摊</dt>
            <dd>
              {{
                allocation.platformCouponFee === null
                  ? '暂不可用'
                  : money(allocation.platformCouponFee)
              }}
            </dd>
          </div>
          <div>
            <dt>积分抵扣</dt>
            <dd>{{ allocation.pointsFee === null ? '暂不可用' : money(allocation.pointsFee) }}</dd>
          </div>
          <div>
            <dt>奖励积分</dt>
            <dd>{{ allocation.rewardPoints === null ? '暂不可用' : allocation.rewardPoints }}</dd>
          </div>
        </dl>
        <p v-if="allocation.unavailableReason" class="muted">{{ allocation.unavailableReason }}</p>
      </article>
      <p v-if="!order.allocations.length" class="muted">
        {{ order.unavailableReasons?.allocations || '当前没有可读取的逐明细分摊记录。' }}
      </p>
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
          <p v-else class="muted">
            {{ item.afterSaleUnavailableReason || '本行可退金额和数量待服务端确认' }}
          </p>
          <p class="muted" v-if="item.paidGoodsFee == null">
            {{
              item.afterSaleUnavailableReason ||
              order.actualTotalUnavailableReason ||
              '商品实付金额暂不可用'
            }}
          </p>
          <p v-else>商品实付 {{ money(item.paidGoodsFee) }}</p>
        </div>
        <span>{{ money(item.price) }} × {{ item.count }}</span>
        <nav class="product-extra-actions">
          <RouterLink
            v-if="
              hasOrderAction(order, 'APPLY_AFTERSALE') &&
              item.refundableFee != null &&
              item.refundableFee > 0 &&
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
  </template>
</template>
