<script setup lang="ts">
import { vLoadingImage } from '../../lib/loadingImage'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import PageState from '../../components/PageState.vue'
import { ApiError } from '../../api/client'
import { validPublicId } from '../../api/public-commerce'
import { displayTime } from '../../lib/trade'
import { siteUrl } from '../../lib/site'
import {
  managementApi,
  type ManagedReview,
  type ManagedPage,
  type ManagementRole,
  type Decision,
} from './api'
import { useManagementPage } from './useManagementPage'
import { useManagedOperation } from './useManagedOperation'
import { pageQuery, reviewLabel } from './format'
import './management.scss'

const props = defineProps<{ role: ManagementRole }>()
const route = useRoute(),
  router = useRouter(),
  consumerUrl = siteUrl('consumer')
const id = computed(() => (typeof route.params.id === 'string' ? route.params.id : ''))
const keyword = ref(''),
  status = ref('PENDING'),
  replied = ref(''),
  reply = ref(''),
  decision = ref<'APPROVE' | 'REJECT'>('APPROVE'),
  reason = ref(''),
  validation = ref('')
const merchant = props.role === 'merchant',
  permission = merchant ? 'review:read' : 'review:audit'
const page = useManagementPage<ManagedReview | ManagedPage<ManagedReview>>(
  props.role,
  permission,
  async (_session, context) => {
    if (id.value) {
      if (!validPublicId(id.value))
        throw new ApiError('评价不存在。', 'NOT_FOUND', 404, { operationState: 'REJECTED' })
      return managementApi.review(props.role, id.value, context)
    }
    const query = pageQuery(route.query)
    const value = await managementApi.reviewPage(
      props.role,
      {
        ...query,
        ...(!merchant && route.query.status !== 'ALL'
          ? {
              status: ['PENDING', 'APPROVED', 'REJECTED'].includes(String(route.query.status))
                ? String(route.query.status)
                : 'PENDING',
            }
          : {}),
        ...(merchant && ['true', 'false'].includes(String(route.query.replied))
          ? { replied: route.query.replied === 'true' }
          : {}),
      },
      context,
    )
    return value
  },
  () => {
    reply.value = ''
    reason.value = ''
    validation.value = ''
    decision.value = 'APPROVE'
  },
)
const op = useManagedOperation(page),
  busy = op.busy,
  pending = op.pending,
  corrupt = op.corrupt,
  notice = op.notice
const detail = computed(() =>
  page.data.value && 'reviewId' in page.data.value ? page.data.value : null,
)
const result = computed(() =>
  page.data.value && 'list' in page.data.value ? page.data.value : null,
)
const kind = merchant ? 'review-reply' : 'review-audit'
const path = () =>
  `/mall4cloud_product/${merchant ? 'm' : 'p'}/reviews/${id.value}/${merchant ? 'reply' : 'review'}`
watch(detail, (value) => {
  if (!value) return
  op.restore(kind, value.reviewId, path())
  reply.value = value.merchantReply || ''
  reason.value = ''
  decision.value = 'APPROVE'
  const saved = pending.value
  if (
    merchant &&
    saved &&
    value.version > Number(saved.body.version) &&
    value.merchantReply === saved.body.reply
  ) {
    op.clear()
    notice.value = '当前评价已包含本次回复。'
  }
})
watch(
  () => route.query,
  () => {
    keyword.value = typeof route.query.keyword === 'string' ? route.query.keyword : ''
    status.value = typeof route.query.status === 'string' ? route.query.status : 'PENDING'
    replied.value = typeof route.query.replied === 'string' ? route.query.replied : ''
  },
  { immediate: true },
)
function filter(pageNum = 1) {
  const query: Record<string, string> = {
    pageNum: String(pageNum),
    pageSize: String(pageQuery(route.query).pageSize),
  }
  if (keyword.value.trim()) query.keyword = keyword.value.trim()
  if (!merchant) query.status = status.value
  if (merchant && replied.value) query.replied = replied.value
  void router.replace({ path: '/reviews', query })
}
async function submit() {
  const row = detail.value
  if (!row || busy.value || pending.value || corrupt.value) return
  validation.value = ''
  if (merchant) {
    const text = reply.value.trim()
    if (!text || Array.from(text).length > 500) {
      validation.value = '请填写回复，最多500字。'
      return
    }
    await op.run({
      kind,
      id: row.reviewId,
      path: path(),
      body: { reply: text, version: row.version },
      permission: 'review:reply',
      confirmation: '确认发布这条回复？回复将展示在该买家评价下。',
      send: (intent, token) =>
        managementApi.reply(row.reviewId, intent.body as { reply: string; version: number }, {
          token,
        }),
    })
  } else {
    if (row.status !== 'PENDING') return
    const text = reason.value.trim()
    if (Array.from(text).length > 500 || (decision.value === 'REJECT' && !text)) {
      validation.value = '驳回时请填写理由，最多500字。'
      return
    }
    await op.run({
      kind,
      id: row.reviewId,
      path: path(),
      permission: 'review:audit',
      body: { decision: decision.value, reason: text, version: row.version },
      confirmation:
        decision.value === 'APPROVE'
          ? '确认通过这条评价？主评和追评内容将对外展示。'
          : '确认驳回这条评价？评价内容将保持隐藏。',
      send: (intent, token) =>
        managementApi.auditReview(
          row.reviewId,
          intent.body as unknown as Decision,
          intent.idempotencyKey,
          { token },
        ),
    })
  }
}
async function recover() {
  const row = detail.value
  if (merchant || !row || !pending.value) return
  await op.run({
    kind: 'review-audit',
    id: row.reviewId,
    path: path(),
    permission: 'review:audit',
    recovering: true,
    send: (intent, token) =>
      managementApi.auditReview(
        row.reviewId,
        intent.body as unknown as Decision,
        intent.idempotencyKey,
        { token },
      ),
  })
}
</script>
<template>
  <div class="managed-page">
    <div class="managed-heading">
      <h1>{{ id ? '评价详情' : merchant ? '买家评价' : '评价审核' }}</h1>
      <div class="managed-actions">
        <RouterLink v-if="id" :to="{ path: '/reviews', query: route.query }" class="button"
          >返回评价列表</RouterLink
        ><button class="button" :disabled="page.loading.value" @click="page.load">刷新</button>
      </div>
    </div>
    <p v-if="notice" class="managed-notice" role="status">{{ notice }}</p>
    <PageState v-if="page.loading.value" title="正在读取评价" /><PageState
      v-else-if="page.error.value"
      title="评价暂时无法查看"
      :message="page.error.value"
      error
      @retry="page.load"
    />
    <template v-else-if="detail">
      <section v-if="pending || corrupt" class="managed-panel managed-recovery">
        <h2>{{ busy ? '正在提交' : '操作结果待核对' }}</h2>
        <p>
          {{
            corrupt
              ? '操作记录无法读取，请核对当前评价后再处理。'
              : merchant
                ? '回复结果尚未确认，请先读取当前评价，避免重复发布。'
                : '已保留原审核请求，请查询状态或恢复原请求。'
          }}
        </p>
        <div class="managed-actions">
          <button class="button" :disabled="busy" @click="page.load">重新读取评价</button
          ><button v-if="merchant" class="button" :disabled="busy" @click="op.acknowledgeRead">
            已核对，继续处理</button
          ><button v-else-if="pending" class="button primary" :disabled="busy" @click="recover">
            恢复原审核请求
          </button>
        </div>
      </section>
      <section class="managed-panel">
        <h2>{{ reviewLabel(detail.status) }}</h2>
        <dl class="managed-meta">
          <div>
            <dt>评价单号</dt>
            <dd>{{ detail.reviewId }}</dd>
          </div>
          <div>
            <dt>商品</dt>
            <dd>
              <a
                v-if="consumerUrl"
                :href="`${consumerUrl}products/${detail.spuId}`"
                target="_blank"
                rel="noopener noreferrer"
                >商品 {{ detail.spuId }}</a
              ><span v-else>{{ detail.spuId }}</span>
            </dd>
          </div>
          <div>
            <dt>买家</dt>
            <dd>{{ detail.nickname }}</dd>
          </div>
          <div>
            <dt>评分</dt>
            <dd>{{ detail.rating }} / 5</dd>
          </div>
          <div>
            <dt>发表时间</dt>
            <dd>{{ displayTime(detail.createdAt) }}</dd>
          </div>
          <div>
            <dt>订单明细</dt>
            <dd>{{ detail.orderItemId }}</dd>
          </div>
          <div v-if="!merchant">
            <dt>评价积分</dt>
            <dd>{{ detail.rewardGranted ? '已发放' : '未确认发放' }}</dd>
          </div>
          <div v-if="detail.rejectionReason">
            <dt>驳回理由</dt>
            <dd>{{ detail.rejectionReason }}</dd>
          </div>
        </dl>
        <h3>评价内容</h3>
        <p class="managed-content">{{ detail.content }}</p>
        <div class="managed-images">
          <a
            v-for="(url, index) in detail.images"
            :key="url"
            :href="url"
            target="_blank"
            rel="noopener noreferrer"
            ><img v-loading-image :src="url" :alt="`评价图片${index + 1}`" loading="lazy"
          /></a>
        </div>
        <template v-if="detail.appendContent || detail.appendImages.length"
          ><h3>追评</h3>
          <p class="managed-content">{{ detail.appendContent }}</p>
          <p class="muted">{{ displayTime(detail.appendCreatedAt) }}</p>
          <div class="managed-images">
            <a
              v-for="(url, index) in detail.appendImages"
              :key="url"
              :href="url"
              target="_blank"
              rel="noopener noreferrer"
              ><img v-loading-image :src="url" :alt="`追评图片${index + 1}`" loading="lazy"
            /></a></div></template
        ><template v-if="detail.merchantReply"
          ><h3>商家回复</h3>
          <p class="managed-content">{{ detail.merchantReply }}</p></template
        >
      </section>
      <form
        v-if="merchant && page.can('review:reply') && !pending && !corrupt"
        class="managed-panel managed-form"
        novalidate
        @submit.prevent="submit"
      >
        <h2>{{ detail.merchantReply ? '修改回复' : '回复买家' }}</h2>
        <fieldset :disabled="busy">
          <label class="managed-field"
            >回复内容<textarea v-model="reply" maxlength="1000" required />
          </label>
          <p v-if="validation" class="managed-error" role="alert">{{ validation }}</p>
          <button class="button primary" type="submit">
            {{ busy ? '正在发布…' : '发布回复' }}
          </button>
        </fieldset>
      </form>
      <form
        v-if="
          !merchant &&
          detail.status === 'PENDING' &&
          page.can('review:audit') &&
          !pending &&
          !corrupt
        "
        class="managed-panel managed-form"
        novalidate
        @submit.prevent="submit"
      >
        <h2>审核评价</h2>
        <fieldset :disabled="busy">
          <label class="managed-field"
            >审核结果<select v-model="decision">
              <option value="APPROVE">通过评价</option>
              <option value="REJECT">驳回评价</option>
            </select></label
          ><label class="managed-field"
            >{{ decision === 'REJECT' ? '驳回理由' : '审核说明（选填）'
            }}<textarea v-model="reason" maxlength="1000" :required="decision === 'REJECT'" />
          </label>
          <p v-if="validation" class="managed-error" role="alert">{{ validation }}</p>
          <button class="button primary" type="submit">
            {{ busy ? '正在提交…' : '提交评价审核' }}
          </button>
        </fieldset>
      </form>
    </template>
    <section v-else class="managed-panel">
      <form class="managed-filters" @submit.prevent="filter()">
        <label class="managed-field"
          >搜索商品或评价<input v-model="keyword" maxlength="100" /></label
        ><label v-if="merchant" class="managed-field"
          >回复状态<select v-model="replied">
            <option value="">全部评价</option>
            <option value="false">未回复</option>
            <option value="true">已回复</option>
          </select></label
        ><label v-else class="managed-field"
          >审核状态<select v-model="status">
            <option value="ALL">全部状态</option>
            <option value="PENDING">待审核</option>
            <option value="APPROVED">已通过</option>
            <option value="REJECTED">已驳回</option>
          </select></label
        ><button class="button primary" type="submit">查询</button>
      </form>
      <div
        v-if="result?.list.length"
        class="managed-table"
        role="region"
        aria-label="评价列表"
        tabindex="0"
      >
        <table>
          <thead>
            <tr>
              <th>商品</th>
              <th>买家</th>
              <th>评分</th>
              <th>内容</th>
              <th>{{ merchant ? '回复' : '审核状态' }}</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in result.list" :key="row.reviewId">
              <td>{{ row.spuId }}</td>
              <td>{{ row.nickname }}</td>
              <td>{{ row.rating }} / 5</td>
              <td class="managed-cell">{{ row.content }}</td>
              <td>
                {{ merchant ? (row.merchantReply ? '已回复' : '未回复') : reviewLabel(row.status) }}
              </td>
              <td>
                <RouterLink
                  class="button"
                  :to="{ path: `/reviews/${row.reviewId}`, query: route.query }"
                  >查看详情</RouterLink
                >
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <PageState v-else title="暂无匹配的评价" message="可调整筛选条件或稍后刷新。" />
      <div v-if="result?.pages" class="managed-pagination">
        <span>第{{ result.pageNum }} / {{ result.pages }}页，共{{ result.total }}条</span
        ><button class="button" :disabled="result.pageNum <= 1" @click="filter(result.pageNum - 1)">
          上一页</button
        ><button
          class="button"
          :disabled="result.pageNum >= result.pages"
          @click="filter(result.pageNum + 1)"
        >
          下一页
        </button>
      </div>
    </section>
  </div>
</template>
