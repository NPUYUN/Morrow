import { afterEach, expect, it, vi } from 'vitest'
import axios from 'axios'
const requestMock = vi.hoisted(() => vi.fn())
vi.mock('./client', () => ({ request: requestMock }))
vi.mock('axios', () => ({ default: { put: vi.fn() } }))

import {
  fileApi,
  fileOperationState,
  fileSizeLimit,
  recoverableUploads,
  refreshFileStatus,
  uploadFile,
} from './files'

afterEach(() => {
  requestMock.mockReset()
  vi.mocked(axios.put).mockReset()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

it('uses the frozen FILE-002 path, body, and stable idempotency header', async () => {
  await fileApi.complete('9401', 'a'.repeat(64), 'stable-complete-key-123')

  expect(requestMock).toHaveBeenCalledWith('POST', '/mall4cloud_biz/a/files/9401/complete', {
    data: { sha256: 'a'.repeat(64) },
    headers: { 'Idempotency-Key': 'stable-complete-key-123' },
  })
})

it('keeps the 50 MiB after-sale video contract and narrower scene-specific limits', () => {
  expect(fileSizeLimit('AFTERSALE', 'video/mp4')).toBe(50 * 1024 * 1024)
  expect(fileSizeLimit('AFTERSALE', 'image/jpeg')).toBe(10 * 1024 * 1024)
  expect(fileSizeLimit('AFTERSALE_INSPECTION', 'image/webp')).toBe(10 * 1024 * 1024)
  expect(fileSizeLimit('AFTERSALE_INSPECTION', 'video/mp4')).toBe(50 * 1024 * 1024)
  expect(fileSizeLimit('AVATAR', 'image/png')).toBe(1024 * 1024)
  expect(fileSizeLimit('INVOICE', 'image/png')).toBe(0)
})

it('binds a merchant inspection upload ticket to the aftersale context', async () => {
  const values = new Map<string, string>()
  vi.stubGlobal('sessionStorage', {
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => values.set(key, value),
    removeItem: (key: string) => values.delete(key),
  })
  vi.stubGlobal('window', { location: { origin: 'http://localhost' } })
  sessionStorage.setItem('morrow.accessToken', 'merchant-token')
  vi.mocked(axios.put).mockResolvedValue({} as never)
  vi.spyOn(fileApi, 'ticket').mockResolvedValue({
    fileId: '9412',
    uploadUrl: 'https://storage.example.test/inspection-put',
    method: 'PUT',
    headers: { 'Content-Type': 'image/jpeg' },
    expiresAt: new Date(Date.now() + 60_000).toISOString(),
    maxSize: 10 * 1024 * 1024,
  })
  vi.spyOn(fileApi, 'complete').mockResolvedValue({
    fileId: '9412',
    url: null,
    contentType: 'image/jpeg',
    size: 4,
    status: 'PROCESSING',
  })
  const file = new File([new Uint8Array([255, 216, 255, 217])], 'inspection.jpg', {
    type: 'image/jpeg',
  })

  const result = await uploadFile(file, 'AFTERSALE_INSPECTION', '9101')

  expect(result.status).toBe('PROCESSING')
  expect(fileApi.ticket).toHaveBeenCalledWith(
    expect.objectContaining({ scene: 'AFTERSALE_INSPECTION', contextId: '9101' }),
  )
  expect(axios.put).toHaveBeenCalledTimes(1)
  const [, , storageRequest] = vi.mocked(axios.put).mock.calls[0]
  expect(storageRequest?.withCredentials).toBe(false)
  expect(Object.keys(storageRequest?.headers || {})).not.toContain('Authorization')
})

it('preserves PROCESSING recovery state from the public API error envelope', () => {
  expect(fileOperationState({ details: { operationState: 'PROCESSING' } })).toBe('PROCESSING')
})

it('recovers an uncertain completion with the same file id and completion key', async () => {
  const values = new Map<string, string>()
  vi.stubGlobal('sessionStorage', {
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => values.set(key, value),
    removeItem: (key: string) => values.delete(key),
  })
  vi.stubGlobal('window', { location: { origin: 'http://localhost' } })
  sessionStorage.setItem('morrow.accessToken', 'test-account')
  vi.mocked(axios.put).mockResolvedValue({} as never)
  vi.spyOn(fileApi, 'ticket').mockResolvedValue({
    fileId: '9401',
    uploadUrl: 'https://storage.example.test/signed-put',
    method: 'PUT',
    headers: { 'Content-Type': 'image/png' },
    expiresAt: new Date(Date.now() + 60_000).toISOString(),
    maxSize: 10 * 1024 * 1024,
  })
  vi.spyOn(fileApi, 'get').mockResolvedValue({
    fileId: '9401',
    url: null,
    contentType: 'image/png',
    size: 4,
    status: 'UPLOADING',
  })
  const complete = vi.spyOn(fileApi, 'complete')
  complete.mockRejectedValueOnce(new Error('response lost'))
  complete.mockResolvedValueOnce({
    fileId: '9401',
    url: null,
    contentType: 'image/png',
    size: 4,
    status: 'PROCESSING',
  })
  const file = new File([new Uint8Array([137, 80, 78, 71])], 'proof.png', { type: 'image/png' })

  await expect(uploadFile(file, 'REVIEW')).rejects.toThrow('response lost')
  const recovered = await uploadFile(file, 'REVIEW')

  expect(recovered.status).toBe('PROCESSING')
  expect(fileApi.ticket).toHaveBeenCalledTimes(1)
  expect(complete).toHaveBeenCalledTimes(2)
  expect(complete.mock.calls[1]).toEqual(complete.mock.calls[0])
  expect(axios.put).toHaveBeenCalledTimes(1)
  const [, , storageRequest] = vi.mocked(axios.put).mock.calls[0]
  expect(storageRequest?.withCredentials).toBe(false)
  expect(storageRequest?.headers).toEqual({ 'Content-Type': 'image/png' })
  expect(
    Object.keys(storageRequest?.headers || {}).some((key) => /authorization|cookie/i.test(key)),
  ).toBe(false)
})

it('restores PROCESSING by route context and refreshes the original file id without replaying PUT or FILE-002', async () => {
  const values = new Map<string, string>()
  vi.stubGlobal('sessionStorage', {
    get length() {
      return values.size
    },
    key: (index: number) => Array.from(values.keys())[index] ?? null,
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => values.set(key, value),
    removeItem: (key: string) => values.delete(key),
  })
  vi.stubGlobal('window', { location: { origin: 'http://localhost' } })
  sessionStorage.setItem('morrow.accessToken', 'account-one')
  vi.mocked(axios.put).mockResolvedValue({} as never)
  vi.spyOn(fileApi, 'ticket').mockResolvedValue({
    fileId: '9410',
    uploadUrl: 'https://storage.example.test/signed-put',
    method: 'PUT',
    headers: { 'Content-Type': 'image/png' },
    expiresAt: new Date(Date.now() + 60_000).toISOString(),
    maxSize: 10 * 1024 * 1024,
  })
  vi.spyOn(fileApi, 'complete').mockResolvedValue({
    fileId: '9410',
    url: null,
    contentType: 'image/png',
    size: 4,
    status: 'PROCESSING',
  })
  vi.spyOn(fileApi, 'get').mockResolvedValue({
    fileId: '9410',
    url: 'http://127.0.0.1:9000/public/ready',
    contentType: 'image/png',
    size: 4,
    status: 'READY',
  })
  const file = new File([new Uint8Array([137, 80, 78, 71])], 'review.png', { type: 'image/png' })

  const initial = await uploadFile(file, 'REVIEW', 'review-main:order-1:item-2')
  const recovered = await recoverableUploads('REVIEW', 'review-main:order-1:item-2')
  const ready = await refreshFileStatus(recovered[0].fileId)

  expect(initial.status).toBe('PROCESSING')
  expect(recovered).toEqual([{ fileId: '9410', name: 'review.png', status: 'PROCESSING' }])
  expect(ready.status).toBe('READY')
  expect(fileApi.ticket).toHaveBeenCalledTimes(1)
  expect(fileApi.complete).toHaveBeenCalledTimes(1)
  expect(axios.put).toHaveBeenCalledTimes(1)
  expect(fileApi.get).toHaveBeenCalledTimes(1)
  expect(fileApi.get).toHaveBeenCalledWith('9410')
})

it('does not recover another account upload after the session changes', async () => {
  const values = new Map<string, string>()
  vi.stubGlobal('sessionStorage', {
    get length() {
      return values.size
    },
    key: (index: number) => Array.from(values.keys())[index] ?? null,
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => values.set(key, value),
    removeItem: (key: string) => values.delete(key),
  })
  vi.stubGlobal('window', { location: { origin: 'http://localhost' } })
  sessionStorage.setItem('morrow.accessToken', 'account-one')
  vi.mocked(axios.put).mockResolvedValue({} as never)
  vi.spyOn(fileApi, 'ticket').mockResolvedValue({
    fileId: '9411',
    uploadUrl: 'https://storage.example.test/signed-put',
    method: 'PUT',
    headers: { 'Content-Type': 'image/png' },
    expiresAt: new Date(Date.now() + 60_000).toISOString(),
    maxSize: 10 * 1024 * 1024,
  })
  vi.spyOn(fileApi, 'complete').mockResolvedValue({
    fileId: '9411',
    url: null,
    contentType: 'image/png',
    size: 4,
    status: 'PROCESSING',
  })
  const file = new File([new Uint8Array([137, 80, 78, 71])], 'review.png', { type: 'image/png' })
  await uploadFile(file, 'REVIEW', 'review-main:order-1:item-2')
  sessionStorage.setItem('morrow.accessToken', 'account-two')

  expect(await recoverableUploads('REVIEW', 'review-main:order-1:item-2')).toEqual([])
})
