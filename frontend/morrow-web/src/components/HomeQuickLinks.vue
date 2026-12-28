<script setup lang="ts">
import { computed } from 'vue'
import type { Product } from '../api/shop'
import couponPhoto from '../consumer/home-coupons.webp'
import pointsPhoto from '../consumer/home-points.webp'
import { vLoadingImage } from '../lib/loadingImage'
import ProductImage from './ProductImage.vue'

const props = defineProps<{ promotion?: Product; newArrival?: Product; pending: boolean }>()
const links = computed<{ label: string; to: string; photo?: string; product?: Product }[]>(() => [
  { label: '领券中心', to: '/coupons', photo: couponPhoto },
  { label: '限时活动', to: '/promotions', product: props.promotion },
  { label: '积分兑换', to: '/account/exchanges', photo: pointsPhoto },
  { label: '新品上架', to: '/search?sort=1', product: props.newArrival },
])
</script>

<template>
  <nav class="home-quick-links" aria-label="商城快捷入口">
    <RouterLink v-for="link in links" :key="link.to" :to="link.to" class="home-quick-link">
      <strong>{{ link.label }}<span aria-hidden="true">›</span></strong>
      <div v-if="link.photo || link.product?.mainImgUrl || pending" class="home-quick-media">
        <img
          v-if="link.photo"
          v-loading-image
          class="home-quick-photo"
          :src="link.photo"
          width="480"
          height="320"
          alt=""
          decoding="async"
        />
        <ProductImage v-else-if="link.product?.mainImgUrl" :src="link.product.mainImgUrl" alt="" />
        <div v-else class="home-shimmer home-quick-pending" aria-hidden="true" />
      </div>
    </RouterLink>
  </nav>
</template>

<style scoped>
.home-quick-links {
  display: grid;
  grid-column: 1 / -1;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}
.home-quick-link {
  display: grid;
  grid-template-rows: auto minmax(0, 1fr);
  min-width: 0;
  background: #fff;
  border: 1px solid #f1e6df;
  border-radius: 13px;
  overflow: hidden;
}
.home-quick-link strong {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 12px;
  font-size: 14px;
  white-space: nowrap;
  line-height: 1.4;
}
.home-quick-link strong span {
  color: #c7480a;
  font-size: 19px;
  line-height: 1;
}
.home-quick-link:focus-visible {
  outline: 2px solid #bb450d;
  outline-offset: 2px;
}
.home-quick-media {
  position: relative;
  min-height: clamp(72px, 7vw, 106px);
  overflow: hidden;
  background: #f9f3ef;
}
.home-quick-media :deep(.product-image),
.home-quick-pending,
.home-quick-photo {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  aspect-ratio: auto;
}
.home-quick-media :deep(.product-image) {
  mix-blend-mode: multiply;
}
.home-quick-media :deep(.product-image img) {
  object-fit: contain;
  padding: 8px;
}
.home-quick-photo {
  object-fit: cover;
}
@media (hover: hover) and (pointer: fine) {
  .home-quick-link:hover {
    border-color: #f3a989;
    box-shadow: 0 6px 17px #9e55201a;
  }
}
@media (hover: hover) and (pointer: fine) and (prefers-reduced-motion: no-preference) {
  .home-quick-link {
    transition:
      transform 200ms var(--motion-settle, ease-out),
      border-color 150ms ease,
      box-shadow 190ms ease;
  }
  .home-quick-photo {
    transition: transform 260ms var(--motion-settle, ease-out);
  }
  .home-quick-link:hover {
    transform: translateY(-3px);
  }
  .home-quick-link:hover .home-quick-photo:not([data-image-state='loading']) {
    transform: scale(1.035);
  }
  .home-quick-link:active {
    transform: scale(0.98);
  }
}
@media (max-width: 760px) {
  .home-quick-links {
    gap: 5px;
  }
  .home-quick-link {
    border-radius: 9px;
  }
  .home-quick-link strong {
    justify-content: center;
    padding: 8px 1px;
    font-size: clamp(11px, 3vw, 13px);
  }
  .home-quick-link strong span {
    display: none;
  }
  .home-quick-media {
    min-height: 0;
    aspect-ratio: 1.35;
  }
}
</style>
