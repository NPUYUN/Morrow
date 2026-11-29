import { request } from './client'

export type Id = string | number
export interface Category {
  categoryId: Id
  name: string
  parentId?: Id
  level?: number
  imgUrl?: string
  categories?: Category[]
}
export interface Product {
  spuId: Id
  spuName: string
  priceFee: number
  marketPriceFee?: number
  mainImgUrl: string
  hasStock: boolean
  saleNum?: number
}
export interface Sku {
  skuId: Id
  skuName: string
  stock: number
  priceFee: number
  marketPriceFee?: number
  imgUrl?: string
  properties?: string
}
export interface ProductDetail {
  marketPriceFee?: number
  shopId?: Id
  attributes?: { name: string; value: string }[]
  reviews?: { id: string; nickname: string; rating: number; content: string; date: string }[]
  spuId: Id
  name: string
  sellingPoint?: string
  priceFee: number
  mainImgUrl: string
  imgUrls?: string
  detail?: string
  totalStock: number
  saleNum?: number
  skus: Sku[]
}
export interface SearchGroup {
  spus?: Product[]
}
export interface SearchResult {
  list: SearchGroup[]
  pages: number
  total: number
}
export interface CartItem {
  cartItemId: Id
  spuId: Id
  skuId: Id
  spuName: string
  skuName: string
  imgUrl: string
  count: number
  isChecked: number
  skuPriceFee: number
  totalAmount: number
}
export interface CartShop {
  shopId: Id
  shopName: string
  shopCartItem: CartItem[]
}
export interface Cart {
  shopCarts: CartShop[]
  totalMoney: number
}
export interface Banner {
  imgUrl: string
  spuId?: Id
  title?: string
}
const product = '/mall4cloud_product'
const operation = '/mall4cloud_multishop'

export const shopApi = {
  search: (params: object, signal?: AbortSignal) =>
    request<SearchResult>('GET', '/mall4cloud_search/ua/search/simple_page', { params, signal }),
  categories: async () => {
    const tree = await request<Category[]>('GET', `${product}/ua/category/shop_category_list`, {
      params: { shopId: 0 },
    })
    const flatten = (nodes: Category[]): Category[] =>
      nodes.flatMap((node) => [node, ...flatten(node.categories || [])])
    return flatten(tree || [])
  },
  hotSearch: () =>
    request<{ content: string }[]>('GET', `${operation}/ua/app/hot_search/list`, {
      params: { shopId: 0 },
    }),
  banners: () =>
    request<Banner[]>('GET', `${operation}/ua/index_img/list`, { params: { shopId: 0 } }),
  product: (spuId: Id, signal?: AbortSignal) =>
    request<ProductDetail>('GET', `${product}/ua/spu/prod_info`, { params: { spuId }, signal }),
  cart: () => request<Cart>('GET', `${product}/a/shop_cart/info`),
  changeCart: (data: { spuId: Id; skuId: Id; count: number; shopCartItemId?: Id }) =>
    request<void>('POST', `${product}/a/shop_cart/change_item`, { data }),
  checkCart: (data: { shopCartItemId: Id; isChecked: number }[]) =>
    request<void>('POST', `${product}/a/shop_cart/check_items`, { data }),
  deleteCart: (ids: Id[]) =>
    request<void>('DELETE', `${product}/a/shop_cart/delete_item`, { data: ids }),
  login: (principal: string, credentials: string) =>
    request<{ accessToken: string; expiresIn: number }>('POST', '/mall4cloud_auth/ua/login', {
      data: { principal, credentials, sysType: 0 },
    }),
  logout: () => request<void>('POST', '/mall4cloud_auth/login_out'),
}
