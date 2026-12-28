import { syncInventory } from './inventory-state'
import {
  allocatePaidGoods,
  initialiseOrder,
  prototypeAddress,
  prototypeLogistics,
  prototypeOrder,
} from './order-state'
import { platformData } from './platform-data'
import type { AxiosAdapter } from 'axios'
import type { Category } from '../api/shop'
import { merchantData } from './merchant-data'
import { merchantAction } from '../portal/resource-ux'
import { createState, pictures, prototypeMarker } from './data'
import { merchantResources, platformResources } from '../portal/schema'
let state = restore()
function restore() {
  try {
    const saved = sessionStorage.getItem('morrow.prototype.state')
    if (saved) {
      const parsed = JSON.parse(saved)
      if ([1, 2, 3, 4, 5].includes(parsed.prototypeVersion)) {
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
        if (parsed.prototypeVersion < 3) {
          try {
            sessionStorage.setItem('morrow.prototype.backup.v2', saved)
          } catch {}
          const fresh = merchantData(parsed.products, parsed.addresses)
          for (const [key, rows] of Object.entries(fresh)) {
            const seeded = new Set(rows.map((r: any) => r.id))
            const custom = (parsed.resources[key] || []).filter(
              (r: any) => !seeded.has(r.id) && Number(r.id) > 1008,
            )
            parsed.resources[key] = [...custom, ...rows]
          }
          parsed.prototypeVersion = 3
        }
        if (parsed.prototypeVersion < 4) {
          try {
            sessionStorage.setItem('morrow.prototype.backup.v3', saved)
          } catch {}
          for (const [key, rows] of Object.entries(platformData(parsed.products))) {
            const custom = (parsed.resources[key] || []).filter((row: any) => Number(row.id) > 1008)
            parsed.resources[key] = [...custom, ...rows]
          }
          parsed.prototypeVersion = 4
        }
        if (parsed.prototypeVersion < 5) {
          try {
            sessionStorage.setItem('morrow.prototype.backup.v4', saved)
          } catch {}
          parsed.prototypeVersion = 5
        }
        for (const order of parsed.orders || []) initialiseOrder(order)
        syncInventory(parsed)
        return parsed
      }
    }
  } catch {}
  const fresh = createState()
  syncInventory(fresh)
  return fresh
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
function quoteReadModel(quote: any) {
  const {
    addressId: _address,
    cartItemIds: _cart,
    invoice: _invoice,
    remarksByShop: _remarks,
    ...read
  } = quote
  return read
}
export const prototypeAdapter: AxiosAdapter = async (config) => {
  const path = (config.url || '').split('?')[0],
    method = (config.method || 'get').toUpperCase(),
    params = config.params || {}
  const body = typeof config.data === 'string' ? JSON.parse(config.data || '{}') : config.data || {}
  const snapshot = method === 'GET' ? undefined : structuredClone(state)
  const response = (data: any, code = '00000', msg = '', status = 200) => ({
    data: {
      code,
      data: structuredClone(data),
      msg,
      requestId: crypto.randomUUID(),
      ...(status === 200
        ? { serverTime: new Date().toISOString() }
        : {
            details: {
              fieldErrors: [],
              relatedIds: [],
              retryable: false,
              operationState: 'REJECTED',
            },
          }),
    },
    status,
    statusText: status === 404 ? 'Not Found' : 'OK',
    headers: { 'x-morrow-prototype': prototypeMarker },
    config,
  })
  const scenario = new URLSearchParams(location.search).get('previewState')
  if (scenario === 'error') return response(null, 'PROTOTYPE_ERROR', '暂时无法连接，请稍后重试。')
  const keyedMutation =
    method === 'POST' &&
    (path === '/mall4cloud_order/a/aftersales' ||
      path === '/mall4cloud_product/a/reviews' ||
      /\/a\/reviews\/[^/]+\/append$/.test(path))
  const mutationKey = keyedMutation ? String(config.headers?.['Idempotency-Key'] || '') : ''
  const mutationFingerprint = JSON.stringify({ path, body })
  if (mutationKey) {
    state.consumerMutations ||= {}
    const prior = state.consumerMutations[mutationKey]
    if (prior)
      return prior.fingerprint === mutationFingerprint
        ? response(prior.result)
        : response(null, 'IDEMPOTENCY_CONFLICT', '请求内容已变化，请刷新核对。')
  }
  let result: any = null
  if (path.endsWith('/files/upload-ticket')) {
    state.files ||= {}
    const id = String(Date.now())
    state.files[id] = { ...body, fileId: id, status: 'UPLOADING', url: null }
    result = {
      fileId: id,
      uploadUrl: '/mall4cloud_biz/a/files/__prototype_content/' + id,
      method: 'PUT',
      headers: { 'Content-Type': body.contentType },
      maxSize: 10485760,
      expiresAt: new Date(Date.now() + 600000).toISOString(),
    }
  } else if (path.includes('/files/__prototype_content/') && method === 'PUT') {
    const file = config.data as Blob,
      record = state.files?.[path.split('/').at(-1)!]
    if (!record || !(file instanceof Blob) || file.size !== record.size)
      return response(null, 'FILE_INVALID', '文件内容不完整。')
    const sha = Array.from(
      new Uint8Array(await crypto.subtle.digest('SHA-256', await file.arrayBuffer())),
      (b) => b.toString(16).padStart(2, '0'),
    ).join('')
    if (sha !== record.sha256) return response(null, 'FILE_INVALID', '文件内容校验失败。')
    record.url = await new Promise<string>((resolve, reject) => {
      const reader = new FileReader()
      reader.onload = () => resolve(String(reader.result))
      reader.onerror = reject
      reader.readAsDataURL(file)
    })
    record.contentReceived = true
  } else if (/\/files\/[^/]+\/complete$/.test(path)) {
    const record = state.files?.[path.split('/').at(-2)!]
    if (!record?.contentReceived || record.sha256 !== body.sha256)
      return response(null, 'FILE_INVALID', '文件尚未上传完成。')
    record.status = 'READY'
    result = record
  } else if (/\/a\/orders\/[^/]+\/logistics$/.test(path)) {
    const id = path.split('/').at(-2),
      order = state.orders.find((o: any) => o.orderId === id)
    if (!order) return response(null, 'NOT_FOUND', '订单不存在或无权访问。', 404)
    result = prototypeLogistics(order, state.logistics)
  } else if (path === '/mall4cloud_order/a/aftersales' && method === 'POST') {
    const order = state.orders.find((o: any) => o.orderId === body.orderId)
    const line = order?.orderItems.find((i: any) => i.orderItemId === body.items?.[0]?.orderItemId),
      item = body.items?.[0]
    if (
      !line ||
      ![2, 3, 5].includes(order.status) ||
      !Number.isSafeInteger(item.quantity) ||
      item.quantity < 1 ||
      item.quantity > line.refundableQuantity ||
      item.refundGoodsFee <= 0 ||
      item.refundGoodsFee > line.refundableFee
    )
      return response(null, 'STATE_CONFLICT', '该商品的可退数量或金额已变化。')
    state.aftersales.unshift({
      id: 'AS' + Date.now(),
      ...body,
      product: line.spuName,
      image: line.pic,
      amountFee: item.refundGoodsFee,
      reason: (
        {
          QUALITY: '商品质量问题',
          NOT_AS_DESCRIBED: '收到商品与描述不符',
          NOT_RECEIVED: '未收到商品',
          CHANGE_MIND: '不喜欢 / 不合适',
          OTHER: '其他',
        } as Record<string, string>
      )[body.reasonCode],
      status: '待审核',
      date: new Date().toISOString(),
    })
    result = state.aftersales[0]
  } else if (path === '/mall4cloud_product/a/reviews' && method === 'POST') {
    const order = state.orders.find((o: any) =>
      o.orderItems.some((i: any) => i.orderItemId === body.orderItemId),
    )
    const line = order?.orderItems.find((i: any) => i.orderItemId === body.orderItemId)
    if (!line || order.status !== 5 || line.reviewable === false)
      return response(null, 'STATE_CONFLICT', '该商品暂不能评价。')
    state.reviews.unshift({
      ...body,
      id: String(Date.now()),
      orderId: order.orderId,
      product: line.spuName,
      status: '待审核',
      date: new Date().toISOString(),
      version: 1,
      canAppend: true,
    })
    line.reviewable = false
    result = state.reviews[0]
  } else if (/\/a\/reviews\/[^/]+\/append$/.test(path)) {
    const record = state.reviews.find((r: any) => r.id === path.split('/').at(-2))
    if (!record || record.version !== body.version || record.append)
      return response(null, 'STATE_CONFLICT', '评价不存在或已追加。')
    record.append = body
    record.canAppend = false
    record.version++
  } else if (path.endsWith('/ua/login'))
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
    if (params.secondaryCategoryId) {
      const category = (state.categories as Category[])
        .flatMap((root) => root.categories || [])
        .find((entry) => entry.categoryId === String(params.secondaryCategoryId))
      const descendants = new Set(category?.categories?.map((entry) => String(entry.categoryId)))
      items = items.filter((item: { categoryId: string }) => descendants.has(item.categoryId))
    }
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
  } else if (path.endsWith('/storefront/home'))
    result = { configured: false, serverTime: new Date().toISOString(), banners: [], sections: [] }
  else if (path.endsWith('/shop_category_list')) result = state.categories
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
        role === 'merchant' ? pending('products', '已下架') : pending('product-audit', '待审核'),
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
  else if (path.endsWith('/user_addr/list'))
    result = scenario === 'empty' ? [] : state.addresses.map(prototypeAddress)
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
      createdAt: new Date().toISOString(),
      expiresAt: new Date(Date.now() + 5 * 60000).toISOString(),
      serverTime: new Date().toISOString(),
      availableCoupons: [],
      availablePoints: state.profile.points,
      pointsUsed: totals.pointsFee,
      allocations: shops.map(
        ({ shopId, goodsFee, discountFee, pointsFee, freightFee, payableFee }) => ({
          shopId,
          goodsFee,
          discountFee,
          pointsFee,
          freightFee,
          payableFee,
        }),
      ),
      replacementOf: null,
      addressId: body.addressId,
      cartItemIds: direct ? [] : [...(body.cartItemIds || [])],
      invoice: body.invoice ?? { type: 'NONE' },
      remarksByShop: body.remarksByShop ?? {},
      shops,
      ...totals,
    }
    state.quotes[result.quoteId] = result
    result = quoteReadModel(result)
  } else if (/\/checkout\/quotes\/[^/]+$/.test(path)) {
    const quoteId = path.split('/').at(-1)!,
      quote = state.quotes[quoteId]
    if (!quote) return response(null, 'NOT_FOUND', '演示报价不存在。', 404)
    const trade = state.submissions?.[quoteId] ?? null
    result = {
      quote: quoteReadModel(quote),
      status: trade
        ? 'SUBMITTED'
        : new Date(quote.expiresAt).getTime() > Date.now()
          ? 'VALID'
          : 'EXPIRED',
      trade,
    }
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
      const paidGoods = allocatePaidGoods(
        shop.items,
        Math.max(0, shop.payableFee - shop.freightFee),
      )
      state.orders.unshift({
        version: 1,
        freightFee: shop.freightFee,
        orderId,
        shopId: shop.shopId,
        shopName: shop.shopName,
        paymentGroupId: id,
        status: 1,
        total: shop.goodsFee,
        actualTotal: shop.payableFee,
        fees: {
          goodsFee: shop.goodsFee,
          discountFee: shop.discountFee,
          pointsFee: shop.pointsFee,
          freightFee: shop.freightFee,
          payableFee: shop.payableFee,
        },
        invoice: structuredClone(quote.invoice),
        remarks: quote.remarksByShop[shop.shopId] || '',
        totalNum: shop.items.reduce((n: number, item: any) => n + item.count, 0),
        createTime: new Date().toISOString(),
        orderAddr: {
          ...state.addresses.find(
            (address: any) => String(address.addrId) === String(quote.addressId),
          ),
        },
        orderItems: shop.items.map((item: any, i: number) => ({
          orderItemId: orderId + String(i),
          skuId: item.skuId,
          paidGoodsFee: paidGoods[i],
          refundedFee: 0,
          refundedQuantity: 0,
          refundableFee: 0,
          refundableQuantity: 0,
          reviewable: false,
          appendReviewable: false,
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
    const tradeId = String(BigInt(Date.now()) * 100000n + 99n)
    state.groups[id] = {
      paymentGroupId: id,
      tradeId,
      currency: 'CNY',
      version: 1,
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
      tradeId,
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
    const pageNum = Math.max(1, Number(params.pageNum) || 1),
      pageSize = Math.max(1, Number(params.pageSize) || 20)
    const total = scenario === 'empty' ? 0 : items.length
    result = {
      list:
        scenario === 'empty'
          ? []
          : items
              .slice((pageNum - 1) * pageSize, pageNum * pageSize)
              .map((order: any) => prototypeOrder(order)),
      total,
      pages: Math.ceil(total / pageSize),
      pageNum,
      pageSize,
    }
  } else if (path.endsWith('/order_detail')) {
    const order = state.orders.find((o: any) => o.orderId === String(params.orderId))
    if (!order) return response(null, 'NOT_FOUND', '订单不存在或无权访问，请返回订单列表。', 404)
    result = prototypeOrder(order, true, state.logistics)
  } else if (path.includes('/myOrder/cancel/')) {
    const item = state.orders.find((o: any) => o.orderId === path.split('/').at(-1))
    if (item) {
      item.status = 6
      item.version++
      item.cancelTime = new Date().toISOString()
    }
  } else if (path.includes('/myOrder/receipt/')) {
    const item = state.orders.find((o: any) => o.orderId === path.split('/').at(-1))
    if (item && item.status === 3) {
      item.status = 5
      item.version++
      initialiseOrder(item, true)
      result = prototypeOrder(item, true, state.logistics)
    }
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
        const old = state.addresses.find((a: any) => a.addrId === body.addrId)
        if (body.isDefault)
          state.addresses.forEach((a: any) => {
            if (a !== old && Number(a.isDefault) === 1) {
              a.isDefault = 0
              a.version = Number(a.version || 1) + 1
            }
          })
        if (old) Object.assign(old, body, { version: Number(old.version || 1) + 1 })
        else
          state.addresses.push(
            prototypeAddress({ ...body, addrId: String(Date.now()), version: 1 }),
          )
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
          order.version++
          initialiseOrder(order, true)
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
        if (
          params.sortBy &&
          [
            'price',
            'stock',
            'total',
            'rating',
            'sort',
            'updated',
            'discount',
            'threshold',
          ].includes(params.sortBy)
        )
          filtered.sort(
            (a: any, b: any) =>
              (params.sortOrder === 'desc' ? -1 : 1) *
              (typeof a[params.sortBy] === 'number'
                ? a[params.sortBy] - b[params.sortBy]
                : String(a[params.sortBy] || '').localeCompare(String(b[params.sortBy] || ''))),
          )
        const size = Number(params.pageSize) || 10,
          page = Number(params.pageNum) || 1
        result = {
          list: scenario === 'empty' ? [] : filtered.slice((page - 1) * size, page * size),
          total: scenario === 'empty' ? 0 : filtered.length,
        }
      } else if (
        match.role === 'merchant' &&
        match.s.key === 'inventory' &&
        path.endsWith('/adjustments')
      ) {
        const row = rows.find((row: any) => String(row.skuId) === String(body.skuId))
        const key = String(config.headers?.['Idempotency-Key'] || '')
        state.stockAdjustments ||= {}
        if (key && state.stockAdjustments[key])
          return state.stockAdjustments[key] === JSON.stringify(body)
            ? response(null)
            : response(null, 'IDEMPOTENCY_CONFLICT', '请求内容已变化，请关闭后重新填写。')
        if (
          !row ||
          body.kind !== 'REPLENISH' ||
          !Number.isSafeInteger(body.delta) ||
          body.delta < 1 ||
          !String(body.reason || '').trim()
        )
          return response(null, 'VALIDATION_ERROR', '请核对SKU、补充数量与原因。')
        if (row.version !== body.version)
          return response(null, 'VERSION_CONFLICT', '库存已变化，请刷新后重新填写。')
        row.stock += body.delta
        row.physicalStock += body.delta
        row.version++
        row.updated = new Date().toISOString()
        row.reason = body.reason
        syncInventory(state)
        if (key) state.stockAdjustments[key] = JSON.stringify(body)
      } else if (method === 'DELETE') {
        state.resources[`${match.role}.${match.s.key}`] = rows.filter(
          (row: any) => row.id !== path.split('/').at(-1),
        )
        if (match.role === 'merchant' && match.s.key === 'products') syncInventory(state, false)
      } else if (path === match.s.api) {
        const row = rows.find((row: any) => row.id === body.id)
        if (row) Object.assign(row, body, { updated: new Date().toISOString() })
        else rows.unshift({ ...body, id: String(Date.now()), updated: new Date().toISOString() })
        if (match.role === 'merchant' && match.s.key === 'products') syncInventory(state, false)
      } else {
        const id = path.split('/').at(-2)
        const row = rows.find((row: any) => row.id === id)
        const action = decodeURIComponent(path.split('/').at(-1)!)
        if (!row) return response(null, 'NOT_FOUND', '记录不存在，请刷新列表。')
        if (
          match.role === 'merchant' &&
          ['products', 'orders', 'aftersales', 'reviews'].includes(match.s.key)
        ) {
          if (merchantAction(match.s.key, row) !== action)
            return response(null, 'STATE_CONFLICT', '当前状态已变化，请刷新后再操作。')
          if (
            action === '发货' &&
            (!body.carrier || !/^[a-zA-Z0-9-]{6,40}$/.test(String(body.tracking || '')))
          )
            return response(null, 'VALIDATION_ERROR', '请填写承运商和有效物流单号。')
          const next =
            action === '审核'
              ? body.decision === '已驳回'
                ? '已驳回'
                : row.type === '仅退款'
                  ? '退款中'
                  : '待寄回'
              : action === '验收'
                ? body.decision === '不通过'
                  ? '待验收'
                  : '退款中'
                : ({ 上架: '已上架', 下架: '已下架', 发货: '待收货' } as Record<string, string>)[
                    action
                  ] || row.status
          Object.assign(row, body, { status: next, updated: new Date().toISOString() })
        } else
          Object.assign(row, body, {
            status:
              body.decision ||
              (
                {
                  审核: '已通过',
                  发货: '待收货',
                  下架: '已下架',
                  上架: '已上架',
                  回复: '已回复',
                  处理: '已处理',
                } as Record<string, string>
              )[action] ||
              row.status,
          })
      }
    } else return response(null, 'PROTOTYPE_UNMAPPED', '页面暂时无法打开，请返回首页重试。')
  }
  if (mutationKey)
    state.consumerMutations[mutationKey] = { fingerprint: mutationFingerprint, result }
  try {
    save()
  } catch {
    if (snapshot) state = snapshot
    return response(null, 'PROTOTYPE_STORAGE_FULL', '本地展示空间不足，请换用较小图片后重试。')
  }
  return response(result)
}
