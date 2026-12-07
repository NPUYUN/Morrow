import { cart, favorites, refreshBadge } from '../../services/basket'
Page({
  data: { cartCount: 0, favoriteCount: 0, helpOpen: false },
  onShow() {
    this.setData({
      cartCount: cart().reduce((sum, row) => sum + row.count, 0),
      favoriteCount: favorites().length,
    })
    refreshBadge()
  },
  toggleHelp() {
    this.setData({ helpOpen: !this.data.helpOpen })
  },
})
