import { gcm, sha256 } from '../vendor/crypto'
import { newKey } from './session'
import { invalid, publicImage, request, row, string } from './transport'

const path = '/mall4cloud_auth/ua/captcha'
export interface Challenge {
  token: string
  background: string
  piece: string
  expiresAt: number
}
const ascii = (value: string) => Uint8Array.from(value, (character) => character.charCodeAt(0))

function expiry(value: unknown) {
  const time = Date.parse(string(value))
  if (!Number.isFinite(time)) return invalid()
  return time
}

export async function challenge(): Promise<Challenge> {
  const data = row(
    await request('POST', path + '/get', {
      data: { captchaType: 'blockPuzzle', clientNonce: await newKey() },
    }),
  )
  const background = publicImage(data.backgroundUrl),
    piece = publicImage(data.pieceUrl)
  const token = string(data.captchaToken)
  if (!background || !piece || !/^[A-Za-z0-9_-]{1,80}$/.test(token)) return invalid()
  return { token, background, piece, expiresAt: expiry(data.expiresAt) }
}

export async function verifyChallenge(captcha: Challenge, x: number) {
  const iv = await new Promise<ArrayBuffer>((resolve, reject) =>
    wx.getRandomValues({
      length: 12,
      success: ({ randomValues }) => resolve(randomValues),
      fail: () => reject(new Error('无法完成图形验证，请更新微信后重试。')),
    }),
  )
  const aad = ascii(captcha.token)
  const encrypted = gcm(sha256(aad), new Uint8Array(iv), aad).encrypt(
    ascii(JSON.stringify({ x, y: 5 })),
  )
  const packed = new ArrayBuffer(iv.byteLength + encrypted.length)
  const bytes = new Uint8Array(packed)
  bytes.set(new Uint8Array(iv))
  bytes.set(encrypted, iv.byteLength)
  const encryptedPoint = wx
    .arrayBufferToBase64(packed)
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '')
  const data = row(
    await request('POST', path + '/check', {
      data: { captchaToken: captcha.token, encryptedPoint },
    }),
  )
  return { value: string(data.captchaVerification), expiresAt: expiry(data.expiresAt) }
}
