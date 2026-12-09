import { readShop, readProducts } from '../../services/storefront'
import { type Product } from '../../services/catalog'
import { isId, message } from '../../services/transport'
Page({
  data: {
    shop: null as Awaited<ReturnType<typeof readShop>> | null,
    products: [] as Product[],
    busy: false,
    error: '',
    page: 0,
    pages: 0,
  },
  shopId: '',
  alive: true,
  onLoad(options: Record<string, string>) {
    this.shopId = options.id || ''
    void this.load()
  },
  onUnload() {
    this.alive = false
  },
  async load() {
    if (!isId(this.shopId)) {
      this.setData({ error: '店铺编号无效。' })
      return
    }
    this.setData({ busy: true, error: '' })
    try {
      const shop = await readShop(this.shopId)
      const result = shop.open ? await readProducts({ shopId: this.shopId, pageNum: 1 }) : null
      if (this.alive)
        this.setData({ shop, products: result?.products || [], page: 1, pages: result?.pages || 0 })
    } catch (e) {
      if (this.alive) this.setData({ error: message(e) })
    } finally {
      if (this.alive) this.setData({ busy: false })
    }
  },
  async more() {
    if (this.data.busy || this.data.page >= this.data.pages) return
    this.setData({ busy: true })
    try {
      const result = await readProducts({ shopId: this.shopId, pageNum: this.data.page + 1 })
      if (this.alive)
        this.setData({
          products: this.data.products.concat(result.products),
          page: this.data.page + 1,
          pages: result.pages,
        })
    } catch (e) {
      if (this.alive) this.setData({ error: message(e) })
    } finally {
      if (this.alive) this.setData({ busy: false })
    }
  },
})
