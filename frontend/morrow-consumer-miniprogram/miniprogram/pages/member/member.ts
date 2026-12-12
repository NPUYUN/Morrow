import {
  protectedRequest,
  accountEra,
  sameAccount,
  signedIn,
  promptLogin,
} from '../../services/session'
import { row, rows, id, message } from '../../services/transport'
import { consumerId } from '../../services/customer'
import { writeOnce } from '../../services/write'
import { messages, readMessages } from '../../services/notifications'
Page({
  data: {
    kind: 'points',
    ownerEra: -1,
    account: null as Record<string, unknown> | null,
    list: [] as Record<string, unknown>[],
    busy: false,
    error: '',
    notice: '',
    page: 1,
    pages: 0,
    unreadOnly: false,
    unreadCount: null as number | null,
  },
  alive: true,
  owner: '',
  onLoad(o: Record<string, string>) {
    this.setData({
      kind: [
        'points',
        'coupons',
        'messages',
        'balance',
        'security',
        'application',
        'exchanges',
      ].includes(o.kind)
        ? o.kind
        : 'points',
    })
  },
  onShow() {
    this.setData({ ownerEra: accountEra() })
    void this.load()
  },
  onUnload() {
    this.alive = false
  },
  changeKind(event: WechatMiniprogram.BaseEvent) {
    const kind = String(event.currentTarget.dataset.kind)
    if (
      this.data.busy ||
      ![
        'points',
        'coupons',
        'messages',
        'balance',
        'security',
        'application',
        'exchanges',
      ].includes(kind) ||
      kind === this.data.kind
    )
      return
    this.setData({ kind, list: [], account: null, page: 1, pages: 0, error: '', notice: '' })
    void this.load()
  },
  async load() {
    if (['balance', 'security', 'application', 'exchanges'].includes(this.data.kind)) {
      this.setData({ busy: false, list: [], account: null })
      return
    }
    if (!signedIn()) {
      promptLogin()
      return
    }
    const era = accountEra()
    this.setData({ busy: true, error: '' })
    try {
      this.owner = await consumerId()
      const kind = this.data.kind
      const account =
        kind === 'points'
          ? row(await protectedRequest('GET', '/mall4cloud_user/a/points/account'))
          : null
      const path =
        kind === 'points'
          ? '/mall4cloud_user/a/points/ledger'
          : kind === 'coupons'
            ? '/mall4cloud_user/a/coupons/page'
            : '/mall4cloud_user/a/messages/page'
      const result =
        kind === 'messages'
          ? await messages(this.data.page, this.data.unreadOnly)
          : row(
              await protectedRequest('GET', path, {
                query: { pageNum: this.data.page, pageSize: 20 },
              }),
            )
      if (this.alive && sameAccount(era))
        this.setData({
          account,
          list: rows(result.list).map(row),
          pages: Number(result.pages),
          unreadCount: kind === 'messages' ? Number(result.unreadCount) : null,
        })
    } catch (e) {
      if (this.alive && sameAccount(era)) this.setData({ error: message(e) })
    } finally {
      if (this.alive && sameAccount(era)) this.setData({ busy: false })
    }
  },
  async sign() {
    if (this.data.busy || this.data.account?.signedToday) return
    const era = accountEra()
    this.setData({ busy: true, error: '' })
    try {
      await writeOnce('sign-in', this.owner, {}, (_body, key) =>
        protectedRequest('POST', '/mall4cloud_user/a/points/sign-in', { key }),
      )
      if (this.alive && sameAccount(era)) {
        this.setData({ notice: '已签到。' })
        await this.load()
      }
    } catch (e) {
      if (this.alive && sameAccount(era)) this.setData({ error: message(e) })
    } finally {
      if (this.alive && sameAccount(era)) this.setData({ busy: false })
    }
  },
  async mark(ids: string[], all = false) {
    if (this.data.busy) return
    const era = accountEra()
    this.setData({ busy: true, error: '' })
    try {
      await readMessages(ids, all)
      if (!this.alive || !sameAccount(era)) return
      await this.load()
    } catch (e) {
      if (this.alive && sameAccount(era)) this.setData({ error: message(e) })
    } finally {
      if (this.alive && sameAccount(era)) this.setData({ busy: false })
    }
  },
  read(e: WechatMiniprogram.BaseEvent) {
    void this.mark([id(e.currentTarget.dataset.id)])
  },
  readAll() {
    void this.mark([], true)
  },
  readPage() {
    const ids = this.data.list.filter((item) => !item.readAt).map((item) => id(item.messageId))
    if (ids.length) void this.mark(ids)
  },
  toggleUnread() {
    if (!this.data.busy) {
      this.setData({ unreadOnly: !this.data.unreadOnly, page: 1 })
      void this.load()
    }
  },
  openMessage(e: WechatMiniprogram.BaseEvent) {
    const item = this.data.list.find((item) => item.messageId === e.currentTarget.dataset.id)
    if (!item || this.data.busy) return
    const target = row(item.target)
    if (target.type === 'POINTS') {
      this.setData({ kind: 'points', page: 1, list: [], pages: 0, unreadCount: null })
      void this.load()
    } else if (target.type === 'SECURITY')
      wx.navigateTo({ url: '/pages/member/member?kind=security' })
    else if (target.type === 'SHOP_APPLICATION')
      wx.navigateTo({ url: '/pages/member/member?kind=application' })
    else if (target.type === 'ORDER')
      wx.navigateTo({ url: '/pages/order/order?id=' + id(target.id) })
    else if (target.type === 'AFTERSALE')
      wx.navigateTo({ url: '/pages/after-sales/after-sales?id=' + id(target.id) })
  },
  previous() {
    if (this.data.page > 1) {
      this.setData({ page: this.data.page - 1 })
      void this.load()
    }
  },
  next() {
    if (this.data.page < this.data.pages) {
      this.setData({ page: this.data.page + 1 })
      void this.load()
    }
  },
})
