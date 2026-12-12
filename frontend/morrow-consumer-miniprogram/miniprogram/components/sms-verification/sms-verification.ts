import { challenge, verifyChallenge, type Challenge } from '../../services/captcha'
import { accountEra, sameAccount } from '../../services/session'
import { request, row, string, integer, message } from '../../services/transport'
import { configuration } from '../../services/config'
Component({
  options: { pureDataPattern: /^_/ },
  properties: {
    phoneLabel: { type: String, value: '手机号' },
    scene: { type: String, value: 'PAYMENT_PASSWORD' },
    disabled: Boolean,
  },
  data: {
    phone: '',
    code: '',
    requestId: '',
    error: '',
    busy: false,
    background: '',
    piece: '',
    naturalWidth: 0,
    naturalHeight: 0,
    pieceWidth: 0,
    pieceHeight: 0,
    x: 0,
    show: false,
    cooldown: 0,
    localLink: '',
    _challenge: null as Challenge | null,
    _alive: true,
    _revision: 0,
    _timer: undefined as ReturnType<typeof setInterval> | undefined,
  },
  lifetimes: {
    attached() {
      this.data._alive = true
      this.data._timer = setInterval(() => {
        if (this.data.cooldown > 0) this.setData({ cooldown: this.data.cooldown - 1 })
      }, 1000)
    },
    detached() {
      this.data._alive = false
      this.data._revision++
      if (this.data._timer) clearInterval(this.data._timer)
    },
  },
  methods: {
    phone(event: WechatMiniprogram.Input) {
      this.data._revision++
      this.data._challenge = null
      this.setData({
        phone: event.detail.value,
        requestId: '',
        code: '',
        show: false,
        localLink: '',
      })
      this.triggerEvent('change', { phone: this.data.phone, requestId: '', code: '' })
    },
    code(event: WechatMiniprogram.Input) {
      this.setData({ code: event.detail.value })
      this.triggerEvent('change', {
        phone: this.data.phone,
        requestId: this.data.requestId,
        code: event.detail.value,
      })
    },
    async getCode() {
      if (
        this.data.busy ||
        this.properties.disabled ||
        this.data.cooldown ||
        !/^1[3-9][0-9]{9}$/.test(this.data.phone)
      )
        return
      const current = ++this.data._revision,
        era = accountEra()
      this.setData({ busy: true, error: '', show: true, naturalWidth: 0, pieceWidth: 0, x: 0 })
      try {
        const value = await challenge()
        if (this.data._alive && current === this.data._revision && sameAccount(era)) {
          this.data._challenge = value
          this.setData({ background: value.background, piece: value.piece })
        }
      } catch (error) {
        if (this.data._alive && current === this.data._revision)
          this.setData({ error: message(error) })
      } finally {
        if (this.data._alive && current === this.data._revision) this.setData({ busy: false })
      }
    },
    backgroundReady(event: WechatMiniprogram.CustomEvent<{ width: number; height: number }>) {
      this.setData({ naturalWidth: event.detail.width, naturalHeight: event.detail.height })
    },
    pieceReady(event: WechatMiniprogram.CustomEvent<{ width: number; height: number }>) {
      this.setData({ pieceWidth: event.detail.width, pieceHeight: event.detail.height })
    },
    slide(event: WechatMiniprogram.CustomEvent<{ value: number }>) {
      this.setData({ x: event.detail.value })
    },
    async verify() {
      if (this.data.busy || this.properties.disabled || !this.data._challenge) return
      const current = this.data._revision,
        era = accountEra(),
        captcha = this.data._challenge,
        phone = this.data.phone
      this.setData({ busy: true, error: '' })
      try {
        const proof = await verifyChallenge(captcha, this.data.x)
        if (!this.data._alive || current !== this.data._revision || !sameAccount(era)) return
        const result = row(
          await request('POST', '/mall4cloud_auth/ua/sms', {
            data: { phone, scene: this.properties.scene, captchaVerification: proof.value },
          }),
        )
        if (!this.data._alive || current !== this.data._revision || !sameAccount(era)) return
        const requestId = string(result.requestId),
          cooldown = integer(result.cooldownSeconds)
        const local =
          wx.getSystemInfoSync().platform === 'devtools' &&
          /^http:\/\/(127\.0\.0\.1|localhost)(:\d+)?$/.test(configuration.gateway)
        this.setData({
          requestId,
          cooldown,
          show: false,
          code: '',
          localLink: local
            ? 'http://127.0.0.1:9101/ua/local-test/sms/' + phone + '/' + requestId
            : '',
        })
        this.triggerEvent('change', { phone, requestId, code: '' })
      } catch (error) {
        if (this.data._alive && current === this.data._revision) {
          this.data._challenge = null
          this.setData({ error: message(error), show: false })
        }
      } finally {
        if (this.data._alive && current === this.data._revision) this.setData({ busy: false })
      }
    },
    copyLocal() {
      if (this.data.localLink) wx.setClipboardData({ data: this.data.localLink })
    },
  },
})
