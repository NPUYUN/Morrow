import { cartHints, type FreightHint } from '../../services/operations'
import { changeQuantity, selectCart, removeFromCart } from '../../services/basket'
import { money } from '../../services/catalog'
import { remoteMode } from '../../services/config'
import {
  addresses,
  type Address,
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
    hints: [] as FreightHint[],
    hintByShop: {} as Record<string, string>,
    hintError: '',
    deliveryAddresses: [] as Address[],
    addressLabels: [] as string[],
    addressId: '',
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
  ownerEra: -1,
  onShow() {
    void this.load()
    void this.loadAddresses()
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
    if (expected !== this.ownerEra) {
      this.ownerEra = expected
      this.setData({
        deliveryAddresses: [],
        addressLabels: [],
        addressId: '',
        hints: [],
        hintByShop: {},
        hintError: '',
      })
    }
    if (remoteMode && !signedIn()) {
      updateBadge(0)
      this.setData({
        shops: [],
        hints: [],
        hintByShop: {},
        deliveryAddresses: [],
        addressLabels: [],
        addressId: '',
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
    this.hintSequence++
    this.setData({
      loading: true,
      loginRequired: false,
      shops: [],
      hints: [],
      hintByShop: {},
      hintError: '',
    })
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
      void this.loadHints()
      updateBadge(lines.reduce((sum, row) => sum + row.count, 0))
    } catch (error) {
      if (!this.alive || sequence !== this.sequence) return
      if (!sameAccount(expected) && signedIn()) return
      this.setData({
        shops: [],
        hints: [],
        hintByShop: {},
        deliveryAddresses: [],
        addressLabels: [],
        addressId: '',
        selectedCount: 0,
        lineCount: 0,
        loginRequired: remoteMode && !signedIn(),
        error: notice || message(error),
      })
    } finally {
      if (this.alive && sequence === this.sequence) this.setData({ loading: false })
    }
  },
  async loadAddresses() {
    if (!remoteMode || !signedIn()) return
    const era = accountEra()
    try {
      const result = (await addresses()).filter((item) => item.usable)
      if (this.alive && sameAccount(era)) {
        this.setData({
          deliveryAddresses: result,
          addressLabels: ['选择收货地址', ...result.map((item) => item.full)],
          addressId:
            result.find((item) => item.id === this.data.addressId)?.id ||
            result.find((item) => item.isDefault === 1)?.id ||
            '',
        })
        void this.loadHints()
      }
    } catch (error) {
      if (this.alive && sameAccount(era)) this.setData({ hintError: message(error) })
    }
  },
  chooseAddress(event: WechatMiniprogram.CustomEvent<{ value: string }>) {
    this.setData({
      addressId: this.data.deliveryAddresses[Number(event.detail.value) - 1]?.id || '',
    })
    void this.loadHints()
  },
  hintSequence: 0,
  async loadHints() {
    const era = accountEra(),
      sequence = ++this.hintSequence
    this.setData({ hints: [], hintByShop: {}, hintError: '' })
    const ids = this.lines()
      .filter((item) => item.selected)
      .map((item) => item.itemId)
    if (!remoteMode || !signedIn() || !ids.length) return
    try {
      const hints = await cartHints(ids, this.data.addressId)
      if (this.alive && sequence === this.hintSequence && sameAccount(era)) {
        const hintByShop: Record<string, string> = {}
        for (const hint of hints) hintByShop[hint.shopId] = hint.text
        this.setData({ hints, hintByShop })
      }
    } catch (error) {
      if (this.alive && sequence === this.hintSequence && sameAccount(era))
        this.setData({ hintError: message(error) })
    }
  },
  async mutate(write: () => unknown) {
    if (this.data.busy || this.data.loading || (remoteMode && !promptLogin())) return
    const expected = accountEra()
    this.hintSequence++
    this.setData({ busy: true, error: '', hints: [], hintByShop: {} })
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
