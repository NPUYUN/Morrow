<script setup lang="ts">
import { ref } from 'vue'
import { shopApi, type Category, type Product } from '../api/shop'
import { useSearchPages } from '../lib/useSearchPages'
import ConsumerProductCard from './ConsumerProductCard.vue'

defineProps<{ categories: Category[] }>()
const selected = ref('')
const { list, pages, page, loading, appending, error, appendError, pager, reload, next } =
  useSearchPages<Product>(ref(1), fetchPage, (product) => product.spuId)

async function fetchPage(pageNum: number, signal: AbortSignal) {
  const result = await shopApi.search(
    { pageNum, pageSize: 10, primaryCategoryId: selected.value || undefined },
    signal,
  )
  if (
    !Array.isArray(result?.list) ||
    !Number.isSafeInteger(result.pages) ||
    result.pages < 0 ||
    result.list.some((group) => !Array.isArray(group?.spus))
  )
    throw new Error('商品列表暂时无法读取，请重试。')
  return { ...result, list: result.list.flatMap((group) => group.spus!) }
}

function choose(id: string, event: MouseEvent) {
  const button = event.currentTarget as HTMLButtonElement
  const strip = button.parentElement!
  const rect = button.getBoundingClientRect()
  strip.scrollLeft +=
    rect.left - strip.getBoundingClientRect().left + (rect.width - strip.clientWidth) / 2
  if (selected.value === id) return
  selected.value = id
  void reload()
}

void reload()
</script>

<template>
  <section class="home-feed" aria-labelledby="home-feed-title">
    <h2 id="home-feed-title">更多好物</h2>
    <nav class="feed-categories" aria-label="首页商品分类">
      <button type="button" :aria-pressed="!selected" @click="choose('', $event)">全部商品</button>
      <button
        v-for="category in categories"
        :key="category.categoryId"
        type="button"
        :aria-pressed="selected === category.categoryId"
        @click="choose(category.categoryId, $event)"
      >
        {{ category.name }}
      </button>
    </nav>
    <p v-if="loading" role="status">正在加载商品…</p>
    <div v-else-if="error">
      <p role="alert">{{ error }}</p>
      <button type="button" class="button" @click="reload()">重新加载商品</button>
    </div>
    <p v-else-if="!list.length && pages <= page" role="status">该分类暂无商品</p>
    <template v-else>
      <div class="product-grid">
        <ConsumerProductCard v-for="product in list" :key="product.spuId" :product="product" />
      </div>
      <div class="feed-end">
        <p v-if="appendError" role="alert">{{ appendError }}</p>
        <p v-if="appending" role="status">正在加载更多商品…</p>
        <p v-else-if="page >= pages" role="status">商品已全部加载</p>
        <RouterLink v-else-if="page >= 500" class="button" to="/search"
          >前往搜索筛选商品</RouterLink
        >
        <button v-else ref="pager" type="button" class="button" @click="next">
          {{ appendError ? '重试加载更多商品' : '加载更多商品' }}
        </button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.home-feed {
  min-width: 0;
  margin-block: 24px;
}
.home-feed > h2 {
  font-size: 20px;
  margin: 0 0 8px;
}
.feed-categories {
  display: flex;
  gap: 8px;
  overflow-x: auto;
  overscroll-behavior-x: contain;
  padding: 4px;
  margin-bottom: 12px;
}
.feed-categories button {
  flex: none;
  padding: 0 16px;
  min-height: 44px;
  border: 1px solid transparent;
  border-radius: 22px;
  background: white;
  font-size: 14px;
  color: inherit;
}
.feed-categories button[aria-pressed='true'] {
  background: #fff2e8;
  color: #b83600;
  border-color: #ff7a37;
  font-weight: 600;
}
.feed-end {
  padding-top: 16px;
  text-align: center;
}
.home-feed .button {
  min-height: 44px;
  scroll-margin-bottom: calc(76px + env(safe-area-inset-bottom));
}
</style>
