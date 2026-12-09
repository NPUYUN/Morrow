<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowRight, Filter } from '@element-plus/icons-vue'
import { shopApi, type Category, type Product, type Banner } from '../api/shop'
import { errorMessage } from '../api/client'
import { prototypeMode } from '../lib/mode'
import { money, toCents } from '../lib/money'
import ProductImage from '../components/ProductImage.vue'
import PageState from '../components/PageState.vue'
import ShopIcon from '../components/ShopIcon.vue'
import ShopSearchResults from '../live/ShopSearchResults.vue'

const route = useRoute(),
  router = useRouter()
const products = ref<Product[]>([]),
  categories = ref<Category[]>([]),
  banners = ref<Banner[]>([]),
  hot = ref<{ content: string }[]>([])
const loading = ref(true),
  error = ref(''),
  categoryError = ref(''),
  total = ref(0),
  pages = ref(0)
const minimum = ref(''),
  maximum = ref(''),
  priceError = ref(''),
  showFilters = ref(false)
const isHome = computed(() => route.name === 'home')
const shopSearch = computed(
  () => !prototypeMode && route.name === 'search' && route.query.kind === 'shops',
)
const searchKeyword = computed(() =>
  typeof route.query.keyword === 'string' ? route.query.keyword : undefined,
)
const page = computed(() => Math.max(1, Math.min(500, Math.floor(Number(route.query.page) || 1))))
const roots = computed(() =>
  categories.value.filter((item) => !item.parentId || String(item.parentId) === '0'),
)
const chosenCategory = computed(() =>
  categories.value.find((item) => String(item.categoryId) === String(route.query.category)),
)
const children = computed(() =>
  categories.value.filter((item) => String(item.parentId) === String(route.query.category)),
)
const shownCategories = computed(() => (children.value.length ? children.value : roots.value))
const heading = computed(() =>
  route.query.keyword
    ? `“${route.query.keyword}”的搜索结果`
    : chosenCategory.value?.name || (route.name === 'categories' ? '全部分类' : '全部商品'),
)
let controller: AbortController | undefined
let categoryRequest: Promise<void> | undefined
let categoriesLoaded = false

function change(values: Record<string, string | undefined>) {
  router.push({ name: 'search', query: { ...route.query, page: undefined, ...values } })
}
function category(item: Category) {
  change({ category: String(item.categoryId) })
  showFilters.value = false
}
function filterPrice() {
  const min = minimum.value ? toCents(minimum.value) : undefined
  const max = maximum.value ? toCents(maximum.value) : undefined
  if ((minimum.value && min === undefined) || (maximum.value && max === undefined)) {
    priceError.value = '请输入最多两位小数的非负金额。'
    return
  }
  if (min !== undefined && max !== undefined && min > max) {
    priceError.value = '最低价不能高于最高价。'
    return
  }
  priceError.value = ''
  change({
    min: min === undefined ? undefined : String(min),
    max: max === undefined ? undefined : String(max),
  })
}
async function load() {
  controller?.abort()
  if (shopSearch.value) return
  const current = new AbortController()
  controller = current
  loading.value = true
  error.value = ''
  products.value = []
  try {
    if (route.query.category && !categoriesLoaded) {
      await loadCategories()
      if (current.signal.aborted) return
      if (!categoriesLoaded) throw new Error('分类加载失败，请重试。')
    }
    const categoryId = route.query.category || undefined
    const level = chosenCategory.value?.level
    const result = await shopApi.search(
      {
        keyword: route.query.keyword || undefined,
        pageNum: page.value,
        pageSize: 20,
        sort: route.query.sort || undefined,
        primaryCategoryId: level === 0 ? categoryId : undefined,
        secondaryCategoryId: level === 1 ? categoryId : undefined,
        categoryId: level === 0 || level === 1 ? undefined : categoryId,
        minPrice: route.query.min || undefined,
        maxPrice: route.query.max || undefined,
        hasStock: route.query.stock ? 1 : undefined,
      },
      current.signal,
    )
    if (current.signal.aborted) return
    products.value = (result.list || []).flatMap((group) => group.spus || [])
    total.value = result.total || 0
    pages.value = result.pages || 0
  } catch (reason) {
    if (!current.signal.aborted) error.value = errorMessage(reason)
  } finally {
    if (!current.signal.aborted) loading.value = false
  }
}
function loadCategories() {
  if (categoryRequest) return categoryRequest
  categoryError.value = ''
  categoryRequest = shopApi
    .categories()
    .then((result) => {
      categories.value = result
      categoriesLoaded = true
    })
    .catch(() => {
      categoryError.value = '分类加载失败'
    })
    .finally(() => {
      categoryRequest = undefined
    })
  return categoryRequest
}
function retryCategories() {
  if (route.query.category) void load()
  else void loadCategories()
}
watch(
  () => route.fullPath,
  () => {
    minimum.value = route.query.min ? String(Number(route.query.min) / 100) : ''
    maximum.value = route.query.max ? String(Number(route.query.max) / 100) : ''
    priceError.value = ''
    load()
  },
  { immediate: true },
)
onMounted(async () => {
  void loadCategories()
  const results = await Promise.allSettled([shopApi.banners(), shopApi.hotSearch()])
  if (results[0].status === 'fulfilled')
    banners.value = results[0].value.filter((item) => item.imgUrl && item.spuId)
  if (results[1].status === 'fulfilled') hot.value = results[1].value
})
onUnmounted(() => controller?.abort())
</script>
<template>
  <nav
    v-if="!prototypeMode && route.name === 'search'"
    class="sort-bar search-kind"
    aria-label="搜索范围"
  >
    <RouterLink
      :to="{ name: 'search', query: { keyword: searchKeyword } }"
      :aria-current="!shopSearch ? 'page' : undefined"
      >商品</RouterLink
    >
    <RouterLink
      :to="{ name: 'search', query: { keyword: searchKeyword, kind: 'shops' } }"
      :aria-current="shopSearch ? 'page' : undefined"
      >店铺</RouterLink
    >
  </nav>
  <ShopSearchResults v-if="shopSearch" />
  <template v-else>
    <nav v-if="hot.length" class="hot-search" aria-label="热门搜索">
      <span>热搜</span
      ><RouterLink
        v-for="item in hot.slice(0, 8)"
        :key="item.content"
        :to="{ name: 'search', query: { keyword: item.content } }"
        >{{ item.content }}</RouterLink
      >
    </nav>
    <section v-if="isHome && banners.length" class="banner-grid" aria-label="商城活动">
      <RouterLink
        v-for="item in banners.slice(0, 3)"
        :key="item.imgUrl"
        :to="`/products/${item.spuId}`"
        ><ProductImage :src="item.imgUrl" :alt="item.title || '查看活动商品'" eager /><span
          v-if="item.title"
          class="banner-caption"
          ><strong>{{ item.title }}</strong
          ><ArrowRight aria-hidden="true" /></span
      ></RouterLink>
    </section>
    <nav v-if="isHome && prototypeMode" class="home-shortcuts" aria-label="快捷入口">
      <RouterLink
        v-for="item in [
          { label: '全部分类', path: '/categories', icon: 'category' },
          { label: '精选店铺', path: '/shops/1', icon: 'shop' },
          { label: '领券中心', path: '/coupons', icon: 'coupon' },
          { label: '限时活动', path: '/promotions', icon: 'activity' },
          { label: '积分好物', path: '/account/points', icon: 'gift' },
          { label: '每日签到', path: '/account/points', icon: 'calendar' },
          { label: '我的收藏', path: '/account/favorites', icon: 'heart' },
          { label: '会员中心', path: '/account', icon: 'user' },
        ]"
        :key="item.label"
        :to="item.path"
        ><span class="shortcut-icon"><ShopIcon :name="item.icon" /></span
        ><span>{{ item.label }}</span></RouterLink
      >
    </nav>
    <div class="catalog-layout">
      <aside class="filters" :class="{ 'filters-open': showFilters }" aria-label="商品筛选">
        <h2><Filter aria-hidden="true" />商品筛选</h2>
        <section>
          <h3>分类</h3>
          <button
            class="filter-category"
            :class="{ selected: !route.query.category }"
            @click="change({ category: undefined })"
          >
            全部商品</button
          ><button
            v-if="chosenCategory && children.length"
            class="filter-category selected"
            @click="category(chosenCategory)"
          >
            {{ chosenCategory.name }}</button
          ><button
            v-for="item in shownCategories"
            :key="item.categoryId"
            class="filter-category"
            :class="{ selected: String(route.query.category) === String(item.categoryId) }"
            @click="category(item)"
          >
            {{ item.name }}
          </button>
          <p v-if="categoryError" class="field-error">
            {{ categoryError }} <button class="text-button" @click="retryCategories">重试</button>
          </p>
        </section>
        <form @submit.prevent="filterPrice">
          <h3>价格区间</h3>
          <div class="price-inputs">
            <label
              ><span class="sr-only">最低价</span
              ><input v-model="minimum" inputmode="decimal" placeholder="¥ 最低价" /></label
            ><span>–</span
            ><label
              ><span class="sr-only">最高价</span
              ><input v-model="maximum" inputmode="decimal" placeholder="¥ 最高价"
            /></label>
          </div>
          <p v-if="priceError" class="field-error" role="alert">{{ priceError }}</p>
          <button class="button subtle" type="submit">确定</button>
        </form>
        <section>
          <label class="check-label"
            ><input
              type="checkbox"
              :checked="Boolean(route.query.stock)"
              @change="change({ stock: route.query.stock ? undefined : '1' })"
            />仅看有货</label
          >
        </section>
        <RouterLink to="/search" class="button clear-filter">清除筛选</RouterLink>
      </aside>
      <section class="catalog-results" :aria-busy="loading">
        <div class="results-heading">
          <h1>{{ heading }}</h1>
          <nav v-if="isHome && roots.length" class="category-strip" aria-label="商品分类">
            <button
              v-for="item in roots.slice(0, 3)"
              :key="item.categoryId"
              :title="item.name"
              @click="category(item)"
            >
              <span>{{ item.name }}</span><ArrowRight aria-hidden="true" />
            </button>
            <RouterLink v-if="roots.length > 3" to="/categories" class="text-button"
              >全部分类</RouterLink
            >
          </nav>
          <span v-if="!loading && !error">{{ total }} 件商品</span
          ><button
            class="button mobile-filter"
            :aria-expanded="showFilters"
            @click="showFilters = !showFilters"
          >
            筛选
          </button>
        </div>
        <div class="sort-bar">
          <span>排序</span
          ><button
            v-for="item in [
              { value: '', label: '综合' },
              { value: '2', label: '销量' },
              { value: '1', label: '最新' },
            ]"
            :key="item.value"
            :class="{ active: String(route.query.sort || '') === item.value }"
            :aria-pressed="String(route.query.sort || '') === item.value"
            @click="change({ sort: item.value || undefined })"
          >
            {{ item.label }}</button
          ><label
            ><span class="sr-only">价格排序</span
            ><select
              :value="['4', '5'].includes(String(route.query.sort)) ? route.query.sort : ''"
              @change="change({ sort: ($event.target as HTMLSelectElement).value || undefined })"
            >
              <option value="">价格</option>
              <option value="5">价格从低到高</option>
              <option value="4">价格从高到低</option>
            </select></label
          ><span v-if="pages" class="page-indicator">{{ page }} / {{ pages }}</span>
        </div>
        <div v-if="loading" class="product-grid" role="status" aria-label="正在加载商品">
          <div v-for="n in 10" :key="n" class="skeleton-card">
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
        />
        <PageState
          v-else-if="!products.length"
          title="没有找到相关商品"
          message="试试其他关键词，或调整筛选条件。"
          ><RouterLink to="/search" class="button">查看全部商品</RouterLink></PageState
        >
        <div v-else class="product-grid">
          <RouterLink
            v-for="item in products"
            :key="item.spuId"
            :to="`/products/${item.spuId}`"
            class="product-card"
            ><ProductImage :src="item.mainImgUrl" :alt="item.spuName" />
            <div class="product-card-body">
              <h2>{{ item.spuName }}</h2>
              <div class="product-card-bottom">
                <strong class="price">{{ money(item.priceFee) }}</strong><span
                  v-if="item.hasStock === false"
                  class="stock-out"
                  >暂时缺货</span
                ><span v-else-if="item.saleNum !== undefined" class="sales"
                  >已售 {{ item.saleNum }}</span
                >
              </div>
            </div></RouterLink
          >
        </div>
        <nav v-if="pages > 1 && !error && !loading" class="pagination" aria-label="商品分页">
          <button class="button" :disabled="page <= 1" @click="change({ page: String(page - 1) })">
            上一页</button
          ><span aria-current="page">{{ page }} / {{ pages }}</span
          ><button
            class="button"
            :disabled="page >= pages"
            @click="change({ page: String(page + 1) })"
          >
            下一页
          </button>
        </nav>
      </section>
    </div>
  </template>
</template>

<style scoped>
.search-kind {
  display: flex;
  gap: 20px;
  margin-bottom: 16px;
}
.search-kind a {
  padding: 8px 4px;
}
.search-kind [aria-current='page'] {
  color: var(--action);
  border-bottom: 2px solid currentColor;
}
</style>
