<script setup lang="ts">
import { ref, watch } from 'vue'
import { Picture } from '@element-plus/icons-vue'
import { mediaUrl } from '../lib/media'
const props = defineProps<{ src?: string; alt: string; eager?: boolean }>()
const failed = ref(false)
watch(
  () => props.src,
  () => {
    failed.value = false
  },
)
</script>
<template>
  <div class="product-image">
    <img
      v-if="mediaUrl(src) && !failed"
      :src="mediaUrl(src)"
      :alt="alt"
      :loading="eager ? 'eager' : 'lazy'"
      @error="failed = true"
    />
    <span v-else class="image-fallback" role="img" :aria-label="`${alt}，暂无图片`"
      ><Picture aria-hidden="true" /><span>暂无图片</span></span
    >
  </div>
</template>
