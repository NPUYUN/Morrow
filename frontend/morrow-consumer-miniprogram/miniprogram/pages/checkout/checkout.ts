import { cart, type CartLine } from '../../services/basket'
import { localSku, money } from '../../services/catalog'
import { remoteMode } from '../../services/config'
import { addresses, consumerId, readCart, type Address } from '../../services/customer'
import {
  makeQuote,
  recoverQuote,
  submitQuote,
  type Quote,
  type QuoteInput,
} from '../../services/orders'
import {
  accountEra,
  clearIntent,
  promptLogin,
  readIntent,
  sameAccount,
  signedIn,
} from '../../services/session'
import { isId, message, StoreError, unknownWrite } from '../../services/transport'
import { writeOnce } from '../../services/write'

const submitScope = 'checkout.submit'
type SubmitInput = { quoteId: string }

Page({
  data: {
    remoteMode,
    lines: [] as CartLine[],
    totalText: '0.00',
    itemCount: 0,
    error: '',
    busy: false,
    loginRequired: false,
    enabled: false,
    addressIndex: -1,
    choices: [] as Address[],
    quote: null as Quote | null,
    platformCouponLabel: '不使用平台券',
    shopCouponLabels: {} as Record<string, string>,
    platformCouponId: '',
    shopCouponIds: {} as Record<string, string>,
    pointsText: '',
    remarks: {} as Record<string, string>,
    platformChoices: [{ couponId: '', name: '不使用平台券' }],
    shopChoices: [] as {
      shopId: string
      name: string
      coupons: { couponId: string; name: string }[]
    }[],
    availablePoints: 0,
    invoiceKinds: ['不开发票', '普通发票', '增值税专用发票'],
    invoiceIndex: 0,
    invoiceTitle: '',
    invoiceTax: '',
    invoiceBank: '',
    invoiceBankAccount: '',
    invoiceAddress: '',
    invoicePhone: '',
    pending: false,
    canRetry: false,
    notice: '',
  },
  alive: true,
  owner: '',
  generation: -1,
  skuId: '',
  count: 0,
  onLoad(options: Record<string, string | undefined>) {
    this.alive = true
    this.skuId = options.skuId || ''
    this.count = Number(options.count)
    if (remoteMode) return
    let lines: CartLine[]
    if (this.skuId) {
      const found = localSku(this.skuId)
      if (
        !found ||
        !Number.isSafeInteger(this.count) ||
        this.count < 1 ||
        this.count > Math.min(99, found.sku.stock)
      ) {
        this.setData({ error: '商品规格或数量无效，请返回重新选择。' })
        return
      }
      const lineFee = found.sku.priceFee * this.count
      lines = [
        {
          ...found,
          skuId: found.sku.id,
          count: this.count,
          selected: true,
          lineFee,
          lineText: money(lineFee),
        },
      ]
    } else lines = cart().filter((item) => item.selected)
    this.setData({ lines, totalText: money(lines.reduce((sum, item) => sum + item.lineFee, 0)) })
  },
  onShow() {
    if (remoteMode) void this.load()
  },
  onUnload() {
    this.alive = false
  },
  login() {
    promptLogin()
  },
  async load() {
    if (this.data.busy) return
    const expected = accountEra()
    if (!signedIn()) {
      this.owner = ''
      this.setData({
        loginRequired: true,
        quote: null,
        choices: [],
        addressIndex: -1,
        pending: false,
        canRetry: false,
        error: '',
        notice: '',
        enabled: false,
      })
      return
    }
    if (this.generation !== expected) {
      this.owner = ''
      this.generation = expected
      this.setData({
        platformCouponLabel: '不使用平台券',
        shopCouponLabels: {},
        platformCouponId: '',
        shopCouponIds: {},
        pointsText: '',
        remarks: {},
        availablePoints: 0,
        platformChoices: [{ couponId: '', name: '不使用平台券' }],
        shopChoices: [],
        invoiceIndex: 0,
        invoiceTitle: '',
        invoiceTax: '',
        invoiceBank: '',
        invoiceBankAccount: '',
        invoiceAddress: '',
        invoicePhone: '',
        quote: null,
        choices: [],
        addressIndex: -1,
        pending: false,
        canRetry: false,
        notice: '',
      })
    }
    this.setData({ busy: true, loginRequired: false, error: '' })
    const previous = this.data.choices[this.data.addressIndex]
    try {
      const [owner, choices] = await Promise.all([consumerId(), addresses()])
      if (!this.alive || !sameAccount(expected)) return
      this.owner = owner
      const pending = Boolean(readIntent<SubmitInput>(submitScope, owner))
      let addressIndex = choices.findIndex(
        (item) => item.usable && item.id === previous?.id && item.version === previous.version,
      )
      const preserveQuote = addressIndex >= 0
      if (addressIndex < 0)
        addressIndex = choices.findIndex((item) => item.usable && item.isDefault === 1)
      if (addressIndex < 0) addressIndex = choices.findIndex((item) => item.usable)
      this.setData({
        choices,
        addressIndex,
        enabled: addressIndex >= 0,
        pending,
        quote: preserveQuote || pending ? this.data.quote : null,
      })
    } catch (error) {
      if (this.alive) this.setData({ error: message(error), loginRequired: !signedIn() })
    } finally {
      if (this.alive) this.setData({ busy: false })
    }
  },
  addressChange(event: WechatMiniprogram.CustomEvent<{ value: string }>) {
    const addressIndex = Number(event.detail.value)
    if (this.data.busy || this.data.pending || !this.data.choices[addressIndex]?.usable) {
      this.setData({ error: '该地址暂不能结算，请维护地区后重试。' })
      return
    }
    this.setData({ addressIndex, quote: null, error: '', notice: '' })
  },
  optionInput(event: WechatMiniprogram.CustomEvent<{ value: string }>) {
    if (this.data.busy || this.data.pending) return
    const field = String(event.currentTarget.dataset.field)
    if (
      ![
        'pointsText',
        'invoiceTitle',
        'invoiceTax',
        'invoiceBank',
        'invoiceBankAccount',
        'invoiceAddress',
        'invoicePhone',
      ].includes(field)
    )
      return
    this.setData({ [field]: event.detail.value, quote: null })
  },
  couponChange(event: WechatMiniprogram.CustomEvent<{ value: string }>) {
    if (this.data.busy || this.data.pending) return
    const shop = String(event.currentTarget.dataset.shop || ''),
      index = Number(event.detail.value)
    if (shop) {
      const options = this.data.shopChoices.find((row) => row.shopId === shop)?.coupons
      const selected = options?.[index]
      if (!selected) return
      const values = { ...this.data.shopCouponIds }
      if (selected.couponId) values[shop] = selected.couponId
      else delete values[shop]
      this.setData({
        shopCouponIds: values,
        shopCouponLabels: { ...this.data.shopCouponLabels, [shop]: selected.name },
        quote: null,
      })
    } else
      this.setData({
        platformCouponId: this.data.platformChoices[index]?.couponId || '',
        platformCouponLabel: this.data.platformChoices[index]?.name || '不使用平台券',
        quote: null,
      })
  },
  invoiceChange(event: WechatMiniprogram.CustomEvent<{ value: string }>) {
    if (!this.data.busy && !this.data.pending)
      this.setData({ invoiceIndex: Number(event.detail.value), quote: null })
  },
  remarkInput(event: WechatMiniprogram.CustomEvent<{ value: string }>) {
    if (!this.data.busy && !this.data.pending)
      this.setData({
        remarks: {
          ...this.data.remarks,
          [String(event.currentTarget.dataset.shop)]: event.detail.value,
        },
        quote: null,
      })
  },
  async requestQuote() {
    if (this.data.busy || this.data.pending || !promptLogin()) return
    const choice = this.data.choices[this.data.addressIndex]
    if (!choice?.usable) {
      this.setData({ error: '请选择可用的收货地址。' })
      return
    }
    const expected = accountEra()
    this.setData({ busy: true, error: '', notice: '', quote: null })
    try {
      let input: QuoteInput
      if (this.skuId) {
        if (
          !isId(this.skuId) ||
          !Number.isSafeInteger(this.count) ||
          this.count < 1 ||
          this.count > 99
        )
          throw new Error('商品规格或数量无效，请返回重新选择。')
        input = { skuId: this.skuId, count: this.count, addressId: choice.id }
      } else {
        const projection = await readCart()
        const cartItemIds = projection.shops
          .flatMap((shop) => shop.lines)
          .filter((item) => item.available && item.selected)
          .map((item) => item.itemId)
        if (!cartItemIds.length) throw new Error('没有可结算的商品，请核对购物车。')
        input = { cartItemIds, addressId: choice.id }
      }
      if (!sameAccount(expected)) return
      const points = this.data.pointsText === '' ? 0 : Number(this.data.pointsText)
      if (!Number.isSafeInteger(points) || points < 0 || points > this.data.availablePoints)
        throw new Error('请填写可用范围内的整数积分。')
      const invoiceIndex = this.data.invoiceIndex
      let invoice: Record<string, string> | undefined
      if (invoiceIndex) {
        if (!this.data.invoiceTitle.trim()) throw new Error('请填写发票抬头。')
        invoice = {
          type: invoiceIndex === 1 ? 'ORDINARY' : 'VAT',
          title: this.data.invoiceTitle.trim(),
          taxNumber: this.data.invoiceTax.trim(),
        }
        if (invoiceIndex === 2) {
          if (
            !this.data.invoiceTax.trim() ||
            !this.data.invoiceBank.trim() ||
            !this.data.invoiceBankAccount.trim() ||
            !this.data.invoiceAddress.trim() ||
            !this.data.invoicePhone.trim()
          )
            throw new Error('请补齐专用发票资料。')
          Object.assign(invoice, {
            bankName: this.data.invoiceBank.trim(),
            bankAccount: this.data.invoiceBankAccount.trim(),
            companyAddress: this.data.invoiceAddress.trim(),
            companyPhone: this.data.invoicePhone.trim(),
          })
        }
      }
      input = {
        ...input,
        ...(this.data.platformCouponId ? { platformCouponId: this.data.platformCouponId } : {}),
        ...(Object.keys(this.data.shopCouponIds).length
          ? { shopCouponIds: this.data.shopCouponIds }
          : {}),
        ...(points ? { points } : {}),
        ...(invoice ? { invoice } : {}),
        remarksByShop: this.data.remarks,
      }
      const quote = await makeQuote(input)
      if (this.alive && sameAccount(expected))
        this.setData({
          quote,
          availablePoints: quote.availablePoints,
          platformChoices: [
            { couponId: '', name: '不使用平台券' },
            ...quote.availableCoupons.filter((item) => item.shopId === null && item.available),
          ],
          shopChoices: quote.shops.map((shop) => ({
            shopId: shop.id,
            name: shop.name,
            coupons: [
              { couponId: '', name: '不使用店铺券' },
              ...quote.availableCoupons.filter((item) => item.shopId === shop.id && item.available),
            ],
          })),
        })
    } catch (error) {
      if (this.alive) this.setData({ error: message(error), loginRequired: !signedIn() })
    } finally {
      if (this.alive) this.setData({ busy: false })
    }
  },
  submit() {
    if (this.data.busy || !this.owner || this.data.pending || !this.data.quote) return
    if (this.data.quote.deadline <= Date.now()) {
      this.setData({ quote: null, error: '结算报价已过期，请重新获取。' })
      return
    }
    void this.send(this.data.quote.id)
  },
  async send(quoteId: string) {
    const expected = accountEra()
    this.setData({ busy: true, error: '', notice: '', canRetry: false })
    try {
      const trade = await writeOnce(submitScope, this.owner, { quoteId }, (input, key) =>
        submitQuote(input.quoteId, key),
      )
      if (this.alive && sameAccount(expected)) this.toPayment(trade.paymentGroupId)
    } catch (error) {
      if (!this.alive || !sameAccount(expected)) return
      const pending = Boolean(readIntent<SubmitInput>(submitScope, this.owner))
      this.setData({
        pending,
        notice: pending ? '订单结果待确认，请查询原订单。' : '',
        error: pending && unknownWrite(error) ? '' : message(error),
      })
    } finally {
      if (this.alive) this.setData({ busy: false, loginRequired: !signedIn() })
    }
  },
  async recover() {
    if (this.data.busy || !this.owner || !promptLogin()) return
    const intent = readIntent<SubmitInput>(submitScope, this.owner)
    if (!intent) {
      this.setData({ pending: false, canRetry: false })
      return
    }
    const expected = accountEra()
    this.setData({ busy: true, error: '', notice: '', canRetry: false })
    try {
      const result = await recoverQuote(intent.input.quoteId)
      if (!this.alive || !sameAccount(expected)) return
      if (result.trade && result.status === 'SUBMITTED') {
        clearIntent(submitScope, this.owner)
        this.toPayment(result.trade.paymentGroupId)
      } else if (['EXPIRED', 'REJECTED'].includes(result.status)) {
        clearIntent(submitScope, this.owner)
        this.setData({
          pending: false,
          quote: null,
          notice: '原报价未生成订单，可以重新获取报价。',
        })
      } else {
        const canRetry =
          result.status === 'VALID' && !!result.quote && result.quote.deadline > Date.now()
        this.setData({
          quote: result.quote,
          canRetry,
          notice: canRetry ? '原报价仍有效，可以恢复同一笔提交。' : '原订单正在确认，请稍后查询。',
        })
      }
    } catch (error) {
      if (this.alive)
        this.setData({
          error:
            error instanceof StoreError && error.status === 404
              ? '原订单暂未确认，请保留本次提交并稍后查询。'
              : message(error),
        })
    } finally {
      if (this.alive) this.setData({ busy: false, loginRequired: !signedIn() })
    }
  },
  retry() {
    if (
      this.data.busy ||
      !this.data.canRetry ||
      !this.data.quote ||
      this.data.quote.deadline <= Date.now()
    )
      return
    const intent = readIntent<SubmitInput>(submitScope, this.owner)
    if (intent?.input.quoteId === this.data.quote.id) void this.send(this.data.quote.id)
  },
  toPayment(groupId: string) {
    this.setData({ pending: false, canRetry: false, quote: null })
    wx.redirectTo({ url: '/pages/payment/payment?id=' + encodeURIComponent(groupId) })
  },
})
