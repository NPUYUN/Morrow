import { cart, type CartLine } from '../../services/basket'
import { localSku, money } from '../../services/catalog'
Page({
  data: { lines: [] as CartLine[], totalText: '0.00', itemCount: 0, error: '' },
  onLoad(options: Record<string, string | undefined>) {
    let lines: CartLine[] = []
    if (options.skuId) {
      const found = localSku(options.skuId),
        count = Number(options.count)
      if (
        !found ||
        !Number.isSafeInteger(count) ||
        count < 1 ||
        count > Math.min(found.sku.stock, 99)
      ) {
        this.setData({ error: '商品规格或数量无效，请返回重新选择。' })
        return
      }
      const lineFee = found.sku.priceFee * count
      lines = [
        { ...found, skuId: found.sku.id, count, selected: true, lineFee, lineText: money(lineFee) },
      ]
    } else lines = cart().filter((row) => row.selected)
    this.setData({
      lines,
      totalText: money(lines.reduce((sum, row) => sum + row.lineFee, 0)),
      itemCount: lines.reduce((sum, row) => sum + row.count, 0),
    })
  },
})
