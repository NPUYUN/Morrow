<script setup lang="ts">
import { vLoadingImage } from '../../lib/loadingImage'
import { displayTime } from '../../lib/trade'
import { mediaUrl } from '../../lib/media'
import { computed, nextTick, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { request, errorMessage, operationState } from '../../api/client'
import { uploadFile, fileApi, type FileInfo } from '../../api/files'
import { validPublicId } from '../../api/public-commerce'
import { adminRole, siteStorageKey } from '../../lib/site'
import { useManagementPage } from './useManagementPage'
import { matchesEmployeeShop } from './projection-ids'
import { managementSearchParams } from './management-query'
import {
  hotSearchFilterParams,
  hotSearchFiltersFromQuery,
  hotSearchRouteQuery,
  managedPageSizes,
  pageSizeFromQuery,
} from './hot-search-query'
import './management.scss'
import ShopBusinessForm from '../platform/ShopBusinessForm.vue'
import EmployeeAccountForm from './EmployeeAccountForm.vue'

type Row = Record<string, unknown>
type Field = {
  key: string
  label: string
  kind?:
    | 'number'
    | 'select'
    | 'lines'
    | 'image'
    | 'datetime'
    | 'choices'
    | 'parent'
    | 'textarea'
    | 'menu'
  options?: [string, string][]
  max?: number
  optional?: boolean
  initial?: string
}
type Config = {
  title: string
  path: string
  id: string
  label: string
  read: string[]
  write: string[]
  remove: string[]
  fields: Field[]
  list?: string
  flat?: boolean
  detailPath?: string
  writePath?: string
  noCreate?: boolean
  noDelete?: boolean
}
const route = useRoute(),
  router = useRouter(),
  role = adminRole(route)
const resource = String(route.meta.resource),
  scope = role === 'merchant' ? 'SHOP' : 'PLATFORM'
const state: Field = {
  key: 'status',
  label: '状态',
  kind: 'select',
  options: [
    ['1', '启用'],
    ['0', '停用'],
  ],
  initial: '1',
}
const seq: Field = { key: 'seq', label: '排序', kind: 'number', initial: '0' }
const fields = (...value: Field[]) => value
const configs: Record<string, Config> = {
  resources: {
    title: '接口资源',
    path: '/mall4cloud_rbac/menu_permission',
    id: 'menuPermissionId',
    label: 'name',
    read: ['p-resource:read'],
    write: ['p-resource:write'],
    remove: ['p-resource:delete'],
    fields: fields(
      { key: 'name', label: '资源名称', max: 100 },
      { key: 'menuId', label: '关联菜单', kind: 'menu' },
      {
        key: 'method',
        label: '请求方法',
        kind: 'select',
        initial: 'GET',
        options: ['GET', 'POST', 'PUT', 'PATCH', 'DELETE'].map((v) => [v, v] as [string, string]),
      },
      { key: 'path', label: '接口路径', max: 300 },
      { key: 'permission', label: '权限标识', max: 100 },
    ),
  },
  notices: {
    title: '平台公告',
    path: '/mall4cloud_platform/p/notices',
    id: 'noticeId',
    label: 'title',
    read: ['p-notice:read'],
    write: ['p-notice:write'],
    remove: ['p-notice:delete'],
    fields: fields(
      { key: 'title', label: '标题', max: 100 },
      { key: 'content', label: '公告内容', kind: 'textarea', max: 10000 },
      { key: 'startsAt', label: '开始时间', kind: 'datetime' },
      { key: 'endsAt', label: '结束时间', kind: 'datetime' },
      state,
    ),
  },
  'member-levels': {
    title: '会员等级',
    path: '/mall4cloud_user/p/member-levels',
    id: 'memberLevelId',
    label: 'name',
    read: ['member:read'],
    write: ['member:write'],
    remove: [],
    list: '',
    flat: true,
    noDelete: true,
    fields: fields({ key: 'name', label: '等级名称', max: 30 }, state, {
      key: 'reason',
      label: '修改原因',
      max: 200,
    }),
  },
  exchanges: {
    title: '积分兑换配置',
    path: '/mall4cloud_product/p/exchanges',
    id: 'exchangeProductId',
    label: 'name',
    read: ['p-exchange:read'],
    write: ['p-exchange:write'],
    remove: ['p-exchange:delete'],
    fields: fields(
      { key: 'skuId', label: 'SKU编号' },
      { key: 'pointsRequired', label: '兑换所需积分', kind: 'number' },
      { key: 'exchangeStock', label: '兑换总额度', kind: 'number' },
      { key: 'perUserLimit', label: '每人限兑数量', kind: 'number', initial: '1' },
      state,
    ),
  },
  shops: {
    title: '店铺管理',
    path: '/mall4cloud_multishop/platform/shop_detail',
    id: 'shopId',
    label: 'shopName',
    read: ['shop:read'],
    write: ['shop:write'],
    remove: [],
    noCreate: true,
    noDelete: true,
    detailPath: '/info',
    writePath: '/update_shop',
    fields: fields(
      { key: 'shopName', label: '店铺名称', max: 100 },
      { key: 'logoFileId', label: '店铺图片', kind: 'image', optional: true },
      { key: 'description', label: '简介', max: 500, optional: true, kind: 'textarea' },
      { key: 'contactPhone', label: '联系电话', max: 11 },
      { key: 'businessAddress', label: '经营地址', max: 200 },
      { key: 'returnAddressId', label: '退货地址编号', optional: true },
    ),
  },
  employees: {
    title: '员工管理',
    path:
      role === 'merchant' ? '/mall4cloud_multishop/m/shop_user' : '/mall4cloud_platform/sys_user',
    id: role === 'merchant' ? 'shopUserId' : 'sysUserId',
    label: 'nickName',
    read: [
      role === 'merchant' ? 'm-staff:read' : 'p-staff:read',
      role === 'merchant' ? 'admin:shopUser:read' : 'system:user:read',
      'adm-user:read',
      'p-user:read',
    ],
    write: [
      role === 'merchant' ? 'm-staff:write' : 'p-staff:write',
      role === 'merchant' ? 'admin:shopUser:save' : 'system:user:save',
      role === 'merchant' ? 'admin:shopUser:update' : 'system:user:update',
      role === 'merchant' ? 'adm-user:write' : 'p-user:write',
    ],
    remove: [
      role === 'merchant' ? 'm-staff:delete' : 'p-staff:delete',
      role === 'merchant' ? 'admin:shopUser:delete' : 'system:user:delete',
      role === 'merchant' ? 'adm-user:delete' : 'p-user:delete',
    ],
    fields: fields(
      { key: 'nickName', label: '姓名', max: 50 },
      { key: 'code', label: '工号', max: 32 },
      { key: 'phoneNum', label: '手机号', max: 11 },
      { key: 'roleIds', label: '角色', kind: 'choices' },
      state,
    ),
  },
  categories: {
    title: '分类管理',
    path: '/mall4cloud_product/admin/category',
    id: 'categoryId',
    label: 'name',
    read: [
      role === 'merchant' ? 'product:category:shopRead' : 'product:category:read',
      'adm-cat:read',
    ],
    write: ['adm-cat:write', 'product:category:save', 'product:category:update'],
    remove: ['adm-cat:delete', 'product:category:delete'],
    list: role === 'merchant' ? '/shop_categories' : '/platform_categories',
    flat: true,
    fields: fields(
      { key: 'name', label: '分类名称', max: 255 },
      { key: 'parentId', label: '上级分类', kind: 'parent', initial: '0' },
      { key: 'imgFileId', label: '分类图片', kind: 'image', optional: true },
      seq,
      state,
    ),
  },
  attributes: {
    title: '商品属性',
    path: '/mall4cloud_product/admin/attr',
    id: 'attrId',
    label: 'name',
    read: ['product:attr:read', 'adm-attr:read'],
    write: ['adm-attr:write', 'product:attr:save', 'product:attr:update'],
    remove: ['adm-attr:delete', 'product:attr:delete'],
    fields: fields(
      { key: 'name', label: '属性名称', max: 100 },
      { key: 'categoryIds', label: '适用分类', kind: 'choices' },
      {
        key: 'type',
        label: '属性类型',
        kind: 'select',
        options: [
          ['BASIC', '基本属性'],
          ['SALE', '销售规格'],
        ],
        initial: 'BASIC',
      },
      { key: 'values', label: '属性值（每行一项）', kind: 'lines', max: 100 },
      {
        key: 'searchable',
        label: '参与筛选',
        kind: 'select',
        options: [
          ['true', '是'],
          ['false', '否'],
        ],
        initial: 'false',
      },
      state,
    ),
  },
  'hot-search': {
    title: '热搜管理',
    path: '/mall4cloud_multishop/admin/hot_search',
    id: 'hotSearchId',
    label: 'title',
    read: ['adm-hot:read'],
    write: [
      'adm-hot:write',
      (role === 'merchant' ? 'shop' : 'platform') + ':hotSearch:save',
      (role === 'merchant' ? 'shop' : 'platform') + ':hotSearch:update',
    ],
    remove: ['adm-hot:delete', (role === 'merchant' ? 'shop' : 'platform') + ':hotSearch:delete'],
    fields: fields(
      { key: 'title', label: '标题', max: 100 },
      { key: 'content', label: '热搜词', max: 30 },
      seq,
      state,
    ),
  },
  banners: {
    title: '轮播管理',
    path: '/mall4cloud_multishop/admin/index_img',
    id: 'imgId',
    label: 'title',
    read: ['adm-banner:read'],
    write: [
      'adm-banner:write',
      (role === 'merchant' ? 'shop' : 'platform') + ':indexImg:save',
      (role === 'merchant' ? 'shop' : 'platform') + ':indexImg:update',
    ],
    remove: ['adm-banner:delete', (role === 'merchant' ? 'shop' : 'platform') + ':indexImg:delete'],
    fields: fields(
      { key: 'title', label: '标题', max: 100 },
      { key: 'imgFileId', label: '轮播图片', kind: 'image' },
      {
        key: 'targetType',
        label: '跳转目标',
        kind: 'select',
        options: [
          ['PRODUCT', '商品'],
          ['SHOP', '店铺'],
          ['ACTIVITY', '活动'],
        ],
        initial: 'PRODUCT',
      },
      { key: 'targetId', label: '目标编号' },
      { key: 'startsAt', label: '开始时间', kind: 'datetime' },
      { key: 'endsAt', label: '结束时间', kind: 'datetime' },
      seq,
      state,
    ),
  },
  roles: {
    title: '角色管理',
    path: '/mall4cloud_rbac/role',
    id: 'roleId',
    label: 'roleName',
    read: ['adm-role:read'],
    write: ['adm-role:write'],
    remove: ['adm-role:delete'],
    fields: fields(
      { key: 'roleName', label: '角色名称', max: 50 },
      { key: 'remark', label: '说明', kind: 'textarea', max: 500, optional: true },
      { key: 'menuIds', label: '菜单', kind: 'choices' },
      { key: 'menuPermissionIds', label: '接口权限', kind: 'choices' },
      state,
    ),
  },
  brands: {
    title: '品牌管理',
    path: '/mall4cloud_product/platform/brand',
    id: 'brandId',
    label: 'name',
    read: ['p-brand:read', 'product:brand:read', 'adm-brand:read'],
    write: ['p-brand:write', 'product:brand:save', 'product:brand:update', 'adm-brand:write'],
    remove: ['p-brand:delete', 'product:brand:delete', 'adm-brand:delete'],
    fields: fields(
      { key: 'name', label: '品牌名称', max: 100 },
      { key: 'firstLetter', label: '首字母', max: 1 },
      { key: 'logoFileId', label: '品牌图片', kind: 'image' },
      { key: 'categoryIds', label: '关联分类', kind: 'choices' },
      seq,
      state,
    ),
  },
  'shop-menus': {
    title: '店铺菜单',
    path: '/mall4cloud_rbac/menu',
    id: 'menuId',
    label: 'title',
    read: ['p-menu:read'],
    write: ['p-menu:write'],
    remove: ['p-menu:delete'],
    fields: fields(
      { key: 'parentId', label: '上级菜单', kind: 'parent', initial: '0' },
      { key: 'name', label: '路由名称', max: 100 },
      { key: 'title', label: '菜单名称', max: 100 },
      { key: 'path', label: '路由路径', max: 200 },
      { key: 'component', label: '组件标识', max: 200 },
      { key: 'permission', label: '权限标识', max: 100 },
      {
        key: 'hidden',
        label: '显示',
        kind: 'select',
        initial: '0',
        options: [
          ['0', '显示'],
          ['1', '隐藏'],
        ],
      },
      seq,
      state,
    ),
  },
  settings: {
    title: '系统配置',
    path: '/mall4cloud_platform/p/config',
    id: 'key',
    label: 'key',
    read: ['config:read'],
    write: ['config:write'],
    remove: [],
    noCreate: true,
    noDelete: true,
    fields: fields(
      { key: 'key', label: '配置项' },
      { key: 'value', label: '配置值', max: 5000, kind: 'textarea' },
      { key: 'description', label: '说明', kind: 'textarea', max: 500, optional: true },
    ),
  },
}
const config = configs[resource]!
const selectedId = computed(() => (typeof route.params.id === 'string' ? route.params.id : ''))
const keyword = computed(() =>
  typeof route.query.keyword === 'string' ? route.query.keyword.trim().slice(0, 100) : '',
)
const pageSize = computed(() => pageSizeFromQuery(route.query))
const editor = ref<HTMLElement>()
const search = ref(keyword.value),
  titleFilter = ref(''),
  contentFilter = ref(''),
  statusFilter = ref<'' | '0' | '1'>(''),
  form = ref<Record<string, string | string[]>>(),
  selected = ref<Row>(),
  images = ref<Record<string, FileInfo>>({})
const options = ref<Record<string, { id: string; name: string }[]>>({}),
  notice = ref(''),
  busy = ref(false),
  confirming = ref(false)
const resourceMenuScopes = new Map<string, number>()
const shopPassword = ref(''),
  resetConfirm = ref(false)
const unknown = ref(false),
  readBack = ref(false)
const text = (v: unknown) =>
  typeof v === 'string' ? v : typeof v === 'number' || typeof v === 'boolean' ? String(v) : ''
watch(keyword, (q) => {
  search.value = q
})
watch(
  () => [route.query.title, route.query.content, route.query.status, route.query.keyword],
  () => {
    const filters = hotSearchFiltersFromQuery(route.query)
    titleFilter.value = filters.title
    contentFilter.value = filters.content
    statusFilter.value = filters.status
  },
  { immediate: true },
)
const shopStates: Record<string, string> = { OPEN: '营业', CLOSED: '暂停营业', NOT_OPEN: '待激活' }
function rowLabel(row: Row) {
  return text(row[config.label]) || text(row.name) || text(row[config.id])
}
function extra(row: Row) {
  if (resource === 'hot-search') return '搜索词 ' + text(row.content)
  if (resource === 'notices')
    return displayTime(text(row.startsAt)) + ' 至 ' + displayTime(text(row.endsAt))
  if (resource === 'exchanges')
    return [
      text(row.skuName),
      (text(row.pointsRequired) || '—') + ' 积分',
      '可兑 ' + (text(row.availableStock) || '—'),
    ]
      .filter(Boolean)
      .join(' · ')
  if (resource === 'categories') return categoryPaths.value.get(text(row.categoryId)) || '一级分类'
  if (resource === 'employees') return row.code ? '工号 ' + text(row.code) : ''
  if (resource === 'shops') return text(row.description)
  return row.seq != null ? '排序 ' + text(row.seq) : ''
}
function stateLabel(row: Row) {
  if (resource === 'shops') return shopStates[text(row.businessStatus)] || '—'
  return text(row.status) === '1' ? '启用' : text(row.status) === '0' ? '停用' : '—'
}
function rows(value: unknown): Row[] {
  if (!Array.isArray(value) || value.some((v) => !v || typeof v !== 'object' || Array.isArray(v)))
    throw new Error('列表数据不完整。')
  return value as Row[]
}
function outsideShop(row: Row, tenantId: string | undefined) {
  if (role !== 'merchant') return false
  if (resource === 'employees') return !matchesEmployeeShop(row.shopId, tenantId)
  return row.shopId !== undefined && text(row.shopId) !== tenantId
}
const marker = (owner: string) => siteStorageKey(`manage.resource.${role}.${resource}.${owner}`)
const allowedSettings = [
  'site.name',
  'site.logoUrl',
  'site.customerService',
  'site.agreementVersion',
  'site.privacyVersion',
]
const page = useManagementPage(
  role,
  config.read,
  async (session, ctx) => {
    // Aliases are checked against the exact permission projection; requests keep server authorization.
    const p = Number(route.query.pageNum)
    const pageNum = config.flat || !Number.isSafeInteger(p) || p < 1 ? 1 : p
    const result = await request<unknown>('GET', config.path + (config.list ?? '/page'), {
      expectedSession: ctx.token,
      signal: ctx.signal,
      params: {
        pageNum,
        ...(!config.flat ? { pageSize: pageSize.value } : {}),
        ...(resource === 'shop-menus' ? { sysType: 1 } : {}),
        ...(scope === 'SHOP' && resource === 'categories'
          ? {}
          : resource === 'categories'
            ? { scope }
            : {}),
        ...(resource === 'hot-search'
          ? hotSearchFilterParams({
              title: titleFilter.value,
              content: contentFilter.value,
              status: statusFilter.value,
            })
          : !config.flat && keyword.value
            ? managementSearchParams(resource, config.label, keyword.value)
            : {}),
      },
    })
    const list = rows(Array.isArray(result) ? result : (result as Row)?.list)
    const tenant = session.tenantId
    for (const row of list) {
      if (outsideShop(row, tenant)) throw new Error('返回记录不属于当前店铺。')
      if (
        resource === 'roles' &&
        ((row.tenantId !== undefined && text(row.tenantId) !== tenant) ||
          (row.bizType !== undefined && row.bizType !== (role === 'merchant' ? 1 : 2)))
      )
        throw new Error('角色不属于当前经营范围。')
      if (resource === 'shop-menus' && row.sysType !== 1) throw new Error('返回记录不是店铺菜单。')
    }
    const visible =
      resource === 'settings' ? list.filter((r) => allowedSettings.includes(text(r.key))) : list
    const pages = Array.isArray(result) ? 1 : Number((result as Row).pages)
    if (!Number.isSafeInteger(pages) || pages < 0) throw new Error('分页数据不完整。')
    const total = Array.isArray(result) ? visible.length : Number((result as Row).total)
    return {
      list: visible,
      pages,
      pageNum,
      total:
        Number.isSafeInteger(total) && total >= 0 && resource !== 'settings' ? total : undefined,
    }
  },
  () => {
    form.value = undefined
    shopPassword.value = ''
    resetConfirm.value = false
    selected.value = undefined
    images.value = {}
    notice.value = ''
    busy.value = false
    confirming.value = false
    options.value = {}
    unknown.value = false
    readBack.value = false
  },
)
const { data, loading, error } = page
const categoryPaths = computed(() => {
  const paths = new Map<string, string>()
  if (resource !== 'categories') return paths
  const all = new Map((data.value?.list || []).map((r) => [text(r.categoryId), r]))
  for (const [id, row] of all) {
    const seen = new Set([id]),
      names: string[] = []
    let parent = text(row.parentId)
    while (parent && parent !== '0' && !seen.has(parent)) {
      seen.add(parent)
      const record = all.get(parent)
      if (!record) {
        names.unshift('上级编号 ' + parent)
        break
      }
      names.unshift(rowLabel(record))
      parent = text(record.parentId)
    }
    paths.set(id, names.join(' / '))
  }
  return paths
})
const visibleRows = computed(() => {
  const list = data.value?.list || []
  const q = search.value.trim().toLowerCase()
  return config.flat && q
    ? list.filter((r) =>
        [rowLabel(r), text(r[config.id]), extra(r)].join(' ').toLowerCase().includes(q),
      )
    : list
})
const writePermissions = (editing: boolean) =>
  config.write.filter((key) => (editing ? !key.endsWith(':save') : !key.endsWith(':update')))
const canCreate = computed(() => writePermissions(false).some(page.can)),
  canEdit = computed(() => writePermissions(true).some(page.can)),
  canDelete = computed(() => config.remove.some(page.can))
watch(data, (result) => {
  unknown.value = Boolean(sessionStorage.getItem(marker(page.capture().token)))
  if (unknown.value && result) readBack.value = true
  if (!result || unknown.value) return
  if (selectedId.value === 'new' && !config.noCreate) void edit()
  else if (selectedId.value) {
    const row = result.list.find((r) => text(r[config.id]) === selectedId.value)
    if (row) void edit(row)
    else void detail(selectedId.value)
  }
})
async function authorize(keys: string[], snapshot: ReturnType<typeof page.capture>) {
  const key = keys.find(page.can)
  if (!key) throw new Error('当前账号没有操作权限。')
  return page.authorize(key, snapshot)
}
async function detail(id: string) {
  if (resource !== 'settings' && !validPublicId(id)) return
  const ctx = page.capture()
  try {
    const row = await request<Row>('GET', config.path + (config.detailPath || ''), {
      expectedSession: ctx.token,
      params: { [config.id]: id, ...(resource === 'shop-menus' ? { sysType: 1 } : {}) },
    })
    if (!page.isCurrent(ctx)) return
    if (
      text(row[config.id]) !== id ||
      (resource === 'roles' &&
        ((row.tenantId !== undefined &&
          text(row.tenantId) !== page.permissionSession.value?.tenantId) ||
          (row.bizType !== undefined && row.bizType !== (role === 'merchant' ? 1 : 2)))) ||
      outsideShop(row, page.permissionSession.value?.tenantId) ||
      (resource === 'shop-menus' && row.sysType !== 1)
    )
      throw new Error('详情与当前记录不一致。')
    await edit(row, true)
  } catch (e) {
    if (page.isCurrent(ctx)) notice.value = errorMessage(e)
  }
}
async function loadOptions(ctx: ReturnType<typeof page.capture>) {
  if (resource === 'resources') {
    const catalogs = await Promise.all(
      [1, 2].map(async (sysType) => {
        const menus: Row[] = []
        for (let pageNum = 1; pageNum <= 500; pageNum++) {
          const result = await request<{ list: Row[]; pages: number }>(
            'GET',
            '/mall4cloud_rbac/menu/page',
            {
              params: { sysType, pageNum, pageSize: 100 },
              expectedSession: ctx.token,
            },
          )
          if (!page.isCurrent(ctx)) return []
          if (rows(result.list).some((row) => row.sysType !== sysType))
            throw new Error('菜单目录范围不一致。')
          menus.push(...result.list)
          if (pageNum >= result.pages) break
        }
        return menus
      }),
    )
    if (!page.isCurrent(ctx)) return
    resourceMenuScopes.clear()
    options.value.menuId = catalogs.flat().map((row) => {
      const id = text(row.menuId)
      if (!validPublicId(id)) throw new Error('菜单编号不完整。')
      resourceMenuScopes.set(id, Number(row.sysType))
      return { id, name: `${row.sysType === 1 ? '店铺' : '平台'} · ${text(row.title)}` }
    })
  }
  if (resource === 'employees') {
    const raw = rows(
      await request<unknown>('GET', '/mall4cloud_rbac/role/list', { expectedSession: ctx.token }),
    )
    if (page.isCurrent(ctx))
      options.value.roleIds = raw
        .filter(
          (r) =>
            (r.bizType === undefined || r.bizType === (role === 'merchant' ? 1 : 2)) &&
            (r.tenantId === undefined ||
              text(r.tenantId) === page.permissionSession.value?.tenantId),
        )
        .map((r) => ({ id: text(r.roleId), name: text(r.roleName) }))
  }
  if (['attributes', 'brands'].includes(resource)) {
    const raw = await request<unknown>(
      'GET',
      '/mall4cloud_product/admin/category/' +
        (role === 'merchant' ? 'shop_categories' : 'platform_categories'),
      { expectedSession: ctx.token },
    )
    if (page.isCurrent(ctx))
      options.value.categoryIds = rows(raw)
        .map((r) => ({ id: text(r.categoryId), name: text(r.name) }))
        .filter((r) => validPublicId(r.id))
  }
  if (resource === 'roles') {
    const raw = rows(
      await request<unknown>('GET', '/mall4cloud_rbac/menu/list_with_permissions', {
        expectedSession: ctx.token,
      }),
    )
    if (!page.isCurrent(ctx)) return
    if (raw.some((r) => r.sysType !== undefined && r.sysType !== (role === 'merchant' ? 1 : 2)))
      throw new Error('菜单目录范围不一致。')
    options.value.menuIds = raw.map((r) => ({ id: text(r.menuId), name: text(r.title) }))
    options.value.menuPermissionIds = raw.flatMap((r) =>
      Array.isArray(r.menuPermissions)
        ? rows(r.menuPermissions).map((p) => ({
            id: text(p.menuPermissionId),
            name: `${text(r.title)} / ${text(p.name)} · ${text(p.method)} ${text(p.uri || p.path)}`,
          }))
        : [],
    )
  }
  if (['categories', 'shop-menus'].includes(resource))
    options.value.parentId = (data.value?.list || [])
      .filter((r) => text(r[config.id]) !== text(selected.value?.[config.id]))
      .map((r) => ({ id: text(r[config.id]), name: text(r[config.label]) }))
}
async function edit(row?: Row, hydrated = false) {
  if ((!row && !canCreate.value) || unknown.value || busy.value) return
  const ctx = page.capture()
  if (row && resource !== 'settings' && resource !== 'member-levels' && !hydrated) {
    await detail(text(row[config.id]))
    return
  }
  selected.value = row
  images.value = {}
  confirming.value = false
  notice.value = ''
  const draft: Record<string, string | string[]> = {}
  for (const field of config.fields) {
    let value = row?.[field.key]
    if (resource === 'shops' && field.key === 'description' && value === undefined)
      value = row?.intro
    if (field.key === 'values' && value === undefined && Array.isArray(row?.attrValues))
      value = rows(row.attrValues).map((r) => r.value)
    if (field.key === 'type' && value === undefined && row?.attrType !== undefined)
      value = row.attrType === 0 ? 'SALE' : 'BASIC'
    if (field.key === 'searchable' && value === undefined && row?.searchType !== undefined)
      value = row.searchType === 1
    if (field.kind === 'choices') draft[field.key] = Array.isArray(value) ? value.map(text) : []
    else if (field.kind === 'lines')
      draft[field.key] = Array.isArray(value) ? value.map(text).join('\n') : ''
    else if (field.kind === 'datetime' && value) {
      const date = new Date(text(value))
      draft[field.key] = Number.isFinite(date.getTime())
        ? new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16)
        : ''
    } else
      draft[field.key] = value === undefined || value === null ? field.initial || '' : text(value)
  }
  form.value = draft
  await nextTick()
  editor.value?.focus()
  editor.value?.scrollIntoView?.({ block: 'start' })
  try {
    await loadOptions(ctx)
  } catch (e) {
    if (page.isCurrent(ctx)) notice.value = errorMessage(e)
  }
}
async function upload(event: Event, key: string) {
  const input = event.target as HTMLInputElement,
    file = input.files?.[0]
  input.value = ''
  if (!file || busy.value) return
  const ctx = page.capture()
  busy.value = true
  try {
    const value = await uploadFile(file, 'SHOP_BANNER', resource)
    if (page.isCurrent(ctx) && form.value) {
      images.value[key] = value
      form.value[key] = value.fileId
    }
  } catch (e) {
    if (page.isCurrent(ctx)) notice.value = errorMessage(e)
  } finally {
    if (page.isCurrent(ctx)) busy.value = false
  }
}
async function refreshImage(key: string) {
  const item = images.value[key],
    ctx = page.capture()
  if (!item) return
  try {
    const value = await fileApi.get(item.fileId)
    if (page.isCurrent(ctx)) images.value[key] = value
  } catch (e) {
    if (page.isCurrent(ctx)) notice.value = errorMessage(e)
  }
}
function payload() {
  const result: Row = {},
    draft = form.value!
  for (const field of config.fields) {
    const value = draft[field.key]
    if (field.kind === 'choices') {
      if (!Array.isArray(value) || value.some((v) => !validPublicId(v)))
        throw new Error('请选择有效的' + field.label)
      const available = new Set(options.value[field.key]?.map((r) => r.id))
      if (value.some((v) => !available.has(v)))
        throw new Error(field.label + '已变化，请重新读取后选择。')
      result[field.key] = [...new Set(value)]
      continue
    }
    const str =
      typeof value === 'string'
        ? value.trim()
        : field.kind === 'number' && typeof value === 'number'
          ? String(value)
          : ''
    if (!str && !field.optional) throw new Error('请填写' + field.label)
    if (field.kind !== 'lines' && field.max && str.length > field.max)
      throw new Error(field.label + '超出长度限制。')
    if (field.kind === 'number') {
      const n = Number(str)
      if (!/^\d+$/.test(str) || !Number.isSafeInteger(n) || n > 999999)
        throw new Error(field.label + '须为0至999999的整数。')
      result[field.key] = n
    } else if (field.kind === 'select') {
      if (!field.options?.some(([v]) => v === str)) throw new Error('请选择' + field.label)
      result[field.key] = ['status', 'hidden'].includes(field.key)
        ? Number(str)
        : field.key === 'searchable'
          ? str === 'true'
          : str
    } else if (field.kind === 'lines') {
      const list = [
        ...new Set(
          str
            .split(/\r?\n/)
            .map((v) => v.trim())
            .filter(Boolean),
        ),
      ]
      if (!list.length || list.length > 100 || list.some((v) => v.length > 100))
        throw new Error('属性值须为1至100项，每项不超过100字。')
      result[field.key] = list
    } else if (field.kind === 'image') {
      if (
        str &&
        (!validPublicId(str) ||
          (images.value[field.key] && images.value[field.key]!.status !== 'READY'))
      )
        throw new Error('请等待图片校验完成。')
      result[field.key] = str || null
    } else if (field.kind === 'datetime') {
      const date = new Date(str)
      if (!Number.isFinite(date.getTime())) throw new Error('请选择有效时间。')
      result[field.key] = date.toISOString()
    } else if (field.kind === 'menu') {
      if (!validPublicId(str) || !resourceMenuScopes.has(str))
        throw new Error('请选择有效的关联菜单。')
      result[field.key] = str
    } else if (field.kind === 'parent') {
      if (
        str !== '0' &&
        (!validPublicId(str) ||
          str === text(selected.value?.[config.id]) ||
          !options.value.parentId?.some((r) => r.id === str))
      )
        throw new Error('请选择有效上级。')
      result[field.key] = str
    } else result[field.key] = str
  }
  if (
    resource === 'shops' &&
    ((Boolean(result.returnAddressId) && !validPublicId(text(result.returnAddressId))) ||
      !/^1[3-9][0-9]{9}$/.test(text(result.contactPhone)))
  )
    throw new Error('请核对联系电话和退货地址编号。')
  if (resource === 'employees' && !/^1[3-9][0-9]{9}$/.test(text(result.phoneNum)))
    throw new Error('请输入有效的手机号。')
  if (resource === 'categories') {
    result.scope = scope
    let parent = text(result.parentId),
      depth = 0
    const seen = new Set([text(selected.value?.[config.id])])
    while (parent !== '0') {
      if (seen.has(parent) || ++depth > 2)
        throw new Error('分类最多三级，不能选择当前分类或其子分类。')
      seen.add(parent)
      const node = data.value?.list.find((row) => text(row.categoryId) === parent)
      if (!node) throw new Error('上级分类已变化，请重新读取。')
      parent = text(node.parentId)
    }
  }
  if (resource === 'brands' && !/^[A-Z]$/.test(String(result.firstLetter)))
    throw new Error('首字母须为A至Z。')
  if (resource === 'banners') {
    if (!validPublicId(text(result.targetId))) throw new Error('目标编号无效。')
    if (Date.parse(String(result.endsAt)) <= Date.parse(String(result.startsAt)))
      throw new Error('结束时间须晚于开始时间。')
  }
  if (resource === 'shop-menus') {
    result.sysType = 1
    if (
      !/^\/(?!\/)[A-Za-z0-9_/:.\-]*$/.test(String(result.path)) ||
      !/^[A-Za-z0-9_/-]+$/.test(String(result.component))
    )
      throw new Error('请输入有效的站内路由和组件标识。')
  }
  if (resource === 'settings') {
    const key = String(result.key),
      value = String(result.value)
    if (!allowedSettings.includes(key)) throw new Error('配置项不在允许范围。')
    if (
      (key === 'site.name' && value.length > 100) ||
      (key === 'site.customerService' && value.length > 200) ||
      (key.endsWith('Version') && !/^[A-Za-z0-9.-]{1,32}$/.test(value))
    )
      throw new Error('配置值格式无效。')
    if (key === 'site.logoUrl') {
      const url = new URL(value)
      if (url.protocol !== 'https:' || url.username || url.password || value.length > 2048)
        throw new Error('标志须使用HTTPS图片地址。')
    }
  }
  if (resource === 'shops' && !result.returnAddressId) result.returnAddressId = null
  if (resource === 'resources') result.sysType = resourceMenuScopes.get(String(result.menuId))
  if (selected.value) {
    const version = selected.value.version
    if (!Number.isSafeInteger(version) || Number(version) < 1)
      throw new Error('当前接口未提供版本号，无法提交修改。请更新数据服务后重新读取。')
    result[config.id] = selected.value[config.id]
    result.version = version
  }
  return result
}
async function save(remove = false) {
  if (busy.value || unknown.value || !form.value) return
  const ctx = page.capture()
  let sent = false
  busy.value = true
  notice.value = ''
  confirming.value = false
  try {
    if (!(await authorize(remove ? config.remove : writePermissions(Boolean(selected.value)), ctx)))
      return
    if (
      !selected.value &&
      data.value?.list.some((row) => !Number.isSafeInteger(row.version) || Number(row.version) < 1)
    )
      throw new Error('当前数据服务仍使用旧版写入字段，请更新接口后提交。')
    const body = remove
        ? { [config.id]: selected.value?.[config.id], version: selected.value?.version }
        : payload(),
      key = marker(ctx.token)
    if (remove && (!Number.isSafeInteger(body.version) || Number(body.version) < 1))
      throw new Error('当前接口未提供版本号，无法删除。')
    sessionStorage.setItem(
      key,
      JSON.stringify({
        id: body[config.id],
        name: body[config.label],
        action: remove ? 'delete' : 'save',
      }),
    )
    sent = true
    await request(
      remove ? 'DELETE' : resource === 'settings' ? 'POST' : selected.value ? 'PUT' : 'POST',
      resource === 'settings'
        ? '/mall4cloud_platform/sys_config/save'
        : config.path + (config.writePath || ''),
      {
        expectedSession: ctx.token,
        ...(remove
          ? {
              params: {
                [config.id]: body[config.id] as string,
                version: body.version as number,
                ...(resource === 'shop-menus' ? { sysType: 1 } : {}),
              },
            }
          : { data: body }),
      },
    )
    if (!page.isCurrent(ctx)) return
    sessionStorage.removeItem(key)
    form.value = undefined
    shopPassword.value = ''
    resetConfirm.value = false
    selected.value = undefined
    notice.value = '已提交，请以重新读取的记录为准。'
    if (selectedId.value) await router.replace('/' + resource)
    else await page.load()
  } catch (e) {
    if (!page.isCurrent(ctx)) return
    if (sent && operationState(e) !== 'REJECTED') {
      unknown.value = true
      readBack.value = false
      notice.value = '操作结果待确认，请先读取记录核对。'
    } else {
      if (sent) sessionStorage.removeItem(marker(ctx.token))
      notice.value = errorMessage(e)
    }
  } finally {
    if (page.isCurrent(ctx)) busy.value = false
  }
}
async function resetShopPassword() {
  if (busy.value || unknown.value || !selected.value) return
  const ctx = page.capture(),
    key = marker(ctx.token)
  let sent = false
  busy.value = true
  notice.value = ''
  try {
    if (!(await page.authorize('shop:account', ctx))) return
    if (!/^(?![0-9]+$)[A-Za-z0-9_]{4,16}$/.test(shopPassword.value))
      throw new Error('新密码须为4至16位字母、数字或下划线，不能为纯数字。')
    if (!Number.isSafeInteger(selected.value.version) || Number(selected.value.version) < 1)
      throw new Error('当前接口未提供版本号，请更新接口后操作。')
    sessionStorage.setItem(key, 'password-reset')
    sent = true
    await request('PUT', config.path + '/reset_shop_password', {
      expectedSession: ctx.token,
      data: {
        shopId: selected.value.shopId,
        newPassword: shopPassword.value,
        version: selected.value.version,
      },
    })
    if (page.isCurrent(ctx)) {
      sessionStorage.removeItem(key)
      resetConfirm.value = false
      notice.value = '密码已重置，请店铺管理员重新登录。'
    }
  } catch (e) {
    if (page.isCurrent(ctx)) {
      if (sent && operationState(e) !== 'REJECTED') {
        unknown.value = true
        readBack.value = false
      } else if (sent) sessionStorage.removeItem(key)
      notice.value = errorMessage(e)
    }
  } finally {
    if (page.isCurrent(ctx)) {
      shopPassword.value = ''
      busy.value = false
    }
  }
}
function acknowledge() {
  if (!readBack.value || loading.value || error.value) return
  sessionStorage.removeItem(marker(page.capture().token))
  unknown.value = false
  form.value = undefined
  notice.value = ''
}
function clearFilter() {
  search.value = ''
  titleFilter.value = ''
  contentFilter.value = ''
  statusFilter.value = ''
  if (!config.flat) go(1, '')
}
function go(pageNum = 1, query = keyword.value, size = pageSize.value) {
  if (config.flat) return
  const routeQuery =
    resource === 'hot-search'
      ? hotSearchRouteQuery(
          { title: titleFilter.value, content: contentFilter.value, status: statusFilter.value },
          pageNum,
          size as (typeof managedPageSizes)[number],
        )
      : {
          pageNum: pageNum === 1 ? undefined : pageNum,
          pageSize: size,
          keyword: query || undefined,
        }
  void router.push({
    path: '/' + resource,
    query: routeQuery,
  })
}
function applyFilter() {
  if (resource === 'hot-search') go(1)
  else go(1, search.value.trim())
}
function changePageSize(event: Event) {
  const value = Number((event.target as HTMLSelectElement).value)
  const size = managedPageSizes.find((candidate) => candidate === value)
  if (size !== undefined) go(1, keyword.value, size)
}
function cancelShopReset() {
  resetConfirm.value = false
  shopPassword.value = ''
}
</script>

<template>
  <section class="managed-page">
    <header class="managed-heading">
      <h1>{{ config.title }}</h1>
      <button
        v-if="canCreate && !config.noCreate"
        class="button primary"
        :disabled="busy || unknown"
        @click="edit()"
      >
        新增</button
      ><button class="button" :disabled="loading || busy" @click="page.load">刷新</button>
    </header>
    <p v-if="notice" class="managed-error" role="status">{{ notice }}</p>
    <div v-if="unknown" class="managed-panel">
      <p>上次操作结果待确认。</p>
      <button class="button" :disabled="loading" @click="page.load">读取最新记录</button
      ><button
        class="button"
        :disabled="!readBack || loading || Boolean(error)"
        @click="acknowledge"
      >
        已核对结果
      </button>
    </div>
    <section class="managed-panel">
      <form v-if="resource !== 'settings'" class="managed-filters" @submit.prevent="applyFilter">
        <template v-if="resource === 'hot-search'">
          <label class="managed-field"
            >标题<input v-model="titleFilter" type="search" maxlength="100" /></label
          ><label class="managed-field"
            >内容<input v-model="contentFilter" type="search" maxlength="100" /></label
          ><label class="managed-field"
            >状态<select v-model="statusFilter">
              <option value="">全部</option>
              <option value="1">启用</option>
              <option value="0">停用</option>
            </select></label
          >
        </template>
        <label v-else class="managed-field"
          >{{ config.flat ? '筛选' : '搜索'
          }}<input
            :placeholder="resource === 'categories' ? '分类名称、上级或编号' : undefined"
            v-model="search"
            type="search"
            maxlength="100" /></label
        ><button v-if="!config.flat" class="button" type="submit">查询</button>
        <button
          v-if="search || keyword || titleFilter || contentFilter || statusFilter"
          class="text-button"
          type="button"
          @click="clearFilter"
        >
          重置
        </button>
        <label v-if="!config.flat" class="managed-field page-size-field"
          >每页<select :value="pageSize" @change="changePageSize">
            <option :value="10">10条</option>
            <option :value="20">20条</option>
            <option :value="50">50条</option>
          </select></label
        >
        <span v-if="data && !loading && data.total !== undefined" role="status"
          >共 {{ config.flat ? visibleRows.length : data.total }} 条</span
        >
      </form>
      <label v-if="resource === 'settings' && !config.flat" class="managed-field page-size-field"
        >每页<select :value="pageSize" @change="changePageSize">
          <option :value="10">10条</option>
          <option :value="20">20条</option>
          <option :value="50">50条</option>
        </select></label
      >
      <p v-if="loading" role="status">正在读取…</p>
      <p v-else-if="error" class="managed-error" role="alert">{{ error }}</p>
      <template v-else-if="data"
        ><p v-if="!visibleRows.length">
          {{
            config.flat
              ? search.trim()
                ? '没有符合条件的记录。'
                : '暂无记录。'
              : keyword || titleFilter || contentFilter || statusFilter
                ? '没有符合条件的记录。'
                : '暂无记录。'
          }}<button v-if="data.pageNum > 1" class="text-button" @click="go(1)">返回首页</button>
        </p>
        <div v-else class="managed-table">
          <table>
            <thead>
              <tr>
                <th>名称</th>
                <th>{{ resource === 'resources' ? '请求方法与路径' : '状态' }}</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in visibleRows" :key="text(row[config.id])">
                <td>
                  <div class="record-name">
                    <img
                      v-if="mediaUrl(text(row.logoUrl || row.imgUrl))"
                      v-loading-image
                      :src="mediaUrl(text(row.logoUrl || row.imgUrl))"
                      alt=""
                      width="42"
                      height="42"
                      loading="lazy"
                    />
                    <div>
                      {{ rowLabel(row) }}<small v-if="extra(row)">{{ extra(row) }}</small>
                      <small v-if="rowLabel(row) !== text(row[config.id])" class="record-id">{{
                        text(row[config.id])
                      }}</small>
                    </div>
                  </div>
                </td>
                <td>
                  <template v-if="resource === 'resources'"
                    >{{ text(row.method) }} {{ text(row.path) }}</template
                  >
                  <span
                    v-else
                    :class="{ 'state-active': ['启用', '营业'].includes(stateLabel(row)) }"
                    >{{ stateLabel(row) }}</span
                  >
                </td>
                <td>
                  <button class="text-button" :disabled="busy || unknown" @click="edit(row)">
                    {{ canEdit ? '编辑' : '查看' }}
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <nav v-if="data.pages > 1" class="managed-actions" aria-label="分页">
          <button class="button" :disabled="data.pageNum <= 1" @click="go(data.pageNum - 1)">
            上一页</button
          ><span>{{ data.pageNum }} / {{ data.pages }}</span
          ><button
            class="button"
            :disabled="data.pageNum >= data.pages"
            @click="go(data.pageNum + 1)"
          >
            下一页
          </button>
        </nav></template
      >
    </section>
    <dl ref="editor" tabindex="-1" v-if="selected && !canEdit" class="managed-panel managed-meta">
      <div v-for="field in config.fields" :key="field.key">
        <dt>{{ field.label }}</dt>
        <dd>{{ text(selected[field.key]) || '—' }}</dd>
      </div>
    </dl>
    <form
      v-if="form && (selected ? canEdit : canCreate)"
      ref="editor"
      tabindex="-1"
      class="managed-panel resource-form"
      @submit.prevent="save()"
    >
      <h2>{{ selected ? '编辑' : '新增' }}</h2>
      <label v-for="field in config.fields" :key="field.key" class="managed-field"
        >{{ field.label }}
        <select v-if="field.kind === 'select'" v-model="form[field.key]" :disabled="busy">
          <option v-for="[v, label] in field.options" :key="v" :value="v">{{ label }}</option>
        </select>
        <select v-else-if="field.kind === 'parent'" v-model="form[field.key]" :disabled="busy">
          <option value="0">无上级</option>
          <option v-for="o in options[field.key]" :key="o.id" :value="o.id">{{ o.name }}</option>
        </select>
        <select v-else-if="field.kind === 'menu'" v-model="form[field.key]" :disabled="busy">
          <option value="">请选择菜单</option>
          <option v-for="o in options[field.key]" :key="o.id" :value="o.id">{{ o.name }}</option>
        </select>
        <select
          v-else-if="field.kind === 'choices'"
          v-model="form[field.key]"
          multiple
          :disabled="busy"
          size="6"
        >
          <option v-for="o in options[field.key]" :key="o.id" :value="o.id">{{ o.name }}</option>
        </select>
        <textarea
          v-else-if="field.kind === 'textarea' || field.kind === 'lines'"
          v-model="form[field.key]"
          :maxlength="field.kind === 'lines' ? 10100 : field.max"
          :disabled="busy"
          rows="4"
        />
        <template v-else-if="field.kind === 'image'"
          ><input
            type="file"
            accept="image/jpeg,image/png,image/webp"
            :disabled="busy"
            @change="upload($event, field.key)"
          /><img
            v-loading-image
            v-if="images[field.key]?.url"
            :src="images[field.key]!.url!"
            alt="图片预览"
            class="resource-image"
          /><span v-if="images[field.key]">{{
            images[field.key]!.status === 'READY'
              ? '图片已就绪'
              : images[field.key]!.status === 'REJECTED'
                ? '图片被拒绝'
                : '图片校验中'
          }}</span
          ><button
            v-if="images[field.key] && images[field.key]!.status !== 'READY'"
            type="button"
            class="text-button"
            @click="refreshImage(field.key)"
          >
            查询图片状态</button
          ><span v-else-if="form[field.key]">已选文件 {{ form[field.key] }}</span></template
        >
        <input
          v-else
          v-model="form[field.key]"
          :type="
            field.kind === 'datetime'
              ? 'datetime-local'
              : field.kind === 'number'
                ? 'number'
                : 'text'
          "
          :maxlength="field.max"
          :disabled="busy || (resource === 'settings' && field.key === 'key')"
          :min="field.kind === 'number' ? 0 : undefined"
          :max="field.kind === 'number' ? 999999 : undefined"
          :required="!field.optional"
        />
      </label>
      <div class="managed-actions">
        <button class="button primary" type="submit" :disabled="busy || unknown">
          {{ busy ? '正在提交…' : '保存' }}</button><button
          class="button"
          type="button"
          :disabled="busy"
          @click="form = undefined"
        >
          取消</button
        ><button
          v-if="selected && canDelete && !config.noDelete"
          class="button"
          type="button"
          :disabled="busy || unknown"
          @click="confirming = true"
        >
          删除
        </button>
      </div>
      <div v-if="confirming" role="alert">
        <p>确认删除这条记录？</p>
        <button class="button" type="button" :disabled="busy" @click="save(true)">确认删除</button
        ><button class="text-button" type="button" @click="confirming = false">保留</button>
      </div>
    </form>
    <form
      v-if="resource === 'shops' && selected && page.can('shop:account')"
      class="managed-panel"
      @submit.prevent="resetConfirm = true"
    >
      <h2>重置店铺管理员密码</h2>
      <label class="managed-field"
        >新密码<input
          v-model="shopPassword"
          type="password"
          autocomplete="new-password"
          maxlength="16"
          :disabled="busy || unknown"
          required /></label
      ><button class="button" type="submit" :disabled="busy || unknown">重置密码</button>
      <div v-if="resetConfirm" role="alert">
        <p>确认重置「{{ selected.shopName }}」的管理员密码？</p>
        <button class="button" type="button" :disabled="busy || unknown" @click="resetShopPassword">
          确认重置</button
        ><button class="text-button" type="button" @click="cancelShopReset">取消</button>
      </div>
    </form>
    <ShopBusinessForm
      v-if="
        resource === 'shops' &&
        selected &&
        typeof selected.version === 'number' &&
        shopStates[text(selected.businessStatus)] &&
        page.can('shop:status')
      "
      :key="text(selected.shopId)"
      :shop-id="text(selected.shopId)"
      :version="selected.version"
      :status="text(selected.businessStatus)"
      :token="page.capture().token"
      :authorize="() => authorize(['shop:status'], page.capture())"
      @refresh="page.load"
    />
    <EmployeeAccountForm
      v-if="resource === 'employees' && selected && page.can('employee:account')"
      :key="text(selected[config.id])"
      :role="role"
      :employee-id="text(selected[config.id])"
      :token="page.capture().token"
      :has-account="selected.hasAccount === 1"
      :employee-version="selected.version"
      :authorize="() => authorize(['employee:account'], page.capture())"
    />
  </section>
</template>
<style scoped>
.record-name {
  display: flex;
  align-items: center;
  gap: 12px;
  overflow-wrap: anywhere;
}
.record-name img {
  object-fit: contain;
  flex: none;
  border-radius: 6px;
}
.record-name small {
  display: block;
  margin-top: 4px;
  font-size: 12px;
  color: #5c697e;
  max-width: 48ch;
}
.record-id {
  font-variant-numeric: tabular-nums;
  user-select: all;
}
.state-active {
  color: #087450;
}
.resource-form,
.managed-meta {
  scroll-margin-top: 90px;
}

.resource-form {
  display: grid;
  gap: 20px;
  max-width: 900px;
}
.resource-form input,
.resource-form select,
.resource-form textarea {
  width: 100%;
}
.resource-form select[multiple] {
  min-height: 160px;
}
.resource-image {
  width: min(320px, 100%);
  max-height: 200px;
  object-fit: contain;
}
</style>
