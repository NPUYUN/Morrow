<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElInputNumber } from 'element-plus'
import 'element-plus/es/components/input-number/style/css'
import { shopApi, type ProductDetail, type Sku } from '../api/shop'
import { errorMessage, operationState } from '../api/client'
import { consumerCenter } from '../api/consumer-center'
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
import ShopIcon from '../components/ShopIcon.vue'
import PublicReviews from '../components/PublicReviews.vue'
const route = useRoute(),
  router = useRouter(),
  session = useSession(),
  cartStore = useCart()
const product = ref<ProductDetail>(),
  sku = ref<Sku>(),
  quantity = ref<number | undefined>(1),
  picture = ref(''),
  detailTab = ref('商品详情'),
  shareNotice = ref('')
const loading = ref(true),
  error = ref(''),
  actionError = ref(''),
  success = ref(false),
  saving = ref(false)
const added = ref<{ name: string; count: number; image: string }>()
const cartUncertainKey = siteStorageKey('pendingCartUnknown')
const pendingCartKey = siteStorageKey('pendingCart')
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
    document.querySelector<HTMLButtonElement>('.sku-picker button:not(:disabled)')?.focus()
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
      pendingCartKey,
      JSON.stringify({ spuId: product.value.spuId, skuId: sku.value.skuId, count: quantity.value }),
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
onUnmounted(() => {
  disposed = true
  controller?.abort()
  favoriteRequest?.abort()
})
watch(product, () => {
  const pending = sessionStorage.getItem(pendingCartKey)
  if (!pending || !session.loggedIn) return
  try {
    const value = JSON.parse(pending)
    if (String(value.spuId) !== String(product.value?.spuId)) return
    const item = product.value?.skus.find((item) => String(item.skuId) === String(value.skuId))
    if (item) {
      choose(item)
      quantity.value = Math.min(value.count, item.stock) || 1
    }
    // Restore the user's choice; adding remains an explicit action after login.
    sessionStorage.removeItem(pendingCartKey)
  } catch {
    sessionStorage.removeItem(pendingCartKey)
  }
})
</script>
<template>
  <nav class="breadcrumb" aria-label="当前位置">
    <RouterLink to="/search">全部商品</RouterLink><span>/</span><span>商品详情</span>
  </nav>
  <div v-if="loading" class="detail-loading" role="status">正在加载商品…</div>
  <PageState v-else-if="error" title="商品暂时无法查看" :message="error" error @retry="load" />
  <template v-else-if="product"
    ><section class="product-detail">
      <div class="gallery">
        <ProductImage :src="picture" :alt="product.name" eager />
        <div v-if="images.length > 1" class="thumbnails">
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
            {{ saving ? '正在加入…' : '加入购物车' }}</button><button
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
    <ConsumerShopSummary v-if="product.shopId && !prototypeMode" :shop-id="product.shopId" />
    <p v-if="!prototypeMode && product.saleStatus !== 'ON_SALE'" class="field-error">
      {{ product.unavailableReason || '该商品暂不可购买。' }}
    </p>
    <p v-if="cartUncertain && !actionError" class="field-error" role="alert">
      上次加购结果尚未确认，请先查看购物车。
    </p>
    <RouterLink v-if="cartUncertain" to="/cart" class="button">查看购物车确认数量</RouterLink>
    <nav class="product-extra-actions" aria-label="商品相关操作">
      <div class="product-social-actions">
        <button class="button icon-action" aria-label="分享商品" @click="share">
          <ShopIcon name="share" /></button
        ><span v-if="shareNotice" role="status">{{ shareNotice }}</span>
        <button
          class="button icon-action favorite-action"
          :aria-label="favoriteBusy ? '正在保存…' : favoriteSelected ? '取消收藏' : '收藏商品'"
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
          <ShopIcon name="heart" />
        </button>
      </div>
      <div class="product-related-links">
        <RouterLink v-if="product.shopId" :to="`/shops/${product.shopId}`" class="text-button"
          >进入店铺</RouterLink
        ><RouterLink to="/account/reviews" class="text-button">我的评价</RouterLink>
      </div>
    </nav>
    <p v-if="favoriteNotice" class="success-message" role="status">{{ favoriteNotice }}</p>
    <p v-if="favoriteError" class="field-error" role="alert">{{ favoriteError }}</p>
    <section class="product-description">
      <nav class="order-tabs">
        <button
          v-for="tab in ['商品详情', '商品参数', '买家评价']"
          :key="tab"
          :class="{ selected: detailTab === tab }"
          @click="detailTab = tab"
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
        <p v-else class="plain-detail">{{ product.detail.replace(/<[^>]*>/g, '') }}</p></template
      >
    </section></template
  >
</template>
