import { catalogGateway, money, type Product } from '../../services/catalog'
import { addToCart, favorites, toggleFavorite, refreshBadge } from '../../services/basket'
Page({
  data: {
    product: null as Product | null,
    loading: true,
    error: '',
    skuId: '',
    skuName: '',
    priceText: '',
    stock: 0,
    count: 1,
    favorite: false,
  },
  alive: true,
  onLoad(options: Record<string, string | undefined>) {
    this.alive = true
    void this.load(options.id || '')
  },
  onUnload() {
    this.alive = false
  },
  async load(id: string) {
    this.setData({ loading: true, error: '' })
    try {
      const product = await catalogGateway.detail(id)
      if (!this.alive) return
      if (!product) {
        this.setData({ error: '商品不存在或已下架。' })
        return
      }
      const sku = product.skus.find((row) => row.stock > 0) || product.skus[0]!
      this.setData({
        product,
        skuId: sku.id,
        skuName: sku.name,
        priceText: sku.priceText,
        stock: sku.stock,
        favorite: favorites().includes(product.id),
      })
    } catch {
      if (this.alive) this.setData({ error: '商品暂时无法查看，请返回重试。' })
    } finally {
      if (this.alive) this.setData({ loading: false })
    }
  },
  selectSku(event: WechatMiniprogram.BaseEvent) {
    const sku = this.data.product?.skus.find(
      (row) => row.id === String(event.currentTarget.dataset.id),
    )
    if (!sku || sku.stock < 1) return
    this.setData({
      skuId: sku.id,
      skuName: sku.name,
      priceText: money(sku.priceFee),
      stock: sku.stock,
      count: 1,
    })
  },
  changeCount(event: WechatMiniprogram.BaseEvent) {
    const count = this.data.count + Number(event.currentTarget.dataset.delta)
    if (Number.isSafeInteger(count) && count >= 1 && count <= Math.min(this.data.stock, 99))
      this.setData({ count })
  },
  favorite() {
    if (!this.data.product) return
    try {
      this.setData({ favorite: toggleFavorite(this.data.product.id) })
    } catch (error) {
      wx.showToast({ title: error instanceof Error ? error.message : '暂时无法收藏', icon: 'none' })
    }
  },
  add() {
    try {
      addToCart(this.data.skuId, this.data.count)
      refreshBadge()
      wx.showToast({ title: '已加入购物车', icon: 'success' })
    } catch (error) {
      wx.showToast({
        title: error instanceof Error ? error.message : '暂时无法加入购物车',
        icon: 'none',
      })
    }
  },
  buy() {
    if (this.data.stock < 1) return
    wx.navigateTo({
      url: `/pages/checkout/checkout?skuId=${encodeURIComponent(this.data.skuId)}&count=${this.data.count}`,
    })
  },
  toCart() {
    wx.switchTab({ url: '/pages/cart/cart' })
  },
})
