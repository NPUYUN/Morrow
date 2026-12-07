import { categories, catalogGateway, type Product } from '../../services/catalog'
import { refreshBadge } from '../../services/basket'
Page({
  data: {
    categories: [{ id: '', name: '全部商品', image: '' }, ...categories],
    selected: '',
    title: '全部商品',
    products: [] as Product[],
    loading: true,
    error: '',
  },
  alive: true,
  sequence: 0,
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
  select(event: WechatMiniprogram.BaseEvent) {
    const item = this.data.categories.find(
      (row) => row.id === String(event.currentTarget.dataset.id),
    )
    if (!item) return
    this.setData({ selected: item.id, title: item.name })
    void this.load()
  },
  async load() {
    const sequence = ++this.sequence
    this.setData({ loading: true, error: '' })
    try {
      const products = await catalogGateway.list({ categoryId: this.data.selected })
      if (this.alive && sequence === this.sequence) this.setData({ products })
    } catch {
      if (this.alive && sequence === this.sequence)
        this.setData({ error: '分类商品暂时无法显示，请重试。' })
    } finally {
      if (this.alive && sequence === this.sequence) this.setData({ loading: false })
    }
  },
})
