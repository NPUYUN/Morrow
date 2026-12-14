<script setup lang="ts">
import TestPaymentControl from './TestPaymentControl.vue'
import { onMounted, onUnmounted, ref, watch } from 'vue'
import { readRefund, type RefundResult } from '../api/refunds'
import type { Aftersale } from '../api/services'
import { errorMessage } from '../api/client'
import { useSession } from '../stores/session'
import { money } from '../lib/money'
import { displayTime } from '../lib/trade'
const props = defineProps<{ application: Aftersale }>()
const session = useSession(),
  result = ref<RefundResult>(),
  error = ref(''),
  loading = ref(false)
let controller: AbortController | undefined,
  generation = 0
const statuses = {
  PENDING: '等待退款处理',
  PROCESSING: '退款处理中',
  SUCCEEDED: '退款成功',
  FAILED: '退款未完成',
  UNKNOWN: '退款结果待确认',
}
const channels = { ALIPAY: '支付宝', WECHAT: '微信支付', PAYPAL: 'PayPal', BALANCE: '余额' }
const querying = ref(false)
let timer: ReturnType<typeof setInterval> | undefined
async function load(background = false) {
  if (background && querying.value) return
  querying.value = true
  controller?.abort()
  const request = new AbortController(),
    version = ++generation
  controller = request
  if (!background) result.value = undefined
  error.value = ''
  loading.value = !background
  if (props.application.refundTotalFee === 0 || !props.application.refundId || !session.loggedIn) {
    loading.value = false
    querying.value = false
    return
  }
  try {
    const value = await readRefund(props.application, request.signal)
    if (!request.signal.aborted && version === generation) result.value = value
  } catch (reason) {
    if (!request.signal.aborted && version === generation) error.value = errorMessage(reason)
  } finally {
    if (!request.signal.aborted && version === generation) {
      loading.value = false
      querying.value = false
    }
  }
}
watch(
  () => [
    props.application.refundId,
    props.application.aftersaleId,
    props.application.orderId,
    props.application.refundTotalFee,
    session.sessionId,
  ],
  () => void load(),
  { immediate: true },
)
function visible() {
  if (document.visibilityState === 'visible') void load(true)
}
onMounted(() => {
  timer = setInterval(() => {
    const current = result.value
    if (
      document.visibilityState === 'visible' &&
      current &&
      (['PENDING', 'PROCESSING', 'UNKNOWN'].includes(current.status) ||
        ['PENDING', 'UNKNOWN'].includes(current.marketingCompensationStatus || ''))
    )
      void load(true)
  }, 5000)
  window.addEventListener('focus', visible)
  document.addEventListener('visibilitychange', visible)
})
onUnmounted(() => {
  clearInterval(timer)
  window.removeEventListener('focus', visible)
  document.removeEventListener('visibilitychange', visible)
  generation++
  controller?.abort()
})
</script>
<template>
  <section class="trade-section" aria-label="退款结果">
    <h2>退款结果</h2>
    <template v-if="application.refundTotalFee === 0">
      <p>零现金售后 · {{ application.status === 'COMPLETED' ? '数量权益已结算' : '处理中' }}</p>
      <p v-if="application.rightsSettlement?.status === 'COMPLETED'">
        返还积分 {{ application.rightsSettlement.refundedPoints }} · 撤销奖励
        {{ application.rightsSettlement.reversedRewardPoints }} · 返还优惠券
        {{ application.rightsSettlement.returnedCouponIds?.length }} 张
      </p>
      <p v-else>积分和优惠券权益恢复结果以售后详情刷新为准。</p>
    </template>
    <p v-else-if="loading" role="status">正在查询退款…</p>
    <template v-else-if="error"
      ><p role="alert">{{ error }}</p>
      <button class="button" @click="load()">重新查询退款</button></template
    >
    <template v-else-if="result">
      <p role="status">{{ statuses[result.status] }}</p>
      <dl class="payment-meta">
        <div>
          <dt>退款金额</dt>
          <dd>{{ money(result.amountFee) }}</dd>
        </div>
        <div>
          <dt>原付款渠道</dt>
          <dd>{{ channels[result.channel] }}</dd>
        </div>
        <div v-if="result.status === 'SUCCEEDED' && result.completedAt">
          <dt>完成时间</dt>
          <dd>{{ displayTime(result.completedAt) }}</dd>
        </div>
      </dl>
      <p v-if="result.failureReason" class="muted">{{ result.failureReason }}</p>
      <p
        v-if="['PENDING', 'UNKNOWN'].includes(result.marketingCompensationStatus || '')"
        role="status"
      >
        积分和优惠券权益正在恢复。
      </p>
      <dl v-else-if="result.marketingCompensationStatus === 'COMPLETED'" class="payment-meta">
        <div>
          <dt>返还积分</dt>
          <dd>{{ result.refundedPoints }}</dd>
        </div>
        <div>
          <dt>撤销奖励积分</dt>
          <dd>{{ result.reversedRewardPoints }}</dd>
        </div>
        <div>
          <dt>返还优惠券</dt>
          <dd>{{ result.returnedCouponIds?.length }} 张</dd>
        </div>
      </dl>
      <TestPaymentControl
        v-if="application.refundId && result.channel !== 'BALANCE' && result.mode === 'TEST'"
        :business-id="application.refundId"
        kind="REFUND"
        @resolved="load()"
      />
      <button
        v-if="
          result.status !== 'SUCCEEDED' ||
          ['PENDING', 'UNKNOWN'].includes(result.marketingCompensationStatus || '')
        "
        class="button"
        @click="load()"
      >
        查询最新结果
      </button>
    </template>
  </section>
</template>
