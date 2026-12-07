<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import 'element-plus/es/components/message-box/style/css'
import { tradeApi, type Order } from '../api/trade'
import { errorMessage } from '../api/client'
import { money } from '../lib/money'
import { displayTime, orderStatus } from '../lib/trade'
import ProductImage from '../components/ProductImage.vue'
import PageState from '../components/PageState.vue'
const route = useRoute(),
  router = useRouter()
const list = ref<Order[]>([]),
  pages = ref(0),
  loading = ref(true),
  error = ref(''),
  actionError = ref(''),
  busy = ref(false),
  keyword = ref('')
const tabs = [
  { value: '', label: '全部订单' },
  { value: '1', label: '待付款' },
  { value: '2', label: '待发货' },
  { value: '3', label: '待收货' },
  { value: '5', label: '已完成' },
  { value: '6', label: '已关闭' },
]
let controller: AbortController | undefined
const page = () => Math.max(1, Math.floor(Number(route.query.page) || 1))
const queryText = (value: unknown): string | undefined => {
  if (typeof value === 'string') return value
  if (Array.isArray(value) && typeof value[0] === 'string') return value[0]
  return undefined
}
async function load() {
  controller?.abort()
  const current = new AbortController()
  controller = current
  loading.value = true
  error.value = ''
  try {
    const result = await tradeApi.orders(
      {
        pageNum: page(),
        pageSize: 10,
        status: queryText(route.query.status),
        spuName: queryText(route.query.keyword),
      },
      current.signal,
    )
    if (!current.signal.aborted) {
      list.value = result.list || []
      pages.value = result.pages || 0
    }
  } catch (reason) {
    if (!current.signal.aborted) error.value = errorMessage(reason)
  } finally {
    if (!current.signal.aborted) loading.value = false
  }
}
function change(values: Record<string, string | undefined>) {
  router.push({ name: 'orders', query: { ...route.query, page: undefined, ...values } })
}
async function action(item: Order, type: 'cancel' | 'receipt') {
  if (busy.value) return
  try {
    await ElMessageBox.confirm(
      type === 'cancel' ? '取消此未付款订单？' : '确认已经收到该订单的全部商品？',
      type === 'cancel' ? '取消订单' : '确认收货',
      { confirmButtonText: '确认', cancelButtonText: '返回' },
    )
  } catch {
    return
  }
  busy.value = true
  actionError.value = ''
  try {
    await tradeApi[type](item.orderId)
    await load()
  } catch (reason) {
    actionError.value = errorMessage(reason)
    await load()
  } finally {
    busy.value = false
  }
}
watch(
  () => route.fullPath,
  () => {
    keyword.value = String(route.query.keyword || '')
    load()
  },
  { immediate: true },
)
onUnmounted(() => controller?.abort())
</script>
<template>
  <div class="results-heading">
    <h1>我的订单</h1>
    <form class="order-search" @submit.prevent="change({ keyword: keyword.trim() || undefined })">
      <label class="sr-only" for="order-keyword">搜索订单商品</label
      ><input
        id="order-keyword"
        v-model="keyword"
        maxlength="100"
        placeholder="输入商品名称"
      /><button class="button" type="submit">搜索订单</button>
    </form>
  </div>
  <nav class="order-tabs" aria-label="订单状态">
    <button
      v-for="tab in tabs"
      :key="tab.value"
      :class="{ selected: String(route.query.status || '') === tab.value }"
      :aria-pressed="String(route.query.status || '') === tab.value"
      @click="change({ status: tab.value || undefined })"
    >
      {{ tab.label }}
    </button>
  </nav>
  <p v-if="actionError" class="field-error" role="alert">{{ actionError }}</p>
  <div v-if="loading" class="detail-loading" role="status">正在加载订单…</div>
  <PageState
    v-else-if="error"
    title="订单暂时无法加载"
    :message="error"
    error
    @retry="load"
  /><PageState v-else-if="!list.length" title="暂无相关订单"
    ><RouterLink to="/" class="button">去逛逛</RouterLink></PageState
  ><template v-else
    ><article v-for="order in list" :key="order.orderId" class="order-card">
      <header>
        <strong>{{ order.shopName }}</strong><span>{{ displayTime(order.createTime) }}</span
        ><span class="order-number">订单号 {{ order.orderId }}</span
        ><strong class="order-state">{{ orderStatus(order.status) }}</strong>
      </header>
      <div v-for="item in order.orderItems" :key="item.orderItemId" class="trade-item">
        <RouterLink :to="`/products/${item.spuId}`"
          ><ProductImage :src="item.pic" :alt="item.spuName"
        /></RouterLink>
        <div>
          <h2>{{ item.spuName }}</h2>
          <p>{{ item.skuName }}</p>
        </div>
        <span>{{ money(item.price) }} × {{ item.count }}</span>
      </div>
      <footer>
        <RouterLink
          v-if="order.status === 1 && order.paymentGroupId"
          :to="`/payment/${order.paymentGroupId}`"
          class="button primary"
          >继续付款</RouterLink
        >
        <RouterLink
          v-if="[3, 5].includes(order.status)"
          :to="`/orders/${order.orderId}/logistics`"
          class="button"
          >查看物流</RouterLink
        >
        <RouterLink
          v-if="[2, 3, 5].includes(order.status)"
          :to="`/aftersales/apply/${order.orderId}`"
          class="button"
          >申请售后</RouterLink
        >
        <RouterLink v-if="order.status === 5" :to="`/orders/${order.orderId}/review`" class="button"
          >评价晒单</RouterLink
        >
        <span
          >{{ order.status === 1 ? '应付' : order.status === 6 ? '订单金额' : '实付' }}
          <strong class="price">{{ money(order.actualTotal) }}</strong></span
        ><RouterLink :to="`/orders/${order.orderId}`" class="text-button">订单详情</RouterLink
        ><button
          v-if="order.status === 1"
          class="text-button"
          :disabled="busy"
          @click="action(order, 'cancel')"
        >
          取消订单</button
        ><button
          v-if="order.status === 3"
          class="button primary"
          :disabled="busy"
          @click="action(order, 'receipt')"
        >
          确认收货
        </button>
      </footer>
    </article>
    <nav v-if="pages > 1" class="pagination" aria-label="订单分页">
      <button class="button" :disabled="page() <= 1" @click="change({ page: String(page() - 1) })">
        上一页</button
      ><span>{{ page() }} / {{ pages }}</span
      ><button
        class="button"
        :disabled="page() >= pages"
        @click="change({ page: String(page() + 1) })"
      >
        下一页
      </button>
    </nav></template
  >
</template>
