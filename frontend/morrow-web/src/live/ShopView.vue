<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { publicCommerceApi, validPublicId, type ShopHeader } from '../api/public-commerce'
import { errorMessage } from '../api/client'
import { shopApi, type Product, type StorefrontHome } from '../api/shop'
import StorefrontBanner from '../components/StorefrontBanner.vue'
import ProductImage from '../components/ProductImage.vue'
import ConsumerProductCard from '../components/ConsumerProductCard.vue'
import PageState from '../components/PageState.vue'
const route = useRoute(),
  router = useRouter()
const shop = ref<ShopHeader>(),
  products = ref<Product[]>([]),
  loading = ref(true),
  error = ref('')
const storefront = ref<StorefrontHome>()
const storefrontError = ref('')
const total = ref(0),
  pages = ref(0),
  keyword = ref('')
const page = computed(() => Number(route.query.page || 1))
let controller: AbortController | undefined
async function load() {
  controller?.abort()
  const current = new AbortController()
  controller = current
  storefront.value = undefined
  storefrontError.value = ''
  shop.value = undefined
  products.value = []
  error.value = ''
  loading.value = true
  keyword.value = typeof route.query.keyword === 'string' ? route.query.keyword : ''
  try {
    const shopId = String(route.params.id)
    if (
      !validPublicId(shopId) ||
      !Number.isSafeInteger(page.value) ||
      page.value < 1 ||
      page.value > 100000
    )
      throw new Error('店铺地址或页码不正确。')
    const header = await publicCommerceApi.shop(shopId, current.signal)
    if (current.signal.aborted) return
    shop.value = header
    if (header.shopStatus !== 1) return
    if (page.value === 1 && !keyword.value) {
      try {
        const home = await shopApi.home(current.signal, shopId)
        if (!current.signal.aborted) storefront.value = home
      } catch {
        if (!current.signal.aborted) storefrontError.value = '店铺推荐暂不可读取'
      }
    }
    const result = await publicCommerceApi.products(
      shopId,
      page.value,
      keyword.value,
      current.signal,
    )
    if (current.signal.aborted) return
    products.value = result.products
    total.value = result.total
    pages.value = result.pages
  } catch (reason) {
    if (!current.signal.aborted) error.value = errorMessage(reason)
  } finally {
    if (!current.signal.aborted) loading.value = false
  }
}
function search() {
  void router.push({
    path: route.path,
    query: keyword.value.trim() ? { keyword: keyword.value.trim() } : {},
  })
}
function pageLink(value: number) {
  return {
    path: route.path,
    query: {
      ...(typeof route.query.keyword === 'string' && route.query.keyword
        ? { keyword: route.query.keyword }
        : {}),
      page: value,
    },
  }
}
watch(() => [route.params.id, route.query.page, route.query.keyword], load, { immediate: true })
onUnmounted(() => controller?.abort())
</script>
<template>
  <nav class="breadcrumb" aria-label="当前位置">
    <RouterLink to="/">全部商品</RouterLink><span>/</span><span>店铺首页</span>
  </nav>
  <p v-if="loading" role="status">正在加载店铺…</p>
  <PageState v-else-if="error" title="店铺暂时无法查看" :message="error" error @retry="load" />
  <PageState v-else-if="shop && shop.shopStatus !== 1" title="店铺暂未营业"
    ><RouterLink to="/" class="button">继续选购</RouterLink></PageState
  >
  <template v-else-if="shop">
    <header class="trade-section public-shop-header">
      <ProductImage v-if="shop.shopLogo" :src="shop.shopLogo" :alt="shop.shopName" />
      <div>
        <h1>{{ shop.shopName }}</h1>
        <p v-if="shop.intro" class="public-content">{{ shop.intro }}</p>
      </div>
    </header>
    <p v-if="storefrontError" role="status">{{ storefrontError }}</p>
    <template v-if="storefront"
      ><StorefrontBanner
        v-for="(banner, index) in storefront.banners"
        :key="banner.imgUrl + index"
        :banner="banner" />
      <section
        v-for="section in storefront.sections"
        :key="section.sectionId"
        class="trade-section"
      >
        <h2>{{ section.title }}</h2>
        <p v-if="section.subtitle">{{ section.subtitle }}</p>
        <p v-if="section.state === 'UNAVAILABLE'">推荐商品暂不可读取</p>
        <p v-else-if="section.state === 'EMPTY'">暂无推荐商品</p>
        <div v-else class="product-grid">
          <ConsumerProductCard
            v-for="product in section.products"
            :key="product.spuId"
            :product="product"
          />
        </div></section
    ></template>
    <form class="public-shop-search" role="search" aria-label="店内搜索" @submit.prevent="search">
      <label for="shop-keyword">搜索本店商品</label
      ><input id="shop-keyword" v-model="keyword" type="search" maxlength="100" /><button
        class="button primary"
        type="submit"
      >
        搜索本店
      </button>
    </form>
    <div class="surface-heading">
      <h2>店铺商品</h2>
      <span class="muted">{{ total }} 件商品</span>
    </div>
    <div class="product-grid">
      <ConsumerProductCard v-for="product in products" :key="product.spuId" :product="product" />
    </div>
    <PageState v-if="!products.length" title="暂无符合条件的商品" />
    <nav v-if="pages > 1 || page > 1" class="public-pagination" aria-label="店铺商品翻页">
      <RouterLink v-if="page > 1" :to="pageLink(page - 1)" class="button">上一页</RouterLink
      ><span>{{ page }} / {{ Math.max(pages, 1) }}</span
      ><RouterLink v-if="page < pages" :to="pageLink(page + 1)" class="button">下一页</RouterLink>
    </nav>
  </template>
</template>
