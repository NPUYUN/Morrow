import {
  accountEra,
  sameAccount,
  protectedRequest,
  signedIn,
  promptLogin,
} from '../../services/session'
import { consumerId } from '../../services/customer'
import { row, integer, optionalText, message } from '../../services/transport'
import {
  chooseEvidenceFile,
  uploadEvidence,
  attachment,
  type Attachment,
} from '../../services/attachments'
Page({
  data: {
    nickname: '',
    email: '',
    birthday: '',
    genderIndex: 0,
    genders: ['不公开', '男', '女'],
    avatar: null as Attachment | null,
    version: 0,
    busy: false,
    error: '',
    notice: '',
    uncertain: false,
  },
  owner: '',
  alive: true,
  onShow() {
    void this.load()
  },
  onUnload() {
    this.alive = false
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
      const profile = row(await protectedRequest('GET', '/mall4cloud_user/a/user/simple_info'))
      const version = integer(profile.version, 1)
      if (this.alive && sameAccount(era))
        this.setData({
          nickname: optionalText(profile.nickname),
          email: optionalText(profile.email),
          birthday: optionalText(profile.birthday),
          genderIndex: Math.max(
            0,
            ['UNDISCLOSED', 'MALE', 'FEMALE'].indexOf(String(profile.gender)),
          ),
          version,
          avatar: null,
          uncertain: false,
        })
    } catch (e) {
      if (this.alive && sameAccount(era)) this.setData({ error: message(e) })
    } finally {
      if (this.alive && sameAccount(era)) this.setData({ busy: false })
    }
  },
  input(e: WechatMiniprogram.Input) {
    const field = String(e.currentTarget.dataset.field)
    if (['nickname', 'email'].includes(field)) this.setData({ [field]: e.detail.value })
  },
  birthday(e: WechatMiniprogram.PickerChange) {
    this.setData({ birthday: String(e.detail.value) })
  },
  gender(e: WechatMiniprogram.PickerChange) {
    this.setData({ genderIndex: Number(e.detail.value) })
  },
  async upload() {
    if (this.data.busy || this.data.uncertain) return
    const era = accountEra()
    try {
      const file = await chooseEvidenceFile()
      if (!file) return
      if (file.size > 1024 * 1024) throw new Error('头像请使用1MB以内的图片。')
      this.setData({ busy: true, error: '' })
      const avatar = await uploadEvidence(this.owner, 'AVATAR', this.owner, file)
      if (this.alive && sameAccount(era)) this.setData({ avatar })
    } catch (e) {
      if (this.alive && sameAccount(era)) this.setData({ error: message(e) })
    } finally {
      if (this.alive && sameAccount(era)) this.setData({ busy: false })
    }
  },
  async refreshAvatar() {
    const current = this.data.avatar,
      era = accountEra()
    if (!current) return
    try {
      const avatar = await attachment(current.id, current.name)
      if (this.alive && sameAccount(era)) this.setData({ avatar })
    } catch (e) {
      if (this.alive && sameAccount(era)) this.setData({ error: message(e) })
    }
  },
  async save() {
    if (this.data.busy || this.data.uncertain || !this.data.version) return
    const { nickname, email, birthday, avatar, version, genderIndex } = this.data
    if (
      !nickname.trim() ||
      nickname.trim().length > 50 ||
      (email && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) ||
      (avatar && avatar.status !== 'READY')
    ) {
      this.setData({ error: '请核对昵称、邮箱，并等待头像就绪。' })
      return
    }
    const era = accountEra()
    this.setData({ busy: true, error: '', notice: '' })
    try {
      const result = row(
        await protectedRequest('POST', '/mall4cloud_user/a/user', {
          data: {
            nickname: nickname.trim(),
            email: email.trim(),
            birthday: birthday || null,
            gender: ['UNDISCLOSED', 'MALE', 'FEMALE'][genderIndex],
            version,
            ...(avatar ? { avatarFileId: avatar.id } : {}),
          },
        }),
      )
      if (!this.alive || !sameAccount(era)) return
      if (result.version !== version + 1) throw new Error('保存结果待确认，请重新读取资料。')
      this.setData({ notice: '资料已保存。' })
      await this.load()
    } catch (e) {
      if (this.alive && sameAccount(era)) this.setData({ error: message(e), uncertain: true })
    } finally {
      if (this.alive && sameAccount(era)) this.setData({ busy: false })
    }
  },
})
