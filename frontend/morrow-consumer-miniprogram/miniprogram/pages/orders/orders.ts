import { remoteMode } from '../../services/config'
import { accountEra, promptLogin, sameAccount, signedIn } from '../../services/session'
import { readOrders, type Order } from '../../services/orders'
import { message } from '../../services/transport'

const statusMap: Record<string, number> = {
  PENDING: 1,
  PREPARING: 2,
  SHIPPED: 3,
  COMPLETED: 5,
  CLOSED: 6,
}
Page({
  data: {
    remoteMode,
    selected: 'ALL',
    tabs: [
      { id: 'ALL', name: '全部' },
      { id: 'PENDING', name: '待付款' },
      { id: 'PREPARING', name: '待发货' },
      { id: 'SHIPPED', name: '待收货' },
      { id: 'COMPLETED', name: '已完成' },
    ],
    list: [] as Order[],
    error: '',
    loginRequired: false,
    loading: false,
    page: 0,
    pages: 0,
  },
  alive: true,
  seq: 0,
  onLoad(options: Record<string, string | undefined>) {
    if (this.data.tabs.some((item) => item.id === options.status))
      this.setData({ selected: options.status! })
  },
  onShow() {
    void this.load()
  },
  onUnload() {
    this.alive = false
  },
  login() {
    promptLogin()
  },
  select(event: WechatMiniprogram.BaseEvent) {
    const selected = String(event.currentTarget.dataset.id)
    if (this.data.tabs.some((item) => item.id === selected)) {
      this.setData({ selected })
      void this.load()
    }
  },
  load() {
    return this.fetch(1)
  },
  more() {
    if (!this.data.loading && this.data.page < this.data.pages) void this.fetch(this.data.page + 1)
  },
  async fetch(page: number) {
    if (!remoteMode) return
    const seq = ++this.seq,
      expected = accountEra()
    if (!signedIn()) {
      this.setData({ list: [], loginRequired: true, loading: false })
      return
    }
    if (page === 1) this.setData({ list: [], page: 0, pages: 0 })
    this.setData({ loading: true, error: '', loginRequired: false })
    try {
      const result = await readOrders(statusMap[this.data.selected], page)
      if (this.alive && seq === this.seq && sameAccount(expected))
        this.setData({ list: this.data.list.concat(result.list), page, pages: result.pages })
    } catch (error) {
      if (this.alive && seq === this.seq)
        this.setData({ error: message(error), loginRequired: !signedIn() })
    } finally {
      if (this.alive && seq === this.seq) this.setData({ loading: false })
    }
  },
})
