<script setup lang="ts">
import { ref, watch } from 'vue'
import { request, errorMessage, operationState } from '../../api/client'
import { siteStorageKey } from '../../lib/site'
const props = defineProps<{
  shopId: string
  version: number
  status: string
  token: string
  authorize: () => Promise<boolean>
}>()
const emit = defineEmits<{ refresh: [] }>()
type Intent = { key: string; body: { version: number; status: string; reason: string } }
const status = ref(props.status),
  reason = ref(''),
  busy = ref(false),
  notice = ref(''),
  pending = ref<Intent>()
let generation = 0
const storage = () => siteStorageKey(`shop.status.${props.token}.${props.shopId}`)
watch(
  () => [props.shopId, props.version, props.token],
  () => {
    generation++
    busy.value = false
    reason.value = ''
    status.value = props.status
    notice.value = ''
    try {
      pending.value = JSON.parse(sessionStorage.getItem(storage()) || 'null') || undefined
      if (pending.value) {
        status.value = pending.value.body.status
        reason.value = pending.value.body.reason
      }
    } catch {
      pending.value = undefined
    }
  },
  { immediate: true },
)
async function save() {
  if (busy.value) return
  const current = generation,
    marker = storage()
  busy.value = true
  notice.value = ''
  try {
    if (!(await props.authorize()) || current !== generation) return
    if (!pending.value) {
      if (status.value === props.status) return
      if (!reason.value.trim()) throw new Error('请填写经营状态变更原因。')
      pending.value = {
        key: crypto.randomUUID(),
        body: { version: props.version, status: status.value, reason: reason.value.trim() },
      }
      sessionStorage.setItem(marker, JSON.stringify(pending.value))
    }
    await request('POST', `/mall4cloud_multishop/platform/shops/${props.shopId}/business-status`, {
      expectedSession: props.token,
      data: pending.value.body,
      headers: { 'Idempotency-Key': pending.value.key },
    })
    if (current !== generation) return
    sessionStorage.removeItem(marker)
    pending.value = undefined
    reason.value = ''
    notice.value = '经营状态已更新。'
    emit('refresh')
  } catch (error) {
    if (current === generation) {
      notice.value = errorMessage(error)
      if (operationState(error) === 'REJECTED') {
        sessionStorage.removeItem(marker)
        pending.value = undefined
      }
    }
  } finally {
    if (current === generation) busy.value = false
  }
}
</script>
<template>
  <form class="managed-panel" @submit.prevent="save">
    <h2>经营状态</h2>
    <label class="managed-field"
      >状态<select v-model="status" :disabled="busy || !!pending">
        <option value="OPEN">营业</option>
        <option value="CLOSED">暂停营业</option>
        <option v-if="props.status === 'NOT_OPEN'" value="NOT_OPEN">待激活</option>
      </select></label
    >
    <label class="managed-field"
      >原因<input v-model="reason" maxlength="500" :disabled="busy || !!pending"
    /></label>
    <p v-if="status === 'CLOSED' && props.status !== 'CLOSED'">
      暂停营业后无法接收新订单，已有订单仍需履约和处理售后。
    </p>
    <button class="button primary" :disabled="busy || (!pending && status === props.status)">
      {{ pending ? '重试上次变更' : '更新经营状态' }}
    </button>
    <p v-if="notice" role="status">{{ notice }}</p>
  </form>
</template>
