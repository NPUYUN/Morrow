Page({
  data: { phone: '', password: '', showPassword: false, error: '' },
  phone(event: WechatMiniprogram.CustomEvent<{ value: string }>) {
    this.setData({ phone: event.detail.value })
  },
  password(event: WechatMiniprogram.CustomEvent<{ value: string }>) {
    this.setData({ password: event.detail.value })
  },
  togglePassword() {
    this.setData({ showPassword: !this.data.showPassword })
  },
  submit() {
    if (!/^1[3-9]\d{9}$/.test(this.data.phone)) {
      this.setData({ error: '请输入11位手机号。' })
      return
    }
    if (this.data.password.length < 8 || this.data.password.length > 20) {
      this.setData({ error: '密码长度应为8–20位。' })
      return
    }
    this.setData({ error: '当前为离线页面体验，暂不能登录。账号信息未发送。', password: '' })
  },
  onUnload() {
    this.data.password = ''
  },
})
