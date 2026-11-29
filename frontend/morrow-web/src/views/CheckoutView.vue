<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError, errorMessage, operationState } from '../api/client'
import { shopApi, type Cart } from '../api/shop'
import {
  tradeApi,
  type Address,
  type PaymentGroup,
  type Quote,
  type QuoteInput,
  type RequoteInput,
} from '../api/trade'
import { closeGroupReason, idempotencyKey, markIntentState } from '../lib/trade'
import {
  buildInvoiceInput,
  invoiceValidationError,
  quoteInputMatches,
  useCheckoutSubmissionRecovery,
} from '../lib/checkout'
import { siteStorageKey } from '../lib/site'
import { money } from '../lib/money'
import PageState from '../components/PageState.vue'
import ProductImage from '../components/ProductImage.vue'

const route = useRoute(),
  router = useRouter()
const cart = ref<Cart>({ shopCarts: [], totalMoney: 0 })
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
const savedQuoteId = siteStorageKey('checkout.quoteId')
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

function quoteInput(): QuoteInput {
  const shopCouponIds = Object.fromEntries(
    Object.entries(shopCouponValues.value)
      .filter(([, id]) => id.trim())
      .map(([shopId, id]) => [shopId, id.trim()]),
  )
  const points = pointsText.value.trim() ? Number(pointsText.value) : undefined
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

function restorePendingInput() {
  const input = submissionRecovery.pending.value?.input
  if (!input) return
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

watch(
  () => JSON.stringify(quoteInput()),
  () => {
    if (
      !submissionPending.value &&
      quote.value &&
      !quoteInputMatches(quotedInputSnapshot.value, quoteInput())
    ) {
      quote.value = null
      quotedInputSnapshot.value = null
      sessionStorage.removeItem(savedQuoteId)
      notice.value = '结算信息已修改，请重新获取报价。'
    }
  },
  { flush: 'sync' },
)

async function recoverQuote(quoteId: string) {
  try {
    const recovery = await tradeApi.quoteRecovery(quoteId)
    if (recovery.status === 'SUBMITTED' && recovery.trade?.paymentGroupId) {
      submissionRecovery.resolve()
      markIntentState(`checkout-submit-${quoteId}`, 'COMPLETED')
      sessionStorage.removeItem(savedQuoteId)
      await router.replace(`/payment/${encodeURIComponent(recovery.trade.paymentGroupId)}`)
      return
    }
    if (recovery.status === 'VALID' && recovery.quote) {
      quote.value = recovery.quote
      quotedInputSnapshot.value = JSON.stringify(
        submissionRecovery.pending.value?.input || quoteInput(),
      )
      if (submissionPending.value)
        notice.value = '原提交尚待确认，当前只可重试同一次提交或继续查询。'
      if (replacementGroup.value) {
        requoteUncertain.value = false
        sessionStorage.removeItem(
          siteStorageKey(`requote.unknown.${replacementGroup.value.paymentGroupId}`),
        )
      }
    } else if (recovery.status === 'SUBMITTING') {
      submissionRecovery.begin(quoteId, quoteInput())
      notice.value = '提交仍在处理中。请继续查询同一报价状态，暂不重复提交。'
    } else if (recovery.status === 'REJECTED') {
      submissionRecovery.resolve()
      quote.value = null
      quotedInputSnapshot.value = null
      sessionStorage.removeItem(savedQuoteId)
      notice.value = '上次提交已明确拒绝。请检查信息并重新报价。'
      markIntentState(`checkout-submit-${quoteId}`, 'REJECTED')
    } else if (submissionPending.value) {
      notice.value = '原报价已到期，提交结果仍需核对。请重试原提交或继续查询，不要创建新订单。'
    } else {
      sessionStorage.removeItem(savedQuoteId)
      quote.value = null
      quotedInputSnapshot.value = null
      notice.value = '报价已过期，请重新核价。'
    }
  } catch (reason) {
    if (operationState(reason) === 'UNKNOWN' || operationState(reason) === 'PROCESSING')
      notice.value = '报价状态暂未确认。请查询同一报价，不要重新创建提交意图。'
    else error.value = errorMessage(reason)
  }
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const [cartData, addressData] = await Promise.all([shopApi.cart(), tradeApi.addresses()])
    cart.value = cartData
    addresses.value = addressData || []
    addressId.value =
      addresses.value.find((item) => item.isDefault === true || item.isDefault === 1)?.addrId ||
      addresses.value[0]?.addrId ||
      ''
    for (const shop of cart.value.shopCarts) shopCouponValues.value[shop.shopId] ||= ''
    restorePendingInput()
    const replacementId = typeof route.query.replacement === 'string' ? route.query.replacement : ''
    if (replacementId) {
      replacementGroup.value = await tradeApi.group(replacementId)
      replacementReady.value = route.query.replacementReady === '1'
      const pendingRequote = sessionStorage.getItem(
        siteStorageKey(`requote.unknown.${replacementId}`),
      )
      if (pendingRequote) {
        requoteUncertain.value = true
        notice.value =
          '重新报价的请求结果尚未确认。当前契约没有 TRD-004 的恢复标识，已锁住重复请求。'
      }
    }
    const recoveredQuoteId = typeof route.query.quoteId === 'string' ? route.query.quoteId : ''
    if (recoveredQuoteId) await recoverQuote(recoveredQuoteId)
    const previousQuote =
      submissionRecovery.pending.value?.quoteId || sessionStorage.getItem(savedQuoteId)
    if (previousQuote && !replacementId && !recoveredQuoteId) await recoverQuote(previousQuote)
  } catch (reason) {
    error.value = errorMessage(reason)
  } finally {
    loading.value = false
  }
}

async function getQuote() {
  if (submissionPending.value) {
    notice.value = '原提交结果尚未确定，请先恢复同一报价。'
    return
  }
  if (busy.value || !addressId.value) return
  if (replacementGroup.value && requoteUncertain.value) {
    notice.value =
      '重新报价结果仍未知。请查询旧支付组；在获得 replacementQuoteId 前不会再次发送 TRD-004。'
    return
  }
  if (!replacementGroup.value && (!selectedItems.value.length || unavailableSelected.value.length))
    return
  const body = quoteInput()
  const invoiceError = invoiceValidationError(body.invoice)
  if (invoiceError) {
    error.value = invoiceError
    return
  }
  if (!Number.isSafeInteger(body.points ?? 0) || (body.points ?? 0) < 0) {
    error.value = '积分必须是非负整数。'
    return
  }
  const inputSnapshot = JSON.stringify(body)
  busy.value = true
  error.value = ''
  notice.value = ''
  quote.value = null
  sessionStorage.removeItem(savedQuoteId)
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
      result = await tradeApi.requote(replacement)
      sessionStorage.removeItem(requoteMarker)
      requoteUncertain.value = false
    } else result = await tradeApi.quote(body)
    if (!quoteInputMatches(inputSnapshot, quoteInput())) {
      notice.value = '结算信息已变化，请重新获取报价。'
      return
    }
    quote.value = result
    quotedInputSnapshot.value = inputSnapshot
    sessionStorage.setItem(savedQuoteId, result.quoteId)
  } catch (reason) {
    if (
      replacementGroup.value &&
      (operationState(reason) === 'UNKNOWN' || operationState(reason) === 'PROCESSING')
    ) {
      requoteUncertain.value = true
      notice.value =
        '重新报价结果暂未确认。当前契约没有 TRD-004 的恢复标识，已禁止重复请求；请查询旧支付组或等待服务端提供 replacementQuoteId。'
    } else if (replacementGroup.value)
      sessionStorage.removeItem(
        siteStorageKey(`requote.unknown.${replacementGroup.value.paymentGroupId}`),
      )
    error.value = errorMessage(reason)
  } finally {
    busy.value = false
  }
}

async function closeOldGroup() {
  const group = replacementGroup.value
  if (!group || busy.value || replacementReady.value) return
  const scope = `close-group-${group.paymentGroupId}`
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    const payload = { version: group.version, reason: closeGroupReason }
    const key = idempotencyKey(scope, payload)
    markIntentState(scope, 'PROCESSING')
    const closed = await tradeApi.closeGroup(group.paymentGroupId, payload, key)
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
      await recoverQuote(closed.replacementQuoteId)
      return
    }
    if (!closed.canRequote)
      notice.value = '旧支付组已收到关闭请求，待支付服务确认全部支付尝试后才能重新报价。'
  } catch (reason) {
    markIntentState(scope, operationState(reason) || 'UNKNOWN')
    notice.value =
      operationState(reason) === 'UNKNOWN' || operationState(reason) === 'PROCESSING'
        ? '关闭结果暂未确认。请重新查询支付组状态，沿用同一关闭意图。'
        : ''
    error.value = errorMessage(reason)
  } finally {
    busy.value = false
  }
}

async function submit() {
  const quoteId = submissionRecovery.pending.value?.quoteId || quote.value?.quoteId
  if (!quoteId || busy.value) return
  if (!submissionPending.value && !quoteInputMatches(quotedInputSnapshot.value, quoteInput())) {
    quote.value = null
    notice.value = '结算信息已变化，请重新获取报价。'
    return
  }
  const scope = `checkout-submit-${quoteId}`
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    submissionRecovery.begin(quoteId, quoteInput())
    const key = idempotencyKey(scope, { quoteId })
    markIntentState(scope, 'PROCESSING')
    const result = await tradeApi.submit(quoteId, key)
    if (!result.paymentGroupId)
      throw new ApiError('服务未返回支付组，请查询报价提交状态。', 'A00005', 500, {
        operationState: 'UNKNOWN',
        retryable: true,
      })
    markIntentState(scope, 'COMPLETED')
    submissionRecovery.resolve()
    sessionStorage.removeItem(savedQuoteId)
    await router.push(`/payment/${encodeURIComponent(result.paymentGroupId)}`)
  } catch (reason) {
    markIntentState(scope, operationState(reason) || 'UNKNOWN')
    if (operationState(reason) === 'UNKNOWN' || operationState(reason) === 'PROCESSING')
      notice.value = '提交结果暂未确认。请点击“查询提交状态”，后续只沿用本报价和同一幂等键。'
    else if (operationState(reason) === 'REJECTED') {
      submissionRecovery.resolve()
      quote.value = null
      quotedInputSnapshot.value = null
      sessionStorage.removeItem(savedQuoteId)
      notice.value = '当前提交已明确拒绝，请检查信息并重新核价。'
    }
    error.value = errorMessage(reason)
  } finally {
    busy.value = false
  }
}

async function recoverSubmit() {
  const id =
    submissionRecovery.pending.value?.quoteId ||
    quote.value?.quoteId ||
    sessionStorage.getItem(savedQuoteId)
  if (id) await recoverQuote(id)
  if (replacementGroup.value) {
    try {
      replacementGroup.value = await tradeApi.group(replacementGroup.value.paymentGroupId)
    } catch (reason) {
      error.value = errorMessage(reason)
    }
  }
}

onMounted(load)
</script>

<template>
  <nav class="breadcrumb">
    <RouterLink to="/cart">购物车</RouterLink><span>/</span><span>确认订单</span>
  </nav>
  <h1>确认订单</h1>
  <div v-if="loading" class="detail-loading" role="status">正在加载收货地址和商品…</div>
  <PageState
    v-else-if="error && !cart.shopCarts.length && !replacementGroup"
    title="结算信息暂时无法加载"
    :message="error"
    error
    @retry="load"
  />
  <template v-else>
    <p v-if="error" class="field-error" role="alert">{{ error }}</p>
    <p v-if="notice" class="payment-note" role="status">{{ notice }}</p>
    <p v-if="submissionPending" class="payment-note" role="status">
      报价
      {{ submissionRecovery.pending.value?.quoteId }}
      的提交结果尚未确定，结算信息已锁定。请重试原提交或查询同一报价状态。
    </p>
    <section v-if="replacementGroup" class="trade-section">
      <h2>更改未付款订单</h2>
      <p>
        旧支付组 {{ replacementGroup.paymentGroupId }}；待重新报价订单
        {{ remainingOrderIds.length }} 个。
      </p>
      <p v-if="!replacementReady">重新报价仅在支付服务确认所有旧支付尝试均已关闭且未扣款后开放。</p>
      <button v-if="!replacementReady" class="button" :disabled="busy" @click="closeOldGroup">
        {{ busy ? '正在关闭…' : '确认关闭旧支付组' }}
      </button>
      <button class="button" :disabled="busy" @click="recoverSubmit">查询旧支付组状态</button>
    </section>
    <section class="trade-section">
      <h2>收货地址</h2>
      <p v-if="!addresses.length" class="field-error">暂无收货地址，请先在会员中心添加地址。</p>
      <label v-for="address in addresses" :key="address.addrId" class="address-option">
        <input
          v-model="addressId"
          type="radio"
          name="address"
          :value="address.addrId"
          :disabled="busy || submissionPending"
        />
        <span
          >{{ address.consignee }}　{{ address.mobile }}　{{ address.province }} {{ address.city }}
          {{ address.area }} {{ address.addr
          }}{{ address.isDefault === true || address.isDefault === 1 ? '（默认）' : '' }}</span
        >
      </label>
    </section>
    <section v-if="!replacementGroup" class="trade-section">
      <h2>商品清单</h2>
      <p v-if="!selectedItems.length">购物车中没有已选商品。</p>
      <article v-for="shop in cart.shopCarts" :key="shop.shopId" class="checkout-shop">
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
      <p v-if="!selectedItems.length" class="payment-note">请返回购物车选择商品后继续。</p>
    </section>
    <section class="trade-section">
      <h2>优惠、积分和发票</h2>
      <label class="form-row"
        >平台券实例ID
        <input
          v-model="platformCouponId"
          inputmode="numeric"
          autocomplete="off"
          placeholder="选填"
          :disabled="busy || submissionPending"
      /></label>
      <label v-for="shop in cart.shopCarts" :key="shop.shopId" class="form-row"
        >{{ shop.shopName }} 店铺券实例ID
        <input
          v-model="shopCouponValues[shop.shopId]"
          inputmode="numeric"
          autocomplete="off"
          placeholder="选填"
          :disabled="busy || submissionPending"
      /></label>
      <label class="form-row"
        >使用积分
        <input
          v-model="pointsText"
          inputmode="numeric"
          type="number"
          min="0"
          step="1"
          placeholder="0"
          :disabled="busy || submissionPending"
      /></label>
      <label v-for="shop in cart.shopCarts" :key="`remark-${shop.shopId}`" class="form-row"
        >{{ shop.shopName }} 备注
        <input
          v-model="remarks[shop.shopId]"
          maxlength="200"
          placeholder="选填"
          :disabled="busy || submissionPending"
      /></label>
      <label class="form-row"
        >发票类型
        <select v-model="invoiceType" :disabled="busy || submissionPending">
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
          <input v-model="invoiceTaxNumber" maxlength="30" :disabled="busy || submissionPending"
        /></label>
      </template>
      <template v-if="invoiceType === 'VAT'">
        <label class="form-row"
          >开户银行
          <input v-model="invoiceBankName" maxlength="100" :disabled="busy || submissionPending"
        /></label>
        <label class="form-row"
          >银行账户
          <input v-model="invoiceBankAccount" maxlength="40" :disabled="busy || submissionPending"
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
          <input v-model="invoiceCompanyPhone" maxlength="30" :disabled="busy || submissionPending"
        /></label>
      </template>
      <p class="muted">优惠券可用性和实际抵扣以服务器报价为准；金额与积分均按接口整数传输。</p>
    </section>
    <div class="trade-actions">
      <button
        class="button"
        :disabled="
          busy ||
          submissionPending ||
          requoteUncertain ||
          !addressId ||
          (replacementGroup
            ? !replacementReady
            : !selectedItems.length || unavailableSelected.length > 0)
        "
        @click="getQuote"
      >
        {{ busy ? '正在处理…' : replacementGroup ? '重新报价' : '获取报价' }}
      </button>
      <button
        v-if="quote || submissionPending"
        class="button primary"
        :disabled="busy || notice.includes('处理中')"
        @click="submit"
      >
        {{ busy ? '正在提交…' : submissionPending ? '重试原提交' : '提交本次报价' }}
      </button>
      <button v-if="hasSavedQuote" class="button" :disabled="busy" @click="recoverSubmit">
        查询同一报价状态
      </button>
      <RouterLink to="/cart" class="button">返回购物车</RouterLink>
    </div>
    <section v-if="quote" class="trade-section quote-preview" aria-live="polite">
      <header>
        <h2>服务器报价</h2>
        <span>报价 {{ quote.quoteId }} · 有效至 {{ quote.expiresAt }}</span>
      </header>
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
  </template>
</template>
