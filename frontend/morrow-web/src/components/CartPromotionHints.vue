<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { request, errorMessage } from '../api/client'
import { tradeApi, type Address } from '../api/trade'
import type { CartShop } from '../api/shop'
import { useSession } from '../stores/session'
import { money } from '../lib/money'
const props = defineProps<{ shops: CartShop[] }>()
type Hint = {
  shopId: string
  status: string
  basisFee: number
  thresholdFee: number | null
  differenceFee: number | null
  freightFee: number | null
}
const session = useSession(),
  addresses = ref<Address[]>([]),
  addressId = ref('')
const hints = ref<Hint[]>([]),
  loading = ref(false),
  error = ref(''),
  addressError = ref('')
const selected = computed(() =>
  props.shops.flatMap((shop) => shop.shopCartItem).filter((item) => item.isChecked === 1),
)
let controller: AbortController | undefined, addressController: AbortController | undefined
watch(
  () => session.sessionId,
  async (owner) => {
    addressController?.abort()
    addresses.value = []
    addressId.value = ''
    addressError.value = ''
    if (!owner) return
    const current = new AbortController()
    addressController = current
    try {
      const result = await tradeApi.addresses(current.signal)
      if (!current.signal.aborted && owner === session.sessionId) {
        addresses.value = result
        addressId.value = result.find((row) => row.isDefault === 1)?.addrId || ''
      }
    } catch (reason) {
      if (!current.signal.aborted && owner === session.sessionId)
        addressError.value = errorMessage(reason)
    }
  },
  { immediate: true },
)
async function load() {
  controller?.abort()
  hints.value = []
  error.value = ''
  loading.value = false
  if (!session.loggedIn || !selected.value.length) return
  const current = new AbortController(),
    owner = session.sessionId
  controller = current
  loading.value = true
  try {
    const result = await request<{ shops: Hint[] }>(
      'POST',
      '/mall4cloud_order/a/cart/promotion-hints',
      {
        signal: current.signal,
        expectedSession: owner,
        data: {
          cartItemIds: selected.value.map((item) => item.cartItemId),
          ...(addressId.value ? { addressId: addressId.value } : {}),
        },
      },
    )
    if (
      !Array.isArray(result.shops) ||
      result.shops.some(
        (hint) =>
          !props.shops.some((shop) => shop.shopId === hint.shopId) ||
          (hint.status === 'AVAILABLE' &&
            (!Number.isSafeInteger(hint.freightFee) || Number(hint.freightFee) < 0)),
      )
    )
      throw new Error('配送提示暂不可确认，请重新读取。')
    if (!current.signal.aborted && owner === session.sessionId) hints.value = result.shops
  } catch (reason) {
    if (!current.signal.aborted && owner === session.sessionId) error.value = errorMessage(reason)
  } finally {
    if (!current.signal.aborted && owner === session.sessionId) loading.value = false
  }
}
watch(
  () => [
    session.sessionId,
    addressId.value,
    selected.value.map((item) => `${item.cartItemId}:${item.count}`).join(','),
  ],
  load,
  { immediate: true },
)
const shopName = (id: string) => props.shops.find((shop) => shop.shopId === id)?.shopName || '店铺'
onUnmounted(() => {
  controller?.abort()
  addressController?.abort()
})
</script>
<template>
  <section v-if="selected.length" class="cx-freight-panel" aria-label="配送及包邮提示">
    <header>
      <h2>配送与包邮</h2>
      <label
        >收货地址<select v-model="addressId">
          <option value="">选择地址后查看运费</option>
          <option v-for="address in addresses" :key="address.addrId" :value="address.addrId">
            {{ address.province }}{{ address.city }}{{ address.area }} {{ address.addr }}
          </option>
        </select></label
      >
    </header>
    <p v-if="addressError" role="status">
      {{ addressError }} <RouterLink to="/account/addresses">管理地址</RouterLink>
    </p>
    <p v-if="loading" role="status">正在计算配送费用…</p>
    <p v-else-if="error" role="alert">
      {{ error }} <button class="text-button" @click="load">重新读取</button>
    </p>
    <div v-for="hint in hints" :key="hint.shopId" class="cx-freight-row">
      <strong>{{ shopName(hint.shopId) }}</strong><span v-if="hint.status === 'AVAILABLE'"
        >运费 {{ money(hint.freightFee!)
        }}<template v-if="hint.thresholdFee !== null">
          ·
          {{
            hint.differenceFee ? `再选 ${money(hint.differenceFee)} 可包邮` : '已达到包邮门槛'
          }}</template
        ></span
      ><span v-else-if="hint.status === 'ADDRESS_REQUIRED'"
        >请选择地址核算运费<template v-if="hint.differenceFee"
          >，距包邮还差 {{ money(hint.differenceFee) }}</template
        ></span
      ><span v-else-if="hint.status === 'DIMENSIONS_REQUIRED'">商品配送规格不完整，请联系商家</span
      ><span v-else>{{
        hint.status === 'NOT_CONFIGURED' ? '店铺尚未配置运费' : '配送费用暂不可读取'
      }}</span>
    </div>
  </section>
</template>
