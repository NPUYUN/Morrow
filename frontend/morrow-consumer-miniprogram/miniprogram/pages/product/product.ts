import {
  productCoupons,
  servicePromises,
  claimCoupon,
  type ProductCoupon,
  type ServicePromise,
} from '../../services/operations'
import { writeOnce } from '../../services/write'
import { money, type Product } from '../../services/catalog'
import { addToCart, favorites, toggleFavorite, refreshBadge } from '../../services/basket'
import {
  readProduct,
  readFavorite,
  setFavorite,
  readReviews,
  type PublicReview,
} from '../../services/storefront'
import { remoteMode } from '../../services/config'
import { changeCart, readCart, consumerId, refreshStoreBadge } from '../../services/customer'
import {
  protectedRequest,
  readIntent,
  accountEra,
  sameAccount,
  signedIn,
  promptLogin,
} from '../../services/session'
import { message, unknownWrite } from '../../services/transport'

Page({
  async likeReview(event: WechatMiniprogram.BaseEvent) {
    if (!signedIn()) {
      promptLogin()
      return
    }
    if (this.data.couponBusy) return
    const era = accountEra(),
      review = this.data.reviews.find((r) => r.id === String(event.currentTarget.dataset.id))
    if (!review) return
    this.setData({ couponBusy: true, reviewError: '' })
    try {
      await protectedRequest('PUT', '/mall4cloud_product/a/reviews/' + review.id + '/like', {
        data: { liked: !review.liked },
      })
      const result = await readReviews(this.productId)
      if (this.alive && sameAccount(era)) this.setData({ reviews: result })
    } catch (e) {
      if (this.alive && sameAccount(era)) this.setData({ reviewError: message(e) })
    } finally {
      if (this.alive && sameAccount(era)) this.setData({ couponBusy: false })
    }
  },
  async reportReview(event: WechatMiniprogram.BaseEvent) {
    if (!signedIn()) {
      promptLogin()
      return
    }
    if (this.data.couponBusy) return
    const era = accountEra(),
      review = String(event.currentTarget.dataset.id)
    try {
      const owner = await consumerId(),
        scope = 'review.report.' + review,
        previous = readIntent<{ reason: string; description: string }>(scope, owner)
      let body = previous?.input
      if (!body) {
        const choice = await wx.showActionSheet({
          itemList: ['垃圾信息', '辱骂攻击', '虚假内容', '泄露隐私', '其他'],
        })
        if (!sameAccount(era) || !this.alive) return
        const detail = await wx.showModal({
          title: '举报说明',
          editable: true,
          placeholderText: '请填写具体原因（最多500字）',
        })
        if (!detail.confirm || !detail.content?.trim() || !sameAccount(era) || !this.alive) return
        body = {
          reason: ['SPAM', 'ABUSE', 'FALSE_CONTENT', 'PRIVACY', 'OTHER'][choice.tapIndex],
          description: detail.content.trim().slice(0, 500),
        }
      }
      this.setData({ couponBusy: true, reviewError: '' })
      await writeOnce(scope, owner, body, (input, key) =>
        protectedRequest('POST', '/mall4cloud_product/a/reviews/' + review + '/reports', {
          data: input,
          key,
        }),
      )
      if (this.alive && sameAccount(era))
        this.setData({ reviewError: '举报已提交，等待平台处理。' })
    } catch (e) {
      if (this.alive && sameAccount(era)) this.setData({ reviewError: message(e) })
    } finally {
      if (this.alive && sameAccount(era)) this.setData({ couponBusy: false })
    }
  },
  data: {
    coupons: [] as ProductCoupon[],
    promises: [] as ServicePromise[],
    promotionError: '',
    policyError: '',
    couponBusy: false,
    product: null as Product | null,
    loading: true,
    error: '',
    skuId: '',
    skuName: '',
    priceText: '',
    stock: 0,
    count: 1,
    favorite: false,
    favoriteKnown: false,
    busy: false,
    uncertain: false,
    notice: '',
    gallery: [] as string[],
    galleryIndex: 0,
    canBuy: false,
    reviews: [] as PublicReview[],
    reviewError: '',
  },
  alive: true,
  productId: '',
  owner: '',
  generation: 0,
  promotionSequence: 0,
  onLoad(options: Record<string, string | undefined>) {
    this.productId = options.id || ''
    void this.load()
  },
  onShow() {
    this.generation++
    this.setData({
      busy: false,
      couponBusy: false,
      favoriteKnown: false,
      favorite: false,
      uncertain: false,
      notice: '',
    })
    if (this.data.product) {
      void this.account()
      void this.promotions()
    }
  },
  onUnload() {
    this.alive = false
    this.generation++
  },
  async load() {
    this.setData({ loading: true, error: '' })
    try {
      const product = await readProduct(this.productId)
      if (!this.alive) return
      if (!product) throw new Error('商品不存在或已下架。')
      const sku =
        product.skus.find((item) => item.id === this.data.skuId) ||
        product.skus.find((item) => item.stock > 0) ||
        product.skus[0]
      const gallery = [
        ...new Set((product.gallery?.length ? product.gallery : [product.image]).filter(Boolean)),
      ]
      this.setData({
        product,
        gallery,
        galleryIndex: 0,
        skuId: sku?.id || '',
        skuName: sku?.name || '',
        priceText: sku?.priceText || product.priceText,
        stock: sku?.stock || 0,
        count: Math.min(this.data.count, sku?.stock || 1),
        canBuy: !remoteMode || product.saleStatus === 'ON_SALE',
      })
      void this.account()
      void this.promotions()
      if (remoteMode) void this.loadReviews(product.id)
    } catch (e) {
      if (this.alive) this.setData({ error: message(e), product: null })
    } finally {
      if (this.alive) this.setData({ loading: false })
    }
  },
  async promotions() {
    const sequence = ++this.promotionSequence
    const product = this.data.product,
      era = accountEra(),
      generation = this.generation
    this.setData({ coupons: [], promises: [], promotionError: '', policyError: '' })
    if (!product || !remoteMode) return
    const current = () =>
      this.alive &&
      sameAccount(era) &&
      generation === this.generation &&
      sequence === this.promotionSequence
    await Promise.all([
      productCoupons(product.id)
        .then(async (coupons) => {
          const owner = signedIn() ? await consumerId() : ''
          if (current())
            this.setData({
              coupons: coupons.map((coupon) => ({
                ...coupon,
                canRecover: Boolean(owner && readIntent('coupon-claim.' + coupon.couponId, owner)),
              })),
            })
        })
        .catch((error) => {
          if (current()) this.setData({ promotionError: message(error) })
        }),
      product.shopId
        ? servicePromises(product.shopId, product.id)
            .then((promises) => {
              if (current()) this.setData({ promises })
            })
            .catch((error) => {
              if (current()) this.setData({ policyError: message(error) })
            })
        : Promise.resolve(),
    ])
    if (current() && signedIn()) {
      const pending = wx.getStorageSync('morrow.consumerMini.couponLogin') as
        { product: string; coupon: string; expires: number } | undefined
      if (pending) {
        wx.removeStorageSync('morrow.consumerMini.couponLogin')
        if (
          pending.product === product.id &&
          pending.expires > Date.now() &&
          this.data.coupons.some((item) => item.couponId === pending.coupon && item.canClaim)
        )
          await this.claimId(pending.coupon)
      }
    }
  },
  claim(event: WechatMiniprogram.BaseEvent) {
    void this.claimId(String(event.currentTarget.dataset.id))
  },
  async claimId(couponId: string) {
    if (
      this.data.couponBusy ||
      !this.data.coupons.some(
        (item) => item.couponId === couponId && (item.canClaim || item.canRecover),
      )
    )
      return
    if (!signedIn()) {
      wx.setStorageSync('morrow.consumerMini.couponLogin', {
        product: this.productId,
        coupon: couponId,
        expires: Date.now() + 300000,
      })
      promptLogin()
      return
    }
    const era = accountEra(),
      generation = this.generation
    this.setData({ couponBusy: true, notice: '' })
    try {
      const owner = await consumerId()
      if (!this.alive || !sameAccount(era) || generation !== this.generation) return
      await writeOnce('coupon-claim.' + couponId, owner, { couponId }, (input, key) =>
        claimCoupon(input.couponId, key),
      )
      if (this.alive && sameAccount(era) && generation === this.generation) {
        this.setData({ notice: '领取成功' })
        await this.promotions()
      }
    } catch (error) {
      if (this.alive && sameAccount(era) && generation === this.generation)
        this.setData({
          notice: message(error) + (unknownWrite(error) ? ' 请使用原领取按钮恢复结果。' : ''),
        })
    } finally {
      if (this.alive && sameAccount(era) && generation === this.generation)
        this.setData({ couponBusy: false })
    }
  },
  async account() {
    const era = accountEra(),
      generation = this.generation,
      product = this.data.product
    if (!product) return
    if (!remoteMode) {
      this.setData({ favorite: favorites().includes(product.id), favoriteKnown: true })
      return
    }
    if (!signedIn()) return
    try {
      const owner = await consumerId(),
        favorite = await readFavorite(product.id)
      if (this.alive && sameAccount(era) && generation === this.generation) {
        this.owner = owner
        this.setData({
          favorite,
          favoriteKnown: true,
          uncertain: Boolean(wx.getStorageSync(this.pendingKey(owner))),
        })
      }
    } catch (e) {
      if (this.alive && sameAccount(era) && generation === this.generation)
        this.setData({ notice: message(e) })
    }
  },
  pendingKey(owner: string) {
    return 'morrow.consumerMini.remote.add.' + owner + '.' + this.productId
  },
  async loadReviews(id: string) {
    try {
      const result = await readReviews(id)
      if (this.alive && id === this.productId) this.setData({ reviews: result, reviewError: '' })
    } catch (e) {
      if (this.alive) this.setData({ reviewError: message(e) })
    }
  },
  galleryChange(e: WechatMiniprogram.CustomEvent<{ current: number }>) {
    this.setData({ galleryIndex: e.detail.current })
  },
  selectSku(e: WechatMiniprogram.BaseEvent) {
    if (this.data.busy) return
    const sku = this.data.product?.skus.find(
      (item) => item.id === String(e.currentTarget.dataset.id),
    )
    if (sku && sku.stock > 0)
      this.setData({
        skuId: sku.id,
        skuName: sku.name,
        priceText: money(sku.priceFee),
        stock: sku.stock,
        count: 1,
      })
  },
  changeCount(e: WechatMiniprogram.BaseEvent) {
    const count = this.data.count + Number(e.currentTarget.dataset.delta)
    if (
      !this.data.busy &&
      Number.isSafeInteger(count) &&
      count >= 1 &&
      count <= Math.min(this.data.stock, 99)
    )
      this.setData({ count })
  },
  async favorite() {
    const product = this.data.product
    if (!product || this.data.busy) return
    if (!remoteMode) {
      this.setData({ favorite: toggleFavorite(product.id), favoriteKnown: true })
      return
    }
    if (!promptLogin()) return
    const era = accountEra(),
      generation = this.generation
    let sent = false
    this.setData({ busy: true, notice: '' })
    try {
      const previous = await readFavorite(product.id)
      if (!this.alive || !sameAccount(era) || generation !== this.generation) return
      sent = true
      const selected = await setFavorite(product.id, !previous)
      if (this.alive && sameAccount(era) && generation === this.generation)
        this.setData({
          favorite: selected,
          favoriteKnown: true,
          notice: selected ? '已收藏' : '已取消收藏',
        })
    } catch (e) {
      if (!this.alive || !sameAccount(era) || generation !== this.generation) return
      this.setData({ notice: message(e) })
      if (sent && unknownWrite(e)) {
        try {
          const selected = await readFavorite(product.id)
          if (this.alive && sameAccount(era) && generation === this.generation)
            this.setData({ favorite: selected, favoriteKnown: true })
        } catch {
          if (this.alive && sameAccount(era))
            this.setData({ favoriteKnown: false, notice: '收藏结果待确认，请到我的收藏查看。' })
        }
      }
    } finally {
      if (this.alive && sameAccount(era) && generation === this.generation)
        this.setData({ busy: false })
    }
  },
  async add() {
    const product = this.data.product
    if (
      !product ||
      this.data.busy ||
      this.data.stock < 1 ||
      !this.data.canBuy ||
      this.data.uncertain
    )
      return
    if (!remoteMode) {
      addToCart(this.data.skuId, this.data.count)
      refreshBadge()
      this.setData({ notice: '已加入购物车' })
      return
    }
    if (!promptLogin()) return
    const era = accountEra(),
      generation = this.generation,
      skuId = this.data.skuId,
      count = this.data.count
    const current = () => this.alive && sameAccount(era) && generation === this.generation
    let sent = false,
      key = ''
    this.setData({ busy: true, notice: '' })
    try {
      const owner = await consumerId()
      key = this.pendingKey(owner)
      if (!current()) return
      this.owner = owner
      if (wx.getStorageSync(key)) {
        this.setData({ uncertain: true })
        return
      }
      const before = await readCart()
      if (!current()) return
      const previousCount =
        before.shops.flatMap((shop) => shop.lines).find((line) => line.skuId === skuId)?.count || 0
      wx.setStorageSync(key, { skuId, previousCount, count })
      sent = true
      await changeCart(product.id, skuId, count)
      if (!current()) return
      wx.removeStorageSync(key)
      this.setData({ notice: '已加入购物车' })
      await refreshStoreBadge()
    } catch (e) {
      if (!current()) return
      if (sent && unknownWrite(e))
        this.setData({ uncertain: true, notice: '加购结果待确认，请先查询购物车。' })
      else {
        if (key && sent) wx.removeStorageSync(key)
        this.setData({ notice: message(e) })
      }
    } finally {
      if (current()) this.setData({ busy: false })
    }
  },
  async recoverCart() {
    if (this.data.busy || !signedIn()) return
    const era = accountEra(),
      generation = this.generation
    this.setData({ busy: true })
    try {
      const owner = await consumerId(),
        key = this.pendingKey(owner)
      const pending = wx.getStorageSync(key) as
        { skuId: string; previousCount: number; count: number } | undefined
      const cart = await readCart()
      if (!this.alive || !sameAccount(era) || generation !== this.generation) return
      const count = cart.shops
        .flatMap((shop) => shop.lines)
        .find((line) => line.skuId === pending?.skuId)?.count
      if (!pending || count === pending.previousCount + pending.count) {
        wx.removeStorageSync(key)
        this.setData({
          uncertain: false,
          notice: pending ? '已确认购物车中的商品数量。' : '当前没有待确认的加购。',
        })
        await refreshStoreBadge()
      } else this.setData({ notice: '当前数量尚不能确认上次加购，请到购物车核对。' })
    } catch (e) {
      if (this.alive && sameAccount(era)) this.setData({ notice: message(e) })
    } finally {
      if (this.alive && sameAccount(era) && generation === this.generation)
        this.setData({ busy: false })
    }
  },
  buy() {
    if (this.data.stock < 1 || !this.data.canBuy || this.data.busy) return
    if (remoteMode && !promptLogin()) return
    wx.navigateTo({
      url:
        '/pages/checkout/checkout?skuId=' +
        encodeURIComponent(this.data.skuId) +
        '&count=' +
        this.data.count,
    })
  },
  toCart() {
    wx.switchTab({ url: '/pages/cart/cart' })
  },
})
