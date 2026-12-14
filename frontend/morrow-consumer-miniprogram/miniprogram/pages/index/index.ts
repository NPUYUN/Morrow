import { type Product } from '../../services/catalog'
import { refreshStoreBadge } from '../../services/customer'
import {
  readProducts,
  readCategories,
  readHome,
  readNotices,
  type StorefrontSection,
  type Category,
  type Banner,
} from '../../services/storefront'
import { message } from '../../services/transport'

Page({
  data: {
    notices: [] as Awaited<ReturnType<typeof readNotices>>,
    noticeError: '',
    categories: [] as Category[],
    banners: [] as Banner[],
    sideBanners: [] as Banner[],
    floorBanners: [] as Banner[],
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
  generation: 0,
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
    const generation = ++this.generation
    this.setData({
      loading: true,
      error: '',
      sections: [],
      banners: [],
      sideBanners: [],
      floorBanners: [],
    })
    const [products, categories, banners, notices] = await Promise.allSettled([
      readProducts(),
      readCategories(),
      readHome(),
      readNotices(),
    ])
    if (!this.alive || generation !== this.generation) return
    this.setData({
      loading: false,
      notices: notices.status === 'fulfilled' ? notices.value : [],
      noticeError: notices.status === 'rejected' ? message(notices.reason) : '',
      categories:
        categories.status === 'fulfilled'
          ? categories.value
              .filter((item) => item.level === undefined || item.level === 0)
              .slice(0, 6)
          : [],
      banners:
        banners.status === 'fulfilled'
          ? banners.value.banners.filter((item) => item.position === 'HERO')
          : [],
      sideBanners:
        banners.status === 'fulfilled'
          ? banners.value.banners.filter(
              (item) => item.position === 'SIDE_A' || item.position === 'SIDE_B',
            )
          : [],
      floorBanners:
        banners.status === 'fulfilled'
          ? banners.value.banners.filter((item) => item.position === 'FLOOR')
          : [],
      sections: banners.status === 'fulfilled' ? banners.value.sections : [],
      homeError: banners.status === 'rejected' ? message(banners.reason) : '',
      products: products.status === 'fulfilled' ? products.value.products : [],
      page: 1,
      pages: products.status === 'fulfilled' ? products.value.pages : 0,
      error: products.status === 'rejected' ? message(products.reason) : '',
    })
    if (
      banners.status === 'fulfilled' &&
      !banners.value.configured &&
      categories.status === 'fulfilled'
    ) {
      const targets = categories.value.filter((item) => item.level === 0).slice(0, 3)
      const results = await Promise.allSettled(
        targets.map((item) => readProducts({ categoryId: item.id, categoryLevel: 0 })),
      )
      if (this.alive && generation === this.generation)
        this.setData({
          sections: targets.map((category, index) => {
            const result = results[index]
            const products = result.status === 'fulfilled' ? result.value.products.slice(0, 4) : []
            return {
              id: category.id,
              title: category.name,
              subtitle: '',
              state:
                result.status === 'rejected'
                  ? 'UNAVAILABLE'
                  : products.length
                    ? 'AVAILABLE'
                    : 'EMPTY',
              products,
            }
          }),
        })
    }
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
