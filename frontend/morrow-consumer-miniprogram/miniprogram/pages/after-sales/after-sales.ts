import { consumerId, addresses, type Address } from '../../services/customer'
import {
  accountEra,
  sameAccount,
  protectedRequest,
  promptLogin,
  signedIn,
  readIntent,
  clearIntent,
} from '../../services/session'
import { request, id, row, rows, integer, message, invalid } from '../../services/transport'
import { pickupResult as parsePickup } from '../../services/pickup'
import { beijingTime } from '../../services/notifications'
import {
  attachment,
  chooseEvidenceFile,
  uploadEvidence,
  type Attachment,
} from '../../services/attachments'
import { opaque } from '../../services/orders'
import { writeOnce } from '../../services/write'
type Item = {
  orderItemId: string
  name: string
  refundableQuantity: number
  allowedTypes: string[]
  reasonOptions: { code: string; label: string }[]
}
Page({
  data: {
    list: [] as Record<string, unknown>[],
    detail: null as Record<string, unknown> | null,
    items: [] as Item[],
    files: [] as Attachment[],
    itemIndex: 0,
    reasonIndex: 0,
    quantity: '1',
    description: '',
    type: 'REFUND_ONLY',
    carrierIndex: 0,
    carriers: [] as Record<string, unknown>[],
    tracking: '',
    canCancel: false,
    canReturn: false,
    canPickup: false,
    canPlatform: false,
    pickupAddresses: [] as Address[],
    pickupSlots: [] as { timeSlotId: string; label: string }[],
    pickupAddressIndex: 0,
    pickupSlotIndex: 0,
    pickupBooking: null as ReturnType<typeof parsePickup> | null,
    pickupPending: false,
    platformReason: '',
    busy: false,
    error: '',
    notice: '',
    refund: null as Record<string, unknown> | null,
  },
  orderId: '',
  detailId: '',
  owner: '',
  version: 0,
  alive: true,
  onLoad(options: Record<string, string>) {
    this.orderId = options.orderId || ''
    this.detailId = options.id || ''
  },
  onShow() {
    void this.load()
  },
  onUnload() {
    this.alive = false
  },
  login() {
    promptLogin()
  },
  async load() {
    if (!signedIn()) {
      promptLogin()
      return
    }
    const era = accountEra()
    this.setData({ busy: true, error: '' })
    try {
      const owner = await consumerId()
      if (!this.alive || !sameAccount(era)) return
      this.owner = owner
      if (this.detailId) {
        const d = row(
          await protectedRequest('GET', '/mall4cloud_order/a/aftersales/' + id(this.detailId)),
        )
        d.timeline = rows(d.timeline).map((value) => {
          const event = row(value)
          return { ...event, timeLabel: beijingTime(event.time) }
        })
        const actions = rows(d.availableActions)
        const refund =
          d.refundId && d.refundTotalFee !== 0
            ? row(
                await protectedRequest(
                  'GET',
                  '/mall4cloud_payment/a/refunds/' + opaque(d.refundId),
                ),
              )
            : null
        if (
          refund &&
          (opaque(refund.refundId) !== opaque(d.refundId) ||
            id(refund.aftersaleId) !== id(d.aftersaleId) ||
            id(refund.orderId) !== id(d.orderId) ||
            !['PENDING', 'PROCESSING', 'SUCCEEDED', 'FAILED', 'UNKNOWN'].includes(
              String(refund.status),
            ) ||
            integer(refund.amountFee) > integer(d.refundTotalFee))
        )
          throw new Error('退款结果与当前售后不一致，请重新读取。')
        const carriers = actions.includes('SEND_RETURN')
          ? rows(await request('GET', '/mall4cloud_order/ua/logistics/carriers')).map(row)
          : []
        let pickupAddresses: Address[] = [],
          pickupSlots: { timeSlotId: string; label: string }[] = []
        let notice = ''
        if (actions.includes('BOOK_PICKUP')) {
          try {
            pickupAddresses = (await addresses()).filter((a) => a.usable)
            pickupSlots = rows(
              await protectedRequest(
                'GET',
                '/mall4cloud_order/a/aftersales/' + id(this.detailId) + '/pickup-slots',
              ),
            )
              .map(row)
              .filter((slot) => slot.available === true)
              .map((slot) => ({
                timeSlotId: id(slot.timeSlotId),
                label: beijingTime(slot.startsAt) + ' — ' + beijingTime(slot.endsAt),
              }))
          } catch (e) {
            notice = message(e)
          }
        }
        const scope = 'aftersale.pickup.' + id(this.detailId)
        const pending = readIntent<object>(scope, owner)
        let pickupBooking: ReturnType<typeof parsePickup> | null = null
        let pickupPending = !!pending
        if ((d.returnInfo && row(d.returnInfo).method === 'PICKUP') || pending) {
          try {
            const result = await protectedRequest(
              'GET',
              '/mall4cloud_order/a/aftersales/' + id(this.detailId) + '/pickup',
            )
            if (result !== null) {
              pickupBooking = parsePickup(result, id(this.detailId))
              if (this.alive && sameAccount(era) && pending?.key === pickupBooking.requestKey) {
                clearIntent(scope, owner)
                pickupPending = false
              }
            }
          } catch (e) {
            notice = message(e)
          }
        }
        if (this.alive && sameAccount(era))
          this.setData({
            detail: d,
            refund,
            carriers,
            canCancel: actions.includes('CANCEL'),
            canReturn: actions.includes('SEND_RETURN'),
            canPickup: actions.includes('BOOK_PICKUP'),
            canPlatform: actions.includes('REQUEST_PLATFORM'),
            pickupAddresses,
            pickupSlots,
            pickupBooking,
            pickupPending,
            notice,
          })
      } else if (this.orderId) {
        const d = row(
          await protectedRequest(
            'GET',
            '/mall4cloud_order/a/orders/' + id(this.orderId) + '/aftersale-eligibility',
          ),
        )
        this.version = integer(d.version, 1)
        const items = rows(d.items)
          .map((v) => row(v))
          .filter(
            (v) =>
              typeof v.refundableQuantity === 'number' &&
              v.refundableQuantity > 0 &&
              Array.isArray(v.allowedTypes) &&
              v.allowedTypes.length,
          ) as Item[]
        if (this.alive && sameAccount(era)) this.setData({ items })
      } else {
        const d = row(
          await protectedRequest('GET', '/mall4cloud_order/a/aftersales/page', {
            query: { pageNum: 1, pageSize: 100 },
          }),
        )
        if (this.alive && sameAccount(era)) this.setData({ list: rows(d.list).map(row) })
      }
    } catch (e) {
      if (this.alive && sameAccount(era)) this.setData({ error: message(e) })
    } finally {
      if (this.alive && sameAccount(era)) this.setData({ busy: false })
    }
  },
  item(e: WechatMiniprogram.PickerChange) {
    this.setData({ itemIndex: Number(e.detail.value), reasonIndex: 0 })
  },
  reason(e: WechatMiniprogram.PickerChange) {
    this.setData({ reasonIndex: Number(e.detail.value) })
  },
  type(e: WechatMiniprogram.BaseEvent) {
    this.setData({ type: String(e.currentTarget.dataset.value) })
  },
  quantity(e: WechatMiniprogram.Input) {
    this.setData({ quantity: e.detail.value })
  },
  description(e: WechatMiniprogram.Input) {
    this.setData({ description: e.detail.value })
  },
  tracking(e: WechatMiniprogram.Input) {
    this.setData({ tracking: e.detail.value })
  },
  carrier(e: WechatMiniprogram.PickerChange) {
    this.setData({ carrierIndex: Number(e.detail.value) })
  },
  pickupAddress(e: WechatMiniprogram.PickerChange) {
    this.setData({ pickupAddressIndex: Number(e.detail.value) })
  },
  pickupSlot(e: WechatMiniprogram.PickerChange) {
    this.setData({ pickupSlotIndex: Number(e.detail.value) })
  },
  platformReason(e: WechatMiniprogram.Input) {
    this.setData({ platformReason: e.detail.value })
  },
  async pickup() {
    if (!this.data.canPickup) return
    const address = this.data.pickupAddresses[this.data.pickupAddressIndex],
      slot = this.data.pickupSlots[this.data.pickupSlotIndex]
    if (!address || !slot) {
      this.setData({ error: '请选择可用的取件地址和时间。' })
      return
    }
    await this.send(
      'pickup',
      {
        addressId: address.id,
        timeSlotId: slot.timeSlotId,
        version: integer(this.data.detail?.version, 1),
      },
      '/mall4cloud_order/a/aftersales/' + id(this.detailId) + '/pickup',
    )
  },
  async retryPickup() {
    const pending = readIntent<object>('aftersale.pickup.' + this.detailId, this.owner)
    if (pending)
      await this.send(
        'pickup',
        pending.input,
        '/mall4cloud_order/a/aftersales/' + id(this.detailId) + '/pickup',
      )
  },
  async platform() {
    if (!this.data.canPlatform || !this.data.platformReason.trim()) {
      this.setData({ error: '请填写介入原因。' })
      return
    }
    await this.send(
      'platform',
      { reason: this.data.platformReason.trim(), version: integer(this.data.detail?.version, 1) },
      '/mall4cloud_order/a/aftersales/' + id(this.detailId) + '/platform-review',
    )
  },
  async upload() {
    if (this.data.busy || this.data.files.length >= 9) return
    const era = accountEra()
    try {
      const picked = await chooseEvidenceFile()
      if (!picked) return
      this.setData({ busy: true })
      const file = await uploadEvidence(this.owner, 'AFTERSALE', this.orderId, picked)
      if (this.alive && sameAccount(era)) this.setData({ files: [...this.data.files, file] })
    } catch (e) {
      if (this.alive) this.setData({ error: message(e) })
    } finally {
      if (this.alive) this.setData({ busy: false })
    }
  },
  async refresh() {
    try {
      this.setData({
        files: await Promise.all(this.data.files.map((f) => attachment(f.id, f.name))),
      })
    } catch (e) {
      this.setData({ error: message(e) })
    }
  },
  remove(e: WechatMiniprogram.BaseEvent) {
    this.setData({
      files: this.data.files.filter((f) => f.id !== String(e.currentTarget.dataset.id)),
    })
  },
  async submit() {
    if (this.data.busy) return
    const selected = this.data.items[this.data.itemIndex],
      reason = selected?.reasonOptions[this.data.reasonIndex],
      quantity = Number(this.data.quantity)
    if (
      !selected ||
      !reason ||
      !selected.allowedTypes.includes(this.data.type) ||
      !Number.isInteger(quantity) ||
      quantity < 1 ||
      quantity > selected.refundableQuantity
    ) {
      this.setData({ error: '请核对售后类型、原因和数量。' })
      return
    }
    if (this.data.files.some((f) => f.status !== 'READY')) {
      this.setData({ error: '请等待附件校验通过或移除无效附件。' })
      return
    }
    const body = {
      orderId: id(this.orderId),
      items: [{ orderItemId: id(selected.orderItemId), quantity }],
      type: this.data.type,
      reasonCode: reason.code,
      description: this.data.description,
      refundFreightFee: 0,
      evidenceFileIds: this.data.files.map((f) => f.id),
      version: this.version,
    }
    await this.send('apply', body, '/mall4cloud_order/a/aftersales')
  },
  async cancel() {
    if (this.data.canCancel)
      await this.send(
        'cancel',
        { version: integer(this.data.detail?.version, 1), reason: '消费者取消售后' },
        '/mall4cloud_order/a/aftersales/' + id(this.detailId) + '/cancel',
      )
  },
  async sendReturn() {
    if (!this.data.canReturn) return
    const carrier = this.data.carriers[this.data.carrierIndex]
    if (!carrier || !this.data.tracking.trim()) {
      this.setData({ error: '请选择承运商并填写运单号。' })
      return
    }
    await this.send(
      'return',
      {
        version: integer(this.data.detail?.version, 1),
        carrierCode: carrier.carrierCode,
        trackingNumber: this.data.tracking.trim(),
      },
      '/mall4cloud_order/a/aftersales/' + id(this.detailId) + '/return',
    )
  },
  async send(kind: string, body: object, path: string) {
    if (this.data.busy) return
    const era = accountEra(),
      owner = this.owner,
      detailId = this.detailId
    const scope = 'aftersale.' + kind + '.' + (detailId || this.orderId)
    this.setData({ busy: true, error: '' })
    try {
      const result = row(
        await writeOnce(scope, owner, body, async (data, key) => {
          const value = await protectedRequest('POST', path, { data, key })
          if (kind === 'pickup') {
            const result = parsePickup(value, id(detailId), key),
              input = row(data)
            if (result.timeSlotId !== input.timeSlotId || result.address.addrId !== input.addressId)
              return invalid()
            return result
          }
          const result = row(value)
          id(result.aftersaleId)
          if (detailId && result.aftersaleId !== detailId) return invalid()
          return result
        }),
      )
      if (!this.alive || !sameAccount(era)) return
      this.detailId = id(result.aftersaleId)
      this.orderId = ''
      await this.load()
    } catch (e) {
      if (this.alive && sameAccount(era))
        this.setData({
          error: message(e),
          pickupPending: kind === 'pickup' ? !!readIntent(scope, owner) : this.data.pickupPending,
        })
    } finally {
      if (this.alive && sameAccount(era)) this.setData({ busy: false })
    }
  },
})
