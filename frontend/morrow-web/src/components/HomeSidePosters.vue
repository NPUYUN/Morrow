<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import poster from '../consumer/xton-side-poster.webp'
import { vLoadingImage } from '../lib/loadingImage'

const sides = ['left', 'right'] as const
type Side = (typeof sides)[number]
const labels = { left: '左侧', right: '右侧' }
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
  if (viewport.addEventListener) viewport.addEventListener('change', syncViewport)
  else viewport.addListener(syncViewport)
  syncViewport()
})
onUnmounted(() => {
  if (viewport?.removeEventListener) viewport.removeEventListener('change', syncViewport)
  else viewport?.removeListener(syncViewport)
})

function dodge(side: Side, variant: 'jump' | 'wink' | 'footer') {
  jumps.value[side] = (jumps.value[side] + 1) % 3
  decoyMessage.value =
    labels[side] +
    {
      jump: '关闭键跑掉了',
      wink: '鑫桐眨了眨眼',
      footer: '试试海报里的 X',
    }[variant]
}
function dismiss(side: Side, event: MouseEvent) {
  const focused = document.activeElement === event.currentTarget
  dismissed.value[side] = true
  if (focused) document.getElementById('main')?.focus({ preventScroll: true })
}
</script>

<template>
  <TransitionGroup v-if="wide" name="xton-poster">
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
            v-loading-image
            :src="poster"
            width="384"
            height="1536"
            alt="鑫桐挥手，鑫动商城好物精选"
            decoding="async"
          />
        </RouterLink>
        <span class="xton-ad-label">广告</span>
        <button
          class="xton-dismiss"
          type="button"
          :aria-label="'关闭' + labels[side] + '海报（Xton 的 X）'"
          title="关闭海报"
          @click="dismiss(side, $event)"
        />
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
        class="xton-decoy-footer"
        type="button"
        :aria-label="labels[side] + '海报底部彩蛋'"
        @click="dodge(side, 'footer')"
      >
        关闭海报
      </button>
    </aside>
  </TransitionGroup>
  <p v-if="wide" class="sr-only" role="status">{{ decoyMessage }}</p>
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
  --xton-offscreen: -20px;
}
.xton-right {
  right: var(--xton-edge);
  --xton-offscreen: 20px;
}
.xton-poster-enter-active {
  transition:
    opacity 220ms ease-out,
    transform 320ms var(--motion-settle, ease-out);
}
.xton-right.xton-poster-enter-active {
  transition-delay: 60ms;
}
.xton-poster-leave-active {
  pointer-events: none;
  transition:
    opacity 150ms ease-in,
    transform 200ms ease-in;
}
.xton-poster-enter-from,
.xton-poster-leave-to {
  transform: translateX(var(--xton-offscreen)) scale(0.96);
  opacity: 0;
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
  aspect-ratio: 1 / 4;
}
.xton-poster-art:has(img[data-image-state='loading']) {
  background: linear-gradient(110deg, #fff0e7 30%, #fff9f4 48%, #fff0e7 66%) 100% 0 / 230% 100%;
  animation: xd-loading 1.45s linear infinite;
}
.xton-poster-art:has(img[data-image-state='failed'])::after {
  content: '海报加载失败';
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  font-size: 12px;
  pointer-events: none;
}
@media (prefers-reduced-motion: reduce) {
  .xton-poster-art:has(img[data-image-state='loading']) {
    animation: none;
  }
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
  transition:
    top 280ms var(--motion-settle, ease-out),
    right 280ms var(--motion-settle, ease-out),
    left 280ms var(--motion-settle, ease-out),
    transform 170ms var(--motion-settle, ease-out);
}
.xton-decoy:active {
  transform: scale(0.78) rotate(-10deg);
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
  position: absolute;
  top: 7.74%;
  left: 56.45%;
  width: max(22px, 13%);
  height: max(24px, 5%);
  transform: translate(-50%, -50%);
  border-radius: 5px;
  background: transparent;
  cursor: pointer;
  z-index: 1;
}
.xton-dismiss:hover {
  box-shadow: 0 0 0 1px #bf4909;
}
.xton-poster-art:has(img[data-image-state='failed']) .xton-dismiss::after {
  content: '×';
  color: #963000;
  font-size: 20px;
}
.xton-decoy-footer {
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
  transition:
    background-color 160ms ease-out,
    transform 160ms var(--motion-settle, ease-out);
}
.xton-decoy-footer:active {
  transform: scale(0.97);
}
.xton-decoy-footer:hover {
  background: #ffe9da;
}
.xton-side-poster :focus-visible {
  outline: 2px solid #8a2b00;
  outline-offset: 3px;
}
@media (prefers-reduced-motion: reduce) {
  .xton-poster-enter-active,
  .xton-poster-leave-active,
  .xton-decoy,
  .xton-decoy-footer {
    transition: none;
  }
  .xton-poster-enter-from,
  .xton-poster-leave-to,
  .xton-decoy:active,
  .xton-decoy-footer:active {
    transform: none;
  }
}
</style>
