<script setup lang="ts">
import { Timer as PageIcon } from '../consumer/icons'
import { computed, ref, onMounted, onUnmounted, watch } from 'vue'
import { useRoute } from 'vue-router'
import { consumerCenter, type Activity } from '../api/consumer-center'
import { displayTime } from '../lib/trade'
import PageState from '../components/PageState.vue'
import ProductImage from '../components/ProductImage.vue'
import ConsumerProductCard from '../components/ConsumerProductCard.vue'
import ConsumerPager from './ConsumerPager.vue'
import { useConsumerPagination, useConsumerProjection } from './useConsumerProjection'

const route = useRoute()
const id = computed(() => (typeof route.params.id === 'string' ? route.params.id : ''))
const { page, changePage } = useConsumerPagination()
const { value, loading, error, load } = useConsumerProjection(
  async (signal) => {
    if (id.value) {
      const activity = await consumerCenter.activity(id.value, signal)
      if (!activity || activity.activityId !== id.value) throw new Error('活动详情暂时无法确认。')
      return { list: [activity], pages: 0 }
    }
    return consumerCenter.activities(page.value, signal)
  },
  () => `${id.value}:${page.value}`,
)
const activities = computed<Activity[]>(() => value.value?.list ?? [])
const selected = computed(() => (id.value ? activities.value[0] : undefined))
const status = { SCHEDULED: '待开始', ACTIVE: '进行中', ENDED: '已结束' }
const elapsed = ref(0)
let clockStarted = Date.now(),
  ticker: ReturnType<typeof setInterval> | undefined
watch(value, () => {
  clockStarted = Date.now()
  elapsed.value = 0
})
onMounted(() => {
  ticker = setInterval(() => {
    elapsed.value = Date.now() - clockStarted
  }, 1000)
})
onUnmounted(() => {
  if (ticker) clearInterval(ticker)
})
function remaining(activity: Activity) {
  const server = Date.parse(activity.serverTime || '')
  const now = server + elapsed.value
  if (!Number.isFinite(now)) return ''
  const start = Date.parse(activity.startsAt),
    end = Date.parse(activity.endsAt)
  const seconds = Math.max(0, Math.floor(((now < start ? start : end) - now) / 1000))
  if (!seconds) return '已结束'
  return `${now < start ? '距开始' : '距结束'} ${Math.floor(seconds / 86400)}天 ${Math.floor(seconds / 3600) % 24}时 ${Math.floor(seconds / 60) % 60}分 ${seconds % 60}秒`
}
</script>
<template>
  <nav v-if="id" class="breadcrumb" aria-label="当前位置">
    <RouterLink to="/promotions">限时活动</RouterLink><span>/</span><span>活动详情</span>
  </nav>
  <header v-else class="activity-heading">
    <h1><PageIcon />限时活动</h1>
    <RouterLink to="/search" class="button">浏览全部商品</RouterLink>
  </header>
  <p v-if="loading" role="status">正在加载活动…</p>
  <PageState v-else-if="error" title="活动加载失败" :message="error" error @retry="load"
    ><RouterLink class="button" to="/search">浏览商品</RouterLink></PageState
  >
  <PageState v-else-if="!activities.length" title="暂无限时活动"
    ><RouterLink class="button" to="/search">浏览商品</RouterLink></PageState
  >
  <template v-else-if="selected">
    <article class="trade-section">
      <h1>{{ selected.name }}</h1>
      <p>
        {{ status[selected.status] }} · {{ displayTime(selected.startsAt) }} 至
        {{ displayTime(selected.endsAt) }}
      </p>
      <p>{{ remaining(selected) }}</p>
      <ProductImage :src="selected.bannerUrl" alt="" class="activity-banner" />
    </article>
    <p v-if="selected.transactionEnabled === false">活动价购买暂未开放。</p>
    <PageState v-if="selected.productsStatus === 'UNAVAILABLE'" title="活动商品暂不可读取" />
    <PageState v-else-if="!selected.products?.length" title="暂时没有活动商品" />
    <div v-else class="product-grid">
      <ConsumerProductCard
        v-for="product in selected.products"
        :key="product.spuId"
        :product="product"
      />
    </div>
  </template>
  <div v-else class="activity-grid">
    <RouterLink
      v-for="activity in activities"
      :key="activity.activityId"
      :to="`/promotions/${activity.activityId}`"
      class="trade-section"
    >
      <ProductImage :src="activity.bannerUrl" alt="" class="activity-banner" />
      <h2>{{ activity.name }}</h2>
      <p>{{ status[activity.status] }} · {{ displayTime(activity.endsAt) }}结束</p>
      <span class="activity-link">查看活动 ›</span>
    </RouterLink>
  </div>
  <ConsumerPager v-if="value" :page="page" :pages="value.pages" @change="changePage" />
</template>
<style scoped>
.activity-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 320px), 1fr));
  gap: 16px;
}
.activity-grid a {
  margin: 0;
}
.activity-banner {
  aspect-ratio: 2;
  max-height: 340px;
}
.activity-banner :deep(img) {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
</style>
