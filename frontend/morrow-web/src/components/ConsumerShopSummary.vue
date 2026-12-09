<script setup lang="ts">
import { ref, watch, onBeforeUnmount } from 'vue'
import { publicCommerceApi, type ShopHeader } from '../api/public-commerce'
import ProductImage from './ProductImage.vue'
const props = defineProps<{ shopId: string }>()
const shop = ref<ShopHeader>()
let controller: AbortController | undefined
watch(
  () => props.shopId,
  async (id) => {
    controller?.abort()
    const current = new AbortController()
    controller = current
    shop.value = undefined
    try {
      const result = await publicCommerceApi.shop(id, current.signal)
      if (!current.signal.aborted) shop.value = result
    } catch {
      /* The existing shop link remains available when the header cannot load. */
    }
  },
  { immediate: true },
)
onBeforeUnmount(() => controller?.abort())
</script>
<template>
  <section v-if="shop" class="consumer-shop-summary">
    <ProductImage v-if="shop.shopLogo" :src="shop.shopLogo" :alt="shop.shopName" />
    <div>
      <h2>{{ shop.shopName }}</h2>
      <p v-if="shop.intro">{{ shop.intro }}</p>
    </div>
    <RouterLink :to="`/shops/${shopId}`" class="button">进入店铺</RouterLink>
  </section>
</template>
