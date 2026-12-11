<script setup lang="ts">
import { ref, watch } from 'vue'
import { request, errorMessage, operationState } from '../../api/client'
import { siteStorageKey } from '../../lib/site'
const props = defineProps<{
  userId: string
  points: {
    availablePoints: number
    reservedPoints: number
    ledgerBalance: number
    version: number
  }
  token: string
  authorize: () => Promise<boolean>
}>()
const emit = defineEmits<{ refresh: [] }>()
type Intent = {
  key: string
  body: { userId: string; delta: number; reason: string; expiresAt: string | null; version: number }
}
const delta = ref(''),
  reason = ref(''),
  expiry = ref(''),
  busy = ref(false),
  notice = ref(''),
  pending = ref<Intent>()
let generation = 0
const marker = () => siteStorageKey(`points.adjust.${props.token}.${props.userId}`)
watch(
  () => [props.token, props.userId],
  () => {
    generation++
    delta.value = ''
    reason.value = ''
    expiry.value = ''
    notice.value = ''
    try {
      pending.value = JSON.parse(sessionStorage.getItem(marker()) || 'null') || undefined
    } catch {
      pending.value = undefined
    }
  },
  { immediate: true },
)
async function save() {
  if (busy.value || !Number.isSafeInteger(props.points.version) || props.points.version < 1) return
  const current = generation,
    storage = marker()
  busy.value = true
  notice.value = ''
  try {
    if (!(await props.authorize())) return
    if (!pending.value) {
      const value = Number(delta.value),
        time = expiry.value ? new Date(expiry.value) : null
      if (
        !/^-?\d+$/.test(delta.value) ||
        !Number.isSafeInteger(value) ||
        value === 0 ||
        Math.abs(value) > 1000000 ||
        !reason.value.trim()
      )
        throw new Error('填写非零整数积分和纠错依据，变动不超过1000000。')
      if (value > 0 && time && (!Number.isFinite(time.getTime()) || time.getTime() <= Date.now()))
        throw new Error('请选择将来的到期时间。')
      pending.value = {
        key: crypto.randomUUID(),
        body: {
          userId: props.userId,
          delta: value,
          reason: reason.value.trim(),
          expiresAt: value > 0 && time ? time.toISOString() : null,
          version: props.points.version,
        },
      }
      sessionStorage.setItem(storage, JSON.stringify(pending.value))
    }
    await request('POST', '/mall4cloud_user/p/points/adjustments', {
      expectedSession: props.token,
      data: pending.value.body,
      headers: { 'Idempotency-Key': pending.value.key },
    })
    if (current !== generation) return
    sessionStorage.removeItem(storage)
    pending.value = undefined
    notice.value = '积分纠错流水已记录。'
    delta.value = ''
    reason.value = ''
    emit('refresh')
  } catch (error) {
    if (current === generation) {
      notice.value = errorMessage(error)
      if (operationState(error) === 'REJECTED') {
        sessionStorage.removeItem(storage)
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
    <h2>积分纠错</h2>
    <p>
      账面 {{ points.ledgerBalance }} · 可用 {{ points.availablePoints }} · 预留
      {{ points.reservedPoints }}
    </p>
    <label class="managed-field"
      >变动积分<input v-model="delta" inputmode="numeric" :disabled="busy || !!pending"
    /></label>
    <label class="managed-field"
      >纠错依据<textarea v-model="reason" maxlength="500" :disabled="busy || !!pending" />
    </label>
    <label v-if="Number(delta) > 0" class="managed-field"
      >新积分到期时间（留空为365天）<input
        v-model="expiry"
        type="datetime-local"
        :disabled="busy || !!pending"
    /></label>
    <button class="button primary" :disabled="busy || !Number.isSafeInteger(points.version)">
      {{ pending ? '恢复原纠错请求' : '确认记录纠错流水' }}
    </button>
    <p v-if="notice" role="status">{{ notice }}</p>
  </form>
</template>
