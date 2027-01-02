<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElInputNumber } from 'element-plus'
import 'element-plus/es/components/input-number/style/css'
import { shopApi, type Product, type ProductDetail, type Sku } from '../api/shop'
import { errorMessage, operationState } from '../api/client'
import { consumerCenter, type Coupon } from '../api/consumer-center'
import { publicCommerceApi, type ShopHeader } from '../api/public-commerce'
import { sendConsumerIntent } from '../live/useConsumerProjection'
import { siteStorageKey } from '../lib/site'
import { prototypeMode } from '../lib/mode'
import { portalApi } from '../portal/api'
import { money } from '../lib/money'
import { saveBuyNow } from '../lib/buy-now'
import { useCart } from '../stores/cart'
import { useSession } from '../stores/session'
import ProductImage from '../components/ProductImage.vue'
import ConsumerShopSummary from '../components/ConsumerShopSummary.vue'
import PageState from '../components/PageState.vue'
import { Expand, ShoppingCart, Close, ArrowLeft, ArrowRight } from '../consumer/icons'
import ShopIcon from '../components/ShopIcon.vue'
import PublicReviews from '../components/PublicReviews.vue'
import { useCouponRecovery } from '../consumer/useCouponRecovery'
import { consumerPromotions, fen } from '../consumer/promotions'
import ConsumerProductCard from '../components/ConsumerProductCard.vue'
const promotions = consumerPromotions
const productCoupons = ref<Coupon[]>([])
const couponRecovery = useCouponRecovery(() =>
  productCoupons.value.map((coupon) => coupon.couponId),
)
const promises = ref<ShopHeader['servicePromises']>([])
const couponBusy = ref('')
const couponMessage = ref('')
const couponReadError = ref(''),
  policyError = ref(''),
  promotionLoading = ref(false)
const pendingCouponKey = siteStorageKey('product.pendingCouponLogin')
let promotionRequest: AbortController | undefined
async function loadProductPromotions() {
  promotionRequest?.abort()
  productCoupons.value = []
  promises.value = []
  couponMessage.value = ''
  couponReadError.value = ''
  policyError.value = ''
  promotionLoading.value = false
  if (prototypeMode) return
  const current = new AbortController()
  promotionRequest = current
  const item = product.value
  const owner = session.sessionId
  if (!item || String(item.spuId) !== String(route.params.id)) return
  const id = String(item.spuId)
  promotionLoading.value = true
  const jobs: Promise<void>[] = [
    consumerCenter
      .productCoupons(id, session.loggedIn, current.signal)
      .then((result) => {
        if (!current.signal.aborted && owner === session.sessionId)
          productCoupons.value = result.list
      })
      .catch((reason) => {
        if (!current.signal.aborted && owner === session.sessionId)
          couponReadError.value = errorMessage(reason)
      }),
  ]
  if (item.shopId)
    jobs.push(
      publicCommerceApi
        .shop(String(item.shopId), current.signal, id)
        .then((result) => {
          if (!current.signal.aborted) promises.value = result.servicePromises
        })
        .catch((reason) => {
          if (!current.signal.aborted && owner === session.sessionId)
            policyError.value = errorMessage(reason)
        }),
    )
  await Promise.all(jobs)
  if (current.signal.aborted || owner !== session.sessionId) return
  promotionLoading.value = false
  if (session.loggedIn) {
    const raw = sessionStorage.getItem(pendingCouponKey)
    if (raw) {
      sessionStorage.removeItem(pendingCouponKey)
      try {
        const pending = JSON.parse(raw)
        const candidate = productCoupons.value.find(
          (coupon) => coupon.couponId === pending.couponId,
        )
        if (
          pending.spuId === id &&
          pending.expires > Date.now() &&
          candidate &&
          candidate.canClaim !== false
        )
          void claimProductCoupon(candidate)
      } catch {}
    }
  }
}
async function claimProductCoupon(coupon: Coupon) {
  if (couponBusy.value) return
  if (!session.loggedIn) {
    sessionStorage.setItem(
      pendingCouponKey,
      JSON.stringify({
        spuId: String(route.params.id),
        couponId: coupon.couponId,
        expires: Date.now() + 300000,
      }),
    )
    await router.push({ name: 'login', query: { redirect: route.fullPath } })
    return
  }
  if (coupon.canClaim === false && !couponRecovery.pending.value[coupon.couponId]) return
  const owner = session.sessionId,
    spuId = String(route.params.id)
  couponBusy.value = coupon.couponId
  couponMessage.value = ''
  try {
    await sendConsumerIntent(
      `coupon-claim.${coupon.couponId}`,
      { id: coupon.couponId },
      async (body, key) => {
        const response = await consumerCenter.claim(body.id, key)
        if (!response?.couponInstanceId || response.couponId !== body.id)
          throw new Error('领取结果待确认，请重试或查看我的优惠券。')
        return response
      },
    )
    if (owner !== session.sessionId || spuId !== String(route.params.id)) return
    await loadProductPromotions()
    couponMessage.value = '领取成功'
  } catch (reason) {
    if (owner === session.sessionId && spuId === String(route.params.id)) {
      couponMessage.value = errorMessage(reason)
      await couponRecovery.refresh()
    }
  } finally {
    couponBusy.value = ''
  }
}
const related = ref<Product[]>([])
let relatedController: AbortController | undefined
const route = useRoute(),
  router = useRouter(),
  session = useSession(),
  cartStore = useCart()
const product = ref<ProductDetail>(),
  sku = ref<Sku>(),
  quantity = ref<number | undefined>(1),
  picture = ref(''),
  detailTab = ref(!prototypeMode && route.query.reviews === 'detail' ? '买家评价' : '商品详情'),
  shareNotice = ref('')
function selectDetailTab(tab: string) {
  detailTab.value = tab
  if (prototypeMode) return
  const reviews = tab === '买家评价' ? 'detail' : undefined
  if (route.query.reviews !== reviews) {
    void router.replace({ query: { ...route.query, reviews }, hash: route.hash })
  }
}
watch(
  () => route.params.id,
  () => {
    detailTab.value = !prototypeMode && route.query.reviews === 'detail' ? '买家评价' : '商品详情'
  },
)
const loading = ref(true),
  error = ref(''),
  actionError = ref(''),
  success = ref(false),
  saving = ref(false)
const added = ref<{ name: string; count: number; image: string }>()
const cartUncertainKey = siteStorageKey('pendingCartUnknown')
const guestCartSelectionKey = siteStorageKey('product.guestCartSelection')
const cartUncertain = ref(Boolean(sessionStorage.getItem(cartUncertainKey)))
const favoriteSelected = ref(false),
  favoriteKnown = ref(false),
  favoriteBusy = ref(false),
  favoriteNotice = ref(''),
  favoriteError = ref('')
const images = computed(() => [
  ...new Set(
    [product.value?.mainImgUrl, ...(product.value?.imgUrls?.split(',') || [])].filter(
      Boolean,
    ) as string[],
  ),
])
const marketPrice = computed(() => sku.value?.marketPriceFee ?? product.value?.marketPriceFee)
let disposed = false
let controller: AbortController | undefined
let favoriteRequest: AbortController | undefined
async function load() {
  controller?.abort()
  const current = new AbortController()
  controller = current
  loading.value = true
  error.value = ''
  success.value = false
  actionError.value = ''
  cartUncertain.value = Boolean(sessionStorage.getItem(cartUncertainKey))
  sku.value = undefined
  quantity.value = 1
  try {
    const result = await shopApi.product(String(route.params.id), current.signal)
    if (current.signal.aborted) return
    if (!result?.spuId) throw new Error('商品不存在或已下架。')
    product.value = result
    picture.value = result.mainImgUrl
    const available = result.skus?.filter((item) => item.stock > 0) || []
    if (available.length === 1) choose(available[0])
  } catch (reason) {
    if (!current.signal.aborted) error.value = errorMessage(reason)
  } finally {
    if (!current.signal.aborted) loading.value = false
  }
  void loadRelated()
}
/** 看了又看：同叶子类目商品（真实数据，排除当前商品） */
async function loadRelated() {
  const id = String(route.params.id)
  relatedController?.abort()
  const current = new AbortController()
  relatedController = current
  try {
    const result = await shopApi.search(
      { primaryCategoryId: product.value?.primaryCategoryId, pageNum: 1, pageSize: 8 },
      current.signal,
    )
    if (current.signal.aborted) return
    related.value = (result.list || [])
      .flatMap((group) => group.spus || [])
      .filter((item) => String(item.spuId) !== id)
      .slice(0, 5)
  } catch {
    if (!current.signal.aborted) related.value = []
  }
}
async function loadFavorite() {
  favoriteRequest?.abort()
  favoriteKnown.value = false
  favoriteSelected.value = false
  favoriteNotice.value = ''
  favoriteError.value = ''
  const id = String(product.value?.spuId || '')
  const owner = session.sessionId
  if (!owner || !id || id !== String(route.params.id)) return
  const current = new AbortController()
  favoriteRequest = current
  try {
    const selected = prototypeMode
      ? ((await portalApi.member('favorites')).favorites?.some(
          (entry: string | number) => String(entry) === id,
        ) ?? false)
      : (await consumerCenter.favorite(id, current.signal)).selected
    if (current.signal.aborted || session.sessionId !== owner) return
    favoriteSelected.value = selected
    favoriteKnown.value = true
  } catch (reason) {
    if (!current.signal.aborted && session.sessionId === owner)
      favoriteError.value = errorMessage(reason)
  }
}
async function share() {
  try {
    await navigator.clipboard.writeText(location.href)
    shareNotice.value = '商品链接已复制'
  } catch {
    shareNotice.value = '可复制浏览器地址分享此商品'
  }
}
async function favorite() {
  if (!session.loggedIn) {
    await router.push({ name: 'login', query: { redirect: route.fullPath } })
    return
  }
  if (favoriteBusy.value) return
  if (!favoriteKnown.value) {
    await loadFavorite()
    return
  }
  const id = String(product.value?.spuId || '')
  const owner = session.sessionId
  const stillCurrent = () =>
    !disposed && session.sessionId === owner && String(route.params.id) === id
  if (!id || (!favoriteSelected.value && !prototypeMode && product.value?.saleStatus !== 'ON_SALE'))
    return
  favoriteBusy.value = true
  favoriteNotice.value = ''
  favoriteError.value = ''
  const selected = !favoriteSelected.value
  try {
    const result = prototypeMode
      ? (await portalApi.updateMember('favorites', { id, selected }), selected)
      : (await consumerCenter.setFavorite(id, selected)).selected
    if (!stillCurrent()) return
    favoriteSelected.value = result
    favoriteNotice.value = result ? '已收藏此商品' : '已取消收藏此商品'
  } catch (e) {
    if (!stillCurrent()) return
    if (!prototypeMode && operationState(e) !== 'REJECTED') {
      await loadFavorite()
      if (stillCurrent() && favoriteKnown.value)
        favoriteNotice.value = favoriteSelected.value ? '此商品已收藏' : '此商品未收藏'
    } else favoriteError.value = errorMessage(e)
  } finally {
    favoriteBusy.value = false
  }
}
function choose(item: Sku) {
  sku.value = item
  quantity.value = 1
  picture.value = item.imgUrl || product.value!.mainImgUrl
  actionError.value = ''
  success.value = false
}
function validSelection() {
  if (!prototypeMode && product.value?.saleStatus !== 'ON_SALE') {
    actionError.value = product.value?.unavailableReason || '该商品暂不可购买。'
    return false
  }
  if (!sku.value) {
    actionError.value = '请先选择商品规格。'
    if (specTrigger.value?.getClientRects().length) specDialog.value?.showModal()
    else
      document
        .querySelector<HTMLButtonElement>('.purchase-panel > .sku-picker button:not(:disabled)')
        ?.focus()
    return false
  }
  if (
    !Number.isSafeInteger(quantity.value) ||
    !quantity.value ||
    quantity.value < 1 ||
    quantity.value > sku.value.stock
  ) {
    actionError.value = '请输入库存范围内的正整数。'
    return false
  }
  return true
}
async function buyNow() {
  if (!product.value || saving.value || !validSelection()) return
  saveBuyNow({ spuId: product.value.spuId, skuId: sku.value!.skuId, count: quantity.value! })
  await router.push('/checkout?source=buy-now')
}
async function add() {
  if (!product.value || saving.value || cartUncertain.value || !validSelection() || !sku.value)
    return
  if (
    !Number.isInteger(quantity.value) ||
    !quantity.value ||
    quantity.value < 1 ||
    quantity.value > sku.value.stock
  ) {
    actionError.value = '请输入库存范围内的正整数。'
    return
  }
  if (!session.loggedIn) {
    sessionStorage.setItem(
      guestCartSelectionKey,
      JSON.stringify({
        spuId: product.value.spuId,
        skuId: sku.value.skuId,
        count: quantity.value,
        expires: Date.now() + 10 * 60 * 1000,
      }),
    )
    await router.push({ name: 'login', query: { redirect: route.fullPath } })
    return
  }
  const owner = session.sessionId
  const input = { spuId: product.value.spuId, skuId: sku.value.skuId, count: quantity.value }
  const confirmation = { name: sku.value.skuName, count: quantity.value, image: picture.value }
  saving.value = true
  actionError.value = ''
  success.value = false
  try {
    await shopApi.changeCart(input)
    if (disposed || session.sessionId !== owner) return
    added.value = confirmation
    success.value = true
    await cartStore.refresh()
  } catch (reason) {
    if (disposed || session.sessionId !== owner) return
    if (!prototypeMode && operationState(reason) !== 'REJECTED') {
      cartUncertain.value = true
      sessionStorage.setItem(cartUncertainKey, '1')
      actionError.value = '加购结果暂未确认，请先查看购物车中的数量。'
    } else actionError.value = errorMessage(reason)
  } finally {
    saving.value = false
  }
}
watch(() => route.params.id, load, { immediate: true })
watch(() => [route.params.id, product.value?.spuId, session.sessionId], loadFavorite)
watch(() => [route.params.id, product.value?.spuId, session.sessionId], loadProductPromotions)
onUnmounted(() => {
  disposed = true
  controller?.abort()
  favoriteRequest?.abort()
  promotionRequest?.abort()
})
watch(product, () => {
  const pending = sessionStorage.getItem(guestCartSelectionKey)
  if (!pending || !session.loggedIn) return
  try {
    const value = JSON.parse(pending)
    if (!Number.isFinite(value.expires) || value.expires <= Date.now()) {
      sessionStorage.removeItem(guestCartSelectionKey)
      return
    }
    if (String(value.spuId) !== String(product.value?.spuId)) return
    const item = product.value?.skus.find(
      (item) => String(item.skuId) === String(value.skuId) && item.stock > 0,
    )
    if (item && Number.isInteger(value.count) && value.count >= 1) {
      choose(item)
      quantity.value = Math.min(value.count, item.stock)
    }
    // This is a guest's product selection. Any cart write requires a new click after login.
    sessionStorage.removeItem(guestCartSelectionKey)
  } catch {
    sessionStorage.removeItem(guestCartSelectionKey)
  }
})
const specDialog = ref<HTMLDialogElement>()
const specTrigger = ref<HTMLButtonElement>()
const thumbnails = ref<HTMLDivElement>()
let finger: Touch | undefined
const viewer = ref<HTMLDialogElement>()
watch(
  picture,
  () => {
    const strip = thumbnails.value
    const selected = strip?.querySelector<HTMLButtonElement>('[aria-pressed="true"]')
    if (!strip || !selected || strip.scrollWidth <= strip.clientWidth) return
    const track = strip.getBoundingClientRect()
    const item = selected.getBoundingClientRect()
    if (item.left < track.left) strip.scrollLeft += item.left - track.left
    else if (item.right > track.right) strip.scrollLeft += item.right - track.right
  },
  { flush: 'post' },
)
const backToList = computed(() => {
  const from = router.options.history.state.back
  return typeof from === 'string' && /^\/(search|categories|shops\/\d+|promotions)(\?|$)/.test(from)
    ? from
    : undefined
})
function switchImage(step: number) {
  const n = images.value.length
  if (n > 1) picture.value = images.value[(images.value.indexOf(picture.value) + n + step) % n]!
}
function beginPictureSwipe(event: TouchEvent) {
  finger = event.touches.length === 1 ? event.touches[0] : undefined
}
function slidePicture(event: TouchEvent) {
  const start = finger
  finger = undefined
  const end = event.changedTouches[0]
  if (!start || !end || start.identifier !== end.identifier || event.touches.length) return
  const dx = end.clientX - start.clientX
  if (Math.abs(dx) >= 45 && Math.abs(dx) > Math.abs(end.clientY - start.clientY))
    switchImage(dx < 0 ? 1 : -1)
}
</script>
<template>
  <nav class="breadcrumb" aria-label="当前位置">
    <button v-if="backToList" type="button" class="text-button" @click="router.back()">
      <ArrowLeft aria-hidden="true" /> 返回列表
    </button>
    <RouterLink v-else to="/search">全部商品</RouterLink>
    <template v-if="product?.shopId && product.shopName"
      ><span>/</span
      ><RouterLink :to="'/shops/' + product.shopId">{{ product.shopName }}</RouterLink></template
    ><span>/</span><span>商品详情</span>
  </nav>
  <div v-if="loading" class="product-skeleton" role="status" aria-label="正在加载商品">
    <i />
    <div><i /><i /><i /><i /></div>
  </div>
  <PageState v-else-if="error" title="商品暂时无法查看" :message="error" error @retry="load" />
  <template v-else-if="product">
    <ConsumerShopSummary
      v-if="product.shopId && !prototypeMode"
      :shop-id="product.shopId"
      :name="product.shopName || ''" />
    <section class="product-detail">
      <div class="gallery">
        <button
          type="button"
          class="view-large"
          aria-label="查看商品大图"
          @touchstart.passive="beginPictureSwipe"
          @touchend.passive="slidePicture"
          @touchcancel.passive="finger = undefined"
          @click="viewer?.showModal()"
        >
          <ProductImage :src="picture" :alt="product.name" eager />
          <span><Expand /> 查看大图</span>
        </button>
        <dialog
          ref="viewer"
          class="photo-dialog"
          aria-label="商品大图"
          @touchstart.passive="beginPictureSwipe"
          @touchend.passive="slidePicture"
          @touchcancel.passive="finger = undefined"
          @click.self="viewer?.close()"
          @keydown.left.prevent="switchImage(-1)"
          @keydown.right.prevent="switchImage(1)"
        >
          <button type="button" aria-label="关闭大图" @click="viewer?.close()">
            <Close aria-hidden="true" />
          </button>
          <ProductImage :src="picture" :alt="product.name" eager />
          <nav v-if="images.length > 1">
            <button type="button" @click="switchImage(-1)">
              <ArrowLeft aria-hidden="true" /> 上一张</button
            ><span>{{ Math.max(1, images.indexOf(picture) + 1) }} / {{ images.length }}</span
            ><button type="button" @click="switchImage(1)">
              下一张 <ArrowRight aria-hidden="true" />
            </button>
          </nav>
        </dialog>
        <div v-if="images.length > 1" ref="thumbnails" class="thumbnails">
          <button
            v-for="img in images"
            :key="img"
            :aria-label="`查看商品图片 ${images.indexOf(img) + 1}`"
            :aria-pressed="picture === img"
            @click="picture = img"
          >
            <ProductImage :src="img" :alt="product.name" />
          </button>
        </div>
        <div class="gallery-extras">
          <nav class="product-extra-actions" aria-label="商品相关操作">
            <div class="product-social-actions">
              <button class="button icon-action" aria-label="分享商品" @click="share">
                <ShopIcon name="share" />分享</button
              ><span v-if="shareNotice" role="status">{{ shareNotice }}</span>
              <button
                class="button icon-action favorite-action"
                :aria-label="
                  favoriteBusy ? '正在保存…' : favoriteSelected ? '取消收藏' : '收藏商品'
                "
                :aria-pressed="favoriteKnown ? favoriteSelected : undefined"
                :disabled="
                  favoriteBusy ||
                  (!prototypeMode &&
                    favoriteKnown &&
                    !favoriteSelected &&
                    product.saleStatus !== 'ON_SALE')
                "
                @click="favorite"
              >
                <ShopIcon name="heart" />{{ favoriteSelected ? '已收藏' : '收藏' }}
              </button>
            </div>
          </nav>
          <p v-if="favoriteNotice" class="success-message" role="status">{{ favoriteNotice }}</p>
          <p v-if="favoriteError" class="field-error" role="alert">{{ favoriteError }}</p>
        </div>
      </div>
      <div class="purchase-panel">
        <h1>{{ product.name }}</h1>
        <p v-if="product.sellingPoint">{{ product.sellingPoint }}</p>
        <div class="detail-price">
          <div class="price-values">
            <strong>{{ money(sku?.priceFee ?? product.priceFee) }}</strong><del
              v-if="marketPrice && marketPrice > (sku?.priceFee ?? product.priceFee)"
              >{{ money(marketPrice) }}</del
            >
          </div>
          <span v-if="product.saleNum !== undefined" class="sales">已售 {{ product.saleNum }}</span>
        </div>
        <ul
          v-if="(prototypeMode ? promotions.servicePromises : promises).length"
          class="cx-promises"
          aria-label="购物保障"
        >
          <li
            v-for="item in prototypeMode ? promotions.servicePromises : promises"
            :key="item.label"
          >
            <ShopIcon :name="item.icon" /><span>{{ item.label }}</span>
          </li>
        </ul>
        <div v-if="prototypeMode && promotions.productCoupons.length" class="cx-coupons">
          <span class="cx-coupons__label">演示券</span
          ><RouterLink
            v-for="coupon in promotions.productCoupons"
            :key="coupon.id"
            to="/coupons"
            class="cx-coupon"
            ><b>¥{{ fen(coupon.amount) }}</b
            ><i>{{ coupon.label }}</i></RouterLink
          >
        </div>
        <div v-if="productCoupons.length" class="cx-coupons" aria-label="商品优惠券">
          <span class="cx-coupons__label">可领券</span>
          <button
            v-for="coupon in productCoupons"
            :key="coupon.couponId"
            class="cx-coupon"
            type="button"
            :disabled="
              !!couponBusy ||
              ((coupon.canClaim === false || coupon.remainingQuantity < 1) &&
                !couponRecovery.pending.value[coupon.couponId])
            "
            @click="claimProductCoupon(coupon)"
          >
            <b>¥{{ fen(coupon.discountFee) }}</b>
            <i
              >{{ coupon.thresholdFee ? `满 ${fen(coupon.thresholdFee)} 可用` : '无门槛' }} ·
              {{
                couponRecovery.pending.value[coupon.couponId]
                  ? '恢复领取结果'
                  : coupon.reason || '领取'
              }}</i
            >
          </button>
        </div>
        <p v-if="promotionLoading" role="status">正在读取优惠与店铺服务…</p>
        <p v-if="couponReadError" role="alert">
          优惠券暂不可读取：{{ couponReadError }}
          <button class="text-button" @click="loadProductPromotions">重试</button>
        </p>
        <p v-if="policyError" role="alert">
          店铺服务暂不可读取：{{ policyError }}
          <button class="text-button" @click="loadProductPromotions">重试</button>
        </p>
        <p v-if="couponMessage" role="status">{{ couponMessage }}</p>
        <button
          ref="specTrigger"
          class="xd-spec-trigger"
          aria-haspopup="dialog"
          @click="specDialog?.showModal()"
        >
          <b>已选</b>{{ sku?.skuName || '请选择规格' }} × {{ quantity }}　›
        </button>
        <dialog class="xd-dialog" aria-label="选择规格" ref="specDialog">
          <button aria-label="关闭规格" @click="specDialog?.close()">
            <Close aria-hidden="true" />
          </button>
          <strong class="price">{{ money(sku?.priceFee ?? product.priceFee) }}</strong>
          <fieldset class="sku-picker">
            <legend>规格</legend>
            <div>
              <button
                v-for="item in product.skus"
                :key="item.skuId"
                :disabled="item.stock <= 0"
                :aria-pressed="sku?.skuId === item.skuId"
                :class="{ selected: sku?.skuId === item.skuId }"
                @click="choose(item)"
              >
                {{ item.skuName || item.properties || '默认规格'
                }}<span v-if="item.stock <= 0">（缺货）</span>
              </button>
            </div>
          </fieldset>
          <div class="quantity-row">
            <label for="sheet-quantity">数量</label
            ><ElInputNumber
              id="sheet-quantity"
              v-model="quantity"
              :min="1"
              :max="sku?.stock || 1"
              :precision="0"
              :disabled="!sku || sku.stock <= 0 || saving"
            /><span v-if="sku" :class="{ 'stock-low': sku.stock > 0 && sku.stock <= 5 }"
              >{{ sku.stock > 0 && sku.stock <= 5 ? '仅剩' : '库存' }} {{ sku.stock }} 件</span
            >
          </div>
          <button
            class="button primary"
            :disabled="!sku || !quantity || quantity > sku.stock"
            @click="specDialog?.close()"
          >
            确定
          </button>
        </dialog>
        <fieldset class="sku-picker">
          <legend>规格</legend>
          <div>
            <button
              v-for="item in product.skus"
              :key="item.skuId"
              :disabled="item.stock <= 0"
              :aria-pressed="sku?.skuId === item.skuId"
              :class="{ selected: sku?.skuId === item.skuId }"
              @click="choose(item)"
            >
              {{ item.skuName || item.properties || '默认规格'
              }}<span v-if="item.stock <= 0">（缺货）</span>
            </button>
          </div>
        </fieldset>
        <div class="quantity-row">
          <label for="quantity">数量</label
          ><ElInputNumber
            id="quantity"
            v-model="quantity"
            :min="1"
            :max="sku?.stock || 1"
            :precision="0"
            :disabled="!sku || sku.stock <= 0 || saving"
          /><span v-if="sku" :class="{ 'stock-low': sku.stock > 0 && sku.stock <= 5 }"
            >{{ sku.stock > 0 && sku.stock <= 5 ? '仅剩' : '库存' }} {{ sku.stock }} 件</span
          >
        </div>
        <p v-if="!product.skus?.some((item) => item.stock > 0)" class="field-error">
          商品暂无库存。
        </p>
        <p v-if="actionError" class="field-error" role="alert">{{ actionError }}</p>
        <div v-if="success" class="added-confirmation" role="status">
          <ProductImage :src="added?.image" :alt="product.name" />
          <div>
            <strong>已加入购物车</strong>
            <p>{{ added?.name }} · {{ added?.count }} 件</p>
            <RouterLink to="/cart" class="text-button">查看购物车</RouterLink>
            <button class="text-button" @click="success = false">继续选购</button>
          </div>
        </div>
        <div class="purchase-actions">
          <button
            class="button add-to-cart"
            :disabled="
              cartUncertain ||
              (!prototypeMode && product.saleStatus !== 'ON_SALE') ||
              !product.skus.some((item) => item.stock > 0) ||
              saving
            "
            @click="add"
          >
            <ShoppingCart />{{ saving ? '正在加入…' : '加入购物车' }}</button
          ><button
            class="button primary"
            :disabled="
              (!prototypeMode && product.saleStatus !== 'ON_SALE') ||
              !product.skus.some((item) => item.stock > 0) ||
              saving
            "
            @click="buyNow"
          >
            立即购买
          </button>
        </div>
      </div>
    </section>

    <p v-if="!prototypeMode && product.saleStatus !== 'ON_SALE'" class="field-error">
      {{ product.unavailableReason || '该商品暂不可购买。' }}
    </p>
    <p v-if="cartUncertain && !actionError" class="field-error" role="alert">
      上次加购结果尚未确认，请先查看购物车。
    </p>
    <RouterLink v-if="cartUncertain" to="/cart" class="button">查看购物车确认数量</RouterLink>
    <section class="product-description">
      <nav class="order-tabs">
        <button
          v-for="tab in ['商品详情', '商品参数', '买家评价']"
          :key="tab"
          :class="{ selected: detailTab === tab }"
          :aria-pressed="detailTab === tab"
          @click="selectDetailTab(tab)"
        >
          {{ tab }}
        </button>
      </nav>
      <template v-if="detailTab === '商品参数'"
        ><dl class="detail-list">
          <div v-for="item in product.attributes || []" :key="item.name">
            <dt>{{ item.name }}</dt>
            <dd>{{ item.value }}</dd>
          </div>
        </dl>
        <p v-if="!product.attributes?.length">暂无参数信息</p></template
      >
      <PublicReviews
        v-else-if="detailTab === '买家评价' && !prototypeMode"
        :spu-id="product.spuId"
      />
      <template v-else-if="detailTab === '买家评价'"
        ><article v-for="review in product.reviews || []" :key="review.id" class="review-entry">
          <h3>
            {{ review.nickname }} <span class="rating-text">{{ review.rating }} / 5</span>
          </h3>
          <p>{{ review.content }}</p>
          <time class="muted">{{ review.date }}</time>
        </article>
        <p v-if="!product.reviews?.length">暂无买家评价</p></template
      >
      <template v-else
        ><h2>商品信息</h2>
        <p v-if="!product.detail">暂无详细说明</p>
        <div v-else class="plain-detail">
          <p
            v-for="(line, i) in product.detail
              .replace(/<\/p>|<br\s*\/?>/gi, '\n')
              .replace(/<[^>]*>/g, '')
              .split('\n')
              .filter((v) => v.trim())"
            :key="i"
          >
            {{ line }}
          </p>
        </div>
        <div class="detail-album" v-if="images.length > 1">
          <ProductImage v-for="image in images" :key="image" :src="image" :alt="product.name" />
        </div>
        <button v-if="!prototypeMode" class="button" @click="selectDetailTab('买家评价')">
          查看全部评价
        </button>
      </template>
    </section>
    <section v-if="related.length" class="cx-related" aria-label="看了又看">
      <header class="cx-floor__head">
        <h2>看了又看</h2>
        <span>同类目商品</span>
        <RouterLink to="/search">全部商品 ›</RouterLink>
      </header>
      <div class="product-grid">
        <ConsumerProductCard v-for="item in related" :key="item.spuId" :product="item" />
      </div></section
  ></template>
</template>
<style scoped>
.product-detail .gallery .view-large,
.product-detail .gallery .photo-dialog {
  touch-action: pan-y pinch-zoom;
}
@media (pointer: coarse) {
  .product-detail .gallery .photo-dialog > button,
  .product-detail .purchase-panel .xd-dialog > button:first-child {
    width: 44px;
    height: 44px;
  }
  .product-detail .purchase-panel .sku-picker {
    min-width: 0;
  }
  .product-detail .purchase-panel .sku-picker button {
    min-height: 44px;
    max-width: 100%;
    overflow-wrap: anywhere;
  }
  .product-detail .purchase-panel .quantity-row :deep(.el-input-number) {
    --el-input-height: 46px;
    height: 46px;
  }
  .product-detail .purchase-panel .quantity-row :deep(.el-input-number__increase),
  .product-detail .purchase-panel .quantity-row :deep(.el-input-number__decrease) {
    width: 44px;
    height: 44px;
  }
  .product-detail .purchase-panel .quantity-row :deep(.el-input__wrapper) {
    padding-inline: 46px;
  }
  .product-detail .purchase-panel .quantity-row :deep(.el-input__inner) {
    font-size: 16px;
  }
}
</style>
