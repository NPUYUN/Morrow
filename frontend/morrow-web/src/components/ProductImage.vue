<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { mediaUrl } from '../lib/media'
const props = defineProps<{ src?: string; alt: string; eager?: boolean }>()
const url = computed(() => mediaUrl(props.src?.trim()))
const state = ref<'pending' | 'ready' | 'failed'>('pending')
const pending = computed(() => !!url.value && state.value === 'pending')
watch(url, () => {
  state.value = 'pending'
})
function settle(event: Event) {
  const img = event.currentTarget as HTMLImageElement
  if (img.getAttribute('src') === url.value)
    state.value = event.type === 'load' ? 'ready' : 'failed'
}
</script>
<template>
  <div class="product-image" :class="{ 'media-pending': pending }" :aria-busy="pending">
    <img
      v-if="url && state !== 'failed'"
      :key="url"
      :src="url"
      decoding="async"
      :fetchpriority="eager ? 'high' : 'auto'"
      @load="settle"
      :alt="alt"
      :loading="eager ? 'eager' : 'lazy'"
      @error="settle"
    />
    <span
      v-else
      class="image-fallback"
      role="img"
      :aria-label="alt + (url ? '，图片加载失败' : '，未提供图片')"
      >{{ url ? '加载失败' : '无图' }}</span
    >
  </div>
</template>
<style scoped>
.product-image.media-pending {
  position: relative;
  background-color: #f6f6f6;
  overflow: hidden;
}
.product-image > img {
  transition: opacity 180ms ease-out;
}
.media-pending > img {
  opacity: 0;
}
.media-pending::after {
  content: '';
  position: absolute;
  inset: 0;
  margin: auto;
  box-sizing: border-box;
  width: min(26px, 48%);
  aspect-ratio: 1;
  border-radius: 50%;
  border: 2px solid #dedede;
  border-top-color: var(--loading-accent, #ff650f);
  animation: media-spin 0.85s linear infinite;
  pointer-events: none;
}
.image-fallback {
  font-size: 11px;
  color: #767676;
  background: #f7f7f7;
  line-height: 1.25;
  text-align: center;
}
@keyframes media-spin {
  to {
    transform: rotate(360deg);
  }
}
@media (prefers-reduced-motion: reduce) {
  .product-image > img {
    transition: none;
  }
  .media-pending::after {
    animation: none;
  }
}
</style>
