<script setup lang="ts">
import { vLoadingImage } from '../../lib/loadingImage'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ApiError, errorMessage, operationState } from '../../api/client'
import PageState from '../../components/PageState.vue'
import { formatChinaTime } from './format'
import { useMerchantContext } from './useMerchantContext'
import { managementApi, type ReviewMine, type ReviewQuery } from '../management-api'
import {
  clearReviewReplyIntent,
  createReviewReplyIntent,
  readReviewReplyIntent,
  type ReviewReplyIntent,
} from '../management-write-intents'

import MerchantWriteConfirm from './MerchantWriteConfirm.vue'
const confirming = ref(false)
const route = useRoute()
const context = useMerchantContext()
const permissionError = context.permissionError
const permissionLoading = context.permissionLoading
const permissionSession = context.permissionSession
const reviewId = computed(() => (typeof route.params.id === 'string' ? route.params.id : ''))
const pageData = ref<Awaited<ReturnType<typeof managementApi.merchantReviewPage>> | null>(null)
const selected = ref<ReviewMine | null>(null)
const loading = ref(true)
const error = ref('')
const actionError = ref('')
const notice = ref('')
const keyword = ref('')
const replied = ref<'' | 'true' | 'false'>('')
const pageNum = ref(1)
const pageSize = ref<10 | 20 | 50>(20)
const reply = ref('')
const pendingReply = ref<ReviewReplyIntent | null>(null)
const saving = ref(false)
let requestVersion = 0
let controller: AbortController | undefined
let mounted = true

const pageCount = computed(() => Math.max(pageData.value?.pages || 0, 1))
const canRead = computed(() => context.can('review:read'))
const canReply = computed(
  () =>
    selected.value?.status === 'APPROVED' &&
    context.can('review:reply') &&
    selected.value.version > 0,
)

function current(snapshot: ReturnType<typeof context.capture>, version: number) {
  return mounted && context.isCurrent(snapshot) && version === requestVersion
}

function statusLabel(value: ReviewMine['status']) {
  return { PENDING: '审核中', APPROVED: '已公开', REJECTED: '已驳回' }[value]
}

function isReplyApplied(row: ReviewMine, intent: ReviewReplyIntent) {
  return row.version > intent.body.version && row.merchantReply === intent.body.reply
}

function checkReplyRecovery(row: ReviewMine, token: string) {
  const intent = readReviewReplyIntent(row.reviewId, token)
  pendingReply.value = intent
  if (!intent) return
  if (isReplyApplied(row, intent)) {
    clearReviewReplyIntent(row.reviewId, intent.operationId)
    pendingReply.value = null
    reply.value = row.merchantReply || ''
    notice.value = '已从服务端确认上次回复保存成功。'
  } else if (!intent.idempotencyKey) {
    actionError.value =
      '发现旧版无幂等键的待处理回复。这里只能读取当前服务端状态；为避免重复写入，已冻结新回复，请先完成人工核验。'
  } else if (row.version > intent.body.version) {
    actionError.value =
      '评价已发生后续变更；本次回复仍保留原幂等键。请明确选择“读取并恢复原回复”，不会自动创建新操作。'
  }
}

function clearAll() {
  pageData.value = null
  confirming.value = false
  selected.value = null
  pendingReply.value = null
  reply.value = ''
  actionError.value = ''
  notice.value = ''
  saving.value = false
}

function invalidateData() {
  requestVersion++
  controller?.abort()
  clearAll()
  loading.value = false
}

async function load() {
  const snapshot = context.capture()
  const version = ++requestVersion
  controller?.abort()
  controller = new AbortController()
  loading.value = true
  error.value = ''
  actionError.value = ''
  notice.value = ''
  clearAll()
  if (!snapshot.token) {
    loading.value = false
    return
  }
  if (context.permissionError.value) {
    error.value = `权限会话不可用：${context.permissionError.value}`
    loading.value = false
    return
  }
  if (!context.permissionSession.value) {
    loading.value = false
    return
  }
  if (!canRead.value) {
    error.value = '当前会话未取得 review:read，评价数据已隐藏。'
    loading.value = false
    return
  }
  try {
    if (reviewId.value) {
      const row = await managementApi.merchantReview(reviewId.value, {
        sessionId: snapshot.token,
        signal: controller.signal,
      })
      if (!current(snapshot, version)) return
      selected.value = row
      reply.value = row.merchantReply || ''
      checkReplyRecovery(row, snapshot.token)
    } else {
      const query: ReviewQuery = {
        pageNum: pageNum.value,
        pageSize: pageSize.value,
        ...(keyword.value.trim() ? { keyword: keyword.value.trim() } : {}),
        ...(replied.value ? { replied: replied.value === 'true' } : {}),
      }
      const data = await managementApi.merchantReviewPage(query, {
        sessionId: snapshot.token,
        signal: controller.signal,
      })
      if (!current(snapshot, version)) return
      pageData.value = data
    }
  } catch (caught) {
    if (current(snapshot, version) && !controller.signal.aborted) error.value = errorMessage(caught)
  } finally {
    if (current(snapshot, version)) loading.value = false
  }
}

function applyFilters() {
  pageNum.value = 1
  void load()
}

function resetFilters() {
  keyword.value = ''
  replied.value = ''
  applyFilters()
}

function changePage(next: number) {
  if (next < 1 || next > pageCount.value) return
  pageNum.value = next
  void load()
}

function changePageSize(event: Event) {
  const size = Number((event.target as HTMLSelectElement).value)
  if (size === 10 || size === 20 || size === 50) {
    pageSize.value = size
    pageNum.value = 1
    void load()
  }
}

async function checkReplyPermission(snapshot: ReturnType<typeof context.capture>) {
  const latest = await context.refreshPermissions(snapshot)
  if (!context.isCurrent(snapshot)) return false
  return latest?.permissions.includes('review:reply') === true
}

async function submitReply(confirmed = false) {
  if (!selected.value || saving.value || !canReply.value || pendingReply.value) return
  const content = reply.value.trim()
  if (!content || content.length > 500) {
    actionError.value = '商家回复需填写1至500个字符。'
    return
  }
  if (confirmed && !confirming.value) return
  if (!confirmed) {
    confirming.value = true
    return
  }
  confirming.value = false
  const row = selected.value
  const snapshot = context.capture()
  if (!(await checkReplyPermission(snapshot))) {
    if (context.isCurrent(snapshot) && selected.value === row)
      actionError.value = '当前会话未确认 review:reply，未提交回复。'
    return
  }
  if (!context.isCurrent(snapshot) || selected.value !== row || saving.value || pendingReply.value)
    return
  const intent = createReviewReplyIntent(
    row.reviewId,
    { reply: content, version: row.version },
    snapshot.token,
  )
  await sendReply(intent, row, snapshot)
}

async function sendReply(intent: ReviewReplyIntent, row: ReviewMine, snapshot = context.capture()) {
  if (saving.value || !context.isCurrent(snapshot) || selected.value?.reviewId !== row.reviewId)
    return
  if (!intent.idempotencyKey) {
    pendingReply.value = intent
    actionError.value = '该旧版请求没有幂等键，系统不会重放或替换为新意图。请先核验服务端状态。'
    return
  }
  const version = requestVersion
  saving.value = true
  actionError.value = ''
  let accepted = false
  try {
    await managementApi.replyReview(row.reviewId, intent.body, intent.idempotencyKey, {
      sessionId: snapshot.token,
    })
    accepted = true
    if (!current(snapshot, version)) return
    // The idempotency replay may return the latest projection, which can include a later reply.
    const response = await managementApi.merchantReview(row.reviewId, {
      sessionId: snapshot.token,
    })
    if (!current(snapshot, version)) return
    selected.value = response
    clearReviewReplyIntent(row.reviewId, intent.operationId)
    pendingReply.value = null
    reply.value = response.merchantReply || ''
    notice.value = '原幂等操作已确认；当前页面已读取服务端最新评价和回复。'
    saving.value = false
  } catch (caught) {
    if (!current(snapshot, version)) return
    if (accepted) {
      pendingReply.value = intent
      actionError.value =
        '服务端已接受原幂等操作，但最新投影暂未读取；请读取并恢复同一操作，不会另建回复。'
      await recoverReply(intent, snapshot, version)
    } else if (operationState(caught) === 'UNKNOWN' || operationState(caught) === 'PROCESSING') {
      pendingReply.value = intent
      actionError.value =
        '回复结果暂未确认；系统正在读取原评价，不会生成新幂等键或自动创建另一条回复。'
      await recoverReply(intent, snapshot, version)
    } else {
      clearReviewReplyIntent(row.reviewId, intent.operationId)
      pendingReply.value = null
      const message = errorMessage(caught)
      if (caught instanceof ApiError && caught.status === 409) {
        await load()
        if (mounted && context.isCurrent(snapshot) && selected.value?.reviewId === row.reviewId)
          actionError.value = `${message} 当前评价已刷新，请核对后重新提交。`
      } else {
        actionError.value = message
      }
    }
  } finally {
    if (current(snapshot, version)) saving.value = false
  }
}

async function recoverReply(
  intent = pendingReply.value,
  snapshot = context.capture(),
  expectedVersion = requestVersion,
) {
  if (!intent || !context.isCurrent(snapshot)) return
  const permission = await checkReplyPermission(snapshot)
  if (!context.isCurrent(snapshot) || !permission) {
    if (context.isCurrent(snapshot))
      actionError.value = '当前会话未确认 review:reply，无法恢复本次操作。'
    return
  }
  try {
    const latest = await managementApi.merchantReview(
      selected.value?.reviewId || intent.path.split('/').at(-2) || '',
      { sessionId: snapshot.token },
    )
    if (!current(snapshot, expectedVersion)) return
    selected.value = latest
    if (isReplyApplied(latest, intent)) {
      clearReviewReplyIntent(latest.reviewId, intent.operationId)
      pendingReply.value = null
      reply.value = latest.merchantReply || ''
      actionError.value = ''
      notice.value = '已从原评价详情确认回复成功。'
      return
    }
    if (selected.value.status !== 'APPROVED') {
      actionError.value = '评价已不处于可回复状态，原操作记录保留待核验。'
      return
    }
    actionError.value =
      latest.version === intent.body.version
        ? '当前仍是原版本。确认后将使用同一幂等键和原请求恢复。'
        : '当前投影已变化。确认后将使用同一幂等键和原请求查询恢复，不会新增意图。'
  } catch (caught) {
    if (current(snapshot, expectedVersion))
      actionError.value = `读取原评价失败，原回复请求仍保留：${errorMessage(caught)}`
  }
}

async function replayReply() {
  if (!pendingReply.value || !selected.value || saving.value) return
  const snapshot = context.capture()
  const intent = pendingReply.value
  const version = requestVersion
  const permitted = await checkReplyPermission(snapshot)
  if (!context.isCurrent(snapshot) || !permitted) {
    actionError.value = '当前会话未确认 review:reply，未恢复回复。'
    return
  }
  try {
    const latest = await managementApi.merchantReview(selected.value.reviewId, {
      sessionId: snapshot.token,
    })
    if (!current(snapshot, version)) return
    selected.value = latest
    if (isReplyApplied(latest, intent)) {
      clearReviewReplyIntent(latest.reviewId, intent.operationId)
      pendingReply.value = null
      reply.value = latest.merchantReply || ''
      actionError.value = ''
      notice.value = '已从服务端确认上次回复保存成功。'
      return
    }
    if (latest.status !== 'APPROVED') {
      actionError.value = '评价已不处于可回复状态，原操作未重放。'
      return
    }
    if (!intent.idempotencyKey) {
      actionError.value =
        '旧版回复没有幂等键；已重新读取当前状态，但不会重放旧请求或创建新操作。请完成人工核验。'
      return
    }
    // This button is an explicit recovery choice; the backend resolves the same key/body before
    // evaluating the current version and returns its current projection.
    await sendReply(intent, latest, snapshot)
  } catch (caught) {
    if (current(snapshot, version)) actionError.value = errorMessage(caught)
  }
}

watch(
  () => [route.fullPath, context.sessionId.value],
  () => void load(),
  { immediate: true },
)
watch(context.sessionId, invalidateData)
watch(
  () => {
    const permission = context.permissionSession.value
    return permission
      ? `${permission.sysType}:${permission.tenantId}:${permission.employeeId}:${permission.permissionVersion}:${[...permission.permissions].sort().join('|')}`
      : ''
  },
  (signature) => {
    if (signature) void load()
    else invalidateData()
  },
)
onBeforeUnmount(() => {
  mounted = false
  controller?.abort()
})
</script>

<template>
  <section class="merchant-resource review-management">
    <div class="admin-page-heading">
      <div>
        <h1>买家评价</h1>
        <p class="muted">本店仅读取已公开评价；追评与图片按服务端审核状态显示。</p>
      </div>
      <button class="button" :disabled="loading" @click="load">刷新</button>
    </div>
    <p v-if="permissionError" class="merchant-warning" role="status">
      权限信息暂不可用，回复功能已关闭：{{ permissionError }}
      <button
        class="text-button"
        :disabled="permissionLoading"
        @click="context.refreshPermissions()"
      >
        重试授权
      </button>
    </p>
    <p
      v-else-if="permissionSession && !context.can('review:read')"
      class="merchant-warning"
      role="status"
    >
      当前会话未取得 review:read，评价数据已隐藏。
    </p>
    <form v-if="!reviewId" class="admin-filter merchant-filter" @submit.prevent="applyFilters">
      <label>关键词<input v-model="keyword" maxlength="100" placeholder="评价或商品编号" /></label>
      <label
        >回复状态<select v-model="replied">
          <option value="">全部</option>
          <option value="false">待回复</option>
          <option value="true">已回复</option>
        </select></label
      >
      <button class="button primary" :disabled="loading">查询</button
      ><button class="button" type="button" @click="resetFilters">重置</button>
    </form>
    <PageState v-if="loading" title="正在读取买家评价" message="请稍候。" />
    <PageState
      v-else-if="error"
      title="买家评价暂时无法加载"
      :message="error"
      error
      @retry="load"
    />
    <template v-else-if="!reviewId && pageData">
      <p v-if="!pageData.list.length" class="admin-surface empty-state" role="status">
        暂无已公开评价。
      </p>
      <div v-else class="review-card-list">
        <article v-for="row in pageData.list" :key="row.reviewId" class="admin-surface review-card">
          <header>
            <div>
              <strong>{{ row.nickname }}</strong><span class="status-chip">{{
                statusLabel(row.status)
              }}</span
              ><span>评分 {{ row.rating }}/5</span>
            </div>
            <RouterLink class="button" :to="`/reviews/${row.reviewId}`">查看 / 回复</RouterLink>
          </header>
          <p>{{ row.content }}</p>
          <p class="muted">商品 {{ row.spuId }} · {{ formatChinaTime(row.createdAt) }}</p>
          <p v-if="row.merchantReply" class="review-reply">商家回复：{{ row.merchantReply }}</p>
          <p v-else class="muted">尚未回复</p>
          <div v-if="row.images.length" class="review-images">
            <img
              v-loading-image
              v-for="(image, index) in row.images"
              :key="`${row.reviewId}:main:${index}`"
              :src="image"
              alt="评价图片"
            />
          </div>
          <p v-if="row.appendContent" class="review-append">追评：{{ row.appendContent }}</p>
          <div v-if="row.appendContent && row.appendImages.length" class="review-images">
            <img
              v-loading-image
              v-for="(image, index) in row.appendImages"
              :key="`${row.reviewId}:append:${index}`"
              :src="image"
              alt="追评图片"
            />
          </div>
        </article>
      </div>
      <div class="table-pagination merchant-pagination">
        <label
          >每页<select :value="pageSize" @change="changePageSize">
            <option>10</option>
            <option>20</option>
            <option>50</option>
          </select></label
        ><span>共 {{ pageData.total }} 项 · 第 {{ pageData.pageNum }} / {{ pageCount }} 页</span
        ><button class="button" :disabled="pageNum <= 1" @click="changePage(pageNum - 1)">
          上一页</button
        ><button class="button" :disabled="pageNum >= pageCount" @click="changePage(pageNum + 1)">
          下一页
        </button>
      </div>
    </template>
    <template v-else-if="reviewId && selected">
      <div class="admin-page-heading">
        <RouterLink to="/reviews" class="button">返回评价列表</RouterLink
        ><button class="button" :disabled="loading" @click="load">重新读取评价与图片</button>
      </div>
      <article class="admin-surface review-detail">
        <header>
          <div>
            <h2>{{ selected.nickname }} · {{ statusLabel(selected.status) }}</h2>
            <span>评分 {{ selected.rating }}/5 · 版本 {{ selected.version }}</span>
          </div>
        </header>
        <p>{{ selected.content }}</p>
        <p class="muted">
          商品 {{ selected.spuId }} · 订单明细 {{ selected.orderItemId }} ·
          {{ formatChinaTime(selected.createdAt) }}
        </p>
        <div v-if="selected.images.length" class="review-images">
          <img
            v-loading-image
            v-for="(image, index) in selected.images"
            :key="`main:${index}`"
            :src="image"
            alt="主评图片"
          />
        </div>
        <section v-if="selected.appendContent && selected.appendCreatedAt" class="review-append">
          <h3>追评</h3>
          <p>{{ selected.appendContent }}</p>
          <time>{{ formatChinaTime(selected.appendCreatedAt) }}</time>
          <div v-if="selected.appendImages.length" class="review-images">
            <img
              v-loading-image
              v-for="(image, index) in selected.appendImages"
              :key="`append:${index}`"
              :src="image"
              alt="追评图片"
            />
          </div>
        </section>
        <p v-else-if="selected.status === 'PENDING'" class="muted">
          追评或主评正在审核；本店列表和公开投影不会显示未审核追评内容。
        </p>
        <p v-if="selected.merchantReply" class="review-reply">
          当前回复：{{ selected.merchantReply }}
        </p>
        <p>
          积分奖励资格：{{ selected.rewardEligible ? '符合资格' : '不符合资格' }}；实际发放：{{
            selected.rewardGranted ? '服务端标记已发放' : '未确认发放'
          }}
        </p>
      </article>
      <MerchantWriteConfirm
        v-if="confirming && canReply"
        title="核对商家回复"
        @cancel="confirming = false"
        @confirm="submitReply(true)"
      >
        <p>评价 {{ selected.reviewId }}</p>
        <p>{{ reply.trim() }}</p>
      </MerchantWriteConfirm>
      <form v-if="canReply" class="admin-surface review-reply-form" @submit.prevent="submitReply()">
        <h3>{{ selected.merchantReply ? '修改商家回复' : '回复评价' }}</h3>
        <p class="muted">
          提交时再次校验 review:reply
          和当前版本。未知结果保留原请求及幂等键；恢复前读取当前评价，确认后只重放同一请求。
        </p>
        <label
          >回复内容<textarea
            v-model="reply"
            maxlength="500"
            rows="4"
            :disabled="Boolean(pendingReply)"
          />
        </label>
        <p v-if="actionError" class="field-error" role="alert">{{ actionError }}</p>
        <p v-if="notice" class="inline-notice" role="status">{{ notice }}</p>
        <button v-if="!pendingReply" class="button primary" :disabled="saving || !reply.trim()">
          {{ saving ? '正在保存…' : '保存回复' }}
        </button>
        <h4 v-if="pendingReply">操作结果待核对</h4>
        <button v-if="pendingReply" type="button" class="button" :disabled="saving" @click="load">
          重新读取评价
        </button>
        <button
          v-if="pendingReply"
          type="button"
          class="button"
          :disabled="saving"
          @click="replayReply"
        >
          {{ pendingReply.idempotencyKey ? '读取并恢复原回复' : '仅重新读取旧请求状态' }}
        </button>
      </form>
      <p v-else-if="selected.status !== 'APPROVED'" class="merchant-warning" role="status">
        该评价尚未获准公开，商家回复入口关闭。
      </p>
      <p v-else class="merchant-warning" role="status">
        当前会话未取得 review:reply，回复入口关闭。
      </p>
    </template>
  </section>
</template>

<style scoped>
.review-management {
  display: grid;
  gap: 1rem;
}
.review-card,
.review-detail,
.review-reply-form {
  padding: 1rem;
}
.review-card-list {
  display: grid;
  gap: 0.75rem;
}
.review-card header,
.review-detail header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 1rem;
}
.review-card header > div,
.review-detail header > div {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.65rem;
}
.review-card p,
.review-detail p {
  overflow-wrap: anywhere;
}
.review-images {
  display: flex;
  flex-wrap: wrap;
  gap: 0.6rem;
  margin: 0.65rem 0;
}
.review-images img {
  width: 7rem;
  height: 7rem;
  max-width: 100%;
  object-fit: cover;
  border-radius: 0.4rem;
  border: 1px solid #e5e7eb;
}
.status-chip {
  border-radius: 999px;
  padding: 0.2rem 0.65rem;
  background: #eef2f6;
  font-size: 0.85rem;
}
.review-reply,
.review-append {
  border-left: 3px solid #d3d9e2;
  padding-left: 0.7rem;
}
.review-reply-form {
  display: grid;
  gap: 0.75rem;
}
.review-reply-form label {
  display: grid;
  gap: 0.35rem;
}
.review-reply-form textarea {
  width: 100%;
  min-width: 0;
}
@media (max-width: 700px) {
  .review-card header,
  .review-detail header {
    display: grid;
  }
}
</style>
