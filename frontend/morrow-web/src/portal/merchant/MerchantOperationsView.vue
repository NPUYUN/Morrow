<script setup lang="ts">
import { vLoadingImage } from '../../lib/loadingImage'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { errorMessage, operationState } from '../../api/client'
import PageState from '../../components/PageState.vue'
import { siteStorageKey } from '../../lib/site'
import {
  merchantOperationsApi,
  readIds,
  readMerchantRow,
  readText,
  recordId,
  type MerchantList,
  type MerchantResource,
  type MerchantRow,
  type TenantRequest,
} from './operations-api'
import { productEditorApi, productId, type ProductCategory } from './product-editor-api'
import { useMerchantContext } from './useMerchantContext'
import '../management/management.scss'

type Field = { key: string; label: string; kind?: 'status' | 'image' | 'list' | 'account' }
type Resource = {
  title: string
  item: string
  columns: Field[]
  create?: string[]
  read?: string[]
  editGap?: string
  filter?: string
}
interface OperationForm {
  mode: 'new' | 'edit'
  id?: string
  name: string
  description: string
  code: string
  phone: string
  values: string
  seq: number
  status: number
  parentId: string
  roleIds: string[]
}
const resources: Record<MerchantResource, Resource> = {
  categories: {
    title: '店铺分类',
    item: '分类',
    filter: '分类名称',
    columns: [
      { key: 'pathName', label: '分类' },
      { key: 'seq', label: '排序' },
      { key: 'status', label: '状态', kind: 'status' },
    ],
    create: ['product:category:save', 'adm-cat:write'],
    read: ['product:category:shopRead', 'adm-cat:read'],
    editGap: '分类编辑与删除等待支持版本校验的接口。',
  },
  attributes: {
    title: '商品属性',
    item: '属性',
    filter: '属性名称',
    columns: [
      { key: 'name', label: '属性' },
      { key: 'attrValues', label: '销售规格值', kind: 'list' },
      { key: 'desc', label: '描述' },
    ],
    create: ['product:attr:save', 'adm-attr:write'],
    read: ['product:attr:read', 'adm-attr:read'],
    editGap: '修改已用规格需校验版本和商品引用，等待属性接口更新。',
  },
  'hot-search': {
    title: '热搜管理',
    item: '热搜词',
    filter: '搜索词',
    columns: [
      { key: 'content', label: '搜索词' },
      { key: 'seq', label: '排序' },
      { key: 'status', label: '状态', kind: 'status' },
    ],
    create: ['admin:hotSearch:save', 'adm-hot:write'],
    editGap: '热搜词编辑与删除等待版本校验。',
  },
  banners: {
    title: '轮播管理',
    item: '轮播图',
    columns: [
      { key: 'imgUrl', label: '轮播图', kind: 'image' },
      { key: 'spuId', label: '商品编号' },
      { key: 'seq', label: '排序' },
      { key: 'status', label: '状态', kind: 'status' },
    ],
    editGap: '轮播创建和编辑等待文件校验与排期接口。',
  },
  employees: {
    title: '员工管理',
    item: '员工',
    filter: '员工姓名',
    columns: [
      { key: 'nickName', label: '姓名' },
      { key: 'code', label: '工号' },
      { key: 'phoneNum', label: '手机号' },
      { key: 'hasAccount', label: '登录账号', kind: 'account' },
      { key: 'status', label: '状态', kind: 'status' },
    ],
    create: ['admin:shopUser:save', 'adm-user:write'],
  },
  roles: {
    title: '角色管理',
    item: '角色',
    columns: [
      { key: 'roleName', label: '角色名' },
      { key: 'remark', label: '说明' },
    ],
    create: ['adm-role:write'],
    read: ['adm-role:read'],
    editGap: '角色授权编辑等待菜单权限目录和角色版本。',
  },
}
const route = useRoute()
const context = useMerchantContext()
const resource = computed(() => String(route.meta.resource) as MerchantResource)
const view = computed(() => resources[resource.value])
const detailId = computed(() => productId(route.params.id) || '')
const page = ref(1)
const searchText = ref('')
const keyword = ref('')
const result = ref<MerchantList>()
const selected = ref<MerchantRow>()
const account = ref<{ username: string; status: unknown }>()
const detailLoading = ref(false)
const detailError = ref('')
const loading = ref(true)
const saving = ref(false)
const error = ref('')
const notice = ref('')
const formError = ref('')
const form = ref<OperationForm>()
const categoryParents = ref<ProductCategory[]>([])
const roleOptions = ref<{ id: string; name: string }[]>()
const writeKey = computed(() => siteStorageKey('merchantWrite.manage.' + resource.value))
const unresolved = ref<{ owner: string; name: string }>()
let epoch = 0
let detailEpoch = 0

const canCreate = computed(() => Boolean(view.value.create?.some(context.can)))
const canEmployeeEdit = computed(
  () =>
    resource.value === 'employees' &&
    (context.can('admin:shopUser:update') || context.can('adm-user:write')),
)
function snapshot() {
  const sessionId = context.sessionId.value
  const tenantId = context.permissionSession.value?.tenantId
  return sessionId && tenantId ? { sessionId, tenantId } : null
}
function belongs(ctx: TenantRequest) {
  return (
    ctx.sessionId === context.sessionId.value &&
    ctx.tenantId === context.permissionSession.value?.tenantId
  )
}
function roleNames(value: unknown) {
  const ids = readIds(value)
  return ids.map((id) => roleOptions.value?.find((role) => role.id === id)?.name || id).join('、')
}
function status(value: unknown, positive = '启用', negative = '停用') {
  return value === 1 ? positive : value === 0 ? negative : '—'
}
function display(row: MerchantRow, column: Field) {
  const value = row[column.key]
  if (column.kind === 'status') return status(value)
  if (column.kind === 'account') return status(value, '已开通', '未开通')
  if (column.kind === 'list')
    return Array.isArray(value)
      ? value
          .map((item) => readText(readMerchantRow(item).value))
          .filter(Boolean)
          .join('、') || '—'
      : '—'
  return typeof value === 'number' ? String(value) : readText(value) || '—'
}
function addressable(row: MerchantRow) {
  return !detailId.value || recordId(resource.value, row) === detailId.value
}
function search() {
  keyword.value = searchText.value.trim()
  page.value = 1
  void load()
}
async function load() {
  const version = ++epoch
  const ctx = snapshot()
  result.value = undefined
  error.value = ''
  if (!ctx) return
  loading.value = true
  const key = resource.value
  try {
    if (view.value.read && !view.value.read.some(context.can))
      throw new Error('当前账号没有读取此页面的权限。')
    const data = await merchantOperationsApi.list(key, page.value, keyword.value, ctx)
    if (version !== epoch || !belongs(ctx)) return
    result.value = data
    if (detailId.value) {
      const row = data.rows.find(addressable)
      if (row) void openDetail(row)
      else if (
        key === 'categories' ||
        key === 'attributes' ||
        key === 'employees' ||
        key === 'roles'
      )
        void readDetail(key, detailId.value, ctx)
    }
  } catch (cause) {
    if (version === epoch && belongs(ctx)) error.value = errorMessage(cause)
  } finally {
    if (version === epoch && belongs(ctx)) loading.value = false
  }
}
function readUnknown() {
  unresolved.value = undefined
  try {
    const row = JSON.parse(sessionStorage.getItem(writeKey.value) || 'null')
    if (row?.owner === context.sessionId.value) unresolved.value = row
  } catch {
    return
  }
}
watch(context.sessionId, () => {
  result.value = undefined
  selected.value = undefined
  form.value = undefined
  account.value = undefined
  roleOptions.value = undefined
  ++detailEpoch
  readUnknown()
})
watch(
  context.permissionSession,
  (session) => {
    if (session) void load()
  },
  { immediate: true },
)
watch(page, () => void load())
readUnknown()

async function readDetail(
  key: 'categories' | 'attributes' | 'employees' | 'roles',
  id: string,
  ctx: TenantRequest,
) {
  const version = ++detailEpoch
  detailLoading.value = true
  detailError.value = ''
  account.value = undefined
  try {
    const detail = await merchantOperationsApi.detail(key, id, ctx)
    if (version !== detailEpoch || !belongs(ctx)) return
    selected.value = detail
    if (key === 'employees' && detail.hasAccount === 1) {
      const data = await merchantOperationsApi.employeeAccount(id, ctx)
      if (version === detailEpoch && belongs(ctx)) account.value = data
    }
  } catch (cause) {
    if (version === detailEpoch && belongs(ctx)) detailError.value = errorMessage(cause)
  } finally {
    if (version === detailEpoch && belongs(ctx)) detailLoading.value = false
  }
}
async function openDetail(row: MerchantRow) {
  const ctx = snapshot()
  if (!ctx) return
  const key = resource.value
  selected.value = row
  detailError.value = ''
  account.value = undefined
  if (key === 'attributes' || key === 'employees' || key === 'roles' || key === 'categories')
    await readDetail(key, recordId(key, row), ctx)
}
async function openForm(mode: 'new' | 'edit') {
  const ctx = snapshot()
  if (!ctx || unresolved.value || (mode === 'edit' ? !canEmployeeEdit.value : !canCreate.value))
    return
  const row = selected.value
  formError.value = ''
  notice.value = ''
  try {
    if (resource.value === 'categories')
      categoryParents.value = (await productEditorApi.categories('shop', ctx)).filter(
        (entry) => entry.level === 0,
      )
    if (resource.value === 'employees')
      roleOptions.value = await merchantOperationsApi.assignableRoles(ctx)
    if (!belongs(ctx)) return
    form.value = {
      mode,
      id: mode === 'edit' && row ? recordId(resource.value, row) : undefined,
      name: mode === 'edit' && row ? readText(row.nickName) : '',
      code: mode === 'edit' && row ? readText(row.code) : '',
      phone: mode === 'edit' && row ? readText(row.phoneNum) : '',
      description: '',
      values: '',
      seq: 0,
      status: mode === 'edit' && row?.status === 0 ? 0 : 1,
      parentId: '0',
      roleIds: mode === 'edit' ? readIds(row?.roleIds) : [],
    }
  } catch (cause) {
    if (belongs(ctx)) formError.value = errorMessage(cause)
  }
}
function dataForWrite(form: OperationForm) {
  const name = form.name.trim()
  if (!name) throw new Error('请输入名称。')
  switch (resource.value) {
    case 'categories':
      return {
        name,
        parentId: form.parentId,
        level: form.parentId === '0' ? 0 : 1,
        seq: form.seq,
        status: form.status,
        desc: form.description.trim(),
      }
    case 'attributes': {
      const values = [
        ...new Set(
          form.values
            .split(/[,，\n]/)
            .map((value) => value.trim())
            .filter(Boolean),
        ),
      ]
      if (!values.length) throw new Error('请至少填写一个销售规格值。')
      return {
        name,
        desc: form.description.trim(),
        attrType: 0,
        searchType: 0,
        attrValues: values.map((value) => ({ value })),
        categoryIds: [],
      }
    }
    case 'hot-search':
      return { content: name, title: name, seq: form.seq, status: form.status }
    case 'employees':
      if (form.phone && !/^1\d{10}$/.test(form.phone)) throw new Error('请输入有效的 11 位手机号。')
      return {
        nickName: name,
        code: form.code.trim(),
        phoneNum: form.phone,
        roleIds: form.roleIds,
        status: form.status,
      }
    case 'roles':
      return { roleName: name, remark: form.description.trim(), menuIds: [], menuPermissionIds: [] }
    default:
      throw new Error('该操作暂不可用。')
  }
}
async function save() {
  const ctx = snapshot()
  const draft = form.value
  const key = resource.value
  if (!ctx || !draft || saving.value || unresolved.value || key === 'banners') return
  if (draft.mode === 'edit' ? !canEmployeeEdit.value : !canCreate.value) return
  formError.value = ''
  try {
    const data = dataForWrite(draft)
    const attempt = { owner: ctx.sessionId, name: draft.name.trim() }
    sessionStorage.setItem(writeKey.value, JSON.stringify(attempt))
    unresolved.value = attempt
    saving.value = true
    if (draft.mode === 'edit' && draft.id)
      await merchantOperationsApi.changeEmployee(draft.id, data, ctx)
    else await merchantOperationsApi.create(key, data, ctx)
    if (!belongs(ctx)) return
    sessionStorage.removeItem(writeKey.value)
    unresolved.value = undefined
    form.value = undefined
    selected.value = undefined
    notice.value = '保存成功。'
    await load()
  } catch (cause) {
    if (!belongs(ctx)) return
    if (operationState(cause) === 'REJECTED') {
      sessionStorage.removeItem(writeKey.value)
      unresolved.value = undefined
    }
    formError.value = errorMessage(cause)
  } finally {
    if (belongs(ctx)) saving.value = false
  }
}
function reviewUnknown() {
  searchText.value = unresolved.value?.name || ''
  search()
}
function resolveUnknown() {
  sessionStorage.removeItem(writeKey.value)
  unresolved.value = undefined
  form.value = undefined
}
function closeOperationDetail() {
  selected.value = undefined
  detailEpoch += 1
}
function closeOperationForm() {
  form.value = undefined
  formError.value = ''
}
</script>

<template>
  <section class="managed-page merchant-operations">
    <header class="managed-heading">
      <h1>{{ view.title }}</h1>
      <button
        v-if="canCreate"
        type="button"
        class="button primary"
        :disabled="Boolean(unresolved)"
        @click="openForm('new')"
      >
        新增{{ view.item }}
      </button>
    </header>
    <p v-if="unresolved && !saving" class="inline-notice" role="status">
      「{{ unresolved.name }}」的保存结果待确认。
      <button type="button" class="text-button" @click="reviewUnknown">查询记录</button>
      <button type="button" class="text-button" @click="resolveUnknown">已核对，结束恢复</button>
    </p>
    <p v-if="notice" class="inline-notice" role="status">{{ notice }}</p>
    <p v-if="formError && !form" class="field-error" role="alert">{{ formError }}</p>
    <template v-if="context.permissionError.value">
      <PageState
        title="无法读取账号权限"
        :message="context.permissionError.value"
        error
        @retry="context.refreshPermissions()"
      />
    </template>
    <PageState v-else-if="loading" :title="'正在读取' + view.title" />
    <PageState
      v-else-if="error"
      :title="'无法读取' + view.title"
      :message="error"
      error
      @retry="load"
    />
    <div v-else class="managed-panel">
      <form v-if="view.filter" class="managed-filters" @submit.prevent="search">
        <label class="managed-field"
          >{{ view.filter }}<input v-model="searchText" maxlength="100" type="search"
        /></label>
        <button class="button" type="submit">搜索</button>
      </form>
      <p v-if="!result?.rows.length" role="status">
        {{ keyword ? '没有找到匹配的记录' : '暂无' + view.item }}
      </p>
      <div v-else class="managed-table">
        <table>
          <thead>
            <tr>
              <th v-for="column in view.columns" :key="column.key" scope="col">
                {{ column.label }}
              </th>
              <th scope="col">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in result.rows" :key="recordId(resource, row)">
              <td v-for="column in view.columns" :key="column.key" :data-label="column.label">
                <img
                  v-loading-image
                  v-if="column.kind === 'image' && readText(row[column.key])"
                  class="banner-thumbnail"
                  :src="readText(row[column.key])"
                  alt="轮播图"
                />
                <template v-else>{{ display(row, column) }}</template>
              </td>
              <td data-label="操作">
                <button type="button" class="text-button" @click="openDetail(row)">查看</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <nav
        v-if="result && result.pages > 1"
        class="managed-actions merchant-pages"
        aria-label="分页"
      >
        <button type="button" class="button" :disabled="page === 1" @click="page -= 1">
          上一页
        </button>
        <span>{{ page }} / {{ result.pages }} 页</span>
        <button type="button" class="button" :disabled="page >= result.pages" @click="page += 1">
          下一页
        </button>
      </nav>
    </div>
    <article v-if="selected" class="managed-panel" aria-label="记录详情">
      <div class="managed-heading">
        <h2>{{ view.item }}详情</h2>
        <button type="button" class="text-button" @click="closeOperationDetail">收起</button>
      </div>
      <dl class="managed-meta">
        <div
          v-for="column in view.columns.filter((column) => column.kind !== 'image')"
          :key="column.key"
        >
          <dt>{{ column.label }}</dt>
          <dd>{{ display(selected, column) }}</dd>
        </div>
        <div v-if="resource === 'employees'">
          <dt>角色</dt>
          <dd>{{ roleNames(selected.roleIds) || '—' }}</dd>
        </div>
        <div v-if="resource === 'employees' && account">
          <dt>登录名</dt>
          <dd>{{ account.username || '—' }}</dd>
        </div>
        <div v-if="resource === 'roles'">
          <dt>菜单权限</dt>
          <dd>{{ readIds(selected.menuPermissionIds).join('、') || '—' }}</dd>
        </div>
      </dl>
      <p v-if="detailLoading" role="status">正在读取详情…</p>
      <p v-if="detailError" class="field-error" role="alert">{{ detailError }}</p>
      <button
        v-if="canEmployeeEdit && !detailLoading && !detailError"
        type="button"
        class="button"
        :disabled="Boolean(unresolved)"
        @click="openForm('edit')"
      >
        编辑员工
      </button>
    </article>
    <section v-if="form" class="managed-panel" aria-label="记录表单">
      <h2>{{ form.mode === 'edit' ? '编辑' : '新增' }}{{ view.item }}</h2>
      <form @submit.prevent="save">
        <fieldset :disabled="saving || Boolean(unresolved)">
          <label class="managed-field"
            >{{ resource === 'hot-search' ? '搜索词' : '名称'
            }}<input v-model="form.name" maxlength="60" required
          /></label>
          <label v-if="resource === 'categories'" class="managed-field"
            >上级分类
            <select v-model="form.parentId">
              <option value="0">一级分类</option>
              <option v-for="parent in categoryParents" :key="parent.id" :value="parent.id">
                {{ parent.name }}
              </option>
            </select>
          </label>
          <label v-if="resource === 'attributes'" class="managed-field"
            >销售规格值
            <textarea
              v-model="form.values"
              placeholder="多个值用逗号分隔"
              maxlength="2000"
              required
            />
          </label>
          <label
            v-if="resource === 'categories' || resource === 'attributes' || resource === 'roles'"
            class="managed-field"
            >说明
            <textarea v-model="form.description" maxlength="200" rows="3" />
          </label>
          <template v-if="resource === 'employees'">
            <label class="managed-field">工号<input v-model="form.code" maxlength="30" /></label>
            <label class="managed-field"
              >手机号<input v-model="form.phone" type="tel" maxlength="11"
            /></label>
            <label v-for="role in roleOptions" :key="role.id" class="operator-role">
              <input v-model="form.roleIds" type="checkbox" :value="role.id" /> {{ role.name }}
            </label>
            <p v-if="roleOptions && !roleOptions.length">当前无可分配角色。</p>
          </template>
          <label v-if="resource === 'categories' || resource === 'hot-search'" class="managed-field"
            >排序
            <input v-model.number="form.seq" type="number" min="0" max="999999" required />
          </label>
          <label
            v-if="
              resource === 'categories' || resource === 'hot-search' || resource === 'employees'
            "
            class="managed-field"
            >状态
            <select v-model="form.status">
              <option :value="1">启用</option>
              <option :value="0">停用</option>
            </select>
          </label>
        </fieldset>
        <p v-if="formError" class="field-error" role="alert">{{ formError }}</p>
        <div class="managed-actions">
          <button type="submit" class="button primary" :disabled="saving || Boolean(unresolved)">
            {{ saving ? '正在保存…' : '保存' }}
          </button>
          <button type="button" class="button" :disabled="saving" @click="closeOperationForm">
            取消
          </button>
        </div>
      </form>
    </section>
    <p v-if="view.editGap" class="muted">{{ view.editGap }}</p>
  </section>
</template>

<style scoped>
.merchant-operations {
  max-width: 1280px;
}
.merchant-pages {
  justify-content: flex-end;
  margin-top: 14px;
}
.banner-thumbnail {
  display: block;
  width: 144px;
  aspect-ratio: 2.5;
  object-fit: contain;
  background: var(--soft);
}
.operator-role {
  display: block;
  margin: 0 0 10px;
}
</style>
