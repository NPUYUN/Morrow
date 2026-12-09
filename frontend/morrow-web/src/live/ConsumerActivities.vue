<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { consumerCenter, type Activity } from '../api/consumer-center'
import { money } from '../lib/money'
import { displayTime } from '../lib/trade'
import PageState from '../components/PageState.vue'
import ProductImage from '../components/ProductImage.vue'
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
</script>
<template>
  <nav v-if="id" class="breadcrumb" aria-label="当前位置">
    <RouterLink to="/promotions">限时活动</RouterLink><span>/</span><span>活动详情</span>
  </nav>
  <h1 v-else>限时活动</h1>
  <p v-if="loading" role="status">正在加载活动…</p>
  <PageState v-else-if="error" title="活动加载失败" :message="error" error @retry="load" />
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
      <ProductImage :src="selected.bannerUrl" alt="" class="activity-banner" />
    </article>
    <PageState v-if="!selected.products?.length" title="暂时没有活动商品" />
    <div v-else class="product-grid">
      <RouterLink
        v-for="product in selected.products"
        :key="product.spuId"
        :to="`/products/${product.spuId}`"
        class="product-card"
      >
        <ProductImage :src="product.mainImgUrl" :alt="product.spuName" />
        <div class="product-card-body">
          <h2>{{ product.spuName }}</h2>
          <strong class="price">{{ money(product.priceFee) }}</strong>
        </div>
      </RouterLink>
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
