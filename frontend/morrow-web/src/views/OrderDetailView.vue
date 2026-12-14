<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { tradeApi, type OrderDetail } from '../api/trade'
import { ApiError, errorMessage } from '../api/client'
import { displayTime, orderStatus } from '../lib/trade'
import { money } from '../lib/money'
import ProductImage from '../components/ProductImage.vue'
import PageState from '../components/PageState.vue'
const route = useRoute(),
  order = ref<OrderDetail>(),
  loading = ref(true),
  error = ref('')
let revision = 0
onUnmounted(() => revision++)
async function load() {
  const current = ++revision
  order.value = undefined
  loading.value = true
  error.value = ''
  try {
    const result = await tradeApi.order(String(route.params.id))
    if (current === revision) order.value = result
  } catch (reason) {
    if (current === revision)
      error.value =
        reason instanceof ApiError && reason.status === 404 && reason.code === 'NOT_FOUND'
          ? ''
          : errorMessage(reason)
  } finally {
    if (current === revision) loading.value = false
  }
}
watch(() => route.params.id, load, { immediate: true })
</script>
<template>
  <nav class="breadcrumb">
    <RouterLink to="/orders">我的订单</RouterLink><span>/</span><span>订单详情</span>
  </nav>
  <h1>订单详情</h1>
  <div v-if="loading" class="detail-loading" role="status">正在加载订单…</div>
  <PageState
    v-else-if="error"
    title="订单暂时无法查看"
    :message="error"
    error
    @retry="load"
  /><PageState v-else-if="!order" title="没有找到这笔订单" message="请返回订单列表查看。"
    ><RouterLink to="/orders" class="button primary">我的订单</RouterLink></PageState
  ><template v-else-if="order"
    ><section class="trade-section">
      <div class="payment-heading">
        <h2>{{ orderStatus(order.status) }}</h2>
        <div class="detail-amount">
          <span class="muted">{{
            order.status === 1
              ? '应付金额'
              : order.status === 6
                ? '订单金额'
                : order.actualTotal === undefined
                  ? '商品金额'
                  : '实付金额'
          }}</span><strong class="price">{{ money(order.actualTotal ?? order.total) }}</strong>
        </div>
      </div>
      <nav class="product-extra-actions">
        <RouterLink
          v-if="order.status === 1 && order.paymentGroupId"
          :to="`/payment/${order.paymentGroupId}`"
          class="button primary"
          >继续付款</RouterLink
        >
        <RouterLink
          v-if="[3, 5].includes(order.status)"
          :to="`/orders/${route.params.id}/logistics`"
          class="button"
          >查看物流</RouterLink
        >
        <RouterLink
          v-if="[2, 3, 5].includes(order.status)"
          :to="`/aftersales/apply/${route.params.id}`"
          class="button"
          >申请售后</RouterLink
        >
        <RouterLink
          v-if="order.status === 5"
          :to="`/orders/${route.params.id}/review`"
          class="button primary"
          >评价晒单</RouterLink
        >
        <RouterLink
          v-if="order.orderItems.length === 1"
          :to="`/products/${order.orderItems[0].spuId}`"
          class="text-button"
          >再次购买</RouterLink
        >
      </nav>
      <p class="order-number">订单号 {{ route.params.id }}</p>
      <dl class="payment-meta">
        <div
          v-for="item in [
            { label: '创建时间', value: order.createTime },
            { label: '付款时间', value: order.payTime },
            { label: '发货时间', value: order.deliveryTime },
            { label: '完成时间', value: order.finallyTime },
            { label: '取消时间', value: order.cancelTime },
          ].filter((item) => item.value)"
          :key="item.label"
        >
          <dt>{{ item.label }}</dt>
          <dd>{{ displayTime(item.value) }}</dd>
        </div>
      </dl>
    </section>
    <section v-if="order.orderAddr" class="trade-section">
      <h2>收货信息</h2>
      <p>{{ order.orderAddr.consignee }}　{{ order.orderAddr.mobile }}</p>
      <p>
        {{ order.orderAddr.province }} {{ order.orderAddr.city }} {{ order.orderAddr.area }}
        {{ order.orderAddr.addr }}
      </p>
    </section>
    <section class="trade-section">
      <h2>{{ order.shopName }}</h2>
      <div v-for="item in order.orderItems" :key="item.orderItemId" class="trade-item">
        <ProductImage :src="item.pic" :alt="item.spuName" />
        <div>
          <h3>{{ item.spuName }}</h3>
          <p>{{ item.skuName }}</p>
        </div>
        <span>{{ money(item.price) }} × {{ item.count }}</span>
      </div>
    </section></template
  >
</template>
