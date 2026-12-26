<script setup lang="ts">
import { vLoadingImage } from '../../lib/loadingImage'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError, errorMessage } from '../../api/client'
import PageState from '../../components/PageState.vue'
import { useMerchantContext } from './useMerchantContext'
import {
  merchantApi,
  type MerchantPage,
  type MerchantProduct,
  type ProductQuery,
  type ProductStatusInput,
} from './api'
import {
  formatChinaTime,
  formatCnyFee,
  downloadCsv,
  productReviewLabel,
  productSaleLabel,
} from './format'
import {
  clearMerchantWriteIntent,
  createMerchantWriteIntent,
  readMerchantWriteIntent,
  type MerchantWriteIntent,
} from './write-intents'

const route = useRoute()
const router = useRouter()
const context = useMerchantContext()
const permissionError = context.permissionError
const permissionLoading = context.permissionLoading
const productId = computed(() => (typeof route.params.id === 'string' ? route.params.id : ''))
const detail = ref<MerchantProduct | null>(null)
const result = ref<MerchantPage<MerchantProduct> | null>(null)
const loading = ref(true)
const error = ref('')
const actionError = ref('')
const notice = ref('')
const keyword = ref('')
const saleStatus = ref<'' | 'ON_SALE' | 'SOLD_OUT' | 'OFF_SHELF'>('')
const pageSize = ref<10 | 20 | 50>(20)
const page = ref(1)
const selectedStatus = ref<0 | 1 | null>(null)
const reason = ref('')
const saving = ref(false)
const pendingWrites = ref<Record<string, MerchantWriteIntent | null>>({})
let loadVersion = 0
let controller: AbortController | undefined
let mounted = true

const products = computed(() => result.value?.list || [])
const pages = computed(() => Math.max(result.value?.pages || 0, 1))
const canReadProducts = computed(() =>
  productId.value
    ? context.can('product:read') || context.can('product:product:read')
    : context.can('product:read') || context.can('product:product:page'),
)

function isCurrent(snapshot: ReturnType<typeof context.capture>, requestVersion: number) {
  return mounted && context.isCurrent(snapshot) && requestVersion === loadVersion
}

function hasForeignShop(row: MerchantProduct) {
  const tenantId = context.permissionSession.value?.tenantId
  return Boolean(tenantId && tenantId !== '0' && row.shopId !== tenantId)
}

function blockForeignShop() {
  result.value = null
  detail.value = null
  error.value = '服务端返回了不属于当前店铺的商品，已停止展示和操作。'
}

function blockReadPermission() {
  result.value = null
  detail.value = null
  error.value = '当前会话未取得当前商品页面的读取权限，已隐藏商品数据。'
}

function syncFiltersFromUrl() {
  keyword.value = typeof route.query.keyword === 'string' ? route.query.keyword : ''
  const sale = typeof route.query.saleStatus === 'string' ? route.query.saleStatus : ''
  saleStatus.value = ['ON_SALE', 'SOLD_OUT', 'OFF_SHELF'].includes(sale)
    ? (sale as '' | 'ON_SALE' | 'SOLD_OUT' | 'OFF_SHELF')
    : ''
  const size = Number(route.query.pageSize)
  pageSize.value = size === 10 || size === 50 ? size : 20
  const requestedPage = Number(route.query.pageNum)
  page.value = Number.isSafeInteger(requestedPage) && requestedPage > 0 ? requestedPage : 1
}

function writeQuery(nextPage = 1) {
  const query: Record<string, string> = {
    pageNum: String(nextPage),
    pageSize: String(pageSize.value),
  }
  if (keyword.value.trim()) query.keyword = keyword.value.trim()
  if (saleStatus.value) query.saleStatus = saleStatus.value
  void router.replace({ path: '/products', query })
}

async function load() {
  const snapshot = context.capture()
  const requestVersion = ++loadVersion
  controller?.abort()
  controller = new AbortController()
  loading.value = true
  error.value = ''
  actionError.value = ''
  try {
    if (!snapshot.token) return
    if (productId.value) {
      detail.value = null
      const row = await merchantApi.product(productId.value, {
        sessionId: snapshot.token,
        signal: controller.signal,
      })
      if (!isCurrent(snapshot, requestVersion)) return
      if (context.permissionSession.value && !canReadProducts.value) {
        blockReadPermission()
        return
      }
      if (hasForeignShop(row)) {
        blockForeignShop()
        return
      }
      detail.value = row
      pendingWrites.value = {
        [row.spuId]: readMerchantWriteIntent('product-status', row.spuId, snapshot.token),
      }
    } else {
      detail.value = null
      const keywordValue = keyword.value.trim()
      const query: ProductQuery = {
        pageNum: page.value,
        pageSize: pageSize.value,
        ...(keywordValue
          ? /^[1-9]\d{0,18}$/.test(keywordValue)
            ? { spuId: keywordValue }
            : { name: keywordValue }
          : {}),
        ...(saleStatus.value
          ? {
              spuStatus:
                saleStatus.value === 'ON_SALE' ? 1 : saleStatus.value === 'SOLD_OUT' ? 2 : 3,
            }
          : {}),
      }
      const pageResult = await merchantApi.productPage(query, {
        sessionId: snapshot.token,
        signal: controller.signal,
      })
      if (!isCurrent(snapshot, requestVersion)) return
      if (context.permissionSession.value && !canReadProducts.value) {
        blockReadPermission()
        return
      }
      if (pageResult.list.some(hasForeignShop)) {
        blockForeignShop()
        return
      }
      result.value = pageResult
      pendingWrites.value = Object.fromEntries(
        pageResult.list.map((row) => [
          row.spuId,
          readMerchantWriteIntent('product-status', row.spuId, snapshot.token),
        ]),
      )
    }
  } catch (caught) {
    if (!isCurrent(snapshot, requestVersion) || controller.signal.aborted) return
    error.value = errorMessage(caught)
  } finally {
    if (isCurrent(snapshot, requestVersion)) loading.value = false
  }
}

function submitFilters() {
  writeQuery(1)
}

function clearFilters() {
  keyword.value = ''
  saleStatus.value = ''
  writeQuery(1)
}

function changePage(next: number) {
  if (next < 1 || next > pages.value) return
  page.value = next
  writeQuery(next)
}

function changePageSize(event: Event) {
  const value = Number((event.target as HTMLSelectElement).value)
  if (value === 10 || value === 20 || value === 50) {
    pageSize.value = value
    writeQuery(1)
  }
}

function saleTarget(product: MerchantProduct): 0 | 1 | null {
  if (product.reviewStatus !== 'APPROVED' || product.version === null) return null
  if (product.saleStatus === 'ON_SALE') return 0
  if (product.saleStatus === 'OFF_SHELF' && product.hasStock) return 1
  return null
}

function actionLabel(product: MerchantProduct) {
  const target = saleTarget(product)
  return target === 0 ? '下架商品' : target === 1 ? '上架商品' : ''
}

async function refreshPermission(permission: string, snapshot: ReturnType<typeof context.capture>) {
  const permissionResult = await context.refreshPermissions(snapshot)
  if (!context.isCurrent(snapshot)) return false
  return permissionResult?.permissions.includes(permission) === true
}

function keepPending(intent: MerchantWriteIntent) {
  const current = pendingWrites.value[intent.body.spuId as string]
  if (!current || current.operationId !== intent.operationId) {
    pendingWrites.value = { ...pendingWrites.value, [intent.body.spuId as string]: intent }
  }
}

async function applyStatus(
  intent: MerchantWriteIntent,
  row: MerchantProduct,
  permissionChecked = false,
) {
  if (saving.value) return
  const snapshot = context.capture()
  if (!snapshot.token || !context.isCurrent(snapshot)) return
  saving.value = true
  actionError.value = ''
  try {
    if (!permissionChecked && !(await refreshPermission('product:publish', snapshot))) {
      if (context.isCurrent(snapshot))
        actionError.value = '当前会话没有商品上下架权限，或权限信息尚未取得。'
      return
    }
    if (!context.isCurrent(snapshot)) return
    const response = await merchantApi.changeProductStatus(
      intent.body as unknown as ProductStatusInput,
      intent.idempotencyKey,
      { sessionId: snapshot.token },
    )
    if (!context.isCurrent(snapshot)) return
    clearMerchantWriteIntent('product-status', row.spuId, intent.operationId)
    pendingWrites.value = { ...pendingWrites.value, [row.spuId]: null }
    detail.value = response
    selectedStatus.value = null
    reason.value = ''
    notice.value = `${response.name}：${productSaleLabel(response.saleStatus)}`
    await load()
  } catch (caught) {
    if (!context.isCurrent(snapshot)) return
    const apiError = caught instanceof ApiError ? caught : undefined
    if (apiError?.status === 409 || apiError?.details.operationState === 'REJECTED') {
      clearMerchantWriteIntent('product-status', row.spuId, intent.operationId)
      pendingWrites.value = { ...pendingWrites.value, [row.spuId]: null }
      if (apiError.status === 403) await context.refreshPermissions(snapshot)
      if (!context.isCurrent(snapshot)) return
      await load()
      if (context.isCurrent(snapshot)) {
        actionError.value = `${errorMessage(caught)} 请刷新商品状态后重新确认本次变更。`
      }
      return
    }
    keepPending(intent)
    actionError.value = `${errorMessage(caught)} 本次操作已保留；恢复时会读取服务器状态，不会自动重发。`
  } finally {
    if (context.isCurrent(snapshot)) saving.value = false
  }
}

async function confirmStatus(row: MerchantProduct) {
  const target = selectedStatus.value
  const why = reason.value.trim()
  if (target === null || row.version === null) return
  if (!why || why.length > 200) {
    actionError.value = '请填写 1—200 个字符的操作原因。'
    return
  }
  const snapshot = context.capture()
  if (!(await refreshPermission('product:publish', snapshot))) {
    if (context.isCurrent(snapshot))
      actionError.value = '当前会话没有商品上下架权限，或权限信息尚未取得。'
    return
  }
  if (!context.isCurrent(snapshot)) return
  const body: ProductStatusInput = {
    spuId: row.spuId,
    version: row.version,
    status: target,
    reason: why,
  }
  const intent = createMerchantWriteIntent(
    'product-status',
    row.spuId,
    'PUT',
    '/mall4cloud_product/admin/spu/prod_status',
    body,
    snapshot.token,
  )
  pendingWrites.value = { ...pendingWrites.value, [row.spuId]: intent }
  await applyStatus(intent, row, true)
}

function beginStatusChange(row: MerchantProduct) {
  selectedStatus.value = saleTarget(row)
  void confirmStatus(row)
}

async function recoverStatus(row: MerchantProduct) {
  const snapshot = context.capture()
  const intent = readMerchantWriteIntent('product-status', row.spuId, snapshot.token)
  if (!intent) {
    pendingWrites.value = { ...pendingWrites.value, [row.spuId]: null }
    return
  }
  if (!snapshot.token || saving.value) return
  saving.value = true
  actionError.value = ''
  try {
    if (!(await refreshPermission('product:publish', snapshot))) {
      if (context.isCurrent(snapshot))
        actionError.value = '当前会话没有商品上下架权限，或权限信息尚未取得。'
      return
    }
    if (!context.isCurrent(snapshot)) return
    const latest = await merchantApi.product(row.spuId, { sessionId: snapshot.token })
    if (!context.isCurrent(snapshot)) return
    if (hasForeignShop(latest)) {
      blockForeignShop()
      return
    }
    detail.value = latest
    const expectedVersion = Number(intent.body.version)
    const expectedStatus = Number(intent.body.status)
    if (
      latest.version === expectedVersion + 1 &&
      ((expectedStatus === 1 && latest.saleStatus === 'ON_SALE') ||
        (expectedStatus === 0 && latest.saleStatus === 'OFF_SHELF'))
    ) {
      clearMerchantWriteIntent('product-status', row.spuId, intent.operationId)
      pendingWrites.value = { ...pendingWrites.value, [row.spuId]: null }
      notice.value = `${latest.name}：服务器当前版本已反映该上下架目标。`
    } else if (latest.version !== expectedVersion) {
      clearMerchantWriteIntent('product-status', row.spuId, intent.operationId)
      pendingWrites.value = { ...pendingWrites.value, [row.spuId]: null }
      actionError.value = '商品版本已变化，已载入服务器最新状态；旧请求不会重放，请核对后重新操作。'
    } else {
      keepPending(intent)
      actionError.value = '服务器版本尚未变化，暂不能确认上次结果。原请求已保留，系统不会自动重发。'
    }
  } catch (caught) {
    if (!context.isCurrent(snapshot)) return
    actionError.value = `${errorMessage(caught)} 原请求仍保留；可以稍后再次读取状态核验。`
  } finally {
    if (context.isCurrent(snapshot)) saving.value = false
  }
}

function exportCurrentPage() {
  if (!canReadProducts.value || !result.value) return
  downloadCsv(
    '商品-当前页.csv',
    [
      '商品ID',
      '商品名称',
      '销售价（元）',
      '审核状态',
      '销售状态',
      '可售库存',
      '更新时间（北京时间）',
    ],
    result.value.list.map((row) => [
      row.spuId,
      row.name,
      formatCnyFee(row.priceFee),
      productReviewLabel(row.reviewStatus),
      productSaleLabel(row.saleStatus),
      row.hasStock === null ? '待详情核验' : row.hasStock ? '有库存' : '无可售库存',
      formatChinaTime(row.updatedAt),
    ]),
  )
}

watch(
  () => route.fullPath,
  () => {
    syncFiltersFromUrl()
    void load()
  },
  { immediate: true },
)
watch(context.sessionId, () => {
  result.value = null
  detail.value = null
  selectedStatus.value = null
  reason.value = ''
  saving.value = false
  pendingWrites.value = {}
  actionError.value = ''
  notice.value = ''
  void load()
})
watch(context.permissionSession, (permission) => {
  if (!permission) return
  if (!canReadProducts.value) {
    blockReadPermission()
    return
  }
  if (permission.tenantId === '0') return
  if (detail.value && detail.value.shopId !== permission.tenantId) blockForeignShop()
  if (result.value?.list.some((row) => row.shopId !== permission.tenantId)) blockForeignShop()
})
onBeforeUnmount(() => {
  mounted = false
  controller?.abort()
})
</script>

<template>
  <section class="merchant-resource">
    <div class="admin-page-heading">
      <h1>商品管理</h1>
      <div class="row-actions">
        <RouterLink v-if="productId" class="button" to="/products">返回商品列表</RouterLink>
        <button
          v-else
          class="button"
          :disabled="!canReadProducts || !result"
          @click="exportCurrentPage"
        >
          导出当前页
        </button>
        <RouterLink
          v-if="context.can('product:write') && !productId"
          class="button primary"
          to="/products/new"
        >
          新增商品
        </RouterLink>
        <RouterLink
          v-if="detail && detail.reviewStatus !== 'PENDING' && context.can('product:write')"
          class="button primary"
          :to="`/products/${detail.spuId}/edit`"
        >
          编辑商品
        </RouterLink>
      </div>
    </div>

    <p v-if="permissionError" class="merchant-warning" role="status">
      权限信息暂不可用，商品写入已关闭：{{ permissionError }}
      <button
        class="text-button"
        :disabled="permissionLoading"
        @click="context.refreshPermissions()"
      >
        {{ permissionLoading ? '正在刷新…' : '重试授权' }}
      </button>
    </p>
    <p v-else-if="!canReadProducts" class="merchant-warning" role="status">
      当前会话未取得当前商品页面的读取权限。<button
        class="text-button"
        @click="context.refreshPermissions()"
      >
        刷新授权
      </button>
    </p>

    <template v-if="productId">
      <PageState v-if="loading" title="正在读取商品详情" message="请稍候。" />
      <PageState
        v-else-if="error"
        title="商品详情暂时无法加载"
        :message="error"
        error
        @retry="load"
      />
      <article v-else-if="detail" class="admin-surface merchant-detail">
        <div class="merchant-detail-heading">
          <img
            v-loading-image
            v-if="detail.mainImgUrl"
            :src="detail.mainImgUrl"
            :alt="detail.name"
          />
          <div>
            <h2>{{ detail.name }}</h2>
            <p class="muted">商品 ID：{{ detail.spuId }} · 店铺：{{ detail.shopName }}</p>
            <p>
              分类 ID：{{ detail.categoryId }} · 更新时间：{{ formatChinaTime(detail.updatedAt) }}
            </p>
          </div>
        </div>
        <dl class="merchant-facts">
          <div>
            <dt>销售价</dt>
            <dd>{{ formatCnyFee(detail.priceFee) }}</dd>
          </div>
          <div>
            <dt>划线价</dt>
            <dd>{{ formatCnyFee(detail.marketPriceFee) }}</dd>
          </div>
          <div>
            <dt>审核</dt>
            <dd>{{ productReviewLabel(detail.reviewStatus) }}</dd>
          </div>
          <div>
            <dt>销售状态</dt>
            <dd>{{ productSaleLabel(detail.saleStatus) }}</dd>
          </div>
          <div>
            <dt>实物库存汇总</dt>
            <dd>{{ detail.totalStock ?? '—' }}</dd>
          </div>
          <div>
            <dt>可售库存</dt>
            <dd>{{ detail.hasStock === null ? '暂不可用' : detail.hasStock ? '有' : '无' }}</dd>
          </div>
          <div>
            <dt>已售</dt>
            <dd>{{ detail.saleNum ?? '—' }}</dd>
          </div>
          <div>
            <dt>版本</dt>
            <dd>{{ detail.version }}</dd>
          </div>
        </dl>
        <p v-if="detail.reviewReason" class="merchant-long-text">
          审核说明：{{ detail.reviewReason }}
        </p>
        <div class="merchant-skus">
          <h3>SKU</h3>
          <div v-for="sku in detail.skus" :key="sku.skuId" class="merchant-sku-row">
            <strong>{{ sku.skuName }}</strong><span>ID {{ sku.skuId }}</span>
            <span
              >可售 {{ sku.stock ?? '暂不可用' }} / 实物 {{ sku.actualStock ?? '暂不可用' }} / 预占
              {{ sku.reservedStock ?? '暂不可用' }}</span
            >
          </div>
        </div>
        <div v-if="pendingWrites[detail.spuId]" class="merchant-recovery" role="status">
          上次上下架结果尚未确认。恢复会用原商品读取服务器状态，不会再次发送写请求。
          <button class="button" :disabled="saving" @click="recoverStatus(detail)">
            恢复本次操作
          </button>
        </div>
        <div v-if="saleTarget(detail) !== null" class="merchant-action-form">
          <h3>{{ actionLabel(detail) }}</h3>
          <label>
            操作原因
            <textarea
              v-model="reason"
              rows="3"
              maxlength="200"
              placeholder="填写操作原因（最多200字）"
            />
          </label>
          <button
            class="button primary"
            :disabled="
              saving || !context.can('product:publish') || Boolean(pendingWrites[detail.spuId])
            "
            @click="beginStatusChange(detail)"
          >
            {{ saving ? '正在处理…' : actionLabel(detail) }}
          </button>
          <span v-if="!context.can('product:publish')" class="muted"
            >需要 product:publish 授权</span
          >
        </div>
        <p v-else class="merchant-warning" role="status">
          当前审核、销售或库存状态不允许上下架。审核状态与销售状态分别显示，以服务器状态为准。
        </p>
        <p v-if="notice" class="inline-notice" role="status">{{ notice }}</p>
        <p v-if="actionError" class="field-error" role="alert">{{ actionError }}</p>
      </article>
    </template>

    <template v-else>
      <form class="admin-filter merchant-filter" @submit.prevent="submitFilters">
        <label
          >关键词<input v-model="keyword" maxlength="100" placeholder="商品名称（精确匹配）或编号"
        /></label>
        <p class="muted">审核状态会显示在列表中；当前服务端列表没有审核状态筛选字段。</p>
        <label>
          销售和库存
          <select v-model="saleStatus">
            <option value="">全部</option>
            <option value="ON_SALE">销售中且有库存</option>
            <option value="SOLD_OUT">销售中但售罄</option>
            <option value="OFF_SHELF">已下架</option>
          </select>
        </label>
        <button class="button primary">查询</button
        ><button type="button" class="button" @click="clearFilters">重置</button>
      </form>
      <PageState v-if="loading" title="正在读取商品" message="请稍候。" />
      <PageState
        v-else-if="error"
        title="商品列表暂时无法加载"
        :message="error"
        error
        @retry="load"
      />
      <div v-else-if="result && !products.length" class="admin-surface empty-state" role="status">
        暂无符合条件的商品。
      </div>
      <div v-else-if="result" class="admin-surface">
        <div class="merchant-table-wrap">
          <table class="data-table merchant-table">
            <thead>
              <tr>
                <th>商品</th>
                <th>价格</th>
                <th>审核</th>
                <th>销售状态</th>
                <th>库存</th>
                <th>更新时间</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in products" :key="row.spuId">
                <td data-label="商品">
                  <RouterLink class="merchant-product-link" :to="`/products/${row.spuId}`">
                    <img v-loading-image :src="row.mainImgUrl" :alt="row.name" /><span
                      ><strong>{{ row.name }}</strong
                      ><small>ID {{ row.spuId }}</small></span
                    >
                  </RouterLink>
                </td>
                <td data-label="价格">{{ formatCnyFee(row.priceFee) }}</td>
                <td data-label="审核">{{ productReviewLabel(row.reviewStatus) }}</td>
                <td data-label="销售状态">{{ productSaleLabel(row.saleStatus) }}</td>
                <td data-label="库存">
                  {{ row.hasStock === null ? '可售库存请查看详情' : row.hasStock ? '有' : '无' }}
                </td>
                <td data-label="更新时间">{{ formatChinaTime(row.updatedAt) }}</td>
                <td data-label="操作" class="row-actions">
                  <RouterLink :to="`/products/${row.spuId}`">查看</RouterLink>
                  <RouterLink
                    v-if="context.can('product:write') && row.reviewStatus !== 'PENDING'"
                    :to="`/products/${row.spuId}/edit`"
                  >
                    编辑
                  </RouterLink>
                  <button
                    v-if="pendingWrites[row.spuId]"
                    :disabled="saving"
                    @click="recoverStatus(row)"
                  >
                    恢复操作
                  </button>
                  <span v-if="pendingWrites[row.spuId]" class="muted">上次结果待核验</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <div class="table-pagination merchant-pagination">
          <label
            >每页<select :value="pageSize" @change="changePageSize">
              <option>10</option>
              <option>20</option>
              <option>50</option>
            </select></label
          >
          <span
            >共 {{ result.total }} 项 · 第 {{ result.pageNum }} /
            {{ Math.max(result.pages, 1) }} 页</span
          >
          <button class="button" :disabled="page <= 1" @click="changePage(page - 1)">上一页</button>
          <button class="button" :disabled="page >= pages" @click="changePage(page + 1)">
            下一页
          </button>
        </div>
      </div>
    </template>
  </section>
</template>
