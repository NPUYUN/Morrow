import { ApiError, request } from '../../api/client'

export interface MerchantPage<T> {
  list: T[]
  total: number
  pages: number
  pageNum: number
  pageSize: number
}

export type ProductReviewStatus =
  'DRAFT' | 'PENDING' | 'APPROVED' | 'REJECTED' | 'LEGACY_UNVERIFIED'
export type ProductSaleStatus =
  | 'ON_SALE'
  | 'OFF_SHELF'
  | 'SHOP_CLOSED'
  | 'REVIEWING'
  | 'REJECTED'
  | 'CATEGORY_DISABLED'
  | 'DELETED'
  | 'UNKNOWN'

export interface MerchantProduct {
  spuId: string
  shopId: string
  shopName: string
  name: string
  categoryId: string
  priceFee: number | null
  marketPriceFee: number | null
  mainImgUrl: string
  hasStock: boolean | null
  totalStock: number | null
  saleNum: number | null
  saleStatus: ProductSaleStatus
  reviewStatus: ProductReviewStatus
  reviewReason: string | null
  version: number | null
  updatedAt: string | null
  skus: Array<{
    skuId: string
    skuName: string
    stock: number | null
    actualStock: number | null
    reservedStock: number | null
  }>
}

export interface MerchantInventory {
  skuId: string
  spuId: string
  name: string
  skuName: string
  actualStock: number
  reservedStock: number
  availableStock: number
  version: number
}

export interface MerchantInventoryLedger {
  entryId: string
  skuId: string
  businessId: string
  kind: string
  actualDelta: number
  reservedDelta: number
  actualAfter: number
  reservedAfter: number
  createdAt: string
  reason: string
}

export interface MerchantOrderItem {
  orderItemId: string
  spuId: string
  skuId: string
  spuName: string
  skuName: string
  pic: string | null
  count: number
  price: number
  spuTotalAmount: number | null
  afterSaleEligible: boolean
  refundableFee: number | null
  refundableQuantity: number | null
  afterSaleUnavailableReason: string | null
}

export interface MerchantOrderSummary {
  orderId: string
  paymentGroupId: string | null
  shopId: string
  shopName: string
  recipientName: string | null
  recipientPhone: string | null
  status: 1 | 2 | 3 | 5 | 6
  actualTotal: number | null
  actualTotalUnavailableReason: string | null
  paymentUnavailableReason: string | null
  payableFee: number | null
  total: number
  totalNum: number
  createTime: string
  orderItems: MerchantOrderItem[]
  version: number
  availableActions: MerchantOrderAction[]
}

export type MerchantOrderAction =
  | 'PAY'
  | 'CANCEL_UNPAID'
  | 'CANCEL_PAID'
  | 'CONFIRM_RECEIPT'
  | 'APPLY_AFTERSALE'
  | 'REVIEW'
  | 'APPEND_REVIEW'
  | 'CHANGE_ADDRESS'
  | 'VIEW_LOGISTICS'
  | 'DELETE_RECORD'
  | 'SHIP'

const merchantOrderActions: readonly MerchantOrderAction[] = [
  'PAY',
  'CANCEL_UNPAID',
  'CANCEL_PAID',
  'CONFIRM_RECEIPT',
  'APPLY_AFTERSALE',
  'REVIEW',
  'APPEND_REVIEW',
  'CHANGE_ADDRESS',
  'VIEW_LOGISTICS',
  'DELETE_RECORD',
  'SHIP',
]

function isMerchantOrderAction(value: unknown): value is MerchantOrderAction {
  return typeof value === 'string' && merchantOrderActions.includes(value as MerchantOrderAction)
}

export interface MerchantOrderDetail extends MerchantOrderSummary {
  /** 买家提交的本店留言。空串表示未填写，null 表示没有可读取的快照。 */
  remarks: string | null
  orderAddr: {
    consignee: string
    mobile: string
    provinceId: string | null
    cityId: string | null
    areaId: string | null
    province: string
    city: string
    area: string
    addr: string
  } | null
  deliveryTime: string | null
  payTime: string | null
  logistics: {
    carrierCode: string | null
    carrierName: string | null
    trackingNumber: string | null
    mode: string | null
    status: string
    updatedAt: string | null
    unavailableReason: string | null
    events: unknown[]
  } | null
  finallyTime: string | null
  cancelTime: string | null
  unavailableReasons: Record<string, string>
}

export interface MerchantCarrier {
  carrierCode: string
  name: string
  trackingPattern: string
  enabled: boolean
}

export interface MerchantPermissionSession {
  sysType: 1
  tenantId: string
  employeeId: string
  roleIds: string[]
  permissions: string[]
  permissionVersion: number
}

export interface PageQuery {
  pageNum: number
  pageSize: 10 | 20 | 50
  keyword?: string
}

export interface ProductQuery extends PageQuery {
  name?: string
  spuId?: string
  spuStatus?: 1 | 2 | 3
}

export interface OrderQuery extends PageQuery {
  status?: 1 | 2 | 3 | 5 | 6
  recipientName?: string
  recipientPhone?: string
  recipientPhoneMatch?: 'EXACT' | 'CONTAINS'
  startsAt?: string
  endsAt?: string
}

export interface StockAdjustmentInput {
  skuId: string
  delta: number
  kind: 'REPLENISH'
  reason: string
  version: number
}

export interface ProductStatusInput {
  spuId: string
  version: number
  status: 0 | 1
  reason: string
}

export interface ShipInput {
  orderId: string
  carrierCode: string
  trackingNumber: string
  version: number
}

export interface RequestContext {
  sessionId: string
  signal?: AbortSignal
}

const productSaleStatuses: ProductSaleStatus[] = [
  'ON_SALE',
  'OFF_SHELF',
  'SHOP_CLOSED',
  'REVIEWING',
  'REJECTED',
  'CATEGORY_DISABLED',
  'DELETED',
  'UNKNOWN',
]
const productReviewStatuses: ProductReviewStatus[] = [
  'DRAFT',
  'PENDING',
  'APPROVED',
  'REJECTED',
  'LEGACY_UNVERIFIED',
]
const orderStatuses = [1, 2, 3, 5, 6]

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function isId(value: unknown): value is string {
  return typeof value === 'string' && /^[1-9]\d{0,18}$/.test(value)
}

function normalizeId(value: unknown): string | null {
  if (isId(value)) return value
  if (Number.isSafeInteger(value) && Number(value) > 0) return String(value)
  return null
}

function normalizeUtc(value: unknown): string | null {
  if (typeof value === 'number' && Number.isSafeInteger(value) && value >= 0) {
    const parsed = new Date(value)
    return Number.isNaN(parsed.getTime()) ? null : parsed.toISOString()
  }
  if (
    typeof value === 'string' &&
    /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?(?:Z|[+-]\d{2}:?\d{2})$/.test(value) &&
    !Number.isNaN(Date.parse(value))
  )
    return new Date(value).toISOString()
  return null
}

function isInteger(value: unknown): value is number {
  return Number.isSafeInteger(value)
}

function isNonnegativeInteger(value: unknown): value is number {
  return isInteger(value) && Number(value) >= 0
}

function isUtcDate(value: unknown): value is string {
  return (
    typeof value === 'string' &&
    /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?(?:Z|[+-]\d{2}:\d{2})$/.test(value) &&
    !Number.isNaN(Date.parse(value))
  )
}

function invalidResponse(label: string): never {
  throw new ApiError(`${label}返回的数据不符合 v1 契约。`, 'INVALID_RESPONSE', 502, {
    operationState: 'UNKNOWN',
    retryable: true,
  })
}

function readPage<T>(
  value: unknown,
  isItem: (item: unknown) => item is T,
  label: string,
): MerchantPage<T> {
  if (
    !isRecord(value) ||
    !Array.isArray(value.list) ||
    !value.list.every(isItem) ||
    !isNonnegativeInteger(value.total) ||
    !isNonnegativeInteger(value.pages) ||
    !isInteger(value.pageNum) ||
    Number(value.pageNum) < 1 ||
    !isInteger(value.pageSize) ||
    Number(value.pageSize) < 1
  ) {
    invalidResponse(label)
  }
  return value as unknown as MerchantPage<T>
}

function isProduct(value: unknown): value is MerchantProduct {
  if (!isRecord(value)) return false
  return (
    isId(value.spuId) &&
    isId(value.shopId) &&
    typeof value.shopName === 'string' &&
    typeof value.name === 'string' &&
    isId(value.categoryId) &&
    (value.priceFee === null || isNonnegativeInteger(value.priceFee)) &&
    (value.marketPriceFee === null || isNonnegativeInteger(value.marketPriceFee)) &&
    typeof value.mainImgUrl === 'string' &&
    (value.hasStock === null || typeof value.hasStock === 'boolean') &&
    (value.totalStock === null || isNonnegativeInteger(value.totalStock)) &&
    (value.saleNum === null || isNonnegativeInteger(value.saleNum)) &&
    productSaleStatuses.includes(value.saleStatus as ProductSaleStatus) &&
    productReviewStatuses.includes(value.reviewStatus as ProductReviewStatus) &&
    (value.reviewReason === null || typeof value.reviewReason === 'string') &&
    (value.version === null || (isInteger(value.version) && Number(value.version) > 0)) &&
    (value.updatedAt === null || isUtcDate(value.updatedAt)) &&
    Array.isArray(value.skus) &&
    value.skus.every(
      (sku) =>
        isRecord(sku) &&
        isId(sku.skuId) &&
        typeof sku.skuName === 'string' &&
        (sku.stock === null || isNonnegativeInteger(sku.stock)) &&
        (sku.actualStock === null || isNonnegativeInteger(sku.actualStock)) &&
        (sku.reservedStock === null || isNonnegativeInteger(sku.reservedStock)),
    )
  )
}

function isInventory(value: unknown): value is MerchantInventory {
  return (
    isRecord(value) &&
    isId(value.skuId) &&
    isId(value.spuId) &&
    typeof value.name === 'string' &&
    typeof value.skuName === 'string' &&
    isNonnegativeInteger(value.actualStock) &&
    isNonnegativeInteger(value.reservedStock) &&
    isNonnegativeInteger(value.availableStock) &&
    isInteger(value.version) &&
    Number(value.version) > 0
  )
}

function isInventoryLedger(value: unknown): value is MerchantInventoryLedger {
  return (
    isRecord(value) &&
    isId(value.entryId) &&
    isId(value.skuId) &&
    typeof value.businessId === 'string' &&
    value.businessId.trim().length > 0 &&
    typeof value.kind === 'string' &&
    isInteger(value.actualDelta) &&
    isInteger(value.reservedDelta) &&
    isNonnegativeInteger(value.actualAfter) &&
    isNonnegativeInteger(value.reservedAfter) &&
    isUtcDate(value.createdAt) &&
    typeof value.reason === 'string'
  )
}

function legacyProduct(value: unknown): MerchantProduct | null {
  if (!isRecord(value)) return null
  const spuId = normalizeId(value.spuId)
  const shopId = normalizeId(value.shopId)
  const categoryId = normalizeId(value.categoryId)
  const updatedAt =
    value.updateTime == null && value.updatedAt == null
      ? null
      : normalizeUtc(value.updateTime ?? value.updatedAt)
  const status = value.status
  const reviewStatus = productReviewStatuses.includes(value.reviewStatus as ProductReviewStatus)
    ? (value.reviewStatus as ProductReviewStatus)
    : 'LEGACY_UNVERIFIED'
  const skus = Array.isArray(value.skus) ? value.skus : []
  const skuRows = skus.map((rawSku) => {
    if (!isRecord(rawSku)) return null
    const skuId = normalizeId(rawSku.skuId)
    if (!skuId || typeof rawSku.skuName !== 'string') return null
    return {
      skuId,
      skuName: rawSku.skuName,
      stock: isNonnegativeInteger(rawSku.stock) ? Number(rawSku.stock) : null,
      actualStock: null,
      reservedStock: null,
    }
  })
  if (
    !spuId ||
    !shopId ||
    !categoryId ||
    typeof value.name !== 'string' ||
    (value.priceFee != null && !isNonnegativeInteger(value.priceFee)) ||
    (value.marketPriceFee != null && !isNonnegativeInteger(value.marketPriceFee)) ||
    (value.mainImgUrl != null && typeof value.mainImgUrl !== 'string') ||
    (value.totalStock != null && !isNonnegativeInteger(value.totalStock)) ||
    (value.saleNum != null && !isNonnegativeInteger(value.saleNum)) ||
    (value.version != null && (!isInteger(value.version) || Number(value.version) < 1)) ||
    ((value.updateTime != null || value.updatedAt != null) && !updatedAt) ||
    ![1, 0, -1].includes(Number(status)) ||
    skuRows.some((sku) => sku === null)
  )
    return null
  const saleStatus: ProductSaleStatus =
    reviewStatus === 'PENDING'
      ? 'REVIEWING'
      : reviewStatus === 'REJECTED'
        ? 'REJECTED'
        : Number(status) === -1
          ? 'DELETED'
          : Number(status) === 1
            ? 'ON_SALE'
            : Number(status) === 0
              ? 'OFF_SHELF'
              : 'UNKNOWN'
  return {
    spuId,
    shopId,
    shopName: typeof value.shopName === 'string' ? value.shopName : '',
    name: value.name,
    categoryId,
    priceFee: isNonnegativeInteger(value.priceFee) ? Number(value.priceFee) : null,
    marketPriceFee: isNonnegativeInteger(value.marketPriceFee)
      ? Number(value.marketPriceFee)
      : null,
    mainImgUrl: typeof value.mainImgUrl === 'string' ? value.mainImgUrl : '',
    // Legacy list rows do not include SKU availability. Do not infer sellable stock
    // from totalStock, which is the physical-stock aggregate.
    hasStock:
      skuRows.length > 0 && skuRows.some((sku) => sku?.stock !== null && Number(sku?.stock) > 0)
        ? true
        : skuRows.length > 0 && skuRows.every((sku) => sku?.stock !== null)
          ? false
          : null,
    totalStock: isNonnegativeInteger(value.totalStock) ? Number(value.totalStock) : null,
    saleNum: isNonnegativeInteger(value.saleNum) ? Number(value.saleNum) : null,
    saleStatus,
    reviewStatus,
    reviewReason: typeof value.reviewReason === 'string' ? value.reviewReason : null,
    version: isInteger(value.version) && Number(value.version) > 0 ? Number(value.version) : null,
    updatedAt,
    skus: skuRows as MerchantProduct['skus'],
  }
}

function normalizeOrderItem(value: unknown): MerchantOrderItem | null {
  if (!isRecord(value)) return null
  const orderItemId = normalizeId(value.orderItemId)
  const spuId = normalizeId(value.spuId)
  const skuId = normalizeId(value.skuId)
  const price = value.price
  const amount = value.spuTotalAmount
  const count = value.count
  if (
    !orderItemId ||
    !spuId ||
    !skuId ||
    !isInteger(count) ||
    Number(count) <= 0 ||
    !isNonnegativeInteger(price)
  )
    return null
  if (amount != null && !isNonnegativeInteger(amount)) return null
  if (value.refundableFee != null && !isNonnegativeInteger(value.refundableFee)) return null
  if (value.refundableQuantity != null && !isNonnegativeInteger(value.refundableQuantity))
    return null
  if (value.afterSaleEligible != null && typeof value.afterSaleEligible !== 'boolean') return null
  return {
    orderItemId,
    spuId,
    skuId,
    spuName: typeof value.spuName === 'string' ? value.spuName : '',
    skuName: typeof value.skuName === 'string' ? value.skuName : '',
    pic: typeof value.pic === 'string' ? value.pic : null,
    count: Number(count),
    price: Number(price),
    spuTotalAmount:
      amount === null || amount === undefined
        ? null
        : isNonnegativeInteger(amount)
          ? Number(amount)
          : null,
    afterSaleEligible: value.afterSaleEligible === true,
    refundableFee:
      value.refundableFee === null || value.refundableFee === undefined
        ? null
        : isNonnegativeInteger(value.refundableFee)
          ? Number(value.refundableFee)
          : null,
    refundableQuantity:
      value.refundableQuantity === null || value.refundableQuantity === undefined
        ? null
        : isNonnegativeInteger(value.refundableQuantity)
          ? Number(value.refundableQuantity)
          : null,
    afterSaleUnavailableReason:
      typeof value.afterSaleUnavailableReason === 'string'
        ? value.afterSaleUnavailableReason
        : null,
  }
}

function normalizeOrderSummary(value: unknown): MerchantOrderSummary | null {
  if (!isRecord(value)) return null
  const orderId = normalizeId(value.orderId)
  const shopId = normalizeId(value.shopId)
  const createTime = normalizeUtc(value.createTime)
  const items = Array.isArray(value.orderItems) ? value.orderItems.map(normalizeOrderItem) : null
  if (
    !orderId ||
    !shopId ||
    !createTime ||
    typeof value.shopName !== 'string' ||
    !orderStatuses.includes(Number(value.status)) ||
    !isNonnegativeInteger(value.total) ||
    !isNonnegativeInteger(value.totalNum) ||
    !isInteger(value.version) ||
    Number(value.version) < 1 ||
    !Array.isArray(items) ||
    items.some((item) => item === null) ||
    !Array.isArray(value.availableActions) ||
    !value.availableActions.every(isMerchantOrderAction) ||
    (value.recipientName != null && typeof value.recipientName !== 'string') ||
    (value.recipientPhone != null && typeof value.recipientPhone !== 'string')
  )
    return null
  if (value.actualTotal != null && !isNonnegativeInteger(value.actualTotal)) return null
  if (value.paymentGroupId != null && typeof value.paymentGroupId !== 'string') return null
  if (value.payableFee != null && !isNonnegativeInteger(value.payableFee)) return null
  const actualTotal =
    value.actualTotal === null || value.actualTotal === undefined
      ? null
      : isNonnegativeInteger(value.actualTotal)
        ? Number(value.actualTotal)
        : null
  const paymentGroupId =
    value.paymentGroupId === null || value.paymentGroupId === undefined
      ? null
      : typeof value.paymentGroupId === 'string'
        ? value.paymentGroupId
        : null
  return {
    orderId,
    paymentGroupId,
    shopId,
    shopName: value.shopName,
    recipientName: typeof value.recipientName === 'string' ? value.recipientName : null,
    recipientPhone: typeof value.recipientPhone === 'string' ? value.recipientPhone : null,
    status: Number(value.status) as MerchantOrderSummary['status'],
    actualTotal,
    actualTotalUnavailableReason:
      typeof value.actualTotalUnavailableReason === 'string'
        ? value.actualTotalUnavailableReason
        : null,
    paymentUnavailableReason:
      typeof value.paymentUnavailableReason === 'string' ? value.paymentUnavailableReason : null,
    payableFee: value.payableFee == null ? null : Number(value.payableFee),
    total: Number(value.total),
    totalNum: Number(value.totalNum),
    createTime,
    orderItems: items as MerchantOrderItem[],
    version: Number(value.version),
    availableActions: value.availableActions as MerchantOrderAction[],
  }
}

function normalizeOrderDetail(value: unknown): MerchantOrderDetail | null {
  const summary = normalizeOrderSummary(value)
  if (!summary || !isRecord(value)) return null
  const rawAddress = value.orderAddr
  let orderAddr: MerchantOrderDetail['orderAddr'] = null
  if (rawAddress !== null && rawAddress !== undefined) {
    if (!isRecord(rawAddress)) return null
    const provinceId =
      rawAddress.provinceId === null || rawAddress.provinceId === undefined
        ? null
        : normalizeId(rawAddress.provinceId)
    const cityId =
      rawAddress.cityId === null || rawAddress.cityId === undefined
        ? null
        : normalizeId(rawAddress.cityId)
    const areaId =
      rawAddress.areaId === null || rawAddress.areaId === undefined
        ? null
        : normalizeId(rawAddress.areaId)
    if (
      (rawAddress.provinceId != null && !provinceId) ||
      (rawAddress.cityId != null && !cityId) ||
      (rawAddress.areaId != null && !areaId)
    )
      return null
    if (
      ![
        rawAddress.consignee,
        rawAddress.mobile,
        rawAddress.province,
        rawAddress.city,
        rawAddress.area,
        rawAddress.addr,
      ].every((field) => typeof field === 'string')
    )
      return null
    orderAddr = {
      consignee: rawAddress.consignee as string,
      mobile: rawAddress.mobile as string,
      provinceId,
      cityId,
      areaId,
      province: rawAddress.province as string,
      city: rawAddress.city as string,
      area: rawAddress.area as string,
      addr: rawAddress.addr as string,
    }
  }
  const logisticsRaw = value.logistics
  let logistics: MerchantOrderDetail['logistics'] = null
  if (logisticsRaw !== null && logisticsRaw !== undefined) {
    if (!isRecord(logisticsRaw) || typeof logisticsRaw.status !== 'string') return null
    const updatedAt = logisticsRaw.updatedAt == null ? null : normalizeUtc(logisticsRaw.updatedAt)
    if (logisticsRaw.updatedAt != null && !updatedAt) return null
    if (logisticsRaw.events != null && !Array.isArray(logisticsRaw.events)) return null
    logistics = {
      carrierCode: typeof logisticsRaw.carrierCode === 'string' ? logisticsRaw.carrierCode : null,
      carrierName: typeof logisticsRaw.carrierName === 'string' ? logisticsRaw.carrierName : null,
      trackingNumber:
        typeof logisticsRaw.trackingNumber === 'string' ? logisticsRaw.trackingNumber : null,
      mode: typeof logisticsRaw.mode === 'string' ? logisticsRaw.mode : null,
      status: logisticsRaw.status,
      updatedAt,
      unavailableReason:
        typeof logisticsRaw.unavailableReason === 'string' ? logisticsRaw.unavailableReason : null,
      events: Array.isArray(logisticsRaw.events) ? logisticsRaw.events : [],
    }
  }
  const unavailableReasons =
    isRecord(value.unavailableReasons) &&
    Object.values(value.unavailableReasons).every((entry) => typeof entry === 'string')
      ? (value.unavailableReasons as Record<string, string>)
      : {}
  const timestamp = (field: unknown) => (field == null ? null : normalizeUtc(field))
  const payTime = timestamp(value.payTime)
  const deliveryTime = timestamp(value.deliveryTime)
  const finallyTime = timestamp(value.finallyTime)
  const cancelTime = timestamp(value.cancelTime)
  if (
    (value.payTime != null && !payTime) ||
    (value.deliveryTime != null && !deliveryTime) ||
    (value.finallyTime != null && !finallyTime) ||
    (value.cancelTime != null && !cancelTime)
  )
    return null
  return {
    ...summary,
    orderAddr,
    remarks: typeof value.remarks === 'string' ? value.remarks : null,
    payTime,
    deliveryTime,
    finallyTime,
    cancelTime,
    logistics,
    unavailableReasons,
  }
}

function isCarrier(value: unknown): value is MerchantCarrier {
  return (
    isRecord(value) &&
    typeof value.carrierCode === 'string' &&
    value.carrierCode.length > 0 &&
    typeof value.name === 'string' &&
    typeof value.trackingPattern === 'string' &&
    typeof value.enabled === 'boolean'
  )
}

function isPermissionSession(value: unknown): value is MerchantPermissionSession {
  return (
    isRecord(value) &&
    value.sysType === 1 &&
    isId(value.tenantId) &&
    isId(value.employeeId) &&
    Array.isArray(value.roleIds) &&
    value.roleIds.every(isId) &&
    Array.isArray(value.permissions) &&
    value.permissions.every((permission) => typeof permission === 'string') &&
    isNonnegativeInteger(value.permissionVersion)
  )
}

function contextOptions(context: RequestContext) {
  return {
    signal: context.signal,
    expectedSession: context.sessionId,
  }
}

export const merchantApi = {
  async permissions(context: RequestContext): Promise<MerchantPermissionSession> {
    const value = await request<unknown>('GET', '/mall4cloud_rbac/session', contextOptions(context))
    if (!isPermissionSession(value)) invalidResponse('商家权限会话')
    return value
  },
  async productPage(query: ProductQuery, context: RequestContext) {
    const value = await request<unknown>('GET', '/mall4cloud_product/admin/spu/page', {
      ...contextOptions(context),
      params: query,
    })
    if (!isRecord(value) || !Array.isArray(value.list)) invalidResponse('商品列表')
    const list = value.list.map((item) => {
      if (isProduct(item)) return item
      const adapted = legacyProduct(item)
      if (adapted) return adapted
      return null
    })
    if (list.some((item) => item === null)) invalidResponse('商品列表')
    if (
      !isNonnegativeInteger(value.total) ||
      !isNonnegativeInteger(value.pages) ||
      !isInteger(value.pageNum) ||
      Number(value.pageNum) < 1 ||
      !isInteger(value.pageSize) ||
      Number(value.pageSize) < 1
    )
      invalidResponse('商品列表')
    return {
      list: list as MerchantProduct[],
      total: Number(value.total),
      pages: Number(value.pages),
      pageNum: Number(value.pageNum),
      pageSize: Number(value.pageSize),
    }
  },
  async product(spuId: string, context: RequestContext): Promise<MerchantProduct> {
    const value = await request<unknown>('GET', '/mall4cloud_product/admin/spu', {
      ...contextOptions(context),
      params: { spuId },
    })
    if (!isProduct(value)) invalidResponse('商品详情')
    return value
  },
  async changeProductStatus(
    body: ProductStatusInput,
    idempotencyKey: string,
    context: RequestContext,
  ): Promise<MerchantProduct> {
    const value = await request<unknown>('PUT', '/mall4cloud_product/admin/spu/prod_status', {
      ...contextOptions(context),
      data: body,
      expectedSession: context.sessionId,
      headers: { 'Idempotency-Key': idempotencyKey },
    })
    if (!isProduct(value)) invalidResponse('商品状态更新')
    return value
  },
  async inventoryPage(query: PageQuery, context: RequestContext) {
    const value = await request<unknown>('GET', '/mall4cloud_product/m/inventory/page', {
      ...contextOptions(context),
      params: query,
    })
    return readPage(value, isInventory, '库存列表')
  },
  async replenish(
    body: StockAdjustmentInput,
    idempotencyKey: string,
    context: RequestContext,
  ): Promise<MerchantInventory> {
    const value = await request<unknown>('POST', '/mall4cloud_product/m/inventory/adjustments', {
      ...contextOptions(context),
      data: body,
      expectedSession: context.sessionId,
      headers: { 'Idempotency-Key': idempotencyKey },
    })
    if (!isInventory(value)) invalidResponse('库存补充')
    return value
  },
  async inventoryLedger(skuId: string, query: PageQuery, context: RequestContext) {
    const value = await request<unknown>('GET', '/mall4cloud_product/m/inventory/ledger', {
      ...contextOptions(context),
      params: { ...query, skuId },
    })
    return readPage(value, isInventoryLedger, '库存流水')
  },
  async orderPage(query: OrderQuery, context: RequestContext) {
    const value = await request<unknown>('GET', '/mall4cloud_order/m/order/page', {
      ...contextOptions(context),
      params: query,
    })
    if (!isRecord(value) || !Array.isArray(value.list)) invalidResponse('订单列表')
    const list = value.list.map(normalizeOrderSummary)
    if (
      list.some((item) => item === null) ||
      !isNonnegativeInteger(value.total) ||
      !isNonnegativeInteger(value.pages) ||
      !isInteger(value.pageNum) ||
      Number(value.pageNum) < 1 ||
      !isInteger(value.pageSize) ||
      Number(value.pageSize) < 1
    )
      invalidResponse('订单列表')
    return {
      list: list as MerchantOrderSummary[],
      total: Number(value.total),
      pages: Number(value.pages),
      pageNum: Number(value.pageNum),
      pageSize: Number(value.pageSize),
    }
  },
  async order(orderId: string, context: RequestContext): Promise<MerchantOrderDetail> {
    const value = await request<unknown>(
      'GET',
      `/mall4cloud_order/m/order/order_info/${encodeURIComponent(orderId)}`,
      contextOptions(context),
    )
    const detail = normalizeOrderDetail(value)
    if (!detail) invalidResponse('订单详情')
    return detail
  },
  async carriers(context: RequestContext): Promise<MerchantCarrier[]> {
    const value = await request<unknown>(
      'GET',
      '/mall4cloud_order/ua/logistics/carriers',
      contextOptions(context),
    )
    if (!Array.isArray(value) || !value.every(isCarrier)) invalidResponse('承运商列表')
    return value.filter((carrier) => carrier.enabled)
  },
  async deliver(
    body: ShipInput,
    idempotencyKey: string,
    context: RequestContext,
  ): Promise<MerchantOrderDetail> {
    const value = await request<unknown>('POST', '/mall4cloud_order/m/order/delivery', {
      ...contextOptions(context),
      data: body,
      expectedSession: context.sessionId,
      headers: { 'Idempotency-Key': idempotencyKey },
    })
    const detail = normalizeOrderDetail(value)
    if (!detail) invalidResponse('订单发货')
    return detail
  },
}

export const isMerchantV1 = {
  page: readPage,
  product: isProduct,
  legacyProduct,
  inventory: isInventory,
  inventoryLedger: isInventoryLedger,
  orderSummary: (value: unknown) => normalizeOrderSummary(value) !== null,
  orderDetail: (value: unknown) => normalizeOrderDetail(value) !== null,
  carrier: isCarrier,
  permissionSession: isPermissionSession,
}
