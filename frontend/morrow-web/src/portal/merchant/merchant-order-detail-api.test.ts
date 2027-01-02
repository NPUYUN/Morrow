import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError, request } from '../../api/client'
import {
  isAmbiguousMerchantNoteError,
  merchantOrderDetailApi,
  readMerchantLogisticsEvents,
} from './merchant-order-detail-api'

vi.mock('../../api/client', async () => {
  const actual = await vi.importActual<typeof import('../../api/client')>('../../api/client')
  return { ...actual, request: vi.fn() }
})

const note = {
  orderId: '9007199254740993',
  note: '仅商家可见',
  version: 3,
  updatedAt: '2026-12-31T14:00:00Z',
}

describe('merchant order detail API', () => {
  beforeEach(() => vi.mocked(request).mockReset())

  it('accepts a new note without a timestamp but rejects incomplete or stale save results', async () => {
    const session = { sessionId: 'shop-session' }
    const empty = { ...note, note: '', version: 0, updatedAt: null }
    vi.mocked(request)
      .mockResolvedValueOnce(empty)
      .mockResolvedValueOnce({ ...note, updatedAt: null })
      .mockResolvedValueOnce(note)
      .mockResolvedValueOnce({ ...note, version: 4 })
    await expect(merchantOrderDetailApi.read(note.orderId, session)).resolves.toEqual(empty)
    await expect(merchantOrderDetailApi.read(note.orderId, session)).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    })
    for (const content of [note.note, '不同内容']) {
      await expect(
        merchantOrderDetailApi.save(note.orderId, { version: 3, note: content }, session),
      ).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
    }
  })

  it('reads the private note by string id and binds the request to the current session', async () => {
    vi.mocked(request).mockResolvedValue(note)
    await expect(
      merchantOrderDetailApi.read(note.orderId, { sessionId: 'shop-session' }),
    ).resolves.toEqual(note)
    expect(request).toHaveBeenCalledWith(
      'GET',
      '/mall4cloud_order/m/order/9007199254740993/internal-note',
      { expectedSession: 'shop-session', signal: undefined },
    )
  })

  it('writes only the expected version and body without an idempotency header', async () => {
    vi.mocked(request).mockResolvedValue(note)
    await expect(
      merchantOrderDetailApi.save(
        note.orderId,
        { version: 2, note: '仅商家可见' },
        { sessionId: 'shop-session' },
      ),
    ).resolves.toEqual(note)
    expect(request).toHaveBeenCalledWith(
      'PUT',
      '/mall4cloud_order/m/order/9007199254740993/internal-note',
      {
        expectedSession: 'shop-session',
        signal: undefined,
        data: { version: 2, note: '仅商家可见' },
      },
    )
  })

  it('rejects invalid input and a response projected for a different order', async () => {
    await expect(
      merchantOrderDetailApi.save(note.orderId, { version: -1, note: 'x' }, { sessionId: 's' }),
    ).rejects.toMatchObject({ code: 'VALIDATION_FAILED' })
    vi.mocked(request).mockResolvedValue({ ...note, orderId: '9007199254740994' })
    await expect(
      merchantOrderDetailApi.read(note.orderId, { sessionId: 's' }),
    ).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    })
  })

  it('parses only complete UTC logistics events', () => {
    expect(
      readMerchantLogisticsEvents([
        { time: '2026-12-31T14:00:00Z', status: 'DELIVERED', description: '已收货', location: '' },
        { time: 'yesterday', status: 'CREATED', description: 'bad time', location: '' },
        null,
      ]),
    ).toEqual([
      { time: '2026-12-31T14:00:00Z', status: 'DELIVERED', description: '已收货', location: '' },
    ])
    expect(readMerchantLogisticsEvents({})).toEqual([])
  })

  it('keeps unknown writes recoverable but treats explicit rejections as definite', () => {
    expect(isAmbiguousMerchantNoteError(new ApiError('timeout'))).toBe(true)
    expect(
      isAmbiguousMerchantNoteError(
        new ApiError('denied', 'FORBIDDEN', 403, { operationState: 'REJECTED', retryable: false }),
      ),
    ).toBe(false)
  })
})
