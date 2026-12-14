export type Row = Record<string, unknown>
export type Form = Record<string, string | string[]>
type SelectionSource = 'categories' | 'roles' | 'menus' | 'permissions'
type FieldKind =
  | 'text'
  | 'integer'
  | 'url'
  | 'id'
  | 'textarea'
  | 'select'
  | 'category'
  | 'menu'
  | 'choices'
  | 'values'
export interface Field {
  key: string
  label: string
  kind: FieldKind
  required?: boolean
  initial?: string
  options?: [string, string][]
  source?: SelectionSource
  readOnlyOnEdit?: boolean
  limit?: number
}
interface Mutation {
  permission: string
  path?: string
}
export interface ResourceConfig {
  title: string
  entity: string
  path: string
  listPath?: string
  detailPath?: string
  idKey: string
  labelKey: string
  permission: string
  detailPermission?: string
  listPermission?: string
  searchKey?: string
  paged?: boolean
  tenantRows?: boolean
  detailFromList?: boolean
  columns: [string, string][]
  fields?: Field[]
  create?: Mutation
  update?: Mutation
  delete?: Mutation
  status?: Mutation
  assignment?: 'role'
}

const product = '/mall4cloud_product'
const shops = '/mall4cloud_multishop'
const statusOptions: [string, string][] = [
  ['1', '启用'],
  ['0', '停用'],
]
const requiredSeq: Field = {
  key: 'seq',
  label: '排序',
  kind: 'integer',
  required: true,
  initial: '0',
}
const statusField: Field = {
  key: 'status',
  label: '状态',
  kind: 'select',
  options: statusOptions,
  initial: '1',
  required: true,
}
const categoriesField: Field = {
  key: 'categoryIds',
  label: '关联平台分类',
  kind: 'choices',
  source: 'categories',
  required: true,
}
const methods: [string, string][] = [
  ['1', 'GET'],
  ['2', 'POST'],
  ['3', 'PUT'],
  ['4', 'DELETE'],
]

export const platformResources: Record<string, ResourceConfig> = {
  categories: {
    title: '平台分类',
    entity: '分类',
    path: product + '/admin/category',
    listPath: '/platform_categories',
    idKey: 'categoryId',
    labelKey: 'name',
    permission: 'product:category:read',
    paged: false,
    searchKey: 'name',
    columns: [
      ['name', '名称'],
      ['parentId', '上级分类'],
      ['level', '层级'],
      ['seq', '排序'],
      ['status', '状态'],
    ],
    fields: [
      { key: 'name', label: '分类名称', kind: 'text', required: true, limit: 64 },
      {
        key: 'parentId',
        label: '上级分类',
        kind: 'category',
        source: 'categories',
        required: true,
        initial: '0',
        readOnlyOnEdit: true,
      },
      { key: 'imgUrl', label: '图片地址', kind: 'url' },
      { key: 'desc', label: '分类说明', kind: 'textarea', limit: 255 },
      requiredSeq,
      { ...statusField, readOnlyOnEdit: true },
    ],
    create: { permission: 'product:category:save' },
    update: { permission: 'product:category:update' },
    delete: { permission: 'product:category:delete' },
    status: { permission: 'product:category:enableOrDisable', path: '/category_enable_or_disable' },
  },
  brands: {
    title: '品牌管理',
    entity: '品牌',
    path: product + '/platform/brand',
    idKey: 'brandId',
    labelKey: 'name',
    permission: 'product:brand:read',
    searchKey: 'name',
    columns: [
      ['name', '品牌'],
      ['firstLetter', '首字母'],
      ['seq', '排序'],
      ['status', '状态'],
    ],
    fields: [
      { key: 'name', label: '品牌名称', kind: 'text', required: true, limit: 64 },
      { key: 'firstLetter', label: '首字母', kind: 'text', required: true, limit: 1 },
      { key: 'imgUrl', label: '品牌图片地址', kind: 'url', required: true },
      categoriesField,
      { key: 'desc', label: '品牌介绍', kind: 'textarea', limit: 255 },
      requiredSeq,
      { ...statusField, readOnlyOnEdit: true },
    ],
    create: { permission: 'product:brand:save' },
    update: { permission: 'product:brand:update' },
    delete: { permission: 'product:brand:delete' },
    status: { permission: 'product:brand:status', path: '/update_brand_status' },
  },
  attributes: {
    title: '平台属性',
    entity: '属性',
    path: product + '/admin/attr',
    idKey: 'attrId',
    labelKey: 'name',
    permission: 'product:attr:read',
    searchKey: 'name',
    detailPermission: 'product:attr:delete',
    columns: [
      ['name', '属性'],
      ['attrType', '属性类型'],
      ['searchType', '参与筛选'],
    ],
    fields: [
      { key: 'name', label: '属性名称', kind: 'text', required: true, limit: 64 },
      {
        key: 'attrType',
        label: '属性类型',
        kind: 'select',
        options: [
          ['1', '基本属性'],
          ['0', '销售属性'],
        ],
        initial: '1',
        required: true,
        readOnlyOnEdit: true,
      },
      {
        key: 'searchType',
        label: '参与筛选',
        kind: 'select',
        options: [
          ['1', '是'],
          ['0', '否'],
        ],
        initial: '0',
        required: true,
      },
      categoriesField,
      { key: 'attrValues', label: '属性值（每行一项）', kind: 'values', required: true },
      { key: 'desc', label: '属性说明', kind: 'textarea', limit: 255 },
    ],
    create: { permission: 'product:attr:save' },
    update: { permission: 'product:attr:update' },
  },
  'hot-search': {
    title: '平台热搜',
    entity: '热搜',
    path: shops + '/admin/hot_search',
    idKey: 'hotSearchId',
    labelKey: 'content',
    permission: 'adm-hot:read',
    searchKey: 'content',
    tenantRows: true,
    columns: [
      ['content', '搜索词'],
      ['title', '标题'],
      ['seq', '排序'],
      ['status', '状态'],
    ],
    fields: [
      { key: 'content', label: '搜索词', kind: 'text', required: true, limit: 50 },
      { key: 'title', label: '标题', kind: 'text', limit: 100 },
      requiredSeq,
      statusField,
    ],
    create: { permission: 'platform:hotSearch:save' },
    update: { permission: 'platform:hotSearch:update' },
    delete: { permission: 'platform:hotSearch:delete' },
  },
  banners: {
    title: '平台轮播',
    entity: '轮播图',
    path: shops + '/admin/index_img',
    idKey: 'imgId',
    labelKey: 'imgUrl',
    permission: 'adm-banner:read',
    tenantRows: true,
    columns: [
      ['imgUrl', '轮播图'],
      ['spuId', '关联商品'],
      ['seq', '排序'],
      ['status', '状态'],
    ],
    fields: [
      { key: 'imgUrl', label: '轮播图片地址', kind: 'url', required: true },
      { key: 'spuId', label: '关联商品编号', kind: 'id' },
      requiredSeq,
      statusField,
    ],
    create: { permission: 'platform:indexImg:save' },
    update: { permission: 'platform:indexImg:update' },
    delete: { permission: 'platform:indexImg:delete' },
  },
  roles: {
    title: '平台角色',
    entity: '角色',
    path: '/mall4cloud_rbac/role',
    idKey: 'roleId',
    labelKey: 'roleName',
    permission: 'adm-role:read',
    columns: [
      ['roleName', '角色名称'],
      ['remark', '说明'],
    ],
    fields: [
      { key: 'roleName', label: '角色名称', kind: 'text', required: true, limit: 50 },
      { key: 'remark', label: '角色说明', kind: 'textarea', limit: 255 },
      { key: 'menuIds', label: '菜单', kind: 'choices', source: 'menus' },
      { key: 'menuPermissionIds', label: '接口权限', kind: 'choices', source: 'permissions' },
    ],
    create: { permission: 'adm-role:write' },
    update: { permission: 'adm-role:write' },
    delete: { permission: 'adm-role:delete' },
    assignment: 'role',
  },
  employees: {
    title: '平台员工',
    entity: '员工',
    path: '/mall4cloud_platform/sys_user',
    idKey: 'sysUserId',
    labelKey: 'nickName',
    permission: 'system:user:read',
    searchKey: 'nickName',
    columns: [
      ['nickName', '姓名'],
      ['code', '工号'],
      ['phoneNum', '手机号'],
      ['hasAccount', '登录账号'],
      ['status', '状态'],
    ],
    fields: [
      { key: 'nickName', label: '员工姓名', kind: 'text', required: true, limit: 50 },
      { key: 'avatar', label: '头像地址', kind: 'url', required: true },
      { key: 'code', label: '员工工号', kind: 'text', limit: 32 },
      { key: 'phoneNum', label: '手机号', kind: 'text', limit: 11 },
      { key: 'roleIds', label: '平台角色', kind: 'choices', source: 'roles', required: true },
      statusField,
    ],
    create: { permission: 'system:user:save' },
    update: { permission: 'system:user:update' },
    delete: { permission: 'system:user:delete' },
  },
  shops: {
    title: '店铺管理',
    entity: '店铺',
    path: shops + '/platform/shop_detail',
    idKey: 'shopId',
    detailFromList: true,
    labelKey: 'shopName',
    permission: 'shop:read',
    searchKey: 'shopName',
    columns: [
      ['shopName', '店铺'],
      ['shopStatus', '经营状态'],
      ['intro', '店铺简介'],
    ],
  },
  menus: {
    title: '平台菜单',
    entity: '菜单',
    path: '/mall4cloud_rbac/menu',
    idKey: 'menuId',
    labelKey: 'title',
    permission: 'p-menu:read',
    listPermission: 'role:write',
    listPath: '/list_with_permissions',
    paged: false,
    searchKey: 'title',
    columns: [
      ['title', '菜单'],
      ['parentId', '上级菜单'],
    ],
    fields: [
      { key: 'title', label: '菜单名称', kind: 'text', required: true, limit: 100 },
      { key: 'name', label: '路由标识', kind: 'text', required: true, limit: 100 },
      {
        key: 'parentId',
        label: '上级菜单',
        kind: 'menu',
        source: 'menus',
        required: true,
        initial: '0',
      },
      { key: 'path', label: '路由路径', kind: 'text', limit: 200 },
      { key: 'component', label: '路由组件', kind: 'text', required: true, limit: 200 },
      { key: 'permission', label: '所需权限', kind: 'text', limit: 100 },
      { key: 'icon', label: '图标标识', kind: 'text', limit: 80 },
      { key: 'activeMenu', label: '高亮菜单路径', kind: 'text', limit: 200 },
      {
        key: 'hidden',
        label: '导航可见性',
        kind: 'select',
        required: true,
        initial: '0',
        options: [
          ['0', '显示'],
          ['1', '隐藏'],
        ],
      },
      requiredSeq,
    ],
    create: { permission: 'p-menu:write' },
    update: { permission: 'p-menu:write' },
    delete: { permission: 'p-menu:delete' },
  },
  resources: {
    title: '接口资源',
    entity: '接口资源',
    path: '/mall4cloud_rbac/menu_permission',
    idKey: 'menuPermissionId',
    labelKey: 'name',
    permission: 'p-resource:read',
    columns: [
      ['name', '资源名称'],
      ['menuTitle', '关联菜单'],
      ['method', '请求方法'],
      ['uri', '接口路径'],
      ['permission', '权限标识'],
    ],
    fields: [
      { key: 'name', label: '资源名称', kind: 'text', required: true, limit: 100 },
      { key: 'menuId', label: '关联菜单', kind: 'menu', source: 'menus', required: true },
      {
        key: 'method',
        label: '请求方法',
        kind: 'select',
        options: methods,
        initial: '1',
        required: true,
      },
      { key: 'uri', label: '接口路径', kind: 'text', required: true, limit: 200 },
      { key: 'permission', label: '权限标识', kind: 'text', required: true, limit: 100 },
    ],
    create: { permission: 'p-resource:write' },
    update: { permission: 'p-resource:write' },
    delete: { permission: 'p-resource:delete' },
  },
}

export const validId = (value: unknown): value is string =>
  typeof value === 'string' && /^[1-9][0-9]{0,18}$/.test(value)
export const asId = (value: unknown) =>
  typeof value === 'number' && Number.isSafeInteger(value) && value >= 0
    ? String(value)
    : typeof value === 'string' && /^(0|[1-9][0-9]{0,18})$/.test(value)
      ? value
      : ''
export const stringValue = (value: unknown) =>
  typeof value === 'string'
    ? value
    : typeof value === 'number' && Number.isFinite(value)
      ? String(value)
      : ''
export function asRows(value: unknown): Row[] {
  if (
    !Array.isArray(value) ||
    value.some((row) => !row || typeof row !== 'object' || Array.isArray(row))
  )
    throw new Error('商城返回的列表数据不完整。')
  return value as Row[]
}

export function draftFor(config: ResourceConfig, row: Row | null): Form {
  return Object.fromEntries(
    (config.fields || []).map((field) => {
      if (field.kind === 'choices') {
        const values =
          field.key === 'categoryIds'
            ? Array.isArray(row?.categories)
              ? asRows(row?.categories).map((item) => item.categoryId)
              : row?.[field.key]
            : row?.[field.key]
        return [field.key, Array.isArray(values) ? values.map(asId).filter(validId) : []]
      }
      if (field.kind === 'values') {
        return [
          field.key,
          row?.attrValues
            ? asRows(row.attrValues)
                .map((item) => stringValue(item.value))
                .join('\n')
            : '',
        ]
      }
      return [field.key, row ? stringValue(row[field.key]) : field.initial || '']
    }),
  )
}

export function resourcePayload(
  config: ResourceConfig,
  draft: Form,
  old: Row | null,
  parents: Row[],
) {
  const payload: Row = {}
  const previousId = asId(old?.[config.idKey])
  if (previousId) payload[config.idKey] = previousId
  for (const field of config.fields || []) {
    const value = draft[field.key]
    if (field.kind === 'choices') {
      if (
        !Array.isArray(value) ||
        value.some((entry) => !validId(entry)) ||
        (field.required && !value.length)
      )
        throw new Error('请选择' + field.label + '。')
      payload[field.key] = value
      continue
    }
    const input = typeof value === 'string' ? value.trim() : ''
    if (field.required && !input) throw new Error('请填写' + field.label + '。')
    if (field.limit && input.length > field.limit) throw new Error(field.label + '长度超出限制。')
    if (field.kind === 'integer') {
      if (!/^\d{1,9}$/.test(input)) throw new Error(field.label + '须为非负整数。')
      payload[field.key] = Number(input)
    } else if (field.kind === 'select') {
      if (!field.options?.some(([option]) => option === input))
        throw new Error('请选择' + field.label + '。')
      payload[field.key] = Number(input)
    } else if (field.kind === 'category') {
      const parent = parents.find((row) => asId(row.categoryId) === input)
      const level = old ? Number(old.level) : input === '0' ? 0 : Number(parent?.level) + 1
      if (![0, 1, 2].includes(level) || (input !== '0' && !validId(input)))
        throw new Error('请选择有效上级分类。')
      payload[field.key] = input
      payload.level = level
    } else if (field.kind === 'id') {
      if (input && !validId(input)) throw new Error(field.label + '格式无效。')
      payload[field.key] = input || null
    } else if (field.kind === 'menu') {
      if (!(field.key === 'parentId' && input === '0') && (!validId(input) || input === previousId))
        throw new Error('请选择有效菜单。')
      payload[field.key] = input
    } else if (field.kind === 'url') {
      if (input) {
        const url = new URL(input)
        if (!['https:', 'http:'].includes(url.protocol) || url.username || url.password)
          throw new Error(field.label + '须为有效的 HTTP 或 HTTPS 地址。')
      }
      payload[field.key] = input || null
    } else if (field.kind === 'values') {
      const values = [
        ...new Set(
          input
            .split(/\r?\n/)
            .map((item) => item.trim())
            .filter(Boolean),
        ),
      ]
      if (!values.length) throw new Error('请填写属性值。')
      const oldValues = old?.attrValues ? asRows(old.attrValues) : []
      payload.attrValues = values.map((entry) => {
        const valueId = asId(oldValues.find((item) => item.value === entry)?.attrValueId)
        return valueId ? { attrValueId: valueId, value: entry } : { value: entry }
      })
    } else payload[field.key] = input
  }
  if (config.idKey === 'attrId' && payload.attrType === 0) payload.searchType = 0
  if (config.idKey === 'imgId') payload.imgType = old?.imgType ?? 0
  if (config.idKey === 'menuId') payload.sysType = 2
  return payload
}
