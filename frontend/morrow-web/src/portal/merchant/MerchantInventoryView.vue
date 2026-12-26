<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError, errorMessage } from '../../api/client'
import PageState from '../../components/PageState.vue'
import { useMerchantContext } from './useMerchantContext'
import {
  merchantApi,
  type MerchantInventory,
  type MerchantInventoryLedger,
  type MerchantPage,
  type PageQuery,
  type StockAdjustmentInput,
} from './api'
import { createCsv, downloadCsv, formatChinaTime } from './format'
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
const result = ref<MerchantPage<MerchantInventory> | null>(null)
const loading = ref(true)
const error = ref('')
const actionError = ref('')
const notice = ref('')
const keyword = ref('')
const pageSize = ref<10 | 20 | 50>(20)
const page = ref(1)
const selected = ref<MerchantInventory | null>(null)
const delta = ref('')
const reason = ref('')
const saving = ref(false)
const pendingWrites = ref<Record<string, MerchantWriteIntent | null>>({})
const ledgerSku = ref<MerchantInventory | null>(null)
const ledger = ref<MerchantPage<MerchantInventoryLedger> | null>(null)
const ledgerLoading = ref(false)
const ledgerError = ref('')
let loadVersion = 0
let controller: AbortController | undefined
let mounted = true

function isCurrent(snapshot: ReturnType<typeof context.capture>, version: number) {
  return mounted && context.isCurrent(snapshot) && version === loadVersion
}

function blockReadPermission() {
  result.value = null
  error.value = '当前会话未取得 inventory:read 权限，已隐藏库存数据。'
}

function syncFromUrl() {
  keyword.value = typeof route.query.keyword === 'string' ? route.query.keyword : ''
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
  void router.replace({ path: '/inventory', query })
}

async function load() {
  const snapshot = context.capture()
  const version = ++loadVersion
  controller?.abort()
  controller = new AbortController()
  loading.value = true
  error.value = ''
  try {
    if (!snapshot.token) return
    const query: PageQuery = {
      pageNum: page.value,
      pageSize: pageSize.value,
      ...(keyword.value.trim() ? { keyword: keyword.value.trim() } : {}),
    }
    const response = await merchantApi.inventoryPage(query, {
      sessionId: snapshot.token,
      signal: controller.signal,
    })
    if (!isCurrent(snapshot, version)) return
    if (context.permissionSession.value && !context.can('inventory:read')) {
      blockReadPermission()
      return
    }
    result.value = response
    pendingWrites.value = Object.fromEntries(
      response.list.map((row) => [
        row.skuId,
        readMerchantWriteIntent('inventory-replenish', row.skuId, snapshot.token),
      ]),
    )
  } catch (caught) {
    if (!isCurrent(snapshot, version) || controller.signal.aborted) return
    error.value = errorMessage(caught)
  } finally {
    if (isCurrent(snapshot, version)) loading.value = false
  }
}

function submitFilters() {
  writeQuery(1)
}

function clearFilters() {
  keyword.value = ''
  writeQuery(1)
}

function changePage(next: number) {
  if (!result.value || next < 1 || next > Math.max(result.value.pages, 1)) return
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

function openReplenish(row: MerchantInventory) {
  if (saving.value || pendingWrites.value[row.skuId]) return
  selected.value = row
  delta.value = ''
  reason.value = ''
  actionError.value = ''
}

function closeReplenish() {
  if (saving.value) return
  selected.value = null
  delta.value = ''
  reason.value = ''
}

async function checkPermission(snapshot: ReturnType<typeof context.capture>) {
  const session = await context.refreshPermissions(snapshot)
  if (!context.isCurrent(snapshot)) return false
  return session?.permissions.includes('inventory:adjust') === true
}

async function applyIntent(
  intent: MerchantWriteIntent,
  row: MerchantInventory,
  permissionChecked = false,
  recovering = false,
) {
  if (saving.value) return
  const snapshot = context.capture()
  if (!snapshot.token || !context.isCurrent(snapshot)) return
  saving.value = true
  actionError.value = ''
  try {
    if (!permissionChecked && !(await checkPermission(snapshot))) {
      if (context.isCurrent(snapshot))
        actionError.value = '当前会话没有库存调整权限，或权限信息尚未取得。'
      if (!recovering) {
        clearMerchantWriteIntent('inventory-replenish', row.skuId, intent.operationId)
        pendingWrites.value = { ...pendingWrites.value, [row.skuId]: null }
      }
      return
    }
    if (!context.isCurrent(snapshot)) return
    const response = await merchantApi.replenish(
      intent.body as unknown as StockAdjustmentInput,
      intent.idempotencyKey,
      { sessionId: snapshot.token },
    )
    if (!context.isCurrent(snapshot)) return
    clearMerchantWriteIntent('inventory-replenish', row.skuId, intent.operationId)
    pendingWrites.value = { ...pendingWrites.value, [row.skuId]: null }
    selected.value = null
    const quantity = Number(intent.body.delta)
    notice.value = `${response.name} / ${response.skuName}：补充 ${quantity} 件；实物库存 ${response.actualStock}，预占 ${response.reservedStock}，可售 ${response.availableStock}，版本 ${response.version}。`
    await load()
  } catch (caught) {
    if (!context.isCurrent(snapshot)) return
    const apiError = caught instanceof ApiError ? caught : undefined
    if (apiError?.status === 409 || apiError?.details.operationState === 'REJECTED') {
      clearMerchantWriteIntent('inventory-replenish', row.skuId, intent.operationId)
      pendingWrites.value = { ...pendingWrites.value, [row.skuId]: null }
      if (apiError.status === 403) await context.refreshPermissions(snapshot)
      if (!context.isCurrent(snapshot)) return
      actionError.value = `${errorMessage(caught)} 已刷新库存；不会自动重试旧版本补货，请核对后重新确认。`
      await load()
      return
    }
    pendingWrites.value = { ...pendingWrites.value, [row.skuId]: intent }
    actionError.value = `${errorMessage(caught)} 本次补货已保留，可用同一请求恢复。`
  } finally {
    if (context.isCurrent(snapshot)) saving.value = false
  }
}

async function replenish() {
  const row = selected.value
  if (!row || saving.value) return
  if (pendingWrites.value[row.skuId]) {
    actionError.value = '上次补货结果尚未确认，请使用原请求恢复后再发起新的补货。'
    return
  }
  const quantity = Number(delta.value)
  const why = reason.value.trim()
  if (
    !/^\d+$/.test(delta.value) ||
    !Number.isSafeInteger(quantity) ||
    quantity < 1 ||
    quantity > 2147483647
  ) {
    actionError.value = '补货数量必须是 1—2147483647 的正整数。'
    return
  }
  if (!why || why.length > 200) {
    actionError.value = '请填写 1—200 个字符的补货原因。'
    return
  }
  const snapshot = context.capture()
  if (!(await checkPermission(snapshot))) {
    if (context.isCurrent(snapshot))
      actionError.value = '当前会话没有库存调整权限，或权限信息尚未取得。'
    return
  }
  if (!context.isCurrent(snapshot)) return
  if (saving.value || pendingWrites.value[row.skuId] || selected.value !== row) return
  const body: StockAdjustmentInput = {
    skuId: row.skuId,
    delta: quantity,
    kind: 'REPLENISH',
    reason: why,
    version: row.version,
  }
  const intent = createMerchantWriteIntent(
    'inventory-replenish',
    row.skuId,
    'POST',
    '/mall4cloud_product/m/inventory/adjustments',
    body,
    snapshot.token,
  )
  pendingWrites.value = { ...pendingWrites.value, [row.skuId]: intent }
  await applyIntent(intent, row, true)
}

async function recover(row: MerchantInventory) {
  const snapshot = context.capture()
  const intent = readMerchantWriteIntent('inventory-replenish', row.skuId, snapshot.token)
  if (!intent) {
    pendingWrites.value = { ...pendingWrites.value, [row.skuId]: null }
    return
  }
  await applyIntent(intent, row, false, true)
}

async function openLedger(row: MerchantInventory) {
  if (!context.can('inventory:read')) return
  const snapshot = context.capture()
  ledgerSku.value = row
  ledger.value = null
  ledgerError.value = ''
  ledgerLoading.value = true
  try {
    const response = await merchantApi.inventoryLedger(
      row.skuId,
      { pageNum: 1, pageSize: 20 },
      { sessionId: snapshot.token },
    )
    if (!context.isCurrent(snapshot) || !mounted || ledgerSku.value?.skuId !== row.skuId) return
    ledger.value = response
  } catch (caught) {
    if (!context.isCurrent(snapshot) || !mounted) return
    ledgerError.value = errorMessage(caught)
  } finally {
    if (context.isCurrent(snapshot) && mounted) ledgerLoading.value = false
  }
}

function closeLedger() {
  ledgerSku.value = null
  ledger.value = null
  ledgerError.value = ''
}

function exportCurrentPage() {
  if (!context.can('inventory:read') || !result.value) return
  downloadCsv(
    '库存-当前页.csv',
    ['SPU ID', '商品名称', 'SKU ID', '规格', '实物库存', '预占库存', '可售库存', '版本'],
    result.value.list.map((row) => [
      row.spuId,
      row.name,
      row.skuId,
      row.skuName,
      row.actualStock,
      row.reservedStock,
      row.availableStock,
      row.version,
    ]),
  )
}

watch(
  () => route.fullPath,
  () => {
    syncFromUrl()
    void load()
  },
  { immediate: true },
)
watch(context.sessionId, () => {
  result.value = null
  selected.value = null
  delta.value = ''
  reason.value = ''
  saving.value = false
  pendingWrites.value = {}
  ledgerSku.value = null
  ledger.value = null
  ledgerLoading.value = false
  ledgerError.value = ''
  actionError.value = ''
  notice.value = ''
  void load()
})
watch(context.permissionSession, (permission) => {
  if (permission && !permission.permissions.includes('inventory:read')) blockReadPermission()
})
onBeforeUnmount(() => {
  mounted = false
  controller?.abort()
})
</script>

<template>
  <section class="merchant-resource">
    <div class="admin-page-heading">
      <div>
        <h1>库存管理</h1>
        <p class="muted">补库存仅增加实物库存；预占、可售和流水读取服务端结果。</p>
      </div>
      <button
        class="button"
        :disabled="!context.can('inventory:read') || !result"
        @click="exportCurrentPage"
      >
        导出当前页
      </button>
    </div>
    <p v-if="permissionError" class="merchant-warning" role="status">
      权限信息暂不可用，库存写入已关闭：{{ permissionError }}
      <button
        class="text-button"
        :disabled="permissionLoading"
        @click="context.refreshPermissions()"
      >
        重试授权
      </button>
    </p>
    <p v-else-if="!context.can('inventory:read')" class="merchant-warning" role="status">
      当前会话未取得库存读取权限。
    </p>

    <form class="admin-filter merchant-filter" @submit.prevent="submitFilters">
      <label
        >关键词<input v-model="keyword" maxlength="100" placeholder="商品名称、SKU 或编号"
      /></label>
      <button class="button primary">查询</button
      ><button type="button" class="button" @click="clearFilters">重置</button>
    </form>
    <PageState v-if="loading" title="正在读取库存" message="请稍候。" />
    <PageState
      v-else-if="error"
      title="库存列表暂时无法加载"
      :message="error"
      error
      @retry="load"
    />
    <div v-else-if="result && !result.list.length" class="admin-surface empty-state" role="status">
      暂无库存记录。
    </div>
    <div v-else-if="result" class="admin-surface">
      <div class="merchant-table-wrap">
        <table class="data-table merchant-table">
          <thead>
            <tr>
              <th>商品 / 规格</th>
              <th>SKU</th>
              <th>实物</th>
              <th>预占</th>
              <th>可售</th>
              <th>版本</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in result.list" :key="row.skuId">
              <td data-label="商品 / 规格">
                <strong>{{ row.name }}</strong><small>{{ row.skuName }}</small>
              </td>
              <td data-label="SKU">{{ row.skuId }}</td>
              <td data-label="实物">{{ row.actualStock }}</td>
              <td data-label="预占">{{ row.reservedStock }}</td>
              <td data-label="可售">
                <strong :class="{ 'stock-empty': row.availableStock === 0 }">{{
                  row.availableStock ?? '—'
                }}</strong>
              </td>
              <td data-label="版本">{{ row.version }}</td>
              <td data-label="操作" class="row-actions">
                <button
                  :disabled="!context.can('inventory:adjust') || Boolean(pendingWrites[row.skuId])"
                  @click="openReplenish(row)"
                >
                  补库存
                </button>
                <button :disabled="!context.can('inventory:read')" @click="openLedger(row)">
                  查看流水
                </button>
                <button v-if="pendingWrites[row.skuId]" :disabled="saving" @click="recover(row)">
                  恢复上次操作
                </button>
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
        <button class="button" :disabled="page >= result.pages" @click="changePage(page + 1)">
          下一页
        </button>
      </div>
    </div>

    <p v-if="notice" class="inline-notice" role="status">{{ notice }}</p>
    <p v-if="actionError && !selected" class="field-error" role="alert">{{ actionError }}</p>

    <div v-if="selected" class="merchant-dialog-backdrop" @click.self="closeReplenish">
      <section
        class="merchant-dialog admin-surface"
        role="dialog"
        aria-modal="true"
        aria-labelledby="replenish-title"
      >
        <h2 id="replenish-title">补充库存</h2>
        <p>{{ selected.name }} / {{ selected.skuName }}（SKU {{ selected.skuId }}）</p>
        <p>
          当前实物 {{ selected.actualStock }}，预占 {{ selected.reservedStock }}，可售
          {{ selected.availableStock }}，版本 {{ selected.version }}
        </p>
        <label
          >补货数量<input v-model="delta" inputmode="numeric" type="number" min="1" step="1"
        /></label>
        <label>补货原因<textarea v-model="reason" maxlength="200" rows="3" /></label>
        <p v-if="actionError" class="field-error" role="alert">{{ actionError }}</p>
        <div class="merchant-dialog-actions">
          <button class="button" :disabled="saving" @click="closeReplenish">取消</button>
          <button
            class="button primary"
            :disabled="
              saving || !context.can('inventory:adjust') || Boolean(pendingWrites[selected.skuId])
            "
            @click="replenish"
          >
            {{ saving ? '正在提交…' : '确认补货' }}
          </button>
          <button
            v-if="pendingWrites[selected.skuId]"
            class="button"
            :disabled="saving"
            @click="recover(selected)"
          >
            恢复本次补货
          </button>
        </div>
      </section>
    </div>

    <div v-if="ledgerSku" class="merchant-dialog-backdrop" @click.self="closeLedger">
      <section
        class="merchant-dialog admin-surface"
        role="dialog"
        aria-modal="true"
        aria-labelledby="ledger-title"
      >
        <div class="admin-page-heading">
          <h2 id="ledger-title">库存流水：{{ ledgerSku.skuName }}</h2>
          <button class="button" @click="closeLedger">关闭</button>
        </div>
        <p v-if="ledgerLoading" role="status">正在读取流水…</p>
        <p v-else-if="ledgerError" class="field-error" role="alert">{{ ledgerError }}</p>
        <p v-else-if="ledger && !ledger.list.length" role="status">暂无库存流水。</p>
        <div v-else-if="ledger" class="merchant-ledger-list">
          <article v-for="item in ledger.list" :key="item.entryId">
            <strong
              >{{ item.kind }} · {{ item.actualDelta > 0 ? '+' : '' }}{{ item.actualDelta }}</strong
            >
            <span>实物 {{ item.actualAfter }} · 预占 {{ item.reservedAfter }}</span>
            <time>{{ formatChinaTime(item.createdAt) }}</time>
            <p>{{ item.reason }}</p>
          </article>
        </div>
      </section>
    </div>
  </section>
</template>
