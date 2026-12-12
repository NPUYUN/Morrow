<script setup lang="ts">
import PublicNotices from '../components/PublicNotices.vue'
import { computed, ref, watch, onBeforeUnmount, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import {
  shopApi,
  type Category,
  type Product,
  type Banner,
  type StorefrontSection,
} from '../api/shop'
import { validPublicId } from '../api/public-commerce'
import { errorMessage } from '../api/client'
import ProductImage from '../components/ProductImage.vue'
import PageState from '../components/PageState.vue'
import ShopIcon from '../components/ShopIcon.vue'
import ConsumerProductCard from '../components/ConsumerProductCard.vue'
import ConsumerSectionHeading from '../components/ConsumerSectionHeading.vue'
import CatalogView from './CatalogView.vue'
import StorefrontBanner from '../components/StorefrontBanner.vue'

const route = useRoute()
const catalogQuery = computed(() =>
  ['keyword', 'category', 'sort', 'min', 'max', 'page', 'stock', 'kind'].some(
    (key) => route.query[key] !== undefined,
  ),
)

const products = ref<Product[]>([])
const categories = ref<Category[]>([])
const banners = ref<Banner[]>([])
const hot = ref<{ content: string }[]>([])
const configuredSections = ref<StorefrontSection[]>([])
const sectionsConfigured = ref(false)
const sectionsError = ref('')
const floors = ref<{ category: Category; products: Product[]; unavailable: boolean }[]>([])
const loading = ref(true)
const error = ref('')
const categoryError = ref('')
const floorLoading = ref(true)
const slide = ref(0)
let generation = 0
let timer: ReturnType<typeof setInterval> | undefined
const reducedMotion =
  typeof window !== 'undefined' &&
  typeof window.matchMedia === 'function' &&
  window.matchMedia('(prefers-reduced-motion: reduce)').matches

const roots = computed(() =>
  categories.value.filter((item) => !item.parentId || item.parentId === '0'),
)
function bannerTarget(item: Banner): string | undefined {
  const type = item.linkType || (item.spuId ? 'SPU' : undefined)
  const value = item.linkValue || item.spuId
  if (type === 'SPU' && value && validPublicId(String(value))) return `/products/${value}`
  if (type === 'CATEGORY' && value && validPublicId(String(value)))
    return `/?category=${encodeURIComponent(value)}`
  if (type === 'URL' && value) {
    try {
      const target = new URL(value, window.location.origin)
      if (target.protocol === 'https:' && target.origin === window.location.origin)
        return target.pathname + target.search + target.hash
    } catch {
      return undefined
    }
  }
  return undefined
}
function externalBanner(item: Banner): string | undefined {
  if (item.linkType !== 'URL' || !item.linkValue) return
  try {
    const url = new URL(item.linkValue)
    if (
      url.protocol === 'https:' &&
      !url.username &&
      !url.password &&
      url.origin !== window.location.origin
    )
      return url.href
  } catch {
    return
  }
}
const activeBanners = computed(() =>
  banners.value.filter((item) => item.imgUrl && (!item.position || item.position === 'HERO')),
)
const currentBanner = computed(
  () => activeBanners.value[slide.value % Math.max(1, activeBanners.value.length)],
)

function leaves(category: Category): Category[] {
  const children = categories.value.filter((item) => item.parentId === category.categoryId)
  if (!children.length) return [category]
  return children.flatMap((child) => leaves(child))
}

/** 次位卡 A：优先使用第 2 张运营图 */
const sideA = computed(
  () =>
    banners.value.find((item) => item.imgUrl && item.position === 'SIDE_A') ||
    activeBanners.value[1],
)
/** 次位卡 B：用第二个一级分类做品类入口（无图时用渐变兜底） */
const sideBPromo = computed(() =>
  banners.value.find((item) => item.position === 'SIDE_B' && item.imgUrl),
)
const floorPromos = computed(() =>
  banners.value.filter((item) => item.position === 'FLOOR' && item.imgUrl),
)
const sideB = computed(() => roots.value[1] || roots.value[0])

const shortcuts = [
  { label: '全部分类', to: '/categories', icon: 'category', tone: 'c1' },
  { label: '领券中心', to: '/coupons', icon: 'coupon', tone: 'c3' },
  { label: '限时活动', to: '/promotions', icon: 'activity', tone: 'c4' },
  { label: '积分与签到', to: '/account/points', icon: 'calendar', tone: 'c6' },
  { label: '我的收藏', to: '/account/favorites', icon: 'heart', tone: 'c5' },
  { label: '我的订单', to: '/orders', icon: 'check', tone: 'c2' },
  { label: '会员中心', to: '/account', icon: 'user', tone: 'c8' },
  { label: '申请开店', to: '/open-shop', icon: 'shop', tone: 'c7' },
]

async function load() {
  const era = ++generation
  if (catalogQuery.value) return
  loading.value = true
  error.value = ''
  categoryError.value = ''
  const results = await Promise.allSettled([
    shopApi.search({ pageNum: 1, pageSize: 10 }),
    shopApi.categories(),
    shopApi.hotSearch(),
    shopApi.home(),
  ])
  if (era !== generation) return
  const [catalog, directory, keywords, home] = results
  sectionsError.value = ''
  configuredSections.value = []
  sectionsConfigured.value = false
  if (home.status === 'fulfilled' && Array.isArray(home.value?.sections)) {
    sectionsConfigured.value = home.value.configured
    configuredSections.value = home.value.sections
  } else sectionsError.value = '首页编排暂不可读取'
  if (catalog.status === 'fulfilled' && Array.isArray(catalog.value?.list)) {
    products.value = [
      ...new Map(
        catalog.value.list.flatMap((group) => group.spus || []).map((item) => [item.spuId, item]),
      ).values(),
    ]
  } else {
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
    home.status === 'fulfilled' && Array.isArray(home.value?.banners) ? home.value.banners : []
  hot.value = keywords.status === 'fulfilled' && Array.isArray(keywords.value) ? keywords.value : []
  slide.value = 0
  loading.value = false
  if (!sectionsConfigured.value) void loadFloors(era)
  else {
    floors.value = []
    floorLoading.value = false
  }
}

/** 按一级分类拉取楼层商品：真实数据驱动，不伪造运营内容 */
async function loadFloors(era: number) {
  floorLoading.value = true
  const targets = roots.value.slice(0, 8)
  if (!targets.length) {
    floors.value = []
    floorLoading.value = false
    return
  }
  const results = await Promise.allSettled(
    targets.map((category) =>
      shopApi.search({ primaryCategoryId: category.categoryId, pageNum: 1, pageSize: 5 }),
    ),
  )
  if (era !== generation) return
  floors.value = targets.map((category, index) => {
    const result = results[index]
    const list =
      result.status === 'fulfilled' && Array.isArray(result.value?.list)
        ? result.value.list.flatMap((group) => group.spus || []).slice(0, 5)
        : []
    return { category, products: list, unavailable: result.status === 'rejected' }
  })

  floorLoading.value = false
}

function goTo(index: number) {
  const count = activeBanners.value.length
  if (!count) return
  slide.value = (index + count) % count
}
function nextSlide() {
  goTo(slide.value + 1)
}
function startTimer() {
  stopTimer()
  if (reducedMotion || activeBanners.value.length < 2) return
  timer = setInterval(nextSlide, 5200)
}
function stopTimer() {
  if (timer) clearInterval(timer)
  timer = undefined
}
function hoverCarousel(inside: boolean) {
  if (inside) stopTimer()
  else startTimer()
}

watch(
  () => catalogQuery.value,
  () => void load(),
  { immediate: true },
)
watch(activeBanners, () => startTimer())
onMounted(startTimer)
onBeforeUnmount(() => {
  generation++
  stopTimer()
})
</script>

<template>
  <PublicNotices />
  <CatalogView v-if="catalogQuery" />
  <div v-else class="cx-home">
    <!-- 首屏运营区：分类导航 + 轮播 + 双联次位 -->
    <section class="cx-hero" aria-label="商城运营区">
      <nav class="cx-hero__cats" aria-label="商品分类">
        <h2>
          <span>全部分类</span><RouterLink to="/categories" class="all-link">全部 ›</RouterLink>
        </h2>
        <template v-for="root in roots" :key="root.categoryId">
          <RouterLink
            class="cx-hero__cat"
            :to="{ name: 'search', query: { category: root.categoryId } }"
          >
            <i>{{ root.name.slice(0, 1) }}</i>
            <b>{{ root.name }}</b>
            <span>{{ leaves(root).length }}</span>
          </RouterLink>
          <div v-if="leaves(root).length > 1" class="cx-hero__cat-sub">
            <RouterLink
              v-for="leaf in leaves(root).slice(0, 6)"
              :key="leaf.categoryId"
              :to="{ name: 'search', query: { category: leaf.categoryId } }"
              >{{ leaf.name }}</RouterLink
            >
          </div>
        </template>
        <p v-if="categoryError" class="field-error">
          {{ categoryError }}
          <button class="text-button" @click="load">重试</button>
        </p>
        <div v-if="!roots.length && !categoryError" class="cx-hero__cats-empty">
          <RouterLink class="button" to="/categories">浏览全部分类</RouterLink>
        </div>
        <div class="all"><RouterLink to="/categories">查看全部类目 ›</RouterLink></div>
      </nav>

      <div
        class="cx-carousel"
        :aria-busy="loading"
        @mouseenter="hoverCarousel(true)"
        @mouseleave="hoverCarousel(false)"
      >
        <div v-if="loading" class="cx-carousel__loading">正在加载推荐…</div>
        <div v-else-if="!activeBanners.length" class="cx-carousel__fallback">
          <div class="kicker">XIN DONG STORE</div>
          <h1>好物慢慢挑</h1>
          <p>从分类开始逛，找到真正需要的那一件。</p>
          <div class="cx-carousel__actions">
            <RouterLink class="button primary" to="/categories">浏览分类</RouterLink>
            <RouterLink class="button" to="/search">全部商品</RouterLink>
          </div>
        </div>
        <template v-else>
          <div
            v-for="(item, index) in activeBanners"
            :key="item.imgUrl + index"
            class="cx-carousel__slide"
            :class="{ on: index === slide % activeBanners.length }"
          >
            <div class="cx-carousel__copy">
              <div class="kicker">FEATURED</div>
              <h1>{{ item.title || '本期精选好物' }}</h1>
              <p v-if="bannerTarget(item)">查看本期推荐内容</p>
              <div class="cx-carousel__actions">
                <a
                  v-if="externalBanner(item)"
                  class="button primary"
                  :href="externalBanner(item)"
                  target="_blank"
                  rel="noopener noreferrer"
                  >立即查看</a
                >
                <RouterLink
                  v-else-if="bannerTarget(item)"
                  class="button primary"
                  :to="bannerTarget(item)!"
                  >立即查看</RouterLink
                >
                <RouterLink class="button" to="/search">更多商品</RouterLink>
              </div>
            </div>
            <div class="cx-carousel__pic">
              <ProductImage :src="item.imgUrl" :alt="item.title || '运营主图'" eager />
            </div>
          </div>
          <button class="cx-carousel__arrow prev" aria-label="上一张" @click="goTo(slide - 1)">
            ‹
          </button>
          <button class="cx-carousel__arrow next" aria-label="下一张" @click="goTo(slide + 1)">
            ›
          </button>
          <div class="cx-carousel__dots" aria-label="选择运营图">
            <button
              v-for="(item, index) in activeBanners"
              :key="item.imgUrl + 'dot' + index"
              :aria-label="`第 ${index + 1} 张`"
              :aria-pressed="index === slide % activeBanners.length"
              @click="goTo(index)"
            />
          </div>
        </template>
      </div>

      <div class="cx-hero__side">
        <StorefrontBanner v-if="sideA" :banner="sideA" class="cx-side-card" />
        <RouterLink
          v-else
          class="cx-side-card empty"
          :to="sideB ? { name: 'search', query: { category: sideB.categoryId } } : '/search'"
        >
          <div>
            <div class="kicker">EXPLORE</div>
            <h3>{{ sideB?.name || '发现好物' }}</h3>
            <span class="go">按品类逛逛 ›</span>
          </div>
        </RouterLink>

        <StorefrontBanner v-if="sideBPromo" :banner="sideBPromo" class="cx-side-card" />
        <RouterLink
          v-else-if="sideB"
          class="cx-side-card"
          :to="{ name: 'search', query: { category: sideB.categoryId } }"
        >
          <img v-if="sideB.imgUrl" :src="sideB.imgUrl" :alt="sideB.name" loading="lazy" />
          <div>
            <div class="kicker">CATEGORY</div>
            <h3>{{ sideB.name }}</h3>
            <span class="go">{{ leaves(sideB).length }} 个品类 ›</span>
          </div>
        </RouterLink>
      </div>
    </section>

    <!-- 服务与会员 -->
    <section class="cx-member-strip" aria-label="会员与购物服务">
      <i><ShopIcon name="gift" /></i>
      <div>
        <strong>收藏与订单，一个入口全掌握</strong>
        <p>收藏心仪商品、查看订单进度、领取优惠券</p>
      </div>
      <RouterLink class="button" to="/account">进入会员中心</RouterLink>
    </section>

    <nav class="cx-quick" aria-label="快捷入口">
      <RouterLink v-for="item in shortcuts" :key="item.to" :to="item.to">
        <i :class="item.tone"><ShopIcon :name="item.icon" /></i>
        <span>{{ item.label }}</span>
      </RouterLink>
    </nav>

    <nav v-if="hot.length" class="cx-hotbar" aria-label="热门搜索">
      <span class="label">大家都在搜</span>
      <RouterLink
        v-for="(item, index) in hot.slice(0, 8)"
        :key="item.content"
        :to="{ name: 'search', query: { keyword: item.content } }"
        ><em v-if="index < 3">{{ index + 1 }}</em
        >{{ item.content }}</RouterLink
      >
      <RouterLink class="more" to="/search">更多 ›</RouterLink>
    </nav>

    <!-- 按真实一级分类组织的楼层 -->
    <StorefrontBanner
      v-for="(banner, index) in floorPromos"
      :key="banner.imgUrl + index"
      :banner="banner"
    />
    <p v-if="sectionsError" role="status">
      {{ sectionsError }} <button class="text-button" @click="load">重新读取</button>
    </p>
    <section v-for="section in configuredSections" :key="section.sectionId" class="cx-floor">
      <header class="cx-floor__head">
        <h2>{{ section.title }}</h2>
        <p v-if="section.subtitle">{{ section.subtitle }}</p>
      </header>
      <p v-if="section.state === 'UNAVAILABLE'" role="status">商品暂不可读取</p>
      <p v-else-if="section.state === 'EMPTY'">暂时没有可展示的商品</p>
      <div v-else class="product-grid">
        <ConsumerProductCard v-for="item in section.products" :key="item.spuId" :product="item" />
      </div>
    </section>
    <section v-for="floor in floors" :key="floor.category.categoryId" class="cx-floor">
      <header class="cx-floor__head">
        <h2>{{ floor.category.name }}</h2>
        <span>{{ leaves(floor.category).length }} 个品类</span>
        <RouterLink :to="{ name: 'search', query: { category: floor.category.categoryId } }"
          >查看全部 ›</RouterLink
        >
      </header>
      <div v-if="leaves(floor.category).length > 1" class="cx-floor__tiles">
        <RouterLink
          v-for="leaf in leaves(floor.category).slice(0, 6)"
          :key="leaf.categoryId"
          class="cx-floor__tile"
          :to="{ name: 'search', query: { category: leaf.categoryId } }"
        >
          <span class="thumb" :class="{ ini: !leaf.imgUrl }">
            <img v-if="leaf.imgUrl" :src="leaf.imgUrl" :alt="leaf.name" loading="lazy" />
            <em v-else>{{ leaf.name.slice(0, 1) }}</em>
          </span>
          <span>
            <b>{{ leaf.name }}</b>
            <span>查看商品</span>
          </span>
        </RouterLink>
      </div>
      <p v-if="floor.unavailable" role="status">
        商品暂不可读取 <button class="text-button" @click="load">重新读取</button>
      </p>
      <div v-else-if="floor.products.length" class="product-grid">
        <ConsumerProductCard v-for="item in floor.products" :key="item.spuId" :product="item" />
      </div>
      <div v-else class="cx-floor__empty">
        <b>{{ floor.category.name }}正在上新</b>
        <p>该品类暂时还没有上架商品，可以先去其他分类看看。</p>
        <RouterLink class="button" to="/categories">浏览其他分类</RouterLink>
      </div>
    </section>

    <section class="cx-floor" aria-label="为你推荐">
      <header class="cx-floor__head">
        <h2>为你推荐</h2>
        <span>按更新时间排序</span>
        <RouterLink to="/search">查看全部 ›</RouterLink>
      </header>
      <div v-if="loading" class="product-grid" role="status" aria-label="正在加载商品">
        <div v-for="n in 5" :key="n" class="skeleton-card">
          <div />
          <span /><span />
        </div>
      </div>
      <PageState v-else-if="error" title="商品暂时无法加载" :message="error" error @retry="load" />
      <PageState v-else-if="!products.length" title="暂时没有可展示的商品">
        <RouterLink class="button" to="/categories">浏览分类</RouterLink>
      </PageState>
      <div v-else class="product-grid">
        <ConsumerProductCard v-for="item in products" :key="item.spuId" :product="item" />
      </div>
    </section>
  </div>
</template>
