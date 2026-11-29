<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { readBuyNow } from '../lib/buy-now'
import { useCart } from '../stores/cart'
import { prototypeMode } from '../lib/mode'
import { portalApi } from '../portal/api'
import { shopApi, type Id } from '../api/shop'
import { tradeApi, type Address, type Quote, type QuoteInput } from '../api/trade'
import { ambiguousResult, errorMessage } from '../api/client'
import { displayTime, idempotencyKey } from '../lib/trade'
import { money } from '../lib/money'
import PageState from '../components/PageState.vue'
import ProductImage from '../components/ProductImage.vue'
import FeeBreakdown from '../components/FeeBreakdown.vue'
const router = useRouter(),
  route = useRoute(),
  cartStore = useCart()
const direct = route.query.source === 'buy-now'
const buyNowItem = direct ? readBuyNow() : undefined
const hasItems = computed(() => (direct ? Boolean(buyNowItem) : cartIds.value.length > 0))
const addresses = ref<Address[]>([]),
  selected = ref(''),
  cartIds = ref<Id[]>([]),
  quote = ref<Quote>()
const loading = ref(true),
  quoting = ref(false),
  submitting = ref(false),
  error = ref(''),
  quoteError = ref(''),
  submitError = ref('')
const couponId = ref(''),
  points = ref(0),
  benefits = ref<{ coupons: any[]; points: number }>({ coupons: [], points: 0 })
const remarks = ref<Record<string, string>>({}),
  invoice = ref<NonNullable<QuoteInput['invoice']>>({ type: 'NONE' })
const changed = ref(false),
  uncertain = ref(false)
const pendingStorageKey = 'morrow.checkout.pendingQuoteId'
const pendingQuoteId = ref(sessionStorage.getItem(pendingStorageKey) || '')
const pointsValid = computed(
  () =>
    Number.isSafeInteger(points.value) &&
    points.value >= 0 &&
    points.value <= benefits.value.points,
)
const invoiceValid = computed(
  () =>
    invoice.value.type === 'NONE' ||
    Boolean(
      invoice.value.title?.trim() &&
      invoice.value.taxNumber?.trim() &&
      (invoice.value.type !== 'VAT' ||
        (invoice.value.bankName?.trim() &&
          invoice.value.bankAccount?.trim() &&
          invoice.value.companyAddress?.trim() &&
          invoice.value.companyPhone?.trim())),
    ),
)
let controller: AbortController | undefined
let revision = 0
let debounce: ReturnType<typeof setTimeout> | undefined
let expiryTimer: ReturnType<typeof setTimeout> | undefined
async function load() {
  loading.value = true
  error.value = ''
  try {
    const [result, cart] = await Promise.all([
      tradeApi.addresses(),
      direct ? Promise.resolve({ shopCarts: [], totalMoney: 0 }) : shopApi.cart(),
    ])
    if (prototypeMode) {
      const member = await portalApi.member('checkout-benefits')
      benefits.value = {
        coupons: member.coupons.filter((c: any) => c.status === '可使用'),
        points: member.profile.points,
      }
    }
    addresses.value = result || []
    cartIds.value = cart.shopCarts
      .flatMap((shop) => shop.shopCartItem)
      .filter((item) => item.isChecked === 1)
      .map((item) => item.cartItemId)
    selected.value = String(
      (result.find((address) => address.isDefault === 1) || result[0])?.addrId || '',
    )
  } catch (reason) {
    error.value = errorMessage(reason)
  } finally {
    loading.value = false
  }
  if (selected.value && hasItems.value) await refreshQuote()
}
async function refreshQuote() {
  clearTimeout(debounce)
  if (!selected.value || !hasItems.value || submitting.value || uncertain.value) return
  if (!pointsValid.value) {
    quoteError.value = '积分须为可用余额内的非负整数。'
    return
  }
  if (!invoiceValid.value) {
    quoteError.value = '请补全发票信息。'
    return
  }
  controller?.abort()
  const current = new AbortController(),
    version = ++revision
  controller = current
  quoting.value = true
  changed.value = true
  quoteError.value = ''
  submitError.value = ''
  const input = {
    addressId: selected.value,
    remarksByShop: { ...remarks.value },
    invoice: { ...invoice.value },
    ...(couponId.value ? { couponId: couponId.value } : {}),
    ...(points.value ? { points: points.value } : {}),
  }
  try {
    const result = direct
      ? await tradeApi.buyNowQuote(
          { ...input, skuId: buyNowItem!.skuId, count: buyNowItem!.count },
          current.signal,
        )
      : await tradeApi.quote({ ...input, cartItemIds: [...cartIds.value] }, current.signal)
    if (current.signal.aborted || version !== revision) return
    if (!result.quoteId || !Number.isSafeInteger(result.payableFee) || !result.shops?.length)
      throw new Error('报价信息不完整，请重新获取。')
    if (
      !Number.isFinite(new Date(result.expiresAt).getTime()) ||
      new Date(result.expiresAt).getTime() <= Date.now()
    )
      throw new Error('报价已过期，请重新获取。')
    quote.value = result
    changed.value = false
    clearTimeout(expiryTimer)
    const lifetime = new Date(result.expiresAt).getTime() - Date.now()
    if (lifetime > 0 && lifetime < 2147483647)
      expiryTimer = setTimeout(() => {
        if (!submitting.value && !uncertain.value) {
          changed.value = true
          void refreshQuote()
        }
      }, lifetime)
  } catch (reason) {
    if (!current.signal.aborted && version === revision) quoteError.value = errorMessage(reason)
  } finally {
    if (version === revision) quoting.value = false
  }
}
watch(
  [selected, invoice, remarks, couponId, points],
  () => {
    if (loading.value || submitting.value || uncertain.value) return
    changed.value = true
    revision++
    controller?.abort()
    quoting.value = false
    clearTimeout(debounce)
    debounce = setTimeout(refreshQuote, 400)
  },
  { deep: true, flush: 'sync' },
)
async function submit() {
  if (
    (!quote.value && !pendingQuoteId.value) ||
    changed.value ||
    quoting.value ||
    submitting.value ||
    !invoiceValid.value ||
    !pointsValid.value
  )
    return
  if (!uncertain.value && quote.value && new Date(quote.value.expiresAt).getTime() <= Date.now()) {
    changed.value = true
    await refreshQuote()
    return
  }
  submitting.value = true
  submitError.value = ''
  const quoteId = quote.value?.quoteId || pendingQuoteId.value
  sessionStorage.setItem(pendingStorageKey, quoteId)
  try {
    const result = await tradeApi.submit(quoteId, idempotencyKey(`checkout.${quoteId}`))
    if (!result.paymentGroupId) throw new Error('下单结果暂未确认，请使用同一报价重试。')
    sessionStorage.removeItem(pendingStorageKey)
    pendingQuoteId.value = ''
    void cartStore.refresh()
    await router.replace(`/payment/${encodeURIComponent(result.paymentGroupId)}`)
  } catch (reason) {
    uncertain.value = ambiguousResult(reason)
    submitError.value = uncertain.value
      ? `${errorMessage(reason)} 重试将查询或恢复同一次提交。`
      : errorMessage(reason)
    if (!uncertain.value) {
      sessionStorage.removeItem(pendingStorageKey)
      pendingQuoteId.value = ''
      changed.value = true
      if (!quote.value) await load()
    }
  } finally {
    submitting.value = false
  }
}
onMounted(() => {
  if (pendingQuoteId.value) {
    loading.value = false
    uncertain.value = true
  } else load()
})
onUnmounted(() => {
  revision++
  clearTimeout(debounce)
  clearTimeout(expiryTimer)
  controller?.abort()
})
</script>
<template>
  <nav class="breadcrumb">
    <RouterLink v-if="direct && buyNowItem" :to="`/products/${buyNowItem.spuId}`"
      >商品详情</RouterLink
    ><RouterLink v-else to="/cart">购物车</RouterLink><span>/</span><span>确认订单</span>
  </nav>
  <h1>确认订单</h1>
  <section v-if="pendingQuoteId && !quote" class="trade-section">
    <h2>上次下单结果尚未确认</h2>
    <p>可以安全重试，不会重复下单。</p>
    <p v-if="submitError" class="field-error" role="alert">{{ submitError }}</p>
    <button class="button primary" :disabled="submitting" @click="submit">
      {{ submitting ? '正在查询…' : '重试本次提交' }}</button><RouterLink
      to="/orders"
      class="button"
      >查看订单</RouterLink
    >
  </section>
  <div v-else-if="loading" class="detail-loading" role="status">正在加载结算信息…</div>
  <PageState v-else-if="error" title="结算信息暂时无法加载" :message="error" error @retry="load" />
  <PageState v-else-if="!hasItems" title="请先选择要结算的商品"
    ><RouterLink to="/cart" class="button primary">返回购物车</RouterLink></PageState
  >
  <PageState
    v-else-if="!addresses.length"
    title="还没有收货地址"
    message="请先添加收货地址后再结算。"
    ><RouterLink to="/account/addresses" class="button">添加收货地址</RouterLink></PageState
  >
  <div v-else class="checkout-layout">
    <div class="checkout-sections">
      <section class="trade-section">
        <div class="results-heading">
          <h2>收货地址</h2>
          <RouterLink to="/account/addresses">管理地址</RouterLink>
        </div>
        <div class="address-list">
          <label
            v-for="address in addresses"
            :key="address.addrId"
            :class="{ selected: selected === String(address.addrId) }"
            ><input
              v-model="selected"
              type="radio"
              name="address"
              :value="String(address.addrId)"
              :disabled="submitting || uncertain"
            />
            <div>
              <strong>{{ address.consignee }}</strong><span>{{ address.mobile }}</span>
              <p>{{ address.province }} {{ address.city }} {{ address.area }} {{ address.addr }}</p>
            </div>
            <span v-if="address.isDefault === 1" class="default-address">默认</span>
            <span v-if="selected === String(address.addrId)" class="address-selected"
              ><svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path
                  d="m6 12 4 4 8-8"
                  stroke="currentColor"
                  stroke-width="2"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                /></svg
              ><span class="sr-only">已选中</span></span
            ></label
          >
        </div>
      </section>
      <section class="trade-section">
        <template v-if="prototypeMode"
          ><h2>优惠与积分</h2>
          <div class="checkout-benefits">
            <label
              >优惠券<select
                v-model="couponId"
                aria-label="优惠券"
                :disabled="submitting || uncertain"
              >
                <option value="">不使用优惠券</option>
                <option v-for="coupon in benefits.coupons" :key="coupon.id" :value="coupon.id">
                  {{ coupon.name }} · 满 {{ coupon.threshold }} 减 {{ coupon.amount }}
                </option>
              </select></label
            ><label
              >使用积分<input
                v-model.number="points"
                aria-label="使用积分"
                type="number"
                min="0"
                :max="benefits.points"
                step="1"
                :disabled="submitting || uncertain"
              />可用 {{ benefits.points }} 积分</label
            >
          </div></template
        >
        <h2>发票</h2>
        <label class="form-field"
          ><span>发票类型</span
          ><select v-model="invoice.type" aria-label="发票类型" :disabled="submitting || uncertain">
            <option value="NONE">不开发票</option>
            <option value="ORDINARY">普通发票</option>
            <option value="VAT">增值税专用发票</option>
          </select></label
        ><template v-if="invoice.type !== 'NONE'"
          ><label class="form-field"
            ><span>发票抬头</span
            ><input
              v-model="invoice.title"
              maxlength="100"
              :disabled="submitting || uncertain" /></label
          ><label class="form-field"
            ><span>纳税人识别号</span
            ><input
              v-model="invoice.taxNumber"
              maxlength="30"
              :disabled="submitting || uncertain" /></label
          ><template v-if="invoice.type === 'VAT'"
            ><label
              v-for="field in [
                { key: 'bankName', label: '开户银行' },
                { key: 'bankAccount', label: '银行账号' },
                { key: 'companyAddress', label: '注册地址' },
                { key: 'companyPhone', label: '注册电话' },
              ]"
              :key="field.key"
              class="form-field"
              ><span>{{ field.label }}</span
              ><input
                v-model="(invoice as Record<string, string>)[field.key]"
                maxlength="100"
                :disabled="submitting || uncertain" /></label></template
        ></template>
      </section>
      <p v-if="quoting" class="muted" role="status">正在更新金额…</p>
      <PageState
        v-else-if="quoteError"
        title="暂时无法获取报价"
        :message="quoteError"
        error
        @retry="refreshQuote"
      />
      <section v-for="shop in quote?.shops || []" :key="shop.shopId" class="trade-section">
        <h2>{{ shop.shopName }}</h2>
        <div v-for="item in shop.items" :key="item.skuId" class="trade-item">
          <ProductImage :src="item.imgUrl" :alt="item.name" />
          <div>
            <h3>{{ item.name }}</h3>
            <p>{{ item.skuName }}</p>
          </div>
          <span>{{ money(item.unitPriceFee) }} × {{ item.count }}</span
          ><strong>{{ money(item.itemTotalFee) }}</strong>
        </div>
        <details class="shop-message">
          <summary>给这家店留言（选填）</summary>
          <label class="form-field"
            ><span class="sr-only">给{{ shop.shopName }}留言</span
            ><input
              v-model="remarks[String(shop.shopId)]"
              maxlength="200"
              placeholder="选填"
              :disabled="submitting || uncertain"
          /></label>
        </details>
      </section>
    </div>
    <aside class="checkout-total trade-section">
      <h2>费用明细</h2>
      <FeeBreakdown v-if="quote" :fees="quote" />
      <p v-else class="muted">获取最新报价后确认金额。</p>
      <p v-if="quote" class="muted">报价有效至 {{ displayTime(quote.expiresAt) }}</p>
      <p v-if="changed" class="muted" role="status">
        {{ invoiceValid ? '金额更新后即可提交订单。' : '请补全发票信息。' }}
      </p>
      <p v-if="submitError" class="field-error" role="alert">{{ submitError }}</p>
      <button
        v-if="(quoteError || submitError) && !uncertain"
        class="button"
        :disabled="quoting || submitting || !invoiceValid || !pointsValid"
        @click="refreshQuote"
      >
        {{ quoting ? '正在更新…' : '重新获取报价' }}</button><button
        class="button primary"
        :disabled="!quote || changed || quoting || submitting || !invoiceValid || !pointsValid"
        @click="submit"
      >
        {{ submitting ? '正在提交…' : uncertain ? '重试本次提交' : '提交订单' }}
      </button>
    </aside>
  </div>
</template>
