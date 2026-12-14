import { describe, expect, it } from 'vitest'
import { parseReviewPage, parseShopHeader, validPublicId } from './public-commerce'

const review = {
  reviewId: '10',
  spuId: '100',
  nickname: '买家',
  rating: 5,
  liked: false,
  likeCount: 0,
  content: '<script>原样文字</script>',
  images: [],
  createdAt: null,
  merchantReply: null,
  appendContent: null,
  appendImages: [],
  appendCreatedAt: null,
}
const page = { list: [review], total: 1, pages: 1, pageNum: 1, pageSize: 10 }
describe('public commerce boundaries', () => {
  it('keeps Long identifiers exact and rejects unsafe route IDs', () => {
    expect(validPublicId('9223372036854775807')).toBe(true)
    for (const value of ['0', '-1', '01', '1/other', '9223372036854775808'])
      expect(validPublicId(value)).toBe(false)
  })
  it('requires shop identity to match and does not fabricate closed-shop details', () => {
    expect(parseShopHeader({ shopStatus: 0 }, '1')).toMatchObject({ shopStatus: 0, shopName: '' })
    expect(parseShopHeader({ shopStatus: 0, shopId: null }, '1')).toMatchObject({
      shopId: '1',
      shopStatus: 0,
      shopName: '',
    })
    expect(() => parseShopHeader({ shopStatus: 0, shopId: '2' }, '1')).toThrow()
    expect(() => parseShopHeader({ shopStatus: 1, shopId: null, shopName: '无 ID' }, '1')).toThrow()
    expect(() => parseShopHeader({ businessStatus: 'CLOSED', shopId: null }, '1')).toThrow()
    expect(() => parseShopHeader({ shopStatus: 1, shopId: '2', shopName: '别家店' }, '1')).toThrow()
    expect(() => parseShopHeader({ shopStatus: 99 }, '1')).toThrow()
  })
  it('maps the public profile and preserves the legacy open-shop contract', () => {
    const shop = {
      shopId: '1',
      shopName: '课程店',
      description: '店铺介绍',
      logoUrl: 'https://images.example/logo.png',
      businessStatus: 'OPEN',
      servicePromises: [{ code: 'INVOICE_REQUEST', label: '支持发票申请', icon: 'check' }],
    }
    const legacy = {
      shopId: shop.shopId,
      shopName: shop.shopName,
      shopStatus: 1,
      intro: shop.description,
      shopLogo: shop.logoUrl,
      servicePromises: shop.servicePromises,
    }
    expect(parseShopHeader(shop, '1')).toEqual(legacy)
    expect(parseShopHeader(legacy, '1')).toEqual(legacy)
    expect(parseShopHeader({ ...shop, logoUrl: null }, '1').shopLogo).toBe('')
    expect(parseShopHeader({ ...shop, businessStatus: 'CLOSED' }, '1')).toMatchObject({
      shopStatus: 0,
      shopName: '',
      servicePromises: [],
    })
    expect(parseShopHeader({ ...shop, businessStatus: 'NOT_OPEN' }, '1').shopStatus).toBe(-1)
    expect(() => parseShopHeader({ ...shop, businessStatus: 'CLOSED' }, '2')).toThrow()
    expect(() => parseShopHeader({ ...legacy, businessStatus: 'OTHER' }, '1')).toThrow()
  })
  it('retains unknown dates and projects public review fields only', () => {
    const value = parseReviewPage(
      { ...page, list: [{ ...review, userId: 'private', orderItemId: 'private' }] },
      '100',
      1,
    )
    expect(value.list[0]).toMatchObject({
      createdAt: null,
      content: review.content,
      liked: false,
      likeCount: 0,
    })
    expect(value.list[0]).not.toHaveProperty('userId')
    expect(value.list[0]).not.toHaveProperty('orderItemId')
  })
  it('rejects another product, duplicate reviews, invalid scores and mismatched pagination', () => {
    for (const value of [
      { ...page, list: [{ ...review, spuId: '200' }] },
      { ...page, list: [review, review], total: 2 },
      { ...page, list: [{ ...review, rating: 6 }] },
      { ...page, list: [{ ...review, likeCount: -1 }] },
      { ...page, list: [{ ...review, liked: 'true' }] },
      { ...page, pageNum: 2 },
      { ...page, pages: 2 },
    ])
      expect(() => parseReviewPage(value, '100', 1)).toThrow()
  })
})
