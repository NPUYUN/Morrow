import { type Product } from '../../services/catalog'
import { refreshStoreBadge } from '../../services/customer'
import {
  readProducts,
  readCategories,
  readHome,
  type StorefrontSection,
  type Category,
  type Banner,
} from '../../services/storefront'
import { message } from '../../services/transport'

Page({
  data: {
    categories: [] as Category[],
    banners: [] as Banner[],
    products: [] as Product[],
    sections: [] as StorefrontSection[],
    homeError: '',
    loading: true,
    loadingMore: false,
    page: 0,
    pages: 0,
    error: '',
  },
  alive: true,
  onLoad() {
    this.alive = true
    void this.load()
  },
  onShow() {
    void refreshStoreBadge()
  },
  onUnload() {
    this.alive = false
  },
  async load() {
    this.setData({ loading: true, error: '' })
    const [products, categories, banners] = await Promise.allSettled([
      readProducts(),
      readCategories(),
      readHome(),
    ])
    if (!this.alive) return
    this.setData({
      loading: false,
      categories:
        categories.status === 'fulfilled'
          ? categories.value
              .filter((item) => item.level === undefined || item.level === 0)
              .slice(0, 8)
          : [],
      banners: banners.status === 'fulfilled' ? banners.value.banners : [],
      sections: banners.status === 'fulfilled' ? banners.value.sections : [],
      homeError: banners.status === 'rejected' ? message(banners.reason) : '',
      products: products.status === 'fulfilled' ? products.value.products : [],
      page: 1,
      pages: products.status === 'fulfilled' ? products.value.pages : 0,
      error: products.status === 'rejected' ? message(products.reason) : '',
    })
  },
  async more() {
    if (
      this.data.loading ||
      this.data.loadingMore ||
      this.data.error ||
      this.data.page >= this.data.pages
    )
      return
    this.setData({ loadingMore: true })
    const page = this.data.page + 1
    try {
      const result = await readProducts({ pageNum: page })
      if (this.alive)
        this.setData({
          products: this.data.products.concat(result.products),
          page,
          pages: result.pages,
        })
    } catch (error) {
      if (this.alive) wx.showToast({ title: message(error), icon: 'none' })
    } finally {
      if (this.alive) this.setData({ loadingMore: false })
    }
  },
  openBanner(event: WechatMiniprogram.BaseEvent) {
    const url = String(event.currentTarget.dataset.url || '')
    if (url) wx.navigateTo({ url })
  },
})
