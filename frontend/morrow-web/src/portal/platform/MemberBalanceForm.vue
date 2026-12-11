<script setup lang="ts">
import { ref, watch } from 'vue'
import { request, errorMessage, operationState } from '../../api/client'
import { money, toCents } from '../../lib/money'
import { siteStorageKey } from '../../lib/site'
const props = defineProps<{
  userId: string
  token: string
  canCredit: boolean
  authorize: (permission: string) => Promise<boolean>
}>()
type Account = {
  balanceFee: number
  availableFee: number
  reservedFee: number
  version: number
  mode: string
}
type Intent = {
  key: string
  body: { userId: string; amountFee: number; reason: string; version: number }
}
const account = ref<Account>(),
  amount = ref(''),
  reason = ref(''),
  busy = ref(false),
  notice = ref(''),
  pending = ref<Intent>()
let generation = 0
const storage = () => siteStorageKey(`balance.credit.${props.token}.${props.userId}`)
watch(
  () => [props.userId, props.token],
  () => {
    generation++
    account.value = undefined
    notice.value = ''
    amount.value = ''
    reason.value = ''
    try {
      pending.value = JSON.parse(sessionStorage.getItem(storage()) || 'null') || undefined
    } catch {
      pending.value = undefined
    }
  },
  { immediate: true },
)
async function load() {
  const current = generation
  busy.value = true
  try {
    if (!(await props.authorize('balance:read'))) return
    const value = await request<Account>(
      'GET',
      `/mall4cloud_payment/p/balance/accounts/${props.userId}`,
      { expectedSession: props.token },
    )
    if (current === generation) account.value = value
  } catch (error) {
    if (current === generation) notice.value = errorMessage(error)
  } finally {
    if (current === generation) busy.value = false
  }
}
async function credit() {
  if (busy.value || !account.value || !props.canCredit) return
  const current = generation,
    marker = storage()
  busy.value = true
  notice.value = ''
  try {
    if (!(await props.authorize('balance:test-credit'))) return
    const fee = toCents(amount.value)
    if (!pending.value) {
      if (fee === undefined || fee <= 0 || !reason.value.trim())
        throw new Error('请填写正数金额和入账原因。')
      pending.value = {
        key: crypto.randomUUID(),
        body: {
          userId: props.userId,
          amountFee: fee,
          reason: reason.value.trim(),
          version: account.value.version,
        },
      }
      sessionStorage.setItem(marker, JSON.stringify(pending.value))
    }
    const value = await request<Account>('POST', '/mall4cloud_payment/p/balance/test-credits', {
      expectedSession: props.token,
      data: pending.value.body,
      headers: { 'Idempotency-Key': pending.value.key },
    })
    if (current !== generation) return
    sessionStorage.removeItem(marker)
    pending.value = undefined
    account.value = value
    amount.value = ''
    reason.value = ''
    notice.value = 'TEST入账已记入真实余额账本。'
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
  <section class="managed-panel">
    <h2>余额资金</h2>
    <button class="button" :disabled="busy" @click="load">读取账户</button>
    <template v-if="account">
      <p>
        余额 {{ money(account.balanceFee) }} · 可用 {{ money(account.availableFee) }} · 预留
        {{ money(account.reservedFee) }}
      </p>
      <form v-if="canCredit && account.mode === 'TEST'" @submit.prevent="credit">
        <label class="managed-field"
          >TEST入账金额（元）<input
            v-model="amount"
            inputmode="decimal"
            :disabled="busy || !!pending"
        /></label>
        <label class="managed-field"
          >原因<input v-model="reason" maxlength="200" :disabled="busy || !!pending"
        /></label>
        <button class="button primary" :disabled="busy">
          {{ pending ? '恢复原入账请求' : '确认TEST入账' }}
        </button>
      </form>
    </template>
    <p v-if="notice" role="status">{{ notice }}</p>
  </section>
</template>
