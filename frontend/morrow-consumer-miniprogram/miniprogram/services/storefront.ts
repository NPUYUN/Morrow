import { categories, catalogGateway, money, type CatalogQuery, type Product } from './catalog'
import { favorites } from './basket'
import { remoteMode } from './config'
import { protectedRequest, signedIn } from './session'
import {
  id,
  integer,
  invalid,
  optionalText,
  publicImage,
  request,
  row,
  rows,
  string,
} from './transport'

const productsPath = '/mall4cloud_product'
const shopPath = '/mall4cloud_multishop'
const favoritesPath = productsPath + '/a/favorites'
export type Category = {
  id: string
  name: string
  image: string
  level?: number
  parentId?: string
}
export interface Shop {
  id: string
  name: string
  logo: string
  description: string
  open: boolean
}
export interface Banner {
  position: string
  image: string
  title: string
  url: string
}
export interface PublicReview {
  liked: boolean
  likeCount: number
  id: string
  nickname: string
  rating: number
  content: string
  merchantReply: string
  appendContent: string
}

function categoriesFrom(values: unknown, parentId = '0'): Category[] {
  return rows(values).flatMap((value) => {
    const item = row(value)
    const category = {
      id: id(item.categoryId),
      parentId:
        item.parentId == null ? parentId : String(item.parentId) === '0' ? '0' : id(item.parentId),
      name: string(item.name),
      image: publicImage(item.imgUrl),
      level: integer(item.level),
    }
    return [category, ...categoriesFrom(item.categories ?? [], category.id)]
  })
}

export function readCategories(): Promise<Category[]> {
  return remoteMode
    ? request('GET', productsPath + '/ua/category/shop_category_list', {
        query: { shopId: 0 },
      }).then(categoriesFrom)
    : Promise.resolve(categories)
}

function price(value: unknown): number {
  return value === null || value === undefined ? -1 : integer(value)
}

export function card(value: unknown): Product {
  const item = row(value)
  const priceFee = price(item.priceFee)
  return {
    id: id(item.spuId),
    title: optionalText(item.spuName ?? item.name) || '商品不可用',
    image: publicImage(item.mainImgUrl),
    categoryId: item.categoryId ? id(item.categoryId) : '',
    shopId: item.shopId ? id(item.shopId) : '',
    shopName: optionalText(item.shopName),
    priceFee,
    priceText: money(priceFee),
    description: '',
    attributes: [],
    skus: [],
    hasStock: item.hasStock === true,
    saleStatus: optionalText(item.saleStatus ?? item.status),
    unavailableReason: optionalText(item.unavailableReason),
  }
}

export async function readProducts(
  query: CatalogQuery = {},
): Promise<{ products: Product[]; pages: number }> {
  if (!remoteMode) return { products: await catalogGateway.list(query), pages: 1 }
  let level = query.categoryLevel
  if (query.categoryId && level === undefined) {
    level = (await readCategories()).find(({ id }) => id === query.categoryId)?.level
    if (level === undefined) throw new Error('所选分类暂不可用，请重新选择。')
  }
  const page = row(
    await request('GET', '/mall4cloud_search/ua/search/simple_page', {
      query: {
        pageNum: query.pageNum ?? 1,
        pageSize: 20,
        keyword: query.keyword || undefined,
        shopId: query.shopId || undefined,
        sort: query.sort === 'price-asc' ? 5 : query.sort === 'price-desc' ? 4 : undefined,
        primaryCategoryId: level === 0 ? query.categoryId : undefined,
        secondaryCategoryId: level === 1 ? query.categoryId : undefined,
        categoryId: level !== undefined && level >= 2 ? query.categoryId : undefined,
      },
    }),
  )
  return {
    products: rows(page.list).flatMap((value) => rows(row(value).spus).map(card)),
    pages: integer(page.pages),
  }
}

export async function readProduct(spuId: string): Promise<Product | null> {
  if (!remoteMode) return catalogGateway.detail(spuId)
  const value = row(
    await request('GET', productsPath + '/ua/spu/prod_info', { query: { spuId: id(spuId) } }),
  )
  const product = card(value)
  if (product.id !== spuId) return invalid()
  const gallery = (
    Array.isArray(value.images) ? value.images : optionalText(value.imgUrls).split(',')
  )
    .map(publicImage)
    .filter(Boolean)
  const skuList = Array.isArray(value.skus) ? value.skus : []
  const attributes = Array.isArray(value.attributes)
    ? value.attributes
    : Array.isArray(value.spuAttrValues)
      ? value.spuAttrValues
      : []
  return {
    ...product,
    saleStatus: optionalText(value.saleStatus),
    supportsSevenDay: typeof value.supportsSevenDay === 'boolean' ? value.supportsSevenDay : null,
    primaryCategoryId: value.primaryCategoryId == null ? undefined : id(value.primaryCategoryId),
    gallery: [...new Set([product.image, ...gallery].filter(Boolean))],
    description: optionalText(value.detail)
      .replace(/<\/(?:p|li|div)>|<br\s*\/?>/gi, '\n')
      .replace(/<[^>]*>/g, ' ')
      .replace(/&nbsp;/g, ' ')
      .trim(),
    attributes: attributes
      .map((attribute) => {
        const item = row(attribute)
        return {
          label: optionalText(item.name ?? item.attrName),
          value: optionalText(item.value ?? item.attrValueName),
        }
      })
      .filter((item) => item.label && item.value),
    skus: skuList.map((item) => {
      const sku = row(item)
      const priceFee = price(sku.priceFee)
      return {
        id: id(sku.skuId),
        name: string(sku.skuName),
        priceFee,
        priceText: money(priceFee),
        stock: integer(sku.stock),
      }
    }),
  }
}

export async function readHotWords(): Promise<string[]> {
  if (!remoteMode) return ['耳机', '腕表', '咖啡', '运动鞋']
  return rows(await request('GET', shopPath + '/ua/app/hot_search/list', { query: { shopId: 0 } }))
    .map((item) => optionalText(row(item).content))
    .filter(Boolean)
    .slice(0, 12)
}

export interface StorefrontSection {
  id: string
  title: string
  subtitle: string
  state: string
  products: Product[]
}
export async function readHome(
  shopId = '0',
): Promise<{ configured: boolean; banners: Banner[]; sections: StorefrontSection[] }> {
  if (!remoteMode) return { configured: false, banners: [], sections: [] }
  const home = row(
    await request('GET', shopPath + '/ua/storefront/home', { query: { shopId, client: 'MINI' } }),
  )
  return {
    configured: home.configured === true,
    banners: rows(home.banners).flatMap((value) => {
      const item = row(value),
        image = publicImage(item.imgUrl)
      if (!image) return []
      const target = item.linkValue
      const url =
        item.linkType === 'SPU' && target
          ? '/pages/product/product?id=' + id(target)
          : item.linkType === 'CATEGORY' && target
            ? '/pages/search/search?categoryId=' + id(target)
            : ''
      return [
        {
          image,
          title: optionalText(item.title),
          url,
          position: optionalText(item.position) || 'HERO',
        },
      ]
    }),
    sections: rows(home.sections).map((value) => {
      const item = row(value)
      if (!['AVAILABLE', 'EMPTY', 'UNAVAILABLE'].includes(String(item.state))) return invalid()
      return {
        id: id(item.sectionId),
        title: string(item.title),
        subtitle: optionalText(item.subtitle),
        state: String(item.state),
        products: rows(item.products).map(card),
      }
    }),
  }
}
export async function readBanners(): Promise<Banner[]> {
  return (await readHome()).banners
}

function shop(value: unknown, requestedId?: string): Shop {
  const item = row(value)
  const open = item.businessStatus === 'OPEN' || item.shopStatus === 1
  const shopId = item.shopId == null && !open && requestedId ? requestedId : id(item.shopId)
  if (requestedId && requestedId !== shopId) return invalid()
  return {
    id: shopId,
    name: optionalText(item.shopName),
    logo: publicImage(item.logoUrl ?? item.shopLogo),
    description: optionalText(item.description ?? item.intro),
    open,
  }
}

export async function readShop(shopId: string) {
  return shop(
    await request('GET', shopPath + '/ua/shop_detail/head_info', { query: { shopId: id(shopId) } }),
    shopId,
  )
}

export async function searchShops(keyword: string, pageNum = 1) {
  const page = row(
    await request('GET', shopPath + '/ua/shops/page', {
      query: { keyword, pageNum, pageSize: 20 },
    }),
  )
  return { shops: rows(page.list).map((entry) => shop(entry)), pages: integer(page.pages) }
}

export async function readReviews(spuId: string, pageNum = 1) {
  const page = row(
    await (signedIn() ? protectedRequest : request)(
      'GET',
      productsPath + '/ua/spu/' + id(spuId) + '/reviews',
      {
        query: { pageNum, pageSize: 10, sort: 'LATEST' },
      },
    ),
  )
  return rows(page.list).map((value): PublicReview => {
    const item = row(value)
    const rating = integer(item.rating, 1)
    if (id(item.spuId) !== spuId || rating > 5) return invalid()
    return {
      id: id(item.reviewId),
      nickname: string(item.nickname),
      rating,
      liked: item.liked === true,
      likeCount: integer(item.likeCount),
      content: string(item.content),
      merchantReply: optionalText(item.merchantReply),
      appendContent: optionalText(item.appendContent),
    }
  })
}

export async function favoritePage(pageNum = 1) {
  if (!remoteMode) {
    const saved = favorites()
    return {
      products: (await catalogGateway.list()).filter((product) => saved.includes(product.id)),
      pages: 1,
      total: saved.length,
    }
  }
  const page = row(
    await protectedRequest('GET', favoritesPath + '/page', { query: { pageNum, pageSize: 20 } }),
  )
  return {
    products: rows(page.list).map(card),
    pages: integer(page.pages),
    total: integer(page.total),
  }
}

async function favoriteResult(spuId: string, value: unknown) {
  const item = row(value)
  if (id(item.spuId) !== spuId || typeof item.selected !== 'boolean') return invalid()
  return item.selected
}

export async function readFavorite(spuId: string) {
  return favoriteResult(spuId, await protectedRequest('GET', favoritesPath + '/' + id(spuId)))
}

export async function setFavorite(spuId: string, selected: boolean) {
  return favoriteResult(
    spuId,
    await protectedRequest('PUT', favoritesPath, { data: { spuId: id(spuId), selected } }),
  )
}

export async function readNotices() {
  if (!remoteMode) return []
  const site = row(await request('GET', '/mall4cloud_platform/ua/site-config'))
  return rows(site.notices).map((value) => {
    const notice = row(value)
    return {
      id: id(notice.noticeId),
      title: string(notice.title),
      content: string(notice.content).replace(/<[^>]*>/g, ''),
    }
  })
}
