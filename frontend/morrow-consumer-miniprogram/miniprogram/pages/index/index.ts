import { categories, catalogGateway, type Product } from '../../services/catalog'
import { refreshBadge } from '../../services/basket'
Page({
  data: { categories, products: [] as Product[], loading: true, error: '' },
  alive: true,
  onLoad() {
    this.alive = true
    void this.load()
  },
  onShow() {
    refreshBadge()
  },
  onUnload() {
    this.alive = false
  },
  async load() {
    this.setData({ loading: true, error: '' })
    try {
      const products = await catalogGateway.list()
      if (this.alive) this.setData({ products })
    } catch {
      if (this.alive) this.setData({ error: '商品暂时无法显示，请重试。' })
    } finally {
      if (this.alive) this.setData({ loading: false })
    }
  },
})
