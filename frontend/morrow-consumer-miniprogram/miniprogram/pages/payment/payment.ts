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
  protectedRequest,
} from '../../services/session'
import { row, integer, message, StoreError, unknownWrite } from '../../services/transport'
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
    countdown: '',
    paymentPassword: '',
    testVersion: null as number | null,
    testStatus: '',
  },
  alive: true,
  timer: undefined as ReturnType<typeof setInterval> | undefined,
  onHide() {
    this.setData({ paymentPassword: '' })
    if (this.timer) clearInterval(this.timer)
    this.timer = undefined
  },
  tick() {
    const group = this.data.group
    if (!group) return
    const left = Math.max(0, Math.ceil((group.deadline - Date.now()) / 1000))
    this.setData({
      countdown: left ? `${Math.floor(left / 60)}分${left % 60}秒` : '支付期限已到，请查询最终状态',
      mayPay: group.status === 'PENDING' && left > 0,
    })
  },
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
    this.data.paymentPassword = ''
    this.alive = false
    if (this.timer) clearInterval(this.timer)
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
      this.setData({ group: null, attempt: null, pending: false, notice: '', paymentPassword: '' })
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
      this.tick()
      if (this.timer) clearInterval(this.timer)
      this.timer = setInterval(() => this.tick(), 1000)
    } catch (error) {
      if (this.alive) this.setData({ error: message(error), loginRequired: !signedIn() })
    } finally {
      if (this.alive) this.setData({ busy: false })
    }
  },
  passwordInput(event: WechatMiniprogram.Input) {
    this.setData({ paymentPassword: event.detail.value })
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
    if (channel === 'BALANCE' && !this.data.paymentPassword) {
      this.setData({ error: '请输入支付密码。' })
      return
    }
    this.setData({ busy: true, error: '', notice: '' })
    try {
      const intent = previous || { key: await newKey(), input: { channel } }
      if (!sameAccount(expected)) return
      if (!previous) saveIntent(scope, this.owner, intent)
      const result = await startPayment(
        this.groupId,
        intent.input.channel,
        intent.key,
        this.data.paymentPassword,
      )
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
      this.setData({ paymentPassword: '' })
      if (this.alive && (sameAccount(expected) || !signedIn())) await this.load()
    }
  },
  async testOutcome(event: WechatMiniprogram.BaseEvent) {
    const attempt = this.data.attempt,
      expected = accountEra()
    if (this.data.busy || !attempt || attempt.mode !== 'TEST' || attempt.channel === 'BALANCE')
      return
    this.setData({ busy: true, error: '' })
    try {
      const path = '/mall4cloud_payment/a/payment/attempts/' + attempt.id + '/test-result'
      const state = row(await protectedRequest('GET', path))
      const data = {
        outcome: String(event.currentTarget.dataset.outcome),
        version: integer(state.version),
      }
      await writeOnce('test.payment.' + attempt.id, this.owner, data, (data, key) =>
        protectedRequest('POST', path, { data, key }),
      )
    } catch (error) {
      if (this.alive && sameAccount(expected)) this.setData({ error: message(error) })
    } finally {
      if (this.alive && sameAccount(expected)) await this.load()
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
