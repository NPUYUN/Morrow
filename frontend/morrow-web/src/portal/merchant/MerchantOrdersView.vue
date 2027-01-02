<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { isNavigationFailure, NavigationFailureType, useRoute, useRouter } from 'vue-router'
import { ApiError, errorMessage } from '../../api/client'
import OrderInvoicePanel from '../../components/OrderInvoicePanel.vue'
import PageState from '../../components/PageState.vue'
import ProductImage from '../../components/ProductImage.vue'
import MerchantOrderDetailNotes from './MerchantOrderDetailNotes.vue'
import { useMerchantContext } from './useMerchantContext'
import {
  merchantApi,
  type MerchantCarrier,
  type MerchantOrderDetail,
  type MerchantOrderSummary,
  type MerchantPage,
  type OrderQuery,
  type ShipInput,
} from './api'
import { downloadCsv, formatChinaTime, formatCnyFee, orderStatusLabel } from './format'
import {
  clearMerchantWriteIntent,
  createMerchantWriteIntent,
  readMerchantWriteIntent,
  type MerchantWriteIntent,
} from './write-intents'
import {
  orderDateBoundary,
  orderDateRange,
  type OrderDateRangeShortcut,
} from './order-filter-dates'

const route = useRoute()
const router = useRouter()
const context = useMerchantContext()
const permissionError = context.permissionError
const permissionLoading = context.permissionLoading
const orderId = computed(() => (typeof route.params.id === 'string' ? route.params.id : ''))
const result = ref<MerchantPage<MerchantOrderSummary> | null>(null)
const detail = ref<MerchantOrderDetail | null>(null)
const carriers = ref<MerchantCarrier[]>([])
const loading = ref(true)
const error = ref('')
const carrierError = ref('')
const actionError = ref('')
const notice = ref('')
const keyword = ref('')
const recipientName = ref('')
const recipientNameFilter = ref('')
const recipientPhone = ref('')
const recipientPhoneMatch = ref<'EXACT' | 'CONTAINS'>('CONTAINS')
const phoneFilter = ref<Pick<OrderQuery, 'recipientPhone' | 'recipientPhoneMatch'>>({})
const startsOn = ref('')
const endsOn = ref('')
const activeDateRange = ref<OrderDateRangeShortcut | ''>('')
const filterError = ref('')
const status = ref<'' | '1' | '2' | '3' | '5' | '6'>('')
const pageSize = ref<10 | 20 | 50>(20)
const page = ref(1)
const carrierCode = ref('')
const trackingNumber = ref('')
const shipTrackingInput = ref<HTMLInputElement | null>(null)
const saving = ref(false)
const pendingWrites = ref<Record<string, MerchantWriteIntent | null>>({})
let loadVersion = 0
let controller: AbortController | undefined
let mounted = true

const pages = computed(() => Math.max(result.value?.pages || 0, 1))
const detailGoodsAmount = computed(() => {
  const items = detail.value?.orderItems
  if (!items?.length || items.some((item) => item.spuTotalAmount === null)) return null
  const amount = items.reduce((sum, item) => sum + (item.spuTotalAmount || 0), 0)
  return Number.isSafeInteger(amount) ? amount : null
})
const shipAllowedByServer = computed(
  () => detail.value?.status === 2 && detail.value.availableActions.includes('SHIP'),
)
const canShip = computed(
  () =>
    shipAllowedByServer.value &&
    context.can('order:ship') &&
    carriers.value.length > 0 &&
    !pendingWrites.value[detail.value?.orderId || ''],
)
const pendingForDetail = computed(() =>
  detail.value ? pendingWrites.value[detail.value.orderId] || null : null,
)

function shippingFormIsReady() {
  return Boolean(
    !loading.value &&
    orderId.value &&
    route.query.action === 'ship' &&
    detail.value?.status === 2 &&
    detail.value.availableActions.includes('SHIP') &&
    context.can('order:ship') &&
    carriers.value.length,
  )
}

async function focusShippingForm(snapshot: ReturnType<typeof context.capture>) {
  if (!shippingFormIsReady()) return
  await nextTick()
  if (context.isCurrent(snapshot) && shippingFormIsReady()) {
    shipTrackingInput.value?.scrollIntoView({ block: 'center' })
    shipTrackingInput.value?.focus()
  }
}

function isCurrent(snapshot: ReturnType<typeof context.capture>, version: number) {
  return mounted && context.isCurrent(snapshot) && version === loadVersion
}

function hasForeignShop(row: MerchantOrderSummary) {
  const tenantId = context.permissionSession.value?.tenantId
  return Boolean(tenantId && tenantId !== '0' && row.shopId !== tenantId)
}

function blockForeignShop() {
  result.value = null
  detail.value = null
  error.value = '服务端返回了不属于当前店铺的订单，已停止展示和操作。'
}

function blockReadPermission() {
  result.value = null
  detail.value = null
  error.value = '当前会话未取得 order:read 权限，已隐藏订单数据。'
}

function syncFromUrl() {
  keyword.value = typeof route.query.keyword === 'string' ? route.query.keyword : ''
  startsOn.value = dateFromQuery(route.query.startsOn)
  endsOn.value = dateFromQuery(route.query.endsOn)
  const rawStatus = typeof route.query.status === 'string' ? route.query.status : ''
  status.value = ['1', '2', '3', '5', '6'].includes(rawStatus)
    ? (rawStatus as typeof status.value)
    : ''
  const size = Number(route.query.pageSize)
  pageSize.value = size === 10 || size === 50 ? size : 20
  const requestedPage = Number(route.query.pageNum)
  page.value = Number.isSafeInteger(requestedPage) && requestedPage > 0 ? requestedPage : 1
}

function dateFromQuery(value: unknown) {
  if (typeof value !== 'string' || !/^[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(value)) return ''
  const date = new Date(value)
  return Number.isFinite(date.getTime()) && date.toISOString().startsWith(value) ? value : ''
}

function writeQuery(nextPage = 1) {
  const query: Record<string, string> = {
    pageNum: String(nextPage),
    pageSize: String(pageSize.value),
  }
  if (keyword.value.trim()) query.keyword = keyword.value.trim()
  if (status.value) query.status = status.value
  if (startsOn.value) query.startsOn = startsOn.value
  if (endsOn.value) query.endsOn = endsOn.value
  void router.replace({ path: '/orders', query }).then((failure) => {
    if (isNavigationFailure(failure, NavigationFailureType.duplicated)) void load()
  })
}

async function load() {
  const snapshot = context.capture()
  const version = ++loadVersion
  controller?.abort()
  controller = new AbortController()
  loading.value = true
  error.value = ''
  actionError.value = ''
  try {
    if (!snapshot.token) return
    if (orderId.value) {
      detail.value = null
      carrierError.value = ''
      carriers.value = []
      const selectedId = orderId.value
      const [orderResult, carrierResult] = await Promise.allSettled([
        merchantApi.order(selectedId, { sessionId: snapshot.token, signal: controller.signal }),
        merchantApi.carriers({ sessionId: snapshot.token, signal: controller.signal }),
      ])
      if (!isCurrent(snapshot, version)) return
      if (orderResult.status === 'rejected') throw orderResult.reason
      if (context.permissionSession.value && !context.can('order:read')) {
        blockReadPermission()
        return
      }
      if (hasForeignShop(orderResult.value)) {
        blockForeignShop()
        return
      }
      detail.value = orderResult.value
      pendingWrites.value = {
        [orderResult.value.orderId]: readMerchantWriteIntent(
          'order-delivery',
          orderResult.value.orderId,
          snapshot.token,
        ),
      }
      if (carrierResult.status === 'fulfilled') {
        carriers.value = carrierResult.value
        carrierCode.value = carrierResult.value[0]?.carrierCode || ''
      } else {
        carrierError.value = errorMessage(carrierResult.reason)
      }
    } else {
      detail.value = null
      const query: OrderQuery = {
        pageNum: page.value,
        pageSize: pageSize.value,
        ...(keyword.value.trim() ? { keyword: keyword.value.trim() } : {}),
        ...(status.value ? { status: Number(status.value) as OrderQuery['status'] } : {}),
        ...(recipientNameFilter.value ? { recipientName: recipientNameFilter.value } : {}),
        ...phoneFilter.value,
        startsAt: startsOn.value ? orderDateBoundary(startsOn.value) : undefined,
        endsAt: endsOn.value ? orderDateBoundary(endsOn.value, true) : undefined,
      }
      const pageResult = await merchantApi.orderPage(query, {
        sessionId: snapshot.token,
        signal: controller.signal,
      })
      if (!isCurrent(snapshot, version)) return
      if (context.permissionSession.value && !context.can('order:read')) {
        blockReadPermission()
        return
      }
      if (pageResult.list.some(hasForeignShop)) {
        blockForeignShop()
        return
      }
      result.value = pageResult
      pendingWrites.value = Object.fromEntries(
        pageResult.list.map((row) => [
          row.orderId,
          readMerchantWriteIntent('order-delivery', row.orderId, snapshot.token),
        ]),
      )
    }
  } catch (caught) {
    if (!isCurrent(snapshot, version) || controller.signal.aborted) return
    error.value = errorMessage(caught)
  } finally {
    if (isCurrent(snapshot, version)) {
      loading.value = false
      void focusShippingForm(snapshot)
    }
  }
}

function submitFilters() {
  filterError.value = ''
  if (startsOn.value && endsOn.value && startsOn.value > endsOn.value) {
    filterError.value = '结束日期不能早于开始日期。'
    return
  }
  recipientNameFilter.value = recipientName.value.trim()
  phoneFilter.value = recipientPhone.value
    ? { recipientPhone: recipientPhone.value, recipientPhoneMatch: recipientPhoneMatch.value }
    : {}
  writeQuery(1)
}

function applyDateShortcut(shortcut: OrderDateRangeShortcut) {
  const range = orderDateRange(shortcut)
  startsOn.value = range.startsOn
  endsOn.value = range.endsOn
  activeDateRange.value = shortcut
  submitFilters()
}

function clearActiveDateRange() {
  activeDateRange.value = ''
}

function clearFilters() {
  keyword.value = ''
  status.value = ''
  recipientName.value = ''
  recipientNameFilter.value = ''
  recipientPhone.value = ''
  recipientPhoneMatch.value = 'CONTAINS'
  startsOn.value = ''
  endsOn.value = ''
  activeDateRange.value = ''
  phoneFilter.value = {}
  filterError.value = ''
  writeQuery(1)
}

function changePage(next: number) {
  if (next < 1 || next > pages.value) return
  page.value = next
  writeQuery(next)
}

function changePageSize(event: Event) {
  const value = Number((event.target as HTMLSelectElement).value)
  if (value === 10 || value === 20 || value === 50) {
    pageSize.value = value
    writeQuery(1)
  }
}

function amountFor(row: MerchantOrderSummary) {
  return row.status === 1
    ? row.payableFee === null
      ? '应付金额暂不可用'
      : `应付 ${formatCnyFee(row.payableFee)}`
    : row.actualTotal === null
      ? '实付金额暂不可用'
      : `实付 ${formatCnyFee(row.actualTotal)}`
}

async function checkShipPermission(snapshot: ReturnType<typeof context.capture>) {
  const session = await context.refreshPermissions(snapshot)
  if (!context.isCurrent(snapshot)) return false
  return session?.permissions.includes('order:ship') === true
}

function makeIntent(body: ShipInput, token: string) {
  return createMerchantWriteIntent(
    'order-delivery',
    body.orderId,
    'POST',
    '/mall4cloud_order/m/order/delivery',
    body,
    token,
  )
}

async function applyDelivery(
  intent: MerchantWriteIntent,
  permissionChecked = false,
  recovering = false,
) {
  if (saving.value || !detail.value) return
  const currentDetail = detail.value
  const snapshot = context.capture()
  if (!snapshot.token || !context.isCurrent(snapshot)) return
  saving.value = true
  actionError.value = ''
  try {
    if (!permissionChecked && !(await checkShipPermission(snapshot))) {
      if (context.isCurrent(snapshot))
        actionError.value = '当前会话没有发货权限，或权限信息尚未取得。'
      if (!recovering) {
        clearMerchantWriteIntent('order-delivery', currentDetail.orderId, intent.operationId)
        pendingWrites.value = { ...pendingWrites.value, [currentDetail.orderId]: null }
      }
      return
    }
    if (!context.isCurrent(snapshot)) return
    const latest = detail.value
    if (
      !recovering &&
      (!latest ||
        latest.orderId !== intent.body.orderId ||
        latest.status !== 2 ||
        !latest.availableActions.includes('SHIP'))
    ) {
      actionError.value = '订单状态或服务端允许动作已变化，请刷新订单后重新确认发货。'
      return
    }
    const response = await merchantApi.deliver(
      intent.body as unknown as ShipInput,
      intent.idempotencyKey,
      { sessionId: snapshot.token },
    )
    if (!context.isCurrent(snapshot)) return
    clearMerchantWriteIntent('order-delivery', response.orderId, intent.operationId)
    pendingWrites.value = { ...pendingWrites.value, [response.orderId]: null }
    detail.value = response
    notice.value = `订单 ${response.orderId} 已更新为${orderStatusLabel(response.status)}。`
    trackingNumber.value = ''
    await load()
  } catch (caught) {
    if (!context.isCurrent(snapshot)) return
    const apiError = caught instanceof ApiError ? caught : undefined
    if (apiError?.status === 409 || apiError?.details.operationState === 'REJECTED') {
      clearMerchantWriteIntent('order-delivery', currentDetail.orderId, intent.operationId)
      pendingWrites.value = { ...pendingWrites.value, [currentDetail.orderId]: null }
      if (apiError.status === 403) await context.refreshPermissions(snapshot)
      if (!context.isCurrent(snapshot)) return
      await load()
      if (context.isCurrent(snapshot)) {
        actionError.value = `${errorMessage(caught)} 已刷新订单；不会自动重复发货，请核对运单和订单状态。`
      }
      return
    }
    pendingWrites.value = { ...pendingWrites.value, [currentDetail.orderId]: intent }
    actionError.value = `${errorMessage(caught)} 本次发货已保留，可用同一请求恢复。`
  } finally {
    if (context.isCurrent(snapshot)) saving.value = false
  }
}

function validTrackingPattern(carrier: MerchantCarrier, value: string) {
  try {
    return new RegExp(carrier.trackingPattern).test(value)
  } catch {
    return false
  }
}

async function deliver() {
  const row = detail.value
  const carrier = carriers.value.find((item) => item.carrierCode === carrierCode.value)
  const number = trackingNumber.value.trim()
  if (!row || saving.value) return
  if (row.status !== 2 || !row.availableActions.includes('SHIP')) {
    actionError.value = '服务端没有授权当前订单发货，或订单已不在待发货状态。'
    return
  }
  if (!carrier) {
    actionError.value = '请选择有效承运商。'
    return
  }
  if (number.length < 8 || number.length > 80 || !validTrackingPattern(carrier, number)) {
    actionError.value = '运单号不符合承运商提供的格式提示，请核对后重试。'
    return
  }
  const snapshot = context.capture()
  if (!(await checkShipPermission(snapshot))) {
    if (context.isCurrent(snapshot))
      actionError.value = '当前会话没有发货权限，或权限信息尚未取得。'
    return
  }
  if (!context.isCurrent(snapshot)) return
  const body: ShipInput = {
    orderId: row.orderId,
    carrierCode: carrier.carrierCode,
    trackingNumber: number,
    version: row.version,
  }
  const intent = makeIntent(body, snapshot.token)
  pendingWrites.value = { ...pendingWrites.value, [row.orderId]: intent }
  await applyDelivery(intent, true)
}

async function recoverDelivery() {
  const row = detail.value
  if (!row) return
  const snapshot = context.capture()
  const intent = readMerchantWriteIntent('order-delivery', row.orderId, snapshot.token)
  if (!intent) {
    pendingWrites.value = { ...pendingWrites.value, [row.orderId]: null }
    return
  }
  await applyDelivery(intent, false, true)
}

function exportCurrentPage() {
  if (!context.can('order:read') || !result.value) return
  downloadCsv(
    '订单-当前页.csv',
    ['订单号', '状态', '商品件数', '金额口径', '金额（元）', '下单时间（北京时间）'],
    result.value.list.map((row) => [
      row.orderId,
      orderStatusLabel(row.status),
      row.totalNum,
      row.status === 1
        ? row.payableFee === null
          ? '应付不可用'
          : '应付'
        : row.actualTotal === null
          ? '实付不可用'
          : '实付',
      row.status === 1
        ? row.payableFee === null
          ? ''
          : formatCnyFee(row.payableFee)
        : row.actualTotal === null
          ? ''
          : formatCnyFee(row.actualTotal),
      formatChinaTime(row.createTime),
    ]),
  )
}

watch(
  () => route.fullPath,
  () => {
    syncFromUrl()
    void load()
  },
  { immediate: true },
)
watch(context.sessionId, () => {
  result.value = null
  detail.value = null
  carriers.value = []
  carrierCode.value = ''
  trackingNumber.value = ''
  carrierError.value = ''
  saving.value = false
  pendingWrites.value = {}
  actionError.value = ''
  notice.value = ''
  recipientPhone.value = ''
  recipientName.value = ''
  recipientNameFilter.value = ''
  recipientPhoneMatch.value = 'CONTAINS'
  phoneFilter.value = {}
  activeDateRange.value = ''
  filterError.value = ''
  void load()
})
watch(context.permissionSession, (permission) => {
  if (!permission) return
  if (!permission.permissions.includes('order:read')) {
    blockReadPermission()
    return
  }
  if (permission.tenantId === '0') return
  if (detail.value && detail.value.shopId !== permission.tenantId) blockForeignShop()
  if (result.value?.list.some((row) => row.shopId !== permission.tenantId)) blockForeignShop()
  void focusShippingForm(context.capture())
})
onBeforeUnmount(() => {
  mounted = false
  controller?.abort()
})
</script>

<template>
  <section class="merchant-resource">
    <div class="admin-page-heading">
      <div>
        <h1>订单管理</h1>
        <p class="muted">仅显示本店订单。下单时间按北京时间筛选。</p>
      </div>
      <RouterLink v-if="orderId" class="button" to="/orders">返回订单列表</RouterLink>
      <button
        v-else
        class="button"
        :disabled="!context.can('order:read') || !result"
        @click="exportCurrentPage"
      >
        导出当前页
      </button>
    </div>
    <p v-if="permissionError" class="merchant-warning" role="status">
      权限信息暂不可用，发货已关闭：{{ permissionError }}
      <button
        class="text-button"
        :disabled="permissionLoading"
        @click="context.refreshPermissions()"
      >
        重试授权
      </button>
    </p>
    <p v-else-if="!context.can('order:read')" class="merchant-warning" role="status">
      当前会话未取得订单读取权限。
    </p>

    <template v-if="orderId">
      <PageState v-if="loading" title="正在读取订单详情" message="请稍候。" />
      <PageState
        v-else-if="error"
        title="订单详情暂时无法加载"
        :message="error"
        error
        @retry="load"
      />
      <article v-else-if="detail" class="admin-surface merchant-detail">
        <div class="merchant-detail-heading">
          <div>
            <h2>订单 {{ detail.orderId }}</h2>
            <p class="muted">{{ detail.shopName }} · 版本 {{ detail.version }}</p>
          </div>
          <span class="merchant-status">{{ orderStatusLabel(detail.status) }}</span>
        </div>
        <dl class="merchant-facts">
          <div>
            <dt>商品金额</dt>
            <dd>
              {{
                detailGoodsAmount === null ? '商品金额暂不可用' : formatCnyFee(detailGoodsAmount)
              }}
            </dd>
          </div>
          <div>
            <dt>{{ detail.status === 1 ? '应付金额' : '实付金额' }}</dt>
            <dd>{{ amountFor(detail) }}</dd>
          </div>
          <div>
            <dt>下单时间</dt>
            <dd>{{ formatChinaTime(detail.createTime) }}</dd>
          </div>
          <div>
            <dt>付款时间</dt>
            <dd>{{ formatChinaTime(detail.payTime) }}</dd>
          </div>
          <div>
            <dt>发货时间</dt>
            <dd>{{ formatChinaTime(detail.deliveryTime) }}</dd>
          </div>
          <div>
            <dt>支付组</dt>
            <dd>{{ detail.paymentGroupId || '—' }}</dd>
          </div>
        </dl>
        <p
          v-if="detail.status === 1 && detail.payableFee === null"
          class="merchant-warning"
          role="status"
        >
          当前订单投影没有权威应付金额字段；商品总额不会作为应付金额显示。
        </p>
        <p
          v-else-if="detail.actualTotal === null && detail.status !== 1"
          class="merchant-warning"
          role="status"
        >
          {{ detail.actualTotalUnavailableReason || '当前订单没有可核验的实付分摊。' }}
        </p>
        <p v-if="detail.unavailableReasons.fees" class="muted">
          费用分项暂不可用：{{ detail.unavailableReasons.fees }}
        </p>
        <section class="merchant-detail-section">
          <h3>商品明细</h3>
          <div v-for="item in detail.orderItems" :key="item.orderItemId" class="merchant-sku-row">
            <strong>{{ item.spuName }}</strong><span>{{ item.skuName }}</span
            ><span>数量 {{ item.count }}</span> <span>下单单价 {{ formatCnyFee(item.price) }}</span
            ><span>商品金额 {{ formatCnyFee(item.spuTotalAmount) }}</span>
          </div>
        </section>
        <section class="merchant-detail-section">
          <h3>收货地址快照</h3>
          <template v-if="detail.orderAddr">
            <p>{{ detail.orderAddr.consignee }} · {{ detail.orderAddr.mobile }}</p>
            <p>
              {{ detail.orderAddr.province }}{{ detail.orderAddr.city }}{{ detail.orderAddr.area
              }}{{ detail.orderAddr.addr }}
            </p>
          </template>
          <p v-else class="muted">服务端未返回订单地址快照。</p>
        </section>
        <MerchantOrderDetailNotes
          v-if="context.can('order:read')"
          :key="detail.orderId"
          :context="context"
          :order-id="detail.orderId"
          :buyer-message="detail.remarks"
          :logistics="detail.logistics"
        />
        <div v-if="pendingForDetail" class="merchant-recovery" role="status">
          发货结果尚未确认。恢复会重复完全相同的请求，并沿用原版本与幂等键。
          <button class="button" :disabled="saving" @click="recoverDelivery">恢复本次发货</button>
        </div>
        <OrderInvoicePanel
          v-if="context.can('invoice:process')"
          :order-id="detail.orderId"
          merchant
        />
        <section v-if="detail.status === 2" class="merchant-action-form">
          <h3>发货</h3>
          <p v-if="!shipAllowedByServer" class="merchant-warning" role="status">
            服务端当前没有返回 SHIP 允许动作；按 v1 契约保持发货关闭。
          </p>
          <p
            v-if="context.can('order:ship') && !carriers.length && carrierError"
            class="field-error"
            role="alert"
          >
            承运商列表不可用：{{ carrierError }}
          </p>
          <label
            >承运商<select
              v-model="carrierCode"
              :disabled="!shipAllowedByServer || !context.can('order:ship') || !carriers.length"
            >
              <option value="">请选择</option>
              <option
                v-for="carrier in carriers"
                :key="carrier.carrierCode"
                :value="carrier.carrierCode"
              >
                {{ carrier.name }}
              </option>
            </select></label
          >
          <label
            >运单号<input
              ref="shipTrackingInput"
              v-model="trackingNumber"
              maxlength="80"
              autocomplete="off"
              :disabled="!shipAllowedByServer || !context.can('order:ship')"
          /></label>
          <button class="button primary" :disabled="!canShip || saving" @click="deliver">
            {{ saving ? '正在发货…' : '确认发货' }}
          </button>
          <span v-if="!context.can('order:ship')" class="muted">需要 order:ship 授权</span>
        </section>
        <p v-if="notice" class="inline-notice" role="status">{{ notice }}</p>
        <p v-if="actionError" class="field-error" role="alert">{{ actionError }}</p>
      </article>
    </template>

    <template v-else>
      <form class="admin-filter merchant-filter" @submit.prevent="submitFilters">
        <label
          >关键词<input v-model="keyword" maxlength="100" placeholder="订单号或商品信息"
        /></label>
        <label>
          收件人姓名
          <input v-model.trim="recipientName" maxlength="80" autocomplete="off" />
        </label>
        <label>
          收件人手机号
          <input
            v-model.trim="recipientPhone"
            inputmode="numeric"
            pattern="[0-9]{1,20}"
            maxlength="20"
          />
        </label>
        <label>
          手机号匹配方式
          <select v-model="recipientPhoneMatch">
            <option value="CONTAINS">包含</option>
            <option value="EXACT">精确</option>
          </select>
        </label>
        <label
          >状态<select v-model="status">
            <option value="">全部</option>
            <option value="1">待付款</option>
            <option value="2">待发货</option>
            <option value="3">待收货</option>
            <option value="5">已完成</option>
            <option value="6">已关闭</option>
          </select></label
        >
        <label
          >下单开始日期<input
            v-model="startsOn"
            type="date"
            min="1900-01-01"
            max="9999-12-31"
            @input="clearActiveDateRange"
        /></label>
        <label
          >下单结束日期<input
            v-model="endsOn"
            type="date"
            min="1900-01-01"
            max="9999-12-31"
            @input="clearActiveDateRange"
        /></label>
        <div class="merchant-date-shortcuts" role="group" aria-label="北京时间快捷时间范围">
          <span class="muted">北京时间</span>
          <button
            type="button"
            class="button"
            :aria-pressed="activeDateRange === 'today'"
            @click="applyDateShortcut('today')"
          >
            今日
          </button>
          <button
            type="button"
            class="button"
            :aria-pressed="activeDateRange === 'yesterday'"
            @click="applyDateShortcut('yesterday')"
          >
            昨日
          </button>
          <button
            type="button"
            class="button"
            :aria-pressed="activeDateRange === 'last7'"
            @click="applyDateShortcut('last7')"
          >
            近7天
          </button>
          <button
            type="button"
            class="button"
            :aria-pressed="activeDateRange === 'last30'"
            @click="applyDateShortcut('last30')"
          >
            近30天
          </button>
        </div>
        <button class="button primary">查询</button
        ><button type="button" class="button" @click="clearFilters">重置</button>
      </form>
      <p v-if="filterError" class="field-error" role="alert">{{ filterError }}</p>
      <PageState v-if="loading" title="正在读取订单" message="请稍候。" />
      <PageState
        v-else-if="error"
        title="订单列表暂时无法加载"
        :message="error"
        error
        @retry="load"
      />
      <div
        v-else-if="result && !result.list.length"
        class="admin-surface empty-state"
        role="status"
      >
        暂无符合条件的订单。
      </div>
      <div v-else-if="result" class="admin-surface">
        <div class="merchant-table-wrap">
          <table class="data-table merchant-table">
            <thead>
              <tr>
                <th>订单号</th>
                <th>商品摘要</th>
                <th>收件人</th>
                <th>件数</th>
                <th>状态</th>
                <th>金额</th>
                <th>下单时间</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in result.list" :key="row.orderId">
                <td data-label="订单号">
                  <RouterLink class="desk-order-link" :to="'/orders/' + row.orderId">{{
                    row.orderId
                  }}</RouterLink>
                </td>
                <td data-label="商品摘要">
                  <div
                    v-for="item in row.orderItems"
                    :key="item.orderItemId"
                    class="merchant-order-item"
                  >
                    <ProductImage :src="item.pic || undefined" :alt="item.spuName || '订单商品'" />
                    <span class="merchant-order-item__copy">
                      <strong>{{ item.spuName }}</strong>
                      <small
                        >{{ item.skuName }} · 数量 {{ item.count }} · 成交单价
                        {{ formatCnyFee(item.price) }}</small
                      >
                    </span>
                  </div>
                </td>
                <td data-label="收件人">
                  <span v-if="row.recipientName" class="merchant-recipient-name">{{
                    row.recipientName
                  }}</span>
                  <span v-if="row.recipientPhone" class="merchant-recipient-phone">{{
                    row.recipientPhone
                  }}</span>
                  <span v-if="!row.recipientName && !row.recipientPhone" class="muted"
                    >收件信息暂不可用</span
                  >
                </td>
                <td data-label="件数">{{ row.totalNum }}</td>
                <td data-label="状态">{{ orderStatusLabel(row.status) }}</td>
                <td data-label="金额">{{ amountFor(row) }}</td>
                <td data-label="下单时间">{{ formatChinaTime(row.createTime) }}</td>
                <td data-label="操作" class="row-actions">
                  <RouterLink :to="`/orders/${row.orderId}`">查看详情</RouterLink>
                  <RouterLink
                    v-if="
                      row.status === 2 &&
                      row.availableActions.includes('SHIP') &&
                      context.can('order:ship')
                    "
                    :to="{ path: `/orders/${row.orderId}`, query: { action: 'ship' } }"
                    class="merchant-quick-ship"
                    >发货</RouterLink
                  >
                  <span v-if="pendingWrites[row.orderId]" class="muted">发货结果待核验</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <div class="table-pagination merchant-pagination">
          <label
            >每页<select :value="pageSize" @change="changePageSize">
              <option>10</option>
              <option>20</option>
              <option>50</option>
            </select></label
          >
          <span
            >共 {{ result.total }} 项 · 第 {{ result.pageNum }} /
            {{ Math.max(result.pages, 1) }} 页</span
          >
          <button class="button" :disabled="page <= 1" @click="changePage(page - 1)">上一页</button>
          <button class="button" :disabled="page >= pages" @click="changePage(page + 1)">
            下一页
          </button>
        </div>
      </div>
    </template>
  </section>
</template>

<style scoped>
.merchant-date-shortcuts {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.5rem;
}

.merchant-date-shortcuts button[aria-pressed='true'] {
  border-color: var(--admin-accent, #2457d6);
  color: var(--admin-accent, #2457d6);
}

.merchant-order-item {
  display: flex;
  align-items: center;
  gap: 0.65rem;
  min-width: 13rem;
  margin: 0.35rem 0;
}

.merchant-order-item :deep(.product-image) {
  flex: 0 0 2.75rem;
  width: 2.75rem;
  height: 2.75rem;
}

.merchant-order-item :deep(.product-image img),
.merchant-order-item :deep(.image-fallback) {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.merchant-order-item__copy {
  display: grid;
  gap: 0.2rem;
}

.merchant-order-item__copy small {
  color: var(--muted, #667085);
}

.merchant-quick-ship {
  font-weight: 700;
}

.merchant-recipient-name,
.merchant-recipient-phone {
  display: block;
}
</style>
