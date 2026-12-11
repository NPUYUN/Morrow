<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { consumerCenter, type ExchangeOrder, type ExchangeProduct } from '../api/consumer-center'
import { publicCommerceApi } from '../api/public-commerce'
import type { Address } from '../api/trade'
import { errorMessage } from '../api/client'
import { useSession } from '../stores/session'
import ProductImage from '../components/ProductImage.vue'
import PageState from '../components/PageState.vue'
import ConsumerPager from './ConsumerPager.vue'
import {
  sendConsumerIntent,
  useConsumerPagination,
  useConsumerProjection,
} from './useConsumerProjection'
const { page, changePage } = useConsumerPagination()
const { value, loading, error, load } = useConsumerProjection(
  (signal) => consumerCenter.exchanges(page.value, signal),
  () => page.value,
)
const orderPage = ref(1)
const session = useSession()
const quantity = ref(1)
const orders = useConsumerProjection(
  (signal) => consumerCenter.exchangeOrders(orderPage.value, signal),
  () => orderPage.value,
)
const selected = ref<ExchangeProduct>()
const addressId = ref('')
const addresses = ref<Address[]>([])
const busy = ref(false)
const notice = ref('')
function selectProduct(item: ExchangeProduct) {
  selected.value = item
  quantity.value = 1
}
onMounted(async () => {
  try {
    addresses.value = await publicCommerceApi.addresses()
  } catch (reason) {
    notice.value = errorMessage(reason)
  }
})
async function exchange() {
  if (busy.value || !selected.value || !addressId.value) return
  const owner = session.sessionId
  busy.value = true
  notice.value = ''
  try {
    const data = {
      exchangeProductId: selected.value.exchangeProductId,
      addressId: addressId.value,
      quantity: quantity.value,
    }
    const result = await sendConsumerIntent(
      `exchange.${data.exchangeProductId}`,
      data,
      consumerCenter.exchange,
    )
    if (session.sessionId !== owner) return
    if (!result?.exchangeOrderId) throw new Error('兑换结果尚未确认，请查看兑换记录。')
    selected.value = undefined
    notice.value = '兑换申请已创建。'
    await Promise.all([load(), orders.load()])
  } catch (reason) {
    notice.value = errorMessage(reason)
  } finally {
    busy.value = false
  }
}
async function cancel(order: ExchangeOrder) {
  if (busy.value) return
  const owner = session.sessionId
  busy.value = true
  notice.value = ''
  try {
    await sendConsumerIntent(
      `exchange.cancel.${order.exchangeOrderId}`,
      { version: order.version, reason: '消费者取消未发货兑换单' },
      (data, key) => consumerCenter.cancelExchange(order.exchangeOrderId, data, key),
    )
    if (session.sessionId !== owner) return
    notice.value = '取消已受理，积分和库存将按原记录恢复。'
    await orders.load()
  } catch (reason) {
    if (session.sessionId === owner) notice.value = errorMessage(reason)
  } finally {
    busy.value = false
  }
}
const statuses: Record<string, string> = {
  PROCESSING: '正在结算',
  WAIT_SHIPMENT: '待发货',
  SHIPPED: '已发货',
  COMPLETED: '已完成',
  CANCELLING: '取消处理中',
  CANCELLED: '已取消',
}
</script>
<template>
  <div class="cx-account-section cx-account-exchanges">
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="loading" role="status">正在加载兑换商品…</p>
    <PageState v-else-if="error" title="兑换商品加载失败" :message="error" error @retry="load" />
    <PageState v-else-if="!value?.list.length" title="暂无可兑换商品" />
    <div v-else class="product-grid">
      <article v-for="item in value.list" :key="item.exchangeProductId" class="product-card">
        <ProductImage :src="item.imgUrl" :alt="item.name" />
        <div class="product-card-body">
          <h2>{{ item.name }}</h2>
          <p>{{ item.pointsRequired }} 积分</p>
          <button
            type="button"
            class="button primary"
            :disabled="busy || item.availableStock < 1 || item.status !== 1"
            @click="selectProduct(item)"
          >
            兑换
          </button>
        </div>
      </article>
    </div>
    <form v-if="selected" class="trade-section member-form" @submit.prevent="exchange">
      <h2>兑换 {{ selected.name }}</h2>
      <label
        >数量<input
          v-model.number="quantity"
          type="number"
          min="1"
          :max="Math.min(selected.availableStock, selected.perUserLimit)"
          required
      /></label>
      <p>共 {{ selected.pointsRequired * quantity }} 积分，免现金运费。</p>
      <label
        >收货地址<select v-model="addressId" required>
          <option value="" disabled>选择地址</option>
          <option v-for="address in addresses" :key="address.addrId" :value="address.addrId">
            {{ address.consignee }} {{ address.province }}{{ address.city }}{{ address.area
            }}{{ address.addr }}
          </option>
        </select></label
      >
      <RouterLink to="/account/addresses">管理收货地址</RouterLink>
      <button class="button primary" type="submit" :disabled="busy">确认兑换</button>
      <button class="button" type="button" :disabled="busy" @click="selected = undefined">
        取消
      </button>
    </form>
    <ConsumerPager v-if="value" :page="page" :pages="value.pages" @change="changePage" />
    <h2>兑换记录</h2>
    <p v-if="orders.loading.value" role="status">正在加载兑换记录…</p>
    <p v-else-if="orders.error.value" class="field-error" role="alert">
      {{ orders.error.value }}
      <button type="button" class="text-button" @click="orders.load">重试</button>
    </p>
    <article
      v-for="order in orders.value.value?.list"
      :key="order.exchangeOrderId"
      class="trade-section"
    >
      <RouterLink :to="`/orders/${order.orderId}`">兑换单 {{ order.exchangeOrderId }}</RouterLink>
      <p>{{ statuses[order.status] || order.status }} · {{ order.pointsUsed }} 积分 · 免现金运费</p>
      <button
        v-if="order.status === 'WAIT_SHIPMENT'"
        type="button"
        class="button"
        :disabled="busy"
        @click="cancel(order)"
      >
        取消兑换
      </button>
    </article>
    <ConsumerPager
      v-if="orders.value.value"
      :page="orderPage"
      :pages="orders.value.value.pages"
      @change="orderPage = $event"
    />
  </div>
</template>
