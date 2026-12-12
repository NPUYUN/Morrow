import { addresses, consumerId } from '../../services/customer'
import { accountEra, sameAccount, protectedRequest, readIntent } from '../../services/session'
import { row, integer, message, unknownWrite } from '../../services/transport'
import { writeOnce } from '../../services/write'
type Invoice = { status: string; reason: string; documentUrl: string; version: number }
Component({
  options: { pureDataPattern: /^_/ },
  properties: { orderId: String, status: Number, version: Number, era: Number },
  data: {
    list: [] as Awaited<ReturnType<typeof addresses>>,
    choice: 0,
    reason: '',
    open: false,
    busy: false,
    error: '',
    unknown: false,
    invoice: null as Invoice | null,
    voucher: '',
    _alive: true,
    _generation: 0,
  },
  observers: {
    'orderId,era'() {
      this.data._generation++
      this.setData({
        list: [],
        choice: 0,
        reason: '',
        open: false,
        busy: false,
        error: '',
        unknown: false,
        invoice: null,
        voucher: '',
      })
      void this.load()
    },
  },
  lifetimes: {
    attached() {
      this.data._alive = true
      void this.load()
    },
    detached() {
      this.data._alive = false
      this.data._generation++
    },
  },
  methods: {
    async load() {
      if (!this.properties.orderId) return
      const era = accountEra(),
        generation = this.data._generation
      try {
        const result = row(
          await protectedRequest(
            'GET',
            '/mall4cloud_order/a/orders/' + this.properties.orderId + '/invoice',
          ),
        )
        if (result.isTest !== true) throw new Error('发票凭证来源无效。')
        if (this.data._alive && sameAccount(era) && generation === this.data._generation)
          this.setData({
            invoice: {
              status:
                (
                  {
                    NOT_REQUESTED: '未申请',
                    REQUESTED: '待处理',
                    PROCESSING: '处理中',
                    COMPLETED: '已完成',
                    REJECTED: '已驳回',
                  } as Record<string, string>
                )[String(result.status)] || '状态无效',
              reason: String(result.reason || ''),
              documentUrl: String(result.documentUrl || ''),
              version: integer(result.version, 1),
            },
          })
      } catch (e) {
        if (this.data._alive && sameAccount(era) && generation === this.data._generation)
          this.setData({ error: message(e) })
      }
    },
    async choose() {
      if (this.data.busy) return
      const era = accountEra(),
        generation = this.data._generation
      this.setData({ busy: true, error: '' })
      try {
        const list = await addresses(),
          owner = await consumerId(),
          previous = readIntent<{ addressId: string; reason: string; version: number }>(
            'order.address.' + this.properties.orderId,
            owner,
          )
        if (this.data._alive && sameAccount(era) && generation === this.data._generation)
          this.setData({
            list: list.filter((a) => a.usable),
            open: true,
            unknown: !!previous,
            reason: previous?.input.reason || '',
            choice: Math.max(
              0,
              list.filter((a) => a.usable).findIndex((a) => a.id === previous?.input.addressId),
            ),
          })
      } catch (e) {
        if (this.data._alive && sameAccount(era)) this.setData({ error: message(e) })
      } finally {
        if (this.data._alive && sameAccount(era)) this.setData({ busy: false })
      }
    },
    choice(e: WechatMiniprogram.PickerChange) {
      this.setData({ choice: Number(e.detail.value) })
    },
    reason(e: WechatMiniprogram.Input) {
      this.setData({ reason: e.detail.value })
    },
    async save() {
      if (this.data.busy || !this.data.list.length) return
      const era = accountEra(),
        generation = this.data._generation,
        order = this.properties.orderId
      this.setData({ busy: true, error: '' })
      try {
        const owner = await consumerId(),
          scope = 'order.address.' + order,
          previous = readIntent<{ addressId: string; reason: string; version: number }>(
            scope,
            owner,
          ),
          body = previous?.input || {
            addressId: this.data.list[this.data.choice].id,
            reason: this.data.reason.trim(),
            version: this.properties.version,
          }
        if (!body.reason) throw new Error('请填写修改原因。')
        await writeOnce(scope, owner, body, (input) =>
          protectedRequest('PUT', '/mall4cloud_order/a/orders/' + order + '/address', {
            data: input,
          }),
        )
        if (this.data._alive && sameAccount(era) && generation === this.data._generation) {
          this.setData({ open: false, unknown: false })
          this.triggerEvent('refresh')
        }
      } catch (e) {
        if (this.data._alive && sameAccount(era) && generation === this.data._generation)
          this.setData({ error: message(e), unknown: unknownWrite(e) })
      } finally {
        if (this.data._alive && sameAccount(era) && generation === this.data._generation)
          this.setData({ busy: false })
      }
    },
    async voucher() {
      const url = this.data.invoice?.documentUrl
      if (!url || this.data.busy) return
      const era = accountEra(),
        generation = this.data._generation
      this.setData({ busy: true, error: '' })
      try {
        if (url.startsWith('/mall4cloud_order/')) {
          const value = row(await protectedRequest('GET', url))
          if (value.isTest !== true) throw new Error('凭证无效。')
          if (this.data._alive && sameAccount(era) && generation === this.data._generation)
            this.setData({
              voucher:
                'TEST 电子凭证（不具税务效力）\n订单 ' +
                String(value.orderId) +
                '\n' +
                JSON.stringify(value.invoice) +
                '\n' +
                String(value.processedAt),
            })
        } else if (/^https?:\/\//.test(url)) {
          const result = await new Promise<WechatMiniprogram.DownloadFileSuccessCallbackResult>(
            (resolve, reject) => wx.downloadFile({ url, success: resolve, fail: reject }),
          )
          if (result.statusCode !== 200) throw new Error('凭证文件读取失败。')
          if (this.data._alive && sameAccount(era) && generation === this.data._generation)
            await wx.openDocument({ filePath: result.tempFilePath, showMenu: true })
        } else throw new Error('凭证地址无效。')
      } catch (e) {
        if (this.data._alive && sameAccount(era) && generation === this.data._generation)
          this.setData({ error: message(e) })
      } finally {
        if (this.data._alive && sameAccount(era) && generation === this.data._generation)
          this.setData({ busy: false })
      }
    },
  },
})
