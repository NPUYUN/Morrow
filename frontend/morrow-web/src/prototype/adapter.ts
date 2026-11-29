import type { AxiosAdapter } from 'axios'
import { createState, pictures, prototypeMarker } from './data'
import { merchantResources, platformResources } from '../portal/schema'
let state = restore()
function restore() {
  try {
    const saved = sessionStorage.getItem('morrow.prototype.state')
    if (saved) {
      const parsed = JSON.parse(saved)
      if ([1, 2].includes(parsed.prototypeVersion)) {
        if (parsed.prototypeVersion === 1) {
          const fresh = createState()
          for (const item of parsed.products || []) {
            const updated = fresh.products.find((p) => String(p.spuId) === String(item.spuId))
            if (updated)
              Object.assign(item, {
                name: updated.name,
                spuName: updated.spuName,
                detail: updated.detail,
                sellingPoint: updated.sellingPoint,
                saleNum: updated.saleNum,
              })
          }
          for (const item of parsed.aftersales || []) item.returnAddress = '演示收件信息，请勿寄件'
          parsed.prototypeVersion = 2
        }
        return parsed
      }
    }
  } catch {}
  return createState()
}
function save() {
  sessionStorage.setItem('morrow.prototype.state', JSON.stringify(state))
}
function cartData() {
  const shopCarts = ['1', '2']
    .map((id) => ({
      shopId: id,
      shopName: id === '1' ? '鑫动数码生活馆' : '日常生活馆',
      shopCartItem: state.cart
        .filter((item: any) => String(item.shopId) === id)
        .map((item: any) => ({ ...item, totalAmount: item.skuPriceFee * item.count })),
    }))
    .filter((shop) => shop.shopCartItem.length)
  return {
    shopCarts,
    totalMoney: shopCarts
      .flatMap((shop) => shop.shopCartItem)
      .filter((item: any) => item.isChecked)
      .reduce((sum: number, item: any) => sum + item.totalAmount, 0),
  }
}
export const prototypeAdapter: AxiosAdapter = async (config) => {
  const path = (config.url || '').split('?')[0],
    method = (config.method || 'get').toUpperCase(),
    params = config.params || {}
  const body = typeof config.data === 'string' ? JSON.parse(config.data || '{}') : config.data || {}
  const response = (data: any, code = '00000', msg = '') => ({
    data: { code, data: structuredClone(data), msg },
    status: 200,
    statusText: 'OK',
    headers: { 'x-morrow-prototype': prototypeMarker },
    config,
  })
  const scenario = new URLSearchParams(location.search).get('previewState')
  if (scenario === 'error') return response(null, 'PROTOTYPE_ERROR', '暂时无法连接，请稍后重试。')
  let result: any = null
  if (path.endsWith('/ua/login'))
    result = { accessToken: 'prototype-session', expiresIn: 1800, sysType: body.sysType }
  else if (path.endsWith('/login_out')) result = null
  else if (path.endsWith('/simple_page')) {
    let items = state.products.filter(
      (item: any) => !params.keyword || item.name.includes(params.keyword),
    )
    if (params.shopId) items = items.filter((item: any) => item.shopId === String(params.shopId))
    if (params.primaryCategoryId)
      items = items.filter(
        (item: any) => item.primaryCategoryId === String(params.primaryCategoryId),
      )
    if (params.categoryId)
      items = items.filter((item: any) => item.categoryId === String(params.categoryId))
    if (params.minPrice)
      items = items.filter((item: any) => item.priceFee >= Number(params.minPrice))
    if (params.maxPrice)
      items = items.filter((item: any) => item.priceFee <= Number(params.maxPrice))
    if (params.hasStock) items = items.filter((item: any) => item.hasStock)
    if (String(params.sort) === '2') items.sort((a: any, b: any) => b.saleNum - a.saleNum)
    if (['4', '5'].includes(String(params.sort)))
      items.sort((a: any, b: any) =>
        String(params.sort) === '5' ? a.priceFee - b.priceFee : b.priceFee - a.priceFee,
      )
    const size = Number(params.pageSize) || 20,
      page = Number(params.pageNum) || 1
    result = {
      list: [{ spus: scenario === 'empty' ? [] : items.slice((page - 1) * size, page * size) }],
      total: scenario === 'empty' ? 0 : items.length,
      pages: Math.ceil(items.length / size),
    }
  } else if (path.endsWith('/shop_category_list')) result = state.categories
  else if (path.endsWith('/hot_search/list'))
    result = ['无线耳机', '腕表', '运动鞋', '相机', '咖啡'].map((content) => ({ content }))
  else if (path.endsWith('/index_img/list'))
    result = [
      { imgUrl: pictures[0], spuId: '100', title: '数码生活' },
      { imgUrl: pictures[3], spuId: '103', title: '记录出行' },
      { imgUrl: pictures[1], spuId: '101', title: '腕间日常' },
    ]
  else if (path.endsWith('/prod_info'))
    result = state.products.find((item: any) => item.spuId === String(params.spuId)) || null
  else if (path.endsWith('/m/dashboard') || path.endsWith('/p/dashboard')) {
    const role = path.endsWith('/m/dashboard') ? 'merchant' : 'platform'
    const rows = (key: string) =>
      scenario === 'empty' ? [] : state.resources[role + '.' + key] || []
    const pending = (key: string, status: string) =>
      rows(key).filter((r: any) => r.status === status).length
    result = {
      pendingOrders: role === 'merchant' ? pending('orders', '待发货') : 0,
      pendingAftersales:
        role === 'merchant'
          ? pending('aftersales', '待审核')
          : rows('aftersales').filter((r: any) => !['已处理', '已完成'].includes(r.status)).length,
      pendingApplications: role === 'platform' ? pending('applications', '待审核') : 0,
      pendingProducts:
        role === 'merchant' ? pending('products', '停用') : pending('product-audit', '待审核'),
      unrepliedReviews:
        role === 'merchant'
          ? rows('reviews').filter((r: any) => !r.reply).length
          : pending('reviews', '待审核'),
    }
  } else if (path.endsWith('/shop_cart/info'))
    result = scenario === 'empty' ? { shopCarts: [], totalMoney: 0 } : cartData()
  else if (path.endsWith('/change_item')) {
    const old = state.cart.find((item: any) => String(item.skuId) === String(body.skuId))
    if (old) old.count += body.count
    else {
      const product = state.products.find((p: any) => p.spuId === String(body.spuId))
      const sku = product?.skus.find((s: any) => s.skuId === String(body.skuId))
      if (product && sku)
        state.cart.push({
          cartItemId: String(Date.now()),
          spuId: product.spuId,
          skuId: sku.skuId,
          spuName: product.name,
          skuName: sku.skuName,
          imgUrl: product.mainImgUrl,
          count: body.count,
          isChecked: 1,
          skuPriceFee: sku.priceFee,
          shopId: product.shopId,
        })
    }
    state.cart = state.cart.filter((item: any) => item.count > 0)
  } else if (path.endsWith('/check_items'))
    for (const value of body) {
      const item = state.cart.find(
        (item: any) => String(item.cartItemId) === String(value.shopCartItemId),
      )
      if (item) item.isChecked = value.isChecked
    }
  else if (path.endsWith('/delete_item'))
    state.cart = state.cart.filter(
      (item: any) => !body.map(String).includes(String(item.cartItemId)),
    )
  else if (path.endsWith('/user_addr/list')) result = scenario === 'empty' ? [] : state.addresses
  else if (path.endsWith('/checkout/quote') || path.endsWith('/checkout/buy-now/quote')) {
    const direct = path.endsWith('/buy-now/quote')
    const product = direct
      ? state.products.find((p: any) =>
          p.skus.some((s: any) => String(s.skuId) === String(body.skuId)),
        )
      : undefined
    const sku = product?.skus.find((s: any) => String(s.skuId) === String(body.skuId))
    if (
      direct &&
      (!sku || !Number.isSafeInteger(body.count) || body.count < 1 || body.count > sku.stock)
    )
      return response(null, 'STOCK_INSUFFICIENT', '请选择有效规格和库存范围内的数量。')
    const source = direct
      ? {
          shopCarts: [
            {
              shopId: product.shopId,
              shopName: state.shops.find((s: any) => s.id === product.shopId)?.name || '店铺',
              shopCartItem: [
                {
                  skuId: sku.skuId,
                  spuId: product.spuId,
                  spuName: product.name,
                  skuName: sku.skuName,
                  count: body.count,
                  skuPriceFee: sku.priceFee,
                  totalAmount: sku.priceFee * body.count,
                  imgUrl: sku.imgUrl || product.mainImgUrl,
                },
              ],
            },
          ],
        }
      : cartData()
    const shops = source.shopCarts
      .map((shop) => {
        const items = shop.shopCartItem
          .filter(
            (item: any) =>
              direct || (body.cartItemIds || []).map(String).includes(String(item.cartItemId)),
          )
          .map((item: any) => ({
            skuId: item.skuId,
            spuId: item.spuId,
            name: item.spuName,
            skuName: item.skuName,
            count: item.count,
            unitPriceFee: item.skuPriceFee,
            itemTotalFee: item.totalAmount,
            imgUrl: item.imgUrl,
          }))
        const total = items.reduce((sum: number, item: any) => sum + item.itemTotalFee, 0)
        return {
          shopId: shop.shopId,
          shopName: shop.shopName,
          items,
          goodsFee: total,
          discountFee: 0,
          pointsFee: 0,
          freightFee: total >= 19900 ? 0 : 800,
          payableFee: total + (total >= 19900 ? 0 : 800),
        }
      })
      .filter((shop) => shop.items.length)
    if (shops.length) {
      const first = shops[0]
      const coupon = state.coupons.find((c: any) => c.id === body.couponId && c.status === '可使用')
      first.discountFee =
        coupon && first.goodsFee >= coupon.threshold * 100 ? coupon.amount * 100 : 0
      first.pointsFee = Math.min(
        Math.max(0, Math.floor(Number(body.points) || 0)),
        state.profile.points,
        Math.floor((first.goodsFee - first.discountFee) / 2),
      )
      first.payableFee = first.goodsFee + first.freightFee - first.discountFee - first.pointsFee
    }
    const totals = { goodsFee: 0, discountFee: 0, pointsFee: 0, freightFee: 0, payableFee: 0 }
    for (const shop of shops)
      for (const key of Object.keys(totals) as (keyof typeof totals)[]) totals[key] += shop[key]
    result = {
      quoteId: 'Q' + crypto.randomUUID().replaceAll('-', ''),
      expiresAt: new Date(Date.now() + 5 * 60000).toISOString(),
      addressId: body.addressId,
      cartItemIds: direct ? [] : [...(body.cartItemIds || [])],
      shops,
      ...totals,
    }
    state.quotes[result.quoteId] = result
  } else if (path.endsWith('/checkout/submit')) {
    const quote = state.quotes[body.quoteId]
    state.submissions ||= {}
    if (state.submissions[body.quoteId]) return response(state.submissions[body.quoteId])
    if (
      !quote ||
      !quote.cartItemIds ||
      !quote.addressId ||
      new Date(quote.expiresAt).getTime() <= Date.now()
    )
      return response(null, 'QUOTE_EXPIRED', '报价已失效，请重新获取。')
    const id = 'G' + body.quoteId
    const orders = quote.shops.map((shop: any, index: number) => {
      let nextId = BigInt(Date.now()) * 1000n + BigInt(index)
      for (const order of state.orders)
        if (/^\d+$/.test(String(order.orderId)) && BigInt(order.orderId) >= nextId)
          nextId = BigInt(order.orderId) + 1n
      const orderId = String(nextId)
      state.orders.unshift({
        orderId,
        shopId: shop.shopId,
        shopName: shop.shopName,
        paymentGroupId: id,
        status: 1,
        total: shop.goodsFee,
        actualTotal: shop.payableFee,
        totalNum: shop.items.reduce((n: number, item: any) => n + item.count, 0),
        createTime: new Date().toISOString(),
        orderAddr: {
          ...state.addresses.find(
            (address: any) => String(address.addrId) === String(quote.addressId),
          ),
        },
        orderItems: shop.items.map((item: any, i: number) => ({
          orderItemId: orderId + String(i),
          spuId: item.spuId,
          spuName: item.name,
          skuName: item.skuName,
          pic: item.imgUrl,
          count: item.count,
          price: item.unitPriceFee,
          spuTotalAmount: item.itemTotalFee,
        })),
      })
      return { orderId, shopId: shop.shopId, payableFee: shop.payableFee }
    })
    state.cart = state.cart.filter(
      (item: any) => !quote.cartItemIds.map(String).includes(String(item.cartItemId)),
    )
    state.groups[id] = {
      paymentGroupId: id,
      orderIds: orders.map((o: any) => o.orderId),
      status: 'PENDING',
      payableFee: quote.payableFee,
      expiresAt: new Date(Date.now() + 30 * 60000).toISOString(),
      serverTime: new Date().toISOString(),
      channels: ['ALIPAY', 'WECHAT', 'PAYPAL', 'BALANCE'].map((code) => ({
        code,
        enabled: true,
        mode: 'TEST',
      })),
    }
    result = state.submissions[body.quoteId] = {
      tradeId: 'T' + id,
      paymentGroupId: id,
      orders,
      payableFee: quote.payableFee,
      expiresAt: state.groups[id].expiresAt,
      status: 'PENDING',
    }
  } else if (/\/payment\/groups\/[^/]+\/attempts$/.test(path)) {
    const id = path.split('/').at(-2)!
    const attemptId = 'A' + id
    state.attempts[attemptId] ||= {
      attemptId,
      status: 'PENDING',
      groupId: id,
      action: { type: 'QR', url: 'morrow-prototype://non-payable/' + id },
    }
    result = state.attempts[attemptId]
  } else if (path.includes('/payment/attempts/')) result = state.attempts[path.split('/').at(-1)!]
  else if (path.includes('/payment/groups/'))
    result = state.groups[path.split('/').at(-1)!] ||= {
      paymentGroupId: path.split('/').at(-1),
      status: 'PENDING',
      payableFee: 29900,
      expiresAt: new Date(Date.now() + 30 * 60000).toISOString(),
      serverTime: new Date().toISOString(),
      channels: ['ALIPAY', 'WECHAT', 'PAYPAL', 'BALANCE'].map((code) => ({
        code,
        enabled: true,
        mode: 'TEST',
      })),
    }
  else if (path.endsWith('/search_order')) {
    const items = state.orders.filter(
      (o: any) =>
        (!params.status || String(o.status) === String(params.status)) &&
        (!params.spuName ||
          o.orderItems.some((item: any) => item.spuName.includes(params.spuName))),
    )
    result = { list: scenario === 'empty' ? [] : items, total: items.length, pages: 1 }
  } else if (path.endsWith('/order_detail'))
    result = state.orders.find((o: any) => o.orderId === String(params.orderId))
  else if (path.includes('/myOrder/cancel/')) {
    const item = state.orders.find((o: any) => o.orderId === path.split('/').at(-1))
    if (item) item.status = 6
  } else if (path.includes('/myOrder/receipt/')) {
    const item = state.orders.find((o: any) => o.orderId === path.split('/').at(-1))
    if (item) item.status = 5
  } else if (path.includes('/a/member/')) {
    const key = path.split('/').at(-1)!
    if (method === 'GET')
      result = {
        shops: state.shops,
        activities: scenario === 'empty' ? [] : state.activities,
        logisticsInfo: state.logisticsInfo,
        logistics: scenario === 'empty' ? [] : state.logistics,
        profile: state.profile,
        addresses: scenario === 'empty' ? [] : state.addresses,
        products: scenario === 'empty' ? [] : state.products,
        favorites: scenario === 'empty' ? [] : state.favorites,
        coupons: scenario === 'empty' ? [] : state.coupons,
        points: scenario === 'empty' ? [] : state.points,
        reviews: scenario === 'empty' ? [] : state.reviews,
        messages: scenario === 'empty' ? [] : state.messages,
        aftersales: scenario === 'empty' ? [] : state.aftersales,
        orders: scenario === 'empty' ? [] : state.orders,
        application: state.application,
      }
    else if (key === 'profile') Object.assign(state.profile, body)
    else if (key === 'addresses') {
      if (body.remove)
        state.addresses = state.addresses.filter((a: any) => a.addrId !== body.addrId)
      else {
        if (body.isDefault) state.addresses.forEach((a: any) => (a.isDefault = 0))
        const old = state.addresses.find((a: any) => a.addrId === body.addrId)
        if (old) Object.assign(old, body)
        else state.addresses.push({ ...body, addrId: String(Date.now()) })
      }
    } else if (key === 'coupons') {
      const coupon = state.coupons.find((item: any) => item.id === body.id)
      if (coupon) coupon.claimed = true
    } else if (key === 'points') {
      if (!state.profile.signed) {
        state.profile.signed = true
        state.profile.points += 3
        state.points.unshift({
          id: String(Date.now()),
          name: '签到奖励',
          value: 3,
          date: '2026-11-28',
          balance: state.profile.points,
        })
      }
    } else if (key === 'favorites') {
      const selected =
        typeof body.selected === 'boolean' ? body.selected : !state.favorites.includes(body.id)
      state.favorites = selected
        ? [...new Set([...state.favorites, body.id])]
        : state.favorites.filter((id: string) => id !== body.id)
    } else if (key === 'messages') state.messages.forEach((m: any) => (m.read = true))
    else if (key === 'reviews')
      state.reviews.unshift({
        ...body,
        id: String(Date.now()),
        status: '待审核',
        date: '2026-11-28',
      })
    else if (key === 'aftersales') {
      if (body.id) {
        Object.assign(state.aftersales.find((a: any) => a.id === body.id) || {}, body)
      } else
        state.aftersales.unshift({
          ...body,
          id: 'AS' + Date.now(),
          status: '待审核',
          date: '2026-11-28',
        })
    } else if (key === 'application') Object.assign(state.application, body, { status: '待审核' })
    else if (key === 'simulate-payment') {
      const group = state.groups[String(body.paymentGroupId)]
      if (!group || group.status === 'CLOSED')
        return response(null, 'PAYMENT_GROUP_CLOSED', '支付单不存在或已关闭。')
      group.status = 'SUCCEEDED'
      for (const attempt of Object.values(state.attempts) as any[])
        if (attempt.groupId === String(body.paymentGroupId)) attempt.status = 'SUCCEEDED'
      for (const order of state.orders)
        if (order.paymentGroupId === String(body.paymentGroupId) && order.status === 1) {
          order.status = 2
          order.payTime = new Date().toISOString()
        }
    }
  } else {
    const match = [
      ...merchantResources.map((s) => ({ s, role: 'merchant' })),
      ...platformResources.map((s) => ({ s, role: 'platform' })),
    ]
      .sort((a, b) => b.s.api.length - a.s.api.length)
      .find(({ s }) => path === s.api || path.startsWith(s.api + '/'))
    if (match) {
      const rows = state.resources[`${match.role}.${match.s.key}`]
      if (method === 'GET') {
        const filtered = rows.filter(
          (row: any) =>
            (!params.keyword || JSON.stringify(row).includes(params.keyword)) &&
            (!params.status || row.status === params.status),
        )
        const size = Number(params.pageSize) || 10,
          page = Number(params.pageNum) || 1
        result = {
          list: scenario === 'empty' ? [] : filtered.slice((page - 1) * size, page * size),
          total: scenario === 'empty' ? 0 : filtered.length,
        }
      } else if (method === 'DELETE')
        state.resources[`${match.role}.${match.s.key}`] = rows.filter(
          (row: any) => row.id !== path.split('/').at(-1),
        )
      else if (path === match.s.api) {
        const row = rows.find((row: any) => row.id === body.id)
        if (row) Object.assign(row, body)
        else rows.unshift({ ...body, id: String(Date.now()) })
      } else {
        const id = path.split('/').at(-2)
        const row = rows.find((row: any) => row.id === id)
        if (row)
          Object.assign(row, body, {
            status:
              body.decision ||
              (
                {
                  审核: '已通过',
                  发货: '待收货',
                  下架: '停用',
                  上架: '启用',
                  回复: '已回复',
                  处理: '已处理',
                } as Record<string, string>
              )[decodeURIComponent(path.split('/').at(-1)!)] ||
              row.status,
          })
      }
    } else return response(null, 'PROTOTYPE_UNMAPPED', '页面暂时无法打开，请返回首页重试。')
  }
  save()
  return response(result)
}
