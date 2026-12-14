import { localProduct, localSku, money, type Product, type Sku } from './catalog'
const cartKey = 'morrow.consumerMini.prototype.cart.v1'
const favoritesKey = 'morrow.consumerMini.prototype.favorites.v1'
interface StoredLine {
  skuId: string
  count: number
  selected: boolean
}
export interface CartLine extends StoredLine {
  product: Product
  sku: Sku
  lineFee: number
  lineText: string
}
function read(key: string): unknown {
  try {
    return wx.getStorageSync(key)
  } catch {
    return []
  }
}
function save(key: string, value: unknown) {
  try {
    wx.setStorageSync(key, value)
  } catch {
    throw new Error('本机存储不可用，请稍后重试。')
  }
}
export function cart(): CartLine[] {
  const raw = read(cartKey)
  if (!Array.isArray(raw)) return []
  const seen = new Set<string>(),
    rows: CartLine[] = []
  for (const value of raw) {
    if (!value || typeof value !== 'object') continue
    const row = value as Partial<StoredLine>,
      found = typeof row.skuId === 'string' ? localSku(row.skuId) : undefined
    if (
      !found ||
      !found.sku.stock ||
      seen.has(row.skuId!) ||
      !Number.isSafeInteger(row.count) ||
      Number(row.count) < 1 ||
      typeof row.selected !== 'boolean'
    )
      continue
    seen.add(row.skuId!)
    const count = Math.min(Number(row.count), found.sku.stock, 99),
      lineFee = count * found.sku.priceFee
    rows.push({
      skuId: row.skuId!,
      count,
      selected: row.selected !== false,
      ...found,
      lineFee,
      lineText: money(lineFee),
    })
  }
  return rows
}
function writeCart(rows: StoredLine[]) {
  save(
    cartKey,
    rows.map(({ skuId, count, selected }) => ({ skuId, count, selected })),
  )
}
export function addToCart(skuId: string, count: number) {
  const found = localSku(skuId),
    rows = cart(),
    existing = rows.find((row) => row.skuId === skuId)
  if (
    !found ||
    !Number.isSafeInteger(count) ||
    count < 1 ||
    count + (existing?.count || 0) > Math.min(found.sku.stock, 99)
  )
    throw new Error('所选数量超过该规格可选数量。')
  if (existing) {
    existing.count += count
    existing.selected = true
  } else rows.push({ skuId, count, selected: true, ...found, lineFee: 0, lineText: '' })
  writeCart(rows)
}
export function changeQuantity(skuId: string, count: number) {
  const rows = cart(),
    row = rows.find((item) => item.skuId === skuId)
  if (!row || !Number.isSafeInteger(count) || count < 1 || count > Math.min(row.sku.stock, 99))
    throw new Error('请核对购买数量。')
  row.count = count
  writeCart(rows)
}
export function selectCart(skuId: string | null, selected: boolean) {
  writeCart(
    cart().map((row) => ({
      ...row,
      selected: skuId === null || row.skuId === skuId ? selected : row.selected,
    })),
  )
}
export const removeFromCart = (skuId: string) =>
  writeCart(cart().filter((row) => row.skuId !== skuId))
export function favorites(): string[] {
  const raw = read(favoritesKey)
  return Array.isArray(raw)
    ? [
        ...new Set(
          raw.filter((id): id is string => typeof id === 'string' && Boolean(localProduct(id))),
        ),
      ]
    : []
}
export function toggleFavorite(id: string) {
  if (!localProduct(id)) throw new Error('商品不存在。')
  const rows = favorites(),
    selected = !rows.includes(id)
  save(favoritesKey, selected ? [...rows, id] : rows.filter((value) => value !== id))
  return selected
}
export function refreshBadge() {
  const count = cart().reduce((sum, row) => sum + row.count, 0)
  if (count) wx.setTabBarBadge({ index: 2, text: count > 99 ? '99+' : String(count) })
  else wx.removeTabBarBadge({ index: 2 })
}
