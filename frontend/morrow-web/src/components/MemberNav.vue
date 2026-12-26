<script setup lang="ts">
import { computed, onMounted, watch, nextTick, ref } from 'vue'
import { useRoute } from 'vue-router'
import { memberLinks } from '../portal/schema'
import { memberIcons } from '../consumer/member-icons'
const sideNav = ref<HTMLElement>()
function showCurrent() {
  const bar = sideNav.value,
    item = bar?.querySelector<HTMLElement>('a.active')
  if (!bar || !item || bar.scrollWidth <= bar.clientWidth) return
  bar.scrollLeft +=
    item.getBoundingClientRect().left -
    bar.getBoundingClientRect().left -
    (bar.clientWidth - item.clientWidth) / 2
}
onMounted(showCurrent)
const route = useRoute()
watch(
  () => route.path,
  () => nextTick(showCurrent),
)

const section = computed(() => {
  if (route.path.startsWith('/orders')) return route.name === 'review' ? 'reviews' : 'orders'
  if (route.path.startsWith('/aftersales')) return 'aftersales'
  return route.path.split('/')[2] || 'overview'
})
</script>
<template>
  <aside class="account-sidebar member-rail">
    <nav ref="sideNav" aria-label="会员中心">
      <RouterLink
        v-for="[key, label, path] in memberLinks"
        :key="key"
        :to="path"
        :class="{ active: section === key }"
        ><component :is="memberIcons[key!]" />{{ label }}</RouterLink
      >
      <RouterLink to="/account/balance" :class="{ active: section === 'balance' }"
        ><component :is="memberIcons.balance" />账户余额</RouterLink
      >
      <RouterLink to="/account/exchanges" :class="{ active: section === 'exchanges' }"
        ><component :is="memberIcons.exchanges" />积分兑换</RouterLink
      >
    </nav>
  </aside>
</template>
