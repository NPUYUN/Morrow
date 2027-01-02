import axios from 'axios'
import { request, type ApiError } from './client'
import { siteStorageKey } from '../lib/site'
import { readSessionId } from '../lib/session-credentials'

export type FileScene =
  | 'AVATAR'
  | 'PRODUCT'
  | 'REVIEW'
  | 'AFTERSALE'
  | 'AFTERSALE_INSPECTION'
  | 'SHOP_QUALIFICATION'
  | 'SHOP_BANNER'
  | 'INVOICE'
export type FileStatus = 'UPLOADING' | 'PROCESSING' | 'READY' | 'REJECTED'
export interface FileInfo {
  fileId: string
  url: string | null
  thumbnailUrl?: string | null
  contentType: string
  size: number
  status: FileStatus
  expiresAt?: string | null
  rejectionReason?: string | null
  failureReason?: string | null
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
  contextId?: string
}
interface UploadIntent {
  fingerprint: string
  tokenDigest: string
  ticket: UploadTicket
  completeKey: string
  completeAttempted: boolean
  request?: FileCreateInput
  scene?: FileScene
  context?: string
  status?: FileStatus
}

export interface RecoverableUpload {
  fileId: string
  name: string
  status: FileStatus
}

const base = '/mall4cloud_biz/a/files'
const intentKey = (fingerprint: string) => siteStorageKey(`files.upload.${fingerprint}`)
const intentPrefix = siteStorageKey('files.upload.')
const bytesToHex = (value: ArrayBuffer) =>
  Array.from(new Uint8Array(value), (byte) => byte.toString(16).padStart(2, '0')).join('')
function readFileBytes(file: File): Promise<ArrayBuffer> {
  if (typeof file.arrayBuffer === 'function') return file.arrayBuffer()
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(reader.result as ArrayBuffer)
    reader.onerror = reader.onabort = () => reject(new Error('文件读取失败，请重新选择。'))
    reader.readAsArrayBuffer(file)
  })
}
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
  if (['AFTERSALE', 'AFTERSALE_INSPECTION'].includes(scene) && contentType === 'video/mp4')
    return 50 * 1024 * 1024
  if (scene === 'AFTERSALE_INSPECTION' && image) return 10 * 1024 * 1024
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
  return readSessionId() || ''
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
export async function uploadFile(file: File, scene: FileScene, context = ''): Promise<FileInfo> {
  const max = fileSizeLimit(scene, file.type)
  if (!max || file.size < 1 || file.size > max) throw new Error('文件格式或大小不符合此用途要求。')
  const token = currentToken()
  if (!token) throw new Error('登录后才能上传文件。')
  const contentHash = await sha256(await readFileBytes(file))
  assertSession(token)
  const tokenDigest = await sha256(token)
  assertSession(token)
  const requestBody: FileCreateInput = {
    scene,
    fileName: file.name,
    contentType: file.type,
    size: file.size,
    sha256: contentHash,
    ...(scene === 'AFTERSALE_INSPECTION' ? { contextId: context } : {}),
  }
  if (scene === 'AFTERSALE_INSPECTION' && !/^[1-9]\d{0,18}$/.test(context))
    throw new Error('验货凭证缺少有效的售后编号，未申请上传凭证。')
  const fingerprintInput = `${tokenDigest}\n${scene}\n${file.name}\n${file.type}\n${file.size}\n${contentHash}${context ? `\n${context}` : ''}`
  const fingerprint = await sha256(fingerprintInput)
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
    if (existing.status === 'PROCESSING') {
      intent.status = existing.status
      saveIntent(storageKey, intent)
      return existing
    }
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
    const ticket = await fileApi.ticket(requestBody)
    assertSession(token)
    if (!validTicket(ticket, file)) throw new Error('上传凭证无效或已过期，请重新尝试。')
    intent = {
      fingerprint,
      tokenDigest,
      ticket,
      completeKey:
        typeof crypto.randomUUID === 'function'
          ? crypto.randomUUID()
          : bytesToHex(crypto.getRandomValues(new Uint8Array(16)).buffer),
      completeAttempted: false,
      request: requestBody,
      scene,
      context,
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
  else {
    intent.status = info.status
    saveIntent(storageKey, intent)
  }
  return info
}

/** Find this session's unresolved file intents for the current route context without needing file bytes. */
export async function recoverableUploads(
  scene: FileScene,
  context: string,
): Promise<RecoverableUpload[]> {
  const token = currentToken()
  if (!token) return []
  const tokenDigest = await sha256(token)
  assertSession(token)
  const rows: RecoverableUpload[] = []
  const keys = Array.from({ length: sessionStorage.length }, (_, index) =>
    sessionStorage.key(index),
  )
  for (const key of keys) {
    if (!key?.startsWith(intentPrefix)) continue
    const intent = await loadIntent(key)
    if (
      !intent ||
      !intent.completeAttempted ||
      intent.tokenDigest !== tokenDigest ||
      intent.scene !== scene ||
      intent.context !== context ||
      !/^[1-9]\d{0,18}$/.test(intent.ticket?.fileId || '')
    )
      continue
    rows.push({
      fileId: intent.ticket.fileId,
      name: intent.request?.fileName || `文件 ${intent.ticket.fileId}`,
      status: intent.status || 'PROCESSING',
    })
  }
  assertSession(token)
  return rows
}

/** Query an existing file directly; this never replays PUT or changes FILE-002's original key/body. */
export async function refreshFileStatus(
  fileId: string,
  expectedToken = currentToken(),
): Promise<FileInfo> {
  assertSession(expectedToken)
  const info = await fileApi.get(fileId)
  assertSession(expectedToken)
  if (info.fileId !== fileId) throw new Error('文件状态响应与当前文件不一致。')
  return info
}

export function forgetRecoverableUpload(fileId: string, context: string) {
  for (let index = sessionStorage.length - 1; index >= 0; index--) {
    const key = sessionStorage.key(index)
    if (!key?.startsWith(intentPrefix)) continue
    try {
      const intent = JSON.parse(sessionStorage.getItem(key) || 'null') as UploadIntent | null
      if (intent?.ticket?.fileId === fileId && intent.context === context)
        sessionStorage.removeItem(key)
    } catch {
      // Leave malformed entries to loadIntent's existing invalid-record cleanup path.
    }
  }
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
