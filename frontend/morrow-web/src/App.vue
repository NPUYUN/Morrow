<script setup lang="ts">
import { computed, ref, watch, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Search, ShoppingCart, Goods } from '@element-plus/icons-vue'
import { useSession } from './stores/session'
import { errorMessage } from './api/client'
import { prototypeMode } from './lib/mode'
import PrototypeToolbar from './prototype/Toolbar.vue'
import AdminLayout from './portal/AdminLayout.vue'
const route = useRoute(),
  router = useRouter(),
  session = useSession()
const keyword = ref(''),
  notice = ref(''),
  busy = ref(false)
const admin = computed(
  () =>
    prototypeMode &&
    /^\/(merchant|platform)(\/|$)/.test(route.path) &&
    !route.path.endsWith('/login'),
)
watch(
  () => route.query.keyword,
  (value) => {
    keyword.value = String(value || '')
  },
  { immediate: true },
)
function search() {
  router.push({
    name: 'search',
    query: keyword.value.trim() ? { keyword: keyword.value.trim() } : {},
  })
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
    notice.value = errorMessage(error)
  } finally {
    busy.value = false
  }
}
// Register before child pages can receive a fast unauthorized response.
window.addEventListener('morrow:session-expired', expired)
onUnmounted(() => window.removeEventListener('morrow:session-expired', expired))
</script>
<template>
  <PrototypeToolbar v-if="prototypeMode" />
  <AdminLayout v-if="admin"><RouterView :key="route.path" /></AdminLayout>
  <template v-else>
    <a class="skip-link" href="#main">跳到主要内容</a>
    <header class="site-header">
      <div class="utility container">
        <RouterLink to="/">鑫动商城</RouterLink>
        <div>
          <RouterLink to="/open-shop">申请开店</RouterLink>
          <RouterLink to="/account">会员中心</RouterLink>
          <RouterLink to="/orders">我的订单</RouterLink
          ><template v-if="session.loggedIn"
            ><span>已登录</span><button :disabled="busy" @click="logout">退出登录</button></template
          ><RouterLink v-else :to="{ name: 'login', query: { redirect: route.fullPath } }"
            >登录</RouterLink
          >
        </div>
      </div>
      <div class="header-main container">
        <RouterLink to="/" class="brand" aria-label="鑫动商城首页"
          ><Goods aria-hidden="true" /><span>鑫动商城</span></RouterLink
        >
        <form class="search-form" role="search" @submit.prevent="search">
          <label class="sr-only" for="site-search">搜索商品</label
          ><input
            id="site-search"
            v-model="keyword"
            type="search"
            placeholder="搜索商品"
            maxlength="100"
          /><button aria-label="搜索" type="submit"><Search aria-hidden="true" /></button>
        </form>
        <RouterLink to="/cart" class="cart-link" aria-label="购物车"
          ><ShoppingCart aria-hidden="true" /><span>购物车</span></RouterLink
        >
      </div>
    </header>
    <nav class="consumer-navigation">
      <div class="container">
        <RouterLink to="/">首页</RouterLink><RouterLink to="/categories">全部分类</RouterLink
        ><RouterLink to="/promotions">限时活动</RouterLink
        ><RouterLink to="/coupons">领券中心</RouterLink
        ><RouterLink to="/account/points">积分好物</RouterLink
        ><RouterLink to="/account/favorites">我的收藏</RouterLink>
      </div>
    </nav>
    <p v-if="notice" class="global-notice container" role="alert">
      {{ notice }}<button @click="notice = ''" aria-label="关闭提示">关闭</button>
    </p>
    <main id="main" class="container main-content" tabindex="-1">
      <RouterView :key="route.path" />
    </main>
    <footer class="site-footer">
      <div class="container">
        <span class="footer-brand">鑫动商城</span><RouterLink to="/">全部商品</RouterLink
        ><RouterLink to="/cart">购物车</RouterLink>
      </div>
    </footer>
  </template>
</template>
