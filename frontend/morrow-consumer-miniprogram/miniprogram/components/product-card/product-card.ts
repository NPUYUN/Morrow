import type { Product } from '../../services/catalog'
Component({
  properties: {
    product: { type: Object, value: {} as Product },
    compact: { type: Boolean, value: false },
  },
  methods: {
    open() {
      const id = this.data.product.id
      if (id) wx.navigateTo({ url: `/pages/product/product?id=${encodeURIComponent(id)}` })
    },
  },
})
