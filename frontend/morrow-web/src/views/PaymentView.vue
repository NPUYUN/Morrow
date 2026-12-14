<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import QRCode from 'qrcode'
import { prototypeMode } from '../lib/mode'
import { portalApi } from '../portal/api'
import { useRoute } from 'vue-router'
import { tradeApi, type PaymentGroup, type PaymentAttempt, type OrderDetail } from '../api/trade'
import { ambiguousResult, errorMessage } from '../api/client'
import {
  displayTime,
  idempotencyKey,
  normalizePaymentStatus,
  paymentLink,
  paymentStatus,
} from '../lib/trade'
import { money } from '../lib/money'
import ProductImage from '../components/ProductImage.vue'
import PageState from '../components/PageState.vue'
const route = useRoute()
const group = ref<PaymentGroup>(),
  attempt = ref<PaymentAttempt>(),
  selected = ref(''),
  loading = ref(true),
  busy = ref(false),
  checking = ref(false),
  error = ref(''),
  actionError = ref('')
const labels: Record<string, string> = {
  ALIPAY: '支付宝',
  WECHAT: '微信支付',
  PAYPAL: 'PayPal',
  BALANCE: '余额支付',
}
const summary = ref<{ id: string; order: OrderDetail }[]>([])
const commonMode = computed(() => {
  const modes = [...new Set(group.value?.channels.map((channel) => channel.mode) || [])]
  return modes.length === 1 ? modes[0] : undefined
})
const status = computed(() => {
  const groupStatus = normalizePaymentStatus(group.value?.status)
  if (['SUCCEEDED', 'CLOSED'].includes(groupStatus)) return groupStatus
  if (uncertain.value || groupStatus === 'UNKNOWN') return 'UNKNOWN'
  const attemptStatus = attempt.value ? normalizePaymentStatus(attempt.value.status) : groupStatus
  return attemptStatus === 'SUCCEEDED' ? 'PROCESSING' : attemptStatus
})
const terminal = computed(() => ['SUCCEEDED', 'CLOSED'].includes(status.value))
const link = computed(() => paymentLink(attempt.value?.action?.url))
const currentChannel = computed(() =>
  group.value?.channels.find((channel) => channel.code === selected.value),
)
const qrImage = ref(''),
  uncertain = ref(false)
const channelLocked = computed(
  () =>
    busy.value ||
    uncertain.value ||
    ['UNKNOWN', 'PROCESSING'].includes(status.value) ||
    Boolean(attempt.value && status.value === 'PENDING'),
)
const canPay = computed(
  () =>
    !busy.value &&
    !terminal.value &&
    currentChannel.value?.enabled &&
    (uncertain.value ||
      (!['UNKNOWN', 'PROCESSING'].includes(status.value) &&
        !(attempt.value && status.value === 'PENDING'))),
)
watch(
  () => attempt.value?.action,
  async (action) => {
    qrImage.value = ''
    if (action?.type === 'QR' && action.url && action.url.length <= 2000) {
      try {
        qrImage.value = await QRCode.toDataURL(action.url, {
          width: 240,
          margin: 2,
          errorCorrectionLevel: 'M',
        })
      } catch {
        actionError.value = '支付二维码无法生成，请查询支付状态后重试。'
      }
    }
  },
)
let timer: ReturnType<typeof setInterval> | undefined
let disposed = false
const attemptKey = `morrow.paymentAttempt.${String(route.params.id)}`
const intentKey = `${attemptKey}.intent`
async function load() {
  loading.value = true
  error.value = ''
  try {
    group.value = await tradeApi.group(String(route.params.id))
    void Promise.allSettled(
      (group.value.orderIds || []).map(async (id) => ({
        id: String(id),
        order: await tradeApi.order(id),
      })),
    ).then((results) => {
      if (!disposed)
        summary.value = results.flatMap((r) =>
          r.status === 'fulfilled' && r.value.order ? [r.value] : [],
        )
    })
    selected.value = group.value.channels.find((channel) => channel.enabled)?.code || ''
    try {
      const saved = JSON.parse(sessionStorage.getItem(intentKey) || 'null')
      if (
        saved?.channel &&
        group.value.channels.some((channel) => channel.code === saved.channel)
      ) {
        selected.value = saved.channel
        uncertain.value = Boolean(saved.uncertain)
      }
    } catch {
      sessionStorage.removeItem(intentKey)
    }
    const pending = sessionStorage.getItem(attemptKey)
    if (pending) attempt.value = await tradeApi.attemptStatus(pending)
  } catch (reason) {
    error.value = errorMessage(reason)
  } finally {
    loading.value = false
  }
}
async function check() {
  if (checking.value || !group.value || disposed) return
  checking.value = true
  actionError.value = ''
  try {
    if (attempt.value) {
      const result = await tradeApi.attemptStatus(attempt.value.attemptId)
      attempt.value = { ...attempt.value, ...result, action: result.action || attempt.value.action }
    }
    group.value = await tradeApi.group(String(route.params.id))
  } catch (reason) {
    if (!disposed) actionError.value = errorMessage(reason)
  } finally {
    checking.value = false
  }
}
async function pay() {
  if (!canPay.value || !selected.value) return
  busy.value = true
  actionError.value = ''
  try {
    const retryScope = attempt.value?.status === 'FAILED' ? `.after-${attempt.value.attemptId}` : ''
    const key = idempotencyKey(`payment.${route.params.id}.${selected.value}${retryScope}`)
    sessionStorage.setItem(intentKey, JSON.stringify({ channel: selected.value, uncertain: true }))
    const result = await tradeApi.attempt(String(route.params.id), selected.value, key)
    if (!result.attemptId) throw new Error('支付受理结果暂未确认，请重试本次支付。')
    attempt.value = result
    uncertain.value = false
    sessionStorage.setItem(attemptKey, String(result.attemptId))
    sessionStorage.setItem(intentKey, JSON.stringify({ channel: selected.value, uncertain: false }))
    // Even a successful attempt is followed by a fresh authoritative group query.
    await check()
  } catch (reason) {
    uncertain.value = ambiguousResult(reason)
    sessionStorage.setItem(
      intentKey,
      JSON.stringify({ channel: selected.value, uncertain: uncertain.value }),
    )
    actionError.value = `${errorMessage(reason)} 请查询支付结果或重试本次支付。`
  } finally {
    busy.value = false
  }
}
async function simulate() {
  if (busy.value) return
  busy.value = true
  try {
    await portalApi.updateMember('simulate-payment', { paymentGroupId: String(route.params.id) })
    await check()
  } catch (reason) {
    actionError.value = errorMessage(reason)
  } finally {
    busy.value = false
  }
}
function visible() {
  if (document.visibilityState === 'visible') check()
}
onMounted(async () => {
  await load()
  if (!disposed) {
    timer = setInterval(() => {
      if (document.visibilityState === 'visible' && !terminal.value) check()
    }, 5000)
    document.addEventListener('visibilitychange', visible)
  }
})
onUnmounted(() => {
  disposed = true
  clearInterval(timer)
  document.removeEventListener('visibilitychange', visible)
})
</script>
<template>
  <h1>收银台</h1>
  <div v-if="loading" class="detail-loading" role="status">正在查询支付信息…</div>
  <PageState v-else-if="error" title="支付信息暂时无法加载" :message="error" error @retry="load" />
  <section v-else-if="group" class="payment-panel trade-section">
    <div class="payment-heading">
      <h2 role="status">{{ paymentStatus(status) }}</h2>
      <strong class="price">{{ money(group.payableFee) }}</strong>
    </div>
    <dl class="payment-meta">
      <div>
        <dt>支付单号</dt>
        <dd>{{ group.paymentGroupId }}</dd>
      </div>
      <div>
        <dt>支付截止</dt>
        <dd>{{ displayTime(group.expiresAt) }}</dd>
      </div>
    </dl>
    <details v-if="summary.length" class="payment-summary" open>
      <summary>
        本次购买 · {{ summary.reduce((n, entry) => n + entry.order.totalNum, 0) }} 件商品
      </summary>
      <div v-for="entry in summary" :key="entry.id">
        <RouterLink :to="`/orders/${entry.id}`">{{ entry.order.shopName }} · 查看订单</RouterLink>
        <div v-for="item in entry.order.orderItems" :key="item.orderItemId" class="trade-item">
          <ProductImage :src="item.pic" :alt="item.spuName" />
          <div>
            <h3>{{ item.spuName }}</h3>
            <p>{{ item.skuName }} × {{ item.count }}</p>
          </div>
          <strong>{{ money(item.price * item.count) }}</strong>
        </div>
      </div>
    </details>
    <template v-if="!terminal"
      ><fieldset class="channel-list">
        <legend>支付方式</legend>
        <label
          v-for="channel in group.channels"
          :key="channel.code"
          :class="{ selected: selected === channel.code, unavailable: !channel.enabled }"
          ><input
            v-model="selected"
            name="payment-channel"
            type="radio"
            :value="channel.code"
            :disabled="!channel.enabled || channelLocked"
          /><span>{{ labels[channel.code] || channel.code }}</span
          ><span v-if="!commonMode && channel.mode !== 'LIVE'" class="channel-mode">{{
            channel.mode === 'TEST' ? '测试通道' : '官方沙箱'
          }}</span
          ><small v-if="!channel.enabled">{{
            channel.unavailableReason || '暂不可用'
          }}</small></label
        >
      </fieldset>
      <p v-if="commonMode && commonMode !== 'LIVE'" class="muted">
        {{ commonMode === 'TEST' ? '当前为测试支付，不会真实扣款。' : '当前为官方沙箱支付。' }}
      </p>
      <p v-if="attempt && status === 'PENDING'" class="payment-note" role="status">
        支付已发起，请完成付款；结果会自动更新。
      </p>
      <p v-if="!group.channels.some((channel) => channel.enabled)" class="field-error">
        当前没有可用的支付方式。
      </p>
      <p v-if="status === 'UNKNOWN' || status === 'PROCESSING'" class="payment-note">
        支付结果尚未确认，请先查询，避免重复支付。
      </p>
      <p v-if="attempt?.failureReason" class="field-error">{{ attempt.failureReason }}</p>
      <p v-if="actionError" class="field-error" role="alert">{{ actionError }}</p>
      <div v-if="qrImage && status === 'PENDING'" class="payment-qr">
        <img :src="qrImage" alt="支付二维码" width="240" height="240" />
        <p>
          {{
            prototypeMode
              ? '演示环境，不会真实扣款。'
              : '请使用所选支付方式扫码，完成后查询支付结果。'
          }}
        </p>
      </div>
      <div class="payment-actions">
        <button v-if="prototypeMode" class="button" :disabled="busy" @click="simulate">
          模拟完成支付
        </button>
        <button class="button primary" :disabled="!canPay" @click="pay">
          {{
            busy
              ? '正在受理…'
              : uncertain
                ? '重试本次支付'
                : attempt && status === 'PENDING'
                  ? '等待付款'
                  : attempt
                    ? status === 'FAILED'
                      ? '重新支付'
                      : '重试本次支付'
                    : '确认支付'
          }}</button><button class="button" :disabled="checking" @click="check">
          {{ checking ? '正在查询…' : '查询支付结果' }}</button
        ><a
          v-if="link && status === 'PENDING'"
          class="button"
          :href="link"
          target="_blank"
          rel="noopener noreferrer"
          >打开支付页面</a
        >
      </div></template
    >
    <p v-else-if="status === 'SUCCEEDED'" class="success-message">
      支付结果已确认，可到订单查看履约进度。
    </p>
    <p v-else>支付已关闭，请到订单查看当前状态。</p>
    <RouterLink to="/orders" class="button">查看订单</RouterLink>
  </section>
</template>
