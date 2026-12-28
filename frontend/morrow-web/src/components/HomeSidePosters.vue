<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import poster from '../consumer/xton-side-poster.webp'

const sides = ['left', 'right'] as const
type Side = (typeof sides)[number]
const labels = { left: '左侧', right: '右侧' }
const storageKey = (side: Side) => 'morrow.consumer.xton-poster.v1.' + side
const wide = ref(false)
const dismissed = ref({ left: false, right: false })
const jumps = ref({ left: 0, right: 0 })
const decoyMessage = ref('')
let viewport: MediaQueryList | undefined

function syncViewport() {
  wide.value = viewport?.matches ?? false
}
onMounted(() => {
  viewport = window.matchMedia('(min-width: 1280px) and (min-height: 650px)')
  viewport.addEventListener('change', syncViewport)
  try {
    for (const side of sides)
      dismissed.value[side] = sessionStorage.getItem(storageKey(side)) === 'off'
  } catch {}
  syncViewport()
})
onUnmounted(() => viewport?.removeEventListener('change', syncViewport))

function dodge(side: Side, variant: 'jump' | 'wink') {
  jumps.value[side] = (jumps.value[side] + 1) % 3
  decoyMessage.value = labels[side] + (variant === 'jump' ? '关闭键跑掉了' : '鑫桐眨了眨眼')
}
function dismiss(side: Side, event: MouseEvent) {
  const focused = document.activeElement === event.currentTarget
  dismissed.value[side] = true
  try {
    sessionStorage.setItem(storageKey(side), 'off')
  } catch {}
  if (focused) document.getElementById('main')?.focus({ preventScroll: true })
}
</script>

<template>
  <template v-if="wide">
    <aside
      v-for="side in sides.filter((side) => !dismissed[side])"
      :key="side"
      class="xton-side-poster"
      :class="'xton-' + side"
      :aria-label="labels[side] + '鑫桐推广海报'"
    >
      <div class="xton-poster-art">
        <RouterLink to="/search" :aria-label="labels[side] + '海报，浏览商城商品'">
          <img
            :src="poster"
            width="384"
            height="1536"
            alt="鑫桐挥手，鑫动商城好物精选"
            decoding="async"
          />
        </RouterLink>
        <span class="xton-ad-label">广告</span>
        <button
          type="button"
          class="xton-decoy xton-decoy-jump"
          :data-position="jumps[side]"
          :aria-label="labels[side] + '会跳走的关闭键彩蛋'"
          @click="dodge(side, 'jump')"
        >
          ×
        </button>
        <button
          type="button"
          class="xton-decoy xton-decoy-wink"
          :class="{ 'xton-flipped': jumps[side] === 1 }"
          :aria-label="labels[side] + '鑫桐眨眼彩蛋'"
          @click="dodge(side, 'wink')"
        >
          ×
        </button>
      </div>
      <button
        class="xton-dismiss"
        type="button"
        :aria-label="'关闭' + labels[side] + '海报'"
        @click="dismiss(side, $event)"
      >
        关闭海报
      </button>
    </aside>
    <p class="sr-only" role="status">{{ decoyMessage }}</p>
  </template>
</template>

<style scoped>
.xton-side-poster {
  position: fixed;
  top: var(--xton-top);
  width: var(--xton-width);
  z-index: 10;
}
.xton-left {
  left: var(--xton-edge);
}
.xton-right {
  right: var(--xton-edge);
}
.xton-poster-art {
  position: relative;
  border-radius: 12px;
  background: #fff7ef;
  outline: 1px solid #f1c9af;
  box-shadow: 0 9px 25px #70260018;
}
.xton-poster-art a,
.xton-poster-art img {
  display: block;
  width: 100%;
  border-radius: inherit;
}
.xton-poster-art img {
  height: auto;
}
.xton-ad-label {
  position: absolute;
  top: 10px;
  left: 8px;
  padding: 1px 4px;
  border-radius: 3px;
  background: #fff2e6;
  color: #773b23;
  font-size: 11px;
  pointer-events: none;
}
.xton-decoy {
  position: absolute;
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border-radius: 50%;
  font-size: 21px;
  line-height: 1;
  cursor: pointer;
}
.xton-decoy-jump {
  top: 5px;
  right: 5px;
  background: #b93609;
  color: white;
}
.xton-decoy-jump[data-position='1'] {
  top: 26%;
  right: 10%;
}
.xton-decoy-jump[data-position='2'] {
  top: 58%;
  right: 67%;
}
.xton-decoy-wink {
  left: 6px;
  bottom: 25%;
  border: 1px dashed #b84920;
  color: #903a19;
  background: #fff9f0;
}
.xton-decoy-wink.xton-flipped {
  left: calc(100% - 32px);
}
.xton-dismiss {
  display: block;
  width: 100%;
  min-height: 32px;
  margin-top: 5px;
  border: 1px solid #e6d4c9;
  border-radius: 7px;
  color: #763c23;
  background: #fffdfb;
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}
.xton-dismiss:hover {
  background: #ffe9da;
}
.xton-side-poster :focus-visible {
  outline: 2px solid #8a2b00;
  outline-offset: 3px;
}
</style>
