<script setup lang="ts">
import type { Product } from '../api/shop'
import { computed } from 'vue'
import { money } from '../lib/money'
import { prototypeMode } from '../lib/mode'
import ProductImage from './ProductImage.vue'
import ConsumerFavoriteButton from './ConsumerFavoriteButton.vue'
const props = withDefaults(defineProps<{ product: Product; favorite?: boolean }>(), {
  favorite: true,
})
const price = computed(() =>
  Number.isSafeInteger(props.product.priceFee) && props.product.priceFee >= 0
    ? money(props.product.priceFee)
    : '价格待确认',
)
</script>
<template>
  <article class="consumer-product-card">
    <RouterLink :to="`/products/${product.spuId}`" class="consumer-product-link">
      <ProductImage :src="product.mainImgUrl" :alt="product.spuName" />
      <div class="consumer-product-copy">
        <h2>{{ product.spuName }}</h2>
        <div class="consumer-product-price">
          <strong class="price">{{ price }}</strong><span
            v-if="product.hasStock === false"
            class="stock-out"
            >暂时缺货</span
          ><span
            v-else-if="typeof product.saleNum === 'number' && product.saleNum >= 0"
            class="sales"
            >已售 {{ product.saleNum }}</span
          >
        </div>
      </div>
    </RouterLink>
    <ConsumerFavoriteButton v-if="favorite && !prototypeMode" :spu-id="product.spuId" />
  </article>
</template>
