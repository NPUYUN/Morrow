import { type Product } from '../../services/catalog'
import { refreshStoreBadge } from '../../services/customer'
import { readCategories, readProducts, type Category } from '../../services/storefront'
import { message } from '../../services/transport'

const all = { id: '', name: '全部商品', image: '' }
Page({
  data: {
    categories: [all] as Category[],
    selected: '',
    rootSelected: '',
    roots: [all] as Category[],
    subcategories: [] as Category[],
    breadcrumbs: [] as Category[],
    title: '全部商品',
    products: [] as Product[],
    loading: true,
    loadingMore: false,
    page: 0,
    pages: 0,
    error: '',
    categoryError: '',
  },
  alive: true,
  sequence: 0,
  onLoad() {
    this.alive = true
    void this.loadCategories()
    void this.load()
  },
  onShow() {
    void refreshStoreBadge()
  },
  onUnload() {
    this.alive = false
  },
  async loadCategories() {
    try {
      const data = await readCategories()
      if (this.alive) this.setData({ categories: [all, ...data], roots: [all, ...data.filter(item => item.level === undefined || item.level === 0)], categoryError: '' })
    } catch (error) {
      if (this.alive) this.setData({ categoryError: message(error) })
    }
  },
  select(event: WechatMiniprogram.BaseEvent) {
    const item = this.data.categories.find(
      (row) => row.id === String(event.currentTarget.dataset.id),
    )
    if (!item) return
    const chain: Category[] = [], visited = new Set<string>(); let node: Category | undefined = item
    while (node && node.id && !visited.has(node.id)) { visited.add(node.id); chain.unshift(node); node = this.data.categories.find(parent => parent.id === node?.parentId) }
    this.setData({ selected: item.id, rootSelected: chain[0]?.id || '', title: item.name, subcategories: this.data.categories.filter(child => child.parentId === item.id && child.id), breadcrumbs: chain })
    void this.load()
  },
  load() {
    return this.loadPage(1)
  },
  more() {
    if (!this.data.loading && !this.data.loadingMore && this.data.page < this.data.pages)
      void this.loadPage(this.data.page + 1)
  },
  async loadPage(page: number) {
    const sequence = ++this.sequence
    this.setData({ loading: page === 1, loadingMore: page > 1, error: '' })
    try {
      const selected = this.data.categories.find((item) => item.id === this.data.selected)
      const result = await readProducts({
        categoryId: selected?.id,
        categoryLevel: selected?.level,
        pageNum: page,
      })
      if (this.alive && sequence === this.sequence)
        this.setData({
          products: (page === 1 ? [] : this.data.products).concat(result.products),
          page,
          pages: result.pages,
        })
    } catch (error) {
      if (this.alive && sequence === this.sequence) this.setData({ error: message(error) })
    } finally {
      if (this.alive && sequence === this.sequence)
        this.setData({ loading: false, loadingMore: false })
    }
  },
})
