<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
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
import { mediaUrl } from '../lib/media'
import PageState from './PageState.vue'
import ProductImage from './ProductImage.vue'
const props = defineProps<{ spuId: string }>()
const session = useSession(),
  route = useRoute(),
  router = useRouter(),
  busy = ref(false),
  notice = ref(''),
  likeError = ref<{ id: string; message: string }>(),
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
  likeError.value = undefined
  try {
    const update = await serviceApi.likeReview(id, liked)
    if (!alive || owner() !== current) return
    if (
      update.reviewId !== id ||
      update.liked !== liked ||
      !Number.isSafeInteger(update.likeCount) ||
      update.likeCount < 0
    )
      throw new Error('点赞结果待确认，请刷新评价。')
    const row = result.value?.list.find((review) => review.reviewId === id)
    if (row) {
      row.liked = update.liked
      row.likeCount = update.likeCount
    }
  } catch (error) {
    if (alive && owner() === current) {
      likeError.value = { id, message: errorMessage(error) }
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
const sort = ref<ReviewSort>('LATEST'),
  ratingGroup = ref<ReviewRatingGroup | ''>(''),
  hasImages = ref(false)
const positiveRate = ref<string>()
let countController: AbortController | undefined

async function updateRating(value: ReviewPage) {
  countController?.abort()
  positiveRate.value = undefined
  if (!value.total) return
  const current = new AbortController()
  countController = current
  try {
    // A single page is representative only if it contains every published review.
    const good =
      value.list.length === value.total
        ? value.list.filter((review) => review.rating >= 4).length
        : (
            await publicCommerceApi.reviews(
              props.spuId,
              1,
              'LATEST',
              false,
              'POSITIVE',
              current.signal,
            )
          ).total
    if (!current.signal.aborted && good <= value.total) {
      positiveRate.value = ((good / value.total) * 100).toFixed(1).replace(/\.0$/, '') + '%'
    }
  } catch {
    // Missing or inconsistent totals must not block access to the review list.
  }
}

let controller: AbortController | undefined
async function load(append = false) {
  const previous = append ? result.value : undefined
  if (append && (loading.value || !previous || previous.pageNum >= previous.pages)) return
  controller?.abort()
  const current = new AbortController()
  controller = current
  loading.value = true
  error.value = ''
  if (!previous) result.value = undefined
  try {
    if (!validPublicId(props.spuId)) throw new Error('商品编号不正确。')
    const value = await publicCommerceApi.reviews(
      props.spuId,
      previous ? previous.pageNum + 1 : 1,
      sort.value,
      hasImages.value,
      ratingGroup.value || undefined,
      current.signal,
    )
    if (current.signal.aborted) return
    if (previous) {
      const seen = new Set(previous.list.map((review) => review.reviewId))
      value.list = previous.list.concat(value.list.filter((review) => !seen.has(review.reviewId)))
    } else if (!hasImages.value && !ratingGroup.value) {
      void updateRating(value)
    }
    result.value = value
  } catch (reason) {
    if (!current.signal.aborted) error.value = errorMessage(reason)
  } finally {
    if (!current.signal.aborted) loading.value = false
  }
}
function filter() {
  notice.value = ''
  likeError.value = undefined
  reportId.value = ''
  reportText.value = ''
  reportUnknown.value = false
  void load()
}

const viewer = ref<HTMLDialogElement>()
const preview = ref<{ images: string[]; index: number; label: string }>()
const previewUrl = computed(() =>
  preview.value ? mediaUrl(preview.value.images[preview.value.index]) : '',
)
const failedImage = ref(false)
let swipe: Touch | undefined
function clearPreview() {
  if (viewer.value?.open) return
  preview.value = undefined
  swipe = undefined
}
function previewFailed(event: Event) {
  if ((event.currentTarget as HTMLImageElement).getAttribute('src') === previewUrl.value) {
    failedImage.value = true
  }
}
function openPreview(images: string[], index: number, label: string) {
  failedImage.value = false
  preview.value = { images, index, label }
  viewer.value?.showModal()
}
function switchPreview(step: number) {
  const current = preview.value
  if (!current || current.images.length < 2) return
  failedImage.value = false
  current.index = (current.index + step + current.images.length) % current.images.length
}
function finishSwipe(event: TouchEvent) {
  const start = swipe
  swipe = undefined
  const end = event.changedTouches[0]
  if (!start || !end || event.touches.length || start.identifier !== end.identifier) return
  const dx = end.clientX - start.clientX
  if (Math.abs(dx) >= 45 && Math.abs(dx) > Math.abs(end.clientY - start.clientY))
    switchPreview(dx < 0 ? 1 : -1)
}
const panel = ref<HTMLElement>()
onMounted(() => {
  panel.value?.scrollIntoView({ block: 'start' })
})
watch(
  () => [props.spuId, session.sessionId],
  () => {
    countController?.abort()
    positiveRate.value = undefined
    viewer.value?.close()
    sort.value = 'LATEST'
    ratingGroup.value = ''
    hasImages.value = false
    busy.value = false
    filter()
  },
  { immediate: true },
)
onUnmounted(() => {
  alive = false
  controller?.abort()
  countController?.abort()
})
</script>
<template>
  <section ref="panel" aria-label="买家公开评价" class="public-reviews">
    <p v-if="positiveRate" class="review-summary">
      商品好评率 <strong>{{ positiveRate }}</strong>
    </p>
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
    <p v-if="loading && !result" role="status">正在加载评价…</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <PageState
      v-if="error && !result"
      title="评价暂时无法加载"
      :message="error"
      error
      @retry="load()"
    />
    <template v-else-if="result">
      <article v-for="review in result.list" :key="review.reviewId" class="review-entry">
        <h3 class="review-author">
          <ProductImage
            v-if="review.avatarUrl"
            :src="review.avatarUrl"
            class="review-avatar"
            alt="买家头像"
          />
          <span v-else class="review-avatar" aria-hidden="true">{{
            Array.from(review.nickname)[0] || '买'
          }}</span>
          <span>{{ review.nickname }}</span><span
            class="rating-text"
            :aria-label="review.rating + ' 星，满分 5 星'"
            >{{ '★'.repeat(review.rating) }}{{ '☆'.repeat(5 - review.rating) }}</span
          >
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
        <p v-if="likeError?.id === review.reviewId" role="status">{{ likeError.message }}</p>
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
          <button
            v-for="(image, index) in review.images"
            :key="image + index"
            type="button"
            aria-haspopup="dialog"
            :aria-label="`预览评价图片 ${index + 1}`"
            @click="openPreview(review.images, index, '评价图片')"
          >
            <ProductImage :src="image" :alt="`评价图片 ${index + 1}`" />
          </button>
        </div>
        <div v-if="review.appendContent || review.appendImages.length" class="review-followup">
          <strong>追加评价</strong>
          <p class="public-content">{{ review.appendContent }}</p>
          <time class="muted">{{ displayTime(review.appendCreatedAt) }}</time>
          <div v-if="review.appendImages.length" class="public-review-images">
            <button
              v-for="(image, index) in review.appendImages"
              :key="image + index"
              type="button"
              aria-haspopup="dialog"
              :aria-label="`预览追评图片 ${index + 1}`"
              @click="openPreview(review.appendImages, index, '追评图片')"
            >
              <ProductImage :src="image" :alt="`追评图片 ${index + 1}`" />
            </button>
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
      <p v-if="error" role="alert">更多评价加载失败。{{ error }}</p>
      <nav v-if="result.pageNum < result.pages" class="public-pagination" aria-label="评价翻页">
        <button class="button" :disabled="loading" :aria-busy="loading" @click="load(true)">
          <span v-if="loading">加载中…</span>
          <span v-else-if="error">重试加载</span>
          <template v-else
            ><span class="desktop-more">下一页</span
            ><span class="mobile-more">加载更多</span></template
          >
        </button>
      </nav>
    </template>
    <dialog
      ref="viewer"
      class="review-viewer"
      aria-label="晒单大图"
      @close="clearPreview"
      @click.self="viewer?.close()"
      @keydown.left.prevent="switchPreview(-1)"
      @keydown.right.prevent="switchPreview(1)"
    >
      <template v-if="preview">
        <div
          class="preview-stage"
          @touchstart.passive="swipe = $event.touches.length === 1 ? $event.touches[0] : undefined"
          @touchend.passive="finishSwipe"
          @touchcancel.passive="swipe = undefined"
        >
          <img
            v-if="previewUrl && !failedImage"
            :key="previewUrl"
            :src="previewUrl"
            :alt="`${preview.label} ${preview.index + 1} 大图`"
            @error="previewFailed"
          />
          <div v-else role="alert">
            图片加载失败
            <button v-if="previewUrl" type="button" @click="failedImage = false">
              重新加载图片
            </button>
          </div>
        </div>
        <nav aria-label="图片浏览">
          <button v-if="preview.images.length > 1" type="button" @click="switchPreview(-1)">
            上一张
          </button>
          <span aria-live="polite">{{ preview.index + 1 }} / {{ preview.images.length }}</span>
          <button v-if="preview.images.length > 1" type="button" @click="switchPreview(1)">
            下一张
          </button>
          <button type="button" @click="viewer?.close()">关闭</button>
        </nav>
      </template>
    </dialog>
  </section>
</template>

<style scoped>
.public-reviews {
  scroll-margin-top: 115px;
  overflow-wrap: anywhere;
}
.review-summary {
  margin: 18px 0 0;
  font-size: 15px;
}
.review-summary strong {
  color: #b83f12;
  font-size: 20px;
}
.review-entry {
  padding: 18px 0;
  border-top: 1px solid #eee;
}
.review-author {
  margin: 0;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 15px;
}
.review-avatar {
  display: grid;
  place-items: center;
  background: #fff2e8;
  color: #934214;
  border-radius: 50%;
  width: 36px;
  height: 36px;
  overflow: hidden;
}
.review-avatar :deep(img) {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.rating-text {
  color: #c9510a;
  white-space: nowrap;
  letter-spacing: 1px;
}
.public-content {
  white-space: pre-wrap;
  line-height: 1.65;
}
.public-filters label,
.service-links,
.public-review-images,
.public-pagination {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.public-filters label,
.public-filters select,
.public-reviews button,
.review-viewer button {
  min-height: 44px;
}
.public-filters input[type='checkbox'] {
  width: 20px;
  height: 20px;
  min-height: 0;
}
.public-review-images button {
  border: 0;
  padding: 0;
  border-radius: 8px;
  background: #f7f7f7;
  overflow: hidden;
}
.public-review-images .product-image {
  width: clamp(64px, 20vw, 96px);
  height: clamp(64px, 20vw, 96px);
}
.public-review-images :deep(img) {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.review-viewer {
  border: 0;
  margin: auto;
  padding: 0;
  color: white;
  background: #161616;
  width: min(94vw, 840px);
  border-radius: 12px;
  overscroll-behavior: contain;
}
.review-viewer::backdrop {
  background: #000c;
}
.preview-stage {
  display: grid;
  place-items: center;
  height: min(82vh, 840px);
  height: min(82dvh, 840px);
  touch-action: pan-y pinch-zoom;
  grid-template-rows: minmax(0, 1fr);
  grid-template-columns: minmax(0, 1fr);
}
.preview-stage img {
  width: 100%;
  height: 100%;
  object-fit: contain;
}
.review-viewer nav {
  display: flex;
  justify-content: space-evenly;
  align-items: center;
  padding-bottom: env(safe-area-inset-bottom);
  font-size: 14px;
}
.review-viewer button {
  background: transparent;
  color: inherit;
  border: none;
  min-width: 44px;
  padding: 0 8px;
}
.mobile-more {
  display: none;
}
@media (max-width: 840px), (pointer: coarse) {
  .public-filters {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    gap: 6px;
  }
  .public-filters label:has(select) {
    grid-column: 1 / -1;
  }
  .public-filters select {
    flex: 1;
    min-width: 0;
    font-size: 16px;
  }
  .public-reviews textarea,
  .public-reviews select {
    max-width: 100%;
  }
  .desktop-more {
    display: none;
  }
  .mobile-more {
    display: inline;
  }
}
</style>
