<script setup lang="ts">
import { vLoadingImage } from '../lib/loadingImage'
import { mediaUrl } from '../lib/media'
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Filter } from '../consumer/icons'
import { shopApi, type Category, type Product } from '../api/shop'
import { useSearchPages } from '../lib/useSearchPages'
import { prototypeMode } from '../lib/mode'
import { toCents } from '../lib/money'
import PageState from '../components/PageState.vue'
import ShopSearchResults from '../live/ShopSearchResults.vue'
import ConsumerProductCard from '../components/ConsumerProductCard.vue'

const route = useRoute(),
  router = useRouter()
const categories = ref<Category[]>([]),
  hot = ref<{ content: string }[]>([])
const categoryError = ref('')
const minimum = ref(''),
  maximum = ref(''),
  brandName = ref(''),
  color = ref(''),
  originPlace = ref(''),
  launchedFrom = ref(''),
  launchedTo = ref(''),
  filterError = ref(''),
  showFilters = ref(false)
const brandOptions = ref<{ brandId: string; name: string }[]>([])
const shopSearch = computed(
  () =>
    !prototypeMode &&
    ['search', 'home'].includes(String(route.name)) &&
    route.query.kind === 'shops',
)
const searchKeyword = computed(() =>
  typeof route.query.keyword === 'string' ? route.query.keyword : undefined,
)
const firstPage = computed(() =>
  Math.max(1, Math.min(500, Math.floor(Number(route.query.page) || 1))),
)
const CATALOG_PAGE_SIZE = 10
const {
  list: products,
  total,
  pages,
  page,
  loading,
  error,
  pager,
  appending,
  appendError,
  reset,
  reload,
  next,
} = useSearchPages<Product>(firstPage, fetchProducts, (item) => item.spuId)
const layout = ref<'grid' | 'list'>('grid')
const roots = computed(() =>
  categories.value.filter((item) => !item.parentId || String(item.parentId) === '0'),
)
const chosenCategory = computed(() =>
  categories.value.find((item) => String(item.categoryId) === String(route.query.category)),
)
const departments = computed(() =>
  [...roots.value].sort(
    (a, b) => directoryChildren(b.categoryId).length - directoryChildren(a.categoryId).length,
  ),
)
const department = computed(
  () => departments.value.find((c) => c.categoryId === route.query.dept) ?? departments.value[0],
)
const levels = computed(() =>
  [
    departments.value,
    ...ancestors.value.slice(0, 2).map((c) => directoryChildren(c.categoryId)),
  ].filter((a) => a.length),
)
function browseDepartment(id: string) {
  void router.replace({ name: 'categories', query: { dept: id } })
}
function directoryChildren(id: string) {
  return categories.value.filter((item) => String(item.parentId) === id)
}
const ancestors = computed(() => {
  const chain: Category[] = [],
    visited = new Set<string>()
  let node = chosenCategory.value
  while (node && !visited.has(String(node.categoryId))) {
    visited.add(String(node.categoryId))
    chain.unshift(node)
    node = categories.value.find((item) => String(item.categoryId) === String(node?.parentId))
  }
  return chain
})
const heading = computed(() =>
  route.query.keyword
    ? `“${route.query.keyword}”的搜索结果`
    : chosenCategory.value?.name || (route.name === 'categories' ? '全部分类' : '全部商品'),
)
let categoryRequest: Promise<void> | undefined
let categoriesLoaded = false
let brandRequest: AbortController | undefined

function change(values: Record<string, string | undefined>) {
  router.push({ name: 'search', query: { ...route.query, page: undefined, ...values } })
}
function sortSelected(value: string) {
  return value === 'sales'
    ? ['2', '3'].includes(String(route.query.sort))
    : String(route.query.sort || '') === value
}
function chooseSort(value: string) {
  const next = value === 'sales' ? (String(route.query.sort) === '3' ? '2' : '3') : value
  change({ sort: next || undefined })
}
function category(item: Category) {
  change({ category: String(item.categoryId) })
  showFilters.value = false
}
function resetFilters() {
  showFilters.value = false
  change({
    min: undefined,
    max: undefined,
    stock: undefined,
    category: undefined,
    sort: undefined,
    brandName: undefined,
    color: undefined,
    originPlace: undefined,
    launchedFrom: undefined,
    launchedTo: undefined,
  })
}
function filterProducts() {
  const min = minimum.value ? toCents(minimum.value) : undefined
  const max = maximum.value ? toCents(maximum.value) : undefined
  if ((minimum.value && min === undefined) || (maximum.value && max === undefined)) {
    filterError.value = '请输入最多两位小数的非负金额。'
    return
  }
  if (min !== undefined && max !== undefined && min > max) {
    filterError.value = '最低价不能高于最高价。'
    return
  }
  if (launchedFrom.value && launchedTo.value && launchedFrom.value > launchedTo.value) {
    filterError.value = '上市结束日期不能早于开始日期。'
    return
  }
  filterError.value = ''
  showFilters.value = false
  change({
    min: min === undefined ? undefined : String(min),
    max: max === undefined ? undefined : String(max),
    brandName: brandName.value.trim() || undefined,
    color: color.value.trim() || undefined,
    originPlace: originPlace.value.trim() || undefined,
    launchedFrom: launchedFrom.value || undefined,
    launchedTo: launchedTo.value || undefined,
  })
}

async function loadBrands() {
  if (brandRequest) return
  const current = new AbortController()
  brandRequest = current
  try {
    const result = await shopApi.brands(current.signal)
    if (!current.signal.aborted) brandOptions.value = result.list || []
  } catch {
    if (brandRequest === current) brandRequest = undefined
  }
}

function filterValue(value: unknown) {
  return typeof value === 'string' ? value : ''
}

async function load() {
  if (shopSearch.value) return reset()
  if (route.name === 'categories' && !route.query.category && !route.query.keyword) {
    reset()
    const path = route.fullPath
    loading.value = true
    await loadCategories()
    if (path === route.fullPath) loading.value = false
    return
  }
  await reload()
}
async function fetchProducts(pageNum: number, signal: AbortSignal) {
  if (route.query.category && !categoriesLoaded) {
    await loadCategories()
    if (signal.aborted) throw new DOMException('请求已取消', 'AbortError')
    if (!categoriesLoaded) throw new Error('分类加载失败，请重试。')
  }
  const categoryId = route.query.category || undefined
  const level = chosenCategory.value?.level
  const result = await shopApi.search(
    {
      keyword: route.query.keyword || undefined,
      pageNum,
      pageSize: CATALOG_PAGE_SIZE,
      sort: route.query.sort || undefined,
      primaryCategoryId: level === 0 ? categoryId : undefined,
      secondaryCategoryId: level === 1 ? categoryId : undefined,
      categoryId: level === 0 || level === 1 ? undefined : categoryId,
      minPrice: route.query.min || undefined,
      maxPrice: route.query.max || undefined,
      hasStock: route.query.stock ? 1 : undefined,
      brandName: filterValue(route.query.brandName) || undefined,
      color: filterValue(route.query.color) || undefined,
      originPlace: filterValue(route.query.originPlace) || undefined,
      launchedFrom: filterValue(route.query.launchedFrom) || undefined,
      launchedTo: filterValue(route.query.launchedTo) || undefined,
    },
    signal,
  )
  return { ...result, list: (result.list || []).flatMap((group) => group.spus || []) }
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
    brandName.value = filterValue(route.query.brandName)
    color.value = filterValue(route.query.color)
    originPlace.value = filterValue(route.query.originPlace)
    launchedFrom.value = filterValue(route.query.launchedFrom)
    launchedTo.value = filterValue(route.query.launchedTo)
    filterError.value = ''
    load()
  },
  { immediate: true },
)
onMounted(async () => {
  void loadCategories()
  try {
    hot.value = await shopApi.hotSearch()
  } catch {
    hot.value = []
  }
})
onUnmounted(() => {
  brandRequest?.abort()
})
</script>
<template>
  <nav
    v-if="
      !prototypeMode && !route.query.category && ['search', 'home'].includes(String(route.name))
    "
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
    <nav
      v-if="hot.length && !route.query.category && route.name !== 'categories'"
      class="hot-search"
      aria-label="热门搜索"
    >
      <span>热搜</span
      ><RouterLink
        v-for="item in hot.slice(0, 8)"
        :key="item.content"
        :to="{ name: 'search', query: { keyword: item.content } }"
        >{{ item.content }}</RouterLink
      >
    </nav>
    <section
      v-if="route.name === 'categories' && !route.query.category"
      class="category-directory"
      aria-label="商品分类目录"
    >
      <div class="results-heading">
        <h1>全部分类</h1>
        <RouterLink to="/search" class="text-button">浏览全部商品</RouterLink>
      </div>
      <div v-if="roots.length" class="xd-directory">
        <nav aria-label="快速定位">
          <button
            v-for="c in departments"
            :class="{ on: department?.categoryId === c.categoryId }"
            :aria-pressed="department?.categoryId === c.categoryId"
            :key="c.categoryId"
            @click="browseDepartment(c.categoryId)"
          >
            {{ c.name }}
          </button>
        </nav>
        <div class="category-directory-grid">
          <article
            v-for="root in department ? [department] : []"
            :id="'cat-' + root.categoryId"
            :key="root.categoryId"
            class="category-directory-group"
          >
            <h2>
              <RouterLink :to="{ name: 'search', query: { category: root.categoryId } }"
                >{{ root.name }} <span>全部商品 ›</span></RouterLink
              >
            </h2>
            <div
              v-for="child in directoryChildren(String(root.categoryId))"
              :key="child.categoryId"
            >
              <h3>
                <RouterLink :to="{ name: 'search', query: { category: child.categoryId } }">{{
                  child.name
                }}</RouterLink>
              </h3>
              <nav
                v-if="directoryChildren(String(child.categoryId)).length"
                :aria-label="child.name"
              >
                <RouterLink
                  v-for="leaf in directoryChildren(String(child.categoryId))"
                  :key="leaf.categoryId"
                  :to="{ name: 'search', query: { category: leaf.categoryId } }"
                  ><img
                    v-loading-image
                    v-if="leaf.imgUrl"
                    :src="mediaUrl(leaf.imgUrl)"
                    loading="lazy"
                    alt=""
                  />{{ leaf.name }}</RouterLink
                >
              </nav>
            </div>
          </article>
        </div>
      </div>
      <p v-else-if="categoryError" class="field-error">
        {{ categoryError }} <button class="text-button" @click="retryCategories">重新读取</button>
      </p>
      <p v-else-if="!loading" class="muted">暂时没有可浏览的分类。</p>
    </section>
    <nav v-if="ancestors.length" class="breadcrumb" aria-label="分类路径">
      <RouterLink :to="{ name: 'categories', query: { dept: ancestors[0]?.categoryId } }"
        >全部分类</RouterLink
      ><template v-for="item in ancestors" :key="item.categoryId"
        ><span aria-hidden="true">/</span
        ><RouterLink :to="{ name: 'search', query: { category: item.categoryId } }">{{
          item.name
        }}</RouterLink></template
      >
    </nav>
    <div
      v-if="route.name !== 'categories' || route.query.category || route.query.keyword"
      class="catalog-layout"
    >
      <div class="catalog-dimensions">
        <nav
          v-for="(items, depth) in levels"
          :key="depth"
          :aria-label="['商品大类', '商品分类', '商品细分'][depth]"
        >
          <strong>{{ depth ? ancestors[depth - 1]?.name : '分类' }}</strong>
          <button
            type="button"
            :aria-pressed="!ancestors[depth]"
            @click="change({ category: ancestors[depth - 1]?.categoryId })"
          >
            全部
          </button>
          <button
            v-for="c in items"
            type="button"
            :key="c.categoryId"
            :aria-pressed="c.categoryId === ancestors[depth]?.categoryId"
            @click="category(c)"
          >
            {{ c.name }}
          </button>
        </nav>
        <p v-if="categoryError" class="field-error">
          {{ categoryError }} <button @click="retryCategories">重试</button>
        </p>
      </div>
      <aside class="filters" :class="{ 'filters-open': showFilters }" aria-label="商品筛选">
        <button
          class="filter-toggle"
          type="button"
          :aria-expanded="showFilters"
          @click="showFilters = !showFilters"
        >
          <Filter aria-hidden="true" /> {{ showFilters ? '收起筛选' : '商品筛选' }}
        </button>
        <form @submit.prevent="filterProducts">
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
          <div v-if="!prototypeMode" class="catalog-facet-fields">
            <label>
              品牌
              <input
                v-model.trim="brandName"
                list="catalog-brands"
                maxlength="80"
                @focus="loadBrands"
              />
            </label>
            <datalist id="catalog-brands">
              <option v-for="brand in brandOptions" :key="brand.brandId" :value="brand.name" />
            </datalist>
            <label>颜色<input v-model.trim="color" maxlength="80" /></label>
            <label>产地<input v-model.trim="originPlace" maxlength="80" /></label>
            <label>
              上市起始日期
              <input v-model="launchedFrom" type="date" min="1000-01-01" max="9999-12-31" />
            </label>
            <label>
              上市结束日期
              <input v-model="launchedTo" type="date" min="1000-01-01" max="9999-12-31" />
            </label>
          </div>
          <p v-if="filterError" class="field-error" role="alert">{{ filterError }}</p>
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
        <button class="button clear-filter" @click="resetFilters">清除筛选</button>
      </aside>
      <section class="catalog-results" :aria-busy="loading || appending">
        <div class="results-heading">
          <h1>{{ heading }}</h1>
          <span v-if="!loading && !error">{{ total }} 件商品</span>
        </div>
        <div class="sort-bar">
          <span>排序</span
          ><button
            v-for="item in [
              { value: '', label: '综合' },
              { value: 'sales', label: '销量' },
              { value: '1', label: '最新' },
            ]"
            :key="item.value"
            :class="{ active: sortSelected(item.value) }"
            :aria-pressed="sortSelected(item.value)"
            @click="chooseSort(item.value)"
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
          <div class="catalog-view-switch" role="group" aria-label="商品显示方式">
            <button
              type="button"
              aria-label="卡片视图"
              :aria-pressed="layout === 'grid'"
              @click="layout = 'grid'"
            >
              卡片
            </button>
            <button
              type="button"
              aria-label="列表视图"
              :aria-pressed="layout === 'list'"
              @click="layout = 'list'"
            >
              列表
            </button>
          </div>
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
        <div v-else class="product-grid" :class="{ 'catalog-list': layout === 'list' }">
          <ConsumerProductCard v-for="item in products" :key="item.spuId" :product="item" />
        </div>
        <p v-if="appending" role="status">正在加载更多商品…</p>
        <p v-else-if="appendError" role="alert">
          商品加载失败：{{ appendError }} <button class="button" @click="next">重试加载</button>
        </p>
        <nav
          v-if="pages > 1 && !error && !loading"
          ref="pager"
          class="pagination"
          aria-label="商品分页"
        >
          <button
            class="button"
            :disabled="page <= 1"
            @click="page - 1 === firstPage ? reload() : change({ page: String(page - 1) })"
          >
            上一页</button
          ><span aria-current="page">{{ page }} / {{ pages }}</span
          ><button
            class="button"
            :disabled="page >= pages || page >= 500"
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
.catalog-facet-fields {
  display: flex;
  flex: 1 1 100%;
  flex-wrap: wrap;
  gap: 6px 12px;
  min-width: 0;
}
.catalog-facet-fields label {
  display: grid;
  flex: 1 1 110px;
  gap: 4px;
  max-width: 180px;
  font-size: 13px;
}
.catalog-facet-fields input {
  width: 100%;
  min-width: 0;
  min-height: 32px;
}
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
@media (pointer: coarse) {
  .catalog-layout .filters .price-inputs input,
  .catalog-layout .filters .catalog-facet-fields input,
  .catalog-layout .catalog-results .sort-bar select {
    min-height: 44px;
    font-size: 16px;
  }
  .catalog-layout .filters .price-inputs input {
    width: 100px;
  }
  .catalog-facet-fields label {
    min-width: 0;
  }
  .catalog-facet-fields label:has(input[type='date']) {
    flex-basis: 164px;
  }
  .catalog-layout .catalog-results .sort-bar button,
  .catalog-layout .catalog-dimensions button,
  .catalog-layout .filters button,
  .catalog-layout .pagination button,
  .category-directory .xd-directory > nav button {
    min-height: 44px;
  }
}
</style>
