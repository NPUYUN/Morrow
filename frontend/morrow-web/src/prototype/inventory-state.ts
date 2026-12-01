// Merchant SKU records drive local inventory. Existing adjustments survive migration.
export function syncInventory(state: any, preserveInventory = true) {
  const products = state.resources['merchant.products'] || []
  const previous = new Map<string, any>(
    (state.resources['merchant.inventory'] || []).map((row: any) => [String(row.skuId), row]),
  )
  const used = new Set<string>([
    ...(state.products || []).flatMap((p: any) => p.skus.map((s: any) => String(s.skuId))),
    ...products.flatMap((p: any) =>
      (p.skus || []).filter((s: any) => s.skuId).map((s: any) => String(s.skuId)),
    ),
  ])
  let sequence = BigInt(Date.now()) * 1000n
  const nextId = () => {
    while (used.has(String(sequence))) sequence++
    const id = String(sequence++)
    used.add(id)
    return id
  }
  const inventory: any[] = []
  for (const product of products) {
    product.spuId ||= product.id
    const catalog = (state.products || []).find(
      (p: any) => String(p.spuId) === String(product.spuId),
    )
    for (const sku of product.skus || []) {
      sku.skuId ||= catalog?.skus.find((s: any) => sku.code === 'XD-' + s.skuId)?.skuId || nextId()
      sku.code ||= 'XD-' + sku.skuId
      const old = previous.get(String(sku.skuId))
      if (preserveInventory && old) sku.stock = old.stock
      const stock = Number(sku.stock),
        reserved = Number(old?.reserved || 0)
      inventory.push({
        ...old,
        id: old?.id || String(sku.skuId),
        spuId: String(product.spuId),
        skuId: String(sku.skuId),
        name: product.name,
        sku: sku.name,
        stock,
        reserved,
        physicalStock: stock + reserved,
        version: (old?.version || 1) + (old && old.stock !== stock ? 1 : 0),
        reason: old?.reason || '商品规格库存',
        updated: old?.updated || product.updated,
      })
    }
    product.stock = (product.skus || []).reduce((sum: number, s: any) => sum + Number(s.stock), 0)
    if (catalog) {
      catalog.skus = (product.skus || []).map((s: any) => ({
        ...catalog.skus.find((old: any) => String(old.skuId) === String(s.skuId)),
        skuId: String(s.skuId),
        skuName: s.name,
        priceFee: Math.round(Number(s.price) * 100),
        stock: Number(s.stock),
        imgUrl: product.image,
      }))
      catalog.totalStock = product.stock
    }
  }
  state.resources['merchant.inventory'] = inventory
}
