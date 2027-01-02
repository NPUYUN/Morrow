<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { ApiError, errorMessage, operationState } from '../api/client'
import {
  forgetRecoverableUpload,
  recoverableUploads,
  refreshFileStatus,
  uploadFile,
  type FileScene,
  type FileInfo,
} from '../api/files'
import { tradeApi, type Order, type OrderDetail, type OrderItem } from '../api/trade'
import RefundStatusPanel from '../components/RefundStatusPanel.vue'
import {
  canApplyAftersaleItem,
  serviceApi,
  type Aftersale,
  type AftersaleApply,
  type AftersaleEligibility,
  type Logistics,
  type LogisticsCarrier,
  type PickupResult,
  type ReviewAppend,
  type ReviewCreate,
  type ReviewMine,
  type ServicePage,
} from '../api/services'
import {
  Truck,
  Refund,
  StarFilled,
  Clock,
  CircleCheck,
  RefreshLeft,
  Warning,
} from '../consumer/icons'
import PageState from '../components/PageState.vue'
import ReviewEditForm from '../components/ReviewEditForm.vue'
import ReviewContentCheck from '../components/ReviewContentCheck.vue'
const editingReview = ref('')
import ProductImage from '../components/ProductImage.vue'
import { displayTime, orderStatus } from '../lib/trade'
import { money, toCents } from '../lib/money'
import {
  beginServiceIntent,
  readServiceIntent,
  serviceIntentScope,
  updateServiceIntent,
  type ServiceIntent,
} from '../lib/service-intents'
import { siteStorageKey } from '../lib/site'
import { readSessionId } from '../lib/session-credentials'
import { publicCommerceApi } from '../api/public-commerce'
import type { Address } from '../api/trade'

const route = useRoute()
const router = useRouter()
const kind = computed(() => String(route.name || ''))
const listPage = computed(() => {
  const value = Number(route.query.page || 1)
  return Number.isSafeInteger(value) && value > 0 ? value : 1
})
const loading = ref(true)
const error = ref('')
const notice = ref('')
const busy = ref(false)
const order = ref<OrderDetail | null>(null)
const eligibility = ref<AftersaleEligibility | null>(null)
const aftersalesPage = ref<ServicePage<Aftersale> | null>(null)
const aftersale = ref<Aftersale | null>(null)
const logistics = ref<Logistics | null>(null)
const carriers = ref<LogisticsCarrier[]>([])
const reviewsPage = ref<ServicePage<ReviewMine> | null>(null)
const appendReview = ref<ReviewMine | null>(null)
const orderIdsByItem = ref<Record<string, string>>({})
const associationWarning = ref('')
const currentList = computed(() =>
  kind.value === 'my-reviews' ? reviewsPage.value : aftersalesPage.value,
)
const pageVersion = ref(0)
const issueType = ref<AftersaleApply['type']>('REFUND_ONLY')
const reasonCode = ref<AftersaleApply['reasonCode']>('QUALITY')
const itemId = ref('')
const requestedRefundItemUnavailable = ref(false)
const requestedRefundItemMessage = ref('')
const quantity = ref('1')
const refundAmount = ref('')
const description = ref('')
const rating = ref(5)
const logisticsRating = ref<number | ''>('')
const serviceRating = ref<number | ''>('')
const anonymous = ref(false)
const content = ref('')
const returnCarrier = ref('')
const returnTracking = ref('')
const pickupChoices = ref<Awaited<ReturnType<typeof serviceApi.pickupSlots>>>([])
const pickupAddresses = ref<Address[]>([])
const pickupAddress = ref('')
const pickupSlot = ref('')
const pickupOpen = ref(false)
const pickupBooking = ref<PickupResult | null>(null)
type PickupBody = Parameters<typeof serviceApi.pickup>[1]
const pickupPending = ref<ServiceIntent<PickupBody> | null>(null)
const platformReason = ref('')
watch(
  () => [route.fullPath, readSessionId()],
  () => {
    pickupOpen.value = false
    pickupChoices.value = []
    pickupAddresses.value = []
    platformReason.value = ''
  },
)

async function openPickup() {
  const current = aftersale.value
  if (!current?.availableActions.includes('BOOK_PICKUP') || busy.value) return
  const owner = readSessionId()
  busy.value = true
  notice.value = ''
  try {
    const [slots, addresses] = await Promise.all([
      serviceApi.pickupSlots(current.aftersaleId),
      publicCommerceApi.addresses(),
    ])
    if (readSessionId() !== owner || aftersale.value?.aftersaleId !== current.aftersaleId) return
    pickupChoices.value = slots.filter((slot) => slot.available)
    pickupAddresses.value = addresses.filter((address) => !address.unavailableReason)
    pickupOpen.value = true
  } catch (reason) {
    if (readSessionId() === owner) notice.value = errorMessage(reason)
  } finally {
    if (readSessionId() === owner) busy.value = false
  }
}
async function bookPickup() {
  const owner = readSessionId()
  const current = aftersale.value
  if (
    !current?.availableActions.includes('BOOK_PICKUP') ||
    !pickupChoices.value.some((entry) => entry.timeSlotId === pickupSlot.value) ||
    !pickupAddresses.value.some((entry) => entry.addrId === pickupAddress.value)
  )
    return
  const body = {
    addressId: pickupAddress.value,
    timeSlotId: pickupSlot.value,
    version: current.version,
  }
  const result = await runWrite(`aftersale-pickup.${current.aftersaleId}`, body, (data, key) =>
    serviceApi.pickup(current.aftersaleId, data, key),
  )
  if (result) {
    pickupBooking.value = result
    pickupOpen.value = false
    await load()
  } else if (readSessionId() === owner && aftersale.value?.aftersaleId === current.aftersaleId) {
    const scope = await serviceIntentScope(`aftersale-pickup.${current.aftersaleId}`)
    if (readSessionId() === owner) pickupPending.value = readServiceIntent<PickupBody>(scope)
  }
}
async function retryPickup() {
  const current = aftersale.value,
    pending = pickupPending.value
  if (!current || !pending) return
  const result = await runWrite(
    `aftersale-pickup.${current.aftersaleId}`,
    pending.body,
    (data, key) => serviceApi.pickup(current.aftersaleId, data, key),
  )
  if (result) await load()
}
async function requestPlatform() {
  const current = aftersale.value
  if (!current?.availableActions.includes('REQUEST_PLATFORM') || !platformReason.value.trim())
    return
  const body = { reason: platformReason.value.trim(), version: current.version }
  const result = await runWrite(`aftersale-platform.${current.aftersaleId}`, body, (data, key) =>
    serviceApi.platformReview(current.aftersaleId, data, key),
  )
  if (result) aftersale.value = result
}
type UploadedFile = {
  fileId: string
  name: string
  status: FileInfo['status'] | 'UNKNOWN'
  scene: FileScene
  context: string
}
const uploaded = ref<UploadedFile[]>([])
const refreshingFileIds = ref<string[]>([])
const uploading = ref(false)
const uploadFailed = ref(false)
function removeFailedUpload() {
  uploadFailed.value = false
  notice.value = '未上传的附件已移除。'
}
const pendingAftersaleRecovery = ref(false)
const pendingReviewRecovery = ref(false)
let mounted = true

const isAppend = computed(() => kind.value === 'review' && Boolean(route.query.append))
const refundableItems = computed(() =>
  (eligibility.value?.items || []).filter(canApplyAftersaleItem),
)
const selectedRefundItem = computed(() =>
  refundableItems.value.find((item) => item.orderItemId === itemId.value),
)
const reviewableItems = computed(() =>
  (order.value?.orderItems || []).filter(
    (item) => order.value?.availableActions.includes('REVIEW') && item.reviewable === true,
  ),
)
const selectedItem = computed(
  () => order.value?.orderItems.find((item) => item.orderItemId === itemId.value) || null,
)
const detailItemById = computed(
  () => new Map((order.value?.orderItems || []).map((item) => [item.orderItemId, item])),
)
const activeUploadContext = computed(() => {
  if (kind.value === 'refund-apply' && order.value)
    return aftersaleUploadContext(order.value.orderId)
  if (kind.value === 'review' && isAppend.value && appendReview.value)
    return appendUploadContext(appendReview.value.reviewId)
  if (kind.value === 'review' && order.value && itemId.value)
    return reviewUploadContext(order.value.orderId, itemId.value)
  return ''
})
const activeUploads = computed(() =>
  uploaded.value.filter((file) => file.context === activeUploadContext.value),
)

function aftersaleUploadContext(orderId: string) {
  return `aftersale:${orderId}`
}

function appendUploadContext(reviewId: string) {
  return `review-append:${reviewId}`
}

function reviewUploadContext(orderId: string, orderItemId: string) {
  return `review-main:${orderId}:${orderItemId}`
}

function uploadContext(scene: FileScene) {
  if (scene === 'AFTERSALE' && order.value) return aftersaleUploadContext(order.value.orderId)
  if (scene === 'REVIEW' && isAppend.value && appendReview.value)
    return appendUploadContext(appendReview.value.reviewId)
  if (scene === 'REVIEW' && order.value && itemId.value)
    return reviewUploadContext(order.value.orderId, itemId.value)
  return ''
}

function idempotencyState(errorValue: unknown) {
  return operationState(errorValue) || 'UNKNOWN'
}

async function runWrite<TBody, TResult>(
  scopeBase: string,
  body: TBody,
  call: (data: TBody, key: string) => Promise<TResult>,
): Promise<TResult | null> {
  if (busy.value) return null
  const accessToken = readSessionId() || ''
  const viewVersion = pageVersion.value
  const scope = await serviceIntentScope(scopeBase)
  if (!isCurrentLoad(viewVersion, accessToken)) return null
  if (readSessionId() !== accessToken) throw new Error('登录账号已变化，请重新加载页面。')
  const pending = readServiceIntent<TBody>(scope)
  if (pending && JSON.stringify(pending.body) !== JSON.stringify(body)) {
    notice.value = '上次请求结果尚未确认；请恢复原内容，不要改动后重复提交。'
    return null
  }
  const intent = pending || beginServiceIntent(scope, body)
  busy.value = true
  notice.value = ''
  try {
    const result = await call(intent.body, intent.key)
    if (readSessionId() !== accessToken) return null
    updateServiceIntent(scope, intent, 'COMPLETED')
    if (!isCurrentLoad(viewVersion, accessToken)) return null
    return result
  } catch (caught) {
    if (readSessionId() !== accessToken) return null
    const state = idempotencyState(caught)
    updateServiceIntent(scope, intent, state)
    if (!isCurrentLoad(viewVersion, accessToken)) return null
    const apiError = caught instanceof ApiError ? caught : null
    notice.value =
      state === 'UNKNOWN' || state === 'PROCESSING'
        ? '结果尚未确认。原请求已保留；再次提交会沿用同一内容和幂等键。'
        : errorMessage(apiError || caught)
    if (apiError?.status === 403) notice.value = `${notice.value} 当前账号没有执行此操作的权限。`
    return null
  } finally {
    if (isCurrentLoad(viewVersion, accessToken)) busy.value = false
  }
}

async function loadOrder(id: string) {
  if (!/^[1-9]\d{0,18}$/.test(id)) throw new Error('订单编号格式无效。')
  const value = await tradeApi.order(id)
  if (value.orderId !== id) throw new Error('服务端返回的订单与当前地址不一致。')
  return value
}

function isCurrentLoad(version: number, token: string) {
  return mounted && version === pageVersion.value && readSessionId() === token
}

async function loadReviewOrderAssociations(list: ReviewMine[], version: number, token: string) {
  const wanted = new Set(list.map((item) => item.orderItemId))
  if (!wanted.size) return
  const first = await tradeApi.orders({ pageNum: 1, pageSize: 100 })
  if (!isCurrentLoad(version, token)) return
  const map: Record<string, string> = {}
  const collect = (orders: Order[]) => {
    for (const current of orders)
      for (const item of current.orderItems || [])
        if (wanted.has(item.orderItemId)) map[item.orderItemId] = current.orderId
  }
  collect(first.list || [])
  const lastPage = Math.max(1, Math.min(first.pages || 0, 10))
  for (let pageNum = 2; pageNum <= lastPage && Object.keys(map).length < wanted.size; pageNum++) {
    const next = await tradeApi.orders({ pageNum, pageSize: 100 })
    if (!isCurrentLoad(version, token)) return
    collect(next.list || [])
  }
  if (!isCurrentLoad(version, token)) return
  orderIdsByItem.value = map
  if ([...wanted].some((id) => !map[id]))
    associationWarning.value = '部分历史评价没有匹配到订单行，已隐藏无法验证的订单链接。'
}

async function restoreFiles(
  ids: string[],
  version: number,
  token: string,
  scene: FileScene,
  context: string,
) {
  if (!ids.length || !context) return
  const states = await Promise.all(
    ids.map(async (fileId) => {
      try {
        return await refreshFileStatus(fileId, token)
      } catch {
        return { fileId, status: 'UNKNOWN' as const }
      }
    }),
  )
  if (!isCurrentLoad(version, token)) return
  const restored = states.map((file) => ({
    fileId: file.fileId,
    name: `文件 ${file.fileId}`,
    status: file.status,
    scene,
    context,
  }))
  uploaded.value = [...uploaded.value.filter((file) => file.context !== context), ...restored]
}

async function restorePendingUploads(
  scene: FileScene,
  context: string,
  version: number,
  token: string,
) {
  if (!context) return
  try {
    const pending = await recoverableUploads(scene, context)
    if (!isCurrentLoad(version, token)) return
    if (!pending.length) return
    const cached: UploadedFile[] = pending.map((file) => ({ ...file, scene, context }))
    uploaded.value = [...uploaded.value.filter((file) => file.context !== context), ...cached]

    const states = await Promise.all(
      pending.map(async (file) => {
        try {
          return await refreshFileStatus(file.fileId, token)
        } catch {
          return { fileId: file.fileId, status: 'UNKNOWN' as const }
        }
      }),
    )
    if (!isCurrentLoad(version, token)) return
    const refreshed: UploadedFile[] = states.map((file) => ({
      fileId: file.fileId,
      name: pending.find((row) => row.fileId === file.fileId)?.name || `文件 ${file.fileId}`,
      status: file.status,
      scene,
      context,
    }))
    uploaded.value = [...uploaded.value.filter((file) => file.context !== context), ...refreshed]
    for (const file of refreshed) {
      if (file.status === 'READY') forgetRecoverableUpload(file.fileId, context)
    }
    if (refreshed.some((file) => file.status === 'UNKNOWN'))
      notice.value = '部分文件状态暂未确认；可按文件编号刷新，确认 READY 前不能提交。'
  } catch (caught) {
    if (isCurrentLoad(version, token)) notice.value = errorMessage(caught)
  }
}

async function refreshUploadedFile(fileId: string, context: string) {
  if (refreshingFileIds.value.includes(fileId)) return
  const version = pageVersion.value
  const token = readSessionId() || ''
  refreshingFileIds.value = [...refreshingFileIds.value, fileId]
  try {
    const file = await refreshFileStatus(fileId, token)
    if (!isCurrentLoad(version, token) || activeUploadContext.value !== context) return
    uploaded.value = uploaded.value.map((row) =>
      row.fileId === fileId && row.context === context ? { ...row, status: file.status } : row,
    )
    if (file.status === 'READY') forgetRecoverableUpload(fileId, context)
    notice.value =
      file.status === 'PROCESSING'
        ? '文件仍在安全检查，当前不能提交；稍后可继续刷新。'
        : file.status === 'READY'
          ? '文件已通过安全检查，可以提交。'
          : file.status === 'REJECTED'
            ? '文件未通过验证，请移除后重新选择。'
            : ''
  } catch (caught) {
    if (isCurrentLoad(version, token) && activeUploadContext.value === context)
      notice.value = errorMessage(caught)
  } finally {
    if (isCurrentLoad(version, token))
      refreshingFileIds.value = refreshingFileIds.value.filter((id) => id !== fileId)
  }
}

async function findMyReview(id: string, version: number, token: string) {
  let page = await serviceApi.reviews(1, 100)
  for (let pageNum = 1; isCurrentLoad(version, token); pageNum++) {
    const found = page.list.find((review) => review.reviewId === id)
    if (found) return found
    if (pageNum >= page.pages || !page.list.length) return null
    page = await serviceApi.reviews(pageNum + 1, 100)
  }
  return null
}

async function load() {
  const version = ++pageVersion.value
  const token = readSessionId() || ''
  loading.value = true
  error.value = ''
  notice.value = ''
  order.value = null
  eligibility.value = null
  aftersale.value = null
  pickupBooking.value = null
  pickupPending.value = null
  logistics.value = null
  reviewsPage.value = null
  appendReview.value = null
  orderIdsByItem.value = {}
  uploaded.value = []
  refreshingFileIds.value = []
  uploadFailed.value = false
  uploading.value = false
  content.value = ''
  rating.value = 5
  logisticsRating.value = ''
  serviceRating.value = ''
  anonymous.value = false
  busy.value = false
  associationWarning.value = ''
  pendingAftersaleRecovery.value = false
  pendingReviewRecovery.value = false
  requestedRefundItemUnavailable.value = false
  requestedRefundItemMessage.value = ''
  try {
    if (kind.value === 'aftersales') {
      aftersalesPage.value = await serviceApi.aftersales(listPage.value)
      if (!isCurrentLoad(version, token)) return
    } else if (kind.value === 'refund-apply' || kind.value === 'review') {
      const loadedOrder = await loadOrder(String(route.params.id))
      if (!isCurrentLoad(version, token)) return
      order.value = loadedOrder
      if (kind.value === 'refund-apply') {
        const orderId = order.value.orderId
        const pending = readServiceIntent<AftersaleApply>(
          await serviceIntentScope(`aftersale-apply.${orderId}`),
        )
        if (!isCurrentLoad(version, token)) return
        if (pending) {
          pendingAftersaleRecovery.value = true
          const saved = pending.body
          issueType.value = saved.type
          reasonCode.value = saved.reasonCode
          description.value = saved.description
          const savedLine = saved.items[0]
          if (savedLine) {
            itemId.value = savedLine.orderItemId
            quantity.value = String(savedLine.quantity)
            refundAmount.value = (savedLine.refundGoodsFee / 100).toFixed(2)
          }
          await restoreFiles(
            saved.evidenceFileIds,
            version,
            token,
            'AFTERSALE',
            aftersaleUploadContext(orderId),
          )
        } else {
          const available = await serviceApi.eligibility(orderId)
          if (!isCurrentLoad(version, token)) return
          if (available.orderId !== orderId) throw new Error('售后资格与当前订单不一致，请重试。')
          const unmatched = new Set(loadedOrder.orderItems.map((item) => item.orderItemId))
          if (available.items.some((item) => !unmatched.delete(item.orderItemId)))
            throw new Error('售后资格明细重复或与当前订单不一致，请刷新后重试。')
          eligibility.value = available
          issueType.value = 'REFUND_ONLY'
          reasonCode.value = 'QUALITY'
          description.value = ''
          const requestedQuery = route.query.item
          const hasRequestedItem = requestedQuery !== undefined
          const requestedId =
            typeof requestedQuery === 'string' && requestedQuery.trim() ? requestedQuery.trim() : ''
          const requested = refundableItems.value.find((item) => item.orderItemId === requestedId)
          if (hasRequestedItem && !requested) {
            requestedRefundItemUnavailable.value = true
            itemId.value = requestedId || '__invalid_requested_item__'
            quantity.value = '1'
            refundAmount.value = ''
            const orderItem = order.value.orderItems.find(
              (item) => item.orderItemId === requestedId,
            )
            const eligibilityItem = available.items.find((item) => item.orderItemId === requestedId)
            requestedRefundItemMessage.value = orderItem
              ? `${orderItem.spuName}当前不可申请售后。${eligibilityItem?.unavailableReason || '请在申请明细中主动选择其他可申请商品，或返回订单刷新资格。'}`
              : '链接指定的订单明细与当前订单不匹配。请返回订单详情选择有效明细。'
          } else {
            setRefundItem(requested?.orderItemId || refundableItems.value[0]?.orderItemId || '')
          }
        }
        await restorePendingUploads('AFTERSALE', aftersaleUploadContext(orderId), version, token)
      } else if (isAppend.value) {
        const review = await findMyReview(String(route.query.append), version, token)
        if (!isCurrentLoad(version, token)) return
        appendReview.value = review
        if (!appendReview.value || !detailItemById.value.has(appendReview.value.orderItemId))
          throw new Error('该追评与当前订单不匹配，无法继续提交。')
        const pending = readServiceIntent<ReviewAppend>(
          await serviceIntentScope(`review-append.${appendReview.value.reviewId}`),
        )
        if (!isCurrentLoad(version, token)) return
        if (!canAppend(appendReview.value) && !pending)
          throw new Error('该评价已追加或已超过追评期限。')
        content.value = pending?.body.content || appendReview.value.appendContent || ''
        if (pending) {
          pendingReviewRecovery.value = true
          await restoreFiles(
            pending.body.imageFileIds,
            version,
            token,
            'REVIEW',
            appendUploadContext(appendReview.value.reviewId),
          )
        }
        await restorePendingUploads(
          'REVIEW',
          appendUploadContext(appendReview.value.reviewId),
          version,
          token,
        )
      } else {
        const requested = String(route.query.item || '')
        const savedSelection =
          sessionStorage.getItem(siteStorageKey(`files.review-selection.${order.value.orderId}`)) ||
          ''
        const preferred = requested || savedSelection
        itemId.value = reviewableItems.value.some((item) => item.orderItemId === preferred)
          ? preferred
          : reviewableItems.value[0]?.orderItemId || ''
        for (const item of order.value.orderItems) {
          const pending = readServiceIntent<ReviewCreate>(
            await serviceIntentScope(`review-create.${item.orderItemId}`),
          )
          if (!isCurrentLoad(version, token)) return
          if (pending) {
            pendingReviewRecovery.value = true
            itemId.value = item.orderItemId
            sessionStorage.setItem(
              siteStorageKey(`files.review-selection.${order.value.orderId}`),
              itemId.value,
            )
            rating.value = pending.body.rating
            logisticsRating.value = pending.body.logisticsRating ?? ''
            serviceRating.value = pending.body.serviceRating ?? ''
            content.value = pending.body.content
            anonymous.value = pending.body.anonymous
            await restoreFiles(
              pending.body.imageFileIds,
              version,
              token,
              'REVIEW',
              reviewUploadContext(order.value.orderId, itemId.value),
            )
            break
          }
        }
        if (itemId.value)
          sessionStorage.setItem(
            siteStorageKey(`files.review-selection.${order.value.orderId}`),
            itemId.value,
          )
        await restorePendingUploads(
          'REVIEW',
          reviewUploadContext(order.value.orderId, itemId.value),
          version,
          token,
        )
      }
    } else if (kind.value === 'refund-detail') {
      aftersale.value = await serviceApi.aftersale(String(route.params.id))
      if (!isCurrentLoad(version, token)) return
      if (aftersale.value.aftersaleId !== String(route.params.id))
        throw new Error('服务端返回的售后记录与当前地址不一致。')
      const pickupId = aftersale.value.aftersaleId
      const pickupScope = await serviceIntentScope(`aftersale-pickup.${pickupId}`)
      if (!isCurrentLoad(version, token)) return
      pickupPending.value = readServiceIntent<PickupBody>(pickupScope) ?? null
      if (aftersale.value.returnInfo?.method === 'PICKUP' || pickupPending.value) {
        try {
          const booking = await serviceApi.pickupResult(pickupId)
          if (!isCurrentLoad(version, token)) return
          pickupBooking.value = booking
          if (booking) {
            const pending = pickupPending.value
            if (pending?.key === booking.requestKey) {
              updateServiceIntent(pickupScope, pending, 'COMPLETED')
              pickupPending.value = null
            }
          }
        } catch (reason) {
          if (isCurrentLoad(version, token)) notice.value = errorMessage(reason)
        }
      }
      try {
        order.value = await loadOrder(aftersale.value.orderId)
      } catch {
        /* the aftersale remains readable without an order projection */
      }
      if (!isCurrentLoad(version, token)) return
      if (aftersale.value.availableActions.includes('SEND_RETURN')) {
        carriers.value = await serviceApi.carriers()
        if (!isCurrentLoad(version, token)) return
        const pending = readServiceIntent<{
          carrierCode: string
          trackingNumber: string
          version: number
        }>(await serviceIntentScope(`aftersale-return.${aftersale.value.aftersaleId}`))
        if (!isCurrentLoad(version, token)) return
        if (pending) {
          returnCarrier.value = pending.body.carrierCode
          returnTracking.value = pending.body.trackingNumber
        }
      }
    } else if (kind.value === 'logistics') {
      const id = String(route.params.id)
      const result = await Promise.allSettled([serviceApi.logistics(id), loadOrder(id)])
      if (!isCurrentLoad(version, token)) return
      if (result[0].status === 'fulfilled') logistics.value = result[0].value
      else throw result[0].reason
      if (result[1].status === 'fulfilled') order.value = result[1].value
    } else if (kind.value === 'my-reviews') {
      reviewsPage.value = await serviceApi.reviews(listPage.value)
      if (!isCurrentLoad(version, token)) return
      try {
        await loadReviewOrderAssociations(reviewsPage.value.list || [], version, token)
      } catch {
        associationWarning.value =
          '订单关联暂时不可用；评价内容仍可查看，但未核实的订单链接已隐藏。'
      }
    }
    if (version !== pageVersion.value) return
  } catch (caught) {
    if (isCurrentLoad(version, token)) error.value = errorMessage(caught)
  } finally {
    if (version === pageVersion.value) {
      if (readSessionId() !== token) {
        order.value = null
        aftersale.value = null
        logistics.value = null
        reviewsPage.value = null
        error.value = '登录账号已变化，请重新加载当前页面。'
      }
      loading.value = false
    }
  }
}

function canAppend(review: ReviewMine) {
  return (
    review.canAppend === true &&
    !review.appendContent?.trim() &&
    !review.appendCreatedAt &&
    Number.isFinite(Date.parse(review.appendDeadline)) &&
    Date.parse(review.appendDeadline) > Date.now()
  )
}

function setRefundItem(id: string, manuallySelected = false) {
  itemId.value = id
  const item = selectedRefundItem.value
  if (manuallySelected && item) {
    requestedRefundItemUnavailable.value = false
    requestedRefundItemMessage.value = ''
    notice.value = ''
  }
  if (item && !item.allowedTypes.includes(issueType.value))
    issueType.value = item.allowedTypes[0] || 'REFUND_ONLY'
  if (item && !item.reasonOptions.some((reason) => reason.code === reasonCode.value))
    reasonCode.value = item.reasonOptions[0]?.code || 'QUALITY'
  refundAmount.value = item?.refundableFee == null ? '' : (item.refundableFee / 100).toFixed(2)
  quantity.value = item?.refundableQuantity ? String(item.refundableQuantity) : '1'
}

async function restoreSelectedReviewFiles() {
  const currentOrder = order.value
  if (!currentOrder || !itemId.value) return
  const token = readSessionId() || ''
  const context = reviewUploadContext(currentOrder.orderId, itemId.value)
  sessionStorage.setItem(
    siteStorageKey(`files.review-selection.${currentOrder.orderId}`),
    itemId.value,
  )
  await restorePendingUploads('REVIEW', context, pageVersion.value, token)
}

async function uploadSelection(event: Event, scene: FileScene) {
  const viewVersion = pageVersion.value
  const token = readSessionId() || ''
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files || [])
  const context = uploadContext(scene)
  if (!context) {
    notice.value = '当前页面没有可关联的订单或评价，请重新加载后再上传。'
    input.value = ''
    return
  }
  if (files.length + activeUploads.value.length > 9) {
    notice.value = '最多上传 9 个文件。'
    input.value = ''
    return
  }
  if (scene === 'AFTERSALE' && files.some((file) => file.size > 10 * 1024 * 1024)) {
    notice.value = '售后凭证仅支持 JPG、PNG、MP4，单个文件不能超过 10 MB。'
    input.value = ''
    return
  }
  uploading.value = true
  uploadFailed.value = false
  notice.value = ''
  uploaded.value = uploaded.value.filter(
    (file) => file.context !== context || file.status !== 'REJECTED',
  )
  try {
    for (const file of files) {
      const result = await uploadFile(file, scene, context)
      if (!isCurrentLoad(viewVersion, token)) return
      if (
        scene === 'AFTERSALE' &&
        !order.value?.orderItems.some((item) => item.orderItemId === itemId.value)
      )
        return
      uploaded.value = [
        ...uploaded.value.filter((row) => row.fileId !== result.fileId || row.context !== context),
        {
          fileId: result.fileId,
          name: file.name,
          status: result.status,
          scene,
          context,
        },
      ]
      if (result.status !== 'READY') {
        notice.value =
          result.status === 'PROCESSING'
            ? '文件正在安全检查，当前不能提交；可直接刷新该文件状态，无需重新上传。'
            : '文件未通过验证，请重新选择。'
      }
    }
    if (uploaded.value.length && uploaded.value.every((file) => file.status === 'READY'))
      notice.value = `已上传 ${uploaded.value.length} 个文件。`
  } catch (caught) {
    if (isCurrentLoad(viewVersion, token)) {
      uploadFailed.value = true
      notice.value = errorMessage(caught)
    }
  } finally {
    if (isCurrentLoad(viewVersion, token)) uploading.value = false
    input.value = ''
  }
}

function readyFileIds() {
  return activeUploads.value.filter((file) => file.status === 'READY').map((file) => file.fileId)
}

async function applyAftersale() {
  if (uploadFailed.value || uploading.value) return
  const currentOrder = order.value
  if (!currentOrder) return
  const pending = readServiceIntent<AftersaleApply>(
    await serviceIntentScope(`aftersale-apply.${currentOrder.orderId}`),
  )
  if (pending) {
    const recovered = await runWrite(
      `aftersale-apply.${currentOrder.orderId}`,
      pending.body,
      serviceApi.applyAftersale,
    )
    if (recovered) await router.push(`/aftersales/${encodeURIComponent(recovered.aftersaleId)}`)
    return
  }
  const item = selectedRefundItem.value
  const count = Number(quantity.value)
  const fee = toCents(refundAmount.value)
  const available = eligibility.value
  const reason = item?.reasonOptions.find((option) => option.code === reasonCode.value)
  if (!available || !item?.allowedTypes.includes(issueType.value) || !reason) {
    notice.value = '该订单明细当前不可申请售后。'
    return
  }
  if (
    !Number.isInteger(count) ||
    count < 1 ||
    count > (item.refundableQuantity || 0) ||
    fee === undefined ||
    fee < 0 ||
    (fee === 0 && item.refundableFee !== 0) ||
    fee > (item.refundableFee || 0)
  ) {
    notice.value = '退款数量或金额超出服务端提供的本行剩余范围。'
    return
  }
  if (activeUploads.value.some((file) => file.status !== 'READY')) {
    notice.value = '请等待所有凭证达到 READY 后再提交。'
    return
  }
  if (reason.requiresEvidence && !readyFileIds().length) {
    notice.value = '请选择该售后原因要求的凭证。'
    return
  }
  const body: AftersaleApply = {
    orderId: currentOrder.orderId,
    items: [{ orderItemId: item.orderItemId, quantity: count, refundGoodsFee: fee }],
    type: issueType.value,
    reasonCode: reasonCode.value,
    description: description.value.trim(),
    refundFreightFee: 0,
    evidenceFileIds: readyFileIds(),
    version: available.version,
  }
  try {
    const result = await runWrite(
      `aftersale-apply.${currentOrder.orderId}`,
      body,
      serviceApi.applyAftersale,
    )
    if (result) await router.push(`/aftersales/${encodeURIComponent(result.aftersaleId)}`)
  } catch (caught) {
    notice.value = errorMessage(caught)
  }
}

async function submitReview() {
  if (uploadFailed.value || uploading.value) return
  const currentOrder = order.value
  const item = selectedItem.value
  if (!currentOrder || (!isAppend.value && !item)) return
  if (isAppend.value && appendReview.value) {
    const pending = readServiceIntent<ReviewAppend>(
      await serviceIntentScope(`review-append.${appendReview.value.reviewId}`),
    )
    if (pending) {
      const recovered = await runWrite(
        `review-append.${appendReview.value.reviewId}`,
        pending.body,
        (data, key) => serviceApi.appendReview(appendReview.value!.reviewId, data, key),
      )
      if (recovered) {
        appendReview.value = recovered
        content.value = recovered.appendContent || content.value
      }
      return
    }
  } else if (item) {
    const pending = readServiceIntent<ReviewCreate>(
      await serviceIntentScope(`review-create.${item.orderItemId}`),
    )
    if (pending) {
      const recovered = await runWrite(
        `review-create.${item.orderItemId}`,
        pending.body,
        serviceApi.createReview,
      )
      if (recovered) {
        order.value = {
          ...currentOrder,
          orderItems: currentOrder.orderItems.map((row) =>
            row.orderItemId === item.orderItemId ? { ...row, reviewable: false } : row,
          ),
        }
        notice.value = '评价请求已恢复；其他待评价订单明细仍保留入口。'
      }
      return
    }
  }
  if (activeUploads.value.some((file) => file.status !== 'READY')) {
    notice.value = '请等待所有图片达到 READY 后再提交。'
    return
  }
  if (!content.value.trim() || content.value.trim().length > 500) {
    notice.value = '评价内容需为 1 至 500 个字符。'
    return
  }
  if (isAppend.value && appendReview.value) {
    if (!canAppend(appendReview.value)) {
      notice.value = '该评价已追加或已超过追评期限。'
      return
    }
    const body: ReviewAppend = {
      content: content.value.trim(),
      imageFileIds: readyFileIds(),
      version: appendReview.value.version,
    }
    const result = await runWrite(
      `review-append.${appendReview.value.reviewId}`,
      body,
      (data, key) => serviceApi.appendReview(appendReview.value!.reviewId, data, key),
    )
    if (result) {
      appendReview.value = result
      content.value = result.appendContent || content.value.trim()
      notice.value = '追评已提交。'
    }
    return
  }
  if (!item || item.reviewable !== true || !currentOrder.availableActions.includes('REVIEW')) {
    notice.value = '该订单明细当前不可评价。'
    return
  }
  const body: ReviewCreate = {
    orderItemId: item.orderItemId,
    rating: rating.value,
    logisticsRating: logisticsRating.value || undefined,
    serviceRating: serviceRating.value || undefined,
    content: content.value.trim(),
    imageFileIds: readyFileIds(),
    anonymous: anonymous.value,
  }
  const result = await runWrite(`review-create.${item.orderItemId}`, body, serviceApi.createReview)
  if (result) {
    order.value = {
      ...currentOrder,
      orderItems: currentOrder.orderItems.map((row) =>
        row.orderItemId === item.orderItemId ? { ...row, reviewable: false } : row,
      ),
    }
    itemId.value = reviewableItems.value[0]?.orderItemId || ''
    content.value = ''
    rating.value = 5
    logisticsRating.value = ''
    serviceRating.value = ''
    anonymous.value = false
    uploaded.value = []
    notice.value = '评价已提交；其他待评价订单明细仍可继续评价。'
  }
}

async function deleteReview(review: ReviewMine) {
  if (busy.value || kind.value !== 'my-reviews') return
  const confirmed = window.confirm(
    '确定删除这条评价吗？删除后它会从商品公开评价和评分统计中移除。已发放的积分记录会保留。',
  )
  if (!confirmed) return

  const owner = readSessionId() || ''
  const routePath = route.fullPath
  const version = pageVersion.value
  busy.value = true
  notice.value = ''
  try {
    const result = await serviceApi.deleteReview(review.reviewId, review.version)
    if (!isCurrentLoad(version, owner) || kind.value !== 'my-reviews') return
    if (
      result.reviewId !== review.reviewId ||
      result.deleted !== true ||
      result.version !== review.version + 1
    ) {
      throw new Error('删除结果待确认，请重新读取本人评价列表。')
    }
    const page = reviewsPage.value
    if (page) {
      const list = page.list.filter((item) => item.reviewId !== review.reviewId)
      const total = Math.max(0, page.total - 1)
      const pages = Math.max(1, Math.ceil(total / page.pageSize))
      if (page.pageNum > pages) {
        await router.replace({ query: { ...route.query, page: String(pages) } })
        return
      }
      reviewsPage.value = {
        ...page,
        list,
        total,
        pages,
      }
    }
    if (editingReview.value === review.reviewId) editingReview.value = ''
    notice.value = '评价已删除，公开列表和评分统计将不再包含它。'
  } catch (caught) {
    if (readSessionId() !== owner || route.fullPath !== routePath || kind.value !== 'my-reviews')
      return
    if (caught instanceof ApiError && caught.code === 'VERSION_CONFLICT') {
      await load()
      if (
        readSessionId() === owner &&
        route.fullPath === routePath &&
        kind.value === 'my-reviews'
      ) {
        notice.value = '评价版本已变化，列表已刷新；请确认当前记录后再操作。'
      }
    } else if (['UNKNOWN', 'PROCESSING'].includes(operationState(caught) || '')) {
      notice.value =
        '删除结果待确认。请刷新本人评价列表核实；如果记录仍在列表，可以用当前版本再次删除。'
    } else {
      notice.value = errorMessage(caught)
    }
  } finally {
    if (readSessionId() === owner && route.fullPath === routePath) busy.value = false
  }
}

async function cancelAftersale() {
  const current = aftersale.value
  if (!current || !current.availableActions.includes('CANCEL')) return
  const body = { version: current.version, reason: '消费者取消售后申请' }
  const scope = `aftersale-cancel.${current.aftersaleId}`
  const pending = readServiceIntent<typeof body>(await serviceIntentScope(scope))
  const result = await runWrite(scope, pending?.body || body, (data, key) =>
    serviceApi.cancelAftersale(current.aftersaleId, data, key),
  )
  if (result) aftersale.value = result
}

async function sendReturn() {
  const current = aftersale.value
  if (!current || !current.availableActions.includes('SEND_RETURN')) return
  const body = {
    carrierCode: returnCarrier.value,
    trackingNumber: returnTracking.value.trim(),
    version: current.version,
  }
  if (!body.carrierCode || !body.trackingNumber || body.trackingNumber.length > 80) {
    notice.value = '请选择服务端提供的承运商，并填写有效运单号。'
    return
  }
  const scope = `aftersale-return.${current.aftersaleId}`
  const pending = readServiceIntent<typeof body>(await serviceIntentScope(scope))
  const result = await runWrite(scope, pending?.body || body, (data, key) =>
    serviceApi.sendReturn(current.aftersaleId, data, key),
  )
  if (result) aftersale.value = result
}

const reasonText: Record<string, string> = {
  QUALITY: '商品质量问题',
  NOT_AS_DESCRIBED: '与描述不符',
  WRONG_ITEM: '发错商品',
  NOT_RECEIVED: '未收到商品',
  CHANGE_MIND: '不想要了',
  SIZE: '尺寸不合适',
  OTHER: '其他原因',
}
function statusLabel(value: string) {
  const labels: Record<string, string> = {
    PENDING_REVIEW: '等待审核',
    WAIT_RETURN: '等待寄回',
    RETURNING: '退货运输中',
    WAIT_INSPECTION: '等待验收',
    REFUNDING: '退款处理中',
    COMPLETED: '已完成',
    REJECTED: '已驳回',
    PLATFORM_PENDING: '平台处理中',
    CLOSED: '已关闭',
  }
  return labels[value] || '状态待确认'
}

function orderForReview(review: ReviewMine) {
  return orderIdsByItem.value[review.orderItemId]
}

const progressLoading = ref(false)
const progressError = ref('')
let progressTimer: ReturnType<typeof setInterval> | undefined
async function refreshProgress() {
  const current = aftersale.value
  if (
    kind.value !== 'refund-detail' ||
    !current ||
    loading.value ||
    busy.value ||
    progressLoading.value
  )
    return
  const version = pageVersion.value,
    token = readSessionId() || ''
  progressLoading.value = true
  progressError.value = ''
  try {
    const next = await serviceApi.aftersale(current.aftersaleId)
    if (!isCurrentLoad(version, token) || aftersale.value?.aftersaleId !== current.aftersaleId)
      return
    if (
      next.aftersaleId !== current.aftersaleId ||
      next.orderId !== current.orderId ||
      !Number.isSafeInteger(next.version)
    )
      throw new Error('售后进度信息不完整，请重试。')
    if (next.version >= aftersale.value.version) aftersale.value = next
  } catch (reason) {
    if (isCurrentLoad(version, token)) progressError.value = errorMessage(reason)
  } finally {
    progressLoading.value = false
  }
}
function visibleProgress() {
  if (document.visibilityState === 'visible') void refreshProgress()
}
let mobileFieldTimer: ReturnType<typeof setTimeout> | undefined
let mobileFieldFrame = 0
function isMobileTextField(value: Element | null): value is HTMLInputElement | HTMLTextAreaElement {
  if (value instanceof HTMLTextAreaElement) return true
  return (
    value instanceof HTMLInputElement &&
    ['email', 'number', 'password', 'search', 'tel', 'text', 'url'].includes(value.type)
  )
}
function keepFocusedServiceFieldVisible() {
  if (mobileFieldTimer) clearTimeout(mobileFieldTimer)
  if (mobileFieldFrame) {
    cancelAnimationFrame(mobileFieldFrame)
    mobileFieldFrame = 0
  }
  mobileFieldTimer = setTimeout(() => {
    mobileFieldFrame = requestAnimationFrame(() => {
      mobileFieldFrame = requestAnimationFrame(() => {
        mobileFieldFrame = 0
        const field = document.activeElement
        if (!isMobileTextField(field) || !field.closest('.cx-service-form')) return
        const bounds = field.getBoundingClientRect()
        const viewport = window.visualViewport
        const top = viewport?.offsetTop || 0
        const bottom = top + (viewport?.height || window.innerHeight)
        if (bounds.top < top + 16 || bounds.bottom > bottom - 16)
          field.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'auto' })
      })
    })
  }, 80)
}
onMounted(() => {
  progressTimer = setInterval(() => {
    if (document.visibilityState === 'visible' && aftersale.value?.status === 'REFUNDING')
      void refreshProgress()
  }, 5000)
  window.addEventListener('focus', visibleProgress)
  document.addEventListener('visibilitychange', visibleProgress)
  document.addEventListener('focusin', keepFocusedServiceFieldVisible)
  window.addEventListener('resize', keepFocusedServiceFieldVisible)
  window.visualViewport?.addEventListener('resize', keepFocusedServiceFieldVisible)
})
watch(
  () => route.fullPath,
  () => {
    void load()
  },
  { immediate: true },
)
onBeforeUnmount(() => {
  mounted = false
  pageVersion.value++
  clearInterval(progressTimer)
  window.removeEventListener('focus', visibleProgress)
  document.removeEventListener('visibilitychange', visibleProgress)
  document.removeEventListener('focusin', keepFocusedServiceFieldVisible)
  window.removeEventListener('resize', keepFocusedServiceFieldVisible)
  window.visualViewport?.removeEventListener('resize', keepFocusedServiceFieldVisible)
  if (mobileFieldTimer) clearTimeout(mobileFieldTimer)
  if (mobileFieldFrame) cancelAnimationFrame(mobileFieldFrame)
})
const reviewLabels: Record<string, string> = {
  PENDING: '待审核',
  APPROVED: '已通过',
  REJECTED: '已驳回',
  HIDDEN: '已隐藏',
}
</script>

<template>
  <nav class="breadcrumb">
    <RouterLink to="/orders">我的订单</RouterLink><span>/</span><span>{{ route.meta.title }}</span>
  </nav>
  <h1>{{ route.meta.title }}</h1>
  <p v-if="notice" class="payment-note" :role="uploadFailed ? 'alert' : 'status'">{{ notice }}</p>
  <button v-if="uploadFailed" type="button" class="text-button" @click="removeFailedUpload">
    移除未上传的附件
  </button>
  <div v-if="loading" class="detail-loading" role="status">正在加载…</div>
  <PageState v-else-if="error" title="内容暂时无法加载" :message="error" error @retry="load" />
  <template v-else>
    <template v-if="kind === 'aftersales'">
      <article
        v-for="item in aftersalesPage?.list || []"
        :key="item.aftersaleId"
        class="order-card return-case"
      >
        <header>
          <strong>售后单 {{ item.aftersaleId }}</strong
          ><time>{{ displayTime(item.createdAt) }}</time>
          <RouterLink :to="'/orders/' + item.orderId">原订单 {{ item.orderId }} ›</RouterLink>
        </header>
        <div class="return-body">
          <div class="return-type">
            <component :is="item.type === 'RETURN_REFUND' ? Truck : Refund" />
            <div>
              <b>{{ item.type === 'RETURN_REFUND' ? '退货退款' : '仅退款' }}</b>
              <p>{{ reasonText[item.reasonCode] || '其他原因' }}</p>
            </div>
          </div>
          <div>
            退款金额<strong class="price">{{ money(item.refundTotalFee) }}</strong>
          </div>
          <span class="order-state">{{ statusLabel(item.status) }}</span>
          <RouterLink
            :to="'/aftersales/' + encodeURIComponent(item.aftersaleId)"
            class="button service-touch"
            >查看售后进度</RouterLink
          >
        </div>
      </article>
      <PageState v-if="!aftersalesPage?.list?.length" title="暂无售后记录"
        ><RouterLink to="/orders" class="button service-touch">查看订单</RouterLink></PageState
      >
    </template>

    <form
      v-else-if="kind === 'refund-apply' && order"
      class="service-form trade-section cx-service-form"
      @submit.prevent="applyAftersale"
    >
      <p class="order-number">
        订单 {{ order.orderId }} · {{ order.shopName }} · {{ orderStatus(order.status) }}
      </p>
      <label
        >申请明细
        <span class="refund-item-control">
          <select
            v-model="itemId"
            :disabled="pendingAftersaleRecovery"
            @change="setRefundItem(itemId, true)"
          >
            <option v-if="pendingAftersaleRecovery" :value="itemId">
              {{ selectedItem?.spuName || itemId }}
            </option>
            <option v-if="requestedRefundItemUnavailable" :value="itemId" disabled>
              {{
                selectedItem?.spuName
                  ? `${selectedItem.spuName}（当前不可申请）`
                  : '链接指定的明细不可用'
              }}
            </option>
            <option
              v-for="item in refundableItems"
              :key="item.orderItemId"
              :value="item.orderItemId"
            >
              {{ item.name }} · 剩余 {{ item.refundableQuantity }} 件、{{
                money(item.refundableFee)
              }}
            </option>
          </select>
        </span>
      </label>
      <p v-if="requestedRefundItemUnavailable" class="field-error" role="alert">
        {{ requestedRefundItemMessage }}
      </p>
      <div v-if="selectedItem" class="trade-item">
        <ProductImage :src="selectedItem.pic" :alt="selectedItem.spuName" />
        <div>
          <h2>{{ selectedItem.spuName }}</h2>
          <p>{{ selectedItem.skuName }}</p>
          <p v-if="selectedRefundItem">
            本行剩余可退 {{ selectedRefundItem.refundableQuantity }} 件，{{
              money(selectedRefundItem.refundableFee)
            }}
          </p>
        </div>
      </div>
      <PageState
        v-if="!pendingAftersaleRecovery && !refundableItems.length"
        title="当前没有可申请售后的明细"
        :message="eligibility?.items[0]?.unavailableReason || '申请资格与金额由订单服务返回。'"
      />
      <p v-if="pendingAftersaleRecovery" class="muted">
        正在恢复上次未确认的申请；内容已冻结，提交会复用原幂等键。
      </p>
      <label
        >售后类型<select
          v-model="issueType"
          :disabled="pendingAftersaleRecovery || !selectedRefundItem"
        >
          <option v-if="pendingAftersaleRecovery" :value="issueType">
            {{ issueType === 'RETURN_REFUND' ? '退货退款' : '仅退款' }}
          </option>
          <option v-for="type in selectedRefundItem?.allowedTypes" :key="type" :value="type">
            {{ type === 'RETURN_REFUND' ? '退货退款' : '仅退款' }}
          </option>
        </select></label
      >
      <label
        >原因<select
          v-model="reasonCode"
          :disabled="pendingAftersaleRecovery || !selectedRefundItem"
        >
          <option v-if="pendingAftersaleRecovery" :value="reasonCode">
            {{ reasonText[reasonCode] || reasonCode }}
          </option>
          <option
            v-for="reason in selectedRefundItem?.reasonOptions"
            :key="reason.code"
            :value="reason.code"
          >
            {{
              reason.code === 'CHANGE_MIND' &&
              issueType === 'RETURN_REFUND' &&
              selectedRefundItem?.sevenDayEligible
                ? '七天无理由退货'
                : reason.label
            }}
          </option>
        </select></label
      >
      <label
        >申请数量<input
          v-model="quantity"
          type="number"
          min="1"
          :max="pendingAftersaleRecovery ? quantity : selectedRefundItem?.refundableQuantity || 1"
          :disabled="pendingAftersaleRecovery"
          required
      /></label>
      <label
        >申请退款（元）<input
          v-model="refundAmount"
          inputmode="decimal"
          :disabled="pendingAftersaleRecovery"
          required
        /><span class="muted"
          >不得超过该订单行剩余可退金额；最终金额由服务端核验，运费退款未开放。</span
        ></label
      >
      <label
        >问题说明<textarea
          v-model="description"
          rows="4"
          maxlength="500"
          :disabled="pendingAftersaleRecovery"
        />
      </label>
      <label
        >上传凭证<input
          type="file"
          accept="image/jpeg,image/png,video/mp4"
          multiple
          :disabled="pendingAftersaleRecovery || uploading || activeUploads.length >= 9"
          @change="uploadSelection($event, 'AFTERSALE')"
      /></label>
      <ul v-if="activeUploads.length" class="uploaded-list">
        <li v-for="file in activeUploads" :key="file.fileId">
          {{ file.name }} ·
          {{
            {
              READY: '已上传',
              PROCESSING: '安全检查中',
              UPLOADING: '上传中',
              REJECTED: '未通过检查',
              UNKNOWN: '结果待确认',
            }[file.status]
          }}
          <button
            v-if="file.status === 'PROCESSING' || file.status === 'UNKNOWN'"
            type="button"
            class="button service-touch"
            :disabled="refreshingFileIds.includes(file.fileId)"
            @click="refreshUploadedFile(file.fileId, file.context)"
          >
            {{ refreshingFileIds.includes(file.fileId) ? '查询中…' : '刷新文件状态' }}
          </button>
        </li>
      </ul>
      <button
        class="button primary service-touch"
        :disabled="
          busy ||
          uploading ||
          (!pendingAftersaleRecovery &&
            (!selectedRefundItem ||
              uploadFailed ||
              activeUploads.some((file) => file.status !== 'READY')))
        "
      >
        提交售后申请
      </button>
    </form>

    <template v-else-if="kind === 'refund-detail' && aftersale">
      <section class="trade-section">
        <div class="payment-heading">
          <h2 class="market-title">
            <component
              :is="
                aftersale.status === 'COMPLETED'
                  ? CircleCheck
                  : aftersale.status === 'REJECTED'
                    ? Warning
                    : aftersale.status === 'CLOSED'
                      ? RefreshLeft
                      : Clock
              "
            />{{ statusLabel(aftersale.status) }}
          </h2>
          <strong class="price">{{ money(aftersale.refundTotalFee) }}</strong>
        </div>
        <p>售后单 {{ aftersale.aftersaleId }} · 订单 {{ aftersale.orderId }}</p>
        <p v-if="aftersale.rejectionReason">驳回原因：{{ aftersale.rejectionReason }}</p>
        <p v-if="aftersale.returnAddress">
          收件人：{{ aftersale.returnAddress.consignee }}　{{ aftersale.returnAddress.mobile
          }}<br />
          退货地址：{{ aftersale.returnAddress.province }} {{ aftersale.returnAddress.city }}
          {{ aftersale.returnAddress.area }} {{ aftersale.returnAddress.addr }}
        </p>
        <p v-else-if="aftersale.availableActions.includes('SEND_RETURN')" class="muted">
          退货地址尚未提供，提交寄回信息前请等待商家补充。
        </p>
      </section>
      <button class="button" :disabled="progressLoading || busy" @click="refreshProgress()">
        {{ progressLoading ? '正在查询进度…' : '刷新进度' }}
      </button>
      <p v-if="progressError" role="alert">{{ progressError }}</p>
      <RefundStatusPanel v-if="aftersale.refundId" :application="aftersale" />
      <button v-if="pickupPending" class="button" :disabled="busy || loading" @click="retryPickup">
        确认上次 TEST 取件预约结果
      </button>
      <section v-if="pickupBooking" class="trade-section">
        <h2>TEST 取件预约</h2>
        <p>{{ displayTime(pickupBooking.startsAt) }} — {{ displayTime(pickupBooking.endsAt) }}</p>
        <p>
          {{ pickupBooking.address.consignee }}　{{ pickupBooking.address.mobile }}<br />{{
            pickupBooking.address.province
          }}
          {{ pickupBooking.address.city }} {{ pickupBooking.address.area }}
          {{ pickupBooking.address.addr }}
        </p>
        <p>测试运单：{{ pickupBooking.logistics.trackingNumber }}</p>
        <ol class="process-timeline cx-progress-timeline">
          <li v-for="event in pickupBooking.logistics.events" :key="event.status">
            <span />
            <div>
              <strong>{{ event.description }}</strong><time>{{ displayTime(event.time) }}</time>
            </div>
          </li>
        </ol>
        <button class="button" :disabled="busy || loading" @click="load">刷新取件进度</button>
      </section>
      <section class="trade-section">
        <h2>处理进度</h2>
        <ol class="process-timeline cx-progress-timeline">
          <li v-for="event in aftersale.timeline" :key="`${event.code}-${event.time}`">
            <span />
            <div>
              <strong>{{ event.title }}</strong>
              <p>{{ event.content }}</p>
              <time>{{ displayTime(event.time) }}</time>
            </div>
          </li>
        </ol>
      </section>
      <section
        v-if="aftersale.availableActions.includes('SEND_RETURN') && aftersale.returnAddress"
        class="service-form trade-section cx-service-form"
      >
        <h2>寄回信息</h2>
        <label
          >承运商<select v-model="returnCarrier">
            <option value="">请选择承运商</option>
            <option
              v-for="carrier in carriers.filter((row) => row.enabled)"
              :key="carrier.carrierCode"
              :value="carrier.carrierCode"
            >
              {{ carrier.name }}
            </option>
          </select></label
        ><label>物流单号<input v-model="returnTracking" maxlength="80" required /></label
        ><button class="button primary service-touch" :disabled="busy" @click="sendReturn">
          提交寄回信息
        </button>
      </section>
      <button
        v-if="aftersale.availableActions.includes('CANCEL')"
        class="button service-touch"
        :disabled="busy"
        @click="cancelAftersale"
      >
        取消售后申请
      </button>
      <button
        v-if="aftersale.availableActions.includes('BOOK_PICKUP')"
        class="button"
        :disabled="busy"
        @click="openPickup"
      >
        TEST 预约取件
      </button>
      <form v-if="pickupOpen" class="trade-section member-form" @submit.prevent="bookPickup">
        <label
          >取件地址<select v-model="pickupAddress" required>
            <option value="" disabled>选择地址</option>
            <option
              v-for="address in pickupAddresses"
              :key="address.addrId"
              :value="address.addrId"
            >
              {{ address.consignee }} {{ address.addr }}
            </option>
          </select></label
        >
        <label
          >取件时间<select v-model="pickupSlot" required>
            <option value="" disabled>选择时间</option>
            <option v-for="slot in pickupChoices" :key="slot.timeSlotId" :value="slot.timeSlotId">
              {{ displayTime(slot.startsAt) }} 至 {{ displayTime(slot.endsAt) }}
            </option>
          </select></label
        >
        <p v-if="!pickupChoices.length">暂无可预约时间。</p>
        <button class="button primary" type="submit" :disabled="busy || !pickupChoices.length">
          确认预约
        </button>
      </form>
      <form
        v-if="aftersale.availableActions.includes('REQUEST_PLATFORM')"
        class="trade-section member-form"
        @submit.prevent="requestPlatform"
      >
        <label>申请介入原因<textarea v-model="platformReason" maxlength="500" required /></label>
        <button type="submit" class="button" :disabled="busy">申请平台介入</button>
      </form>
      <p v-if="aftersale.availableActions.includes('RETRY_REFUND')" role="status">
        退款结果可在上方刷新，退款重试由有权限的管理人员处理。
      </p>
      <section v-if="order" class="trade-section">
        <h2>订单商品</h2>
        <div v-for="line in aftersale.items" :key="line.orderItemId" class="trade-item">
          <ProductImage
            :src="detailItemById.get(line.orderItemId)?.pic"
            :alt="detailItemById.get(line.orderItemId)?.spuName || '订单商品'"
          />
          <div>
            <h3>{{ detailItemById.get(line.orderItemId)?.spuName || '订单明细' }}</h3>
            <p>
              {{ detailItemById.get(line.orderItemId)?.skuName || line.orderItemId }} ·
              {{ line.quantity }} 件
            </p>
          </div>
          <strong>{{ money(line.refundGoodsFee) }}</strong>
        </div>
      </section>
    </template>

    <template v-else-if="kind === 'logistics' && logistics">
      <section class="trade-section">
        <h2>物流状态：{{ logistics.status }}</h2>
        <p v-if="order">订单 {{ order.orderId }} · {{ order.shopName }}</p>
        <p v-if="logistics.carrierName">
          承运商 {{ logistics.carrierName }}
          <span v-if="logistics.carrierCode">({{ logistics.carrierCode }})</span>
        </p>
        <p v-if="logistics.trackingNumber">运单号 {{ logistics.trackingNumber }}</p>
        <p v-if="logistics.mode || logistics.updatedAt" class="muted">
          {{
            logistics.mode === 'TEST' ? '测试物流数据' : logistics.mode === 'LIVE' ? '物流数据' : ''
          }}
          <template v-if="logistics.updatedAt">
            · 更新于 {{ displayTime(logistics.updatedAt) }}</template
          >
        </p>
        <p v-if="logistics.unavailableReason" class="muted">{{ logistics.unavailableReason }}</p>
        <ol v-if="logistics.events.length" class="process-timeline cx-progress-timeline">
          <li
            v-for="(event, index) in logistics.events"
            :key="`${event.time}-${index}`"
            :class="{ current: index === 0, done: index > 0 }"
          >
            <span />
            <div>
              <strong>{{ event.status }}</strong>
              <p>
                {{ event.description }}<span v-if="event.location"> · {{ event.location }}</span>
              </p>
              <time>{{ displayTime(event.time) }}</time>
            </div>
          </li>
        </ol>
        <PageState
          v-else
          title="暂无物流轨迹"
          :message="logistics.unavailableReason || '物流服务暂未返回轨迹。'"
        />
      </section>
    </template>

    <form
      v-else-if="kind === 'review' && order"
      class="service-form trade-section cx-service-form"
      @submit.prevent="submitReview"
    >
      <p class="order-number">订单 {{ order.orderId }} · {{ order.shopName }}</p>
      <template v-if="isAppend && appendReview">
        <h2>追加评价：{{ detailItemById.get(appendReview.orderItemId)?.spuName }}</h2>
        <p>{{ appendReview.content }}</p>
        <p v-if="appendReview.images.length" class="uploaded-list">
          原评价图片 {{ appendReview.images.length }} 张
        </p>
        <label>
          追加内容
          <textarea
            v-model="content"
            rows="5"
            maxlength="500"
            :disabled="pendingReviewRecovery"
            required
          />
        </label>
        <ReviewContentCheck :content="content" :disabled="busy || pendingReviewRecovery" />
        <label
          >追加图片<input
            type="file"
            accept="image/jpeg,image/png,image/webp"
            multiple
            :disabled="uploading || activeUploads.length >= 9"
            @change="uploadSelection($event, 'REVIEW')"
        /></label>
      </template>
      <template v-else>
        <label v-if="!pendingReviewRecovery"
          >待评价明细<select v-model="itemId" @change="restoreSelectedReviewFiles">
            <option
              v-for="item in reviewableItems"
              :key="item.orderItemId"
              :value="item.orderItemId"
            >
              {{ item.spuName }} / {{ item.skuName }}
            </option>
          </select></label
        >
        <p v-else class="muted">正在恢复上次未确认的评价；内容已冻结，提交会复用原幂等键。</p>
        <div v-if="selectedItem" class="trade-item">
          <ProductImage :src="selectedItem.pic" :alt="selectedItem.spuName" />
          <div>
            <h2>{{ selectedItem.spuName }}</h2>
            <p>{{ selectedItem.skuName }}</p>
          </div>
        </div>
        <PageState
          v-if="!reviewableItems.length"
          title="暂无待评价明细"
          message="评价资格由订单服务逐行返回。"
        />
        <fieldset v-if="reviewableItems.length || pendingReviewRecovery" class="rating-picker">
          <legend>商品评分</legend>
          <button
            v-for="star in 5"
            :key="star"
            type="button"
            :aria-label="`${star} 星`"
            :aria-pressed="rating === star"
            :class="{ active: star <= rating }"
            :disabled="pendingReviewRecovery"
            @click="rating = star"
          >
            <StarFilled />
          </button>
        </fieldset>
        <template v-if="reviewableItems.length || pendingReviewRecovery">
          <label>
            物流评分（选填）
            <select v-model="logisticsRating" :disabled="pendingReviewRecovery">
              <option value="">暂不评分</option>
              <option v-for="star in 5" :key="star" :value="star">{{ star }} 星</option>
            </select>
          </label>
          <label>
            服务评分（选填）
            <select v-model="serviceRating" :disabled="pendingReviewRecovery">
              <option value="">暂不评分</option>
              <option v-for="star in 5" :key="star" :value="star">{{ star }} 星</option>
            </select>
          </label>
        </template>
        <label v-if="reviewableItems.length || pendingReviewRecovery"
          >评价内容<textarea
            v-model="content"
            rows="5"
            maxlength="500"
            :disabled="pendingReviewRecovery"
            required
          />
        </label>
        <ReviewContentCheck
          v-if="reviewableItems.length || pendingReviewRecovery"
          :content="content"
          :disabled="busy || pendingReviewRecovery"
        />
        <label v-if="reviewableItems.length || pendingReviewRecovery"
          >评价图片<input
            type="file"
            accept="image/jpeg,image/png,image/webp"
            multiple
            :disabled="pendingReviewRecovery || uploading || activeUploads.length >= 9"
            @change="uploadSelection($event, 'REVIEW')"
        /></label>
        <label v-if="reviewableItems.length || pendingReviewRecovery" class="check-label"
          ><input
            v-model="anonymous"
            type="checkbox"
            :disabled="pendingReviewRecovery"
          />匿名评价</label
        >
      </template>
      <ul v-if="activeUploads.length" class="uploaded-list">
        <li v-for="file in activeUploads" :key="file.fileId">
          {{ file.name }} ·
          {{
            {
              READY: '已上传',
              PROCESSING: '安全检查中',
              UPLOADING: '上传中',
              REJECTED: '未通过检查',
              UNKNOWN: '结果待确认',
            }[file.status]
          }}
          <button
            v-if="file.status === 'PROCESSING' || file.status === 'UNKNOWN'"
            type="button"
            class="button service-touch"
            :disabled="refreshingFileIds.includes(file.fileId)"
            @click="refreshUploadedFile(file.fileId, file.context)"
          >
            {{ refreshingFileIds.includes(file.fileId) ? '查询中…' : '刷新文件状态' }}
          </button>
        </li>
      </ul>
      <button
        class="button primary service-touch"
        :disabled="
          busy ||
          uploading ||
          (!pendingReviewRecovery &&
            (uploadFailed || activeUploads.some((file) => file.status !== 'READY'))) ||
          (!isAppend && !reviewableItems.length && !pendingReviewRecovery) ||
          (isAppend && (!appendReview || (!canAppend(appendReview) && !pendingReviewRecovery)))
        "
      >
        {{ isAppend ? '提交追加评价' : '提交评价' }}
      </button>
      <p v-if="!isAppend && reviewableItems.length > 1" class="muted">
        提交后只更新当前明细，其他待评价商品仍保留入口。
      </p>
    </form>

    <template v-else-if="kind === 'my-reviews'">
      <p v-if="associationWarning" class="muted" role="status">{{ associationWarning }}</p>
      <article
        v-for="review in reviewsPage?.list || []"
        :key="review.reviewId"
        class="trade-section"
      >
        <div class="surface-heading">
          <h2>商品 {{ review.spuId }}</h2>
          <span class="order-state">{{ reviewLabels[review.status] || review.status }}</span>
        </div>
        <p>评分 {{ review.rating }} / 5 · {{ displayTime(review.createdAt) }}</p>
        <p v-if="review.logisticsRating != null">物流评分 {{ review.logisticsRating }} / 5</p>
        <p v-if="review.serviceRating != null">服务评分 {{ review.serviceRating }} / 5</p>
        <p>{{ review.content }}</p>
        <button
          v-if="review.canEdit"
          class="button"
          :disabled="busy"
          @click="editingReview = review.reviewId"
        >
          编辑评价
        </button>
        <button class="button" :disabled="busy" @click.prevent="deleteReview(review)">
          删除评价
        </button>
        <ReviewEditForm
          v-if="editingReview === review.reviewId && review.canEdit"
          :key="`${review.reviewId}:${review.version}`"
          :review="review"
          @close="editingReview = ''"
          @refresh="load"
        />
        <div v-if="review.images.length" class="service-review-images" aria-label="主评图片">
          <ProductImage
            v-for="(image, index) in review.images"
            :key="`${review.reviewId}-main-${index}`"
            :src="image"
            :alt="`主评图片 ${index + 1}`"
          />
        </div>
        <p v-if="review.merchantReply" class="review-reply">商家回复：{{ review.merchantReply }}</p>
        <section v-if="review.appendContent" class="review-reply">
          <h3>追加评价</h3>
          <p>{{ review.appendContent }}</p>
          <div
            v-if="review.appendImages.length"
            class="service-review-images"
            aria-label="追评图片"
          >
            <ProductImage
              v-for="(image, index) in review.appendImages"
              :key="`${review.reviewId}-append-${index}`"
              :src="image"
              :alt="`追评图片 ${index + 1}`"
            />
          </div>
          <time>{{ displayTime(review.appendCreatedAt) }}</time>
        </section>
        <footer class="service-links">
          <RouterLink
            v-if="orderForReview(review)"
            :to="`/orders/${encodeURIComponent(orderForReview(review)!)}`"
            class="button service-touch"
            >查看订单</RouterLink
          ><span v-if="!orderForReview(review)" class="muted">未找到可验证的订单行关联</span
          ><RouterLink
            v-if="canAppend(review) && orderForReview(review)"
            :to="`/orders/${encodeURIComponent(orderForReview(review)!)}/review?append=${encodeURIComponent(review.reviewId)}`"
            class="button service-touch"
            >追加评价</RouterLink
          ><span v-else-if="review.appendCreatedAt || review.appendContent" class="muted"
            >已追加</span
          ><span v-else-if="Date.parse(review.appendDeadline) <= Date.now()" class="muted"
            >追评期限已过</span
          >
        </footer>
      </article>
      <PageState v-if="!reviewsPage?.list?.length" title="暂无评价记录" />
    </template>
    <PageState v-else title="此功能暂不可用" message="该页面没有已接入的真实服务端能力。" />
    <nav
      v-if="['my-reviews', 'aftersales'].includes(kind) && currentList && currentList.pages > 1"
      class="service-links"
      aria-label="记录分页"
    >
      <button
        class="button service-touch"
        :disabled="listPage <= 1"
        @click="router.push({ query: { ...route.query, page: String(listPage - 1) } })"
      >
        上一页
      </button>
      <span>第 {{ listPage }} / {{ currentList.pages }} 页</span>
      <button
        class="button service-touch"
        :disabled="listPage >= currentList.pages"
        @click="router.push({ query: { ...route.query, page: String(listPage + 1) } })"
      >
        下一页
      </button>
    </nav>
  </template>
</template>

<style scoped>
.service-touch {
  min-height: 44px;
}

.service-review-images {
  display: flex;
  flex-wrap: wrap;
  gap: 0.75rem;
  margin: 0.75rem 0;
}

.service-review-images :deep(.product-image) {
  width: 5rem;
  height: 5rem;
  overflow: hidden;
  border-radius: var(--radius-xs);
}

.service-review-images :deep(img) {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
@media (max-width: 1024px), (pointer: coarse) {
  /* WebKit can retain the widest native option as the flex label's scroll width. */
  .cx-service-page .service-form > label:not(.check-label) {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
  }
  .cx-service-page .service-form select {
    width: 100%;
    text-overflow: ellipsis;
  }
  /* Keep the native picker's intrinsic option width inside its own box, with room for the focus ring. */
  .refund-item-control {
    min-width: 0;
    overflow: hidden;
    margin: -4px;
    padding: 4px;
  }
  .cx-service-page .trade-section:is(.member-form, .service-form) :is(input, select, textarea) {
    font-size: 16px;
    min-width: 0;
    max-width: 100%;
    scroll-margin-block: 88px;
  }
  .cx-service-page .service-form :is(input:not([type='checkbox']), select, button),
  .cx-service-page .trade-section .button,
  .cx-service-page .return-case .button,
  .cx-service-page .service-links .button,
  .route-surface.cx-task-page .breadcrumb a {
    min-height: 44px;
  }
  .route-surface.cx-task-page .breadcrumb a {
    display: inline-flex;
    align-items: center;
  }
}
</style>
