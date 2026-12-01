import axios from 'axios'
import { request, type ApiError } from './client'
import { siteStorageKey, tokenKey } from '../lib/site'

export type FileScene =
  'AVATAR' | 'PRODUCT' | 'REVIEW' | 'AFTERSALE' | 'SHOP_QUALIFICATION' | 'SHOP_BANNER' | 'INVOICE'
export type FileStatus = 'UPLOADING' | 'PROCESSING' | 'READY' | 'REJECTED'
export interface FileInfo {
  fileId: string
  url: string | null
  thumbnailUrl?: string | null
  contentType: string
  size: number
  status: FileStatus
  expiresAt?: string | null
}
export type UploadedFile = FileInfo

export interface UploadTicket {
  fileId: string
  uploadUrl: string
  method: 'PUT'
  headers: Record<string, string>
  expiresAt: string
  maxSize: number
}
export interface FileCreateInput {
  scene: FileScene
  fileName: string
  contentType: string
  size: number
  sha256: string
}
interface UploadIntent {
  fingerprint: string
  tokenDigest: string
  ticket: UploadTicket
  completeKey: string
  completeAttempted: boolean
}

const base = '/mall4cloud_biz/a/files'
const intentKey = (fingerprint: string) => siteStorageKey(`files.upload.${fingerprint}`)
const bytesToHex = (value: ArrayBuffer) =>
  Array.from(new Uint8Array(value), (byte) => byte.toString(16).padStart(2, '0')).join('')
const sha256 = async (value: ArrayBuffer | string) =>
  bytesToHex(
    await crypto.subtle.digest(
      'SHA-256',
      typeof value === 'string' ? new TextEncoder().encode(value) : value,
    ),
  )

export const fileApi = {
  ticket: (data: FileCreateInput) =>
    request<UploadTicket>('POST', `${base}/upload-ticket`, { data }),
  complete: (fileId: string, hash: string, key: string) =>
    request<FileInfo>('POST', `${base}/${encodeURIComponent(fileId)}/complete`, {
      data: { sha256: hash },
      headers: { 'Idempotency-Key': key },
    }),
  get: (fileId: string) => request<FileInfo>('GET', `${base}/${encodeURIComponent(fileId)}`),
  delete: (fileId: string) => request<void>('DELETE', `${base}/${encodeURIComponent(fileId)}`),
}

export function fileSizeLimit(scene: FileScene, contentType: string): number {
  const image = ['image/jpeg', 'image/png', 'image/webp'].includes(contentType)
  if (scene === 'AVATAR') return image ? 1024 * 1024 : 0
  if (scene === 'AFTERSALE' && contentType === 'video/mp4') return 50 * 1024 * 1024
  if (scene === 'INVOICE') return contentType === 'application/pdf' ? 10 * 1024 * 1024 : 0
  if (scene === 'SHOP_QUALIFICATION')
    return image || contentType === 'application/pdf' ? 10 * 1024 * 1024 : 0
  if (['PRODUCT', 'REVIEW', 'AFTERSALE', 'SHOP_BANNER'].includes(scene) && image)
    return 10 * 1024 * 1024
  return 0
}

function validTicket(ticket: UploadTicket, file: File): boolean {
  let url: URL
  try {
    url = new URL(ticket.uploadUrl, window.location.origin)
  } catch {
    return false
  }
  const localHttp =
    url.protocol === 'http:' && ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname)
  return (
    /^[1-9]\d{0,18}$/.test(ticket.fileId) &&
    (url.protocol === 'https:' || localHttp) &&
    !url.username &&
    !url.password &&
    ticket.method === 'PUT' &&
    Number.isSafeInteger(ticket.maxSize) &&
    ticket.maxSize >= file.size &&
    Number.isFinite(Date.parse(ticket.expiresAt)) &&
    Date.parse(ticket.expiresAt) > Date.now() &&
    Object.entries(ticket.headers || {}).every(
      ([key]) => !['authorization', 'cookie'].includes(key.toLowerCase()),
    ) &&
    Object.entries(ticket.headers || {}).some(
      ([key, value]) => key.toLowerCase() === 'content-type' && value === file.type,
    )
  )
}

function currentToken() {
  return sessionStorage.getItem(tokenKey) || ''
}

async function loadIntent(key: string): Promise<UploadIntent | null> {
  try {
    const value = JSON.parse(sessionStorage.getItem(key) || 'null') as UploadIntent | null
    return value && typeof value === 'object' ? value : null
  } catch {
    sessionStorage.removeItem(key)
    return null
  }
}

function saveIntent(key: string, value: UploadIntent) {
  sessionStorage.setItem(key, JSON.stringify(value))
}

function assertSession(token: string) {
  if (!token || currentToken() !== token) throw new Error('登录账号已变化，请重新选择并上传文件。')
}

/** Upload bytes with the short-lived storage grant, then recover FILE-002 under the same key. */
export async function uploadFile(file: File, scene: FileScene): Promise<FileInfo> {
  const max = fileSizeLimit(scene, file.type)
  if (!max || file.size < 1 || file.size > max) throw new Error('文件格式或大小不符合此用途要求。')
  const token = currentToken()
  if (!token) throw new Error('登录后才能上传文件。')
  const contentHash = await sha256(await file.arrayBuffer())
  assertSession(token)
  const tokenDigest = await sha256(token)
  assertSession(token)
  const fingerprint = await sha256(
    `${tokenDigest}\n${scene}\n${file.name}\n${file.type}\n${file.size}\n${contentHash}`,
  )
  const storageKey = intentKey(fingerprint)
  let intent = await loadIntent(storageKey)

  if (intent && (intent.fingerprint !== fingerprint || intent.tokenDigest !== tokenDigest)) {
    sessionStorage.removeItem(storageKey)
    intent = null
  }
  if (intent) {
    assertSession(token)
    const existing = await fileApi.get(intent.ticket.fileId)
    assertSession(token)
    if (existing.status === 'READY' || existing.status === 'REJECTED') {
      sessionStorage.removeItem(storageKey)
      return existing
    }
    if (existing.status === 'PROCESSING') return existing
    if (!intent.completeAttempted) {
      if (Date.parse(intent.ticket.expiresAt) <= Date.now()) {
        await fileApi.delete(intent.ticket.fileId)
        assertSession(token)
        sessionStorage.removeItem(storageKey)
        intent = null
      } else {
        await uploadBytes(file, intent.ticket)
        assertSession(token)
        intent.completeAttempted = true
        saveIntent(storageKey, intent)
      }
    }
  }

  if (!intent) {
    const ticket = await fileApi.ticket({
      scene,
      fileName: file.name,
      contentType: file.type,
      size: file.size,
      sha256: contentHash,
    })
    assertSession(token)
    if (!validTicket(ticket, file)) throw new Error('上传凭证无效或已过期，请重新尝试。')
    intent = {
      fingerprint,
      tokenDigest,
      ticket,
      completeKey: crypto.randomUUID(),
      completeAttempted: false,
    }
    saveIntent(storageKey, intent)
    await uploadBytes(file, ticket)
    assertSession(token)
    intent.completeAttempted = true
    saveIntent(storageKey, intent)
  }

  assertSession(token)
  const info = await fileApi.complete(intent.ticket.fileId, contentHash, intent.completeKey)
  assertSession(token)
  if (info.status === 'READY') sessionStorage.removeItem(storageKey)
  return info
}

async function uploadBytes(file: File, ticket: UploadTicket) {
  if (!validTicket(ticket, file)) throw new Error('上传凭证已过期，请重新选择文件。')
  await axios.put(ticket.uploadUrl, file, {
    headers: { ...ticket.headers },
    timeout: 60_000,
    withCredentials: false,
  })
}

export function fileOperationState(error: unknown) {
  return (error as ApiError | undefined)?.details?.operationState
}
