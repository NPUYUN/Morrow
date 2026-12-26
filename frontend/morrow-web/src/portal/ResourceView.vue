<script setup lang="ts">
import { vLoadingImage } from '../lib/loadingImage'
import { computed, nextTick, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Sort, SortUp, SortDown, Close } from '@element-plus/icons-vue'
import { ElDialog, ElMessageBox } from 'element-plus'
import 'element-plus/es/components/dialog/style/css'
import 'element-plus/es/components/message-box/style/css'
import { permissions, type Field } from './schema'
import { siteResources } from '@site/resources'
import { adminRole, adminPath } from '../lib/site'
import { portalApi, type Row } from './api'
import { errorMessage } from '../api/client'
import PageState from '../components/PageState.vue'
import ProductImage from '../components/ProductImage.vue'
import { merchantAction, validateResource, requiredResourceField, csvText } from './resource-ux'
import { readImage } from '../lib/image-input'
import { prototypeMode } from '../lib/mode'
import { displayTime } from '../lib/trade'
import StatusBadge from '../components/StatusBadge.vue'
const route = useRoute(),
  router = useRouter()
const role = computed(() => adminRole(route))
const schema = computed(() =>
  siteResources(role.value).find(
    (item) => item.key === String(route.meta.resource || route.params.resource),
  ),
)
const rows = ref<Row[]>([]),
  total = ref(0),
  page = ref(1),
  keyword = ref(''),
  status = ref(''),
  loading = ref(true),
  error = ref(''),
  actionError = ref(''),
  saving = ref(false),
  notice = ref('')
const pageSize = ref(10),
  sortBy = ref(''),
  sortOrder = ref('asc'),
  checked = ref<string[]>([]),
  activeAction = ref('')
const stockIntent = ref('')
const bulkBusy = ref(false),
  imageBusy = ref(false)
const applied = ref({ keyword: '', status: '' })
const isMerchant = computed(() => role.value === 'merchant')
const statusField = computed(() => schema.value?.fields.find((f) => f.key === 'status'))
const columns = computed(() => [...new Set([...(schema.value?.columns || []), 'updated'])])
const batchable = computed(() => isMerchant.value && schema.value?.key === 'products')
const selectedRows = computed(() => rows.value.filter((r) => checked.value.includes(r.id)))
const dialog = ref(false),
  selected = ref<Row | null>(null),
  mode = ref<'edit' | 'detail' | 'action'>('edit'),
  form = ref<Record<string, any>>({})
const actionTitle = computed(() =>
  mode.value === 'detail'
    ? '查看详情'
    : mode.value === 'action'
      ? activeAction.value || '处理'
      : selected.value
        ? '编辑' + schema.value?.title
        : schema.value?.create || '新增',
)
function updateQuery(values: Record<string, string | undefined>) {
  router.replace({ query: { ...route.query, page: undefined, ...values } })
}
function clearFilter(key: 'keyword' | 'status') {
  if (key === 'keyword') keyword.value = ''
  else status.value = ''
  searchRows()
}
function searchRows() {
  updateQuery({ keyword: keyword.value.trim() || undefined, status: status.value || undefined })
}
function reset() {
  keyword.value = ''
  status.value = ''
  updateQuery({ keyword: undefined, status: undefined, sort: undefined, order: undefined })
}
function paginate(delta: number) {
  updateQuery({ page: String(page.value + delta) })
}
function sort(key: string) {
  updateQuery({
    sort: key,
    order: sortBy.value === key && sortOrder.value === 'asc' ? 'desc' : 'asc',
  })
}
function sortable(key: string) {
  return (
    isMerchant.value &&
    ['price', 'stock', 'total', 'rating', 'sort', 'updated', 'threshold', 'discount'].includes(key)
  )
}
function label(key: string) {
  return key === 'updated'
    ? schema.value?.fields.find((f) => f.key === key)?.label || '更新时间'
    : schema.value?.fields.find((field) => field.key === key)?.label || key
}
function rowAction(row: Row) {
  if (
    isMerchant.value &&
    ['products', 'orders', 'aftersales', 'reviews'].includes(schema.value?.key || '')
  )
    return merchantAction(schema.value!.key, row)
  if (schema.value?.key === 'products') return row.status === '已上架' ? '下架' : ''
  return schema.value?.action === '查看' ? '' : schema.value?.action || ''
}
let revision = 0
onUnmounted(() => revision++)
async function load() {
  if (!schema.value) return
  const current = ++revision
  loading.value = true
  error.value = ''
  try {
    const result = await portalApi.list(schema.value.api, {
      keyword: String(route.query.keyword || ''),
      status: String(route.query.status || ''),
      pageNum: page.value,
      pageSize: pageSize.value,
      ...(sortBy.value ? { sortBy: sortBy.value, sortOrder: sortOrder.value } : {}),
    })
    if (current !== revision) return
    rows.value = result.list
    total.value = result.total
    checked.value = checked.value.filter((id) => rows.value.some((r) => r.id === id))
    applied.value = {
      keyword: String(route.query.keyword || ''),
      status: String(route.query.status || ''),
    }
    if (route.params.id && !dialog.value) {
      const row = rows.value.find((row) => row.id === String(route.params.id))
      if (row) show(row, 'detail')
      else notice.value = '没有找到这条记录，请返回列表查询。'
    }
  } catch (e) {
    if (current === revision) error.value = errorMessage(e)
  } finally {
    if (current === revision) loading.value = false
  }
}
async function invalid(message: string) {
  actionError.value = message
  await nextTick()
  document.querySelector<HTMLElement>('.resource-form [role=alert]')?.focus()
}
function exportPage() {
  if (!schema.value || !rows.value.length) return
  const columns = [
    ...schema.value.columns.filter(
      (k) => schema.value?.fields.find((f) => f.key === k)?.type !== 'image',
    ),
    'updated',
  ].map((key) => ({ key, label: label(key) }))
  const url = URL.createObjectURL(
    new Blob([csvText(columns, rows.value)], { type: 'text/csv;charset=utf-8' }),
  )
  const link = document.createElement('a')
  link.href = url
  link.download = schema.value.title + '-第' + page.value + '页.csv'
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
  notice.value = '已导出当前页 ' + rows.value.length + ' 条记录'
}
async function bulkDown() {
  if (
    !selectedRows.value.length ||
    bulkBusy.value ||
    selectedRows.value.some((row) => rowAction(row) !== '下架')
  )
    return
  try {
    await ElMessageBox.confirm(`下架选中的 ${selectedRows.value.length} 件商品？`, '批量下架', {
      confirmButtonText: '下架',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  bulkBusy.value = true
  let success = 0
  const failed: string[] = []
  for (const row of selectedRows.value) {
    try {
      await portalApi.action(schema.value!.api, row.id, '下架')
      success++
    } catch {
      failed.push(row.id)
    }
  }
  checked.value = failed
  await load()
  bulkBusy.value = false
  notice.value =
    `已下架 ${success} 件商品` + (failed.length ? `，${failed.length} 件未确认，请刷新核对。` : '')
}
function show(row: Row | null, kind: 'edit' | 'detail' | 'action') {
  if (kind === 'action' && (!row || !rowAction(row))) return
  activeAction.value = row ? rowAction(row) : ''
  selected.value = row
  mode.value = kind
  form.value = row
    ? JSON.parse(JSON.stringify(row))
    : Object.fromEntries(
        schema.value!.fields.map((field) => [
          field.key,
          field.type === 'permissions'
            ? []
            : field.type === 'select'
              ? field.options?.[0] || ''
              : field.type === 'number'
                ? 0
                : '',
        ]),
      )
  if (kind === 'action') {
    form.value.reason = ''
    form.value.decision = ''
    form.value.carrier = ''
  }
  if (isMerchant.value && schema.value?.key === 'inventory' && kind === 'edit') {
    form.value = { skuId: '', delta: 1, reason: '' }
    stockIntent.value = crypto.randomUUID()
  }
  actionError.value = ''
  dialog.value = true
}
function canDelete(row: Row) {
  if (!schema.value?.create || schema.value.key === 'settings') return false
  if (!isMerchant.value) return true
  if (schema.value.key === 'inventory') return false
  if (schema.value.key === 'products') return row.status === '已下架'
  if (['coupons', 'activities'].includes(schema.value.key)) return row.status === '未开始'
  return true
}
function create() {
  if (schema.value?.key === 'products' && role.value === 'merchant') {
    router.push(adminPath(role.value, 'products/new'))
    return
  }
  if (isMerchant.value && schema.value?.key === 'settings') {
    if (rows.value[0]) show(rows.value[0], 'edit')
    else notice.value = '店铺资料尚未加载，请刷新后重试。'
    return
  }
  show(null, 'edit')
}
async function save() {
  if (!schema.value || saving.value || imageBusy.value) return
  if (
    mode.value === 'action' &&
    (!selected.value || rowAction(selected.value) !== activeAction.value)
  ) {
    await invalid('状态已变化，请刷新列表后重试。')
    return
  }
  if (
    !prototypeMode &&
    Object.values(form.value).some(
      (value) => typeof value === 'string' && /^(data:|blob:)/.test(value),
    )
  ) {
    await invalid('图片尚未上传成功，请稍后重试。')
    return
  }
  const adjusting = isMerchant.value && schema.value.key === 'inventory' && mode.value === 'edit'
  const inventoryRow = rows.value.find((row) => String(row.skuId) === form.value.skuId)
  if (
    adjusting &&
    (!inventoryRow ||
      !Number.isSafeInteger(form.value.delta) ||
      form.value.delta < 1 ||
      !String(form.value.reason || '').trim())
  ) {
    await invalid('请选择SKU、填写正整数补充数量及调整原因。')
    return
  }
  const validation = adjusting
    ? ''
    : validateResource(schema.value, form.value, mode.value === 'action' ? activeAction.value : '')
  if (validation) {
    await invalid(validation)
    return
  }
  saving.value = true
  actionError.value = ''
  try {
    if (adjusting)
      await portalApi.adjustStock(
        {
          skuId: String(inventoryRow!.skuId),
          delta: form.value.delta,
          kind: 'REPLENISH',
          reason: form.value.reason.trim(),
          version: Number(inventoryRow!.version),
        },
        stockIntent.value,
      )
    else if (mode.value === 'action')
      await portalApi.action(schema.value.api, selected.value!.id, activeAction.value, form.value)
    else await portalApi.save(schema.value.api, form.value, Boolean(selected.value))
    dialog.value = false
    notice.value = adjusting
      ? `已为${inventoryRow!.name}（${inventoryRow!.sku}）补充 ${form.value.delta} 件库存`
      : mode.value === 'action'
        ? activeAction.value + '操作已完成'
        : selected.value
          ? '修改已保存'
          : '新增成功'
    await load()
  } catch (e) {
    actionError.value = errorMessage(e)
  } finally {
    saving.value = false
  }
}
async function remove(row: Row) {
  try {
    await ElMessageBox.confirm(
      `删除${schema.value?.title.replace(/管理$/, '')}“${row.name}”？`,
      '确认删除',
      {
        confirmButtonText: '删除',
        cancelButtonText: '取消',
      },
    )
    await portalApi.remove(schema.value!.api, row.id)
    await load()
    notice.value = '已删除'
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') notice.value = errorMessage(e)
  }
}
async function upload(event: Event, field: Field) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (!file) return
  actionError.value = ''
  const target = form.value
  imageBusy.value = true
  try {
    const source = await readImage(file)
    if (dialog.value && form.value === target) form.value[field.key] = source
  } catch (e) {
    actionError.value = errorMessage(e)
    ;(event.target as HTMLInputElement).value = ''
  } finally {
    imageBusy.value = false
  }
}
function format(value: unknown) {
  return Array.isArray(value)
    ? value.join('、')
    : value === undefined || value === ''
      ? '—'
      : String(value)
}
watch(
  () => route.fullPath,
  () => {
    keyword.value = String(route.query.keyword || '')
    status.value = String(route.query.status || '')
    const requestedPage = Number(route.query.page)
    page.value = Number.isSafeInteger(requestedPage) && requestedPage > 0 ? requestedPage : 1
    pageSize.value = [10, 20, 50].includes(Number(route.query.size)) ? Number(route.query.size) : 10
    sortBy.value = sortable(String(route.query.sort || '')) ? String(route.query.sort) : ''
    sortOrder.value = route.query.order === 'desc' ? 'desc' : 'asc'
    dialog.value = false
    checked.value = []
    if (
      isMerchant.value &&
      schema.value?.key === 'products' &&
      sessionStorage.getItem('morrow.merchant.productSaved')
    ) {
      notice.value = '商品已提交审核'
      sessionStorage.removeItem('morrow.merchant.productSaved')
    }
    load()
  },
  { immediate: true },
)
</script>
<template>
  <template v-if="schema"
    ><div class="admin-page-heading">
      <h1>{{ schema.title }}</h1>
      <button v-if="schema.create" class="button primary" @click="create">
        {{ schema.create }}
      </button>
    </div>
    <p v-if="notice" class="inline-notice" role="status">
      {{ notice }}<button @click="notice = ''">关闭</button>
    </p>
    <section class="admin-surface" :class="{ 'merchant-resource': isMerchant }">
      <form class="admin-filter" @submit.prevent="searchRows">
        <label>关键词<input v-model="keyword" placeholder="名称、编号或账号" /></label
        ><label v-if="statusField?.options?.length"
          >状态<select v-model="status" aria-label="状态">
            <option value="">全部</option>
            <option v-for="item in statusField?.options" :key="item">
              {{ item }}
            </option>
          </select></label
        ><button class="button primary">查询</button
        ><button type="button" class="button" @click="reset">重置</button>
      </form>
      <div
        v-if="isMerchant && (applied.keyword || applied.status)"
        class="applied-filters"
        aria-label="已应用筛选"
      >
        <button v-if="applied.keyword" @click="clearFilter('keyword')">
          关键词：{{ applied.keyword }} <Close aria-hidden="true" /></button
        ><button v-if="applied.status" @click="clearFilter('status')">
          状态：{{ applied.status }} <Close aria-hidden="true" />
        </button>
      </div>
      <div v-if="isMerchant" class="list-tools">
        <span>共 {{ total }} 条</span>
        <div>
          <button
            v-if="batchable"
            class="button"
            :disabled="
              !selectedRows.length ||
              bulkBusy ||
              selectedRows.some((row) => rowAction(row) !== '下架')
            "
            @click="bulkDown"
          >
            批量下架<span v-if="checked.length">（{{ checked.length }}）</span></button
          ><button class="button" :disabled="loading || !rows.length" @click="exportPage">
            导出当前页
          </button>
        </div>
      </div>
      <p v-if="loading" class="table-empty" role="status">正在加载…</p>
      <PageState v-else-if="error" title="列表暂时无法加载" :message="error" error @retry="load" />
      <div v-else class="table-scroll">
        <table class="data-table responsive-resource-table">
          <thead>
            <tr>
              <th v-if="batchable" class="selection-cell">
                <input
                  type="checkbox"
                  aria-label="选择本页商品"
                  :checked="rows.length > 0 && checked.length === rows.length"
                  :disabled="bulkBusy"
                  @change="
                    checked = ($event.target as HTMLInputElement).checked
                      ? rows.map((row) => row.id)
                      : []
                  "
                />
              </th>
              <th
                v-for="key in columns"
                :key="key"
                :aria-sort="
                  sortable(key)
                    ? sortBy === key
                      ? sortOrder === 'asc'
                        ? 'ascending'
                        : 'descending'
                      : 'none'
                    : undefined
                "
              >
                <button v-if="sortable(key)" class="column-sort" @click="sort(key)">
                  {{ label(key) }}
                  <component
                    :is="sortBy === key ? (sortOrder === 'asc' ? SortUp : SortDown) : Sort"
                    aria-hidden="true"
                  /></button
                ><template v-else>{{ label(key) }}</template>
              </th>
              <th class="operation-column">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in rows" :key="row.id">
              <td v-if="batchable" class="selection-cell">
                <input
                  v-model="checked"
                  :value="row.id"
                  type="checkbox"
                  :aria-label="`选择${row.name}`"
                  :disabled="bulkBusy"
                />
              </td>
              <td
                v-for="key in columns.filter((key) => key !== 'updated')"
                :key="key"
                :data-label="label(key)"
              >
                <div v-if="isMerchant && key === 'name' && row.image" class="resource-product">
                  <ProductImage :src="String(row.image)" :alt="String(row.name)" />
                  <div>
                    <strong>{{ row.name }}</strong><span v-if="row.brand" class="muted">{{
                      row.brand
                    }}</span>
                  </div>
                </div>
                <StatusBadge v-else-if="key === 'status'" :value="format(row[key])" /><span
                  v-else
                  >{{ format(row[key]) }}</span
                >
              </td>
              <td class="muted" :data-label="label('updated')">
                {{ row.updated ? displayTime(String(row.updated)) : '—' }}
              </td>
              <td class="row-actions">
                <button @click="show(row, 'detail')">查看</button
                ><button
                  v-if="schema.create && !(isMerchant && schema.key === 'inventory')"
                  @click="
                    schema.key === 'products' && role === 'merchant'
                      ? router.push(adminPath(role, 'products/' + row.id + '/edit'))
                      : show(row, 'edit')
                  "
                >
                  编辑</button
                ><button
                  v-if="rowAction(row)"
                  :disabled="saving || bulkBusy"
                  @click="show(row, 'action')"
                >
                  {{ rowAction(row) }}</button
                ><button v-if="canDelete(row)" @click="remove(row)">删除</button>
              </td>
            </tr>
          </tbody>
        </table>
        <div v-if="!rows.length" class="table-empty">
          <h2>暂无相关记录</h2>
          <p>
            {{
              applied.keyword || applied.status
                ? '调整查询条件后重试。'
                : schema.create
                  ? '点击上方按钮创建记录。'
                  : '有新的记录时会显示在这里。'
            }}
          </p>
        </div>
      </div>
      <div class="table-pagination">
        <span v-if="!isMerchant">共 {{ total }} 条</span
        ><label v-if="isMerchant"
          >每页条数<select
            v-model.number="pageSize"
            aria-label="每页条数"
            @change="updateQuery({ size: String(pageSize) })"
          >
            <option :value="10">10条</option>
            <option :value="20">20条</option>
            <option :value="50">50条</option>
          </select></label
        ><template v-if="total > pageSize"
          ><button class="button" :disabled="page <= 1" @click="paginate(-1)">上一页</button
          ><span>{{ page }} / {{ Math.max(1, Math.ceil(total / pageSize)) }}</span
          ><button class="button" :disabled="page * pageSize >= total" @click="paginate(1)">
            下一页
          </button></template
        >
      </div>
    </section>
    <ElDialog
      v-model="dialog"
      :title="actionTitle"
      width="680px"
      :close-on-click-modal="!saving"
      :close-on-press-escape="!saving"
      :show-close="!saving"
      destroy-on-close
      ><form class="resource-form" novalidate @submit.prevent="save">
        <template v-if="mode === 'action'"
          ><dl class="detail-list">
            <div v-for="field in schema.fields.slice(0, 4)" :key="field.key">
              <dt>{{ field.label }}</dt>
              <dd>{{ format(selected?.[field.key]) }}</dd>
            </div>
          </dl>
          <p v-if="isMerchant && schema.key === 'aftersales'" class="wide">
            售后类型：{{ selected?.type || '待确认' }}
          </p>
          <template v-if="activeAction === '发货'"
            ><label
              >承运商<select v-model="form.carrier" :disabled="saving" required>
                <option value="">请选择</option>
                <option>顺丰速运</option>
                <option>圆通速递</option>
                <option>中通快递</option>
              </select></label
            ><label
              >物流单号<input
                v-model="form.tracking"
                :readonly="saving"
                required /></label></template
          ><template v-else-if="['审核', '处理', '验收'].includes(activeAction)"
            ><label
              >审核结果<select v-model="form.decision" :disabled="saving" required>
                <option value="">请选择</option>
                <option>{{ activeAction === '验收' ? '通过' : '已通过' }}</option>
                <option>{{ activeAction === '验收' ? '不通过' : '已驳回' }}</option>
              </select></label
            ><label
              >处理意见<textarea
                v-model="form.reason"
                :required="form.decision === '已驳回'"
                rows="4"
              /></label></template
          ><label v-else-if="activeAction === '回复'"
            >回复内容<textarea v-model="form.reply" required rows="4" /></label
          ><label v-else>操作说明<textarea v-model="form.reason" rows="3" /></label></template
        ><template v-else-if="isMerchant && schema.key === 'inventory' && mode === 'edit'">
          <label class="wide"
            >商品规格（必填）<select
              v-model="form.skuId"
              aria-label="商品规格（必填）"
              :disabled="saving"
            >
              <option value="">请选择商品规格</option>
              <option v-for="row in rows" :key="row.id" :value="String(row.skuId)">
                {{ row.name }} · {{ row.sku }}
              </option>
            </select></label
          >
          <label
            >补充数量（必填）<input
              v-model.number="form.delta"
              type="number"
              min="1"
              step="1"
              :readonly="saving"
          /></label>
          <label class="wide"
            >调整原因（必填）<textarea v-model="form.reason" maxlength="200" :readonly="saving" />
          </label> </template
        ><template
          v-else-if="
            mode === 'detail' && isMerchant && ['orders', 'aftersales'].includes(schema.key)
          "
          ><dl class="detail-list wide">
            <div v-for="field in schema.fields" :key="field.key">
              <dt>{{ field.label }}</dt>
              <dd>{{ format(selected?.[field.key]) }}</dd>
            </div>
            <div v-if="selected?.paymentMethod">
              <dt>付款方式</dt>
              <dd>{{ selected.paymentMethod }}</dd>
            </div>
            <div v-if="selected?.createTime">
              <dt>创建时间</dt>
              <dd>{{ displayTime(String(selected.createTime)) }}</dd>
            </div>
          </dl>
          <div class="wide">
            <h3>商品明细</h3>
            <div
              v-for="(item, index) in (selected?.orderItems as any[]) || []"
              :key="index"
              class="resource-detail-item"
            >
              <ProductImage :src="item.imgUrl" :alt="item.name" />
              <div>
                <strong>{{ item.name }}</strong>
                <p>{{ item.skuName }} × {{ item.count }}</p>
              </div>
              <span>¥{{ (item.unitPriceFee / 100).toFixed(2) }}</span>
            </div>
            <p v-if="!(selected?.orderItems as any[])?.length" class="muted">
              暂无商品明细，请稍后重试。
            </p>
          </div>
          <div v-if="selected?.orderAddr" class="wide">
            <h3>收货信息</h3>
            <p>
              {{ (selected.orderAddr as any).consignee }} {{ (selected.orderAddr as any).mobile }}
            </p>
            <p>
              {{ (selected.orderAddr as any).province }} {{ (selected.orderAddr as any).city }}
              {{ (selected.orderAddr as any).area }} {{ (selected.orderAddr as any).addr }}
            </p>
          </div></template
        ><template v-else
          ><label
            v-for="field in schema.fields"
            :key="field.key"
            :class="{ wide: field.type === 'textarea' || field.type === 'permissions' }"
            ><span
              >{{ field.label
              }}<span
                v-if="
                  mode !== 'detail' &&
                  (requiredResourceField(schema.key, field.key) || field.required)
                "
                >（必填）</span
              ></span
            ><select
              v-if="field.type === 'select'"
              v-model="form[field.key]"
              :aria-label="field.label"
              :disabled="mode === 'detail' || saving"
            >
              <option v-for="option in field.options" :key="option">{{ option }}</option></select
            ><textarea
              v-else-if="field.type === 'textarea'"
              v-model="form[field.key]"
              :aria-label="field.label"
              rows="4"
              :readonly="mode === 'detail' || saving" />
            <div v-else-if="field.type === 'permissions'" class="permission-options">
              <label v-for="permission in permissions" :key="permission"
                ><input
                  v-model="form[field.key]"
                  :aria-label="field.label"
                  type="checkbox"
                  :value="permission"
                  :disabled="mode === 'detail' || saving"
                />{{ permission }}</label
              >
            </div>
            <div v-else-if="field.type === 'image'" class="upload-field">
              <img
                v-loading-image
                v-if="form[field.key]"
                :src="form[field.key]"
                alt="图片预览"
              /><input
                v-if="mode !== 'detail'"
                type="file"
                accept="image/png,image/jpeg,image/webp"
                @change="upload($event, field)"
              /><span v-else-if="!form[field.key]">暂无图片</span>
            </div>
            <input
              v-else
              v-model="form[field.key]"
              :aria-label="field.label"
              :type="
                field.type === 'number'
                  ? 'number'
                  : field.type === 'date'
                    ? 'date'
                    : field.type === 'password'
                      ? 'password'
                      : 'text'
              "
              :min="field.type === 'number' ? 0 : undefined"
              :step="field.type === 'number' ? 'any' : undefined"
              :required="field.key === 'name' || field.required"
              :readonly="mode === 'detail' || saving"
              maxlength="100" /></label
        ></template>
        <p v-if="actionError" class="field-error wide" role="alert" tabindex="-1">
          {{ actionError }}
        </p>
        <footer class="dialog-actions wide">
          <button type="button" class="button" :disabled="saving" @click="dialog = false">
            {{ mode === 'detail' ? '关闭' : '取消' }}</button><button
            v-if="mode !== 'detail'"
            class="button primary"
            :disabled="saving || imageBusy"
          >
            {{ saving ? '正在保存…' : mode === 'action' ? '确认' + activeAction : '保存' }}
          </button>
        </footer>
      </form></ElDialog
    ></template
  ><PageState v-else title="页面不存在"
    ><RouterLink :to="adminPath(role)" class="button">返回工作台</RouterLink></PageState
  >
</template>
