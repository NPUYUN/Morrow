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
    expect(() => parseShopHeader({ shopStatus: 1, shopId: '2', shopName: '别家店' }, '1')).toThrow()
    expect(() => parseShopHeader({ shopStatus: 99 }, '1')).toThrow()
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
