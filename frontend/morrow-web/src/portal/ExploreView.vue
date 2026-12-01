<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { portalApi } from './api'
import { shopApi } from '../api/shop'
import { errorMessage } from '../api/client'
import { money } from '../lib/money'
import ProductImage from '../components/ProductImage.vue'
import ShopIcon from '../components/ShopIcon.vue'
import PageState from '../components/PageState.vue'
const route = useRoute(),
  data = ref<Record<string, any>>({}),
  categories = ref<any[]>([]),
  loading = ref(true),
  error = ref(''),
  notice = ref(''),
  keyword = ref('')
const kind = computed(() => String(route.name)),
  shop = computed(() => data.value.shops?.find((shop: any) => shop.id === String(route.params.id))),
  activity = computed(() =>
    data.value.activities?.find((item: any) => item.id === String(route.params.id)),
  )
const products = computed(() =>
  (data.value.products || []).filter(
    (item: any) =>
      (kind.value !== 'shop' || item.shopId === String(route.params.id)) &&
      (!keyword.value || item.name.includes(keyword.value)) &&
      (!activity.value || activity.value.products.includes(item.spuId)),
  ),
)
let revision = 0
onUnmounted(() => revision++)
async function load() {
  const current = ++revision
  loading.value = true
  error.value = ''
  try {
    const result = await portalApi.member(kind.value)
    const list = kind.value === 'categories' ? await shopApi.categories() : []
    if (current !== revision) return
    data.value = result
    categories.value = list
    if (kind.value === 'shop' && !shop.value) throw new Error('店铺不存在或已关闭。')
    if (kind.value === 'promotion' && !activity.value) throw new Error('活动不存在或已结束。')
  } catch (e) {
    if (current === revision) error.value = errorMessage(e)
  } finally {
    if (current === revision) loading.value = false
  }
}
async function claim(id: string) {
  try {
    await portalApi.updateMember('coupons', { id })
    notice.value = '已领取，可到我的优惠券查看'
    await load()
  } catch (e) {
    notice.value = errorMessage(e)
  }
}
watch(
  () => route.fullPath,
  () => {
    keyword.value = ''
    notice.value = ''
    load()
  },
  { immediate: true },
)
</script>
<template>
  <div v-if="loading" class="detail-loading" role="status">正在加载…</div>
  <PageState
    v-else-if="error"
    title="内容暂时无法加载"
    :message="error"
    error
    @retry="load"
  /><template v-else
    ><p v-if="notice" class="inline-notice" role="status">{{ notice }}</p>
    <template v-if="kind === 'categories'"
      ><h1>商品分类</h1>
      <section
        v-for="category in categories.filter((item) => String(item.parentId) === '0')"
        :key="category.categoryId"
        class="category-browser trade-section"
      >
        <RouterLink :to="{ path: '/search', query: { category: category.categoryId } }"
          ><h2>
            <ShopIcon :name="category.name.includes('数码') ? 'digital' : 'gift'" />{{
              category.name
            }}
          </h2></RouterLink
        >
        <div v-for="second in category.categories || []" :key="second.categoryId">
          <h3>{{ second.name }}</h3>
          <nav>
            <RouterLink
              v-for="leaf in second.categories || []"
              :key="leaf.categoryId"
              :to="{ path: '/search', query: { category: leaf.categoryId } }"
              >{{ leaf.name }}</RouterLink
            >
          </nav>
        </div>
      </section></template
    ><template v-else-if="kind === 'coupons'"
      ><div class="results-heading">
        <h1>领券中心</h1>
        <RouterLink to="/account/coupons">我的优惠券</RouterLink>
      </div>
      <div class="coupon-grid">
        <article
          v-for="coupon in (data.coupons || []).filter((c: any) => c.status !== '已过期')"
          :key="coupon.id"
          class="coupon-card"
        >
          <div class="coupon-value">
            <strong>¥{{ coupon.amount }}</strong
            ><span>满 {{ coupon.threshold }} 元可用</span>
          </div>
          <div>
            <h2>{{ coupon.name }}</h2>
            <p>{{ coupon.scope }}</p>
            <p>有效期至 {{ coupon.expiry }}</p>
            <button
              class="button primary"
              :disabled="coupon.claimed || coupon.status === '已过期'"
              @click="claim(coupon.id)"
            >
              {{ coupon.status === '已过期' ? '已结束' : coupon.claimed ? '已领取' : '立即领取' }}
            </button>
          </div>
        </article>
      </div>
      <details
        v-if="(data.coupons || []).some((c: any) => c.status === '已过期')"
        class="expired-coupons"
      >
        <summary>已结束的优惠券</summary>
        <div class="coupon-grid">
          <article
            v-for="coupon in (data.coupons || []).filter((c: any) => c.status === '已过期')"
            :key="coupon.id"
            class="coupon-card"
          >
            <div class="coupon-value">
              <strong>¥{{ coupon.amount }}</strong
              ><span>满 {{ coupon.threshold }} 元可用</span>
            </div>
            <div>
              <h2>{{ coupon.name }}</h2>
              <p>{{ coupon.scope }}</p>
              <p>已于 {{ coupon.expiry }} 结束</p>
            </div>
          </article>
        </div>
      </details> </template
    ><template v-else
      ><template v-if="kind === 'shop'"
        ><section class="shop-profile">
          <span class="shop-avatar">{{ String(shop?.name || '店铺').slice(0, 1) }}</span>
          <div>
            <h1>{{ shop?.name || '店铺' }}</h1>
            <p>{{ shop?.description }}</p>
          </div>
          <div class="shop-search">
            <label class="sr-only" for="shop-keyword">店内搜索</label
            ><input id="shop-keyword" v-model="keyword" placeholder="搜索店内商品" />
          </div>
        </section>
        <nav class="shop-tabs">
          <button class="selected">全部商品</button
          ><RouterLink to="/promotions">店铺活动</RouterLink
          ><RouterLink to="/coupons">店铺优惠券</RouterLink>
        </nav></template
      ><template v-else
        ><h1>{{ activity?.name || '限时活动' }}</h1>
        <div v-if="!activity" class="promotion-grid">
          <RouterLink
            v-for="item in data.activities || []"
            :key="item.id"
            :to="`/promotions/${item.id}`"
            ><ProductImage :src="item.image" :alt="item.name" eager />
            <div>
              <h2>{{ item.name }}</h2>
              <span>查看活动商品</span>
            </div></RouterLink
          >
        </div>
        <section v-else class="activity-banner">
          <ProductImage :src="activity.image" :alt="activity.name" />
          <div>
            <h2>{{ activity.name }}</h2>
            <p>活动截止 {{ activity.endsAt }}</p>
            <RouterLink to="/coupons" class="button">领取优惠券</RouterLink>
          </div>
        </section>
        <h2 class="listing-title">{{ activity ? '活动商品' : '活动好物' }}</h2></template
      >
      <div class="product-grid">
        <RouterLink
          v-for="product in products"
          :key="product.spuId"
          :to="`/products/${product.spuId}`"
          class="product-card"
          ><ProductImage :src="product.mainImgUrl" :alt="product.name" />
          <div class="product-card-body">
            <h2>{{ product.name }}</h2>
            <div class="product-card-bottom">
              <strong class="price">{{ money(product.priceFee) }}</strong><span class="sales"
                >已售 {{ product.saleNum }}</span
              >
            </div>
          </div></RouterLink
        >
      </div>
      <PageState v-if="!products.length" title="暂无相关商品" /></template
  ></template>
</template>
