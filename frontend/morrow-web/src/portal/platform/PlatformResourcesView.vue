<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError, errorMessage, request, requiresSameIntentRecovery } from '../../api/client'
import ProductImage from '../../components/ProductImage.vue'
import { siteStorageKey } from '../../lib/site'
import { useSession } from '../../stores/session'
import { useManagementPage } from '../management/useManagementPage'
import { pageQuery } from '../management/format'
import {
  asId,
  asRows,
  draftFor,
  platformResources,
  resourcePayload,
  stringValue,
  validId,
  type Form,
  type Row,
} from './resources'
import '../management/management.scss'

const route = useRoute()
const router = useRouter()
const account = useSession()
const resource = String(route.meta.resource)
const config = platformResources[resource]!
const base = '/' + resource
const selectedId = computed(() => (typeof route.params.id === 'string' ? route.params.id : ''))
const creating = computed(() => selectedId.value === 'new')
const keyword = ref('')
const editing = ref(false)
const record = ref<Row | null>(null)
const draft = ref<Form>({})
const optionLists = ref({
  categories: [] as Row[],
  roles: [] as Row[],
  menus: [] as Row[],
  permissions: [] as Row[],
})
const actionError = ref('')
const notice = ref('')
const busy = ref(false)
const confirming = ref<'delete' | 'status'>()
const uncertain = ref(false)
const reread = ref(false)
const editingRequested = ref(false)

function storageKey(account: string) {
  return siteStorageKey('serviceWrite.platform-resource.' + resource + '.' + account)
}

const page = useManagementPage(
  'platform',
  config.permission,
  async (session, context) => {
    const options = { expectedSession: context.token, signal: context.signal }
    const id = selectedId.value
    const indexed = !config.listPermission || session.permissions.includes(config.listPermission)
    if (!indexed && !id) throw new Error('当前账号缺少读取菜单清单的角色授权权限。')
    const query = pageQuery(route.query)
    const params = {
      pageNum: query.pageNum,
      pageSize: query.pageSize,
      ...(config.searchKey && config.paged !== false && query.keyword
        ? { [config.searchKey]: query.keyword }
        : {}),
    }
    const list = indexed
      ? await request<{ list: unknown; total: number; pages: number } | unknown[]>(
          'GET',
          config.path + (config.listPath ?? '/page'),
          { ...options, params },
        )
      : []
    let allRows = asRows(Array.isArray(list) ? list : list?.list)
    if (config.tenantRows && allRows.some((row) => asId(row.shopId) !== session.tenantId))
      throw new Error('返回了不属于当前经营范围的记录。')
    if (config.detailFromList)
      allRows = allRows.map((row) =>
        Object.fromEntries(
          [config.idKey, ...config.columns.map(([field]) => field)].map((key) => [key, row[key]]),
        ),
      )
    if (allRows.some((row) => !asId(row[config.idKey]))) throw new Error('列表含无效的记录编号。')
    const rows =
      config.paged === false && query.keyword
        ? allRows.filter((row) => stringValue(row[config.labelKey]).includes(query.keyword || ''))
        : allRows
    let detail: Row | null = null
    if (id && id !== 'new') {
      if (!validId(id)) throw new Error('记录编号无效。')
      if (config.detailFromList) {
        detail = rows.find((row) => asId(row[config.idKey]) === id) || null
      } else if (
        (!config.tenantRows || rows.some((row) => asId(row[config.idKey]) === id)) &&
        (!config.detailPermission || session.permissions.includes(config.detailPermission))
      ) {
        detail = await request<Row>('GET', config.path + (config.detailPath || ''), {
          ...options,
          params: { [config.idKey]: id },
        })
        if (!detail || asId(detail[config.idKey]) !== id)
          throw new Error('当前记录已变化，请重新读取。')
        if (config.tenantRows && asId(detail.shopId) !== session.tenantId)
          throw new Error('记录不属于当前经营范围。')
      } else detail = rows.find((row) => asId(row[config.idKey]) === id) || null
    }
    return {
      rows,
      allRows,
      detail,
      total: Array.isArray(list) ? rows.length : list.total,
      pages: Array.isArray(list) ? 1 : list.pages,
      pageNum: query.pageNum,
    }
  },
  () => {
    record.value = null
    editing.value = false
    editingRequested.value = false
    confirming.value = undefined
    busy.value = false
    actionError.value = ''
    notice.value = ''
    reread.value = false
    uncertain.value = Boolean(sessionStorage.getItem(storageKey(account.sessionId)))
  },
)
const { data, loading, error } = page

watch(
  () => route.fullPath,
  () => {
    keyword.value = typeof route.query.keyword === 'string' ? route.query.keyword : ''
  },
  { immediate: true },
)

watch(data, (result) => {
  if (!result) return
  record.value = result.detail
  const stored = sessionStorage.getItem(storageKey(page.capture().token))
  uncertain.value = Boolean(stored)
  if (stored) reread.value = true
  if (creating.value && !editingRequested.value && !stored) void startEdit()
})

async function loadOptions() {
  const snapshot = page.capture()
  const options = { expectedSession: snapshot.token }
  const dependsOn = new Set(config.fields?.map((field) => field.source))
  if (dependsOn.has('categories')) {
    if (!page.can('product:category:read')) throw new Error('请联系管理员授予平台分类查看权限。')
    const rows =
      resource === 'categories'
        ? data.value?.allRows || []
        : asRows(
            await request<unknown>(
              'GET',
              '/mall4cloud_product/admin/category/platform_categories',
              options,
            ),
          )
    if (!page.isCurrent(snapshot)) return false
    optionLists.value.categories = rows
  }
  if (dependsOn.has('roles')) {
    if (!page.can('role:read')) throw new Error('请联系管理员授予角色列表查看权限。')
    const rows = asRows(await request<unknown>('GET', '/mall4cloud_rbac/role/list', options))
    if (!page.isCurrent(snapshot)) return false
    optionLists.value.roles = rows
  }
  if (dependsOn.has('menus') || dependsOn.has('permissions')) {
    if (!page.can('role:write')) {
      if (config.assignment === 'role') return true
      throw new Error('请联系管理员授予菜单清单读取权限。')
    }
    const menus =
      resource === 'menus' && data.value?.allRows.length
        ? data.value.allRows
        : asRows(
            await request<unknown>('GET', '/mall4cloud_rbac/menu/list_with_permissions', options),
          )
    if (!page.isCurrent(snapshot)) return false
    optionLists.value.menus = menus
    optionLists.value.permissions = menus.flatMap((menu) =>
      (Array.isArray(menu.menuPermissions) ? asRows(menu.menuPermissions) : []).map(
        (permission) => ({
          ...permission,
          choiceName: `${stringValue(menu.title)} · ${stringValue(permission.name)}`,
        }),
      ),
    )
  }
  return true
}

async function startEdit() {
  const mutation = creating.value ? config.create : config.update
  if (
    !mutation ||
    !config.fields ||
    busy.value ||
    uncertain.value ||
    !page.can(mutation.permission) ||
    (config.detailPermission && !creating.value && !page.can(config.detailPermission))
  )
    return
  const snapshot = page.capture()
  editingRequested.value = true
  actionError.value = ''
  busy.value = true
  try {
    if (!(await loadOptions()) || !page.isCurrent(snapshot)) return
    draft.value = draftFor(config, record.value)
    editing.value = true
  } catch (failure) {
    if (page.isCurrent(snapshot)) actionError.value = errorMessage(failure)
  } finally {
    if (page.isCurrent(snapshot)) busy.value = false
  }
}

function go(pageNum = 1) {
  void router.push({
    path: base,
    query: {
      keyword: keyword.value.trim() || undefined,
      pageNum: pageNum > 1 ? pageNum : undefined,
    },
  })
}

function textInput(key: string, event: Event) {
  draft.value[key] = (event.target as HTMLInputElement).value
}

function choicesFor(key: string) {
  const choices = draft.value[key]
  return Array.isArray(choices) ? choices : []
}

function toggleChoice(key: string, id: string, event: Event) {
  if (!validId(id)) return
  const current = choicesFor(key)
  draft.value[key] = (event.target as HTMLInputElement).checked
    ? [...current, id]
    : current.filter((value) => value !== id)
}

function optionId(row: Row) {
  return asId(row.menuPermissionId ?? row.menuId ?? row.categoryId ?? row.roleId)
}

function optionLabel(row: Row) {
  return stringValue(row.choiceName ?? row.title ?? row.name ?? row.roleName)
}

function cellValue(row: Row, property: string) {
  const raw = row[property]
  if (typeof raw === 'boolean')
    return property === 'hasAccount' ? (raw ? '已配置' : '未配置') : raw ? '是' : '否'
  const value = stringValue(raw)
  switch (property) {
    case 'status':
      return value === '1' ? '启用' : value === '0' ? '停用' : '—'
    case 'hasAccount':
      return value === '1' ? '已配置' : value === '0' ? '未配置' : '—'
    case 'attrType':
      return value === '1' ? '基本属性' : value === '0' ? '销售属性' : '—'
    case 'searchType':
      return value === '1' ? '是' : value === '0' ? '否' : '—'
    case 'shopStatus':
      return (
        ({ '1': '营业中', '0': '停业', '-1': '已删除' } as Record<string, string>)[value] || '—'
      )
    case 'level':
      return ({ '0': '一级', '1': '二级', '2': '三级' } as Record<string, string>)[value] || '—'
    case 'parentId': {
      const parent = data.value?.allRows.find(
        (item) => asId(item.categoryId ?? item.menuId) === value,
      )
      return value === '0'
        ? resource === 'menus'
          ? '顶级菜单'
          : '顶级分类'
        : stringValue(parent?.name ?? parent?.title) || value || '—'
    }
    case 'method':
      return (
        ({ '1': 'GET', '2': 'POST', '3': 'PUT', '4': 'DELETE' } as Record<string, string>)[value] ||
        '—'
      )
    default:
      return value || '—'
  }
}

async function submit(action: 'save' | 'delete' | 'status') {
  if (busy.value || uncertain.value) return
  const mutation =
    action === 'save' ? (creating.value ? config.create : config.update) : config[action]
  if (!mutation) return
  const snapshot = page.capture()
  const existingId = asId(record.value?.[config.idKey])
  if (!creating.value && !validId(existingId)) return
  busy.value = true
  actionError.value = ''
  notice.value = ''
  confirming.value = undefined
  const marker = storageKey(snapshot.token)
  let sent = false
  try {
    if (!(await page.authorize(mutation.permission, snapshot)) || !page.isCurrent(snapshot)) return
    let currentRecord = record.value
    if (action === 'save' && !creating.value && config.assignment === 'role') {
      const latest = await request<Row>('GET', config.path, {
        expectedSession: snapshot.token,
        params: { [config.idKey]: existingId },
      })
      if (!page.isCurrent(snapshot)) return
      const grantIds = (row: Row | null, key: string) => {
        const values = row?.[key]
        return Array.isArray(values) ? values.map(asId).sort().join(',') : null
      }
      if (
        !latest ||
        asId(latest[config.idKey]) !== existingId ||
        config.fields?.some((field) =>
          field.kind === 'choices'
            ? grantIds(latest, field.key) !== grantIds(currentRecord, field.key)
            : stringValue(latest[field.key]) !== stringValue(currentRecord?.[field.key]),
        )
      ) {
        throw new ApiError('角色资料已改变，请按最新资料重新编辑。', 'VERSION_CONFLICT', 409, {
          operationState: 'REJECTED',
        })
      }
      currentRecord = latest
    }
    const payload =
      action === 'save'
        ? resourcePayload(config, draft.value, currentRecord, optionLists.value.categories)
        : action === 'status'
          ? { [config.idKey]: existingId, status: record.value?.status === 1 ? 0 : 1 }
          : undefined
    sessionStorage.setItem(marker, action)
    sent = true
    const result = await request<unknown>(
      action === 'delete' ? 'DELETE' : action === 'save' && creating.value ? 'POST' : 'PUT',
      config.path + (mutation.path || ''),
      {
        expectedSession: snapshot.token,
        data: payload,
        ...(action === 'delete'
          ? {
              params: {
                [config.idKey]: existingId,
                ...(resource === 'menus' ? { sysType: 2 } : {}),
              },
            }
          : {}),
      },
    )
    if (!page.isCurrent(snapshot)) return
    if (result === false)
      throw new ApiError('状态更新未完成。', 'STATE_CONFLICT', 409, { operationState: 'REJECTED' })
    sessionStorage.removeItem(marker)
    editing.value = false
    notice.value = '操作已完成。'
    if (creating.value || action === 'delete') await router.replace(base)
    else await page.load()
  } catch (failure) {
    if (!page.isCurrent(snapshot)) return
    if (sent && (requiresSameIntentRecovery(failure) || !(failure instanceof ApiError))) {
      uncertain.value = true
      reread.value = false
      editing.value = false
      actionError.value = '操作结果待确认。请先读取最新记录。'
      return
    }
    if (sent) sessionStorage.removeItem(marker)
    actionError.value = errorMessage(failure)
    if (failure instanceof ApiError && failure.status === 409) {
      editing.value = false
      await page.load()
    }
  } finally {
    if (page.isCurrent(snapshot)) busy.value = false
  }
}

function acknowledge() {
  if (!reread.value || loading.value || error.value) return
  sessionStorage.removeItem(storageKey(page.capture().token))
  uncertain.value = false
  reread.value = false
  actionError.value = ''
  notice.value = '已核对当前记录。'
}
</script>

<template>
  <section class="managed-page">
    <header class="managed-heading">
      <h1>{{ creating ? '新增' + config.entity : config.title }}</h1>
      <RouterLink v-if="selectedId" :to="{ path: base, query: route.query }" class="button"
        >返回列表</RouterLink
      >
      <RouterLink
        v-else-if="!uncertain && config.create && page.can(config.create.permission)"
        :to="base + '/new'"
        class="button primary"
        >新增{{ config.entity }}</RouterLink
      >
    </header>
    <section class="managed-panel" :aria-busy="loading || busy">
      <p v-if="notice" role="status">{{ notice }}</p>
      <p v-if="actionError" role="alert" class="managed-error">{{ actionError }}</p>
      <div v-if="uncertain" class="managed-notice">
        <p>有一项操作结果待确认。</p>
        <div class="managed-actions">
          <button class="button" type="button" :disabled="loading" @click="page.load">
            读取最新记录
          </button>
          <button
            v-if="reread && !error && !loading"
            class="button"
            type="button"
            @click="acknowledge"
          >
            已核对结果
          </button>
        </div>
      </div>
      <form v-if="!selectedId && config.searchKey" class="managed-filters" @submit.prevent="go()">
        <label class="managed-field"
          >搜索{{ config.entity }} <input v-model="keyword" type="search" maxlength="100"
        /></label>
        <button class="button primary" type="submit">查询</button>
      </form>
      <p v-if="loading && !data" role="status">正在读取{{ config.entity }}…</p>
      <div v-else-if="error">
        <p role="alert" class="managed-error">{{ error }}</p>
        <button class="button" type="button" @click="page.load">重试</button>
      </div>
      <template v-else-if="editing">
        <form class="resource-form" @submit.prevent="submit('save')">
          <template v-for="field in config.fields" :key="field.key">
            <fieldset v-if="field.kind === 'choices' && field.source" class="resource-choices">
              <legend>{{ field.label }}</legend>
              <p v-if="!optionLists[field.source].length">当前没有可选择的项目。</p>
              <label
                v-for="option in optionLists[field.source]"
                :key="optionId(option)"
                class="managed-check"
              >
                <input
                  type="checkbox"
                  :checked="choicesFor(field.key).includes(optionId(option))"
                  :disabled="busy"
                  @change="toggleChoice(field.key, optionId(option), $event)"
                />
                {{ optionLabel(option) }}
              </label>
            </fieldset>
            <label v-else class="managed-field"
              >{{ field.label }}
              <select
                v-if="field.kind === 'select'"
                :value="stringValue(draft[field.key])"
                :required="field.required"
                :disabled="busy || (!creating && field.readOnlyOnEdit)"
                @change="textInput(field.key, $event)"
              >
                <option v-for="[value, label] in field.options" :key="value" :value="value">
                  {{ label }}
                </option>
              </select>
              <select
                v-else-if="field.kind === 'category'"
                :value="stringValue(draft[field.key])"
                :required="field.required"
                :disabled="busy || (!creating && field.readOnlyOnEdit)"
                @change="textInput(field.key, $event)"
              >
                <option value="0">顶级分类</option>
                <option
                  v-for="category in optionLists.categories.filter((row) => Number(row.level) < 2)"
                  :key="asId(category.categoryId)"
                  :value="asId(category.categoryId)"
                >
                  {{ category.name }}
                </option>
              </select>
              <select
                v-else-if="field.kind === 'menu'"
                :value="stringValue(draft[field.key])"
                :required="field.required"
                :disabled="busy"
                @change="textInput(field.key, $event)"
              >
                <option v-if="field.key === 'parentId'" value="0">顶级菜单</option>
                <option v-else value="">请选择</option>
                <option
                  v-for="node in optionLists.menus.filter((row) => asId(row.menuId) !== selectedId)"
                  :key="optionId(node)"
                  :value="optionId(node)"
                >
                  {{ optionLabel(node) }}
                </option>
              </select>
              <textarea
                v-else-if="field.kind === 'textarea' || field.kind === 'values'"
                :value="stringValue(draft[field.key])"
                :required="field.required"
                :maxlength="field.limit"
                :disabled="busy"
                @input="textInput(field.key, $event)"
              />
              <input
                v-else
                :value="stringValue(draft[field.key])"
                :required="field.required"
                :maxlength="field.limit"
                :disabled="busy"
                :type="field.kind === 'url' ? 'url' : 'text'"
                :inputmode="field.kind === 'id' || field.kind === 'integer' ? 'numeric' : undefined"
                @input="textInput(field.key, $event)"
              />
            </label>
          </template>
          <div class="managed-actions">
            <button type="submit" class="button primary" :disabled="busy || uncertain">保存</button>
            <RouterLink v-if="creating" :to="base" class="button">取消</RouterLink>
            <button v-else type="button" class="button" :disabled="busy" @click="editing = false">
              取消
            </button>
          </div>
        </form>
      </template>
      <template v-else-if="creating">
        <p v-if="!busy && !page.can(config.create?.permission || '')" role="status">
          当前账号没有新增权限。
        </p>
        <button v-else-if="!busy && !uncertain" class="button" type="button" @click="startEdit">
          读取表单选项
        </button>
      </template>
      <template v-else-if="selectedId">
        <template v-if="record">
          <dl class="managed-meta">
            <div v-for="[key, label] in config.columns" :key="key">
              <dt>{{ label }}</dt>
              <dd>
                <ProductImage
                  v-if="key === 'imgUrl' && typeof record[key] === 'string'"
                  :src="stringValue(record[key])"
                  alt="轮播图"
                  class="resource-image"
                />
                <template v-else>{{ cellValue(record, key) }}</template>
              </dd>
            </div>
            <template v-if="resource === 'menus'">
              <div>
                <dt>路由路径</dt>
                <dd>{{ cellValue(record, 'path') }}</dd>
              </div>
              <div>
                <dt>路由组件</dt>
                <dd>{{ cellValue(record, 'component') }}</dd>
              </div>
              <div>
                <dt>所需权限</dt>
                <dd>{{ cellValue(record, 'permission') }}</dd>
              </div>
            </template>
          </dl>
          <div v-if="!uncertain" class="managed-actions resource-actions">
            <button
              v-if="
                config.update &&
                page.can(config.update.permission) &&
                (!config.detailPermission || page.can(config.detailPermission))
              "
              class="button primary"
              type="button"
              :disabled="busy"
              @click="startEdit"
            >
              编辑
            </button>
            <button
              v-if="config.status && page.can(config.status.permission)"
              class="button"
              type="button"
              :disabled="busy"
              @click="confirming = 'status'"
            >
              {{ record.status === 1 ? '停用' : '启用' }}
            </button>
            <button
              v-if="config.delete && page.can(config.delete.permission)"
              class="button"
              type="button"
              :disabled="busy"
              @click="confirming = 'delete'"
            >
              删除
            </button>
          </div>
          <div v-if="confirming" class="managed-notice resource-actions">
            <p>
              {{
                confirming === 'delete'
                  ? '确认删除这项记录？'
                  : record.status === 1
                    ? '确认停用这项记录？'
                    : '确认启用这项记录？'
              }}
            </p>
            <div class="managed-actions">
              <button
                class="button primary"
                type="button"
                :disabled="busy"
                @click="confirming && submit(confirming)"
              >
                确认
              </button>
              <button class="button" type="button" :disabled="busy" @click="confirming = undefined">
                取消
              </button>
            </div>
          </div>
        </template>
        <p v-else role="status">当前列表中没有这项记录。</p>
      </template>
      <p v-else-if="!data?.rows.length" role="status">没有符合条件的{{ config.entity }}。</p>
      <template v-else>
        <div class="managed-table">
          <table>
            <thead>
              <tr>
                <th v-for="[key, label] in config.columns" :key="key" scope="col">{{ label }}</th>
                <th scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in data.rows" :key="asId(row[config.idKey])">
                <td v-for="[key] in config.columns" :key="key">
                  <ProductImage
                    v-if="key === 'imgUrl' && typeof row[key] === 'string'"
                    :src="stringValue(row[key])"
                    alt="轮播图"
                    class="resource-image"
                  />
                  <template v-else>{{ cellValue(row, key) }}</template>
                </td>
                <td>
                  <RouterLink
                    v-if="validId(asId(row[config.idKey]))"
                    :to="{ path: base + '/' + asId(row[config.idKey]), query: route.query }"
                    >查看</RouterLink
                  >
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <nav v-if="data.pages > 1" class="managed-pagination" :aria-label="config.entity + '分页'">
          <button
            v-if="data.pageNum > 1"
            class="button"
            type="button"
            @click="go(data.pageNum - 1)"
          >
            上一页
          </button>
          <span>第 {{ data.pageNum }} 页，共 {{ data.pages }} 页</span>
          <button
            v-if="data.pageNum < data.pages"
            class="button"
            type="button"
            @click="go(data.pageNum + 1)"
          >
            下一页
          </button>
        </nav>
      </template>
    </section>
  </section>
</template>

<style scoped>
.resource-form {
  max-width: 48rem;
}
.resource-choices {
  margin-block: 0 16px;
}
.resource-choices .managed-check {
  display: inline-flex;
  margin: 4px 18px 4px 0;
}
.resource-image {
  display: block;
  width: 105px;
  aspect-ratio: 16 / 9;
}
.resource-actions {
  margin-top: 16px;
}
</style>
