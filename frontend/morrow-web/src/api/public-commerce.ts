import { ApiError, request } from './client'
import { validDecimalId } from '../lib/decimal-id'
import { parseAddress, type Address } from './trade'
import type { Product, SearchResult } from './shop'

export interface ShopHeader {
  shopId: string
  shopStatus: number
  shopName: string
  intro: string
  shopLogo: string
  servicePromises: { code: string; label: string; icon: string }[]
}
export interface PublicReview {
  reviewId: string
  spuId: string
  nickname: string
  avatarUrl?: string | null
  rating: number
  content: string
  images: string[]
  createdAt: string | null
  merchantReply: string | null
  appendContent: string | null
  appendImages: string[]
  appendCreatedAt: string | null
  likeCount: number
  liked: boolean
}
export interface ReviewPage {
  list: PublicReview[]
  total: number
  pages: number
  pageNum: number
  pageSize: number
}
export type ReviewSort = 'LATEST' | 'RATING_DESC' | 'RATING_ASC'
export type ReviewRatingGroup = 'POSITIVE' | 'NEUTRAL' | 'NEGATIVE'
export function validPublicId(value: string): boolean {
  return validDecimalId(value)
}
function invalid(): never {
  throw new ApiError('返回的数据不完整，请重新加载。', 'INVALID_RESPONSE', 502)
}
function record(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return invalid()
  return value as Record<string, unknown>
}
function id(value: unknown): string {
  const text = typeof value === 'string' ? value : Number.isSafeInteger(value) ? String(value) : ''
  return validPublicId(text) ? text : invalid()
}
function text(value: unknown): string {
  return typeof value === 'string' ? value : invalid()
}
function optionalText(value: unknown): string | null {
  return value === null || value === undefined ? null : text(value)
}
function integer(value: unknown, min = 0): number {
  return typeof value === 'number' && Number.isSafeInteger(value) && value >= min
    ? value
    : invalid()
}
function images(value: unknown): string[] {
  return Array.isArray(value) && value.every((item) => typeof item === 'string') ? value : invalid()
}
function readShopStatus(row: Record<string, unknown>): number {
  switch (row.businessStatus) {
    case 'OPEN':
      return 1
    case 'CLOSED':
      return 0
    case 'NOT_OPEN':
      return -1
    case undefined:
      if (typeof row.shopStatus === 'number' && [-1, 0, 1, 2, 3].includes(row.shopStatus))
        return row.shopStatus
  }
  return invalid()
}
export function parseShopHeader(value: unknown, requestedId: string): ShopHeader {
  const row = record(value)
  const shopStatus = readShopStatus(row)
  // Legacy closed-shop responses may omit the ID or explicitly serialize it as null.
  if (row.businessStatus !== undefined || row.shopId != null || shopStatus === 1) {
    if (id(row.shopId) !== requestedId) return invalid()
  }
  if (shopStatus !== 1)
    return {
      shopId: requestedId,
      shopStatus,
      shopName: '',
      intro: '',
      shopLogo: '',
      servicePromises: [],
    }
  if (!text(row.shopName).trim()) return invalid()
  return {
    shopId: requestedId,
    shopStatus: 1,
    shopName: text(row.shopName),
    intro: optionalText(row.description ?? row.intro) || '',
    shopLogo: optionalText(row.logoUrl ?? row.shopLogo) || '',
    servicePromises: Array.isArray(row.servicePromises)
      ? row.servicePromises.map((value) => {
          const item = record(value)
          return { code: text(item.code), label: text(item.label), icon: text(item.icon) }
        })
      : [],
  }
}
export function parseReviewPage(value: unknown, spuId: string, pageNum: number): ReviewPage {
  const row = record(value)
  if (!Array.isArray(row.list) || integer(row.pageNum, 1) !== pageNum) return invalid()
  const total = integer(row.total),
    pages = integer(row.pages),
    pageSize = integer(row.pageSize, 1)
  if (pages !== Math.ceil(total / pageSize) || row.list.length > pageSize) return invalid()
  const list = row.list.map((value) => {
    const item = record(value),
      rating = integer(item.rating, 1)
    if (id(item.spuId) !== spuId || rating > 5) return invalid()
    if (typeof item.liked !== 'boolean') return invalid()
    const anonymous = item.anonymous === true || item.nickname === '匿名用户'
    return {
      reviewId: id(item.reviewId),
      spuId,
      nickname: anonymous ? '匿名用户' : text(item.nickname),
      avatarUrl: anonymous ? null : optionalText(item.avatarUrl),
      rating,
      content: text(item.content),
      images: images(item.images),
      createdAt: optionalText(item.createdAt),
      merchantReply: optionalText(item.merchantReply),
      appendContent: optionalText(item.appendContent),
      appendImages: images(item.appendImages),
      appendCreatedAt: optionalText(item.appendCreatedAt),
      likeCount: integer(item.likeCount),
      liked: item.liked,
    }
  })
  if (new Set(list.map((item) => item.reviewId)).size !== list.length) return invalid()
  return { list, total, pages, pageNum, pageSize }
}
export const publicCommerceApi = {
  shop: async (shopId: string, signal?: AbortSignal, spuId?: string) =>
    parseShopHeader(
      await request<unknown>('GET', '/mall4cloud_multishop/ua/shop_detail/head_info', {
        params: { shopId, spuId },
        signal,
      }),
      shopId,
    ),
  products: async (shopId: string, pageNum: number, keyword: string, signal?: AbortSignal) => {
    const result = await request<SearchResult>('GET', '/mall4cloud_search/ua/search/simple_page', {
      params: { shopId, pageNum, pageSize: 20, keyword: keyword || undefined },
      signal,
    })
    if (!result || !Array.isArray(result.list)) return invalid()
    const products: Product[] = result.list.flatMap((group) => {
      if (!Array.isArray(group.spus)) return invalid()
      return group.spus.map((value) => {
        const item = record(value)
        if (id(item.shopId) !== shopId || typeof item.hasStock !== 'boolean') return invalid()
        return {
          spuId: id(item.spuId),
          spuName: text(item.spuName),
          priceFee: integer(item.priceFee),
          mainImgUrl: optionalText(item.mainImgUrl) || '',
          hasStock: item.hasStock,
        }
      })
    })
    return { products, total: integer(result.total), pages: integer(result.pages) }
  },
  reviews: async (
    spuId: string,
    pageNum: number,
    sort: ReviewSort,
    hasImages: boolean,
    ratingGroup: ReviewRatingGroup | undefined,
    signal?: AbortSignal,
  ) =>
    parseReviewPage(
      await request<unknown>(
        'GET',
        `/mall4cloud_product/ua/spu/${encodeURIComponent(spuId)}/reviews`,
        {
          params: {
            pageNum,
            pageSize: 10,
            sort,
            hasImages: hasImages ? true : undefined,
            ratingGroup,
          },
          signal,
        },
      ),
      spuId,
      pageNum,
    ),
  addresses: async (signal?: AbortSignal): Promise<Address[]> => {
    const value = await request<unknown>('GET', '/mall4cloud_user/user_addr/list', { signal })
    if (!Array.isArray(value)) return invalid()
    return value.map(parseAddress)
  },
}
