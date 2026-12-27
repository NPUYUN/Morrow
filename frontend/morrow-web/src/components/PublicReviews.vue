<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue'
import { errorMessage, operationState } from '../api/client'
import { serviceApi } from '../api/services'
import { useSession } from '../stores/session'
import { useRoute, useRouter } from 'vue-router'
import {
  beginServiceIntent,
  readServiceIntent,
  serviceIntentScope,
  updateServiceIntent,
} from '../lib/service-intents'
import {
  publicCommerceApi,
  validPublicId,
  type ReviewPage,
  type ReviewRatingGroup,
  type ReviewSort,
} from '../api/public-commerce'
import { displayTime } from '../lib/trade'
import PageState from './PageState.vue'
import ProductImage from './ProductImage.vue'
const props = defineProps<{ spuId: string }>()
const session = useSession(),
  route = useRoute(),
  router = useRouter(),
  busy = ref(false),
  notice = ref(''),
  reportId = ref(''),
  reportReason = ref('OTHER'),
  reportText = ref(''),
  reportUnknown = ref(false)
const reasons = [
  ['SPAM', '垃圾信息'],
  ['ABUSE', '辱骂攻击'],
  ['FALSE_CONTENT', '虚假内容'],
  ['PRIVACY', '泄露隐私'],
  ['OTHER', '其他'],
] as const
let alive = true
const owner = () => `${session.sessionId}:${props.spuId}`
function requireLogin() {
  if (session.loggedIn) return true
  void router.push({ name: 'login', query: { redirect: route.fullPath } })
  return false
}
async function like(id: string, liked: boolean) {
  if (busy.value || !requireLogin()) return
  const current = owner()
  busy.value = true
  notice.value = ''
  try {
    const result = await serviceApi.likeReview(id, liked)
    if (!alive || owner() !== current) return
    if (result.reviewId !== id || result.liked !== liked || !Number.isSafeInteger(result.likeCount))
      throw new Error('点赞结果待确认，请刷新评价。')
    await load()
  } catch (error) {
    if (alive && owner() === current) {
      notice.value = errorMessage(error)
      await load()
    }
  } finally {
    if (alive && owner() === current) busy.value = false
  }
}
async function openReport(id: string) {
  if (busy.value || !requireLogin()) return
  const current = owner()
  const scope = await serviceIntentScope(`review-report.${id}`).catch((error) => {
    if (alive && current === owner()) notice.value = errorMessage(error)
    return null
  })
  if (!scope) return
  if (!alive || current !== owner()) return
  const previous = readServiceIntent<{ reason: string; description: string }>(scope)
  reportId.value = id
  reportReason.value = previous?.body.reason || 'OTHER'
  reportText.value = previous?.body.description || ''
  reportUnknown.value = !!previous
}
async function report() {
  if (busy.value || !reportId.value || !reportText.value.trim() || !requireLogin()) return
  const current = owner(),
    id = reportId.value
  const scope = await serviceIntentScope(`review-report.${id}`).catch((error) => {
    if (alive && current === owner()) notice.value = errorMessage(error)
    return null
  })
  if (!scope) return
  if (!alive || current !== owner()) return
  const previous = readServiceIntent<{ reason: string; description: string }>(scope)
  const intent =
    previous ||
    beginServiceIntent(scope, { reason: reportReason.value, description: reportText.value.trim() })
  busy.value = true
  try {
    const result = await serviceApi.reportReview(id, intent.body, intent.key)
    if (!alive || current !== owner()) return
    if (!validPublicId(result.id) || !Number.isSafeInteger(result.version))
      throw new Error('举报结果待确认，请使用原请求查询。')
    updateServiceIntent(scope, intent, 'COMPLETED')
    reportId.value = ''
    reportUnknown.value = false
    notice.value = '举报已提交，等待平台处理。'
  } catch (error) {
    if (alive && current === owner()) {
      const state = operationState(error) || 'UNKNOWN'
      updateServiceIntent(scope, intent, state)
      reportUnknown.value = state === 'UNKNOWN' || state === 'PROCESSING'
      notice.value = errorMessage(error)
    }
  } finally {
    if (alive && current === owner()) busy.value = false
  }
}
const result = ref<ReviewPage>(),
  loading = ref(false),
  error = ref('')
const page = ref(1),
  sort = ref<ReviewSort>('LATEST'),
  ratingGroup = ref<ReviewRatingGroup | ''>(''),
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
      ratingGroup.value || undefined,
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
  () => [props.spuId, session.sessionId],
  () => {
    page.value = 1
    sort.value = 'LATEST'
    ratingGroup.value = ''
    hasImages.value = false
    busy.value = false
    reportId.value = ''
    reportText.value = ''
    notice.value = ''
    reportUnknown.value = false
    void load()
  },
  { immediate: true },
)
onUnmounted(() => {
  alive = false
  controller?.abort()
})
</script>
<template>
  <section aria-label="买家公开评价" class="public-reviews">
    <div class="public-filters">
      <label>
        评价类型
        <select v-model="ratingGroup" @change="filter">
          <option value="">全部评价</option>
          <option value="POSITIVE">好评（4–5 星）</option>
          <option value="NEUTRAL">中评（3 星）</option>
          <option value="NEGATIVE">差评（1–2 星）</option>
        </select>
      </label>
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
    <p v-if="notice" role="status">{{ notice }}</p>
    <PageState v-else-if="error" title="评价暂时无法加载" :message="error" error @retry="load" />
    <template v-else-if="result">
      <article v-for="review in result.list" :key="review.reviewId" class="review-entry">
        <h3>
          {{ review.nickname }} <span class="rating-text">{{ review.rating }} / 5</span>
        </h3>
        <p class="public-content">{{ review.content }}</p>
        <time class="muted">{{ displayTime(review.createdAt) }}</time>
        <nav class="service-links">
          <button class="button" :disabled="busy" @click="like(review.reviewId, !review.liked)">
            {{ review.liked ? '取消点赞' : '点赞' }} {{ review.likeCount }}</button
          ><button class="button" :disabled="busy" @click="openReport(review.reviewId)">
            举报
          </button>
        </nav>
        <form v-if="reportId === review.reviewId" class="trade-section" @submit.prevent="report">
          <label
            >举报原因<select v-model="reportReason" :disabled="busy || reportUnknown">
              <option v-for="reason in reasons" :key="reason[0]" :value="reason[0]">
                {{ reason[1] }}
              </option>
            </select></label
          ><label
            >说明<textarea
              v-model="reportText"
              maxlength="500"
              :disabled="busy || reportUnknown"
              required
            /></label
          ><button class="button" :disabled="busy || !reportText.trim()">
            {{ reportUnknown ? '查询原提交结果' : '提交举报' }}</button
          ><button type="button" class="button" :disabled="busy" @click="reportId = ''">
            收起
          </button>
        </form>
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
      <PageState
        v-if="!result.list.length"
        :title="ratingGroup ? '暂无符合条件的评价' : hasImages ? '暂无带图评价' : '暂无买家评价'"
      />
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
