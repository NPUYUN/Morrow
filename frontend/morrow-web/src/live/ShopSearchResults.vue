<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { consumerCenter, type ConsumerPage, type ShopSearchCard } from '../api/consumer-center'
import { errorMessage } from '../api/client'
import ProductImage from '../components/ProductImage.vue'
import PageState from '../components/PageState.vue'
import ShopIcon from '../components/ShopIcon.vue'

const route = useRoute()
const keyword = computed(() =>
  typeof route.query.keyword === 'string' ? route.query.keyword.trim().slice(0, 100) : '',
)
const page = computed(() => Math.max(1, Math.min(500, Math.trunc(Number(route.query.page) || 1))))
const result = ref<ConsumerPage<ShopSearchCard>>()
const loading = ref(true)
const error = ref('')
let controller: AbortController | undefined

async function load() {
  controller?.abort()
  const current = new AbortController()
  controller = current
  loading.value = true
  error.value = ''
  try {
    const data = await consumerCenter.searchShops(page.value, keyword.value, current.signal)
    if (!current.signal.aborted) result.value = data
  } catch (reason) {
    if (!current.signal.aborted) error.value = errorMessage(reason)
  } finally {
    if (!current.signal.aborted) loading.value = false
  }
}

const link = (number: number) => ({
  name: 'search',
  query: {
    kind: 'shops',
    keyword: keyword.value || undefined,
    page: number === 1 ? undefined : number,
  },
})
watch([keyword, page], load, { immediate: true })
onUnmounted(() => controller?.abort())
</script>

<template>
  <section :aria-busy="loading">
    <h1>{{ keyword ? `“${keyword}”的店铺` : '全部店铺' }}</h1>
    <p v-if="loading" role="status">正在查找店铺…</p>
    <PageState v-else-if="error" title="店铺加载失败" :message="error" error @retry="load" />
    <PageState
      v-else-if="!result?.list.length"
      title="没有找到店铺"
      message="可以试试店铺名称的一部分。"
    />
    <div v-else class="shop-results">
      <RouterLink
        v-for="shop in result.list"
        :key="shop.shopId"
        :to="`/shops/${shop.shopId}`"
        class="trade-section shop-result"
      >
        <ProductImage v-if="shop.logoUrl" :src="shop.logoUrl" alt="" class="shop-logo" />
        <span v-else class="shop-logo shop-logo-fallback"><ShopIcon name="shop" /></span>
        <div>
          <h2>{{ shop.shopName }}</h2>
          <p v-if="shop.description" class="muted">{{ shop.description }}</p>
        </div>
      </RouterLink>
    </div>
    <nav
      v-if="!loading && !error && result && result.pages > 1"
      class="pagination"
      aria-label="店铺分页"
    >
      <RouterLink v-if="page > 1" class="button" :to="link(page - 1)">上一页</RouterLink>
      <span aria-current="page">{{ page }} / {{ result.pages }}</span>
      <RouterLink v-if="page < result.pages && page < 500" class="button" :to="link(page + 1)"
        >下一页</RouterLink
      >
    </nav>
  </section>
</template>

<style scoped>
.shop-results {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 300px), 1fr));
  gap: 16px;
}
.shop-result {
  display: flex;
  align-items: center;
  gap: 16px;
  min-width: 0;
  margin: 0;
}
.shop-result h2 {
  font-size: 16px;
  margin: 0;
  overflow-wrap: anywhere;
}
.shop-result p {
  margin: 4px 0 0;
  overflow-wrap: anywhere;
}
.shop-logo {
  flex: 0 0 64px;
  width: 64px;
  height: 64px;
  border-radius: 12px;
}
.shop-logo-fallback {
  display: grid;
  place-items: center;
  color: var(--action);
  background: var(--brand-soft);
}
.shop-logo-fallback :deep(svg) {
  width: 28px;
  height: 28px;
}
</style>
