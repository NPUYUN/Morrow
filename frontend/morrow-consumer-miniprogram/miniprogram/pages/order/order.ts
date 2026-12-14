import { consumerId } from '../../services/customer'
import {
  cancelOrder,
  hideOrder,
  readLogistics,
  readOrder,
  receiveOrder,
  type Order,
} from '../../services/orders'
import { accountEra, promptLogin, readIntent, sameAccount, signedIn } from '../../services/session'
import { isId, message, unknownWrite } from '../../services/transport'
import { writeOnce } from '../../services/write'

type CancelInput = { version: number; reason: string }
const scope = (orderId: string) => 'order.cancel.' + orderId
type Logistics = Awaited<ReturnType<typeof readLogistics>>
Page({
  data: {
    entry: null as Order | null,
    logistics: null as Logistics | null,
    error: '',
    notice: '',
    logisticsError: '',
    busy: false,
    loginRequired: false,
    cancelPending: false,
  },
  alive: true,
  orderId: '',
  owner: '',
  generation: -1,
  onLoad(options: Record<string, string | undefined>) {
    this.orderId = options.id || ''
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
    const expected = accountEra()
    if (!signedIn()) {
      this.owner = ''
      this.setData({ loginRequired: true, entry: null, logistics: null, busy: false })
      return
    }
    if (!isId(this.orderId)) {
      this.setData({ error: '订单编号无效。', busy: false })
      return
    }
    if (this.generation !== expected) {
      this.owner = ''
      this.generation = expected
      this.setData({ entry: null, logistics: null, notice: '', cancelPending: false })
    }
    this.setData({ busy: true, error: '', loginRequired: false })
    try {
      const [owner, entry] = await Promise.all([consumerId(), readOrder(this.orderId)])
      if (!this.alive || !sameAccount(expected)) return
      this.owner = owner
      this.setData({
        entry,
        logistics: null,
        logisticsError: '',
        cancelPending: Boolean(readIntent<CancelInput>(scope(entry.id), owner)),
      })
    } catch (error) {
      if (this.alive) this.setData({ error: message(error), loginRequired: !signedIn() })
    } finally {
      if (this.alive) this.setData({ busy: false })
    }
  },
  async showLogistics() {
    const entry = this.data.entry,
      expected = accountEra()
    if (!entry?.canLogistics || this.data.busy) return
    this.setData({ busy: true, logisticsError: '' })
    try {
      const logistics = await readLogistics(entry.id)
      if (this.alive && sameAccount(expected)) this.setData({ logistics })
    } catch (error) {
      if (this.alive) this.setData({ logisticsError: message(error) })
    } finally {
      if (this.alive) this.setData({ busy: false })
    }
  },
  action(event: WechatMiniprogram.BaseEvent) {
    const action = String(event.currentTarget.dataset.action),
      entry = this.data.entry
    if (!entry || this.data.busy) return
    if (action === 'pay' && entry.canPay && !this.data.cancelPending) {
      wx.navigateTo({ url: '/pages/payment/payment?id=' + entry.paymentGroupId })
      return
    }
    if (action === 'apply' && entry.canApply) {
      wx.navigateTo({ url: '/pages/after-sales/after-sales?orderId=' + entry.id })
      return
    }
    if (action === 'review' || action === 'append') {
      const itemId = String(event.currentTarget.dataset.id),
        item = entry.items.find((row) => row.id === itemId)
      if (
        item &&
        ((action === 'review' && entry.canReview && item.reviewable) ||
          (action === 'append' && entry.canAppend && item.appendReviewable))
      )
        wx.navigateTo({
          url: '/pages/review/review?orderId=' + entry.id + '&itemId=' + itemId + '&mode=' + action,
        })
      return
    }
    if (
      (action === 'cancel' && !entry.canCancel) ||
      (action === 'receive' && !entry.canReceive) ||
      (action === 'hide' && !entry.canHide) ||
      !['cancel', 'receive', 'hide'].includes(action)
    )
      return
    const expected = accountEra()
    const title = action === 'receive' ? '确认收货' : action === 'hide' ? '隐藏记录' : '取消订单'
    wx.showModal({
      title,
      content:
        action === 'cancel' && entry.status === 2
          ? '取消全部未发货商品并原路退还商品实付及相应权益？当前规则不退运费。'
          : '确认' + title + '？',
      success: ({ confirm }) => {
        if (confirm && this.alive && sameAccount(expected)) void this.mutate(action, entry)
      },
    })
  },
  async mutate(action: string, entry: Order) {
    if (this.data.busy || !this.owner) return
    const expected = accountEra()
    this.setData({ busy: true, error: '', notice: '' })
    let notice = ''
    try {
      if (action === 'receive') await receiveOrder(entry)
      if (action === 'hide') {
        await hideOrder(entry)
        if (this.alive && sameAccount(expected)) wx.navigateBack()
        return
      }
      if (action === 'cancel') {
        const previous = readIntent<CancelInput>(scope(entry.id), this.owner)
        const input = previous?.input || { version: entry.version, reason: '消费者取消订单' }
        await writeOnce(scope(entry.id), this.owner, input, (body, key) =>
          cancelOrder(entry.id, body, key, entry.status === 2),
        )
      }
    } catch (error) {
      notice = unknownWrite(error) ? '操作结果待确认，请核对最新订单状态。' : message(error)
    } finally {
      if (this.alive && (sameAccount(expected) || !signedIn()) && (action !== 'hide' || notice)) {
        await this.load()
        if (this.alive) this.setData({ notice })
      }
    }
  },
})
