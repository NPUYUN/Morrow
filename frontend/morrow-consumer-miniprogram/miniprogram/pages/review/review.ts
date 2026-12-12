import { consumerId } from '../../services/customer'
import {
  accountEra,
  sameAccount,
  protectedRequest,
  promptLogin,
  signedIn,
  readIntent,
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
    editMain: false,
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
  async beginEdit(event: WechatMiniprogram.BaseEvent) {
    if (this.data.busy) return
    const era = accountEra(),
      review = this.data.list.find((r) => r.reviewId === String(event.currentTarget.dataset.id))
    if (!review || review.canEdit !== true) return
    this.setData({ busy: true, error: '' })
    try {
      this.reviewId = id(review.reviewId)
      this.itemId = id(review.orderItemId)
      this.version = integer(review.version, 1)
      const previous = readIntent<{ content: string; imageFileIds: string[]; version: number }>(
        'review.edit.' + this.reviewId,
        this.owner,
      )
      const ids = previous ? previous.input.imageFileIds : rows(review.imageFileIds).map(id)
      const files = await Promise.all(ids.map((file) => attachment(file, '评价图片')))
      if (this.alive && sameAccount(era)) {
        if (previous) this.version = previous.input.version
        this.setData({
          editing: true,
          editMain: true,
          append: false,
          content: previous ? previous.input.content : String(review.content || ''),
          files,
        })
      }
    } catch (e) {
      if (this.alive && sameAccount(era)) this.setData({ error: message(e) })
    } finally {
      if (this.alive && sameAccount(era)) this.setData({ busy: false })
    }
  },
  cancelEdit() {
    if (!this.data.busy) this.setData({ editing: false, editMain: false, files: [], content: '' })
  },
  async submit() {
    if (this.data.busy || !this.itemId) return
    const era = accountEra()
    this.setData({ busy: true, error: '', notice: '' })
    try {
      if (this.data.files.some((f) => f.status !== 'READY'))
        throw new Error('请等待图片校验通过或移除未通过图片。')
      const common = { content: this.data.content, imageFileIds: this.data.files.map((f) => f.id) }
      const body =
        this.data.append || this.data.editMain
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
        (this.data.editMain
          ? '/' + id(this.reviewId)
          : this.data.append
            ? '/' + id(this.reviewId) + '/append'
            : '')
      await writeOnce(
        this.data.editMain
          ? 'review.edit.' + this.reviewId
          : 'review.' + (this.data.append ? 'append.' : 'create.') + this.itemId,
        this.owner,
        body,
        async (input, key) => {
          if (this.data.editMain) {
            const mine = row(
              await protectedRequest('GET', '/mall4cloud_product/a/reviews/page', {
                query: { pageNum: 1, pageSize: 100 },
              }),
            )
            const current = rows(mine.list)
              .map(row)
              .find((r) => String(r.reviewId) === this.reviewId)
            if (
              current &&
              Number(current.version) > Number((input as { version?: number }).version) &&
              current.content === input.content &&
              JSON.stringify(current.imageFileIds) === JSON.stringify(input.imageFileIds)
            )
              return current
          }
          return protectedRequest(this.data.editMain ? 'PUT' : 'POST', path, { data: input, key })
        },
      )
      if (this.alive && sameAccount(era)) {
        this.setData({ editing: false, editMain: false, notice: '评价已提交。' })
        await this.load()
      }
    } catch (e) {
      if (this.alive && sameAccount(era)) this.setData({ error: message(e) })
    } finally {
      if (this.alive && sameAccount(era)) this.setData({ busy: false })
    }
  },
})
