<script setup lang="ts">
import { vLoadingImage } from '../lib/loadingImage'
import { mediaUrl } from '../lib/media'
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
import { useSession } from '../stores/session'
import { consumerCenter } from '../api/consumer-center'
import {
  Coins,
  DeviceMobile,
  Monitor,
  Refrigerator,
  TShirt,
  Handbag,
  Basketball,
  MagicStick,
  House,
  Bowl,
  Pizza,
  Baby,
  PawPrint,
  Refresh,
  StarFilled,
  Grid,
  UserFilled,
  ArrowLeft,
  ArrowRight,
} from '../consumer/icons'
import ProductImage from '../components/ProductImage.vue'
import LoadingDots from '../components/LoadingDots.vue'
import HomeQuickLinks from '../components/HomeQuickLinks.vue'
import HomeCategoryFeed from '../components/HomeCategoryFeed.vue'
import { prototypeMode } from '../lib/mode'

import ShopIcon from '../components/ShopIcon.vue'
import ConsumerProductCard from '../components/ConsumerProductCard.vue'

import CatalogView from './CatalogView.vue'
import StorefrontBanner from '../components/StorefrontBanner.vue'

const route = useRoute()
const touchFeed =
  !prototypeMode && (window.matchMedia('(pointer: coarse)').matches || navigator.maxTouchPoints > 0)
const catalogQuery = computed(() =>
  ['keyword', 'category', 'sort', 'min', 'max', 'page', 'stock', 'kind'].some(
    (key) => route.query[key] !== undefined,
  ),
)

const categories = ref<Category[]>([])
const banners = ref<Banner[]>([])

const configuredSections = ref<StorefrontSection[]>([])
const sectionsConfigured = ref(false)
const sectionsError = ref('')
const floors = ref<{ category: Category; products: Product[]; unavailable: boolean }[]>([])
const homePending = ref(true),
  categoriesPending = ref(true)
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
const activeBanners = computed(() =>
  banners.value.filter((item) => item.imgUrl && (!item.position || item.position === 'HERO')),
)
const currentBanner = computed(
  () => activeBanners.value[slide.value % Math.max(1, activeBanners.value.length)],
)

const session = useSession()
const nickname = ref('')
const points = ref<number>()
const orderCounts = ref<Record<string, number>>()
const orderLinks = [
  ['pendingPayment', '待付款', '/orders?status=1'],
  ['pendingShipment', '待发货', '/orders?status=2'],
  ['pendingReceipt', '待收货', '/orders?status=3'],
  ['aftersales', '退换售后', '/aftersales'],
] as const
watch(
  () => session.sessionId,
  async (id) => {
    nickname.value = ''
    points.value = undefined
    orderCounts.value = undefined
    if (!id) return
    try {
      const summary = await consumerCenter.summary()
      if (session.sessionId !== id) return
      nickname.value = summary.profile.nickname
      points.value = summary.points.availablePoints
      orderCounts.value = summary.orderCounts
      return
    } catch {
      if (session.sessionId !== id) return
    }
    const [profile, account] = await Promise.allSettled([
      consumerCenter.profile(),
      consumerCenter.points(),
    ])
    if (session.sessionId !== id) return
    if (profile.status === 'fulfilled') nickname.value = profile.value.nickname
    if (account.status === 'fulfilled') points.value = account.value.availablePoints
  },
  { immediate: true },
)
const families = computed(() =>
  [...roots.value].sort((a, b) => children(b).length - children(a).length),
)
function children(c: Category) {
  return categories.value.filter((t) => t.parentId === c.categoryId)
}
function link(c: Category) {
  return { name: 'search', query: { category: c.categoryId } }
}
const active = ref<Category>()
let hoverTimer: ReturnType<typeof setTimeout> | undefined
function showMenu(c?: Category, delay = 0) {
  clearTimeout(hoverTimer)
  if (delay)
    hoverTimer = setTimeout(() => {
      active.value = c
    }, delay)
  else active.value = c
}
const selected = ref('')
const page = ref(1)
const recommendationPending = computed(
  () =>
    homePending.value || (!sectionsConfigured.value && !sectionsError.value && floorLoading.value),
)
const availableSections = computed(() =>
  configuredSections.value.filter((section) => section.state === 'AVAILABLE'),
)
const featured = computed(() => {
  if (recommendationPending.value || sectionsError.value) return []
  const groups = sectionsConfigured.value ? availableSections.value : floors.value
  const interleaved = Array.from({ length: 10 }, (_, index) =>
    groups.map((group) => group.products[index]).filter((item): item is Product => !!item),
  ).flat()
  return [...new Map(interleaved.map((item) => [item.spuId, item])).values()]
})
const display = computed(() => {
  if (selected.value)
    return (
      availableSections.value.find((section) => section.sectionId === selected.value)?.products ??
      []
    )
  const pos = ((page.value - 1) * 10) % Math.max(featured.value.length, 1)
  return [...featured.value.slice(pos), ...featured.value.slice(0, pos)]
})
const sidePromos = computed(() =>
  ['SIDE_A', 'SIDE_B'].map((pos) => banners.value.find((b) => b.position === pos)),
)
const floorPromos = computed(() => banners.value.filter((b) => b.position === 'FLOOR'))
const icons = [
  DeviceMobile,
  Monitor,
  Refrigerator,
  TShirt,
  Handbag,
  Basketball,
  MagicStick,
  House,
  Bowl,
  Pizza,
  Baby,
  PawPrint,
]

/** 按类目名称匹配语义图标，未命中时回退到顺序图标，避免类目排序变化造成错配 */
function categoryIcon(name: string, index: number) {
  const n = name || ''
  if (/手机|数码|电话|移动|耳机|影像|摄影|相机|录音/.test(n)) return DeviceMobile
  if (/电脑|办公|显示器|笔记本|平板/.test(n)) return Monitor
  if (/家电|冰箱|洗衣机|空调|电视|厨电|生活电器/.test(n)) return Refrigerator
  if (/服饰|服装|衣|裤|裙|衬衫|配饰|眼镜/.test(n)) return TShirt
  if (/箱包|鞋靴|包袋|皮具/.test(n)) return Handbag
  if (/运动|户外|篮球|足球|健身|骑行|钓鱼/.test(n)) return Basketball
  if (/美妆|化妆|护肤|洗护|香水|个护|美容/.test(n)) return MagicStick
  if (/厨具|餐具|厨房|日用|碗|餐饮器具/.test(n)) return Bowl
  if (/食品|生鲜|零食|水果|蔬菜|肉类|海鲜|饮品|咖啡|茶饮|烘焙/.test(n)) return Pizza
  if (/宠物|猫|狗|水族|小宠/.test(n)) return PawPrint
  if (/母婴|玩具|婴儿|幼儿|童装|孕产/.test(n)) return Baby
  if (/家居|家装|家具|家纺|建材|收纳/.test(n)) return House
  return icons[index % icons.length]
}
let bannerTouch: Touch | undefined
function startSwipe(e: TouchEvent) {
  bannerTouch = e.touches.length === 1 ? e.touches[0] : undefined
  stopTimer()
}
function pickGroup(id: string) {
  selected.value = id
  page.value = 1
}
function swipe(e: TouchEvent) {
  const start = bannerTouch
  bannerTouch = undefined
  const end = e.changedTouches[0]
  if (e.touches.length) return
  if (e.type === 'touchend' && start && end && start.identifier === end.identifier) {
    const dx = end.clientX - start.clientX
    if (Math.abs(dx) > 40 && Math.abs(dx) > Math.abs(end.clientY - start.clientY))
      goTo(slide.value + (dx < 0 ? 1 : -1))
  }
  startTimer()
}
const highlights = computed(
  () =>
    availableSections.value.find((section) => section.title === '潮电数码')?.products[0] ??
    featured.value[0],
)
const personal = [
  ['我的订单', '/orders', 'check'],
  ['收藏夹', '/account/favorites', 'heart'],
  ['优惠券', '/account/coupons', 'coupon'],
  ['消息', '/account/messages', 'message'],
]
async function load() {
  const era = ++generation
  if (catalogQuery.value) return
  categoryError.value = ''
  sectionsError.value = ''
  configuredSections.value = []
  sectionsConfigured.value = false
  banners.value = []
  floors.value = []
  homePending.value = true
  categoriesPending.value = true
  floorLoading.value = true
  selected.value = ''
  page.value = 1
  const home = shopApi
    .home()
    .then((data) => {
      if (era !== generation) return
      if (!Array.isArray(data?.sections)) throw new Error()
      sectionsConfigured.value = data.configured
      configuredSections.value = data.sections
      banners.value = Array.isArray(data.banners) ? data.banners : []
    })
    .catch(() => {
      if (era === generation) sectionsError.value = '首页推荐暂时无法加载'
    })
    .finally(() => {
      if (era === generation) homePending.value = false
    })
  const directory = shopApi
    .categories()
    .then((data) => {
      if (era === generation) categories.value = data
    })
    .catch(() => {
      if (era !== generation) return
      categories.value = []
      categoryError.value = '分类暂时无法加载'
    })
    .finally(() => {
      if (era === generation) categoriesPending.value = false
    })
  await Promise.all([directory, home])
  if (era !== generation) return
  if (!sectionsError.value && !sectionsConfigured.value) await loadFloors(era)
  else floorLoading.value = false
}

/** 按一级分类拉取楼层商品：真实数据驱动，不伪造运营内容 */
async function loadFloors(era: number) {
  floorLoading.value = true
  // The course seed taxonomy remains searchable for smoke tests, outside homepage curation.
  const targets = roots.value
    .filter((category) => category.categoryId !== '9910000001101')
    .slice(0, 8)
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
watch(activeBanners, (rows) => {
  slide.value = 0
  startTimer()
  if (rows.length > 1 && !reducedMotion) {
    const warm = new Image()
    warm.fetchPriority = 'low'
    warm.src = mediaUrl(rows[1].imgUrl)
  }
})
onMounted(startTimer)
onBeforeUnmount(() => {
  clearTimeout(hoverTimer)
  generation++
  stopTimer()
})
</script>

<template>
  <CatalogView v-if="catalogQuery" />
  <div class="xd-front" v-else>
    <section class="xd-first">
      <nav
        class="xd-cats"
        aria-label="全部分类"
        @mouseleave="showMenu(undefined, 140)"
        @keydown.esc="showMenu()"
        @focusout="
          !($event.currentTarget as HTMLElement).contains($event.relatedTarget as Node) &&
          showMenu()
        "
      >
        <RouterLink class="xd-all" to="/categories"
          ><Grid /> 全部分类 <span>全部 ›</span></RouterLink
        >
        <div
          v-if="categoriesPending && !families.length"
          class="xd-category-loading"
          role="status"
          aria-label="正在加载分类"
        >
          <i v-for="n in 12" :key="n" class="home-shimmer" aria-hidden="true" />
        </div>
        <div
          class="xd-row"
          v-for="(c, i) in families.slice(0, 12)"
          :key="c.categoryId"
          @mouseenter="showMenu(c, active ? 160 : 90)"
          :class="{ expanded: active?.categoryId === c.categoryId }"
          @focusin="showMenu(c)"
        >
          <component :is="categoryIcon(c.name, i)" /><RouterLink :to="link(c)">{{
            c.name
          }}</RouterLink>
          <RouterLink
            v-for="child in children(c).slice(0, 2)"
            :key="child.categoryId"
            :to="link(child)"
          >
            {{ child.name }}</RouterLink
          >
          <div
            class="xd-fly"
            v-if="active?.categoryId === c.categoryId && children(c).length"
            @mouseenter="showMenu(c)"
          >
            <RouterLink :to="link(c)">{{ c.name }}精选 ›</RouterLink>
            <div v-for="sub in children(c)" :key="sub.categoryId">
              <RouterLink :to="link(sub)">{{ sub.name }} ›</RouterLink>
              <RouterLink v-for="leaf in children(sub)" :key="leaf.categoryId" :to="link(leaf)"
                ><img v-loading-image v-if="leaf.imgUrl" :src="mediaUrl(leaf.imgUrl)" alt="" />{{
                  leaf.name
                }}</RouterLink
              >
            </div>
          </div>
        </div>
        <p v-if="categoryError" role="alert">
          {{ categoryError }} <button class="text-button" @click="load">重试</button>
        </p>
      </nav>
      <div class="xd-stage">
        <div
          class="xd-ad"
          @mouseenter="hoverCarousel(true)"
          @mouseleave="hoverCarousel(false)"
          @focusin="stopTimer"
          @focusout="startTimer"
          @touchstart.passive="startSwipe"
          @touchend.passive="swipe"
          @touchcancel.passive="swipe"
        >
          <Transition v-if="currentBanner" name="home-banner">
            <StorefrontBanner :key="currentBanner.imgUrl" :banner="currentBanner" eager />
          </Transition>
          <div
            v-else-if="recommendationPending"
            class="hero-pending"
            role="status"
            aria-label="正在加载推荐"
          >
            <LoadingDots />正在加载推荐
          </div>
          <RouterLink v-else-if="highlights?.mainImgUrl" :to="'/products/' + highlights.spuId">
            <ProductImage :src="highlights.mainImgUrl" :alt="highlights.spuName" eager />
          </RouterLink>
          <RouterLink v-else to="/search" class="browse-all">浏览全部商品 →</RouterLink>
          <template v-if="activeBanners.length > 1">
            <button class="xd-arrow" aria-label="上一张" @click="goTo(slide - 1)">
              <ArrowLeft aria-hidden="true" />
            </button>
            <button class="xd-arrow next" aria-label="下一张" @click="nextSlide">
              <ArrowRight aria-hidden="true" />
            </button>
            <div class="xd-dots">
              <button
                v-for="(b, i) in activeBanners"
                :key="b.imgUrl"
                :aria-label="'第' + (i + 1) + '张'"
                :aria-pressed="slide === i"
                :class="{ on: slide === i }"
                @click="goTo(i)"
              ></button>
            </div>
          </template>
        </div>
        <div class="xd-side">
          <strong>本周精选 <small>好物</small></strong>
          <div v-for="(promo, i) in sidePromos" :key="i">
            <StorefrontBanner v-if="promo" :banner="promo" />
            <RouterLink v-else-if="featured[i]" :to="'/products/' + featured[i].spuId"
              ><ProductImage :src="featured[i].mainImgUrl" :alt="featured[i].spuName"
            /></RouterLink>
            <div
              v-else-if="recommendationPending"
              class="product-image home-shimmer"
              role="status"
              aria-label="正在加载本周精选"
            />
          </div>
        </div>
        <nav class="xd-icons">
          <div
            v-if="categoriesPending && !families.length"
            class="xd-icons-loading"
            role="status"
            aria-label="正在加载分类"
          >
            <i v-for="n in 9" :key="n" class="home-shimmer" aria-hidden="true" />
          </div>
          <RouterLink v-for="(c, i) in families.slice(0, 9)" :key="c.categoryId" :to="link(c)"
            ><component :is="categoryIcon(c.name, i)" />{{ c.name }}</RouterLink
          >
          <RouterLink to="/categories"><Grid />全部分类</RouterLink>
        </nav>
        <HomeQuickLinks
          :promotion="highlights"
          :new-arrival="featured[1] ?? featured[0]"
          :pending="recommendationPending"
        />
      </div>
      <aside class="xd-member">
        <div class="xd-who">
          <RouterLink to="/account" aria-label="会员中心"><UserFilled /></RouterLink>
          <div>
            <b>{{ nickname || 'Hi，欢迎来逛' }}</b><RouterLink
              v-if="!session.loggedIn"
              to="/register"
              >免费注册</RouterLink
            >
            <RouterLink v-else to="/account">会员中心</RouterLink>
            <RouterLink to="/open-shop">申请开店</RouterLink>
          </div>
        </div>
        <nav v-if="session.loggedIn" class="xd-pending" aria-label="订单进度">
          <RouterLink v-for="[key, label, path] in orderLinks" :key="key" :to="path">
            <b>{{ Number.isSafeInteger(orderCounts?.[key]) ? orderCounts?.[key] : '—' }}</b>
            {{ label }}
          </RouterLink>
        </nav>
        <template v-else>
          <strong>登录解锁更多精彩</strong>
          <RouterLink class="xd-login" to="/login">立即登录</RouterLink>
        </template>
        <nav>
          <RouterLink v-for="[label, path, icon] in personal" :key="path" :to="path"
            ><ShopIcon :name="icon" />{{ label }}</RouterLink
          >
        </nav>
        <RouterLink to="/account/points" class="xd-sign"
          ><b>{{ points === undefined ? '签到赚积分' : '可用积分 ' + points }}</b
          ><span>去签到 ›</span><i><Coins /></i
        ></RouterLink>
      </aside>
    </section>
    <nav class="xd-tabs" aria-label="为你推荐">
      <button :class="{ on: !selected }" :aria-pressed="!selected" @click="pickGroup('')">
        <StarFilled />精选推荐
      </button>
      <button
        v-for="group in configuredSections"
        :key="group.sectionId"
        :class="{ on: selected === group.sectionId }"
        :aria-pressed="selected === group.sectionId"
        @click="pickGroup(group.sectionId)"
      >
        <ProductImage v-if="group.products?.length" :src="group.products[0].mainImgUrl" alt="" />{{
          group.title
        }}
      </button>
      <button v-if="!selected && display.length > 10" @click="page++"><Refresh />换一批</button>
    </nav>
    <p v-if="sectionsError" role="alert">
      {{ sectionsError }} <button class="text-button" @click="load">重新加载</button>
    </p>
    <div
      v-else-if="recommendationPending"
      class="product-grid pending-grid"
      role="status"
      aria-label="正在加载商品"
    >
      <i v-for="n in 5" :key="n" />
    </div>
    <p v-else-if="!selected && !display.length">暂无精选商品</p>
    <template v-if="selected"
      ><p
        v-for="group in configuredSections.filter(
          (v) => v.sectionId === selected && v.state !== 'AVAILABLE',
        )"
        :key="group.sectionId"
      >
        {{ group.state === 'EMPTY' ? '暂时没有可展示的商品' : '商品暂不可读取' }}
      </p></template
    >
    <div v-if="display.length" class="product-grid">
      <ConsumerProductCard v-for="item in display.slice(0, 20)" :key="item.spuId" :product="item" />
    </div>
    <RouterLink class="xd-more" to="/search">浏览全部商品 ›</RouterLink>
    <PublicNotices />
    <StorefrontBanner v-for="banner in floorPromos" :key="banner.imgUrl" :banner="banner" />
    <section v-for="floor in floors" :key="floor.category.categoryId" class="cx-floor">
      <header class="cx-floor__head">
        <h2>{{ floor.category.name }}</h2>
        <RouterLink :to="link(floor.category)">查看全部 ›</RouterLink>
      </header>
      <p v-if="floor.unavailable">商品暂不可读取</p>
      <div class="product-grid">
        <ConsumerProductCard v-for="item in floor.products" :key="item.spuId" :product="item" />
      </div>
    </section>
    <HomeCategoryFeed v-if="touchFeed && !categoriesPending" :categories="roots" />
  </div>
</template>
<style scoped>
@media (pointer: coarse) {
  .xd-front .xd-ad :deep(.storefront-banner),
  .xd-front .xd-ad > a {
    touch-action: pan-y pinch-zoom;
  }
  .xd-front .xd-ad :deep(img) {
    object-fit: cover;
  }
  .xd-front .xd-ad .xd-arrow {
    opacity: 1;
    top: calc(50% - 22px);
    width: 44px;
    height: 44px;
    background: transparent;
  }
  .xd-front .xd-ad .xd-arrow svg {
    width: 28px;
    height: 28px;
    padding: 5px;
    border-radius: 50%;
    background: rgb(0 0 0 / 36%);
  }
  .xd-front .xd-ad .xd-dots {
    left: 50%;
    bottom: 0;
    transform: translateX(-50%);
    max-width: calc(100% - 88px);
    overflow-x: auto;
    gap: 0;
  }
  .xd-front .xd-ad .xd-dots button {
    display: grid;
    place-items: center;
    flex: 0 0 28px;
    height: 32px;
    background: transparent;
    padding: 0;
  }
  .xd-front .xd-ad .xd-dots button::before {
    content: '';
    width: 7px;
    height: 7px;
    border-radius: 5px;
    background: #fffa;
    box-shadow: 0 0 2px #0008;
  }
  .xd-front .xd-ad .xd-dots .on::before {
    width: 18px;
    background: white;
  }
  .xd-front .xd-tabs button {
    min-height: 44px;
  }
}
</style>
