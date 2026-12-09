import { challenge, verifyChallenge, type Challenge } from '../../services/captcha'
import { remoteMode } from '../../services/config'
import { signIn } from '../../services/session'
import { message, StoreError } from '../../services/transport'

Page({
  data: {
    remoteMode,
    phone: '',
    password: '',
    showPassword: false,
    error: '',
    busy: false,
    background: '',
    piece: '',
    needsChallenge: false,
    verified: false,
    naturalWidth: 0,
    naturalHeight: 0,
    pieceWidth: 0,
    pieceHeight: 0,
    x: 0,
  },
  alive: true,
  challenge: null as Challenge | null,
  proof: null as { value: string; expiresAt: number } | null,
  phone(event: WechatMiniprogram.CustomEvent<{ value: string }>) {
    this.challenge = null
    this.proof = null
    this.setData({
      phone: event.detail.value,
      error: '',
      needsChallenge: false,
      verified: false,
      background: '',
      piece: '',
    })
  },
  password(event: WechatMiniprogram.CustomEvent<{ value: string }>) {
    this.setData({ password: event.detail.value })
  },
  togglePassword() {
    this.setData({ showPassword: !this.data.showPassword })
  },
  async loadChallenge() {
    if (this.data.busy || !remoteMode) return
    this.challenge = null
    this.proof = null
    const phone = this.data.phone
    this.setData({
      busy: true,
      needsChallenge: true,
      verified: false,
      background: '',
      piece: '',
      naturalWidth: 0,
      naturalHeight: 0,
      pieceWidth: 0,
      pieceHeight: 0,
      x: 0,
    })
    try {
      const next = await challenge()
      if (!this.alive || phone !== this.data.phone) return
      this.challenge = next
      this.setData({ background: next.background, piece: next.piece })
    } catch (error) {
      if (this.alive) this.setData({ error: message(error) })
    } finally {
      if (this.alive) this.setData({ busy: false })
    }
  },
  cancelChallenge() {
    if (this.data.busy) return
    this.challenge = null
    this.proof = null
    this.setData({ needsChallenge: false, verified: false, error: '', background: '', piece: '' })
  },
  backgroundReady(event: WechatMiniprogram.CustomEvent<{ width: number; height: number }>) {
    this.setData({ naturalWidth: event.detail.width, naturalHeight: event.detail.height })
  },
  pieceReady(event: WechatMiniprogram.CustomEvent<{ width: number; height: number }>) {
    this.setData({ pieceWidth: event.detail.width, pieceHeight: event.detail.height })
  },
  imageError() {
    this.setData({ error: '验证码图片无法加载，请换一张。' })
  },
  slide(event: WechatMiniprogram.CustomEvent<{ value: number }>) {
    this.setData({ x: event.detail.value })
  },
  async verify() {
    const current = this.challenge
    if (!current || this.data.busy || !this.data.naturalWidth || !this.data.pieceWidth) return
    if (current.expiresAt <= Date.now()) {
      this.setData({ error: '验证码已过期，请换一张。' })
      await this.loadChallenge()
      return
    }
    this.setData({ busy: true, error: '' })
    try {
      const proof = await verifyChallenge(current, this.data.x)
      if (!this.alive || current !== this.challenge) return
      this.proof = proof
      this.setData({ verified: true })
    } catch (error) {
      if (this.alive) this.setData({ error: message(error), verified: false })
      this.challenge = null
    } finally {
      if (this.alive) this.setData({ busy: false })
    }
    if (this.alive && !this.challenge) await this.loadChallenge()
  },
  async submit() {
    if (this.data.busy) return
    const { phone, password } = this.data
    if (!/^1\d{10}$/.test(phone)) {
      this.setData({ error: '请输入11位手机号。' })
      return
    }
    if (password.length < 6 || password.length > 20) {
      this.setData({ error: '密码长度应为6–20位。' })
      return
    }
    if (!remoteMode) {
      this.setData({ error: '当前为离线体验。', password: '' })
      return
    }
    if (this.data.needsChallenge && (!this.proof || this.proof.expiresAt <= Date.now())) {
      this.setData({ error: '请完成图形验证。' })
      if (!this.challenge || this.challenge.expiresAt <= Date.now() || this.data.verified)
        await this.loadChallenge()
      return
    }
    const proof = this.proof?.value
    this.proof = null
    this.setData({ busy: true, error: '', verified: false })
    let renew = Boolean(proof)
    try {
      await signIn(phone, password, proof, () => this.alive && this.data.phone === phone)
      if (!this.alive) return
      renew = false
      this.setData({ password: '' })
      wx.navigateBack({ fail: () => wx.switchTab({ url: '/pages/account/account' }) })
    } catch (error) {
      renew ||=
        error instanceof StoreError && ['CAPTCHA_REQUIRED', 'CAPTCHA_INVALID'].includes(error.code)
      if (this.alive) this.setData({ error: message(error) })
    } finally {
      if (this.alive) this.setData({ busy: false })
    }
    if (renew && this.alive) await this.loadChallenge()
  },
  onUnload() {
    this.alive = false
    this.data.password = ''
    this.proof = null
    this.challenge = null
  },
})
