import { ApiError, request } from '../../api/client'
import { matchesEmployeeShop } from '../management/projection-ids'
import type { RequestContext } from './api'
import { normalizeProductCategories, productId } from './product-editor-api'

export type MerchantResource =
  'categories' | 'attributes' | 'hot-search' | 'banners' | 'employees' | 'roles'
export type MerchantRow = Record<string, unknown>
export interface MerchantList {
  rows: MerchantRow[]
  total: number
  pages: number
}
export interface TenantRequest extends RequestContext {
  tenantId: string
}

export const productApiRoot = '/mall4cloud_product/admin'
const shopApiRoot = '/mall4cloud_multishop'
const rolePath = '/mall4cloud_rbac/role'
const endpoints = {
  categories: { base: productApiRoot + '/category', id: 'categoryId' },
  attributes: { base: productApiRoot + '/attr', id: 'attrId' },
  'hot-search': { base: shopApiRoot + '/admin/hot_search', id: 'hotSearchId' },
  banners: { base: shopApiRoot + '/admin/index_img', id: 'imgId' },
  employees: { base: shopApiRoot + '/m/shop_user', id: 'shopUserId' },
  roles: { base: rolePath, id: 'roleId' },
} as const satisfies Record<MerchantResource, { base: string; id: string }>

export function readMerchantRow(value: unknown): MerchantRow {
  if (value && typeof value === 'object' && !Array.isArray(value)) return value as MerchantRow
  throw new ApiError('服务器返回的数据不完整。', 'INVALID_RESPONSE', 502)
}
export const readText = (value: unknown) => (typeof value === 'string' ? value : '')
export const readIds = (value: unknown) =>
  Array.isArray(value) ? value.map(productId).filter((id): id is string => id !== null) : []
function expectOwner(resource: MerchantResource, row: MerchantRow, tenantId: string) {
  if (resource === 'roles') {
    if (productId(row.tenantId) !== tenantId || row.bizType !== 1)
      throw new Error('服务器返回了其他店铺的角色。')
  } else if (resource === 'employees') {
    if (!matchesEmployeeShop(row.shopId, tenantId)) throw new Error('返回记录不属于当前店铺。')
  } else if (
    row.shopId !== undefined &&
    row.shopId !== null &&
    productId(row.shopId) !== tenantId
  ) {
    throw new Error('服务器返回了其他店铺的业务资料。')
  }
  if (!productId(row[endpoints[resource].id]))
    throw new ApiError('服务器返回的记录缺少编号。', 'INVALID_RESPONSE', 502)
  return row
}
const auth = (ctx: RequestContext) => ({ expectedSession: ctx.sessionId, signal: ctx.signal })
export const recordId = (resource: MerchantResource, row: MerchantRow) =>
  productId(row[endpoints[resource].id]) || ''

export const merchantOperationsApi = {
  async list(
    resource: MerchantResource,
    pageNum: number,
    keyword: string,
    ctx: TenantRequest,
  ): Promise<MerchantList> {
    const endpoint = endpoints[resource]
    if (resource === 'categories') {
      const raw = await request<unknown>('GET', endpoint.base + '/shop_categories', auth(ctx))
      if (!Array.isArray(raw)) throw new ApiError('店铺分类响应无效。', 'INVALID_RESPONSE', 502)
      const data = raw.map((value) => expectOwner(resource, readMerchantRow(value), ctx.tenantId))
      const details = new Map(data.map((row) => [recordId(resource, row), row]))
      const categories = normalizeProductCategories(raw).filter(
        (row) => !keyword || row.pathName.includes(keyword),
      )
      const page = categories.slice((pageNum - 1) * 20, pageNum * 20)
      return {
        rows: page.map((row) => ({ ...details.get(row.id), ...row, categoryId: row.id })),
        total: categories.length,
        pages: Math.ceil(categories.length / 20),
      }
    }
    const filters =
      resource === 'attributes'
        ? { name: keyword || undefined }
        : resource === 'employees'
          ? { nickName: keyword || undefined }
          : resource === 'hot-search'
            ? { content: keyword || undefined }
            : {}
    const result = readMerchantRow(
      await request('GET', endpoint.base + '/page', {
        ...auth(ctx),
        params: { pageNum, pageSize: 20, ...filters },
      }),
    )
    if (
      !Array.isArray(result.list) ||
      !Number.isSafeInteger(result.total) ||
      !Number.isSafeInteger(result.pages)
    )
      throw new ApiError('分页返回的数据不完整。', 'INVALID_RESPONSE', 502)
    return {
      rows: result.list.map((value) => expectOwner(resource, readMerchantRow(value), ctx.tenantId)),
      total: Number(result.total),
      pages: Number(result.pages),
    }
  },
  async detail(
    resource: 'categories' | 'attributes' | 'employees' | 'roles',
    id: string,
    ctx: TenantRequest,
  ) {
    const endpoint = endpoints[resource]
    const row = await request('GET', endpoint.base, { ...auth(ctx), params: { [endpoint.id]: id } })
    return expectOwner(resource, readMerchantRow(row), ctx.tenantId)
  },
  async create(
    resource: Exclude<MerchantResource, 'banners'>,
    data: MerchantRow,
    ctx: TenantRequest,
  ) {
    await request('POST', endpoints[resource].base, { ...auth(ctx), data })
  },
  async changeEmployee(id: string, data: MerchantRow, ctx: TenantRequest) {
    await request('PUT', endpoints.employees.base, {
      ...auth(ctx),
      data: { ...data, shopUserId: id },
    })
  },
  async assignableRoles(ctx: TenantRequest) {
    const raw = await request<unknown>('GET', rolePath + '/list', auth(ctx))
    if (!Array.isArray(raw)) throw new ApiError('可分配角色响应无效。', 'INVALID_RESPONSE', 502)
    return raw.map(readMerchantRow).flatMap((row) => {
      const id = productId(row.roleId)
      return id &&
        (row.bizType === undefined || row.bizType === 1) &&
        (row.tenantId === undefined || productId(row.tenantId) === ctx.tenantId) &&
        readText(row.roleName)
        ? [{ id, name: readText(row.roleName) }]
        : []
    })
  },
  async shop(ctx: TenantRequest) {
    const row = readMerchantRow(
      await request('GET', shopApiRoot + '/m/shop_detail/info', auth(ctx)),
    )
    if (productId(row.shopId) !== ctx.tenantId) throw new Error('返回的店铺资料与当前会话不一致。')
    return {
      shopId: ctx.tenantId,
      name: readText(row.shopName),
      logoFileId: productId(row.logoFileId),
      intro: readText(row.description),
      logo: readText(row.logoUrl),
      status: row.shopStatus,
      type: row.type,
      version: typeof row.version === 'number' ? row.version : null,
      contactPhone: readText(row.contactPhone),
      businessAddress: readText(row.businessAddress),
      returnAddressId: productId(row.returnAddressId) || '',
    }
  },
  async employeeAccount(id: string, ctx: TenantRequest) {
    const data = readMerchantRow(
      await request('GET', shopApiRoot + '/shop_user/account', {
        ...auth(ctx),
        params: { shopUserId: id },
      }),
    )
    return { username: readText(data.username), status: data.status }
  },
}
