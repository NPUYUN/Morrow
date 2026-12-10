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
Page({
  data: {
    kind: 'points',
    account: null as Record<string, unknown> | null,
    list: [] as Record<string, unknown>[],
    busy: false,
    error: '',
    notice: '',
    page: 1,
    pages: 0,
  },
  alive: true,
  owner: '',
  onLoad(o: Record<string, string>) {
    this.setData({ kind: ['points', 'coupons', 'messages'].includes(o.kind) ? o.kind : 'points' })
  },
  onShow() {
    void this.load()
  },
  onUnload() {
    this.alive = false
  },
  changeKind(event: WechatMiniprogram.BaseEvent) {
    const kind = String(event.currentTarget.dataset.kind)
    if (
      this.data.busy ||
      !['points', 'coupons', 'messages'].includes(kind) ||
      kind === this.data.kind
    )
      return
    this.setData({ kind, list: [], account: null, page: 1, pages: 0, error: '', notice: '' })
    void this.load()
  },
  async load() {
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
      const result = row(
        await protectedRequest('GET', path, { query: { pageNum: this.data.page, pageSize: 20 } }),
      )
      if (this.alive && sameAccount(era))
        this.setData({ account, list: rows(result.list).map(row), pages: Number(result.pages) })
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
  async read(e: WechatMiniprogram.BaseEvent) {
    try {
      await protectedRequest('PUT', '/mall4cloud_user/a/messages/read', {
        data: { ids: [id(e.currentTarget.dataset.id)], all: false },
      })
      await this.load()
    } catch (e) {
      if (this.alive) this.setData({ error: message(e) })
    }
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
