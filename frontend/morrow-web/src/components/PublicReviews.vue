<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue'
import { errorMessage } from '../api/client'
import {
  publicCommerceApi,
  validPublicId,
  type ReviewPage,
  type ReviewSort,
} from '../api/public-commerce'
import { displayTime } from '../lib/trade'
import PageState from './PageState.vue'
import ProductImage from './ProductImage.vue'
const props = defineProps<{ spuId: string }>()
const result = ref<ReviewPage>(),
  loading = ref(false),
  error = ref('')
const page = ref(1),
  sort = ref<ReviewSort>('LATEST'),
  hasImages = ref(false)
let controller: AbortController | undefined
async function load() {
  controller?.abort()
  const current = new AbortController()
  controller = current
  loading.value = true
  error.value = ''
  result.value = undefined
  try {
    if (!validPublicId(props.spuId)) throw new Error('商品编号不正确。')
    const value = await publicCommerceApi.reviews(
      props.spuId,
      page.value,
      sort.value,
      hasImages.value,
      current.signal,
    )
    if (!current.signal.aborted) result.value = value
  } catch (reason) {
    if (!current.signal.aborted) error.value = errorMessage(reason)
  } finally {
    if (!current.signal.aborted) loading.value = false
  }
}
function filter() {
  page.value = 1
  void load()
}
function move(value: number) {
  page.value = value
  void load()
}
watch(
  () => props.spuId,
  () => {
    page.value = 1
    sort.value = 'LATEST'
    hasImages.value = false
    void load()
  },
  { immediate: true },
)
onUnmounted(() => controller?.abort())
</script>
<template>
  <section aria-label="买家公开评价" class="public-reviews">
    <div class="public-filters">
      <label
        >评价排序
        <select v-model="sort" @change="filter">
          <option value="LATEST">最新评价</option>
          <option value="RATING_DESC">评分从高到低</option>
          <option value="RATING_ASC">评分从低到高</option>
        </select></label
      >
      <label><input v-model="hasImages" type="checkbox" @change="filter" /> 只看有图</label>
      <span v-if="result" class="muted">共 {{ result.total }} 条评价</span>
    </div>
    <p v-if="loading" role="status">正在加载评价…</p>
    <PageState v-else-if="error" title="评价暂时无法加载" :message="error" error @retry="load" />
    <template v-else-if="result">
      <article v-for="review in result.list" :key="review.reviewId" class="review-entry">
        <h3>
          {{ review.nickname }} <span class="rating-text">{{ review.rating }} / 5</span>
        </h3>
        <p class="public-content">{{ review.content }}</p>
        <time class="muted">{{ displayTime(review.createdAt) }}</time>
        <div v-if="review.images.length" class="public-review-images">
          <ProductImage
            v-for="(image, index) in review.images"
            :key="image + index"
            :src="image"
            :alt="`评价图片 ${index + 1}`"
          />
        </div>
        <div v-if="review.appendContent" class="review-followup">
          <strong>追加评价</strong>
          <p class="public-content">{{ review.appendContent }}</p>
          <time class="muted">{{ displayTime(review.appendCreatedAt) }}</time>
          <div v-if="review.appendImages.length" class="public-review-images">
            <ProductImage
              v-for="(image, index) in review.appendImages"
              :key="image + index"
              :src="image"
              :alt="`追评图片 ${index + 1}`"
            />
          </div>
        </div>
        <div v-if="review.merchantReply" class="review-followup">
          <strong>商家回复</strong>
          <p class="public-content">{{ review.merchantReply }}</p>
        </div>
      </article>
      <PageState v-if="!result.list.length" :title="hasImages ? '暂无带图评价' : '暂无买家评价'" />
      <nav v-if="result.pages > 1" class="public-pagination" aria-label="评价翻页">
        <button class="button" :disabled="page <= 1" @click="move(page - 1)">上一页</button
        ><span>{{ page }} / {{ result.pages }}</span
        ><button class="button" :disabled="page >= result.pages" @click="move(page + 1)">
          下一页
        </button>
      </nav>
    </template>
  </section>
</template>
