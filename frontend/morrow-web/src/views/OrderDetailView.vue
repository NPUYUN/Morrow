<script setup lang="ts">
import { ref, watch } from 'vue'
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

const route = useRoute(),
  order = ref<OrderDetail>(),
  loading = ref(true),
  busy = ref(false),
  error = ref(''),
  message = ref('')
const receiptKey = () => siteStorageKey(`receipt.unknown.${String(route.params.id)}`)
const receiptUnknown = ref(sessionStorage.getItem(receiptKey()) === '1')
async function load() {
  loading.value = true
  error.value = ''
  try {
    order.value = await tradeApi.order(String(route.params.id))
    if (!hasOrderAction(order.value, 'CONFIRM_RECEIPT')) {
      sessionStorage.removeItem(receiptKey())
      receiptUnknown.value = false
    } else receiptUnknown.value = sessionStorage.getItem(receiptKey()) === '1'
  } catch (reason) {
    error.value = errorMessage(reason)
  } finally {
    loading.value = false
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
  busy.value = true
  error.value = ''
  message.value = ''
  const scope = `order-${action}-${current.orderId}`
  try {
    if (action === 'cancel') {
      const input = { version: current.version, reason: '消费者取消未付款订单' }
      const key = idempotencyKey(scope, input)
      markIntentState(scope, 'PROCESSING')
      await tradeApi.cancel(current.orderId, input, key)
      markIntentState(scope, 'COMPLETED')
    } else {
      await tradeApi.receipt(current.orderId, { version: current.version })
      sessionStorage.removeItem(receiptKey())
      receiptUnknown.value = false
    }
    await load()
  } catch (reason) {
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
    busy.value = false
  }
}
function actionReason(name: string) {
  return order.value?.unavailableReasons?.[name] || '该操作当前不可用。'
}
watch(() => route.params.id, load, { immediate: true })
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
          ><span v-else class="muted">实付金额暂不可用</span>
        </div>
      </div>
      <p class="order-number">订单号 {{ order.orderId }} · 店铺 {{ order.shopName }}</p>
      <nav class="product-extra-actions">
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
          v-if="
            order.availableActions.includes('APPLY_AFTERSALE') ||
            order.unavailableReasons?.APPLY_AFTERSALE
          "
          class="button"
          disabled
          :title="actionReason('APPLY_AFTERSALE')"
        >
          申请售后（暂不可用）
        </button>
        <button
          v-if="order.availableActions.includes('REVIEW') || order.unavailableReasons?.REVIEW"
          class="button"
          disabled
          :title="actionReason('REVIEW')"
        >
          评价晒单（暂不可用）
        </button>
        <button
          v-if="
            order.availableActions.includes('VIEW_LOGISTICS') ||
            order.unavailableReasons?.VIEW_LOGISTICS
          "
          class="button"
          disabled
          :title="actionReason('VIEW_LOGISTICS')"
        >
          查看物流（暂不可用）
        </button>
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
      <p>{{ order.orderAddr.consignee }}　{{ order.orderAddr.mobile }}</p>
      <p>
        {{ order.orderAddr.province }} {{ order.orderAddr.city }} {{ order.orderAddr.area }}
        {{ order.orderAddr.addr }}
      </p>
    </section>
    <section class="trade-section">
      <h2>{{ order.shopName }}</h2>
      <div v-for="item in order.orderItems" :key="item.orderItemId" class="trade-item">
        <ProductImage :src="item.pic" :alt="item.spuName" />
        <div>
          <h3>{{ item.spuName }}</h3>
          <p>{{ item.skuName }}</p>
          <p v-if="item.aftersaleEligible === true">
            可退金额 {{ item.refundableFee == null ? '待后端确认' : money(item.refundableFee) }} ·
            可退数量 {{ item.refundableQuantity ?? '待后端确认' }}
          </p>
          <p v-else-if="item.aftersaleEligible === false" class="muted">当前明细不可申请售后</p>
        </div>
        <span>{{ money(item.price) }} × {{ item.count }}</span>
      </div>
    </section>
  </template>
</template>
