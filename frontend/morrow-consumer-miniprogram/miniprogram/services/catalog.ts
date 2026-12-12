export interface Sku {
  id: string
  name: string
  priceFee: number
  priceText: string
  stock: number
}
export interface Product {
  id: string
  title: string
  image: string
  categoryId: string
  shopId: string
  shopName: string
  priceFee: number
  priceText: string
  description: string
  attributes: { label: string; value: string }[]
  skus: Sku[]
  gallery?: string[]
  saleStatus?: string
  unavailableReason?: string
  hasStock?: boolean
  supportsSevenDay?: boolean | null
  primaryCategoryId?: string
}
export const money = (value: number) =>
  Number.isSafeInteger(value) && value >= 0
    ? `${Math.floor(value / 100)}.${String(value % 100).padStart(2, '0')}`
    : '—'
export const categories = [
  { id: '10', name: '耳机音响', image: '/assets/products/headphones.jpg' },
  { id: '11', name: '腕表配饰', image: '/assets/products/watch.jpg' },
  { id: '12', name: '服饰鞋包', image: '/assets/products/sneakers.jpg' },
  { id: '13', name: '摄影设备', image: '/assets/products/camera.jpg' },
  { id: '14', name: '美妆香氛', image: '/assets/products/perfume.jpg' },
  { id: '15', name: '食品饮品', image: '/assets/products/coffee.jpg' },
]
const names = [
  '轻盈头戴式耳机',
  '简约通勤腕表',
  '轻量透气运动鞋',
  '便携随拍相机',
  '清新淡香水 50ml',
  '手冲咖啡风味拼配',
]
const fees = [29900, 18900, 23900, 129900, 15900, 8900]
const descriptions = [
  '柔软耳罩与可调节头梁，适合通勤和日常聆听。包装内容以所选规格为准。',
  '简洁表盘搭配日常表带。取下后保持干燥，避免与硬物摩擦。',
  '透气织物鞋面，适合日常步行。清洁后置于通风处自然晾干。',
  '便携机身记录生活片段。套装配置以所选规格为准，使用前阅读随附说明。',
  '50ml日常香氛。避开眼周与破损皮肤，置于阴凉处保存。',
  '独立包装便于取用。可根据口味调整粉水比例，开封后密封避光保存。',
]
// Isolated prototype view models. They are not v1 network DTOs or server stock facts.
const products: Product[] = categories.map((category, index) => {
  const priceFee = fees[index]!,
    base = 201 + index * 3
  return {
    id: String(101 + index),
    title: names[index]!,
    image: category.image,
    categoryId: category.id,
    shopId: index % 2 ? '2' : '1',
    shopName: index % 2 ? '日常生活馆' : '晨光数码与生活',
    priceFee,
    priceText: money(priceFee),
    description: descriptions[index]!,
    attributes: [
      { label: '款式', value: '标准款 / 礼盒装' },
      { label: '产地', value: '中国' },
      { label: '包装', value: '独立包装' },
    ],
    skus: [
      { id: String(base), name: '标准款', priceFee, priceText: money(priceFee), stock: 20 },
      {
        id: String(base + 1),
        name: '礼盒装',
        priceFee: priceFee + 3000,
        priceText: money(priceFee + 3000),
        stock: 8,
      },
      {
        id: String(base + 2),
        name: '限定款',
        priceFee: priceFee + 5000,
        priceText: money(priceFee + 5000),
        stock: 0,
      },
    ],
  }
})
export const localProduct = (id: string) => products.find((product) => product.id === id)
export function localSku(id: string) {
  for (const product of products) {
    const sku = product.skus.find((item) => item.id === id)
    if (sku) return { product, sku }
  }
  return undefined
}
export interface CatalogQuery {
  keyword?: string
  categoryId?: string
  categoryLevel?: number
  shopId?: string
  pageNum?: number
  sort?: 'default' | 'price-asc' | 'price-desc'
}
export interface CatalogGateway {
  list(query?: CatalogQuery): Promise<Product[]>
  detail(id: string): Promise<Product | null>
}
export const catalogGateway: CatalogGateway = {
  async list(query = {}) {
    const term = (query.keyword || '').trim().toLocaleLowerCase()
    const rows = products.filter(
      (product) =>
        (!query.categoryId || product.categoryId === query.categoryId) &&
        (!term || `${product.title} ${product.description}`.toLocaleLowerCase().includes(term)),
    )
    if (query.sort === 'price-asc') rows.sort((a, b) => a.priceFee - b.priceFee)
    if (query.sort === 'price-desc') rows.sort((a, b) => b.priceFee - a.priceFee)
    return rows.map((product) => ({ ...product, skus: product.skus.map((sku) => ({ ...sku })) }))
  },
  async detail(id) {
    const product = localProduct(id)
    return product ? { ...product, skus: product.skus.map((sku) => ({ ...sku })) } : null
  },
}
export const dataMode = 'prototype' as const
