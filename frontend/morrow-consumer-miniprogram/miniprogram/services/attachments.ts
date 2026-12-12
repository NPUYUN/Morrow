import { sha256 } from '../vendor/crypto'
import {
  accountEra,
  clearIntent,
  newKey,
  protectedRequest,
  readIntent,
  sameAccount,
  saveIntent,
  type WriteIntent,
} from './session'
import {
  id,
  integer,
  invalid,
  optionalText,
  publicImage,
  putFileBytes,
  row,
  string,
  unknownWrite,
} from './transport'

const filesPath = '/mall4cloud_biz/a/files'
const maxImageSize = 10 * 1024 * 1024
type Scene = 'REVIEW' | 'AFTERSALE' | 'AVATAR' | 'SHOP_QUALIFICATION'
export interface Attachment {
  id: string
  status: string
  url: string
  name: string
}

function info(input: unknown, fileId: string, name: string): Attachment {
  const value = row(input),
    status = string(value.status)
  if (
    id(value.fileId) !== fileId ||
    !['READY', 'UPLOADING', 'PROCESSING', 'REJECTED'].includes(status)
  )
    return invalid()
  return { id: fileId, status, name, url: status === 'READY' ? publicImage(value.url) : '' }
}

export async function attachment(fileId: string, name: string) {
  return info(await protectedRequest('GET', filesPath + '/' + id(fileId)), fileId, name)
}

function bytes(path: string) {
  return new Promise<ArrayBuffer>((resolve, reject) => {
    wx.getFileSystemManager().readFile({
      filePath: path,
      success: ({ data }) =>
        data instanceof ArrayBuffer ? resolve(data) : reject(new Error('图片无法读取。')),
      fail: () => reject(new Error('图片无法读取，请重新选择。')),
    })
  })
}
const starts = (bytes: Uint8Array, expected: number[]) =>
  expected.every((value, index) => bytes[index] === value)
function contentType(data: ArrayBuffer) {
  const bytes = new Uint8Array(data)
  if (starts(bytes, [0xff, 0xd8, 0xff])) return { mime: 'image/jpeg', ext: 'jpg' }
  if (starts(bytes, [137, 80, 78, 71, 13, 10, 26, 10])) return { mime: 'image/png', ext: 'png' }
  if (starts(bytes, [82, 73, 70, 70]) && starts(bytes.subarray(8), [87, 69, 66, 80]))
    return { mime: 'image/webp', ext: 'webp' }
  throw new Error('请选择 JPG、PNG 或 WebP 图片。')
}
interface FileIntent {
  fileId: string
  sha256: string
  name: string
  putConfirmed: boolean
}

export function chooseEvidenceFile() {
  return new Promise<{ path: string; size: number } | undefined>((resolve, reject) =>
    wx.chooseMedia({
      count: 1,
      mediaType: ['image'],
      sizeType: ['original'],
      success: ({ tempFiles }) => {
        const file = tempFiles[0]
        if (!file || !file.size || file.size > maxImageSize) {
          reject(new Error('请选择小于 10 MB 的图片。'))
          return
        }
        resolve({ path: file.tempFilePath, size: file.size })
      },
      fail: () => resolve(undefined),
    }),
  )
}

export async function uploadEvidence(
  owner: string,
  scene: Scene,
  context: string,
  picked: { path: string; size: number },
): Promise<Attachment> {
  const expected = accountEra()
  const data = await bytes(picked.path)
  const { mime, ext } = contentType(data)
  if (
    data.byteLength !== picked.size ||
    data.byteLength > (scene === 'AVATAR' ? 1024 * 1024 : maxImageSize)
  )
    throw new Error('图片大小已改变，请重新选择。')
  const digest = Array.from(sha256(new Uint8Array(data)), (value) =>
    value.toString(16).padStart(2, '0'),
  ).join('')
  const scope = 'file.' + scene + '.' + id(context) + '.' + digest
  if (!sameAccount(expected)) throw new Error('账号已切换，请重新选择附件。')
  let intent = readIntent<FileIntent>(scope, owner)
  if (intent) {
    const current = await attachment(intent.input.fileId, intent.input.name)
    if (current.status === 'REJECTED') {
      clearIntent(scope, owner)
      return current
    }
    if (current.status === 'READY') {
      clearIntent(scope, owner)
      return current
    }
    if (current.status === 'PROCESSING') return current
  } else {
    const name = 'photo-' + digest.slice(0, 12) + '.' + ext
    const key = await newKey()
    if (!sameAccount(expected)) throw new Error('账号已切换，请重新选择附件。')
    const ticket = row(
      await protectedRequest('POST', filesPath + '/upload-ticket', {
        data: {
          scene,
          fileName: name,
          contentType: mime,
          size: data.byteLength,
          sha256: digest,
          contextId: id(context),
        },
      }),
    )
    const fileId = id(ticket.fileId),
      header = row(ticket.headers)
    if (
      ticket.method !== 'PUT' ||
      integer(ticket.maxSize) < data.byteLength ||
      Date.parse(string(ticket.expiresAt)) <= Date.now() ||
      Object.keys(header).length !== 1 ||
      header['Content-Type'] !== mime
    )
      return invalid('文件上传凭证无效，请重新选择。')
    intent = { key, input: { fileId, sha256: digest, name, putConfirmed: false } }
    saveIntent(scope, owner, intent)
    try {
      await putFileBytes(string(ticket.uploadUrl), data, mime)
      if (!sameAccount(expected)) throw new Error('账号已切换，请刷新附件状态。')
      intent.input.putConfirmed = true
      saveIntent(scope, owner, intent)
    } catch (error) {
      if (sameAccount(expected) && !unknownWrite(error)) clearIntent(scope, owner)
      throw error
    }
  }
  return completeEvidence(scope, owner, intent)
}

async function completeEvidence(scope: string, owner: string, intent: WriteIntent<FileIntent>) {
  const { fileId, sha256, name } = intent.input
  const value = info(
    await protectedRequest('POST', filesPath + '/' + id(fileId) + '/complete', {
      data: { sha256 },
      key: intent.key,
    }),
    fileId,
    name,
  )
  if (value.status === 'READY' || value.status === 'REJECTED') clearIntent(scope, owner)
  return value
}

export function attachError(attachment: Attachment) {
  return attachment.status === 'REJECTED' ? '附件未通过检查，请移除后重新选择。' : optionalText('')
}
