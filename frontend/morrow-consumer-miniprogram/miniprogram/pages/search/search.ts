import { categories, catalogGateway, type Product, type CatalogQuery } from '../../services/catalog'
import { favorites } from '../../services/basket'
const historyKey = 'morrow.consumerMini.prototype.search.v1'
Page({
  data: {
    keyword: '',
    categoryId: '',
    categoryName: '',
    sort: 'default',
    products: [] as Product[],
    loading: false,
    error: '',
    searched: false,
    history: [] as string[],
    favoriteMode: false,
  },
  alive: true,
  sequence: 0,
  onLoad(options: Record<string, string | undefined>) {
    this.alive = true
    let keyword = options.keyword || ''
    try {
      keyword = decodeURIComponent(keyword)
    } catch {
      /* Keep malformed input editable. */
    }
    const category = categories.find((row) => row.id === options.categoryId)
    let history: unknown = []
    try {
      history = wx.getStorageSync(historyKey)
    } catch {
      /* Optional local search history. */
    }
    this.setData({
      categoryId: category?.id || '',
      categoryName: category?.name || '',
      keyword: keyword.slice(0, 40),
      favoriteMode: options.favorites === 'true',
      history: Array.isArray(history)
        ? history
            .filter((text): text is string => typeof text === 'string' && text.length <= 40)
            .slice(0, 6)
        : [],
    })
    if (category || this.data.keyword || this.data.favoriteMode) void this.search()
  },
  onShow() {
    if (this.data.favoriteMode) void this.search()
  },
  onUnload() {
    this.alive = false
  },
  input(event: WechatMiniprogram.CustomEvent<{ value: string }>) {
    this.setData({ keyword: event.detail.value.slice(0, 40) })
  },
  chooseWord(event: WechatMiniprogram.BaseEvent) {
    this.setData({ keyword: String(event.currentTarget.dataset.word || '').slice(0, 40) })
    void this.search()
  },
  changeSort(event: WechatMiniprogram.BaseEvent) {
    const sort = String(event.currentTarget.dataset.sort)
    if (!['default', 'price-asc', 'price-desc'].includes(sort)) return
    this.setData({ sort })
    void this.search()
  },
  clearCategory() {
    this.setData({ categoryId: '', categoryName: '' })
    void this.search()
  },
  async search() {
    const sequence = ++this.sequence,
      keyword = this.data.keyword.trim()
    this.setData({ loading: true, searched: true, error: '', keyword })
    if (keyword && !this.data.favoriteMode) {
      const history = [keyword, ...this.data.history.filter((text) => text !== keyword)].slice(0, 6)
      this.setData({ history })
      try {
        wx.setStorageSync(historyKey, history)
      } catch {
        /* Search remains usable without persistence. */
      }
    }
    try {
      const rows = await catalogGateway.list({
        keyword,
        categoryId: this.data.categoryId,
        sort: this.data.sort as CatalogQuery['sort'],
      })
      const ids = favorites(),
        products = this.data.favoriteMode ? rows.filter((row) => ids.includes(row.id)) : rows
      if (this.alive && sequence === this.sequence) this.setData({ products })
    } catch {
      if (this.alive && sequence === this.sequence)
        this.setData({ error: '搜索暂时无法完成，请重试。' })
    } finally {
      if (this.alive && sequence === this.sequence) this.setData({ loading: false })
    }
  },
})
