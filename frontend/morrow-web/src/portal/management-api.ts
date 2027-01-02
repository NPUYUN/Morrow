import { ApiError, request } from '../api/client'
import { validDecimalId } from '../lib/decimal-id'
import { isZeroSettlementId } from './management/projection-ids'

export type AdminSite = 'merchant' | 'platform'
export type AftersaleStatus =
  | 'PENDING_REVIEW'
  | 'WAIT_RETURN'
  | 'RETURNING'
  | 'WAIT_INSPECTION'
  | 'REFUNDING'
  | 'COMPLETED'
  | 'REJECTED'
  | 'PLATFORM_PENDING'
  | 'CLOSED'
export type ReviewStatus = 'PENDING' | 'APPROVED' | 'REJECTED'
export type RefundStatus = 'PENDING' | 'PROCESSING' | 'SUCCEEDED' | 'FAILED' | 'UNKNOWN'
export type MarketingCompensationStatus = 'NOT_REQUIRED' | 'PENDING' | 'UNKNOWN' | 'COMPLETED'

export interface ManagementContext {
  sessionId: string
  signal?: AbortSignal
}

export interface PermissionSession {
  sysType: 1 | 2
  tenantId: string
  employeeId: string
  roleIds: string[]
  permissions: string[]
  permissionVersion: number
}

export interface ManagementPage<T> {
  list: T[]
  total: number
  pages: number
  pageNum: number
  pageSize: number
}

export interface AfterSaleLine {
  orderItemId: string
  quantity: number
  refundGoodsFee: number
}

export interface AfterSaleEvidence {
  fileId: string
  url: string | null
  thumbnailUrl: string | null
  contentType: string
  size: number
  status: 'UPLOADING' | 'PROCESSING' | 'READY' | 'REJECTED'
  expiresAt: string | null
}

export interface ReturnAddressSnapshot {
  addrId: string
  version: number
  consignee: string
  mobile: string
  provinceId: string | null
  cityId: string | null
  areaId: string | null
  province: string
  city: string
  area: string
  addr: string
  isDefault: number
  postCode: string
  unavailableReason: string | null
}

export interface Aftersale {
  aftersaleId: string
  orderId: string
  shopId: string
  status: AftersaleStatus
  type: 'REFUND_ONLY' | 'RETURN_REFUND'
  items: AfterSaleLine[]
  refundGoodsFee: number
  refundFreightFee: number
  refundTotalFee: number
  reasonCode: string
  description: string
  evidence: AfterSaleEvidence[]
  inspectionEvidence: AfterSaleEvidence[]
  createdAt: string
  reviewDeadline: string | null
  returnAddress: ReturnAddressSnapshot | null
  returnInfo: {
    method: string | null
    carrierCode: string | null
    trackingNumber: string | null
    pickupAppointmentId: string | null
  } | null
  timeline: Array<{ time: string; code: string; title: string; content: string; actorType: string }>
  refundId: string | null
  availableActions: string[]
  rejectionReason: string | null
  version: number
}

export interface ReturnAddress {
  addrId: string | null
  version: number
  consignee: string
  mobile: string
  provinceId: string
  cityId: string
  areaId: string
  province: string
  city: string
  area: string
  addr: string
  isDefault: 0 | 1
  postCode: string
}

export interface ReturnAddressWrite extends Omit<ReturnAddress, 'addrId'> {}

export interface ReviewMine {
  reviewId: string
  spuId: string
  nickname: string
  avatarUrl: string | null
  rating: number
  content: string
  images: string[]
  createdAt: string
  merchantReply: string | null
  appendContent: string | null
  likeCount: number
  liked: boolean
  orderItemId: string
  status: ReviewStatus
  rejectionReason: string | null
  rewardEligible: boolean
  rewardGranted: boolean
  canAppend: boolean
  appendDeadline: string | null
  version: number
  appendImages: string[]
  appendCreatedAt: string | null
  anonymous: boolean
}

export interface RefundProjection {
  refundId: string
  aftersaleId: string | null
  orderId: string
  amountFee: number
  currency: 'CNY'
  channel: 'ALIPAY' | 'WECHAT' | 'PAYPAL' | 'BALANCE'
  status: RefundStatus
  refundedPoints: number | null
  reversedRewardPoints: number | null
  returnedCouponIds: string[] | null
  marketingCompensationStatus?: MarketingCompensationStatus
  createdAt: string
  completedAt: string | null
  failureReason: string | null
  version: number
}

export interface AftersaleQuery {
  pageNum: number
  pageSize: 10 | 20 | 50
  keyword?: string
  status?: AftersaleStatus
}

export interface ReviewQuery {
  pageNum: number
  pageSize: 10 | 20 | 50
  keyword?: string
  status?: ReviewStatus
  replied?: boolean
}

const statuses: AftersaleStatus[] = [
  'PENDING_REVIEW',
  'WAIT_RETURN',
  'RETURNING',
  'WAIT_INSPECTION',
  'REFUNDING',
  'COMPLETED',
  'REJECTED',
  'PLATFORM_PENDING',
  'CLOSED',
]
const reviewStatuses: ReviewStatus[] = ['PENDING', 'APPROVED', 'REJECTED']
const refundStatuses: RefundStatus[] = ['PENDING', 'PROCESSING', 'SUCCEEDED', 'FAILED', 'UNKNOWN']

function invalid(label: string): never {
  throw new ApiError(`${label}返回的数据不符合当前接口契约。`, 'INVALID_RESPONSE', 502, {
    operationState: 'UNKNOWN',
    retryable: true,
  })
}

function record(value: unknown, label: string): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return invalid(label)
  return value as Record<string, unknown>
}

function id(value: unknown, label = 'ID'): string {
  const text =
    typeof value === 'string'
      ? value
      : typeof value === 'number' && Number.isSafeInteger(value)
        ? String(value)
        : ''
  if (!validDecimalId(text)) return invalid(label)
  return text
}

function parseRefundId(value: unknown, label = '退款ID'): string {
  if (isZeroSettlementId(value)) return value
  return id(value, label)
}

function text(value: unknown, label: string): string {
  if (typeof value !== 'string') return invalid(label)
  return value
}

function nullableText(value: unknown, label: string): string | null {
  return value === null || value === undefined ? null : text(value, label)
}

function integer(value: unknown, label: string, minimum = 0): number {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < minimum)
    return invalid(label)
  return value
}

function timestamp(value: unknown, label: string, nullable = false): string | null {
  if ((value === null || value === undefined) && nullable) return null
  if (
    typeof value !== 'string' ||
    !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?(?:Z|[+-]\d{2}:?\d{2})$/.test(value) ||
    Number.isNaN(Date.parse(value))
  )
    return invalid(label)
  return new Date(value).toISOString()
}

function url(value: unknown, label: string, nullable = false): string | null {
  if ((value === null || value === undefined) && nullable) return null
  if (typeof value !== 'string' || value.length > 2048) return invalid(label)
  try {
    const parsed = new URL(value)
    if (!['https:', 'http:'].includes(parsed.protocol) || parsed.username || parsed.password)
      return invalid(label)
  } catch {
    return invalid(label)
  }
  return value
}

function parseAddress(value: unknown, label: string): ReturnAddressSnapshot {
  const row = record(value, label)
  const provinceId = row.provinceId == null ? null : id(row.provinceId, `${label}.provinceId`)
  const cityId = row.cityId == null ? null : id(row.cityId, `${label}.cityId`)
  const areaId = row.areaId == null ? null : id(row.areaId, `${label}.areaId`)
  if (row.isDefault !== 0 && row.isDefault !== 1) return invalid(label)
  return {
    addrId: id(row.addrId, `${label}.addrId`),
    version: integer(row.version, `${label}.version`, 1),
    consignee: text(row.consignee, `${label}.consignee`),
    mobile: text(row.mobile, `${label}.mobile`),
    provinceId,
    cityId,
    areaId,
    province: text(row.province, `${label}.province`),
    city: text(row.city, `${label}.city`),
    area: text(row.area, `${label}.area`),
    addr: text(row.addr, `${label}.addr`),
    isDefault: row.isDefault,
    postCode: text(row.postCode, `${label}.postCode`),
    unavailableReason: nullableText(row.unavailableReason, `${label}.unavailableReason`),
  }
}

function parseEvidence(value: unknown): AfterSaleEvidence {
  const row = record(value, '售后附件')
  const status = text(row.status, '售后附件状态') as AfterSaleEvidence['status']
  if (!['UPLOADING', 'PROCESSING', 'READY', 'REJECTED'].includes(status))
    return invalid('售后附件状态')
  const ready = status === 'READY'
  return {
    fileId: id(row.fileId, '售后附件文件ID'),
    // Private links are returned only by authorized detail projections. Never render a URL for a non-READY file.
    url: ready ? url(row.url, '售后附件地址', true) : null,
    thumbnailUrl: ready ? url(row.thumbnailUrl, '售后附件缩略图', true) : null,
    contentType: text(row.contentType, '售后附件MIME'),
    size: integer(row.size, '售后附件大小', 1),
    status,
    expiresAt: timestamp(row.expiresAt, '售后附件链接期限', true),
  }
}

function parseAftersale(value: unknown): Aftersale {
  const row = record(value, '售后详情')
  if (!statuses.includes(row.status as AftersaleStatus)) return invalid('售后状态')
  if (!['REFUND_ONLY', 'RETURN_REFUND'].includes(String(row.type))) return invalid('售后类型')
  if (
    !Array.isArray(row.items) ||
    row.items.length < 1 ||
    !Array.isArray(row.evidence) ||
    !Array.isArray(row.timeline)
  )
    return invalid('售后详情')
  let returnAddress: ReturnAddressSnapshot | null = null
  if (row.returnAddress !== null && row.returnAddress !== undefined) {
    returnAddress = parseAddress(row.returnAddress, '退货地址快照')
  }
  let returnInfo: Aftersale['returnInfo'] = null
  if (row.returnInfo !== null && row.returnInfo !== undefined) {
    const info = record(row.returnInfo, '寄回信息')
    returnInfo = {
      method: nullableText(info.method, '寄回方式'),
      carrierCode: nullableText(info.carrierCode, '承运商代码'),
      trackingNumber: nullableText(info.trackingNumber, '运单号'),
      pickupAppointmentId: nullableText(info.pickupAppointmentId, '预约取件ID'),
    }
  }
  return {
    aftersaleId: id(row.aftersaleId, '售后ID'),
    orderId: id(row.orderId, '订单ID'),
    shopId: id(row.shopId, '店铺ID'),
    status: row.status as AftersaleStatus,
    type: row.type as Aftersale['type'],
    items: row.items.map((item) => {
      const line = record(item, '售后明细')
      return {
        orderItemId: id(line.orderItemId, '订单明细ID'),
        quantity: integer(line.quantity, '售后数量', 1),
        refundGoodsFee: integer(line.refundGoodsFee, '商品退款金额'),
      }
    }),
    refundGoodsFee: integer(row.refundGoodsFee, '商品退款金额'),
    refundFreightFee: integer(row.refundFreightFee, '运费退款金额'),
    refundTotalFee: integer(row.refundTotalFee, '退款总额'),
    reasonCode: text(row.reasonCode, '售后原因代码'),
    description: text(row.description, '售后说明'),
    evidence: row.evidence.map(parseEvidence),
    // Older server projections may omit the field until the inspection-evidence adapter deploys.
    inspectionEvidence:
      row.inspectionEvidence == null
        ? []
        : Array.isArray(row.inspectionEvidence)
          ? row.inspectionEvidence.map(parseEvidence)
          : invalid('验货附件'),
    createdAt: timestamp(row.createdAt, '售后创建时间')!,
    reviewDeadline: timestamp(row.reviewDeadline, '审核截止时间', true),
    returnAddress,
    returnInfo,
    timeline: row.timeline.map((event) => {
      const item = record(event, '售后进度')
      return {
        time: timestamp(item.time, '售后进度时间')!,
        code: text(item.code, '售后进度代码'),
        title: text(item.title, '售后进度标题'),
        content: text(item.content, '售后进度内容'),
        actorType: text(item.actorType, '售后操作方'),
      }
    }),
    refundId:
      row.refundId === null || row.refundId === undefined ? null : parseRefundId(row.refundId),
    availableActions:
      Array.isArray(row.availableActions) &&
      row.availableActions.every((x) => typeof x === 'string')
        ? row.availableActions
        : invalid('可用动作'),
    rejectionReason: nullableText(row.rejectionReason, '驳回原因'),
    version: integer(row.version, '售后版本', 1),
  }
}

function parseReview(value: unknown): ReviewMine {
  const row = record(value, '评价详情')
  if (!reviewStatuses.includes(row.status as ReviewStatus)) return invalid('评价状态')
  if (!Array.isArray(row.images) || !Array.isArray(row.appendImages)) return invalid('评价图片')
  return {
    reviewId: id(row.reviewId, '评价ID'),
    spuId: id(row.spuId, '商品ID'),
    nickname: text(row.nickname, '评价昵称'),
    avatarUrl: url(row.avatarUrl, '评价头像', true),
    rating: integer(row.rating, '评分', 1),
    content: text(row.content, '评价内容'),
    images: row.images.map((image) => url(image, '评价图片')!),
    createdAt: timestamp(row.createdAt, '评价时间')!,
    merchantReply: nullableText(row.merchantReply, '商家回复'),
    appendContent: nullableText(row.appendContent, '追评内容'),
    likeCount: integer(row.likeCount, '点赞数'),
    liked: typeof row.liked === 'boolean' ? row.liked : invalid('评价点赞状态'),
    orderItemId: id(row.orderItemId, '订单明细ID'),
    status: row.status as ReviewStatus,
    rejectionReason: nullableText(row.rejectionReason, '驳回原因'),
    rewardEligible:
      typeof row.rewardEligible === 'boolean' ? row.rewardEligible : invalid('奖励资格'),
    rewardGranted: typeof row.rewardGranted === 'boolean' ? row.rewardGranted : invalid('奖励结果'),
    canAppend: typeof row.canAppend === 'boolean' ? row.canAppend : invalid('追评资格'),
    appendDeadline: timestamp(row.appendDeadline, '追评截止时间', true),
    version: integer(row.version, '评价版本', 1),
    appendImages: row.appendImages.map((image) => url(image, '追评图片')!),
    appendCreatedAt: timestamp(row.appendCreatedAt, '追评时间', true),
    anonymous: typeof row.anonymous === 'boolean' ? row.anonymous : invalid('匿名状态'),
  }
}

function parsePage<T>(
  value: unknown,
  parseItem: (value: unknown) => T,
  label: string,
): ManagementPage<T> {
  const row = record(value, label)
  if (!Array.isArray(row.list)) return invalid(label)
  const total = integer(row.total, `${label}总数`)
  const pages = integer(row.pages, `${label}页数`)
  const pageNum = integer(row.pageNum, `${label}当前页`, 1)
  const pageSize = integer(row.pageSize, `${label}每页数`, 1)
  if (pages !== (total === 0 ? 0 : Math.ceil(total / pageSize)) || row.list.length > pageSize)
    return invalid(label)
  return { list: row.list.map(parseItem), total, pages, pageNum, pageSize }
}

function parsePermissionSession(value: unknown, expected: AdminSite): PermissionSession {
  const row = record(value, '权限会话')
  const expectedSysType = expected === 'merchant' ? 1 : 2
  if (
    row.sysType !== expectedSysType ||
    typeof row.tenantId !== 'string' ||
    typeof row.employeeId !== 'string' ||
    !/^[1-9]\d{0,18}$/.test(row.employeeId) ||
    !Array.isArray(row.roleIds) ||
    !row.roleIds.every((roleId) => typeof roleId === 'string' && /^[1-9]\d{0,18}$/.test(roleId)) ||
    !Array.isArray(row.permissions) ||
    !row.permissions.every((permission) => typeof permission === 'string')
  )
    return invalid('权限会话身份')
  if (expected === 'merchant' && !/^[1-9]\d{0,18}$/.test(row.tenantId)) return invalid('商家租户')
  if (expected === 'platform' && row.tenantId !== '0') return invalid('平台租户')
  return {
    sysType: expectedSysType,
    tenantId: row.tenantId,
    employeeId: row.employeeId,
    roleIds: row.roleIds as string[],
    permissions: row.permissions as string[],
    permissionVersion: integer(row.permissionVersion, '权限版本', 1),
  }
}

function contextOptions(context: ManagementContext) {
  return { signal: context.signal, expectedSession: context.sessionId }
}

function writeOptions(context: ManagementContext, body: unknown, key: string) {
  return {
    ...contextOptions(context),
    data: body,
    expectedSession: context.sessionId,
    headers: { 'Idempotency-Key': key },
  }
}

function parseReturnAddress(value: unknown): ReturnAddress | null {
  if (value === null || value === undefined) return null
  const row = record(value, '店铺退货地址')
  if (row.isDefault !== 0 && row.isDefault !== 1) return invalid('店铺退货地址')
  return {
    addrId: row.addrId == null ? null : id(row.addrId, '退货地址ID'),
    version: integer(row.version, '退货地址版本', 0),
    consignee: text(row.consignee, '收件人'),
    mobile: text(row.mobile, '联系电话'),
    provinceId: id(row.provinceId, '省份ID'),
    cityId: id(row.cityId, '城市ID'),
    areaId: id(row.areaId, '区县ID'),
    province: text(row.province, '省份'),
    city: text(row.city, '城市'),
    area: text(row.area, '区县'),
    addr: text(row.addr, '详细地址'),
    isDefault: row.isDefault,
    postCode: text(row.postCode, '邮编'),
  }
}

function parseRefund(value: unknown): RefundProjection {
  const row = record(value, '退款结果')
  if (!refundStatuses.includes(row.status as RefundStatus)) return invalid('退款状态')
  if (!['ALIPAY', 'WECHAT', 'PAYPAL', 'BALANCE'].includes(String(row.channel)))
    return invalid('退款渠道')
  if (row.currency !== 'CNY') return invalid('退款金额信息')
  const marketingStatus = row.marketingCompensationStatus
  if (
    marketingStatus !== undefined &&
    (typeof marketingStatus !== 'string' ||
      !['NOT_REQUIRED', 'PENDING', 'UNKNOWN', 'COMPLETED'].includes(marketingStatus))
  )
    return invalid('退款权益补偿状态')
  const marketingPending = marketingStatus === 'PENDING' || marketingStatus === 'UNKNOWN'
  const refundedPoints =
    marketingPending && row.refundedPoints === null ? null : integer(row.refundedPoints, '返还积分')
  const reversedRewardPoints =
    marketingPending && row.reversedRewardPoints === null
      ? null
      : integer(row.reversedRewardPoints, '撤销奖励积分')
  const returnedCouponIds =
    marketingPending && row.returnedCouponIds === null
      ? null
      : Array.isArray(row.returnedCouponIds)
        ? row.returnedCouponIds.map((coupon) => id(coupon, '返还券ID'))
        : invalid('返还券信息')
  return {
    refundId: parseRefundId(row.refundId),
    aftersaleId: row.aftersaleId == null ? null : id(row.aftersaleId, '售后ID'),
    orderId: id(row.orderId, '订单ID'),
    amountFee: integer(row.amountFee, '退款金额'),
    currency: 'CNY',
    channel: row.channel as RefundProjection['channel'],
    status: row.status as RefundStatus,
    refundedPoints,
    reversedRewardPoints,
    returnedCouponIds,
    ...(marketingStatus === undefined
      ? {}
      : { marketingCompensationStatus: marketingStatus as MarketingCompensationStatus }),
    createdAt: timestamp(row.createdAt, '退款创建时间')!,
    completedAt: timestamp(row.completedAt, '退款完成时间', true),
    failureReason: nullableText(row.failureReason, '退款失败原因'),
    version: integer(row.version, '退款版本', 1),
  }
}

export const managementApi = {
  async permissions(site: AdminSite, context: ManagementContext): Promise<PermissionSession> {
    const value = await request<unknown>('GET', '/mall4cloud_rbac/session', contextOptions(context))
    return parsePermissionSession(value, site)
  },
  async aftersalePage(query: AftersaleQuery, context: ManagementContext) {
    const value = await request<unknown>('GET', '/mall4cloud_order/m/aftersales/page', {
      ...contextOptions(context),
      params: query,
    })
    return parsePage(value, parseAftersale, '商家售后列表')
  },
  async aftersale(aftersaleId: string, context: ManagementContext) {
    id(aftersaleId, '售后ID')
    return parseAftersale(
      await request<unknown>(
        'GET',
        `/mall4cloud_order/m/aftersales/${encodeURIComponent(aftersaleId)}`,
        contextOptions(context),
      ),
    )
  },
  async reviewAftersale(
    aftersaleId: string,
    body: { version: number; decision: 'APPROVE' | 'REJECT'; reason: string },
    idempotencyKey: string,
    context: ManagementContext,
  ) {
    return parseAftersale(
      await request<unknown>(
        'POST',
        `/mall4cloud_order/m/aftersales/${encodeURIComponent(id(aftersaleId))}/review`,
        writeOptions(context, body, idempotencyKey),
      ),
    )
  },
  async inspectAftersale(
    aftersaleId: string,
    body: {
      received: boolean
      resellable: boolean
      receivedQuantities: Array<{
        orderItemId: string
        quantity: number
        resellableQuantity: number
      }>
      evidenceFileIds: string[]
      remark: string
      version: number
    },
    idempotencyKey: string,
    context: ManagementContext,
  ) {
    return parseAftersale(
      await request<unknown>(
        'POST',
        `/mall4cloud_order/m/aftersales/${encodeURIComponent(id(aftersaleId))}/inspect`,
        writeOptions(context, body, idempotencyKey),
      ),
    )
  },
  async returnAddress(context: ManagementContext): Promise<ReturnAddress | null> {
    return parseReturnAddress(
      await request<unknown>(
        'GET',
        '/mall4cloud_multishop/m/return-address',
        contextOptions(context),
      ),
    )
  },
  async saveReturnAddress(
    body: ReturnAddressWrite,
    context: ManagementContext,
  ): Promise<ReturnAddress> {
    const value = parseReturnAddress(
      await request<unknown>('PUT', '/mall4cloud_multishop/m/return-address', {
        ...contextOptions(context),
        data: body,
      }),
    )
    if (!value || !value.addrId) return invalid('保存后的店铺退货地址')
    return value
  },
  async merchantReviewPage(query: ReviewQuery, context: ManagementContext) {
    const value = await request<unknown>('GET', '/mall4cloud_product/m/reviews/page', {
      ...contextOptions(context),
      params: query,
    })
    return parsePage(value, parseReview, '商家评价列表')
  },
  async merchantReview(reviewId: string, context: ManagementContext) {
    return parseReview(
      await request<unknown>(
        'GET',
        `/mall4cloud_product/m/reviews/${encodeURIComponent(id(reviewId, '评价ID'))}`,
        contextOptions(context),
      ),
    )
  },
  async replyReview(
    reviewId: string,
    body: { reply: string; version: number },
    idempotencyKey: string,
    context: ManagementContext,
  ) {
    return parseReview(
      await request<unknown>(
        'POST',
        `/mall4cloud_product/m/reviews/${encodeURIComponent(id(reviewId, '评价ID'))}/reply`,
        writeOptions(context, body, idempotencyKey),
      ),
    )
  },
  async platformReviewPage(query: ReviewQuery, context: ManagementContext) {
    const value = await request<unknown>('GET', '/mall4cloud_product/p/reviews/page', {
      ...contextOptions(context),
      params: query,
    })
    return parsePage(value, parseReview, '平台评价审核列表')
  },
  async platformReview(reviewId: string, context: ManagementContext) {
    return parseReview(
      await request<unknown>(
        'GET',
        `/mall4cloud_product/p/reviews/${encodeURIComponent(id(reviewId, '评价ID'))}`,
        contextOptions(context),
      ),
    )
  },
  async auditReview(
    reviewId: string,
    body: { version: number; decision: 'APPROVE' | 'REJECT'; reason: string },
    idempotencyKey: string,
    context: ManagementContext,
  ) {
    return parseReview(
      await request<unknown>(
        'POST',
        `/mall4cloud_product/p/reviews/${encodeURIComponent(id(reviewId, '评价ID'))}/review`,
        writeOptions(context, body, idempotencyKey),
      ),
    )
  },
  async retryRefund(
    refundId: string,
    version: number,
    idempotencyKey: string,
    context: ManagementContext,
  ) {
    const normalizedRefundId = parseRefundId(refundId)
    if (normalizedRefundId.startsWith('zero-')) return invalid('零金额结算退款单')
    const value = await request<unknown>(
      'POST',
      `/mall4cloud_payment/m/refunds/${encodeURIComponent(normalizedRefundId)}/retry`,
      writeOptions(context, { version }, idempotencyKey),
    )
    const result = parseRefund(value)
    if (result.refundId !== refundId) return invalid('退款重试记录')
    return result
  },
  async merchantRefund(refundId: string, context: ManagementContext) {
    const normalizedRefundId = parseRefundId(refundId)
    if (normalizedRefundId.startsWith('zero-')) return invalid('零金额结算退款单')
    const value = await request<unknown>(
      'GET',
      `/mall4cloud_payment/m/refunds/${encodeURIComponent(normalizedRefundId)}`,
      contextOptions(context),
    )
    const result = parseRefund(value)
    if (result.refundId !== refundId) return invalid('退款查询记录')
    return result
  },
  parseAftersale,
  parseReview,
  parsePage,
  parsePermissionSession,
  parseReturnAddress,
  parseRefund,
}
