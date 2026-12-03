import {
  cart,
  changeQuantity,
  selectCart,
  removeFromCart,
  refreshBadge,
  type CartLine,
} from '../../services/basket'
import { money } from '../../services/catalog'
interface CartShop {
  id: string
  name: string
  lines: CartLine[]
}
Page({
  data: {
    shops: [] as CartShop[],
    lineCount: 0,
    selectedCount: 0,
    totalText: '0.00',
    allSelected: false,
    error: '',
  },
  onShow() {
    this.load()
  },
  load() {
    const rows = cart(),
      map = new Map<string, CartShop>()
    for (const row of rows) {
      if (!map.has(row.product.shopId))
        map.set(row.product.shopId, {
          id: row.product.shopId,
          name: row.product.shopName,
          lines: [],
        })
      map.get(row.product.shopId)!.lines.push(row)
    }
    const chosen = rows.filter((row) => row.selected)
    this.setData({
      shops: [...map.values()],
      lineCount: rows.length,
      error: '',
      selectedCount: chosen.reduce((sum, row) => sum + row.count, 0),
      totalText: money(chosen.reduce((sum, row) => sum + row.lineFee, 0)),
      allSelected: rows.length > 0 && chosen.length === rows.length,
    })
    refreshBadge()
  },
  toggle(event: WechatMiniprogram.CustomEvent<{ value: string[] }>) {
    try {
      selectCart(String(event.currentTarget.dataset.id), event.detail.value.length > 0)
      this.load()
    } catch (error) {
      this.setData({ error: error instanceof Error ? error.message : '选择未保存，请重试。' })
    }
  },
  selectAll(event: WechatMiniprogram.CustomEvent<{ value: string[] }>) {
    try {
      selectCart(null, event.detail.value.length > 0)
      this.load()
    } catch (error) {
      this.setData({ error: error instanceof Error ? error.message : '选择未保存，请重试。' })
    }
  },
  quantity(event: WechatMiniprogram.BaseEvent) {
    const id = String(event.currentTarget.dataset.id),
      row = cart().find((item) => item.skuId === id)
    if (!row) return
    try {
      changeQuantity(id, row.count + Number(event.currentTarget.dataset.delta))
      this.load()
    } catch (error) {
      this.setData({ error: error instanceof Error ? error.message : '数量未保存，请重试。' })
    }
  },
  remove(event: WechatMiniprogram.BaseEvent) {
    const id = String(event.currentTarget.dataset.id)
    wx.showModal({
      title: '移除商品',
      content: '确认将这件商品移出购物车？',
      confirmText: '移除',
      confirmColor: '#bd3d26',
      success: (result) => {
        if (!result.confirm) return
        try {
          removeFromCart(id)
          this.load()
        } catch (error) {
          this.setData({ error: error instanceof Error ? error.message : '移除未完成，请重试。' })
        }
      },
    })
  },
  checkout() {
    if (this.data.selectedCount) wx.navigateTo({ url: '/pages/checkout/checkout' })
  },
})
