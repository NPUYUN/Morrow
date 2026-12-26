<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError, errorMessage, request, requiresSameIntentRecovery } from '../../api/client'
import ProductImage from '../../components/ProductImage.vue'
import {
  beginServiceIntent,
  readServiceIntent,
  serviceIntentScope,
  updateServiceIntent,
  type ServiceIntent,
} from '../../lib/service-intents'
import { money } from '../../lib/money'
import { useManagementPage } from '../management/useManagementPage'
import { pageQuery } from '../management/format'
import '../management/management.scss'

interface ProductRow {
  spuId: string
  name: string
  shopName: string | null
  shopId: string
  categoryId: string | null
  priceFee: number | null
  mainImgUrl: string | null
  sellingPoint: string | null
  detail: string | null
  images: string[]
  skus: {
    skuId: string
    skuName: string
    properties: string
    priceFee: number | null
    stock: number | null
  }[]
  saleStatus: string
  reviewStatus: string
  reviewReason: string | null
  version: number
}
interface ProductPage {
  list: ProductRow[]
  total: number
  pages: number
  pageNum: number
}
type Decision = 'APPROVE' | 'REJECT' | 'OFFLINE'
type ProductIntent = { decision: Decision; reason: string; version: number }
const route = useRoute()
const router = useRouter()
const audit = route.meta.resource === 'product-audit'
const base = audit ? '/product-audit' : '/products'
const title = audit ? '商品审核' : '商品列表'
const permission = audit ? 'product:review' : 'product:read'
const reviewLabels: Record<string, string> = {
  DRAFT: '草稿',
  PENDING: '待审核',
  APPROVED: '已通过',
  REJECTED: '已驳回',
  LEGACY_UNVERIFIED: '待重新提交',
}
const saleLabels: Record<string, string> = {
  ON_SALE: '已上架',
  OFF_SHELF: '已下架',
  REVIEWING: '审核中',
  REJECTED: '已驳回',
  SHOP_DISABLED: '店铺停用',
  SHOP_CLOSED: '店铺停用',
  CATEGORY_DISABLED: '分类停用',
  DELETED: '已删除',
}
const statusOptions = audit
  ? Object.entries(reviewLabels).filter(([value]) => value !== 'LEGACY_UNVERIFIED')
  : Object.entries(saleLabels).slice(0, 4)
const idPattern = /^[1-9][0-9]{0,18}$/
const keyword = ref('')
const filter = ref('')
const reason = ref('')
const action = ref<Decision>()
const selected = ref<ProductRow>()
const notice = ref('')
const actionError = ref('')
const busy = ref(false)
const pending = ref<ServiceIntent<ProductIntent> | null>(null)
let inspection = 0

const page = useManagementPage(
  'platform',
  permission,
  async (_, context) => {
    const query = pageQuery(route.query)
    query.pageNum = Math.min(query.pageNum, 500)
    const requestedStatus = String(route.query.status || '')
    const status = statusOptions.some(([value]) => value === requestedStatus) ? requestedStatus : ''
    const listPath = audit ? '/p/spu/reviews/page' : '/admin/spu/platform_page'
    const response = await request<ProductPage>('GET', '/mall4cloud_product' + listPath, {
      signal: context.signal,
      expectedSession: context.token,
      params: { ...query, [audit ? 'reviewStatus' : 'saleStatus']: status || undefined },
    })
    if (
      !Array.isArray(response?.list) ||
      !Number.isSafeInteger(response.pages) ||
      !Number.isSafeInteger(response.total) ||
      !Number.isSafeInteger(response.pageNum) ||
      response.list.some(
        (item) => !item || !idPattern.test(item.spuId) || typeof item.name !== 'string',
      )
    ) {
      throw new Error('商品列表数据不完整，请重新加载。')
    }
    return response
  },
  () => {
    inspection++
    selected.value = undefined
    pending.value = null
    action.value = undefined
    reason.value = ''
    notice.value = ''
    actionError.value = ''
    busy.value = false
  },
)
const { data, loading, error } = page
const selectedId = computed(() => (typeof route.params.id === 'string' ? route.params.id : ''))
watch(
  () => route.fullPath,
  () => {
    keyword.value = typeof route.query.keyword === 'string' ? route.query.keyword : ''
    filter.value =
      typeof route.query.status === 'string' ? route.query.status : audit ? 'PENDING' : ''
  },
  { immediate: true },
)

function pageLink(pageNum: number) {
  return { path: base, query: { ...route.query, pageNum: pageNum === 1 ? undefined : pageNum } }
}

function search() {
  void router.push({
    path: base,
    query: { keyword: keyword.value.trim() || undefined, status: filter.value || undefined },
  })
}

function actionLabel(decision: Decision) {
  return { APPROVE: '通过审核', REJECT: '驳回申请', OFFLINE: '违规下架' }[decision]
}

async function scope(id: string) {
  return serviceIntentScope('platform-product.' + id)
}

watch(
  [selectedId, data],
  async ([id, result]) => {
    if (!id || !result) return
    const snapshot = page.capture()
    const revision = ++inspection
    const current = () => revision === inspection && page.isCurrent(snapshot)
    if (!idPattern.test(id)) {
      actionError.value = '商品编号无效。'
      return
    }
    selected.value ||= result.list.find((item) => item.spuId === id)
    try {
      const storageScope = await scope(id)
      if (!current()) return
      pending.value = readServiceIntent<ProductIntent>(storageScope)
      if (page.can('product:read')) {
        const product = await request<ProductRow>('GET', '/mall4cloud_product/admin/spu', {
          params: { spuId: id },
          expectedSession: snapshot.token,
        })
        if (!current()) return
        if (product?.spuId !== id) throw new Error('商品详情与当前商品不匹配。')
        selected.value = product
      } else if (!selected.value) {
        actionError.value = '该商品不在当前审核队列中。'
      }
    } catch (failure) {
      if (current()) actionError.value = errorMessage(failure)
    }
  },
  { immediate: true },
)

async function submit(recovering = false) {
  const row = selected.value
  const id = selectedId.value
  if (!idPattern.test(id) || (!row && !recovering) || busy.value || (!recovering && pending.value))
    return
  const decision = recovering ? pending.value?.body.decision : action.value
  if (!decision) return
  const body = recovering
    ? pending.value?.body
    : row
      ? { decision, reason: reason.value.trim(), version: row.version }
      : undefined
  if (!body || !Number.isSafeInteger(body.version) || body.version < 1) return
  if (decision !== 'APPROVE' && !body.reason) {
    actionError.value = '请填写处理原因。'
    return
  }
  const snapshot = page.capture()
  const required = decision === 'OFFLINE' ? 'product:offline' : 'product:review'
  let saved = recovering ? pending.value : null
  let storageScope = ''
  busy.value = true
  actionError.value = ''
  notice.value = ''
  try {
    if (!(await page.authorize(required, snapshot))) return
    storageScope = await scope(id)
    if (!page.isCurrent(snapshot)) return
    saved ||= readServiceIntent<ProductIntent>(storageScope)
    if (saved && !recovering) {
      pending.value = saved
      return
    }
    saved ||= beginServiceIntent(storageScope, body)
    pending.value = saved
    const path =
      '/mall4cloud_product/p/spu/' + id + (decision === 'OFFLINE' ? '/offline' : '/review')
    const payload = decision === 'OFFLINE' ? { version: body.version, reason: body.reason } : body
    const result = await request<ProductRow>('POST', path, {
      expectedSession: snapshot.token,
      data: payload,
      headers: { 'Idempotency-Key': saved.key },
    })
    if (!page.isCurrent(snapshot)) return
    if (result?.spuId !== id || !Number.isSafeInteger(result.version)) {
      throw new ApiError('商品操作暂未确认，请核对结果。', 'INVALID_RESPONSE')
    }
    updateServiceIntent(storageScope, saved, 'COMPLETED')
    pending.value = null
    action.value = undefined
    reason.value = ''
    selected.value = result
    notice.value = '商品状态已更新。'
    await page.load()
  } catch (failure) {
    if (!page.isCurrent(snapshot)) return
    if (saved && storageScope) {
      const failedRecovery =
        recovering && failure instanceof ApiError && [401, 403].includes(failure.status)
      if (failedRecovery || requiresSameIntentRecovery(failure) || !(failure instanceof ApiError)) {
        updateServiceIntent(storageScope, saved, 'UNKNOWN')
        actionError.value = '提交结果待确认。请核对当前商品后恢复原操作。'
        await page.load()
        return
      }
      updateServiceIntent(storageScope, saved, 'REJECTED')
      pending.value = null
      if (failure.status === 409) await page.load()
    }
    actionError.value = errorMessage(failure)
  } finally {
    if (page.isCurrent(snapshot)) busy.value = false
  }
}

const description = computed(() => {
  const markup = selected.value?.detail
  if (!markup) return ''
  const document = new DOMParser().parseFromString(markup, 'text/html')
  document.querySelectorAll('script, style, template, iframe').forEach((node) => node.remove())
  document.querySelectorAll('p, div, li, br').forEach((node) => node.append('\n'))
  return document.body.textContent?.trim() || ''
})
</script>

<template>
  <section class="managed-page">
    <header class="managed-heading">
      <h1>{{ title }}</h1>
      <RouterLink v-if="selectedId" :to="{ path: base, query: route.query }" class="button">
        返回列表
      </RouterLink>
    </header>
    <section v-if="selectedId" class="managed-panel" :aria-busy="loading || busy">
      <p v-if="error" role="alert" class="managed-error">{{ error }}</p>
      <p v-if="actionError" role="alert" class="managed-error">{{ actionError }}</p>
      <p v-if="notice" role="status">{{ notice }}</p>
      <p v-if="!selected && loading" role="status">正在读取商品…</p>
      <div v-if="pending" class="managed-actions product-actions">
        <button type="button" class="button" :disabled="busy || loading" @click="page.load">
          查询当前状态
        </button>
        <button
          type="button"
          class="button primary"
          :disabled="busy || loading"
          @click="submit(true)"
        >
          恢复{{ actionLabel(pending.body.decision) }}
        </button>
      </div>
      <template v-if="selected">
        <div class="product-summary">
          <ProductImage
            v-if="selected.mainImgUrl"
            :src="selected.mainImgUrl"
            :alt="selected.name"
          />
          <div>
            <h2>{{ selected.name }}</h2>
            <p v-if="selected.sellingPoint">{{ selected.sellingPoint }}</p>
          </div>
        </div>
        <dl class="managed-meta">
          <div>
            <dt>商品编号</dt>
            <dd>{{ selected.spuId }}</dd>
          </div>
          <div>
            <dt>所属店铺</dt>
            <dd>{{ selected.shopName || selected.shopId }}</dd>
          </div>
          <div>
            <dt>销售状态</dt>
            <dd>{{ saleLabels[selected.saleStatus] || '状态待确认' }}</dd>
          </div>
          <div>
            <dt>审核状态</dt>
            <dd>{{ reviewLabels[selected.reviewStatus] || '状态待确认' }}</dd>
          </div>
          <div>
            <dt>销售价</dt>
            <dd>{{ selected.priceFee == null ? '—' : money(selected.priceFee) }}</dd>
          </div>
          <div v-if="selected.categoryId">
            <dt>分类编号</dt>
            <dd>{{ selected.categoryId }}</dd>
          </div>
          <div v-if="selected.reviewReason">
            <dt>处理原因</dt>
            <dd>{{ selected.reviewReason }}</dd>
          </div>
        </dl>
        <div v-if="selected.images?.length" class="product-actions">
          <h3>商品图集</h3>
          <div class="managed-images">
            <ProductImage
              v-for="url in selected.images"
              :key="url"
              :src="url"
              :alt="selected.name"
            />
          </div>
        </div>
        <div v-if="description" class="product-actions">
          <h3>商品详情</h3>
          <p class="managed-content">{{ description }}</p>
        </div>
        <div v-if="selected.skus?.length" class="product-actions">
          <h3>规格与库存</h3>
          <div class="managed-table">
            <table>
              <thead>
                <tr>
                  <th scope="col">规格</th>
                  <th scope="col">价格</th>
                  <th scope="col">可用库存</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="sku in selected.skus" :key="sku.skuId">
                  <td>{{ sku.skuName || sku.properties || sku.skuId }}</td>
                  <td>{{ sku.priceFee == null ? '—' : money(sku.priceFee) }}</td>
                  <td>{{ sku.stock ?? '—' }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>
        <div v-if="!pending" class="managed-actions product-actions">
          <template
            v-if="audit && selected.reviewStatus === 'PENDING' && page.can('product:review')"
          >
            <button
              type="button"
              class="button primary"
              :disabled="busy || loading"
              @click="action = 'APPROVE'"
            >
              通过
            </button>
            <button
              type="button"
              class="button"
              :disabled="busy || loading"
              @click="action = 'REJECT'"
            >
              驳回
            </button>
          </template>
          <button
            v-if="selected.reviewStatus === 'APPROVED' && page.can('product:offline')"
            type="button"
            class="button"
            :disabled="busy || loading"
            @click="action = 'OFFLINE'"
          >
            违规下架
          </button>
        </div>
        <form v-if="action && !pending" class="product-actions" @submit.prevent="submit()">
          <label class="managed-field"
            >处理原因{{ action === 'APPROVE' ? '（选填）' : '' }}
            <textarea
              v-model="reason"
              maxlength="500"
              :required="action !== 'APPROVE'"
              :disabled="busy"
            />
          </label>
          <div class="managed-actions">
            <button class="button primary" :disabled="busy" type="submit">
              确认{{ actionLabel(action) }}
            </button>
            <button class="button" :disabled="busy" type="button" @click="action = undefined">
              取消
            </button>
          </div>
        </form>
      </template>
      <button
        v-if="(error || actionError) && !selected"
        type="button"
        class="button"
        @click="page.load"
      >
        重新读取
      </button>
    </section>
    <section v-else class="managed-panel" :aria-busy="loading">
      <form class="managed-filters" @submit.prevent="search">
        <label class="managed-field"
          >商品关键词 <input v-model="keyword" maxlength="100" type="search"
        /></label>
        <label class="managed-field"
          >{{ audit ? '审核状态' : '销售状态' }}
          <select v-model="filter">
            <option v-if="!audit" value="">全部</option>
            <option v-for="[value, label] in statusOptions" :key="value" :value="value">
              {{ label }}
            </option>
          </select>
        </label>
        <button class="button primary" type="submit">查询</button>
      </form>
      <p v-if="loading" role="status">正在读取商品…</p>
      <div v-else-if="error">
        <p role="alert" class="managed-error">{{ error }}</p>
        <button class="button" type="button" @click="page.load">重试</button>
      </div>
      <p v-else-if="!data?.list.length" role="status">没有符合条件的商品。</p>
      <template v-else>
        <div class="managed-table">
          <table>
            <thead>
              <tr>
                <th scope="col">商品</th>
                <th scope="col">店铺</th>
                <th scope="col">销售价</th>
                <th scope="col">审核状态</th>
                <th scope="col">销售状态</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in data.list" :key="row.spuId">
                <td>
                  <RouterLink
                    class="desk-product"
                    :to="{ path: base + '/' + row.spuId, query: route.query }"
                  >
                    <ProductImage v-if="row.mainImgUrl" :src="row.mainImgUrl" alt="" />
                    <span
                      >{{ row.name }}<small>SPU {{ row.spuId }}</small></span
                    >
                  </RouterLink>
                </td>
                <td>{{ row.shopName || row.shopId }}</td>
                <td>{{ row.priceFee == null ? '—' : money(row.priceFee) }}</td>
                <td>{{ reviewLabels[row.reviewStatus] || '状态待确认' }}</td>
                <td>{{ saleLabels[row.saleStatus] || '状态待确认' }}</td>
              </tr>
            </tbody>
          </table>
        </div>
        <nav v-if="data.pages > 1" class="managed-pagination" aria-label="商品分页">
          <RouterLink v-if="data.pageNum > 1" :to="pageLink(data.pageNum - 1)" class="button"
            >上一页</RouterLink
          >
          <span>第 {{ data.pageNum }} 页，共 {{ data.pages }} 页</span>
          <RouterLink
            v-if="data.pageNum < Math.min(data.pages, 500)"
            :to="pageLink(data.pageNum + 1)"
            class="button"
            >下一页</RouterLink
          >
        </nav>
      </template>
    </section>
  </section>
</template>

<style scoped>
.product-summary {
  display: flex;
  align-items: start;
  flex-wrap: wrap;
  gap: 16px;
  margin-bottom: 20px;
}
.product-summary :deep(img) {
  width: 96px;
  aspect-ratio: 1;
  object-fit: cover;
}
.product-actions {
  margin-top: 20px;
}
</style>
