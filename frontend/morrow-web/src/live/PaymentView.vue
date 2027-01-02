<script setup lang="ts">
import { Wallet, Card, ChatDotRound, Coins } from '../consumer/icons'
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import TestPaymentControl from '../components/TestPaymentControl.vue'
import QRCode from 'qrcode'
import { ApiError, errorMessage, operationState } from '../api/client'
import { tradeApi, type OrderDetail, type PaymentAttempt, type PaymentGroup } from '../api/trade'
import {
  closeGroupReason,
  displayTime,
  idempotencyKey,
  markIntentState,
  normalizePaymentStatus,
  paymentGroupStatus,
  paymentLink,
  paymentStatus,
} from '../lib/trade'
import { money } from '../lib/money'
import { siteStorageKey } from '../lib/site'
import PageState from '../components/PageState.vue'
import ProductImage from '../components/ProductImage.vue'

const route = useRoute(),
  router = useRouter()
const group = ref<PaymentGroup>(),
  attempt = ref<PaymentAttempt>(),
  selected = ref(''),
  password = ref('')
const loading = ref(true),
  busy = ref(false),
  checking = ref(false),
  error = ref(''),
  message = ref(''),
  uncertain = ref(false)
const summaryOrders = ref<OrderDetail[]>([]),
  summaryLoading = ref(false),
  summaryError = ref('')
let summaryGeneration = 0
const labels: Record<string, string> = {
  ALIPAY: '支付宝',
  WECHAT: '微信支付',
  PAYPAL: 'PayPal',
  BALANCE: '余额支付',
}
const groupId = computed(() => String(route.params.id))
const attemptStorageKey = computed(() => siteStorageKey(`payment.attempt.${groupId.value}`))
const intentStorageKey = computed(() => siteStorageKey(`payment.intent.${groupId.value}`))
const revisionStorageKey = computed(() => siteStorageKey(`payment.revision.${groupId.value}`))
const status = computed(() => {
  const resolved = paymentGroupStatus(
    group.value?.status,
    attempt.value ? (attempt.value.status ?? 'UNKNOWN') : undefined,
  )
  if (
    uncertain.value &&
    normalizePaymentStatus(attempt.value?.status) !== 'SUCCEEDED' &&
    !['SUCCEEDED', 'CLOSED'].includes(resolved)
  )
    return 'UNKNOWN'
  return resolved
})
const terminal = computed(() => ['SUCCEEDED', 'CLOSED'].includes(status.value))
const currentChannel = computed(() =>
  group.value?.channels.find((channel) => channel.code === selected.value),
)
const link = computed(() => paymentLink(attempt.value?.action?.url))
const qrImage = ref('')
watch(
  () => attempt.value?.action,
  async (action) => {
    qrImage.value = ''
    if (action?.type !== 'QR' || !action.url || action.url.length > 2000) return
    try {
      const image = await QRCode.toDataURL(action.url, { width: 240, margin: 2 })
      if (attempt.value?.action?.url === action.url) qrImage.value = image
    } catch {
      /* A failed QR render leaves the query controls available. */
    }
  },
)
function acceptAttempt(next: PaymentAttempt) {
  const previous = attempt.value
  if (previous?.attemptId === next.attemptId && next.status === 'PENDING' && !next.action)
    next = { ...next, action: previous.action }
  attempt.value = next
}
const activeChannel = ref('')
const canPay = computed(() =>
  Boolean(
    (!attempt.value || ['FAILED', 'CLOSED'].includes(attempt.value.status)) &&
    group.value &&
    !busy.value &&
    !terminal.value &&
    !uncertain.value &&
    currentChannel.value?.enabled &&
    !['PROCESSING', 'UNKNOWN'].includes(normalizePaymentStatus(group.value.status)) &&
    (!attempt.value || ['FAILED', 'CLOSED'].includes(normalizePaymentStatus(attempt.value.status))),
  ),
)
const canRetrySameRequest = computed(
  () =>
    uncertain.value &&
    Boolean(activeChannel.value) &&
    !busy.value &&
    (activeChannel.value !== 'BALANCE' || Boolean(password.value)),
)

async function load() {
  loading.value = true
  error.value = ''
  try {
    group.value = await tradeApi.group(groupId.value)
    void loadSummary(group.value, group.value.status === 'SUCCEEDED')
    const savedIntent = JSON.parse(sessionStorage.getItem(intentStorageKey.value) || 'null') as {
      channel?: string
      uncertain?: boolean
    } | null
    selected.value =
      savedIntent?.channel || group.value.channels.find((channel) => channel.enabled)?.code || ''
    activeChannel.value = savedIntent?.channel || ''
    uncertain.value = Boolean(savedIntent?.uncertain)
    const attemptId = sessionStorage.getItem(attemptStorageKey.value)
    if (attemptId) acceptAttempt(await tradeApi.attemptStatus(attemptId))
    reconcileStatus()
  } catch (reason) {
    error.value = errorMessage(reason)
  } finally {
    loading.value = false
  }
}

function reconcileStatus() {
  if (!group.value) return
  const attemptStatus = normalizePaymentStatus(attempt.value?.status)
  const groupStatus = normalizePaymentStatus(group.value.status)
  if (groupStatus === 'SUCCEEDED' || groupStatus === 'CLOSED') {
    uncertain.value = false
    sessionStorage.setItem(
      intentStorageKey.value,
      JSON.stringify({
        channel: activeChannel.value || attempt.value?.channel || selected.value,
        uncertain: false,
      }),
    )
    markIntentState(`payment-${groupId.value}`, 'COMPLETED')
  } else if (
    attempt.value &&
    (attemptStatus === 'SUCCEEDED' || ['UNKNOWN', 'PROCESSING'].includes(attemptStatus))
  ) {
    // An attempt result is not settlement confirmation; keep this payment intent frozen and query.
    uncertain.value = true
    sessionStorage.setItem(
      intentStorageKey.value,
      JSON.stringify({
        channel: activeChannel.value || attempt.value?.channel || selected.value,
        uncertain: true,
      }),
    )
    markIntentState(
      `payment-${groupId.value}`,
      attemptStatus === 'UNKNOWN' ? 'UNKNOWN' : 'PROCESSING',
    )
  } else if (attemptStatus === 'FAILED' || attemptStatus === 'CLOSED') {
    uncertain.value = false
    sessionStorage.setItem(
      intentStorageKey.value,
      JSON.stringify({
        channel: activeChannel.value || attempt.value?.channel || selected.value,
        uncertain: false,
      }),
    )
    markIntentState(`payment-${groupId.value}`, 'COMPLETED')
  }
}

async function loadSummary(current: PaymentGroup, force = false) {
  if (!force && summaryOrders.value.length === current.orderIds.length && !summaryError.value)
    return
  const generation = ++summaryGeneration
  const expectedGroupId = current.paymentGroupId
  summaryLoading.value = true
  summaryError.value = ''
  summaryOrders.value = []
  try {
    const rows = await Promise.all(current.orderIds.map((id) => tradeApi.order(id)))
    if (
      generation === summaryGeneration &&
      group.value?.paymentGroupId === expectedGroupId &&
      !disposed
    )
      summaryOrders.value = rows
  } catch (reason) {
    if (generation === summaryGeneration && !disposed) summaryError.value = errorMessage(reason)
  } finally {
    if (generation === summaryGeneration && !disposed) summaryLoading.value = false
  }
}

async function check() {
  if (checking.value || !group.value) return
  checking.value = true
  message.value = ''
  try {
    const savedAttempt = sessionStorage.getItem(attemptStorageKey.value)
    if (savedAttempt) acceptAttempt(await tradeApi.attemptStatus(savedAttempt))
    group.value = await tradeApi.group(groupId.value)
    void loadSummary(group.value, group.value.status === 'SUCCEEDED')
    reconcileStatus()
  } catch (reason) {
    message.value = errorMessage(reason)
  } finally {
    checking.value = false
  }
}

function currentRevision() {
  return Number(sessionStorage.getItem(revisionStorageKey.value) || '0')
}
function intent(channel: string) {
  return {
    channel,
    previousAttemptId:
      attempt.value && ['FAILED', 'CLOSED'].includes(attempt.value.status)
        ? attempt.value.attemptId
        : null,
    revision: currentRevision(),
  }
}

async function pay(useSameRequest = false) {
  const channel = useSameRequest ? activeChannel.value : selected.value
  if (
    (!useSameRequest && !canPay.value) ||
    (useSameRequest && !canRetrySameRequest.value) ||
    !channel
  )
    return
  if (channel === 'BALANCE' && !password.value) {
    message.value = '请输入余额支付密码。'
    return
  }
  busy.value = true
  message.value = ''
  error.value = ''
  activeChannel.value = channel
  const scope = `payment-${groupId.value}`
  const requestIntent = intent(channel)
  try {
    const key = idempotencyKey(scope, requestIntent)
    markIntentState(scope, 'PROCESSING')
    sessionStorage.setItem(intentStorageKey.value, JSON.stringify({ channel, uncertain: true }))
    const result = await tradeApi.attempt(
      groupId.value,
      channel,
      key,
      channel === 'BALANCE' ? password.value : undefined,
    )
    password.value = ''
    if (!result.attemptId)
      throw new ApiError('支付请求已发送，请查询支付组状态。', 'A00005', 500, {
        operationState: 'UNKNOWN',
        retryable: true,
      })
    acceptAttempt(result)
    sessionStorage.setItem(attemptStorageKey.value, result.attemptId)
    uncertain.value = ['UNKNOWN', 'PROCESSING'].includes(result.status)
    markIntentState(
      scope,
      uncertain.value ? (result.status === 'UNKNOWN' ? 'UNKNOWN' : 'PROCESSING') : 'COMPLETED',
    )
    sessionStorage.setItem(
      intentStorageKey.value,
      JSON.stringify({ channel, uncertain: uncertain.value }),
    )
    await check()
  } catch (reason) {
    password.value = ''
    const state = operationState(reason) || 'UNKNOWN'
    markIntentState(scope, state)
    uncertain.value = state === 'UNKNOWN' || state === 'PROCESSING'
    if (state === 'REJECTED')
      sessionStorage.setItem(revisionStorageKey.value, String(currentRevision() + 1))
    sessionStorage.setItem(
      intentStorageKey.value,
      JSON.stringify({ channel, uncertain: uncertain.value }),
    )
    message.value = uncertain.value
      ? `${errorMessage(reason)} 请查询本次支付结果，暂时不要重复支付。`
      : errorMessage(reason)
  } finally {
    busy.value = false
  }
}

async function closeGroup() {
  if (!group.value || busy.value || uncertain.value || group.value.status === 'SUCCEEDED') return
  busy.value = true
  message.value = ''
  error.value = ''
  const scope = `close-group-${groupId.value}`
  const payload = { version: group.value.version, reason: closeGroupReason }
  try {
    const key = idempotencyKey(scope, payload)
    markIntentState(scope, 'PROCESSING')
    const result = await tradeApi.closeGroup(groupId.value, payload, key)
    markIntentState(scope, 'COMPLETED')
    if (result.replacementQuoteId) {
      await router.push(
        `/checkout?replacement=${encodeURIComponent(groupId.value)}&replacementReady=${result.canRequote ? '1' : '0'}&quoteId=${encodeURIComponent(result.replacementQuoteId)}`,
      )
    } else if (result.canRequote)
      await router.push(
        `/checkout?replacement=${encodeURIComponent(groupId.value)}&replacementReady=1`,
      )
    else {
      message.value = '关闭请求已受理，等待支付服务确认所有尝试均已关闭且未扣款。'
      await check()
    }
  } catch (reason) {
    markIntentState(scope, operationState(reason) || 'UNKNOWN')
    message.value = errorMessage(reason)
  } finally {
    busy.value = false
  }
}

let timer: ReturnType<typeof setInterval> | undefined
let disposed = false
function onVisible() {
  if (document.visibilityState === 'visible' && !terminal.value) check()
}
watch(groupId, () => {
  summaryGeneration++
  attempt.value = undefined
  uncertain.value = false
  load()
})
onMounted(async () => {
  await load()
  if (!loading.value) {
    timer = setInterval(() => {
      if (document.visibilityState === 'visible' && !terminal.value) check()
    }, 5000)
    document.addEventListener('visibilitychange', onVisible)
    window.addEventListener('focus', onVisible)
  }
})
onUnmounted(() => {
  disposed = true
  summaryGeneration++
  clearInterval(timer)
  document.removeEventListener('visibilitychange', onVisible)
  window.removeEventListener('focus', onVisible)
})
const channelSymbols: Record<string, import('vue').Component> = {
  WECHAT: ChatDotRound,
  ALIPAY: Coins,
  PAYPAL: Card,
  BALANCE: Wallet,
}
</script>

<template>
  <nav class="breadcrumb">
    <RouterLink to="/orders">我的订单</RouterLink><span>/</span><span>收银台</span>
  </nav>
  <h1>收银台</h1>
  <div v-if="loading" class="detail-loading" role="status">正在查询支付信息…</div>
  <PageState
    v-else-if="error && !group"
    title="支付信息暂时无法加载"
    :message="error"
    error
    @retry="load"
  />
  <section v-else-if="group" class="payment-panel trade-section" :data-status="status">
    <div class="payment-heading">
      <h2 role="status">{{ paymentStatus(status) }}</h2>
      <strong class="price">{{ money(group.payableFee) }}</strong>
    </div>
    <dl class="payment-meta">
      <div>
        <dt>支付组</dt>
        <dd>{{ group.paymentGroupId }}</dd>
      </div>
      <div>
        <dt>支付截止</dt>
        <dd>{{ displayTime(group.expiresAt) }}</dd>
      </div>
      <div>
        <dt>币种</dt>
        <dd>{{ group.currency }}</dd>
      </div>
    </dl>
    <details v-if="group.orderIds.length" class="payment-summary" open>
      <summary>本次订单（{{ group.orderIds.length }}）</summary>
      <p v-if="summaryLoading" role="status">正在读取订单摘要…</p>
      <p v-else-if="summaryError" class="field-error" role="alert">
        订单摘要暂时无法加载：{{ summaryError }}
      </p>
      <article v-for="order in summaryOrders" :key="order.orderId" class="payment-order-summary">
        <header>
          <strong>{{ order.shopName }}</strong>
          <RouterLink
            :to="{
              path: `/orders/${encodeURIComponent(order.orderId)}`,
              query: group.status === 'SUCCEEDED' ? { paidGroup: group.paymentGroupId } : {},
            }"
            >订单 {{ order.orderId }}</RouterLink
          >
        </header>
        <div v-for="item in order.orderItems" :key="item.orderItemId" class="trade-item">
          <ProductImage :src="item.pic" :alt="item.spuName" />
          <span>{{ item.spuName }} · {{ item.skuName }} × {{ item.count }}</span>
          <strong>{{ money(item.spuTotalAmount ?? item.price * item.count) }}</strong>
        </div>
      </article>
    </details>
    <template v-if="!terminal">
      <fieldset class="channel-list">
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
            :disabled="
              !channel.enabled ||
              ['UNKNOWN', 'PROCESSING'].includes(status) ||
              uncertain ||
              busy ||
              Boolean(attempt && !['FAILED', 'CLOSED'].includes(attempt.status))
            "
          /><span class="channel-brand" :data-channel="channel.code" aria-hidden="true"
            ><component :is="channelSymbols[channel.code] || Card" /></span
          ><span>{{ labels[channel.code] || channel.code }}</span
          ><span v-if="channel.mode !== 'LIVE'" class="channel-mode">{{
            channel.mode === 'TEST' ? '测试通道' : '官方沙箱'
          }}</span
          ><small v-if="!channel.enabled">{{
            channel.unavailableReason || '暂不可用'
          }}</small></label
        >
      </fieldset>
      <label v-if="selected === 'BALANCE'" class="form-row"
        >余额支付密码<input
          v-model="password"
          type="password"
          autocomplete="current-password"
          maxlength="20"
          :disabled="busy"
      /></label>
      <p v-if="!group.channels.some((channel) => channel.enabled)" class="field-error">
        当前没有可用支付方式。
      </p>
      <p v-if="status === 'UNKNOWN' || status === 'PROCESSING'" class="payment-note">
        支付结果尚未确认。页面只查询现有支付状态，不自动发起新的扣款请求。
      </p>
      <p v-if="attempt?.failureReason" class="field-error">{{ attempt.failureReason }}</p>
      <p v-if="message" class="payment-note" :role="uncertain ? 'alert' : 'status'">
        {{ message }}
      </p>
      <p v-if="error" class="field-error" role="alert">{{ error }}</p>
      <div v-if="qrImage && status === 'PENDING'" class="payment-qr">
        <img :src="qrImage" alt="支付二维码" width="240" height="240" />
        <p>请使用对应的支付应用扫码</p>
      </div>
      <div class="payment-actions">
        <button class="button primary" :disabled="!canPay" @click="pay()">
          {{
            busy
              ? '正在受理…'
              : attempt?.status === 'FAILED'
                ? '重新支付'
                : attempt?.status === 'PENDING'
                  ? '等待付款'
                  : '确认支付'
          }}</button><button
          v-if="canRetrySameRequest"
          class="button"
          :disabled="busy"
          @click="pay(true)"
        >
          继续查询本次支付</button
        ><button class="button" :disabled="checking || busy" @click="check">
          {{ checking ? '正在查询…' : '查询支付结果' }}</button
        ><a
          v-if="link && status === 'PENDING'"
          class="button"
          :href="link"
          target="_blank"
          rel="noopener noreferrer"
          >打开支付页面</a
        ><button class="button" :disabled="busy || uncertain" @click="closeGroup">
          关闭支付组并重新报价
        </button>
      </div>
    </template>
    <p v-else-if="status === 'SUCCEEDED'" class="success-message">
      支付服务已确认成功。<RouterLink to="/orders">查看订单</RouterLink>
    </p>
    <div v-else>
      <p>支付组已关闭。重新报价资格由支付服务确认。</p>
      <button class="button primary" :disabled="busy" @click="closeGroup">查询重新报价资格</button
      ><button class="button" :disabled="checking" @click="check">查询支付组状态</button>
    </div>
    <TestPaymentControl
      v-if="
        attempt &&
        attempt.channel !== 'BALANCE' &&
        group.channels.some(
          (channel) => channel.code === attempt?.channel && channel.mode === 'TEST',
        )
      "
      :business-id="attempt.attemptId"
      kind="PAYMENT"
      @resolved="check"
    />
    <RouterLink to="/orders" class="button">查看订单</RouterLink>
  </section>
</template>

<style scoped>
@media (max-width: 1024px), (pointer: coarse) {
  .payment-panel.trade-section .button,
  .payment-panel .form-row input,
  .payment-panel .payment-summary summary,
  .payment-panel .payment-order-summary header a,
  .route-surface.cx-task-page .breadcrumb a {
    min-height: 44px;
    scroll-margin-block: 88px;
  }
  .payment-panel .payment-order-summary header a,
  .route-surface.cx-task-page .breadcrumb a {
    display: inline-flex;
    align-items: center;
  }
  .payment-panel .form-row input {
    font-size: 16px;
  }
  .payment-panel .payment-order-summary header {
    align-items: center;
    flex-wrap: wrap;
    overflow-wrap: anywhere;
  }
  .payment-panel .payment-summary summary {
    padding-block: 10px;
  }
}
@media (max-width: 760px) {
  .payment-panel .payment-order-summary .trade-item {
    display: grid;
    grid-template-columns: 64px minmax(0, 1fr);
    align-items: start;
    gap: 6px 12px;
    overflow-wrap: anywhere;
  }
  .payment-panel .payment-order-summary .trade-item .product-image {
    grid-row: 1 / 3;
  }
  .payment-panel .payment-order-summary .trade-item > span {
    margin-left: 0;
  }
  .payment-panel .payment-order-summary .trade-item > strong {
    grid-column: 2;
  }
  .payment-panel .payment-actions .button {
    flex: 1 0 auto;
  }
}
</style>
