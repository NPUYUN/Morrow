import { challenge, verifyChallenge, type Challenge } from '../../services/captcha'
import { remoteMode } from '../../services/config'
import { signIn, signInSms, signInWechat, bindWechat, newKey } from '../../services/session'
import {
  message,
  StoreError,
  wechatCode,
  request,
  row,
  string,
  integer,
} from '../../services/transport'

Page({
  data: {
    remoteMode,
    bindTicket: '',
    bindPhone: '',
    bindRequest: '',
    bindCode: '',
    phone: '',
    smsMode: false,
    code: '',
    smsRequestId: '',
    cooldown: 0,
    inbox: '',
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
  bindPending: null as {
    body: { bindTicket: string; phone: string; smsRequestId: string; code: string }
    key: string
  } | null,
  bindProof(
    event: WechatMiniprogram.CustomEvent<{ phone: string; requestId: string; code: string }>,
  ) {
    if (!this.bindPending)
      this.setData({
        bindPhone: event.detail.phone,
        bindRequest: event.detail.requestId,
        bindCode: event.detail.code,
      })
  },
  async wechat() {
    if (this.data.busy) return
    this.setData({ busy: true, error: '' })
    try {
      const code = await wechatCode()
      if (!this.alive) return
      await signInWechat(code, () => this.alive)
      if (this.alive)
        wx.navigateBack({ fail: () => wx.switchTab({ url: '/pages/account/account' }) })
    } catch (e) {
      if (this.alive) {
        if (e instanceof StoreError && e.code === 'PHONE_BIND_REQUIRED' && e.details.recoveryId)
          this.setData({ bindTicket: e.details.recoveryId })
        this.setData({ error: message(e) })
      }
    } finally {
      if (this.alive) this.setData({ busy: false })
    }
  },
  async bind() {
    if (this.data.busy || !this.data.bindTicket) return
    this.setData({ busy: true, error: '' })
    try {
      const pending = this.bindPending || {
        body: {
          bindTicket: this.data.bindTicket,
          phone: this.data.bindPhone,
          smsRequestId: this.data.bindRequest,
          code: this.data.bindCode,
        },
        key: await newKey(),
      }
      this.bindPending = pending
      await bindWechat(pending.body, pending.key, () => this.alive)
      if (this.alive) {
        this.bindPending = null
        this.setData({ bindCode: '', bindTicket: '' })
        wx.navigateBack({ fail: () => wx.switchTab({ url: '/pages/account/account' }) })
      }
    } catch (e) {
      if (this.alive) {
        if (e instanceof StoreError && e.details.operationState === 'REJECTED') {
          this.bindPending = null
          if (e.code === 'WECHAT_CODE_INVALID') this.setData({ bindTicket: '' })
        }
        this.setData({ error: message(e) })
      }
    } finally {
      if (this.alive) this.setData({ busy: false })
    }
  },
  alive: true,
  timer: undefined as ReturnType<typeof setInterval> | undefined,
  challenge: null as Challenge | null,
  proof: null as { value: string; expiresAt: number } | null,
  phone(event: WechatMiniprogram.CustomEvent<{ value: string }>) {
    this.challenge = null
    this.proof = null
    this.setData({
      phone: event.detail.value,
      code: '',
      smsRequestId: '',
      inbox: '',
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
  code(event: WechatMiniprogram.CustomEvent<{ value: string }>) {
    this.setData({ code: event.detail.value })
  },
  toggleMode() {
    if (this.data.busy) return
    this.challenge = null
    this.proof = null
    this.setData({
      smsMode: !this.data.smsMode,
      needsChallenge: false,
      verified: false,
      error: '',
      password: '',
      code: '',
      smsRequestId: '',
      inbox: '',
    })
  },
  copyInbox() {
    if (this.data.inbox) wx.setClipboardData({ data: this.data.inbox })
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
      if (this.data.smsMode) {
        const phone = this.data.phone
        let mode = ''
        const response = row(
          await request('POST', '/mall4cloud_auth/ua/sms', {
            data: { phone, scene: 'LOGIN', captchaVerification: proof.value },
            onSmsMode: (value) => {
              mode = value
            },
          }),
        )
        if (!this.alive || phone !== this.data.phone || !this.data.smsMode) return
        const smsRequestId = string(response.requestId),
          cooldown = integer(response.cooldownSeconds)
        this.proof = null
        this.setData({
          smsRequestId,
          cooldown,
          needsChallenge: false,
          verified: false,
          inbox:
            mode === 'TEST_SINK_NO_DELIVERY' && wx.getSystemInfoSync().platform === 'devtools'
              ? 'http://127.0.0.1:9101/ua/local-test/sms/' +
                encodeURIComponent(phone) +
                '/' +
                encodeURIComponent(smsRequestId)
              : '',
        })
        if (this.timer) clearInterval(this.timer)
        this.timer = setInterval(() => {
          if (this.alive) this.setData({ cooldown: Math.max(0, this.data.cooldown - 1) })
          if (!this.data.cooldown && this.timer) clearInterval(this.timer)
        }, 1000)
      }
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
    if (!this.data.smsMode && (password.length < 6 || password.length > 20)) {
      this.setData({ error: '密码长度应为6–20位。' })
      return
    }
    if (this.data.smsMode && (!this.data.smsRequestId || !/^[0-9]{6}$/.test(this.data.code))) {
      this.setData({ error: '请获取并填写六位验证码。' })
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
      if (this.data.smsMode)
        await signInSms(
          phone,
          this.data.smsRequestId,
          this.data.code,
          () => this.alive && this.data.phone === phone,
        )
      else await signIn(phone, password, proof, () => this.alive && this.data.phone === phone)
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
    this.bindPending = null
    this.data.bindCode = ''
    this.data.bindTicket = ''
    if (this.timer) clearInterval(this.timer)
    this.data.code = ''
    this.data.password = ''
    this.proof = null
    this.challenge = null
  },
})
