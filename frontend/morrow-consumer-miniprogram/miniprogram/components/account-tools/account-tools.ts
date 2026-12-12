import {
  protectedRequest,
  accountEra,
  sameAccount,
  promptLogin,
  signedIn,
  readIntent,
  clearIntent,
} from '../../services/session'
import { consumerId } from '../../services/customer'
import { row, rows, id, integer, optionalText, request, message } from '../../services/transport'
import { money } from '../../services/catalog'
import { writeOnce } from '../../services/write'
import {
  chooseEvidenceFile,
  uploadEvidence,
  attachment,
  type Attachment,
} from '../../services/attachments'
type RecordData = Record<string, unknown>
const empty = () => ({
  shopName: '',
  contactName: '',
  contactPhone: '',
  description: '',
  businessAddress: '',
  categoryIds: [] as string[],
  qualificationFileIds: [] as string[],
  version: 0,
})
Component({
  options: { pureDataPattern: /^_/ },
  properties: { kind: { type: String, value: 'balance' }, era: Number },
  data: {
    account: null as RecordData | null,
    list: [] as RecordData[],
    application: null as RecordData | null,
    form: empty(),
    categories: [] as { id: string; name: string; checked?: boolean }[],
    uploads: [] as Attachment[],
    busy: false,
    error: '',
    notice: '',
    requestId: '',
    smsCode: '',
    activationPending: false,
    password: '',
    confirm: '',
    page: 1,
    pages: 0,
    _alive: true,
    _generation: 0,
    _owner: '',
  },
  observers: {
    'kind, era'() {
      this.setData({
        account: null,
        list: [],
        application: null,
        form: empty(),
        uploads: [],
        page: 1,
        pages: 0,
        password: '',
        confirm: '',
        requestId: '',
        smsCode: '',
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
      this.data.password = ''
      this.data.smsCode = ''
    },
  },
  methods: {
    async load() {
      if (!signedIn()) {
        promptLogin()
        return
      }
      const era = accountEra(),
        current = ++this.data._generation,
        kind = this.properties.kind
      const active = () => this.data._alive && sameAccount(era) && current === this.data._generation
      this.setData({ busy: true, error: '' })
      try {
        this.data._owner = await consumerId()
        if (kind === 'balance') {
          const [account, result] = await Promise.all([
            protectedRequest('GET', '/mall4cloud_payment/a/balance'),
            protectedRequest('GET', '/mall4cloud_payment/a/balance/ledger', {
              query: { pageNum: this.data.page, pageSize: 20 },
            }),
          ])
          const value = row(account),
            page = row(result)
          if (active())
            this.setData({
              account: {
                ...value,
                balance: money(integer(value.balanceFee)),
                available: money(integer(value.availableFee)),
                reserved: money(integer(value.reservedFee)),
              },
              list: rows(page.list).map((item) => {
                const data = row(item)
                return {
                  ...data,
                  delta: money(Number(data.deltaFee)),
                  balance: money(integer(data.balanceAfterFee)),
                }
              }),
              pages: integer(page.pages),
            })
        } else if (kind === 'security') {
          const security = row(await protectedRequest('GET', '/mall4cloud_auth/a/security'))
          if (active()) this.setData({ account: security })
        } else {
          const value = await protectedRequest('GET', '/mall4cloud_multishop/a/shop-application')
          const application = value ? row(value) : null
          const pending = readIntent<{ shopId: string; smsRequestId: string }>(
            'merchant.activate',
            this.data._owner,
          )
          if (
            application?.merchantActivated &&
            pending &&
            pending.input.shopId === application.shopId
          )
            clearIntent('merchant.activate', this.data._owner)
          const recovering =
            pending &&
            application &&
            !application.merchantActivated &&
            pending.input.shopId === application.shopId
          const tree = rows(
            await request('GET', '/mall4cloud_product/ua/category/shop_category_list', {
              query: { shopId: '0' },
            }),
          )
          const flatten = (values: unknown[]): { id: string; name: string }[] =>
            values.flatMap((value) => {
              const item = row(value)
              return [
                ...(item.level === 2 && item.status !== 0
                  ? [{ id: id(item.categoryId), name: optionalText(item.name) }]
                  : []),
                ...flatten(rows(item.categories || [])),
              ]
            })
          if (active())
            this.setData({
              application,
              activationPending: !!recovering,
              requestId: recovering ? pending.input.smsRequestId : this.data.requestId,
              form: application
                ? {
                    shopName: optionalText(application.shopName),
                    contactName: optionalText(application.contactName),
                    contactPhone: optionalText(application.contactPhone),
                    description: optionalText(application.description),
                    businessAddress: optionalText(application.businessAddress),
                    categoryIds: rows(application.categoryIds).map(id),
                    qualificationFileIds: rows(application.qualificationFileIds).map(id),
                    version: integer(application.version),
                  }
                : empty(),
              categories: flatten(tree).map((item) => ({
                ...item,
                checked: !!application && rows(application.categoryIds).includes(item.id),
              })),
            })
        }
      } catch (error) {
        if (active()) this.setData({ error: message(error) })
      } finally {
        if (active()) this.setData({ busy: false })
      }
    },
    input(event: WechatMiniprogram.Input) {
      const field = String(event.currentTarget.dataset.field)
      if (['password', 'confirm', 'smsCode'].includes(field))
        this.setData({ [field]: event.detail.value })
      else if (
        ['shopName', 'contactName', 'contactPhone', 'description', 'businessAddress'].includes(
          field,
        )
      )
        this.setData({ ['form.' + field]: event.detail.value })
    },
    sms(event: WechatMiniprogram.CustomEvent<{ requestId: string; code: string }>) {
      this.setData({ requestId: event.detail.requestId, smsCode: event.detail.code })
    },
    categories(event: WechatMiniprogram.CheckboxGroupChange) {
      this.setData({ 'form.categoryIds': event.detail.value })
    },
    async savePassword() {
      if (this.data.busy || !this.data.account) return
      if (
        this.data.password !== this.data.confirm ||
        !this.data.requestId ||
        !/^.{6,20}$/.test(this.data.password)
      ) {
        this.setData({ error: '请核对验证码和两次输入的支付密码。' })
        return
      }
      const era = accountEra()
      this.setData({ busy: true, error: '' })
      try {
        await protectedRequest('PUT', '/mall4cloud_auth/a/payment-password', {
          data: {
            smsRequestId: this.data.requestId,
            smsCode: this.data.smsCode,
            newPassword: this.data.password,
            version: integer(this.data.account.paymentPasswordVersion),
          },
        })
        if (this.data._alive && sameAccount(era)) {
          this.setData({
            password: '',
            confirm: '',
            smsCode: '',
            requestId: '',
            notice: '支付密码已保存。',
          })
          await this.load()
        }
      } catch (error) {
        if (this.data._alive && sameAccount(era)) {
          this.setData({ error: message(error) })
          await this.load()
        }
      } finally {
        if (this.data._alive && sameAccount(era)) this.setData({ busy: false })
      }
    },
    async upload() {
      if (
        this.data.busy ||
        this.data.uploads.length + this.data.form.qualificationFileIds.length >= 9
      )
        return
      const era = accountEra()
      this.setData({ busy: true, error: '' })
      try {
        const file = await chooseEvidenceFile()
        if (!file) return
        const result = await uploadEvidence(
          this.data._owner,
          'SHOP_QUALIFICATION',
          this.data._owner,
          file,
        )
        if (this.data._alive && sameAccount(era))
          this.setData({ uploads: [...this.data.uploads, result] })
      } catch (error) {
        if (this.data._alive && sameAccount(era)) this.setData({ error: message(error) })
      } finally {
        if (this.data._alive && sameAccount(era)) this.setData({ busy: false })
      }
    },
    async refreshFile(event: WechatMiniprogram.BaseEvent) {
      const fileId = String(event.currentTarget.dataset.id),
        era = accountEra(),
        file = this.data.uploads.find((file) => file.id === fileId)
      if (!file) return
      try {
        const result = await attachment(fileId, file.name)
        if (this.data._alive && sameAccount(era))
          this.setData({
            uploads: this.data.uploads.map((file) => (file.id === fileId ? result : file)),
          })
      } catch (error) {
        if (this.data._alive && sameAccount(era)) this.setData({ error: message(error) })
      }
    },
    removeFile(event: WechatMiniprogram.BaseEvent) {
      const fileId = String(event.currentTarget.dataset.id)
      this.setData({
        uploads: this.data.uploads.filter((file) => file.id !== fileId),
        'form.qualificationFileIds': this.data.form.qualificationFileIds.filter(
          (file) => file !== fileId,
        ),
      })
    },
    async saveApplication(event: WechatMiniprogram.BaseEvent) {
      if (
        this.data.busy ||
        (this.data.application &&
          !['DRAFT', 'REJECTED'].includes(String(this.data.application.status)))
      )
        return
      const submit = event.currentTarget.dataset.submit === 'true',
        era = accountEra()
      this.setData({ busy: true, error: '', notice: '' })
      try {
        if (submit && this.data.uploads.some((file) => file.status !== 'READY'))
          throw new Error('请等待全部资质文件校验完成。')
        const body = {
          ...this.data.form,
          qualificationFileIds: [
            ...new Set([
              ...this.data.form.qualificationFileIds,
              ...this.data.uploads.filter((file) => file.status === 'READY').map((file) => file.id),
            ]),
          ],
        }
        const base = '/mall4cloud_multishop/a/shop-application'
        if (submit)
          await writeOnce('shop-application.submit', this.data._owner, body, (data, key) =>
            protectedRequest('POST', base + '/submit', { data, key }),
          )
        else await protectedRequest('PUT', base + '/draft', { data: body })
        if (this.data._alive && sameAccount(era)) {
          this.setData({ uploads: [], notice: submit ? '申请已提交。' : '草稿已保存。' })
          await this.load()
        }
      } catch (error) {
        if (this.data._alive && sameAccount(era)) this.setData({ error: message(error) })
      } finally {
        if (this.data._alive && sameAccount(era)) this.setData({ busy: false })
      }
    },
    async activate() {
      if (this.data.busy || !this.data.application?.shopId) return
      if (this.data.password !== this.data.confirm || !this.data.requestId) {
        this.setData({ error: '请核对验证码和商家登录密码。' })
        return
      }
      const era = accountEra(),
        { password, smsCode } = this.data
      this.setData({ busy: true, error: '' })
      try {
        const input = {
          shopId: id(this.data.application.shopId),
          smsRequestId: this.data.requestId,
        }
        await writeOnce('merchant.activate', this.data._owner, input, (body, key) =>
          protectedRequest('POST', '/mall4cloud_auth/a/merchant-activation', {
            data: { ...body, smsCode, newPassword: password },
            key,
          }),
        )
        if (this.data._alive && sameAccount(era)) {
          this.setData({ password: '', confirm: '', smsCode: '', notice: '商家账号已激活。' })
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
  },
})
