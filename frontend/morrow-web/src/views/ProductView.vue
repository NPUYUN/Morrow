<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElInputNumber } from 'element-plus'
import 'element-plus/es/components/input-number/style/css'
import { shopApi, type ProductDetail, type Sku } from '../api/shop'
import { errorMessage } from '../api/client'
import { money } from '../lib/money'
import { siteStorageKey } from '../lib/site'
import { useSession } from '../stores/session'
import { useCart } from '../stores/cart'
import { saveBuyNow } from '../lib/buy-now'
import ProductImage from '../components/ProductImage.vue'
import PageState from '../components/PageState.vue'
const route = useRoute(),
  router = useRouter(),
  session = useSession()
const cart = useCart()
const product = ref<ProductDetail>(),
  sku = ref<Sku>(),
  quantity = ref<number | undefined>(1),
  picture = ref('')
const loading = ref(true),
  error = ref(''),
  actionError = ref(''),
  success = ref(false),
  saving = ref(false)
const specPicker = ref<HTMLElement>()
const addedItem = ref<{ image: string; name: string; skuName: string; count: number }>()
const sellableSkus = computed(() => product.value?.skus.filter((item) => item.stock > 0) || [])
const images = computed(() => [
  ...new Set(
    [product.value?.mainImgUrl, ...(product.value?.imgUrls?.split(',') || [])].filter(
      Boolean,
    ) as string[],
  ),
])
let controller: AbortController | undefined
async function load() {
  controller?.abort()
  const current = new AbortController()
  controller = current
  loading.value = true
  error.value = ''
  success.value = false
  actionError.value = ''
  sku.value = undefined
  quantity.value = 1
  try {
    const result = await shopApi.product(String(route.params.id), current.signal)
    if (current.signal.aborted) return
    if (!result?.spuId) throw new Error('商品不存在或已下架。')
    product.value = result
    picture.value = result.mainImgUrl
    if (sellableSkus.value.length === 1) choose(sellableSkus.value[0])
  } catch (reason) {
    if (!current.signal.aborted) error.value = errorMessage(reason)
  } finally {
    if (!current.signal.aborted) loading.value = false
  }
}
function choose(item: Sku) {
  sku.value = item
  quantity.value = 1
  picture.value = item.imgUrl || product.value!.mainImgUrl
  actionError.value = ''
  success.value = false
}
async function add() {
  if (!sku.value || !product.value || saving.value) {
    actionError.value = '请先选择有库存的商品规格。'
    specPicker.value?.focus()
    return
  }
  if (
    !Number.isInteger(quantity.value) ||
    !quantity.value ||
    quantity.value < 1 ||
    quantity.value > 999 ||
    quantity.value > sku.value.stock
  ) {
    actionError.value = '请输入库存范围内的正整数。'
    return
  }
  if (!session.loggedIn) {
    sessionStorage.setItem(
      siteStorageKey('pendingCart'),
      JSON.stringify({ spuId: product.value.spuId, skuId: sku.value.skuId, count: quantity.value }),
    )
    await router.push({ name: 'login', query: { redirect: route.fullPath } })
    return
  }
  saving.value = true
  actionError.value = ''
  success.value = false
  try {
    await shopApi.changeCart({
      spuId: product.value.spuId,
      skuId: sku.value.skuId,
      count: quantity.value,
    })
    await cart.refresh()
    success.value = true
    addedItem.value = {
      image: sku.value.imgUrl || product.value.mainImgUrl,
      name: product.value.name,
      skuName: sku.value.skuName || sku.value.properties || '默认规格',
      count: quantity.value,
    }
  } catch (reason) {
    actionError.value = errorMessage(reason)
  } finally {
    saving.value = false
  }
}
async function buyNow() {
  if (!sku.value || !product.value || saving.value) {
    actionError.value = '请先选择有库存的商品规格。'
    specPicker.value?.focus()
    return
  }
  if (
    !Number.isInteger(quantity.value) ||
    !quantity.value ||
    quantity.value < 1 ||
    quantity.value > 999 ||
    quantity.value > sku.value.stock
  ) {
    actionError.value = '请输入库存范围内的 1—999 正整数。'
    return
  }
  try {
    saveBuyNow({ spuId: product.value.spuId, skuId: sku.value.skuId, count: quantity.value })
    if (!session.loggedIn) {
      await router.push({ name: 'login', query: { redirect: '/checkout?source=buy-now' } })
      return
    }
    await router.push('/checkout?source=buy-now')
  } catch (reason) {
    actionError.value = errorMessage(reason)
  }
}
watch(() => route.params.id, load, { immediate: true })
onUnmounted(() => controller?.abort())
watch(product, () => {
  const pending = sessionStorage.getItem(siteStorageKey('pendingCart'))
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
    sessionStorage.removeItem(siteStorageKey('pendingCart'))
  } catch {
    sessionStorage.removeItem(siteStorageKey('pendingCart'))
  }
})
</script>
<template>
  <nav class="breadcrumb" aria-label="当前位置">
    <RouterLink to="/">全部商品</RouterLink><span>/</span><span>商品详情</span>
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
        <p v-if="product.saleNum !== undefined" class="sales">已售 {{ product.saleNum }}</p>
        <div class="detail-price">
          <strong>{{ money(sku?.priceFee ?? product.priceFee) }}</strong><del
            v-if="sku?.marketPriceFee && sku.marketPriceFee > sku.priceFee"
            >{{ money(sku.marketPriceFee) }}</del
          >
        </div>
        <fieldset ref="specPicker" class="sku-picker" tabindex="-1">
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
          /><span v-if="sku">库存 {{ sku.stock }} 件</span>
        </div>
        <p v-if="!product.skus?.some((item) => item.stock > 0)" class="field-error">
          商品暂无库存。
        </p>
        <p v-if="actionError" class="field-error" role="alert">{{ actionError }}</p>
        <div v-if="success && addedItem" class="added-confirmation" role="status">
          <ProductImage :src="addedItem.image" :alt="addedItem.name" />
          <div>
            <strong>已加入购物车</strong>
            <p>{{ addedItem.name }} · {{ addedItem.skuName }} × {{ addedItem.count }}</p>
            <RouterLink to="/cart" class="text-button">查看购物车</RouterLink>
            <button class="text-button" @click="success = false">继续浏览</button>
          </div>
        </div>
        <div class="purchase-actions">
          <button class="button primary add-to-cart" :disabled="saving" @click="add">
            {{ saving ? '正在加入…' : '加入购物车' }}
          </button>
          <button class="button primary" :disabled="saving" @click="buyNow">立即购买</button>
        </div>
      </div>
    </section>
    <section class="product-description">
      <h2>商品信息</h2>
      <p v-if="!product.detail">暂无详细说明</p>
      <p v-else class="plain-detail">{{ product.detail.replace(/<[^>]*>/g, '') }}</p>
    </section></template
  >
</template>
