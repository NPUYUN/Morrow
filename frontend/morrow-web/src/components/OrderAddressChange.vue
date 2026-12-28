<script setup lang="ts">
import { computed, ref, onUnmounted, watch } from 'vue'
import { ApiError, request, errorMessage, operationState } from '../api/client'
import { tradeApi, type OrderDetail, type Address } from '../api/trade'
import { useSession } from '../stores/session'
import { isDecimalId } from '../lib/checkout'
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
const usableAddresses = computed(() =>
  addresses.value.filter(
    (address) =>
      isDecimalId(address.provinceId) && isDecimalId(address.cityId) && isDecimalId(address.areaId),
  ),
)
const incompleteAddressCount = computed(() => addresses.value.length - usableAddresses.value.length)
let alive = true,
  epoch = 0,
  pending: { addressId: string; reason: string; version: number } | undefined
const owner = () => `${session.sessionId}:${props.order.orderId}:${epoch}`
async function choose() {
  if (unknown.value) return
  const current = owner()
  busy.value = true
  error.value = ''
  open.value = false
  addresses.value = []
  addressId.value = ''
  try {
    const result = await tradeApi.addresses()
    if (alive && current === owner()) {
      addresses.value = result
      const selected = usableAddresses.value.find((address) => address.addrId === addressId.value)
      addressId.value =
        selected?.addrId ||
        usableAddresses.value.find((address) => address.isDefault === 1)?.addrId ||
        usableAddresses.value[0]?.addrId ||
        ''
      error.value = ''
      open.value = true
    }
  } catch (e) {
    if (alive && current === owner())
      error.value =
        e instanceof ApiError && e.status === 404
          ? '地址读取结果不存在或已失效，请返回地址管理刷新后重试。'
          : errorMessage(e)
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
    if (!pending && !usableAddresses.value.some((address) => address.addrId === body.addressId))
      throw new Error('该历史地址缺少完整地区信息，请先在地址管理中补全后再修改订单。')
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
      error.value =
        e instanceof ApiError && e.status === 404
          ? '所选地址已失效或不可访问，请刷新地址后重新选择；订单未修改。'
          : errorMessage(e)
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
        <option v-for="address in usableAddresses" :key="address.addrId" :value="address.addrId">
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
      <p v-if="!addresses.length" class="merchant-warning" role="status">
        地址簿为空，请先添加完整地区地址。
        <RouterLink to="/account/addresses?from=order-change">前往地址管理</RouterLink>
      </p>
      <p v-else-if="!usableAddresses.length" class="merchant-warning" role="status">
        地址簿中的地址都缺少完整地区信息，暂不能用于改址。请补全后返回。
        <RouterLink to="/account/addresses?from=order-change">前往地址管理</RouterLink>
      </p>
      <p v-else-if="incompleteAddressCount" class="muted" role="status">
        已隐藏 {{ incompleteAddressCount }} 条地区信息不完整的历史地址。
        <RouterLink to="/account/addresses?from=order-change">补全地址</RouterLink>
      </p>
      <button class="button" :disabled="busy || !usableAddresses.length || !addressId">
        {{ unknown ? '使用原请求恢复' : '确认修改' }}
      </button>
    </form>
  </section>
</template>
