import { accountEra, sameAccount, protectedRequest, signOut } from '../../services/session'
import { row, integer, message, unknownWrite } from '../../services/transport'
type Proof = { phone: string; requestId: string; code: string }
const empty = (): Proof => ({ phone: '', requestId: '', code: '' })
Component({
  options: { pureDataPattern: /^_/ },
  properties: { era: Number },
  data: {
    old: empty(),
    next: empty(),
    busy: false,
    error: '',
    notice: '',
    unknown: false,
    version: 0,
    maskedPhone: '',
    _alive: true,
    _pending: null as Record<string, unknown> | null,
  },
  observers: {
    era() {
      this.data._pending = null
      this.setData({
        old: empty(),
        next: empty(),
        unknown: false,
        busy: false,
        error: '',
        notice: '',
        version: 0,
      })
      void this.load()
    },
  },
  lifetimes: {
    attached() {
      this.data._alive = true
      void this.load()
    },
    detached() {
      this.data._alive = false
      this.data._pending = null
      this.data.old = empty()
      this.data.next = empty()
    },
  },
  methods: {
    async load() {
      const era = accountEra()
      try {
        const info = row(await protectedRequest('GET', '/mall4cloud_auth/a/security'))
        if (this.data._alive && sameAccount(era))
          this.setData({ version: integer(info.version, 1), maskedPhone: String(info.maskedPhone) })
      } catch (e) {
        if (this.data._alive && sameAccount(era)) this.setData({ error: message(e) })
      }
    },
    old(event: WechatMiniprogram.CustomEvent<Proof>) {
      if (!this.data.unknown) this.setData({ old: event.detail })
    },
    next(event: WechatMiniprogram.CustomEvent<Proof>) {
      if (!this.data.unknown) this.setData({ next: event.detail })
    },
    async save() {
      if (this.data.busy || !this.data.version) return
      const era = accountEra()
      this.setData({ busy: true, error: '' })
      try {
        const body = this.data._pending || {
          newPhone: this.data.next.phone,
          oldSmsRequestId: this.data.old.requestId,
          oldCode: this.data.old.code,
          newSmsRequestId: this.data.next.requestId,
          newCode: this.data.next.code,
          version: this.data.version,
        }
        this.data._pending = body
        await protectedRequest('PUT', '/mall4cloud_auth/a/phone', { data: body })
        if (!this.data._alive || !sameAccount(era)) return
        this.data._pending = null
        this.setData({
          old: empty(),
          next: empty(),
          unknown: false,
          notice: '手机号已更换，请使用新手机号重新登录。',
        })
        await signOut().catch(() => undefined)
        wx.navigateTo({ url: '/pages/login/login' })
      } catch (e) {
        if (this.data._alive && sameAccount(era)) {
          const unknown = unknownWrite(e)
          if (!unknown) this.data._pending = null
          this.setData({ unknown, error: message(e) })
        }
      } finally {
        if (this.data._alive && sameAccount(era)) this.setData({ busy: false })
      }
    },
    async subscribe() {
      if (this.data.busy) return
      const era = accountEra()
      this.setData({ busy: true, error: '' })
      try {
        const result = await protectedRequest<unknown>(
          'GET',
          '/mall4cloud_user/a/wechat/subscriptions/templates',
        )
        if (!Array.isArray(result) || !result.length) throw new Error('微信订阅模板尚未配置。')
        const templates = result.slice(0, 3).map(String)
        const decisions = await wx.requestSubscribeMessage({ tmplIds: templates })
        if (!this.data._alive || !sameAccount(era)) return
        for (const templateId of templates) {
          const value = (decisions as Record<string, unknown>)[templateId],
            decision =
              value === 'accept'
                ? 'ACCEPT'
                : value === 'reject'
                  ? 'REJECT'
                  : value === 'ban'
                    ? 'BAN'
                    : null
          if (decision)
            await protectedRequest('POST', '/mall4cloud_user/a/wechat/subscriptions', {
              data: { templateId, decision },
            })
        }
        if (this.data._alive && sameAccount(era))
          this.setData({ notice: '已记录本次微信订阅选择。' })
      } catch (e) {
        if (this.data._alive && sameAccount(era)) this.setData({ error: message(e) })
      } finally {
        if (this.data._alive && sameAccount(era)) this.setData({ busy: false })
      }
    },
  },
})
