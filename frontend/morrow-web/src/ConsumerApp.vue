<script setup lang="ts">
import { computed, ref, watch, onUnmounted, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ShoppingCart } from './consumer/icons'
import { useSession } from './stores/session'
import { errorMessage } from './api/client'
import { focusPage } from './lib/focus'
import { useDialogFallback } from './consumer/dialogFallback'
import ProductSearch from './components/ProductSearch.vue'
import { cartBadgeLabel, useCart } from './stores/cart'
import MemberNav from './components/MemberNav.vue'
import ConsumerNav from './components/ConsumerNav.vue'
import HomeSidePosters from './components/HomeSidePosters.vue'
import { vLoadingImage } from './lib/loadingImage'
import { prototypeMode } from './lib/mode'
import './consumer.scss'
import './consumer/consumer.scss'
import './consumer/flows.scss'
import './consumer/market.scss'
import './consumer/mobile.scss'
import './consumer/access.scss'
import './consumer/discover.scss'
import './consumer/shopper.scss'
import './consumer/member.scss'
import './consumer/store.scss'
import parcelArt from './consumer/parcel.svg'
import morrowMark from './consumer/morrow-mark.png'
import { User, House, Grid, Star, ArrowUpBold, ChatDotRound, Close } from './consumer/icons'
const route = useRoute(),
  router = useRouter(),
  session = useSession(),
  cart = useCart()
const contentRoot = ref<HTMLElement>()
useDialogFallback(contentRoot)
void router.isReady().then(() => nextTick(() => document.getElementById('store-boot')?.remove()))
const promo = ref(true)
try {
  promo.value = sessionStorage.getItem('xd-strip') !== 'off'
} catch {}
function dismissStrip() {
  promo.value = false
  try {
    sessionStorage.setItem('xd-strip', 'off')
  } catch {}
}
function backTop() {
  window.scrollTo({ top: 0, behavior: 'auto' })
}
const notice = ref(''),
  busy = ref(false),
  accountMenu = ref<HTMLDetailsElement>()
const surfaceClass = computed(() => {
  const path = route.path
  if (route.meta.notFound) return 'cx-error-page'
  if (path === '/cart') return 'cx-task-page cx-cart-page'
  if (path === '/checkout') return 'cx-task-page cx-checkout-page'
  if (path.startsWith('/payment/')) return 'cx-task-page cx-payment-page'
  if (path === '/orders') return 'cx-task-page cx-orders-page'
  if (path.startsWith('/orders/') || path.startsWith('/aftersales'))
    return 'cx-task-page cx-service-page'
  if (path.startsWith('/account') || path === '/coupons' || path.startsWith('/promotions'))
    return 'cx-account-page'
  if (/^\/(login|register|forgot-password)$/.test(path)) return 'cx-auth-page'
  if (path.startsWith('/shops/')) return 'cx-shop-page'
  if (path === '/open-shop') return 'cx-application-page'
  if (path.startsWith('/errors/')) return 'cx-error-page'
  return ''
})
const purchaseStep = computed(() =>
  route.path === '/cart'
    ? 1
    : route.path === '/checkout'
      ? 2
      : route.path.startsWith('/payment/')
        ? 3
        : 0,
)
const authPage = computed(() => /\/(login|register|forgot-password)$/.test(route.path))
watch(
  () => session.sessionId,
  (sessionId) => {
    if (sessionId) void cart.refresh()
    else cart.clear()
  },
  { immediate: true },
)
watch(
  () => route.fullPath,
  () => {
    const fromMenu = Boolean(accountMenu.value?.open)
    if (accountMenu.value) accountMenu.value.open = false
    if (fromMenu) nextTick(() => focusPage())
  },
)
function closeAccount(event: Event) {
  if (accountMenu.value && !accountMenu.value.contains(event.target as Node))
    accountMenu.value.open = false
}
document.addEventListener('pointerdown', closeAccount)
onUnmounted(() => document.removeEventListener('pointerdown', closeAccount))
function escapeAccount() {
  if (accountMenu.value) {
    accountMenu.value.open = false
    accountMenu.value.querySelector('summary')?.focus()
  }
}
function expired() {
  session.clear()
  notice.value = '登录已过期，请重新登录。'
  if (route.name !== 'login') router.replace({ name: 'login', query: { redirect: route.fullPath } })
}
async function logout() {
  busy.value = true
  try {
    await session.logout()
    notice.value = ''
    await router.push('/')
  } catch (error) {
    notice.value = '已退出本机登录，服务器会话注销未确认。'
    await router.push('/')
  } finally {
    busy.value = false
  }
}
// Register before child pages can receive a fast unauthorized response.
window.addEventListener('morrow:session-expired', expired)
onUnmounted(() => window.removeEventListener('morrow:session-expired', expired))
</script>
<template>
  <div
    class="consumer-storefront xd-market"
    :class="{
      'xd-home': route.name === 'home' && !Object.keys(route.query).length,
      'consumer-auth-page': authPage,
    }"
  >
    <a class="skip-link" href="#main">跳到主要内容</a>
    <header class="site-header">
      <div v-if="!authPage" class="utility container">
        <div class="desktop-utility">
          <span class="xd-hello"
            ><template v-if="!session.loggedIn"
              ><RouterLink :to="{ name: 'login', query: { redirect: route.fullPath } }"
                >亲，请登录</RouterLink
              >
              <RouterLink :to="{ name: 'register', query: { redirect: route.fullPath } }"
                >免费注册</RouterLink
              ></template
            >
            <RouterLink v-else to="/account">欢迎回来，鑫动会员</RouterLink>
            <RouterLink to="/account/messages">消息中心</RouterLink></span
          >
          <RouterLink to="/account/favorites">我的收藏</RouterLink>
          <RouterLink to="/open-shop">申请开店</RouterLink>
          <RouterLink to="/account">会员中心</RouterLink>
          <RouterLink v-if="!prototypeMode" to="/account/addresses">收货地址</RouterLink>
          <RouterLink to="/orders">我的订单</RouterLink
          ><template v-if="session.loggedIn"
            ><span>已登录</span><button :disabled="busy" @click="logout">退出登录</button></template
          >
        </div>
        <RouterLink to="/open-shop" class="mobile-open-shop">申请开店</RouterLink>
        <details ref="accountMenu" class="mobile-account" @keydown.esc="escapeAccount">
          <summary>我的账户</summary>
          <nav aria-label="账户菜单">
            <RouterLink v-if="!prototypeMode" to="/account/addresses">收货地址</RouterLink>
            <RouterLink to="/account">会员中心</RouterLink
            ><RouterLink to="/orders">我的订单</RouterLink
            ><button v-if="session.loggedIn" :disabled="busy" @click="logout">退出登录</button
            ><RouterLink v-else :to="{ name: 'login', query: { redirect: route.fullPath } }"
              >登录</RouterLink
            >
          </nav>
        </details>
      </div>
      <div class="xd-strip" v-if="promo && route.path === '/' && !Object.keys(route.query).length">
        <RouterLink to="/coupons"
          ><b>冬日好物节</b><span>跨店好券 · 领券再买</span><strong>去领券 ›</strong></RouterLink
        >
        <button type="button" aria-label="关闭活动横幅" @click="dismissStrip">
          <Close aria-hidden="true" />
        </button>
      </div>
      <div class="header-main container">
        <RouterLink to="/" class="brand" aria-label="鑫动商城首页">
          <img
            v-loading-image
            class="morrow-mark"
            :src="morrowMark"
            width="42"
            height="42"
            alt=""
          />
          <span>鑫动商城</span>
        </RouterLink>
        <ProductSearch v-if="!authPage" /><RouterLink v-else to="/" class="xd-back"
          >返回商城首页 ›</RouterLink
        >
        <RouterLink
          v-if="!authPage"
          to="/cart"
          class="cart-link"
          :aria-label="cart.count ? `购物车，${cart.count}件商品` : '购物车'"
          ><ShoppingCart aria-hidden="true" /><span>购物车</span
          ><b v-if="cart.count" class="cart-badge">{{ cartBadgeLabel(cart.count) }}</b></RouterLink
        >
      </div>
    </header>
    <ol v-if="purchaseStep" class="shopping-track container" aria-label="购物流程">
      <li
        v-for="(step, index) in ['购物车', '确认订单', '收银台']"
        :key="step"
        :class="{ passed: index + 1 <= purchaseStep }"
        :aria-current="index + 1 === purchaseStep ? 'step' : undefined"
      >
        <span>{{ index + 1 }}</span>{{ step }}
      </li>
    </ol>
    <ConsumerNav v-else-if="!authPage" />
    <nav
      v-if="(route.path === '/' && !Object.keys(route.query).length) || route.path === '/account'"
      class="xd-access container"
      aria-label="账户快捷入口"
    >
      <template v-if="session.loggedIn">
        <RouterLink to="/account">我的鑫动</RouterLink
        ><RouterLink to="/account/messages">消息</RouterLink>
        <RouterLink to="/open-shop">申请开店</RouterLink>
        <button type="button" :disabled="busy" @click="logout">退出登录</button>
      </template>
      <template v-else>
        <RouterLink to="/login">亲，请登录</RouterLink
        ><RouterLink to="/register">免费注册</RouterLink>
        <RouterLink to="/open-shop">申请开店</RouterLink>
      </template>
    </nav>
    <p v-if="notice" class="global-notice container" role="alert">
      {{ notice }}<button @click="notice = ''" aria-label="关闭提示">关闭</button>
    </p>
    <main ref="contentRoot" id="main" class="container main-content" tabindex="-1">
      <RouterView v-slot="{ Component }">
        <Transition name="page" mode="out-in"
          ><div
            :key="route.path === '/checkout' ? route.fullPath : route.path"
            class="route-surface"
            :class="surfaceClass"
          >
            <div v-if="authPage && !prototypeMode" class="access-panel">
              <div class="access-art" aria-hidden="true">
                <strong>好物在手，怦然鑫动</strong><img v-loading-image :src="parcelArt" alt="" />
              </div>
              <div class="access-body"><component :is="Component" /></div>
            </div>
            <div
              v-else-if="
                !prototypeMode &&
                (/^\/(orders|aftersales)(\/|$)/.test(route.path) ||
                  ['addresses', 'my-reviews'].includes(String(route.name)))
              "
              class="cx-account-page purchase-account"
            >
              <div class="account-layout">
                <MemberNav />
                <section class="account-content"><component :is="Component" /></section>
              </div>
            </div>
            <component v-else :is="Component" /></div
        ></Transition>
      </RouterView>
    </main>
    <HomeSidePosters v-if="route.name === 'home' && !Object.keys(route.query).length" />
    <aside class="xd-rail" v-if="!authPage">
      <RouterLink to="/cart" aria-label="购物车"><ShoppingCart /></RouterLink>
      <RouterLink to="/account/favorites" aria-label="收藏"><Star /></RouterLink>
      <RouterLink to="/account/messages" aria-label="消息"><ChatDotRound /></RouterLink>
      <button type="button" aria-label="回到顶部" @click="backTop"><ArrowUpBold /></button>
    </aside>
    <nav
      class="xd-mobile"
      v-if="
        !authPage &&
        !/^\/(products|checkout|payment|aftersales|orders\/|open-shop)/.test(route.path)
      "
      aria-label="手机导航"
    >
      <RouterLink to="/"><House />首页</RouterLink>
      <RouterLink to="/categories"><Grid />分类</RouterLink>
      <RouterLink to="/cart"
        ><ShoppingCart />购物车{{
          cart.count ? '(' + cartBadgeLabel(cart.count) + ')' : ''
        }}</RouterLink
      >
      <RouterLink to="/account"><User />我的</RouterLink>
    </nav>
    <footer class="site-footer" v-if="!authPage">
      <div class="container">
        <RouterLink to="/" class="footer-brand">
          <img
            v-loading-image
            class="morrow-mark"
            :src="morrowMark"
            width="34"
            height="34"
            alt=""
          />
          鑫动商城
        </RouterLink>
        <nav aria-label="商品与发现">
          <RouterLink to="/search">全部商品</RouterLink
          ><RouterLink to="/categories">商品分类</RouterLink
          ><RouterLink to="/coupons">领券中心</RouterLink>
        </nav>
        <nav aria-label="购物服务">
          <RouterLink to="/cart">购物车</RouterLink><RouterLink to="/orders">我的订单</RouterLink
          ><RouterLink to="/aftersales">售后服务</RouterLink>
        </nav>
        <nav aria-label="我的账户">
          <RouterLink to="/account">会员中心</RouterLink
          ><RouterLink to="/account/addresses">收货地址</RouterLink
          ><RouterLink to="/open-shop">申请开店</RouterLink>
        </nav>
      </div>
    </footer>
  </div>
</template>
