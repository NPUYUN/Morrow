import { cart, refreshBadge, type CartLine } from './basket'
import { money } from './catalog'
import { remoteMode } from './config'
import { accountEra, protectedRequest, sameAccount, signedIn } from './session'
import { id, integer, invalid, optionalText, publicImage, row, rows, string } from './transport'

const user = '/mall4cloud_user'
const cartPath = '/mall4cloud_product/a/shop_cart'
export interface LiveLine extends CartLine {
  itemId: string
  available: boolean
  unavailableReason: string
}
export interface CartShop {
  id: string
  name: string
  lines: LiveLine[]
}
export interface Cart {
  shops: CartShop[]
  totalFee: number
}

export function profile() {
  return protectedRequest('GET', user + '/a/user/simple_info').then((value) => {
    const data = row(value)
    return {
      nickname: optionalText(data.nickname ?? data.nickName),
      avatar: publicImage(data.avatarUrl ?? data.pic),
    }
  })
}

export async function consumerId() {
  const data = row(await protectedRequest('GET', user + '/a/user/ma/user_detail_info'))
  return id(data.userId)
}

export async function readCart(): Promise<Cart> {
  if (!remoteMode) {
    const grouped = new Map<string, CartShop>()
    for (const line of cart()) {
      const { shopId, shopName } = line.product
      const shop = grouped.get(shopId) || { id: shopId, name: shopName, lines: [] }
      shop.lines.push({ ...line, itemId: line.skuId, available: true, unavailableReason: '' })
      grouped.set(shopId, shop)
    }
    const shops = Array.from(grouped.values())
    return {
      shops,
      totalFee: shops
        .flatMap((shop) => shop.lines)
        .reduce((n, item) => n + (item.selected ? item.lineFee : 0), 0),
    }
  }
  const data = row(await protectedRequest('GET', cartPath + '/info'))
  return {
    totalFee: integer(data.totalMoney),
    shops: rows(data.shopCarts).map((value) => {
      const shop = row(value),
        shopId = id(shop.shopId),
        shopName = string(shop.shopName)
      return {
        id: shopId,
        name: shopName,
        lines: rows(shop.shopCartItem).map((value): LiveLine => {
          const item = row(value),
            skuId = id(item.skuId),
            fee = integer(item.skuPriceFee)
          const sku = {
            id: skuId,
            name: string(item.skuName),
            stock: integer(item.availableStock),
            priceFee: fee,
            priceText: money(fee),
          }
          const product = {
            id: id(item.spuId),
            title: string(item.spuName),
            image: publicImage(item.imgUrl),
            shopId,
            shopName,
            categoryId: '',
            priceFee: fee,
            priceText: money(fee),
            attributes: [],
            description: '',
            skus: [sku],
          }
          const lineFee = integer(item.totalAmount)
          return {
            itemId: id(item.cartItemId ?? item.shopCartItemId),
            skuId,
            product,
            sku,
            count: integer(item.count, 1),
            selected: item.isChecked === 1,
            lineFee,
            lineText: money(lineFee),
            available: item.available === true,
            unavailableReason: optionalText(item.unavailableReason),
          }
        }),
      }
    }),
  }
}

export const changeCart = (spuId: string, skuId: string, delta: number, itemId?: string) => {
  if (!Number.isSafeInteger(delta) || delta === 0) throw new Error('购买数量无效。')
  return protectedRequest('POST', cartPath + '/change_item', {
    data: {
      spuId: id(spuId),
      skuId: id(skuId),
      count: delta,
      ...(itemId ? { shopCartItemId: id(itemId) } : {}),
    },
  })
}

export const checkCart = (itemIds: string[], selected: boolean) =>
  protectedRequest('POST', cartPath + '/check_items', {
    data: itemIds.map((itemId) => ({ shopCartItemId: id(itemId), isChecked: selected ? 1 : 0 })),
  })

export const deleteCart = (itemId: string) =>
  protectedRequest('DELETE', cartPath + '/delete_item', { data: [id(itemId)] })

export function updateBadge(count: number) {
  if (count) wx.setTabBarBadge({ index: 2, text: count > 99 ? '99+' : String(count), fail() {} })
  else wx.removeTabBarBadge({ index: 2, fail() {} })
}

export async function refreshStoreBadge() {
  if (!remoteMode) {
    refreshBadge()
    return
  }
  if (!signedIn()) {
    updateBadge(0)
    return
  }
  const expected = accountEra()
  try {
    const projection = await readCart()
    if (sameAccount(expected))
      updateBadge(
        projection.shops.flatMap((shop) => shop.lines).reduce((n, row) => n + row.count, 0),
      )
  } catch {
    if (!signedIn()) updateBadge(0)
  }
}

export interface AddressInput {
  consignee: string
  mobile: string
  provinceId: string
  cityId: string
  areaId: string
  province: string
  city: string
  area: string
  addr: string
  isDefault: number
  postCode: string
}
export interface Address extends Omit<AddressInput, 'provinceId' | 'cityId' | 'areaId'> {
  id: string
  version: number
  provinceId: string | null
  cityId: string | null
  areaId: string | null
  unavailableReason: string
  usable: boolean
  full: string
}
export type Region = { id: string; name: string }

function address(value: unknown): Address {
  const data = row(value)
  const provinceId = data.provinceId == null ? null : id(data.provinceId)
  const cityId = data.cityId == null ? null : id(data.cityId)
  const areaId = data.areaId == null ? null : id(data.areaId)
  const province = optionalText(data.province),
    city = optionalText(data.city),
    area = optionalText(data.area)
  const addr = string(data.addr),
    unavailableReason = optionalText(data.unavailableReason)
  if (data.isDefault !== 0 && data.isDefault !== 1) return invalid()
  return {
    id: id(data.addrId),
    version: integer(data.version, 1),
    consignee: string(data.consignee),
    mobile: string(data.mobile),
    provinceId,
    cityId,
    areaId,
    province,
    city,
    area,
    addr,
    isDefault: data.isDefault,
    postCode: optionalText(data.postCode),
    unavailableReason,
    usable: !!(provinceId && cityId && areaId && !unavailableReason),
    full: [province, city, area, addr].filter(Boolean).join(' '),
  }
}

const addressPath = user + '/user_addr'
export const addresses = async () =>
  rows(await protectedRequest('GET', addressPath + '/list')).map(address)
export async function regions(parent = '0'): Promise<Region[]> {
  return rows(
    await protectedRequest('GET', user + '/area/list_by_pid', {
      query: { pid: parent === '0' ? parent : id(parent) },
    }),
  ).map((value) => {
    const data = row(value)
    return { id: id(data.areaId), name: string(data.name ?? data.areaName) }
  })
}
export const saveAddress = (data: AddressInput, previous?: Address) =>
  protectedRequest(previous ? 'PUT' : 'POST', addressPath, {
    data: previous ? { ...data, addrId: previous.id, version: previous.version } : data,
  })
export const deleteAddress = (entry: Address) =>
  protectedRequest('DELETE', addressPath, { query: { addrId: entry.id, version: entry.version } })
