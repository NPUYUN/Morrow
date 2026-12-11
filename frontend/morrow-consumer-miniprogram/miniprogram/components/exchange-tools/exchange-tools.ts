import {
  accountEra,
  sameAccount,
  protectedRequest,
  signedIn,
  promptLogin,
} from '../../services/session'
import { consumerId, addresses, type Address } from '../../services/customer'
import { request, row, rows, id, integer, message, publicImage } from '../../services/transport'
import { writeOnce } from '../../services/write'
Component({
  options: { pureDataPattern: /^_/ },
  properties: { era: Number },
  observers: {
    era() {
      this.setData({
        selected: null,
        list: [],
        orders: [],
        addresses: [],
        addressIndex: -1,
        notice: '',
      })
      void this.load()
    },
  },
  data: {
    list: [] as Record<string, unknown>[],
    orders: [] as Record<string, unknown>[],
    selected: null as Record<string, unknown> | null,
    quantity: '1',
    addresses: [] as Address[],
    addressLabels: [] as string[],
    addressIndex: -1,
    busy: false,
    error: '',
    notice: '',
    page: 1,
    pages: 0,
    orderPage: 1,
    orderPages: 0,
    _owner: '',
    _alive: true,
    _generation: 0,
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
      if (!signedIn()) {
        promptLogin()
        return
      }
      const era = accountEra(),
        current = ++this.data._generation
      const active = () => this.data._alive && sameAccount(era) && current === this.data._generation
      this.setData({ busy: true, error: '' })
      try {
        this.data._owner = await consumerId()
        const [catalog, mine, locations] = await Promise.all([
          request('GET', '/mall4cloud_product/ua/exchanges/page', {
            query: { pageNum: this.data.page, pageSize: 12 },
          }),
          protectedRequest('GET', '/mall4cloud_order/a/exchange-orders/page', {
            query: { pageNum: this.data.orderPage, pageSize: 12 },
          }),
          addresses(),
        ])
        const page = row(catalog),
          orders = row(mine)
        if (active())
          this.setData({
            list: rows(page.list).map((value) => {
              const item = row(value)
              return { ...item, imgUrl: publicImage(item.imgUrl) }
            }),
            pages: integer(page.pages),
            orders: rows(orders.list).map(row),
            orderPages: integer(orders.pages),
            addresses: locations,
            addressLabels: locations.map((value) => value.consignee + ' ' + value.full),
          })
      } catch (error) {
        if (active()) this.setData({ error: message(error) })
      } finally {
        if (active()) this.setData({ busy: false })
      }
    },
    select(event: WechatMiniprogram.BaseEvent) {
      if (!this.data.busy)
        this.setData({
          selected:
            this.data.list.find(
              (item) => item.exchangeProductId === event.currentTarget.dataset.id,
            ) || null,
          quantity: '1',
        })
    },
    quantity(event: WechatMiniprogram.Input) {
      this.setData({ quantity: event.detail.value })
    },
    address(event: WechatMiniprogram.PickerChange) {
      this.setData({ addressIndex: Number(event.detail.value) })
    },
    close() {
      if (!this.data.busy) this.setData({ selected: null })
    },
    async exchange() {
      if (this.data.busy || !this.data.selected || !this.data.addresses[this.data.addressIndex])
        return
      const era = accountEra(),
        quantity = Number(this.data.quantity)
      if (!Number.isSafeInteger(quantity) || quantity < 1 || quantity > 999) {
        this.setData({ error: '请填写有效数量。' })
        return
      }
      this.setData({ busy: true, error: '' })
      try {
        const input = {
          exchangeProductId: id(this.data.selected.exchangeProductId),
          addressId: this.data.addresses[this.data.addressIndex].id,
          quantity,
        }
        const result = row(
          await writeOnce(
            'exchange.' + input.exchangeProductId,
            this.data._owner,
            input,
            (data, key) =>
              protectedRequest('POST', '/mall4cloud_order/a/exchange-orders', { data, key }),
          ),
        )
        id(result.exchangeOrderId)
        if (this.data._alive && sameAccount(era)) {
          this.setData({ selected: null, notice: '兑换已创建，免现金运费。' })
          await this.load()
        }
      } catch (error) {
        if (this.data._alive && sameAccount(era)) this.setData({ error: message(error) })
      } finally {
        if (this.data._alive && sameAccount(era)) this.setData({ busy: false })
      }
    },
    async cancel(event: WechatMiniprogram.BaseEvent) {
      if (this.data.busy) return
      const order = this.data.orders.find(
          (item) => item.exchangeOrderId === event.currentTarget.dataset.id,
        ),
        era = accountEra()
      if (!order || order.status !== 'WAIT_SHIPMENT') return
      this.setData({ busy: true, error: '' })
      try {
        const input = { version: integer(order.version, 1), reason: '消费者取消未发货兑换单' }
        await writeOnce(
          'exchange.cancel.' + id(order.exchangeOrderId),
          this.data._owner,
          input,
          (data, key) =>
            protectedRequest(
              'POST',
              '/mall4cloud_order/a/exchange-orders/' + id(order.exchangeOrderId) + '/cancel',
              { data, key },
            ),
        )
        if (this.data._alive && sameAccount(era)) {
          this.setData({ notice: '取消已受理，积分与库存按原记录恢复。' })
          await this.load()
        }
      } catch (error) {
        if (this.data._alive && sameAccount(era)) this.setData({ error: message(error) })
      } finally {
        if (this.data._alive && sameAccount(era)) this.setData({ busy: false })
      }
    },
    previous() {
      if (this.data.page > 1) {
        this.setData({ page: this.data.page - 1 })
        void this.load()
      }
    },
    next() {
      if (this.data.page < this.data.pages) {
        this.setData({ page: this.data.page + 1 })
        void this.load()
      }
    },
    orderPrevious() {
      if (this.data.orderPage > 1) {
        this.setData({ orderPage: this.data.orderPage - 1 })
        void this.load()
      }
    },
    orderNext() {
      if (this.data.orderPage < this.data.orderPages) {
        this.setData({ orderPage: this.data.orderPage + 1 })
        void this.load()
      }
    },
  },
})
