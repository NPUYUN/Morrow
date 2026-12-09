<script setup lang="ts">
import { computed, ref, watch, onBeforeUnmount } from 'vue'
import { useRoute } from 'vue-router'
import { shopApi, type Category, type Product, type Banner } from '../api/shop'
import { validPublicId } from '../api/public-commerce'
import { errorMessage } from '../api/client'
import { money } from '../lib/money'
import ProductImage from '../components/ProductImage.vue'
import PageState from '../components/PageState.vue'
import ShopIcon from '../components/ShopIcon.vue'
import ConsumerProductCard from '../components/ConsumerProductCard.vue'
import ConsumerSectionHeading from '../components/ConsumerSectionHeading.vue'
import CatalogView from './CatalogView.vue'
const route = useRoute()
const catalogQuery = computed(() =>
  ['keyword', 'category', 'sort', 'min', 'max', 'page', 'stock', 'kind'].some(
    (key) => route.query[key] !== undefined,
  ),
)
const products = ref<Product[]>([]),
  categories = ref<Category[]>([]),
  banners = ref<Banner[]>([])
const loading = ref(true),
  error = ref(''),
  categoryError = ref(''),
  slide = ref(0)
const roots = computed(() =>
  categories.value.filter((item) => !item.parentId || item.parentId === '0'),
)
const banner = computed(() => banners.value[slide.value % Math.max(1, banners.value.length)])
const feature = computed(() => products.value[0])
const featurePrice = computed(() =>
  feature.value && Number.isSafeInteger(feature.value.priceFee) && feature.value.priceFee >= 0
    ? money(feature.value.priceFee)
    : '价格待确认',
)
const shortcuts = [
  { label: '领券中心', to: '/coupons', icon: 'coupon', tone: 'gold' },
  { label: '限时活动', to: '/promotions', icon: 'activity', tone: 'orange' },
  { label: '积分与签到', to: '/account/points', icon: 'calendar', tone: 'jade' },
  { label: '我的收藏', to: '/account/favorites', icon: 'heart', tone: 'rose' },
]
let generation = 0
async function load() {
  const era = ++generation
  if (catalogQuery.value) return
  loading.value = true
  error.value = ''
  categoryError.value = ''
  const results = await Promise.allSettled([
    shopApi.search({ pageNum: 1, pageSize: 12 }),
    shopApi.categories(),
    shopApi.banners(),
  ])
  if (era !== generation) return
  const [catalog, directory, promotions] = results
  if (catalog.status === 'fulfilled' && Array.isArray(catalog.value?.list))
    products.value = [
      ...new Map(
        catalog.value.list.flatMap((group) => group.spus || []).map((item) => [item.spuId, item]),
      ).values(),
    ]
  else {
    products.value = []
    error.value =
      catalog.status === 'rejected'
        ? errorMessage(catalog.reason)
        : '商品数据暂时无法读取，请重新加载。'
  }
  if (directory.status === 'fulfilled') categories.value = directory.value
  else {
    categories.value = []
    categoryError.value = '分类暂时无法加载'
  }
  banners.value =
    promotions.status === 'fulfilled'
      ? promotions.value.filter((item) => item.imgUrl && item.spuId && validPublicId(item.spuId))
      : []
  slide.value = 0
  loading.value = false
}
function children(id: string) {
  return categories.value.filter((item) => item.parentId === id).slice(0, 3)
}
function selectSlide(index: number) {
  slide.value = index
}
watch(
  () => catalogQuery.value,
  () => void load(),
  { immediate: true },
)
onBeforeUnmount(() => generation++)
</script>
<template>
  <CatalogView v-if="catalogQuery" />
  <div v-else class="consumer-home">
    <section
      class="home-discovery"
      :class="{ 'with-categories': roots.length > 0 }"
      aria-label="商城导航与推荐"
    >
      <nav v-if="roots.length" class="home-directory" aria-label="商品分类">
        <h2>
          <RouterLink to="/categories">全部分类 <span aria-hidden="true">›</span></RouterLink>
        </h2>
        <div v-for="item in roots.slice(0, 6)" :key="item.categoryId" class="home-category">
          <RouterLink :to="{ name: 'search', query: { category: item.categoryId } }"
            >{{ item.name }}<span aria-hidden="true">›</span></RouterLink
          >
          <div v-if="children(item.categoryId).length">
            <RouterLink
              v-for="child in children(item.categoryId)"
              :key="child.categoryId"
              :to="{ name: 'search', query: { category: child.categoryId } }"
              >{{ child.name }}</RouterLink
            >
          </div>
        </div>
      </nav>
      <article class="home-feature" :class="{ 'has-banner': banner }">
        <RouterLink v-if="banner" :to="`/products/${banner.spuId}`" class="home-banner-link"
          ><ProductImage :src="banner.imgUrl" :alt="banner.title || '查看商品'" eager />
          <div v-if="banner.title" class="home-banner-caption">
            <h1>{{ banner.title }}</h1>
            <span>查看商品 <span aria-hidden="true">›</span></span>
          </div></RouterLink
        >
        <RouterLink
          v-else-if="feature"
          :to="`/products/${feature.spuId}`"
          class="home-feature-product"
          ><div>
            <h1>{{ feature.spuName }}</h1>
            <strong>{{ featurePrice }}</strong><span class="home-feature-action"
              >查看商品 <span aria-hidden="true">›</span></span
            >
          </div>
          <ProductImage :src="feature.mainImgUrl" :alt="feature.spuName" eager
        /></RouterLink>
        <div v-else class="home-feature-empty">
          <h1>逛逛鑫动商城</h1>
          <RouterLink class="button primary" to="/categories">查看商品分类</RouterLink>
        </div>
        <div v-if="banners.length > 1" class="home-banner-controls" aria-label="选择轮播图">
          <button
            v-for="(item, index) in banners"
            :key="item.imgUrl"
            :aria-label="`第${index + 1}张`"
            :aria-pressed="slide === index"
            @click="selectSlide(index)"
          >
            <span />
          </button>
        </div>
      </article>
      <RouterLink class="home-inspiration" to="/categories"
        ><img src="/consumer/daily-inspiration.jpg" alt="" width="568" height="404" />
        <div>
          <h2>发现日常灵感</h2>
          <span>从分类开始逛 <span aria-hidden="true">›</span></span>
        </div></RouterLink
      >
    </section>
    <p v-if="categoryError" class="field-error" role="status">
      {{ categoryError }} <button class="text-button" @click="load">重新读取</button>
    </p>
    <nav class="home-function-links" aria-label="购物工具">
      <RouterLink v-for="item in shortcuts" :key="item.to" :to="item.to"
        ><span class="home-function-icon" :class="item.tone"><ShopIcon :name="item.icon" /></span
        ><span>{{ item.label }}</span
        ><span aria-hidden="true">›</span></RouterLink
      >
    </nav>
    <section class="home-products" aria-label="发现好物">
      <ConsumerSectionHeading title="发现好物" to="/search" action="全部商品" />
      <div v-if="loading" class="product-grid" role="status" aria-label="正在加载商品">
        <div v-for="n in 6" :key="n" class="skeleton-card">
          <div />
          <span /><span />
        </div>
      </div>
      <PageState
        v-else-if="error"
        title="商品暂时无法加载"
        :message="error"
        error
        @retry="load"
      /><PageState v-else-if="!products.length" title="暂时没有可展示的商品"
        ><RouterLink class="button" to="/categories">浏览分类</RouterLink></PageState
      >
      <div v-else class="product-grid">
        <ConsumerProductCard v-for="item in products" :key="item.spuId" :product="item" />
      </div>
    </section>
    <section class="home-member-entry">
      <div>
        <h2>你的购物，都在这里</h2>
        <nav aria-label="会员服务">
          <RouterLink to="/orders">我的订单</RouterLink
          ><RouterLink to="/account/addresses">收货地址</RouterLink
          ><RouterLink to="/aftersales">售后服务</RouterLink>
        </nav>
      </div>
      <RouterLink to="/account" class="button">进入会员中心</RouterLink>
    </section>
  </div>
</template>
