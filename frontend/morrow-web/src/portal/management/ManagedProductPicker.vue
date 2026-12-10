<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue'
import { shopApi, type Product, type ProductDetail } from '../../api/shop'
import { errorMessage } from '../../api/client'
import { useSession } from '../../stores/session'
import { money } from '../../lib/money'
import ProductImage from '../../components/ProductImage.vue'
const props = defineProps<{ shopId?: string; sku?: boolean; disabled?: boolean }>()
const emit = defineEmits<{
  select: [value: { spuId: string; name: string; skuId?: string; image: string }]
}>()
const searched = ref(false)
const account = useSession(),
  keyword = ref(''),
  rows = ref<Product[]>([]),
  detail = ref<ProductDetail>(),
  loading = ref(false),
  error = ref('')
let controller: AbortController | undefined
function reset() {
  controller?.abort()
  rows.value = []
  detail.value = undefined
  error.value = ''
  loading.value = false
}
watch(() => [account.sessionId, props.shopId, props.sku], reset)
async function search() {
  reset()
  searched.value = true
  const current = new AbortController(),
    owner = account.sessionId
  controller = current
  loading.value = true
  try {
    const result = await shopApi.search(
      {
        keyword: keyword.value.trim(),
        ...(props.shopId && props.shopId !== '0' ? { shopId: props.shopId } : {}),
        pageNum: 1,
        pageSize: 10,
      },
      current.signal,
    )
    if (!current.signal.aborted && owner === account.sessionId)
      rows.value = result.list.flatMap((group) => group.spus || [])
  } catch (reason) {
    if (!current.signal.aborted && owner === account.sessionId) error.value = errorMessage(reason)
  } finally {
    if (!current.signal.aborted) loading.value = false
  }
}
async function choose(product: Product) {
  if (props.disabled) return
  if (!props.sku) {
    emit('select', { spuId: product.spuId, name: product.spuName, image: product.mainImgUrl })
    return
  }
  controller?.abort()
  const current = new AbortController(),
    owner = account.sessionId
  controller = current
  loading.value = true
  error.value = ''
  try {
    const result = await shopApi.product(product.spuId, current.signal)
    if (!current.signal.aborted && owner === account.sessionId) {
      if (props.shopId && props.shopId !== '0' && result.shopId !== props.shopId)
        throw new Error('该商品不属于当前店铺。')
      detail.value = result
    }
  } catch (reason) {
    if (!current.signal.aborted && owner === account.sessionId) error.value = errorMessage(reason)
  } finally {
    if (!current.signal.aborted) loading.value = false
  }
}
onUnmounted(reset)
</script>
<template>
  <fieldset class="managed-product-picker" :disabled="disabled">
    <legend>{{ sku ? '查找商品规格' : '查找商品' }}</legend>
    <div class="picker-search">
      <input
        v-model="keyword"
        maxlength="100"
        aria-label="商品名称"
        placeholder="输入商品名称"
        @keydown.enter.prevent="search"
      /><button type="button" class="button" :disabled="loading" @click="search">搜索</button>
    </div>
    <p v-if="loading" role="status">正在读取…</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="searched && !loading && !error && !rows.length">没有找到可选商品，请更换关键词。</p>
    <ul>
      <li v-for="product in rows" :key="product.spuId">
        <ProductImage :src="product.mainImgUrl" alt="" /><span
          >{{ product.spuName }}<small>{{ money(product.priceFee) }}</small></span
        ><button type="button" class="button" :disabled="loading" @click="choose(product)">
          {{ sku ? '查看规格' : '选择' }}
        </button>
      </li>
    </ul>
    <div v-if="detail" class="picker-skus">
      <h3>{{ detail.name }}</h3>
      <button
        v-for="variant in detail.skus"
        :key="variant.skuId"
        type="button"
        class="button"
        @click="
          emit('select', {
            spuId: detail.spuId,
            skuId: variant.skuId,
            name: detail.name + ' / ' + variant.skuName,
            image: detail.mainImgUrl,
          })
        "
      >
        {{ variant.skuName }} · {{ money(variant.priceFee) }}
      </button>
    </div>
  </fieldset>
</template>
<style scoped>
.managed-product-picker {
  border: 1px solid var(--line);
  border-radius: 12px;
  padding: 16px;
  min-width: 0;
}
.picker-search {
  display: flex;
  gap: 8px;
}
.picker-search input {
  flex: 1;
  min-width: 0;
}
ul {
  list-style: none;
  padding: 0;
  margin: 12px 0 0;
}
li {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 0;
  border-bottom: 1px solid var(--line);
}
li .product-image {
  width: 44px;
  flex: none;
}
li span {
  flex: 1;
  min-width: 0;
  overflow-wrap: anywhere;
}
small {
  display: block;
}
.picker-skus {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.picker-skus h3 {
  width: 100%;
}
</style>
