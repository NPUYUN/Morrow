<script setup lang="ts">
import { ref, onUnmounted, watch } from 'vue'
import { request, errorMessage, operationState } from '../api/client'
import { tradeApi, type OrderDetail, type Address } from '../api/trade'
import { useSession } from '../stores/session'
const props = defineProps<{ order: OrderDetail }>(),
  emit = defineEmits<{ refresh: [] }>(),
  session = useSession()
const addresses = ref<Address[]>([]),
  addressId = ref(''),
  reason = ref(''),
  error = ref(''),
  busy = ref(false),
  open = ref(false),
  unknown = ref(false)
let alive = true,
  epoch = 0,
  pending: { addressId: string; reason: string; version: number } | undefined
const owner = () => `${session.sessionId}:${props.order.orderId}:${epoch}`
async function choose() {
  const current = owner()
  busy.value = true
  try {
    const result = await tradeApi.addresses()
    if (alive && current === owner()) {
      addresses.value = result
      open.value = true
    }
  } catch (e) {
    if (alive && current === owner()) error.value = errorMessage(e)
  } finally {
    if (alive && current === owner()) busy.value = false
  }
}
async function save() {
  if (busy.value) return
  const current = owner()
  busy.value = true
  try {
    const body = pending || {
      addressId: addressId.value,
      reason: reason.value.trim(),
      version: props.order.version,
    }
    if (!body.addressId || !body.reason) throw new Error('请选择收货地址并填写原因。')
    pending = body
    await request('PUT', `/mall4cloud_order/a/orders/${props.order.orderId}/address`, {
      data: body,
    })
    if (alive && current === owner()) {
      pending = undefined
      unknown.value = false
      open.value = false
      emit('refresh')
    }
  } catch (e) {
    if (alive && current === owner()) {
      unknown.value = ['UNKNOWN', 'PROCESSING'].includes(operationState(e) || '')
      if (!unknown.value) pending = undefined
      error.value = errorMessage(e)
    }
  } finally {
    if (alive && current === owner()) busy.value = false
  }
}
watch(
  () => [session.sessionId, props.order.orderId],
  () => {
    epoch++
    pending = undefined
    open.value = false
    unknown.value = false
    busy.value = false
    error.value = ''
  },
)
onUnmounted(() => {
  alive = false
  epoch++
})
</script>
<template>
  <section v-if="order.status === 2" class="trade-section">
    <button class="button" :disabled="busy" @click="choose">修改收货地址</button>
    <p v-if="error" role="alert">{{ error }}</p>
    <form v-if="open" @submit.prevent="save">
      <select v-model="addressId" required :disabled="busy || unknown">
        <option value="">选择地址</option>
        <option v-for="address in addresses" :key="address.addrId" :value="address.addrId">
          {{ address.consignee }} · {{ address.province }}{{ address.city }}{{ address.area
          }}{{ address.addr }}
        </option></select
      ><textarea
        v-model="reason"
        maxlength="200"
        required
        placeholder="修改原因"
        :disabled="busy || unknown"
      />
      <p>仅限未发货且不改变已付运费的订单。</p>
      <button class="button" :disabled="busy">{{ unknown ? '使用原请求恢复' : '确认修改' }}</button>
    </form>
  </section>
</template>
