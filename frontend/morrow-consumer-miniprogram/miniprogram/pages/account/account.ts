import { remoteMode } from '../../services/config'
import { profile, readCart, updateBadge } from '../../services/customer'
import {
  accountEra,
  sameAccount,
  signOut,
  signedIn,
  protectedRequest,
} from '../../services/session'
import { favoritePage } from '../../services/storefront'
import { message, row, integer } from '../../services/transport'
import { unreadMessages } from '../../services/notifications'

Page({
  data: {
    remoteMode,
    loggedIn: false,
    nickname: '未登录',
    avatar: '',
    cartCount: null as number | null,
    favoriteCount: null as number | null,
    couponCount: null as number | null,
    unreadCount: null as number | null,
    busy: false,
    error: '',
  },
  alive: true,
  onShow() {
    void this.load()
  },
  onUnload() {
    this.alive = false
  },
  async load() {
    const loggedIn = signedIn(),
      expected = accountEra()
    this.setData({
      loggedIn,
      nickname: loggedIn ? '商城会员' : '未登录',
      cartCount: null,
      favoriteCount: null,
      couponCount: null,
      unreadCount: null,
      avatar: '',
      error: '',
    })
    if (remoteMode && !loggedIn) {
      updateBadge(0)
      return
    }
    const [user, basket, favorites, coupons, messages] = await Promise.allSettled([
      remoteMode ? profile() : Promise.resolve(null),
      readCart(),
      favoritePage(),
      remoteMode
        ? protectedRequest('GET', '/mall4cloud_user/a/coupons/page', {
            query: { pageNum: 1, pageSize: 1, instanceStatus: 'AVAILABLE' },
          }).then((value) => integer(row(value).total))
        : Promise.resolve(null),
      remoteMode ? unreadMessages() : Promise.resolve(null),
    ])
    if (!this.alive || !sameAccount(expected)) {
      if (this.alive && remoteMode && !signedIn()) {
        updateBadge(0)
        this.setData({ loggedIn: false, nickname: '未登录', avatar: '' })
      }
      return
    }
    const cartCount =
      basket.status === 'fulfilled'
        ? basket.value.shops
            .flatMap((shop) => shop.lines)
            .reduce((sum, item) => sum + item.count, 0)
        : null
    if (user.status === 'fulfilled' && user.value)
      this.setData({ nickname: user.value.nickname || '商城会员', avatar: user.value.avatar })
    else if (user.status === 'rejected') this.setData({ error: message(user.reason) })
    this.setData({
      cartCount,
      favoriteCount: favorites.status === 'fulfilled' ? favorites.value.total : null,
      couponCount: coupons.status === 'fulfilled' ? coupons.value : null,
      unreadCount: messages.status === 'fulfilled' ? messages.value : null,
    })
    if (basket.status === 'fulfilled' && cartCount !== null) updateBadge(cartCount)
  },
  async logout() {
    if (this.data.busy) return
    this.setData({ busy: true })
    let notice = ''
    try {
      await signOut()
    } catch {
      notice = '已在本机退出登录，服务器退出状态待确认。'
    }
    if (!this.alive) return
    await this.load()
    if (this.alive) this.setData({ busy: false, error: notice })
  },
})
