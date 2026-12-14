import {
  addresses,
  deleteAddress,
  regions,
  saveAddress,
  type Address,
  type Region,
} from '../../services/customer'
import { accountEra, promptLogin, sameAccount, signedIn } from '../../services/session'
import { message, unknownWrite } from '../../services/transport'

type RegionType = 'province' | 'city' | 'area'
type Input = {
  consignee: string
  mobile: string
  addr: string
  postCode: string
  isDefault: boolean
}
const blank = (): Input => ({ consignee: '', mobile: '', addr: '', postCode: '', isDefault: false })

Page({
  data: {
    entries: [] as Address[],
    loginRequired: false,
    error: '',
    notice: '',
    busy: false,
    editing: false,
    editingId: '',
    form: blank(),
    provinces: [] as Region[],
    cities: [] as Region[],
    areas: [] as Region[],
    provinceIndex: -1,
    cityIndex: -1,
    areaIndex: -1,
    regionLoading: false,
  },
  alive: true,
  seq: 0,
  regionSeq: 0,
  gen: -1,
  onShow() {
    if (this.gen !== accountEra()) {
      this.gen = accountEra()
      this.close()
      this.setData({ entries: [] })
    }
    void this.load()
  },
  onUnload() {
    this.alive = false
  },
  login() {
    promptLogin()
  },
  async load() {
    const expected = accountEra(),
      seq = ++this.seq
    if (!signedIn()) {
      this.setData({ entries: [], loginRequired: true, busy: false })
      return
    }
    this.setData({ busy: true, loginRequired: false, error: '' })
    try {
      const entries = await addresses()
      if (this.alive && seq === this.seq && sameAccount(expected)) this.setData({ entries })
    } catch (error) {
      if (this.alive && seq === this.seq)
        this.setData({ error: message(error), loginRequired: !signedIn() })
    } finally {
      if (this.alive && seq === this.seq) this.setData({ busy: false })
    }
  },
  async edit(event: WechatMiniprogram.BaseEvent) {
    if (this.data.busy || this.data.regionLoading || !promptLogin()) return
    const editingId = String(event.currentTarget.dataset.id || '')
    const current = this.data.entries.find((item) => item.id === editingId)
    const seq = ++this.regionSeq,
      expected = accountEra()
    const relevant = () => this.alive && seq === this.regionSeq && sameAccount(expected)
    this.setData({
      editing: true,
      editingId,
      error: '',
      notice: '',
      form: current
        ? {
            consignee: current.consignee,
            mobile: current.mobile,
            addr: current.addr,
            postCode: current.postCode,
            isDefault: current.isDefault === 1,
          }
        : blank(),
      regionLoading: true,
      provinces: [],
      cities: [],
      areas: [],
      provinceIndex: -1,
      cityIndex: -1,
      areaIndex: -1,
    })
    try {
      const provinces = await regions()
      if (!relevant()) return
      const provinceIndex = provinces.findIndex((item) => item.id === current?.provinceId)
      this.setData({ provinces, provinceIndex })
      if (provinceIndex < 0) return
      const cities = await regions(provinces[provinceIndex].id)
      if (!relevant()) return
      const cityIndex = cities.findIndex((item) => item.id === current?.cityId)
      this.setData({ cities, cityIndex })
      if (cityIndex < 0) return
      const areas = await regions(cities[cityIndex].id)
      if (relevant())
        this.setData({ areas, areaIndex: areas.findIndex((item) => item.id === current?.areaId) })
    } catch (error) {
      if (relevant()) this.setData({ error: message(error) })
    } finally {
      if (relevant()) this.setData({ regionLoading: false })
    }
  },
  close() {
    this.regionSeq++
    this.setData({ editing: false, editingId: '', form: blank(), regionLoading: false })
  },
  input(event: WechatMiniprogram.CustomEvent<{ value: string }>) {
    const field = String(event.currentTarget.dataset.field)
    if (!['consignee', 'mobile', 'addr', 'postCode'].includes(field)) return
    this.setData({ form: { ...this.data.form, [field]: event.detail.value } })
  },
  setDefault(event: WechatMiniprogram.CustomEvent<{ value: boolean }>) {
    this.setData({ form: { ...this.data.form, isDefault: event.detail.value } })
  },
  async region(event: WechatMiniprogram.CustomEvent<{ value: string }>) {
    if (this.data.busy || this.data.regionLoading) return
    const type = event.currentTarget.dataset.type as RegionType,
      index = Number(event.detail.value)
    if (type === 'area') {
      if (this.data.areas[index]) this.setData({ areaIndex: index })
      return
    }
    const choice = type === 'province' ? this.data.provinces[index] : this.data.cities[index]
    if (!choice) return
    const seq = ++this.regionSeq,
      expected = accountEra()
    const relevant = () => this.alive && seq === this.regionSeq && sameAccount(expected)
    if (type === 'province') this.setData({ provinceIndex: index, cityIndex: -1, cities: [] })
    else this.setData({ cityIndex: index })
    this.setData({ areas: [], areaIndex: -1, regionLoading: true, error: '' })
    try {
      const items = await regions(choice.id)
      if (relevant()) {
        if (type === 'province') this.setData({ cities: items })
        else this.setData({ areas: items })
      }
    } catch (error) {
      if (relevant()) this.setData({ error: message(error) })
    } finally {
      if (relevant()) this.setData({ regionLoading: false })
    }
  },
  async save() {
    if (this.data.busy || this.data.regionLoading || !promptLogin()) return
    const { form, editingId, provinces, provinceIndex, cities, cityIndex, areas, areaIndex } =
      this.data
    const province = provinces[provinceIndex],
      city = cities[cityIndex],
      area = areas[areaIndex]
    const consignee = form.consignee.trim(),
      addr = form.addr.trim(),
      postCode = form.postCode.trim()
    if (
      !province ||
      !city ||
      !area ||
      !consignee ||
      !/^1\d{10}$/.test(form.mobile) ||
      !addr ||
      (postCode && !/^\d{6}$/.test(postCode))
    ) {
      this.setData({ error: '请核对收货人、手机号、省市区、详细地址及邮编。' })
      return
    }
    const previous = this.data.entries.find((item) => item.id === editingId)
    const expected = accountEra()
    this.setData({ busy: true, error: '', notice: '' })
    let notice = ''
    try {
      await saveAddress(
        {
          consignee,
          mobile: form.mobile,
          provinceId: province.id,
          cityId: city.id,
          areaId: area.id,
          province: province.name,
          city: city.name,
          area: area.name,
          addr,
          postCode,
          isDefault: form.isDefault ? 1 : 0,
        },
        previous,
      )
      notice = '收货地址已保存。'
    } catch (error) {
      notice = unknownWrite(error) ? '保存结果待确认，请核对最新地址列表。' : message(error)
    }
    if (this.alive && (sameAccount(expected) || !signedIn())) {
      this.close()
      await this.load()
      if (this.alive) this.setData({ notice })
    }
  },
  remove(event: WechatMiniprogram.BaseEvent) {
    if (this.data.busy) return
    const target = this.data.entries.find(
      (item) => item.id === String(event.currentTarget.dataset.id),
    )
    if (!target || target.isDefault === 1) return
    const expected = accountEra()
    wx.showModal({
      title: '删除收货地址',
      content: '确认删除该地址？',
      success: (result) => {
        if (result.confirm && this.alive && sameAccount(expected)) void this.sendDelete(target)
      },
    })
  },
  async sendDelete(entry: Address) {
    this.setData({ busy: true, error: '', notice: '' })
    const expected = accountEra()
    let notice = ''
    try {
      await deleteAddress(entry)
      notice = '地址已删除。'
    } catch (error) {
      notice = unknownWrite(error) ? '删除结果待确认，请核对最新地址列表。' : message(error)
    }
    if (this.alive && (sameAccount(expected) || !signedIn())) {
      await this.load()
      if (this.alive) this.setData({ notice })
    }
  },
})
