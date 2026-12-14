import axios from 'axios'
import { request, http } from '../api/client'
import { prototypeMode } from '../lib/mode'
export type FileScene = 'REVIEW' | 'AFTERSALE' | 'SHOP_QUALIFICATION'
export interface UploadedFile {
  fileId: string
  url: string | null
  status: string
  contentType: string
  size: number
}
export async function uploadFile(file: File, scene: FileScene): Promise<UploadedFile> {
  const permitted =
    scene === 'SHOP_QUALIFICATION'
      ? ['image/jpeg', 'image/png', 'application/pdf']
      : scene === 'AFTERSALE'
        ? ['image/jpeg', 'image/png', 'video/mp4']
        : ['image/jpeg', 'image/png']
  if (!permitted.includes(file.type) || !file.size || file.size > 10 * 1024 * 1024)
    throw new Error('请选择支持的文件格式，单个文件须大于0且不超过10MB。')
  const digest = await crypto.subtle.digest('SHA-256', await file.arrayBuffer())
  const sha256 = Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, '0')).join('')
  const base = '/mall4cloud_biz/a/files'
  const ticket = await request<{
    fileId: string
    uploadUrl: string
    method: 'PUT'
    headers: Record<string, string>
    maxSize: number
    expiresAt: string
  }>('POST', base + '/upload-ticket', {
    data: { scene, fileName: file.name, contentType: file.type, size: file.size, sha256 },
  })
  const url = new URL(ticket.uploadUrl, location.origin)
  if (
    (url.protocol !== 'https:' &&
      !(url.protocol === 'http:' && ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname))) ||
    url.username ||
    url.password ||
    ticket.method !== 'PUT' ||
    file.size > ticket.maxSize ||
    !Number.isFinite(Date.parse(ticket.expiresAt)) ||
    Date.parse(ticket.expiresAt) <= Date.now()
  )
    throw new Error('上传凭证已失效，请重试。')
  // A separate client sends only ticket headers; never forward the mall session to storage.
  const upload = await axios.put(ticket.uploadUrl, file, {
    headers: ticket.headers,
    timeout: 30000,
    withCredentials: false,
    ...(prototypeMode ? { adapter: http.defaults.adapter } : {}),
  })
  if (prototypeMode && upload.data?.code !== '00000')
    throw new Error(upload.data?.msg || '文件上传失败，请重试。')
  const info = await request<UploadedFile>(
    'POST',
    base + '/' + encodeURIComponent(ticket.fileId) + '/complete',
    { data: { sha256 } },
  )
  if (info.fileId !== ticket.fileId || info.status !== 'READY')
    throw new Error(
      info.status === 'REJECTED'
        ? '文件未通过检查，请重新选择。'
        : '文件仍在处理中，请稍后重新上传。',
    )
  return info
}
