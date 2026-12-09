import { consumerId } from '../../services/customer'
import {
  accountEra,
  sameAccount,
  protectedRequest,
  promptLogin,
  signedIn,
} from '../../services/session'
import { id, row, rows, integer, message } from '../../services/transport'
import {
  attachment,
  chooseEvidenceFile,
  uploadEvidence,
  type Attachment,
} from '../../services/attachments'
import { writeOnce } from '../../services/write'
Page({
  data: {
    list: [] as Record<string, unknown>[],
    files: [] as Attachment[],
    content: '',
    rating: 5,
    anonymous: false,
    error: '',
    notice: '',
    busy: false,
    editing: false,
    append: false,
  },
  orderId: '',
  itemId: '',
  reviewId: '',
  version: 0,
  owner: '',
  alive: true,
  onLoad(options: Record<string, string>) {
    this.orderId = options.orderId || ''
    this.itemId = options.itemId || ''
    this.setData({ editing: !!this.itemId, append: options.mode === 'append' })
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
      this.owner = await consumerId()
      const result = row(
        await protectedRequest('GET', '/mall4cloud_product/a/reviews/page', {
          query: { pageNum: 1, pageSize: 100 },
        }),
      )
      const list: Record<string, unknown>[] = rows(result.list).map((v) => {
        const r = row(v)
        return { ...r, reviewId: id(r.reviewId) }
      })
      if (!this.alive || !sameAccount(era)) return
      if (this.itemId && this.data.append) {
        const existing = list.find((r) => String(r.orderItemId) === this.itemId)
        if (!existing) throw new Error('未找到该商品的主评价，请先查看我的评价。')
        this.reviewId = id(existing.reviewId)
        this.version = integer(existing.version, 1)
      }
      this.setData({ list })
    } catch (e) {
      if (this.alive && sameAccount(era)) this.setData({ error: message(e) })
    } finally {
      if (this.alive && sameAccount(era)) this.setData({ busy: false })
    }
  },
  content(e: WechatMiniprogram.Input) {
    this.setData({ content: e.detail.value })
  },
  rating(e: WechatMiniprogram.BaseEvent) {
    this.setData({ rating: Number(e.currentTarget.dataset.value) })
  },
  anonymous(e: WechatMiniprogram.SwitchChange) {
    this.setData({ anonymous: e.detail.value })
  },
  async upload() {
    if (this.data.busy || this.data.files.length >= 9) return
    const era = accountEra()
    try {
      const picked = await chooseEvidenceFile()
      if (!picked) return
      this.setData({ busy: true })
      const file = await uploadEvidence(this.owner, 'REVIEW', this.itemId, picked)
      if (this.alive && sameAccount(era)) this.setData({ files: [...this.data.files, file] })
    } catch (e) {
      if (this.alive) this.setData({ error: message(e) })
    } finally {
      if (this.alive) this.setData({ busy: false })
    }
  },
  async refresh() {
    const era = accountEra()
    try {
      const files = await Promise.all(this.data.files.map((f) => attachment(f.id, f.name)))
      if (this.alive && sameAccount(era)) this.setData({ files })
    } catch (e) {
      if (this.alive) this.setData({ error: message(e) })
    }
  },
  remove(e: WechatMiniprogram.BaseEvent) {
    this.setData({
      files: this.data.files.filter((f) => f.id !== String(e.currentTarget.dataset.id)),
    })
  },
  async submit() {
    if (this.data.busy || !this.itemId) return
    const era = accountEra()
    this.setData({ busy: true, error: '', notice: '' })
    try {
      if (this.data.files.some((f) => f.status !== 'READY'))
        throw new Error('请等待图片校验通过或移除未通过图片。')
      const common = { content: this.data.content, imageFileIds: this.data.files.map((f) => f.id) }
      const body = this.data.append
        ? { ...common, version: this.version }
        : {
            ...common,
            orderItemId: id(this.itemId),
            rating: this.data.rating,
            logisticsRating: this.data.rating,
            serviceRating: this.data.rating,
            anonymous: this.data.anonymous,
          }
      const path =
        '/mall4cloud_product/a/reviews' +
        (this.data.append ? '/' + id(this.reviewId) + '/append' : '')
      await writeOnce(
        'review.' + (this.data.append ? 'append.' : 'create.') + this.itemId,
        this.owner,
        body,
        (input, key) => protectedRequest('POST', path, { data: input, key }),
      )
      if (this.alive && sameAccount(era)) {
        this.setData({ editing: false, notice: '评价已提交。' })
        await this.load()
      }
    } catch (e) {
      if (this.alive && sameAccount(era)) this.setData({ error: message(e) })
    } finally {
      if (this.alive && sameAccount(era)) this.setData({ busy: false })
    }
  },
})
