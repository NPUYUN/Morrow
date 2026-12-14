<script setup lang="ts">
import { ref } from 'vue'
import { consumerCenter } from '../api/consumer-center'
import { errorMessage } from '../api/client'
import { money } from '../lib/money'
import { useSession } from '../stores/session'
import PageState from '../components/PageState.vue'
import ProductImage from '../components/ProductImage.vue'
import ConsumerPager from './ConsumerPager.vue'
import { useConsumerPagination, useConsumerProjection } from './useConsumerProjection'

const { page, changePage } = useConsumerPagination()
const { value, loading, error, load } = useConsumerProjection(
  (signal) => consumerCenter.favorites(page.value, signal),
  () => page.value,
)
const session = useSession()
const busy = ref('')
const action = ref('')

async function remove(id: string) {
  if (busy.value) return
  const owner = session.sessionId
  busy.value = id
  action.value = ''
  try {
    const response = await consumerCenter.setFavorite(id, false)
    if (session.sessionId !== owner) return
    if (response.selected) throw new Error('收藏状态已变化，请重新加载。')
    if (value.value?.list.length === 1 && page.value > 1) await changePage(page.value - 1)
    else await load()
  } catch (reason) {
    if (session.sessionId !== owner) return
    action.value = errorMessage(reason)
    await load()
  } finally {
    busy.value = ''
  }
}
</script>

<template>
  <div class="cx-account-section cx-account-favorites">
    <p v-if="action" class="field-error" role="alert">{{ action }}</p>
    <p v-if="loading" role="status">正在加载收藏…</p>
    <PageState v-else-if="error" title="收藏加载失败" :message="error" error @retry="load" />
    <PageState v-else-if="!value?.list.length" title="还没有收藏的商品">
      <RouterLink to="/search" class="button">浏览商品</RouterLink>
    </PageState>
    <div v-else class="product-grid">
      <article class="product-card" v-for="item in value.list" :key="item.spuId">
        <component
          :is="item.saleStatus === 'ON_SALE' ? 'RouterLink' : 'div'"
          :to="`/products/${item.spuId}`"
        >
          <ProductImage :src="item.mainImgUrl" :alt="item.spuName" />
          <div class="product-card-body">
            <h2>{{ item.spuName }}</h2>
            <p v-if="item.saleStatus === 'ON_SALE'" class="price">{{ money(item.priceFee) }}</p>
            <p v-else class="muted">{{ item.unavailableReason || '商品暂不可购买' }}</p>
          </div>
        </component>
        <button
          class="text-button favorite-remove"
          type="button"
          :disabled="Boolean(busy)"
          @click="remove(item.spuId)"
        >
          {{ busy === item.spuId ? '正在取消…' : '取消收藏' }}
        </button>
      </article>
    </div>
    <ConsumerPager v-if="value" :page="page" :pages="value.pages" @change="changePage" />
  </div>
</template>

<style scoped>
.favorite-remove {
  margin: 0 12px 12px;
}
.product-card-body p {
  margin: 4px 0;
}
</style>
