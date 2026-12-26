<script setup lang="ts">
import { ref, onMounted, onUnmounted, watch, nextTick } from 'vue'
import { useRoute } from 'vue-router'
import {
  ArrowLeft,
  ArrowRight,
  House,
  Grid,
  Timer,
  Ticket,
  Calendar,
  StarFilled,
  Present,
  Shop,
} from '../consumer/icons'
const route = useRoute()
const track = ref<HTMLElement>()
const frame = ref<HTMLElement>()
const overflow = ref(false)
const previous = ref(false),
  next = ref(false)
let observer: ResizeObserver | undefined
const links = [
  ['/', '首页'],
  ['/categories', '全部分类'],
  ['/promotions', '限时活动'],
  ['/coupons', '领券中心'],
  ['/account/points', '积分与签到'],
  ['/account/exchanges', '积分兑换'],
  ['/account/favorites', '我的收藏'],
  ['/search?kind=shops', '逛店铺'],
]
const icons = [House, Grid, Timer, Ticket, Calendar, Present, StarFilled, Shop]
function measure() {
  const element = track.value
  if (!element) return
  overflow.value = element.scrollWidth > (frame.value?.clientWidth || element.clientWidth) + 2
  previous.value = element.scrollLeft > 2
  next.value = element.scrollLeft + element.clientWidth < element.scrollWidth - 2
}
function scroll(direction: number) {
  const element = track.value
  element?.scrollBy({
    left: direction * element.clientWidth,
    behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth',
  })
}
watch(
  () => route.path,
  async () => {
    await nextTick()
    const active = track.value?.querySelector<HTMLElement>('.router-link-exact-active')
    if (active && track.value) track.value.scrollLeft = active.offsetLeft - track.value.offsetLeft
    measure()
  },
)
onMounted(() => {
  observer = new ResizeObserver(measure)
  if (track.value) observer.observe(track.value)
  measure()
})
onUnmounted(() => observer?.disconnect())
</script>
<template>
  <nav class="consumer-navigation" aria-label="商城导航">
    <div
      ref="frame"
      class="container navigation-frame"
      :class="{ 'more-before': previous, 'more-after': next }"
    >
      <button
        v-if="overflow"
        :disabled="!previous"
        class="navigation-scroll previous"
        aria-label="向前查看更多导航"
        @click="scroll(-1)"
      >
        <ArrowLeft />
      </button>
      <div ref="track" class="navigation-track" @scroll.passive="measure">
        <RouterLink v-for="([path, label], i) in links" :key="path" :to="path"
          ><component :is="icons[i]" aria-hidden="true" />{{ label }}</RouterLink
        >
      </div>
      <button
        v-if="overflow"
        :disabled="!next"
        class="navigation-scroll next"
        aria-label="向后查看更多导航"
        @click="scroll(1)"
      >
        <ArrowRight />
      </button>
    </div>
  </nav>
</template>
