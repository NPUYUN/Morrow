<script setup lang="ts">
import { Check as PageIcon } from '../consumer/icons'
import { sendConsumerIntent } from './useConsumerProjection'
import { computed, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError, errorMessage, operationState } from '../api/client'
import { shopApi, type Cart } from '../api/shop'
import {
  tradeApi,
  isTradeCreated,
  type Address,
  type BuyNowQuoteInput,
  type PaymentGroup,
  type Quote,
  type QuoteInput,
  type RequoteInput,
} from '../api/trade'
import { closeGroupReason, displayTime, idempotencyKey, markIntentState } from '../lib/trade'
import {
  buildInvoiceInput,
  invoiceValidationError,
  quoteInputMatches,
  useCheckoutSubmissionRecovery,
} from '../lib/checkout'
import { clearBuyNow, readBuyNow, type BuyNowItem } from '../lib/buy-now'
import { isBuyNowCount, isDecimalId } from '../lib/checkout'
import { siteStorageKey } from '../lib/site'
import { useSession } from '../stores/session'
import { money } from '../lib/money'
import PageState from '../components/PageState.vue'
import ProductImage from '../components/ProductImage.vue'

const route = useRoute(),
  router = useRouter()
const session = useSession()
const cart = ref<Cart>({ shopCarts: [], totalMoney: 0 })
const buyNow = ref<BuyNowItem>()
const buyNowProduct = ref<Awaited<ReturnType<typeof shopApi.product>>>()
const addresses = ref<Address[]>([])
const quote = ref<Quote | null>(null)
const replacementGroup = ref<PaymentGroup | null>(null)
const replacementReady = ref(false)
const addressId = ref(''),
  platformCouponId = ref(''),
  pointsText = ref(''),
  invoiceTitle = ref('')
const invoiceType = ref<'NONE' | 'ORDINARY' | 'VAT'>('NONE')
const invoiceTaxNumber = ref(''),
  invoiceBankName = ref(''),
  invoiceBankAccount = ref('')
const invoiceCompanyAddress = ref(''),
  invoiceCompanyPhone = ref('')
const shopCouponValues = ref<Record<string, string>>({})
const remarks = ref<Record<string, string>>({})
const loading = ref(true),
  busy = ref(false),
  error = ref(''),
  notice = ref('')
const requoteUncertain = ref(false)
const submissionRecovery = useCheckoutSubmissionRecovery()
const submissionPending = submissionRecovery.frozen
const quotedInputSnapshot = ref<string | null>(null)
const quoteDebouncing = ref(false)
const quoteLoading = ref(false)
let quoteTimer: ReturnType<typeof setTimeout> | undefined
let quoteController: AbortController | undefined
let quoteGeneration = 0
let loadGeneration = 0
let disposed = false
const savedQuoteId = siteStorageKey('checkout.quoteId')
const savedQuoteInput = siteStorageKey('checkout.quotedInput')

function clearSavedQuote() {
  sessionStorage.removeItem(savedQuoteId)
  sessionStorage.removeItem(savedQuoteInput)
}

function isCurrentLoad(generation: number, owner: string, path: string) {
  return (
    !disposed &&
    generation === loadGeneration &&
    owner === session.sessionId &&
    path === route.fullPath
  )
}

function captureContext() {
  const generation = loadGeneration
  const owner = session.sessionId
  const path = route.fullPath
  return () => isCurrentLoad(generation, owner, path)
}

function storedQuoteInput(quoteId: string): string | null {
  try {
    const stored = JSON.parse(sessionStorage.getItem(savedQuoteInput) || 'null') as {
      quoteId?: unknown
      snapshot?: unknown
    } | null
    return stored?.quoteId === quoteId && typeof stored.snapshot === 'string'
      ? stored.snapshot
      : null
  } catch {
    return null
  }
}
const selectedItems = computed(() =>
  cart.value.shopCarts.flatMap((shop) => shop.shopCartItem.filter((item) => item.isChecked === 1)),
)
const unavailableSelected = computed(() =>
  selectedItems.value.filter((item) => item.available !== true),
)
const hasSavedQuote = computed(() =>
  Boolean(
    submissionRecovery.pending.value?.quoteId ||
    quote.value?.quoteId ||
    sessionStorage.getItem(savedQuoteId),
  ),
)
const remainingOrderIds = computed(() => replacementGroup.value?.orderIds || [])
const directMode = computed(() =>
  submissionRecovery.pending.value
    ? submissionRecovery.pending.value.source === 'BUY_NOW'
    : route.query.source === 'buy-now',
)
const checkoutShops = computed(() => {
  if (cart.value.shopCarts.length) return cart.value.shopCarts
  return (quote.value?.shops || []).map((shop) => ({
    shopId: shop.shopId,
    shopName: shop.shopName,
    shopCartItem: [],
  }))
})
const quoteIsCurrent = computed(
  () =>
    Boolean(quote.value) &&
    !quoteDebouncing.value &&
    quoteInputMatches(quotedInputSnapshot.value, checkoutSnapshot()),
)

function quoteInput(): QuoteInput {
  const shopCouponIds = Object.fromEntries(
    Object.entries(shopCouponValues.value)
      .filter(([, id]) => id.trim())
      .map(([shopId, id]) => [shopId, id.trim()]),
  )
  // Keep the editable value as text. Vue's v-model.number conversion for
  // type="number" caused callers that build a snapshot to call trim() on a
  // number while the user was typing.
  const rawPoints = String(pointsText.value ?? '').trim()
  const points = rawPoints ? Number(rawPoints) : undefined
  const remarksByShop = Object.fromEntries(
    Object.entries(remarks.value).filter(([, value]) => value.trim()),
  )
  return {
    cartItemIds: selectedItems.value.map((item) => item.cartItemId),
    addressId: addressId.value,
    ...(platformCouponId.value.trim() ? { platformCouponId: platformCouponId.value.trim() } : {}),
    ...(Object.keys(shopCouponIds).length ? { shopCouponIds } : {}),
    ...(points !== undefined ? { points } : {}),
    ...(invoiceType.value !== 'NONE'
      ? {
          invoice: buildInvoiceInput({
            type: invoiceType.value,
            title: invoiceTitle.value,
            taxNumber: invoiceTaxNumber.value,
            bankName: invoiceBankName.value,
            bankAccount: invoiceBankAccount.value,
            companyAddress: invoiceCompanyAddress.value,
            companyPhone: invoiceCompanyPhone.value,
          }),
        }
      : {}),
    ...(Object.keys(remarksByShop).length ? { remarksByShop } : {}),
  }
}

function pointsInputError() {
  const raw = String(pointsText.value ?? '').trim()
  if (!raw) return ''
  if (!/^\d+$/.test(raw)) return '积分必须是非负整数。'
  const requested = Number(raw)
  if (!Number.isSafeInteger(requested)) return '积分超出可处理范围，请修改后再试。'
  const available = quote.value?.availablePoints
  if (available !== undefined && requested > available) return `当前最多可使用 ${available} 积分。`
  return ''
}

function buyNowInput(): BuyNowQuoteInput & { spuId: string } {
  const item = buyNow.value
  const { cartItemIds: _cartItemIds, ...options } = quoteInput()
  return {
    ...options,
    spuId: item?.spuId || '',
    skuId: item?.skuId || '',
    count: item?.count || 0,
  }
}

function checkoutSnapshot() {
  return directMode.value
    ? { source: 'BUY_NOW' as const, input: buyNowInput() }
    : { source: 'CART' as const, input: quoteInput() }
}

function validQuoteSnapshot(snapshot = checkoutSnapshot()): string | null {
  const body = snapshot.input
  if (!addressId.value) return '请选择有效的收货地址。'
  const invoiceError = invoiceValidationError(body.invoice)
  if (invoiceError) return invoiceError
  const pointsError = pointsInputError()
  if (pointsError) return pointsError
  if (!Number.isSafeInteger(body.points ?? 0) || (body.points ?? 0) < 0)
    return '积分必须是非负整数。'
  if (replacementGroup.value) {
    if (!remainingOrderIds.value.length || !remainingOrderIds.value.every(isDecimalId))
      return '剩余订单信息不完整，请刷新支付组。'
    return null
  }
  if (snapshot.source === 'BUY_NOW') {
    if (
      !isDecimalId(snapshot.input.spuId) ||
      !isDecimalId(snapshot.input.skuId) ||
      !isBuyNowCount(snapshot.input.count)
    )
      return '直购商品或数量无效。'
    return null
  }
  if (!snapshot.input.cartItemIds.length || unavailableSelected.value.length)
    return '请选择可售的购物车商品。'
  return null
}

function restorePendingInput() {
  const pending = submissionRecovery.pending.value
  if (!pending) return
  if (pending.source === 'BUY_NOW') {
    buyNow.value = {
      spuId: pending.input.spuId,
      skuId: pending.input.skuId,
      count: pending.input.count,
    }
  }
  const input = pending.input
  addressId.value = input.addressId
  platformCouponId.value = input.platformCouponId || ''
  shopCouponValues.value = { ...input.shopCouponIds }
  pointsText.value = input.points === undefined ? '' : String(input.points)
  remarks.value = { ...input.remarksByShop }
  invoiceType.value = input.invoice?.type || 'NONE'
  invoiceTitle.value = input.invoice?.title || ''
  invoiceTaxNumber.value = input.invoice?.taxNumber || ''
  invoiceBankName.value = input.invoice?.bankName || ''
  invoiceBankAccount.value = input.invoice?.bankAccount || ''
  invoiceCompanyAddress.value = input.invoice?.companyAddress || ''
  invoiceCompanyPhone.value = input.invoice?.companyPhone || ''
}

function beginSubmission(quoteId: string, intent = checkoutSnapshot()) {
  if (intent.source === 'BUY_NOW') submissionRecovery.begin(quoteId, intent.input, 'BUY_NOW')
  else submissionRecovery.begin(quoteId, intent.input, 'CART')
}

watch(
  () => JSON.stringify(checkoutSnapshot()),
  () => {
    quoteGeneration++
    quoteController?.abort()
    quoteController = undefined
    if (quoteTimer) clearTimeout(quoteTimer)
    quoteTimer = undefined
    if (quoteLoading.value) {
      quoteLoading.value = false
    }
    if (submissionPending.value || loading.value || replacementGroup.value || disposed) return
    if (quote.value && !quoteInputMatches(quotedInputSnapshot.value, checkoutSnapshot())) {
      clearSavedQuote()
      notice.value = '结算信息已修改，正在重新获取报价。'
    }
    scheduleAutoQuote()
  },
  { flush: 'sync' },
)

function scheduleAutoQuote() {
  if (loading.value || submissionPending.value || replacementGroup.value || disposed) return
  const invalid = validQuoteSnapshot()
  if (invalid) {
    quoteDebouncing.value = false
    error.value = invalid
    return
  }
  error.value = ''
  quoteDebouncing.value = true
  quoteTimer = setTimeout(() => {
    quoteTimer = undefined
    quoteDebouncing.value = false
    void getQuote(true)
  }, 400)
}

async function recoverQuote(quoteId: string, isCurrent?: () => boolean) {
  const isCurrentRecovery = isCurrent || captureContext()
  try {
    const recovery = await tradeApi.quoteRecovery(quoteId)
    if (!isCurrentRecovery()) return
    if (recovery.status === 'SUBMITTED') {
      if (isTradeCreated(recovery.trade)) {
        submissionRecovery.resolve()
        markIntentState(`checkout-submit-${quoteId}`, 'COMPLETED')
        clearSavedQuote()
        await router.replace(`/payment/${encodeURIComponent(recovery.trade.paymentGroupId)}`)
        return
      }
      beginSubmission(quoteId)
      markIntentState(`checkout-submit-${quoteId}`, 'UNKNOWN')
      notice.value =
        '服务端已记录提交，但响应缺少 v1 子订单明细；已保留原报价和幂等键，请继续查询或恢复。'
      return
    }
    if (recovery.status === 'VALID' && recovery.quote) {
      quote.value = recovery.quote
      const pending = submissionRecovery.pending.value
      quotedInputSnapshot.value = pending
        ? JSON.stringify({ source: pending.source, input: pending.input })
        : storedQuoteInput(quoteId)
      if (submissionPending.value)
        notice.value = '原提交尚待确认，当前只可重试同一次提交或继续查询。'
      else if (!quoteInputMatches(quotedInputSnapshot.value, checkoutSnapshot())) {
        clearSavedQuote()
        notice.value = '旧报价的结算输入无法确认，请重新获取当前商品和地址的报价。'
        if (!loading.value && !replacementGroup.value) scheduleAutoQuote()
      }
      if (replacementGroup.value) {
        requoteUncertain.value = false
        sessionStorage.removeItem(
          siteStorageKey(`requote.unknown.${replacementGroup.value.paymentGroupId}`),
        )
      }
    } else if (recovery.status === 'SUBMITTING') {
      beginSubmission(quoteId)
      notice.value = '提交仍在处理中。请继续查询订单结果，暂不重复提交。'
    } else if (recovery.status === 'REJECTED') {
      submissionRecovery.resolve()
      quote.value = null
      quotedInputSnapshot.value = null
      clearSavedQuote()
      notice.value = '上次提交已明确拒绝。请检查信息并重新报价。'
      markIntentState(`checkout-submit-${quoteId}`, 'REJECTED')
    } else if (submissionPending.value) {
      notice.value = '原报价已到期，提交结果仍需核对。请重试原提交或继续查询，不要创建新订单。'
    } else {
      clearSavedQuote()
      quote.value = null
      quotedInputSnapshot.value = null
      notice.value = '报价已过期，请重新核价。'
    }
  } catch (reason) {
    if (!isCurrentRecovery()) return
    if (operationState(reason) === 'UNKNOWN' || operationState(reason) === 'PROCESSING')
      notice.value = '报价状态暂未确认。请查询同一报价，不要重新创建提交意图。'
    else error.value = errorMessage(reason)
  }
}

async function load(
  generation = ++loadGeneration,
  owner = session.sessionId,
  path = route.fullPath,
) {
  if (!owner) {
    if (isCurrentLoad(generation, owner, path)) loading.value = false
    return
  }
  loading.value = true
  error.value = ''
  try {
    const pending = submissionRecovery.pending.value
    if (pending?.source === 'BUY_NOW') {
      buyNow.value = {
        spuId: pending.input.spuId,
        skuId: pending.input.skuId,
        count: pending.input.count,
      }
    } else if (!pending && route.query.source === 'buy-now') buyNow.value = readBuyNow()
    if (directMode.value && !buyNow.value) throw new Error('直购意图已失效，请返回商品页重新选择。')
    const [cartData, addressData, productData] = await Promise.all([
      directMode.value ? Promise.resolve({ shopCarts: [], totalMoney: 0 } as Cart) : shopApi.cart(),
      tradeApi.addresses(),
      directMode.value && buyNow.value
        ? shopApi.product(buyNow.value.spuId)
        : Promise.resolve(undefined),
    ])
    if (!isCurrentLoad(generation, owner, path)) return
    cart.value = cartData
    addresses.value = addressData || []
    buyNowProduct.value = productData
    if (directMode.value && buyNow.value && productData) {
      const selectedSku = productData.skus?.find((sku) => sku.skuId === buyNow.value?.skuId)
      if (!selectedSku || selectedSku.stock < buyNow.value.count)
        error.value = '所选规格当前不可售或库存不足，请重新选择。'
    }
    addressId.value =
      addresses.value.find((item) => Number(item.isDefault) === 1)?.addrId ||
      addresses.value[0]?.addrId ||
      ''
    for (const shop of cart.value.shopCarts) shopCouponValues.value[shop.shopId] ||= ''
    restorePendingInput()
    const replacementId = typeof route.query.replacement === 'string' ? route.query.replacement : ''
    if (replacementId) {
      const group = await tradeApi.group(replacementId)
      if (!isCurrentLoad(generation, owner, path)) return
      replacementGroup.value = group
      replacementReady.value = route.query.replacementReady === '1'
      const pendingRequote = sessionStorage.getItem(
        siteStorageKey(`requote.unknown.${replacementId}`),
      )
      if (pendingRequote) {
        requoteUncertain.value = true
        notice.value = '重新报价结果尚未确认，请使用“恢复原重报价”查询同一请求。'
      }
    }
    const recoveredQuoteId = typeof route.query.quoteId === 'string' ? route.query.quoteId : ''
    const isCurrent = () => isCurrentLoad(generation, owner, path)
    if (recoveredQuoteId) await recoverQuote(recoveredQuoteId, isCurrent)
    const previousQuote =
      submissionRecovery.pending.value?.quoteId || sessionStorage.getItem(savedQuoteId)
    if (previousQuote && !replacementId && !recoveredQuoteId)
      await recoverQuote(previousQuote, isCurrent)
  } catch (reason) {
    if (isCurrentLoad(generation, owner, path)) error.value = errorMessage(reason)
  } finally {
    if (isCurrentLoad(generation, owner, path)) loading.value = false
  }
  if (
    isCurrentLoad(generation, owner, path) &&
    !submissionPending.value &&
    !replacementGroup.value &&
    !quoteIsCurrent.value &&
    !error.value
  )
    scheduleAutoQuote()
}

function requestRequote(body: RequoteInput) {
  return sendConsumerIntent(`requote.${body.paymentGroupId}`, body, async (data, key) => {
    const result = await tradeApi.requote(data, key)
    if (
      !result ||
      typeof result.quoteId !== 'string' ||
      !result.quoteId ||
      result.replacementOf !== data.paymentGroupId
    )
      throw new ApiError('原重报价结果尚未确认，请沿用同一意图恢复。', 'INVALID_RESPONSE', 502)
    return result
  })
}
async function recoverRequote() {
  if (!replacementGroup.value || busy.value) return
  const marker = siteStorageKey(`requote.unknown.${replacementGroup.value.paymentGroupId}`),
    isCurrent = captureContext()
  const raw = sessionStorage.getItem(marker)
  if (!raw) return
  busy.value = true
  try {
    const body = JSON.parse(raw) as RequoteInput
    const result = await requestRequote(body)
    if (!isCurrent()) return
    addressId.value = body.addressId
    platformCouponId.value = body.platformCouponId || ''
    shopCouponValues.value = { ...body.shopCouponIds }
    pointsText.value = body.points === undefined ? '' : String(body.points)
    remarks.value = { ...body.remarksByShop }
    invoiceType.value = body.invoice?.type || 'NONE'
    invoiceTitle.value = body.invoice?.title || ''
    invoiceTaxNumber.value = body.invoice?.taxNumber || ''
    invoiceBankName.value = body.invoice?.bankName || ''
    invoiceBankAccount.value = body.invoice?.bankAccount || ''
    invoiceCompanyAddress.value = body.invoice?.companyAddress || ''
    invoiceCompanyPhone.value = body.invoice?.companyPhone || ''
    quote.value = result
    quotedInputSnapshot.value = JSON.stringify(checkoutSnapshot())
    sessionStorage.setItem(savedQuoteId, result.quoteId)
    sessionStorage.setItem(
      savedQuoteInput,
      JSON.stringify({ quoteId: result.quoteId, snapshot: quotedInputSnapshot.value }),
    )
    sessionStorage.removeItem(marker)
    requoteUncertain.value = false
    notice.value = '已恢复原重报价。'
  } catch (reason) {
    if (isCurrent()) {
      error.value = errorMessage(reason)
      if (operationState(reason) === 'REJECTED') {
        sessionStorage.removeItem(marker)
        requoteUncertain.value = false
        notice.value = '原请求已被明确拒绝，请刷新支付组后重新报价。'
      }
    }
  } finally {
    if (isCurrent()) busy.value = false
  }
}
async function getQuote(automatic = false) {
  if (submissionPending.value) {
    notice.value = '原提交结果尚未确定，请先恢复同一报价。'
    return
  }
  if (busy.value || quoteLoading.value || !addressId.value || (automatic && replacementGroup.value))
    return
  if (replacementGroup.value && requoteUncertain.value) {
    notice.value = '重新报价结果仍未知，请先恢复原重报价。'
    return
  }
  const snapshot = checkoutSnapshot()
  const validationError = validQuoteSnapshot(snapshot)
  if (validationError) {
    error.value = validationError
    return
  }
  const body = snapshot.input
  const inputSnapshot = JSON.stringify(snapshot)
  const generation = ++quoteGeneration
  const isCurrent = captureContext()
  quoteController?.abort()
  const controller = new AbortController()
  quoteController = controller
  const replacementRequest = Boolean(replacementGroup.value)
  busy.value = replacementRequest
  quoteLoading.value = true
  error.value = ''
  notice.value = ''
  clearSavedQuote()
  try {
    let result: Quote
    if (replacementGroup.value) {
      if (!replacementReady.value) {
        error.value = '旧支付组尚未由支付服务确认可重新报价。请先查询关闭资格。'
        return
      }
      const replacement: RequoteInput = {
        paymentGroupId: replacementGroup.value.paymentGroupId,
        orderIds: remainingOrderIds.value,
        addressId: addressId.value,
        version: replacementGroup.value.version,
        ...(body.platformCouponId ? { platformCouponId: body.platformCouponId } : {}),
        ...(body.shopCouponIds ? { shopCouponIds: body.shopCouponIds } : {}),
        ...(body.points !== undefined ? { points: body.points } : {}),
        ...(body.invoice ? { invoice: body.invoice } : {}),
        ...(body.remarksByShop ? { remarksByShop: body.remarksByShop } : {}),
      }
      const requoteMarker = siteStorageKey(
        `requote.unknown.${replacementGroup.value.paymentGroupId}`,
      )
      sessionStorage.setItem(requoteMarker, JSON.stringify(replacement))
      result = await requestRequote(replacement)
      if (!isCurrent() || generation !== quoteGeneration) return
      sessionStorage.removeItem(requoteMarker)
      requoteUncertain.value = false
    } else if (snapshot.source === 'BUY_NOW') {
      const { spuId: _spuId, ...directInput } = snapshot.input
      result = await tradeApi.buyNowQuote(directInput, controller.signal)
    } else result = await tradeApi.quote(snapshot.input, controller.signal)
    if (!isCurrent() || generation !== quoteGeneration || controller.signal.aborted) return
    if (!quoteInputMatches(inputSnapshot, checkoutSnapshot())) {
      notice.value = '结算信息已变化，请重新获取报价。'
      return
    }
    quote.value = result
    quotedInputSnapshot.value = inputSnapshot
    sessionStorage.setItem(savedQuoteId, result.quoteId)
    sessionStorage.setItem(
      savedQuoteInput,
      JSON.stringify({ quoteId: result.quoteId, snapshot: inputSnapshot }),
    )
  } catch (reason) {
    if (!isCurrent() || generation !== quoteGeneration || controller.signal.aborted) return
    if (
      replacementGroup.value &&
      (operationState(reason) === 'UNKNOWN' || operationState(reason) === 'PROCESSING')
    ) {
      requoteUncertain.value = true
      notice.value = '重新报价结果暂未确认，请使用“恢复原重报价”继续同一意图。'
    } else if (replacementGroup.value)
      sessionStorage.removeItem(
        siteStorageKey(`requote.unknown.${replacementGroup.value.paymentGroupId}`),
      )
    error.value = errorMessage(reason)
  } finally {
    if (isCurrent() && generation === quoteGeneration) {
      busy.value = false
      quoteLoading.value = false
      quoteController = undefined
    }
  }
}

async function closeOldGroup() {
  const group = replacementGroup.value
  if (!group || busy.value || replacementReady.value) return
  const isCurrent = captureContext()
  const scope = `close-group-${group.paymentGroupId}`
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    const payload = { version: group.version, reason: closeGroupReason }
    const key = idempotencyKey(scope, payload)
    markIntentState(scope, 'PROCESSING')
    const closed = await tradeApi.closeGroup(group.paymentGroupId, payload, key)
    if (!isCurrent()) return
    markIntentState(scope, 'COMPLETED')
    replacementGroup.value = { ...group, status: closed.status as PaymentGroup['status'] }
    replacementReady.value = closed.canRequote
    if (closed.replacementQuoteId) {
      sessionStorage.removeItem(siteStorageKey(`requote.unknown.${group.paymentGroupId}`))
      requoteUncertain.value = false
      await router.replace({
        name: 'checkout',
        query: {
          replacement: group.paymentGroupId,
          replacementReady: closed.canRequote ? '1' : undefined,
          quoteId: closed.replacementQuoteId,
        },
      })
      // The route watcher loads the replacement quote in its new context.
      return
    }
    if (!closed.canRequote)
      notice.value = '旧支付组已收到关闭请求，待支付服务确认全部支付尝试后才能重新报价。'
  } catch (reason) {
    if (!isCurrent()) return
    markIntentState(scope, operationState(reason) || 'UNKNOWN')
    notice.value =
      operationState(reason) === 'UNKNOWN' || operationState(reason) === 'PROCESSING'
        ? '关闭结果暂未确认。请重新查询支付组状态，沿用同一关闭意图。'
        : ''
    error.value = errorMessage(reason)
  } finally {
    if (isCurrent()) busy.value = false
  }
}

async function submit() {
  const quoteId = submissionRecovery.pending.value?.quoteId || quote.value?.quoteId
  if (!quoteId || busy.value) return
  const isCurrent = captureContext()
  if (
    !submissionPending.value &&
    !quoteInputMatches(quotedInputSnapshot.value, checkoutSnapshot())
  ) {
    notice.value = '结算信息已变化，请重新获取报价。'
    return
  }
  const scope = `checkout-submit-${quoteId}`
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    const pending = submissionRecovery.pending.value
    const originalIntent = pending
      ? pending.source === 'BUY_NOW'
        ? { source: 'BUY_NOW' as const, input: pending.input }
        : { source: 'CART' as const, input: pending.input }
      : checkoutSnapshot()
    beginSubmission(quoteId, originalIntent)
    const key = idempotencyKey(scope, { quoteId })
    markIntentState(scope, 'PROCESSING')
    const result = await tradeApi.submit(quoteId, key)
    if (!isCurrent()) return
    if (!isTradeCreated(result))
      throw new ApiError('提交结果缺少 v1 子订单明细，请查询原报价提交状态。', 'A00005', 500, {
        operationState: 'UNKNOWN',
        retryable: true,
      })
    markIntentState(scope, 'COMPLETED')
    submissionRecovery.resolve()
    clearSavedQuote()
    if (directMode.value) clearBuyNow()
    await router.push(`/payment/${encodeURIComponent(result.paymentGroupId)}`)
  } catch (reason) {
    if (!isCurrent()) return
    markIntentState(scope, operationState(reason) || 'UNKNOWN')
    if (operationState(reason) === 'UNKNOWN' || operationState(reason) === 'PROCESSING')
      notice.value = '提交结果暂未确认。请点击“查询提交状态”，请勿重新创建订单。'
    else if (operationState(reason) === 'REJECTED') {
      submissionRecovery.resolve()
      quote.value = null
      quotedInputSnapshot.value = null
      clearSavedQuote()
      notice.value = '当前提交已明确拒绝，请检查信息并重新核价。'
    }
    error.value = errorMessage(reason)
  } finally {
    if (isCurrent()) busy.value = false
  }
}

async function recoverSubmit() {
  const isCurrent = captureContext()
  const id =
    submissionRecovery.pending.value?.quoteId ||
    quote.value?.quoteId ||
    sessionStorage.getItem(savedQuoteId)
  if (id) await recoverQuote(id)
  if (!isCurrent()) return
  const group = replacementGroup.value
  if (group) {
    try {
      const updated = await tradeApi.group(group.paymentGroupId)
      if (isCurrent()) replacementGroup.value = updated
    } catch (reason) {
      if (isCurrent()) error.value = errorMessage(reason)
    }
  }
}

watch(
  () => [session.sessionId, route.fullPath] as const,
  ([owner, path], previous) => {
    const generation = ++loadGeneration
    const previousOwner = previous?.[0]
    quoteGeneration++
    quoteController?.abort()
    quoteController = undefined
    if (quoteTimer) clearTimeout(quoteTimer)
    quoteTimer = undefined
    quoteLoading.value = false
    quoteDebouncing.value = false
    quote.value = null
    quotedInputSnapshot.value = null
    replacementGroup.value = null
    replacementReady.value = false
    requoteUncertain.value = false
    cart.value = { shopCarts: [], totalMoney: 0 }
    addresses.value = []
    addressId.value = ''
    buyNowProduct.value = undefined
    error.value = ''
    notice.value = ''
    busy.value = false

    if (previousOwner && previousOwner !== owner) {
      // Recovery markers belong to the previous account and cannot be replayed with a new token.
      submissionRecovery.resolve()
      clearSavedQuote()
      clearBuyNow()
      buyNow.value = undefined
      platformCouponId.value = ''
      pointsText.value = ''
      invoiceTitle.value = ''
      invoiceType.value = 'NONE'
      invoiceTaxNumber.value = ''
      invoiceBankName.value = ''
      invoiceBankAccount.value = ''
      invoiceCompanyAddress.value = ''
      invoiceCompanyPhone.value = ''
      shopCouponValues.value = {}
      remarks.value = {}
    }

    loading.value = Boolean(owner)
    if (owner) void load(generation, owner, path)
  },
  { immediate: true, flush: 'sync' },
)

onUnmounted(() => {
  disposed = true
  loadGeneration++
  quoteGeneration++
  quoteController?.abort()
  if (quoteTimer) clearTimeout(quoteTimer)
})
</script>

<template>
  <nav class="breadcrumb">
    <RouterLink to="/cart">购物车</RouterLink><span>/</span><span>确认订单</span>
  </nav>
  <h1><PageIcon />确认订单</h1>
  <div v-if="loading" class="detail-loading" role="status">正在加载收货地址和商品…</div>
  <PageState
    v-else-if="error && !cart.shopCarts.length && !replacementGroup && !directMode"
    title="结算信息暂时无法加载"
    :message="error"
    error
    @retry="load"
  />
  <template v-else>
    <p v-if="error && error !== pointsInputError()" class="field-error" role="alert">{{ error }}</p>
    <p v-if="notice" class="payment-note" role="status">{{ notice }}</p>
    <p v-if="submissionPending" class="payment-note" role="status">
      订单提交结果尚未确认，请先查询结果，再决定是否重试。
    </p>
    <div class="cx-checkout-layout">
      <div class="cx-checkout-main">
        <section v-if="replacementGroup" class="trade-section">
          <h2>更改未付款订单</h2>
          <p>
            待重新计算金额的订单
            {{ remainingOrderIds.length }} 个。
          </p>
          <p v-if="!replacementReady">
            重新报价仅在支付服务确认所有旧支付尝试均已关闭且未扣款后开放。
          </p>
          <button v-if="!replacementReady" class="button" :disabled="busy" @click="closeOldGroup">
            {{ busy ? '正在关闭…' : '确认关闭旧支付组' }}
          </button>
          <button class="button" :disabled="busy" @click="recoverSubmit">查询旧支付组状态</button>
        </section>
        <section class="trade-section">
          <h2>收货地址</h2>
          <RouterLink to="/account/addresses?from=checkout" class="text-button"
            >查看收货地址</RouterLink
          >
          <p v-if="!addresses.length" class="field-error">暂无收货地址，暂时无法提交订单。</p>
          <label
            v-for="address in addresses"
            :key="address.addrId"
            class="address-option"
            :class="{ selected: addressId === address.addrId }"
          >
            <input
              v-model="addressId"
              type="radio"
              name="address"
              :value="address.addrId"
              :disabled="busy || submissionPending"
            />
            <span
              ><strong>{{ address.consignee }}　{{ address.mobile }}</strong
              ><br />{{ address.province }} {{ address.city }} {{ address.area }} {{ address.addr
              }}{{ Number(address.isDefault) === 1 ? '（默认）' : '' }}</span
            >
          </label>
        </section>
        <section v-if="!replacementGroup" class="trade-section">
          <h2>商品清单</h2>
          <article v-if="directMode && buyNow && buyNowProduct" class="checkout-shop">
            <ProductImage
              :src="
                buyNowProduct.skus.find((item) => item.skuId === buyNow?.skuId)?.imgUrl ||
                buyNowProduct.mainImgUrl
              "
              :alt="buyNowProduct.name"
            />
            <div>
              <h3>{{ buyNowProduct.name }}</h3>
              <p>
                {{
                  buyNowProduct.skus.find((item) => item.skuId === buyNow?.skuId)?.skuName ||
                  '所选规格'
                }}
                × {{ buyNow.count }}
              </p>
            </div>
          </article>
          <p v-else-if="directMode">正在校验直购商品…</p>
          <p v-else-if="!selectedItems.length">购物车中没有已选商品。</p>
          <article
            v-for="shop in directMode ? [] : cart.shopCarts"
            :key="shop.shopId"
            class="checkout-shop"
          >
            <h3>{{ shop.shopName }}</h3>
            <div
              v-for="item in shop.shopCartItem.filter((row) => row.isChecked === 1)"
              :key="item.cartItemId"
              class="trade-item"
            >
              <ProductImage :src="item.imgUrl" :alt="item.spuName" />
              <div>
                <h3>{{ item.spuName }}</h3>
                <p>{{ item.skuName }} × {{ item.count }}</p>
                <p v-if="item.available !== true" class="field-error">
                  {{ item.unavailableReason || '当前商品可售状态未知，请返回购物车刷新' }}；可售库存
                  {{ item.availableStock ?? '未知' }}
                </p>
              </div>
              <span>{{ money(item.skuPriceFee) }} × {{ item.count }}</span>
            </div>
          </article>
          <p v-if="!directMode && !selectedItems.length" class="payment-note">
            请返回购物车选择商品后继续。
          </p>
        </section>
        <section class="trade-section">
          <h2>优惠、积分和发票</h2>
          <label class="form-row"
            >优惠券
            <select
              aria-label="优惠券"
              v-model="platformCouponId"
              :disabled="
                busy ||
                submissionPending ||
                !quote?.availableCoupons.some((c) => c.shopId === null && c.available)
              "
            >
              <option value="">不使用优惠券</option>
              <option
                v-for="coupon in quote?.availableCoupons.filter((c) => c.shopId === null) || []"
                :key="coupon.couponId"
                :value="coupon.couponId"
                :disabled="!coupon.available"
              >
                {{ coupon.name }}{{ !coupon.available ? '（不可用）' : '' }}
              </option>
            </select>
          </label>
          <p v-if="quote && !quote.availableCoupons.length" class="muted">暂无可用优惠券</p>
          <label
            v-for="shop in checkoutShops.filter((shop) =>
              quote?.availableCoupons.some((c) => c.shopId === shop.shopId),
            )"
            :key="shop.shopId"
            class="form-row"
            >{{ shop.shopName }}优惠券
            <select v-model="shopCouponValues[shop.shopId]" :disabled="busy || submissionPending">
              <option value="">不使用店铺优惠券</option>
              <option
                v-for="coupon in quote?.availableCoupons.filter((c) => c.shopId === shop.shopId) ||
                []"
                :key="coupon.couponId"
                :value="coupon.couponId"
                :disabled="!coupon.available"
              >
                {{ coupon.name }}
              </option>
            </select>
          </label>
          <label class="form-row"
            >使用积分
            <input
              v-model="pointsText"
              aria-label="使用积分"
              inputmode="numeric"
              type="text"
              maxlength="19"
              autocomplete="off"
              placeholder="0"
              :disabled="busy || submissionPending || !quote?.availablePoints"
              :aria-invalid="Boolean(pointsInputError())"
              :aria-describedby="pointsInputError() ? 'checkout-points-error' : undefined"
          /></label>
          <p v-if="pointsInputError()" id="checkout-points-error" class="field-error" role="alert">
            {{ pointsInputError() }}
          </p>
          <label v-for="shop in checkoutShops" :key="`remark-${shop.shopId}`" class="form-row"
            >{{ shop.shopName }} 备注
            <input
              v-model="remarks[shop.shopId]"
              maxlength="200"
              placeholder="选填"
              :disabled="busy || submissionPending"
          /></label>
          <label class="form-row"
            >发票类型
            <select
              aria-label="发票类型"
              v-model="invoiceType"
              :disabled="busy || submissionPending"
            >
              <option value="NONE">不开发票</option>
              <option value="ORDINARY">普通发票</option>
              <option value="VAT">增值税专用发票</option>
            </select></label
          >
          <template v-if="invoiceType !== 'NONE'">
            <label class="form-row"
              >发票抬头
              <input v-model="invoiceTitle" maxlength="100" :disabled="busy || submissionPending"
            /></label>
            <label class="form-row"
              >纳税人识别号
              <input
                v-model="invoiceTaxNumber"
                maxlength="30"
                :disabled="busy || submissionPending"
            /></label>
          </template>
          <template v-if="invoiceType === 'VAT'">
            <label class="form-row"
              >开户银行
              <input
                v-model="invoiceBankName"
                maxlength="100"
                :disabled="busy || submissionPending"
            /></label>
            <label class="form-row"
              >银行账户
              <input
                v-model="invoiceBankAccount"
                maxlength="40"
                :disabled="busy || submissionPending"
            /></label>
            <label class="form-row"
              >企业地址
              <input
                v-model="invoiceCompanyAddress"
                maxlength="200"
                :disabled="busy || submissionPending"
            /></label>
            <label class="form-row"
              >企业电话
              <input
                v-model="invoiceCompanyPhone"
                maxlength="30"
                :disabled="busy || submissionPending"
            /></label>
          </template>
          <p class="muted">优惠和积分抵扣以当前订单金额为准。</p>
        </section>
      </div>
      <aside class="cx-checkout-aside">
        <section
          v-if="quote"
          class="trade-section quote-preview"
          :data-quote-id="quote.quoteId"
          aria-live="polite"
        >
          <header>
            <h2>订单金额</h2>
            <span>有效至 {{ displayTime(quote.expiresAt) }}</span>
          </header>
          <p v-if="!quoteIsCurrent" class="payment-note" role="status">
            当前金额来自上一份输入；新报价确认前不能提交。
          </p>
          <article v-for="shop in quote.shops" :key="shop.shopId" class="quote-shop">
            <h3>{{ shop.shopName }}</h3>
            <div v-for="item in shop.items" :key="item.skuId" class="quote-line">
              <span>{{ item.name }} · {{ item.skuName }} × {{ item.count }}</span
              ><strong>{{ money(item.itemTotalFee) }}</strong>
            </div>
            <p>
              商品 {{ money(shop.goodsFee) }}　优惠 {{ money(shop.discountFee) }}　积分抵扣
              {{ money(shop.pointsFee) }}　运费 {{ money(shop.freightFee) }}　应付
              {{ money(shop.payableFee) }}
            </p>
          </article>
          <strong class="quote-total">合计应付 {{ money(quote.payableFee) }}</strong>
        </section>
        <div class="trade-actions">
          <button
            class="button"
            :disabled="
              busy ||
              quoteLoading ||
              submissionPending ||
              quoteDebouncing ||
              requoteUncertain ||
              !addressId ||
              (replacementGroup
                ? !replacementReady
                : directMode
                  ? !buyNow || Boolean(error)
                  : !selectedItems.length || unavailableSelected.length > 0)
            "
            @click="getQuote()"
          >
            {{
              busy
                ? '正在处理…'
                : quoteDebouncing
                  ? '等待自动报价…'
                  : quoteLoading
                    ? '正在请求报价…'
                    : replacementGroup
                      ? '重新报价'
                      : '获取报价'
            }}
          </button>
          <button
            class="button primary"
            :disabled="
              busy ||
              quoteLoading ||
              (!submissionPending && !quoteIsCurrent) ||
              notice.includes('处理中')
            "
            @click="submit"
          >
            {{ busy ? '正在提交…' : submissionPending ? '重试原提交' : '提交订单' }}
          </button>
          <button v-if="requoteUncertain" class="button" :disabled="busy" @click="recoverRequote">
            恢复原重报价
          </button>
          <button v-if="hasSavedQuote" class="button" :disabled="busy" @click="recoverSubmit">
            查询订单结果
          </button>
          <RouterLink to="/cart" class="button">返回购物车</RouterLink>
        </div>
      </aside>
    </div>
  </template>
</template>

<style scoped>
@media (max-width: 1024px), (pointer: coarse) {
  .cx-checkout-main .trade-section .form-row :is(input, select),
  .cx-checkout-layout .trade-actions .button,
  .cx-checkout-main .trade-section .text-button,
  .route-surface.cx-task-page .breadcrumb a {
    min-height: 44px;
    scroll-margin-block: 88px;
  }
  .cx-checkout-main .trade-section .form-row :is(input, select) {
    font-size: 16px;
    min-width: 0;
  }
  .route-surface.cx-task-page .breadcrumb a,
  .cx-checkout-main .trade-section .text-button {
    display: inline-flex;
    align-items: center;
    min-width: 44px;
  }
  .cx-checkout-main .trade-section .address-option > span {
    min-width: 0;
    overflow-wrap: anywhere;
  }
}
@media (max-width: 900px) {
  .cx-checkout-layout {
    display: block;
  }
  .cx-checkout-layout .cx-checkout-aside {
    position: static;
  }
  .cx-checkout-main .checkout-shop .trade-item {
    display: grid;
    grid-template-columns: 64px minmax(0, 1fr);
    align-items: start;
    gap: 6px 12px;
    overflow-wrap: anywhere;
  }
  .cx-checkout-main .checkout-shop .trade-item .product-image {
    grid-row: 1 / 3;
    width: 64px;
  }
  .cx-checkout-main .checkout-shop .trade-item > span {
    grid-column: 2;
    margin-left: 0;
  }
}
</style>
