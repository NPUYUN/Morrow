import { changeQuantity, selectCart, removeFromCart } from '../../services/basket'
import { money } from '../../services/catalog'
import { remoteMode } from '../../services/config'
import {
  changeCart,
  checkCart,
  deleteCart,
  readCart,
  updateBadge,
  type CartShop,
  type LiveLine,
} from '../../services/customer'
import { accountEra, promptLogin, sameAccount, signedIn } from '../../services/session'
import { message, unknownWrite } from '../../services/transport'

Page({
  data: {
    shops: [] as CartShop[],
    lineCount: 0,
    selectedCount: 0,
    totalText: '0.00',
    allSelected: false,
    error: '',
    busy: false,
    loading: false,
    loginRequired: false,
  },
  alive: true,
  sequence: 0,
  onShow() {
    void this.load()
  },
  onUnload() {
    this.alive = false
  },
  login() {
    promptLogin()
  },
  async load(notice = '') {
    const expected = accountEra(),
      sequence = ++this.sequence
    if (remoteMode && !signedIn()) {
      updateBadge(0)
      this.setData({
        shops: [],
        selectedCount: 0,
        lineCount: 0,
        totalText: '0.00',
        allSelected: false,
        loginRequired: true,
        loading: false,
        error: '',
      })
      return
    }
    this.setData({ loading: true, loginRequired: false })
    try {
      const projection = await readCart()
      if (!this.alive || sequence !== this.sequence || !sameAccount(expected)) return
      const lines = projection.shops.flatMap((shop) => shop.lines)
      const available = lines.filter((item) => item.available),
        selected = available.filter((item) => item.selected)
      this.setData({
        shops: projection.shops,
        lineCount: lines.length,
        selectedCount: selected.reduce((sum, row) => sum + row.count, 0),
        totalText: money(projection.totalFee),
        allSelected: available.length > 0 && available.length === selected.length,
        error: notice,
      })
      updateBadge(lines.reduce((sum, row) => sum + row.count, 0))
    } catch (error) {
      if (!this.alive || sequence !== this.sequence) return
      if (!sameAccount(expected) && signedIn()) return
      this.setData({
        shops: [],
        selectedCount: 0,
        lineCount: 0,
        loginRequired: remoteMode && !signedIn(),
        error: notice || message(error),
      })
    } finally {
      if (this.alive && sequence === this.sequence) this.setData({ loading: false })
    }
  },
  async mutate(write: () => unknown) {
    if (this.data.busy || this.data.loading || (remoteMode && !promptLogin())) return
    const expected = accountEra()
    this.setData({ busy: true, error: '' })
    let notice = ''
    try {
      await write()
    } catch (error) {
      notice =
        remoteMode && unknownWrite(error) ? '操作结果待确认，正在读取购物车。' : message(error)
    } finally {
      if (this.alive && (sameAccount(expected) || !signedIn())) await this.load(notice)
      if (this.alive) this.setData({ busy: false })
    }
  },
  lines(): LiveLine[] {
    return this.data.shops.flatMap((item) => item.lines)
  },
  toggle(event: WechatMiniprogram.CustomEvent<{ value: string[] }>) {
    const id = String(event.currentTarget.dataset.id),
      selected = event.detail.value.length > 0
    void this.mutate(() => (remoteMode ? checkCart([id], selected) : selectCart(id, selected)))
  },
  selectAll(event: WechatMiniprogram.CustomEvent<{ value: string[] }>) {
    const selected = event.detail.value.length > 0,
      ids = this.lines()
        .filter((item) => item.available)
        .map((item) => item.itemId)
    if (ids.length)
      void this.mutate(() => (remoteMode ? checkCart(ids, selected) : selectCart(null, selected)))
  },
  quantity(event: WechatMiniprogram.BaseEvent) {
    const id = String(event.currentTarget.dataset.id),
      delta = Number(event.currentTarget.dataset.delta)
    const line = this.lines().find((entry) => entry.itemId === id)
    if (
      !line?.available ||
      ![-1, 1].includes(delta) ||
      line.count + delta < 1 ||
      line.count + delta > Math.min(99, line.sku.stock)
    )
      return
    void this.mutate(() =>
      remoteMode
        ? changeCart(line.product.id, line.sku.id, delta, id)
        : changeQuantity(id, line.count + delta),
    )
  },
  remove(event: WechatMiniprogram.BaseEvent) {
    const id = String(event.currentTarget.dataset.id)
    const expected = accountEra()
    wx.showModal({
      title: '移除商品',
      content: '确认将这件商品移出购物车？',
      confirmText: '移除',
      confirmColor: '#bd3d26',
      success: (result) => {
        if (result.confirm && this.alive && sameAccount(expected))
          void this.mutate(() => (remoteMode ? deleteCart(id) : removeFromCart(id)))
      },
    })
  },
  retry() {
    void this.load()
  },
  checkout() {
    if (!this.data.busy && !this.data.loading && this.data.selectedCount)
      wx.navigateTo({ url: '/pages/checkout/checkout' })
  },
})
