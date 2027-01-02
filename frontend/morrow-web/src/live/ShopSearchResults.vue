<script setup lang="ts">
import { computed, watch } from 'vue'
import { useRoute } from 'vue-router'
import { consumerCenter, type ShopSearchCard } from '../api/consumer-center'
import { useSearchPages } from '../lib/useSearchPages'
import ProductImage from '../components/ProductImage.vue'
import PageState from '../components/PageState.vue'
import ShopIcon from '../components/ShopIcon.vue'

const route = useRoute()
const keyword = computed(() =>
  typeof route.query.keyword === 'string' ? route.query.keyword.trim().slice(0, 100) : '',
)
const firstPage = computed(() =>
  Math.max(1, Math.min(500, Math.trunc(Number(route.query.page) || 1))),
)
const { list, page, pages, loading, error, appending, appendError, pager, reload, next } =
  useSearchPages<ShopSearchCard>(
    firstPage,
    (number, signal) => consumerCenter.searchShops(number, keyword.value, signal),
    (shop) => shop.shopId,
  )

const link = (number: number) => ({
  name: 'search',
  query: {
    kind: 'shops',
    keyword: keyword.value || undefined,
    page: number === 1 ? undefined : number,
  },
})
watch([keyword, firstPage], reload, { immediate: true })
</script>

<template>
  <section :aria-busy="loading || appending">
    <h1>{{ keyword ? `“${keyword}”的店铺` : '全部店铺' }}</h1>
    <p v-if="loading" role="status">正在查找店铺…</p>
    <PageState v-else-if="error" title="店铺加载失败" :message="error" error @retry="reload" />
    <PageState v-else-if="!list.length" title="没有找到店铺" message="可以试试店铺名称的一部分。" />
    <div v-else class="shop-results">
      <RouterLink
        v-for="shop in list"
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
    <p v-if="appending" role="status">正在加载更多店铺…</p>
    <p v-else-if="appendError" role="alert">
      店铺加载失败：{{ appendError }} <button class="button" @click="next">重试加载</button>
    </p>
    <nav
      v-if="!loading && !error && pages > 1"
      ref="pager"
      class="pagination"
      aria-label="店铺分页"
    >
      <RouterLink
        v-if="page > 1"
        class="button"
        :to="link(page - 1)"
        @click="page - 1 === firstPage && reload()"
        >上一页</RouterLink
      >
      <span aria-current="page">{{ page }} / {{ pages }}</span>
      <RouterLink v-if="page < pages && page < 500" class="button" :to="link(page + 1)"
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
