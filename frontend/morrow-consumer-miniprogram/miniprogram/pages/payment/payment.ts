import { consumerId } from '../../services/customer'
import {
  closePayment,
  opaque,
  readAttempt,
  readPaymentGroup,
  startPayment,
  type PaymentAttempt,
  type PaymentGroup,
} from '../../services/orders'
import {
  accountEra,
  clearIntent,
  newKey,
  promptLogin,
  readIntent,
  sameAccount,
  saveIntent,
  signedIn,
} from '../../services/session'
import { message, StoreError, unknownWrite } from '../../services/transport'
import { writeOnce } from '../../services/write'

type PaymentInput = { channel: string; attemptId?: string }
const paymentScope = (groupId: string) => 'payment.attempt.' + groupId
const finished = (status: string) => ['SUCCEEDED', 'FAILED', 'CLOSED'].includes(status)

Page({
  data: {
    group: null as PaymentGroup | null,
    attempt: null as PaymentAttempt | null,
    pending: false,
    error: '',
    notice: '',
    busy: false,
    loginRequired: false,
    mayPay: false,
  },
  alive: true,
  groupId: '',
  owner: '',
  generation: -1,
  onLoad(options: Record<string, string | undefined>) {
    this.groupId = options.id || ''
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
      this.setData({ loginRequired: true, group: null, attempt: null, busy: false })
      this.owner = ''
      return
    }
    if (this.generation !== expected) {
      this.owner = ''
      this.generation = expected
      this.setData({ group: null, attempt: null, pending: false, notice: '' })
    }
    this.setData({ busy: true, error: '', loginRequired: false })
    try {
      const groupId = opaque(this.groupId)
      const [owner, group] = await Promise.all([consumerId(), readPaymentGroup(groupId)])
      if (!this.alive || !sameAccount(expected)) return
      this.owner = owner
      const scope = paymentScope(groupId),
        intent = readIntent<PaymentInput>(scope, owner)
      let attempt: PaymentAttempt | null = null
      if (intent?.input.attemptId) attempt = await readAttempt(groupId, intent.input.attemptId)
      if (!this.alive || !sameAccount(expected)) return
      const pending = Boolean(
        intent && !finished(group.status) && (!attempt || !finished(attempt.status)),
      )
      if (intent && !pending) clearIntent(scope, owner)
      const mayPay = group.status === 'PENDING' && group.deadline > Date.now()
      this.setData({
        group,
        attempt,
        pending,
        mayPay,
        notice: pending ? '请刷新支付结果，或在待支付时恢复原请求。' : this.data.notice,
      })
    } catch (error) {
      if (this.alive) this.setData({ error: message(error), loginRequired: !signedIn() })
    } finally {
      if (this.alive) this.setData({ busy: false })
    }
  },
  start(event: WechatMiniprogram.BaseEvent) {
    const channel = String(event.currentTarget.dataset.channel)
    if (
      this.data.pending ||
      !this.data.group?.channels.some((item) => item.code === channel && item.enabled)
    )
      return
    void this.send(channel)
  },
  retry() {
    if (!this.owner || !this.data.mayPay || !this.data.pending) return
    const previous = readIntent<PaymentInput>(paymentScope(this.groupId), this.owner)
    if (previous && !previous.input.attemptId) void this.send(previous.input.channel)
    else void this.load()
  },
  async send(channel: string) {
    if (
      !this.owner ||
      this.data.busy ||
      !this.data.mayPay ||
      !this.data.group ||
      this.data.group.deadline <= Date.now()
    )
      return
    const scope = paymentScope(this.groupId),
      expected = accountEra()
    const previous = readIntent<PaymentInput>(scope, this.owner)
    if (previous && previous.input.channel !== channel) return
    this.setData({ busy: true, error: '', notice: '' })
    try {
      const intent = previous || { key: await newKey(), input: { channel } }
      if (!sameAccount(expected)) return
      if (!previous) saveIntent(scope, this.owner, intent)
      const result = await startPayment(this.groupId, intent.input.channel, intent.key)
      if (!sameAccount(expected)) return
      saveIntent(scope, this.owner, { ...intent, input: { ...intent.input, attemptId: result.id } })
      if (this.alive) this.setData({ attempt: result })
    } catch (error) {
      if (this.alive && sameAccount(expected)) {
        if (!unknownWrite(error) && !(error instanceof StoreError && error.status === 401))
          clearIntent(scope, this.owner)
        this.setData({
          notice: unknownWrite(error) ? '支付请求已发送，请先查询原支付结果。' : message(error),
        })
      }
    } finally {
      if (this.alive && (sameAccount(expected) || !signedIn())) await this.load()
    }
  },
  copyAction() {
    const url = this.data.attempt?.url
    if (url) wx.setClipboardData({ data: url })
  },
  close() {
    const group = this.data.group
    if (!group || !this.data.mayPay || this.data.pending || this.data.busy || !this.owner) return
    const expected = accountEra()
    wx.showModal({
      title: '关闭支付单',
      content: '确认关闭该次付款？',
      success: ({ confirm }) => {
        if (confirm && this.alive && sameAccount(expected)) void this.closeGroup(group)
      },
    })
  },
  async closeGroup(group: PaymentGroup) {
    const expected = accountEra(),
      scope = 'payment.close.' + group.id
    this.setData({ busy: true, error: '', notice: '' })
    try {
      const input = readIntent<{ version: number; reason: string }>(scope, this.owner)?.input || {
        version: group.version,
        reason: '消费者关闭支付',
      }
      await writeOnce(scope, this.owner, input, (body, key) => closePayment(group.id, body, key))
    } catch (error) {
      if (this.alive)
        this.setData({
          notice: unknownWrite(error) ? '关闭结果待确认，请刷新支付状态。' : message(error),
        })
    } finally {
      if (this.alive && (sameAccount(expected) || !signedIn())) await this.load()
    }
  },
})
