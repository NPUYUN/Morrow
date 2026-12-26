<script setup lang="ts">
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import { validPublicId } from '../api/public-commerce'
import type { Banner } from '../api/shop'
import ProductImage from './ProductImage.vue'
const props = defineProps<{ banner: Banner; eager?: boolean }>()
const target = computed(() => {
  const row = props.banner,
    type = row.linkType || (row.spuId ? 'SPU' : null),
    value = row.linkValue || row.spuId
  if ((type === 'SPU' || type === 'CATEGORY') && value && validPublicId(value))
    return {
      url: type === 'SPU' ? `/products/${value}` : `/?category=${encodeURIComponent(value)}`,
      external: false,
    }
  if (type === 'URL' && value) {
    try {
      const url = new URL(value)
      if (url.protocol === 'https:' && !url.username && !url.password)
        return {
          url:
            url.origin === window.location.origin ? url.pathname + url.search + url.hash : url.href,
          external: url.origin !== window.location.origin,
        }
    } catch {}
  }
  return undefined
})
</script>
<template>
  <div class="storefront-banner">
    <a v-if="target?.external" :href="target.url" target="_blank" rel="noopener noreferrer"
      ><ProductImage :eager="eager" :src="banner.imgUrl" :alt="banner.title || ''" /><span
        v-if="banner.title"
        >{{ banner.title }}</span
      ></a
    ><RouterLink v-else-if="target" :to="target.url"
      ><ProductImage :eager="eager" :src="banner.imgUrl" :alt="banner.title || ''" /><span
        v-if="banner.title"
        >{{ banner.title }}</span
      ></RouterLink
    ><template v-else
      ><ProductImage :eager="eager" :src="banner.imgUrl" :alt="banner.title || ''" /><span
        v-if="banner.title"
        >{{ banner.title }}</span
      ></template
    >
  </div>
</template>
<style scoped>
.storefront-banner {
  overflow: hidden;
  border-radius: 12px;
}
.storefront-banner a {
  display: block;
  color: inherit;
}
.storefront-banner :deep(img) {
  width: 100%;
  object-fit: cover;
}
.storefront-banner span {
  display: block;
  padding: 12px;
}
</style>
