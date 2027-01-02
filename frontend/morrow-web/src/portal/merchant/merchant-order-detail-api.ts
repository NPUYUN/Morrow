import { ApiError, request } from '../../api/client'

export interface MerchantOrderInternalNote {
  orderId: string
  note: string
  version: number
  updatedAt: string | null
}

export interface MerchantOrderInternalNoteInput {
  version: number
  note: string
}

export interface MerchantOrderDetailRequestContext {
  sessionId: string
  signal?: AbortSignal
}

export interface MerchantLogisticsEvent {
  time: string
  status: string
  description: string
  location: string
}

const isPlainRecord = (value: unknown): value is Record<string, unknown> =>
  typeof value === 'object' && value !== null && !Array.isArray(value)

const validOrderId = (value: unknown): value is string =>
  typeof value === 'string' && /^[1-9][0-9]{0,18}$/.test(value)

const validUtcTime = (value: unknown): value is string =>
  typeof value === 'string' && value.endsWith('Z') && Number.isFinite(Date.parse(value))

function readNote(value: unknown, expectedOrderId: string): MerchantOrderInternalNote {
  if (
    !isPlainRecord(value) ||
    !validOrderId(value.orderId) ||
    value.orderId !== expectedOrderId ||
    typeof value.note !== 'string' ||
    [...value.note].length > 1000 ||
    typeof value.version !== 'number' ||
    !Number.isSafeInteger(value.version) ||
    value.version < 0 ||
    value.version > 2_147_483_647 ||
    (value.version === 0
      ? value.note !== '' || value.updatedAt !== null
      : !validUtcTime(value.updatedAt))
  ) {
    throw new ApiError('订单内部备注响应无效。', 'INVALID_RESPONSE', 502)
  }
  return {
    orderId: value.orderId,
    note: value.note,
    version: Number(value.version),
    updatedAt: value.updatedAt as string | null,
  }
}

export function readMerchantLogisticsEvents(value: unknown): MerchantLogisticsEvent[] {
  if (!Array.isArray(value)) return []
  return value.flatMap((event): MerchantLogisticsEvent[] => {
    if (
      !isPlainRecord(event) ||
      !validUtcTime(event.time) ||
      typeof event.status !== 'string' ||
      typeof event.description !== 'string' ||
      typeof event.location !== 'string'
    )
      return []
    return [
      {
        time: event.time,
        status: event.status,
        description: event.description,
        location: event.location,
      },
    ]
  })
}

function validateInput(orderId: string, input: MerchantOrderInternalNoteInput) {
  if (
    !validOrderId(orderId) ||
    !Number.isSafeInteger(input.version) ||
    input.version < 0 ||
    typeof input.note !== 'string' ||
    [...input.note].length > 1000 ||
    input.note.includes('\u0000')
  ) {
    throw new ApiError('内部备注内容或版本无效。', 'VALIDATION_FAILED', 422, {
      operationState: 'REJECTED',
      retryable: false,
    })
  }
}

const endpoint = (orderId: string) => `/mall4cloud_order/m/order/${orderId}/internal-note`
const options = (context: MerchantOrderDetailRequestContext) => ({
  expectedSession: context.sessionId,
  signal: context.signal,
})

export const merchantOrderDetailApi = {
  async read(orderId: string, context: MerchantOrderDetailRequestContext) {
    if (!validOrderId(orderId)) throw new ApiError('订单编号无效。', 'VALIDATION_FAILED', 422)
    return readNote(await request<unknown>('GET', endpoint(orderId), options(context)), orderId)
  },

  async save(
    orderId: string,
    input: MerchantOrderInternalNoteInput,
    context: MerchantOrderDetailRequestContext,
  ) {
    validateInput(orderId, input)
    const saved = readNote(
      await request<unknown>('PUT', endpoint(orderId), {
        ...options(context),
        data: { version: input.version, note: input.note },
      }),
      orderId,
    )
    if (saved.version !== input.version + 1 || saved.note !== input.note)
      throw new ApiError('返回的备注与请求不符，请查询保存结果。', 'INVALID_RESPONSE', 502)
    return saved
  },
}

export function isAmbiguousMerchantNoteError(error: unknown) {
  return !(error instanceof ApiError) || error.details.operationState !== 'REJECTED'
}
