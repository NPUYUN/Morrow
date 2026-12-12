<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { errorMessage, operationState } from '../../api/client'
import PageState from '../../components/PageState.vue'
import { money } from '../../lib/money'
import { readSessionId } from '../../lib/session-credentials'
import { adminRole, siteStorageKey } from '../../lib/site'
import { formatChinaTime } from '../merchant/format'
import {
  couponAdminApi,
  couponStatuses,
  type CouponSettings,
  type CouponStatus,
  type ManagedCoupon,
} from './coupon-api'
import { useManagementPage } from './useManagementPage'
import './management.scss'

interface CouponDraft {
  name: string
  threshold: string
  discount: string
  total: number
  limit: number
  startsAt: string
  expiresAt: string
  eligible: string
}
type WriteIntent = {
  owner: string
  name: string
  mode: 'save' | 'delete' | 'publish' | 'disable'
  couponId?: string
  version?: number
  key?: string
  reason?: string
}
const route = useRoute()
const role = adminRole(route)
const api = couponAdminApi(role)
const prefix = api.prefix
const storageKey = siteStorageKey('merchantWrite.coupon-workspace')
const pageNum = ref(1)
const keywordInput = ref('')
const keyword = ref('')
const status = ref<CouponStatus | ''>('')
const selected = ref<ManagedCoupon>()
const editing = ref<ManagedCoupon>()
const draft = ref<CouponDraft>()
const detailLoading = ref(false)
const detailError = ref('')
const formError = ref('')
const notice = ref('')
const busy = ref(false)
const reason = ref('')
const confirmation = ref<'disable' | 'delete'>()
const pending = ref<WriteIntent>()
let detailEpoch = 0

const page = useManagementPage(
  role,
  `${prefix}:read`,
  async (session, context) => {
    const result = await api.page(
      {
        pageNum: pageNum.value,
        pageSize: 20,
        keyword: keyword.value || undefined,
        status: status.value || undefined,
      },
      session.tenantId,
      context,
    )
    const id = route.params.id
    if (typeof id === 'string' && /^[1-9]\d{0,18}$/.test(id)) {
      const detail = await api.detail(id, session.tenantId, context)
      if (!context.signal?.aborted) selected.value = detail
    }
    return result
  },
  () => {
    detailEpoch++
    selected.value = undefined
    draft.value = undefined
    editing.value = undefined
    confirmation.value = undefined
    detailError.value = ''
    formError.value = ''
    notice.value = ''
    busy.value = false
    detailLoading.value = false
    pending.value = undefined
    try {
      const saved = JSON.parse(sessionStorage.getItem(storageKey) || 'null') as WriteIntent | null
      if (saved?.owner === readSessionId()) pending.value = saved
    } catch {
      return
    }
  },
)
const result = page.data
const loading = page.loading
const loadError = page.error
const canCreate = computed(() => page.can(`${prefix}:write`) && Boolean(result.value))

function displayTime(value: string) {
  return formatChinaTime(value)
}
function beijingInput(value: string) {
  return new Date(value)
    .toLocaleString('sv-SE', { timeZone: 'Asia/Shanghai', hourCycle: 'h23' })
    .slice(0, 16)
    .replace(' ', 'T')
}
function yuan(value: number) {
  return `${Math.floor(value / 100)}.${String(value % 100).padStart(2, '0')}`
}
function integer(value: number, minimum: number, maximum: number, label: string) {
  if (!Number.isSafeInteger(value) || value < minimum || value > maximum)
    throw new Error(`请检查${label}。`)
  return value
}
function cents(input: string, minimum: number, label: string) {
  if (!/^\d{1,11}(\.\d{1,2})?$/.test(input.trim()))
    throw new Error(`请填写有效的${label}，最多两位小数。`)
  const [whole, fraction = ''] = input.trim().split('.')
  const number = Number(whole) * 100 + Number(fraction.padEnd(2, '0'))
  return integer(number, minimum, 1_000_000_000_000, label)
}
function input(form: CouponDraft): CouponSettings {
  const expiration = new Date(form.expiresAt + ':00+08:00')
  const start = new Date(form.startsAt + ':00+08:00')
  const eligibleSpuIds = [...new Set(form.eligible.split(/[,，\s]+/).filter(Boolean))]
  if (!form.name.trim()) throw new Error('请输入优惠券名称。')
  if (!(expiration.getTime() > start.getTime())) throw new Error('结束时间须晚于开始时间。')
  if (eligibleSpuIds.length > 1000 || eligibleSpuIds.some((id) => !/^[1-9]\d{0,18}$/.test(id)))
    throw new Error('适用商品须为有效的商品编号，最多 1000 个。')
  return {
    name: form.name.trim(),
    scope: api.scope,
    startsAt: start.toISOString(),
    expiresAt: expiration.toISOString(),
    thresholdFee: cents(form.threshold, 0, '使用门槛'),
    discountFee: cents(form.discount, 1, '优惠金额'),
    totalQuantity: integer(form.total, 1, 2147483647, '发放总量'),
    perUserLimit: integer(form.limit, 1, 100, '每人限领'),
    eligibleSpuIds,
  }
}
function search() {
  pageNum.value = 1
  keyword.value = keywordInput.value.trim()
  void page.load()
}
function changePage(value: number) {
  pageNum.value = value
  void page.load()
}
async function open(row: ManagedCoupon) {
  const snapshot = page.capture()
  const tenant = page.permissionSession.value?.tenantId
  const epoch = ++detailEpoch
  if (!tenant) return
  selected.value = row
  detailLoading.value = true
  detailError.value = ''
  confirmation.value = undefined
  try {
    const detail = await api.detail(row.couponId, tenant, { token: snapshot.token })
    if (epoch === detailEpoch && page.isCurrent(snapshot)) selected.value = detail
  } catch (cause) {
    if (epoch === detailEpoch && page.isCurrent(snapshot)) detailError.value = errorMessage(cause)
  } finally {
    if (epoch === detailEpoch && page.isCurrent(snapshot)) detailLoading.value = false
  }
}
function beginEdit(row?: ManagedCoupon) {
  if (
    !canCreate.value ||
    pending.value ||
    (row && (row.status !== 'DRAFT' || row.claimedCount !== 0))
  )
    return
  formError.value = ''
  editing.value = row
  draft.value = row
    ? {
        name: row.name,
        threshold: yuan(row.thresholdFee),
        discount: yuan(row.discountFee),
        total: row.remainingQuantity,
        limit: row.perUserLimit,
        startsAt: beijingInput(row.startsAt),
        expiresAt: beijingInput(row.expiresAt),
        eligible: row.eligibleSpuIds.join(', '),
      }
    : {
        name: '',
        threshold: '',
        discount: '',
        total: 100,
        limit: 1,
        startsAt: '',
        expiresAt: '',
        eligible: '',
      }
}
function savePending(value: WriteIntent) {
  sessionStorage.setItem(storageKey, JSON.stringify(value))
  pending.value = value
}
function clearPending() {
  sessionStorage.removeItem(storageKey)
  pending.value = undefined
}
async function saveDraft() {
  const snapshot = page.capture()
  if (!draft.value || !canCreate.value || busy.value || pending.value) return
  const before = editing.value
  busy.value = true
  formError.value = ''
  try {
    const body = input(draft.value)
    if (
      !(await page.authorize(`${prefix}:write`, snapshot, before?.shopId || undefined)) ||
      !page.isCurrent(snapshot)
    )
      return
    const tenantId = page.permissionSession.value!.tenantId
    savePending({
      owner: snapshot.token,
      name: body.name,
      mode: 'save',
      couponId: before?.couponId,
      version: before?.version,
    })
    const saved = await api.save(body, tenantId, { token: snapshot.token }, before)
    if (!page.isCurrent(snapshot)) return
    clearPending()
    selected.value = saved
    draft.value = undefined
    editing.value = undefined
    notice.value = '优惠券草稿已保存。'
    await page.load()
  } catch (cause) {
    if (!page.isCurrent(snapshot)) return
    if (operationState(cause) === 'REJECTED') clearPending()
    formError.value = errorMessage(cause)
  } finally {
    if (page.isCurrent(snapshot)) busy.value = false
  }
}
async function action(mode: 'publish' | 'disable' | 'delete', retry = false) {
  const snapshot = page.capture()
  const row = selected.value
  const old = pending.value
  if (
    busy.value ||
    (retry ? !old || old.mode !== mode || old.owner !== snapshot.token || !old.key : !row || old)
  )
    return
  const permission = mode === 'delete' ? `${prefix}:delete` : `promotion:${mode}`
  busy.value = true
  detailError.value = ''
  try {
    if (
      !(await page.authorize(permission, snapshot, row?.shopId || undefined)) ||
      !page.isCurrent(snapshot)
    )
      return
    const tenantId = page.permissionSession.value!.tenantId
    const why = retry ? old?.reason : reason.value.trim()
    if (mode === 'disable' && !why) throw new Error('请填写停发原因。')
    const operation: WriteIntent = retry
      ? old!
      : {
          owner: snapshot.token,
          name: row!.name,
          couponId: row!.couponId,
          version: row!.version,
          mode,
          reason: why,
          key: mode === 'delete' ? undefined : crypto.randomUUID(),
        }
    savePending(operation)
    const ctx = { token: snapshot.token }
    const couponId = operation.couponId!
    const version = operation.version!
    let changed: ManagedCoupon | undefined
    if (mode === 'delete') await api.remove(couponId, version, ctx)
    else
      changed = await api.action(
        couponId,
        mode,
        { version, ...(mode === 'disable' ? { reason: operation.reason } : {}) },
        operation.key!,
        tenantId,
        ctx,
      )
    if (!page.isCurrent(snapshot)) return
    clearPending()
    confirmation.value = undefined
    reason.value = ''
    selected.value = changed
    notice.value =
      mode === 'delete' ? '已移除草稿。' : mode === 'disable' ? '优惠券已停发。' : '优惠券已发布。'
    await page.load()
  } catch (cause) {
    if (!page.isCurrent(snapshot)) return
    if (!retry && operationState(cause) === 'REJECTED') clearPending()
    detailError.value = errorMessage(cause)
  } finally {
    if (page.isCurrent(snapshot)) busy.value = false
  }
}
function checkPending() {
  const item = pending.value
  if (!item) return
  const row = result.value?.list.find((coupon) => coupon.couponId === item.couponId)
  if (row) void open(row)
  else {
    keywordInput.value = item.name
    status.value = ''
    search()
  }
}
function acknowledgePending() {
  if (busy.value) return
  clearPending()
  detailError.value = ''
  formError.value = ''
}
function closeCouponDetail() {
  selected.value = undefined
  detailEpoch += 1
}
</script>

<template>
  <section class="managed-page coupon-workspace">
    <header class="managed-heading">
      <h1>优惠券</h1>
      <button
        v-if="canCreate"
        class="button primary"
        type="button"
        :disabled="busy || Boolean(pending)"
        @click="beginEdit()"
      >
        新增优惠券
      </button>
    </header>
    <p v-if="notice" class="inline-notice" role="status">{{ notice }}</p>
    <section v-if="pending && !busy" class="managed-panel" aria-label="恢复优惠券操作">
      <p role="status">「{{ pending.name }}」的操作结果待核对。</p>
      <div class="managed-actions">
        <button type="button" class="button" @click="checkPending">查询优惠券</button>
        <button
          v-if="(pending.mode === 'publish' || pending.mode === 'disable') && pending.key"
          type="button"
          class="button"
          @click="action(pending.mode, true)"
        >
          恢复原操作
        </button>
        <button type="button" class="text-button" @click="acknowledgePending">
          已核对，结束恢复
        </button>
      </div>
    </section>
    <PageState v-if="loading" title="正在读取优惠券" />
    <PageState
      v-else-if="loadError"
      title="无法读取优惠券"
      :message="loadError"
      error
      @retry="page.load"
    />
    <article v-else-if="result" class="managed-panel">
      <form class="managed-filters" @submit.prevent="search">
        <label class="managed-field"
          >名称<input v-model="keywordInput" type="search" maxlength="100"
        /></label>
        <label class="managed-field"
          >状态
          <select v-model="status">
            <option value="">全部</option>
            <option v-for="(label, value) in couponStatuses" :key="value" :value="value">
              {{ label }}
            </option>
          </select>
        </label>
        <button class="button" type="submit">查询</button>
      </form>
      <div v-if="result.list.length" class="managed-table">
        <table>
          <thead>
            <tr>
              <th>优惠券</th>
              <th>优惠</th>
              <th>已领 / 剩余</th>
              <th>有效期</th>
              <th>状态</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in result.list" :key="row.couponId">
              <td data-label="优惠券">{{ row.name }}</td>
              <td data-label="优惠">
                满 {{ money(row.thresholdFee) }} 减 {{ money(row.discountFee) }}
              </td>
              <td data-label="已领 / 剩余">{{ row.claimedCount }} / {{ row.remainingQuantity }}</td>
              <td data-label="有效期">
                {{ displayTime(row.startsAt) }} 至 {{ displayTime(row.expiresAt) }}
              </td>
              <td data-label="状态">{{ couponStatuses[row.status] }}</td>
              <td data-label="操作">
                <button type="button" class="text-button" @click="open(row)">查看</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else class="empty-coupons" role="status">没有找到符合条件的优惠券。</p>
      <nav
        v-if="result.pages > 1"
        class="managed-actions coupon-pagination"
        aria-label="券列表分页"
      >
        <button
          type="button"
          class="button"
          :disabled="pageNum <= 1"
          @click="changePage(pageNum - 1)"
        >
          上一页
        </button>
        <span>{{ pageNum }} / {{ result.pages }} 页</span>
        <button
          type="button"
          class="button"
          :disabled="pageNum >= result.pages"
          @click="changePage(pageNum + 1)"
        >
          下一页
        </button>
      </nav>
    </article>
    <article v-if="selected" class="managed-panel" aria-label="优惠券详情">
      <div class="managed-heading">
        <h2>{{ selected.name }}</h2>
        <button type="button" class="text-button" @click="closeCouponDetail">收起</button>
      </div>
      <dl class="managed-meta">
        <div>
          <dt>状态</dt>
          <dd>{{ couponStatuses[selected.status] }}</dd>
        </div>
        <div>
          <dt>每人限领</dt>
          <dd>{{ selected.perUserLimit }} 张</dd>
        </div>
        <div>
          <dt>适用商品</dt>
          <dd>{{ selected.eligibleSpuIds.join('、') || '范围内所有商品' }}</dd>
        </div>
      </dl>
      <p v-if="detailLoading" role="status">正在核对详情…</p>
      <p v-if="detailError" class="field-error" role="alert">{{ detailError }}</p>
      <div v-if="!detailLoading" class="managed-actions">
        <button
          v-if="selected.status === 'DRAFT' && selected.claimedCount === 0 && canCreate"
          type="button"
          class="button"
          :disabled="busy || Boolean(pending)"
          @click="beginEdit(selected)"
        >
          编辑草稿
        </button>
        <button
          v-if="selected.status === 'DRAFT' && page.can('promotion:publish')"
          type="button"
          class="button primary"
          :disabled="busy || Boolean(pending)"
          @click="action('publish')"
        >
          发布
        </button>
        <button
          v-if="
            selected.status === 'DRAFT' &&
            selected.claimedCount === 0 &&
            page.can(prefix + ':delete')
          "
          type="button"
          class="button"
          :disabled="busy || Boolean(pending)"
          @click="confirmation = 'delete'"
        >
          删除草稿
        </button>
        <button
          v-if="['ACTIVE', 'SCHEDULED'].includes(selected.status) && page.can('promotion:disable')"
          type="button"
          class="button"
          :disabled="busy || Boolean(pending)"
          @click="confirmation = 'disable'"
        >
          停发
        </button>
      </div>
      <form v-if="confirmation" class="coupon-confirmation" @submit.prevent="action(confirmation)">
        <label v-if="confirmation === 'disable'" class="managed-field"
          >停发原因<textarea v-model="reason" rows="3" maxlength="500" required />
        </label>
        <p v-else>删除这张草稿后，优惠券状态将更新为已停发。</p>
        <div class="managed-actions">
          <button type="submit" class="button primary" :disabled="busy || Boolean(pending)">
            {{ confirmation === 'disable' ? '确认停发' : '确认删除' }}
          </button>
          <button type="button" class="button" :disabled="busy" @click="confirmation = undefined">
            取消
          </button>
        </div>
      </form>
    </article>
    <article v-if="draft" class="managed-panel" aria-label="优惠券表单">
      <h2>{{ editing ? '编辑草稿' : '新增优惠券' }}</h2>
      <form @submit.prevent="saveDraft">
        <fieldset :disabled="busy || Boolean(pending)">
          <label class="managed-field"
            >名称<input v-model="draft.name" maxlength="100" required
          /></label>
          <div class="coupon-fields">
            <label class="managed-field"
              >使用门槛（元）<input v-model="draft.threshold" inputmode="decimal" required
            /></label>
            <label class="managed-field"
              >优惠金额（元）<input v-model="draft.discount" inputmode="decimal" required
            /></label>
            <label class="managed-field"
              >发放总量<input
                v-model.number="draft.total"
                type="number"
                min="1"
                max="2147483647"
                required
            /></label>
            <label class="managed-field"
              >每人限领<input v-model.number="draft.limit" type="number" min="1" max="100" required
            /></label>
            <label class="managed-field"
              >开始时间（北京时间）<input v-model="draft.startsAt" type="datetime-local" required
            /></label>
            <label class="managed-field"
              >结束时间（北京时间）<input v-model="draft.expiresAt" type="datetime-local" required
            /></label>
          </div>
          <label class="managed-field"
            >适用商品编号
            <textarea
              v-model="draft.eligible"
              rows="3"
              placeholder="留空表示全部商品，多个编号以逗号分隔"
            />
          </label>
        </fieldset>
        <p v-if="formError" class="field-error" role="alert">{{ formError }}</p>
        <div class="managed-actions">
          <button type="submit" class="button primary" :disabled="busy || Boolean(pending)">
            保存草稿
          </button>
          <button type="button" class="button" :disabled="busy" @click="draft = undefined">
            取消
          </button>
        </div>
      </form>
    </article>
  </section>
</template>

<style scoped>
.coupon-workspace {
  max-width: 1240px;
}
.coupon-fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  column-gap: 16px;
}
.coupon-pagination {
  justify-content: flex-end;
  margin-top: 16px;
}
.coupon-confirmation,
.empty-coupons {
  margin-top: 20px;
}
@media (max-width: 620px) {
  .coupon-fields {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
