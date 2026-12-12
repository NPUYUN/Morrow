<script setup lang="ts">
import { ref, watch } from 'vue'
import { request, errorMessage } from '../api/client'
import { money } from '../lib/money'
import { sendConsumerIntent, useConsumerProjection } from '../live/useConsumerProjection'
const props = defineProps<{ businessId: string; kind: 'PAYMENT' | 'REFUND' }>()
const emit = defineEmits<{ resolved: [] }>()
type State = { status: string; amountFee: number; currency: string; version: number; mode: 'TEST' }
const base = '/mall4cloud_payment/a/payment'
const path = () =>
  props.kind === 'PAYMENT'
    ? `${base}/attempts/${encodeURIComponent(props.businessId)}/test-result`
    : `${base}/test-refunds/${encodeURIComponent(props.businessId)}`
const read = useConsumerProjection(
  (signal) => request<State>('GET', path(), { signal }),
  () => `${props.kind}:${props.businessId}`,
)
const busy = ref(false),
  notice = ref('')
watch(
  () => props.businessId,
  () => {
    notice.value = ''
  },
)
async function outcome(value: string) {
  if (busy.value || !read.value.value) return
  busy.value = true
  notice.value = ''
  try {
    const currentPath = path()
    await sendConsumerIntent(
      `test.${props.kind}.${props.businessId}`,
      { outcome: value, version: read.value.value.version },
      (data, key) =>
        request<State>('POST', currentPath, { data, headers: { 'Idempotency-Key': key } }),
    )
    await read.load()
    emit('resolved')
  } catch (reason) {
    notice.value = errorMessage(reason)
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <details class="trade-section">
    <summary>本笔 TEST {{ kind === 'PAYMENT' ? '支付' : '退款' }}</summary>
    <p v-if="read.loading.value" role="status">正在读取测试渠道状态…</p>
    <p v-else-if="read.error.value" role="alert">
      {{ read.error.value }} <button class="text-button" @click="read.load">重新读取</button>
    </p>
    <template v-else-if="read.value.value">
      <p>
        {{ read.value.value.status }} · {{ money(read.value.value.amountFee) }}
        {{ read.value.value.currency }}
      </p>
      <div
        v-if="['PENDING', 'UNKNOWN', 'PROCESSING'].includes(read.value.value.status)"
        class="form-actions"
      >
        <button class="button primary" :disabled="busy" @click="outcome('SUCCEEDED')">
          确认测试成功
        </button>
        <button class="button" :disabled="busy" @click="outcome('FAILED')">确认测试失败</button>
        <button class="button" :disabled="busy" @click="outcome('UNKNOWN')">模拟结果待确认</button>
      </div>
      <p>仅控制本机测试渠道。本笔业务仍由支付服务查证并结算。</p>
    </template>
    <p v-if="notice" role="status">{{ notice }}</p>
  </details>
</template>
