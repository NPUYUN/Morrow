<script setup lang="ts">
import { computed, ref, watch, onUnmounted, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ShoppingCart, Goods } from '@element-plus/icons-vue'
import { useSession } from './stores/session'
import { errorMessage } from './api/client'
import { focusPage } from './lib/focus'
import ProductSearch from './components/ProductSearch.vue'
import { useCart } from './stores/cart'
import ConsumerNav from './components/ConsumerNav.vue'
import { prototypeMode } from './lib/mode'
import './consumer.scss'
import './consumer/consumer.scss'
import './consumer/flows.scss'
const route = useRoute(),
  router = useRouter(),
  session = useSession(),
  cart = useCart()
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
  <div class="consumer-storefront" :class="{ 'consumer-auth-page': authPage }">
    <a class="skip-link" href="#main">跳到主要内容</a>
    <header class="site-header">
      <div v-if="!authPage" class="utility container">
        <div class="desktop-utility">
          <RouterLink to="/open-shop">申请开店</RouterLink>
          <RouterLink to="/account">会员中心</RouterLink>
          <RouterLink v-if="!prototypeMode" to="/account/addresses">收货地址</RouterLink>
          <RouterLink to="/orders">我的订单</RouterLink
          ><template v-if="session.loggedIn"
            ><span>已登录</span><button :disabled="busy" @click="logout">退出登录</button></template
          ><RouterLink v-else :to="{ name: 'login', query: { redirect: route.fullPath } }"
            >登录</RouterLink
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
      <div class="header-main container">
        <RouterLink to="/" class="brand" aria-label="鑫动商城首页"
          ><Goods aria-hidden="true" /><span>鑫动商城</span></RouterLink
        >
        <ProductSearch />
        <RouterLink
          to="/cart"
          class="cart-link"
          :aria-label="cart.count ? `购物车，${cart.count}件商品` : '购物车'"
          ><ShoppingCart aria-hidden="true" /><span>购物车</span
          ><b v-if="cart.count" class="cart-badge">{{
            cart.count > 99 ? '99+' : cart.count
          }}</b></RouterLink
        >
      </div>
    </header>
    <ConsumerNav />
    <p v-if="notice" class="global-notice container" role="alert">
      {{ notice }}<button @click="notice = ''" aria-label="关闭提示">关闭</button>
    </p>
    <main id="main" class="container main-content" tabindex="-1">
      <RouterView v-slot="{ Component }">
        <Transition name="page" mode="out-in"
          ><div
            :key="route.path === '/checkout' ? route.fullPath : route.path"
            class="route-surface"
            :class="surfaceClass"
          >
            <component :is="Component" /></div
        ></Transition>
      </RouterView>
    </main>
    <footer class="site-footer">
      <div class="container">
        <RouterLink to="/" class="footer-brand">鑫动商城</RouterLink>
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
