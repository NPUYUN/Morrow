import { type Product, type CatalogQuery } from '../../services/catalog'
import { remoteMode } from '../../services/config'
import { accountEra, promptLogin, sameAccount, signedIn } from '../../services/session'
import {
  favoritePage,
  readCategories,
  readHotWords,
  readProducts,
  searchShops,
  type Shop,
} from '../../services/storefront'
import { isId, message, queryText } from '../../services/transport'

const historyKey = remoteMode
  ? 'morrow.consumerMini.remote.search.v1'
  : 'morrow.consumerMini.prototype.search.v1'
Page({
  data: {
    remoteMode,
    keyword: '',
    categoryId: '',
    categoryName: '',
    sort: 'default',
    products: [] as Product[],
    shops: [] as Shop[],
    type: 'products',
    loading: false,
    loadingMore: false,
    error: '',
    searched: false,
    loginRequired: false,
    page: 0,
    pages: 0,
    history: [] as string[],
    hotWords: [] as string[],
    favoriteMode: false,
  },
  alive: true,
  sequence: 0,
  onLoad(options: Record<string, string | undefined>) {
    this.alive = true
    const keyword = queryText(options.keyword).slice(0, 40)
    const categoryId = isId(options.categoryId || '') ? options.categoryId! : ''
    let history: unknown
    try {
      history = wx.getStorageSync(historyKey)
    } catch {
      /* Optional search history. */
    }
    this.setData({
      categoryId,
      keyword,
      favoriteMode: options.favorites === 'true',
      history: Array.isArray(history)
        ? history
            .filter((value): value is string => typeof value === 'string' && value.length <= 40)
            .slice(0, 6)
        : [],
    })
    if (categoryId)
      void readCategories()
        .then((list) => {
          if (this.alive && this.data.categoryId === categoryId)
            this.setData({ categoryName: list.find((item) => item.id === categoryId)?.name || '' })
        })
        .catch(() => undefined)
    if (!this.data.favoriteMode) {
      void readHotWords()
        .then((hotWords) => {
          if (this.alive) this.setData({ hotWords })
        })
        .catch(() => undefined)
      if (keyword || categoryId) void this.search()
    }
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
  changeType(event: WechatMiniprogram.BaseEvent) {
    const type = String(event.currentTarget.dataset.type)
    if ((type !== 'products' && type !== 'shops') || type === this.data.type) return
    this.setData({ type })
    void this.search()
  },
  clearCategory() {
    this.setData({ categoryId: '', categoryName: '' })
    void this.search()
  },
  login() {
    promptLogin()
  },
  search() {
    return this.loadPage(1)
  },
  more() {
    if (!this.data.loading && !this.data.loadingMore && this.data.page < this.data.pages)
      void this.loadPage(this.data.page + 1)
  },
  async loadPage(page: number) {
    const sequence = ++this.sequence,
      account = accountEra()
    const keyword = this.data.keyword.trim(),
      favoriteMode = this.data.favoriteMode
    if (favoriteMode && remoteMode && !signedIn()) {
      this.setData({
        loginRequired: true,
        products: [],
        page: 0,
        pages: 0,
        loading: false,
        error: '',
        searched: true,
      })
      return
    }
    this.setData({
      loading: page === 1,
      loadingMore: page > 1,
      loginRequired: false,
      searched: true,
      error: '',
      keyword,
    })
    if (page === 1) this.setData({ products: [], shops: [] })
    if (page === 1 && keyword && !favoriteMode) {
      const history = [keyword, ...this.data.history.filter((text) => text !== keyword)].slice(0, 6)
      this.setData({ history })
      try {
        wx.setStorageSync(historyKey, history)
      } catch {
        /* Browsing works without storage. */
      }
    }
    const current = () =>
      this.alive && sequence === this.sequence && (!favoriteMode || sameAccount(account))
    try {
      if (favoriteMode) {
        const res = await favoritePage(page)
        if (current())
          this.setData({
            products: this.data.products.concat(res.products),
            page,
            pages: res.pages,
          })
      } else if (this.data.type === 'shops') {
        const res = await searchShops(keyword, page)
        if (current())
          this.setData({ shops: this.data.shops.concat(res.shops), page, pages: res.pages })
      } else {
        const res = await readProducts({
          keyword,
          categoryId: this.data.categoryId,
          sort: this.data.sort as CatalogQuery['sort'],
          pageNum: page,
        })
        if (current())
          this.setData({
            products: this.data.products.concat(res.products),
            page,
            pages: res.pages,
          })
      }
    } catch (error) {
      if (current()) this.setData({ error: message(error) })
      else if (this.alive && sequence === this.sequence && !signedIn())
        this.setData({ products: [], loginRequired: true })
    } finally {
      if (this.alive && sequence === this.sequence)
        this.setData({ loading: false, loadingMore: false })
    }
  },
})
