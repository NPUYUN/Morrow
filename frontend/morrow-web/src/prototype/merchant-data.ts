// Local presentation fixtures. Runtime authorization and transactions remain server-owned.
export function merchantData(products: any[], addresses: any[]) {
  const owned = products.filter((p) => String(p.shopId) === '1').slice(0, 8)
  const timestamp = '2026-11-29T02:30:00Z'
  const rows = (entries: any[]) =>
    entries.map((entry, index) => ({ id: String(1001 + index), updated: timestamp, ...entry }))
  const items = (p: any) => [
    {
      spuId: p.spuId,
      name: p.name,
      skuName: '标准款',
      count: 1,
      unitPriceFee: p.priceFee,
      imgUrl: p.mainImgUrl,
    },
  ]
  return {
    'merchant.products': rows(
      owned.map((p, i) => ({
        spuId: p.spuId,
        name: p.name,
        image: p.mainImgUrl,
        category: (
          {
            '10': '数码配件',
            '11': '居家生活',
            '12': '服饰鞋包',
            '13': '数码配件',
            '14': '美妆个护',
            '15': '食品饮品',
          } as Record<string, string>
        )[p.categoryId],
        brand: '鑫动自选',
        price: p.priceFee / 100,
        stock: p.totalStock,
        status: ['已上架', '已下架', '待审核', '已上架'][i % 4],
        description: p.detail,
        skus: p.skus.map((s: any) => ({
          skuId: s.skuId,
          name: s.skuName,
          price: s.priceFee / 100,
          stock: s.stock,
          code: 'XD-' + s.skuId,
        })),
      })),
    ),
    'merchant.categories': rows(
      ['耳机音响', '摄影设备', '数码配件', '旅行数码'].map((name, i) => ({
        name,
        parent: '顶级分类',
        sort: i + 1,
        status: '启用',
      })),
    ),
    'merchant.attributes': rows([
      { name: '颜色', values: '黑色，银色', description: '商品可选颜色', status: '启用' },
      { name: '包装', values: '标准款，礼盒装', description: '包装规格', status: '启用' },
    ]),
    'merchant.inventory': rows(
      owned.flatMap((p, i) =>
        p.skus.map((sku: any, j: number) => ({
          id: String(sku.skuId),
          spuId: p.spuId,
          name: p.name,
          sku: sku.skuName,
          skuId: sku.skuId,
          version: 1,
          stock: sku.stock,
          reserved: j === 0 ? 3 + i : 0,
          reason: '到货补充',
          physicalStock: sku.stock + (j === 0 ? 3 + i : 0),
        })),
      ),
    ),
    'merchant.orders': rows(
      ['待付款', '待发货', '待收货', '已完成'].map((status, i) => ({
        name: '20261129000' + (i + 1),
        customer: ['林同学', '陈同学', '周同学', '李同学'][i],
        total: owned[i % owned.length].priceFee / 100,
        status,
        tracking: i > 1 ? 'YD20261129000' + i : '',
        createTime: timestamp,
        paymentMethod: i ? '测试支付宝' : '',
        orderItems: items(owned[i % owned.length]),
        orderAddr: addresses[0],
        goodsFee: owned[i % owned.length].priceFee,
        freightFee: 0,
        discountFee: 0,
      })),
    ),
    'merchant.aftersales': rows(
      ['待审核', '待寄回', '待验收', '退款中'].map((status, i) => ({
        name: 'AS20261129000' + (i + 1),
        customer: ['林同学', '陈同学', '周同学', '李同学'][i],
        total: owned[i % owned.length].priceFee / 100,
        reason: ['商品有异响', '包装破损', '规格不合适', '重复购买'][i],
        status,
        type: i === 3 ? '仅退款' : '退货退款',
        orderItems: items(owned[i % owned.length]),
        tracking: i > 1 ? 'YD20261128001' + i : '',
      })),
    ),
    'merchant.reviews': rows(
      owned.slice(0, 4).map((p, i) => ({
        name: p.name,
        customer: ['林同学', '陈同学', '周同学', '李同学'][i],
        rating: [5, 4, 5, 3][i],
        content: [
          '佩戴舒适，通勤方便。',
          '包装完整，使用正常。',
          '操作简单，拍摄清晰。',
          '希望补充更详细的使用说明。',
        ][i],
        reply: i === 1 ? '感谢反馈，我们会继续完善。' : '',
      })),
    ),
    'merchant.hot-search': rows(
      ['无线耳机', '数码相机', '通勤数码', '旅行套装'].map((content, i) => ({
        name: content,
        content,
        sort: i + 1,
        status: '启用',
      })),
    ),
    'merchant.banners': rows(
      owned.slice(0, 2).map((p, i) => ({
        name: ['通勤聆听', '旅行记录'][i],
        image: p.mainImgUrl,
        product: p.name,
        sort: i + 1,
        status: '启用',
      })),
    ),
    'merchant.settings': rows([
      {
        name: '鑫动数码生活馆',
        contact: '13800000000',
        address: '西安市长安区',
        description: '数码、影音与日常配件',
        status: '启用',
      },
    ]),
    'merchant.coupons': rows([
      {
        name: '新客礼券',
        threshold: 199,
        discount: 20,
        quantity: 100,
        expiry: '2026-12-31',
        status: '发放中',
      },
      {
        name: '店铺满减券',
        threshold: 99,
        discount: 10,
        quantity: 200,
        expiry: '2026-12-15',
        status: '发放中',
      },
      {
        name: '通勤礼遇券',
        threshold: 399,
        discount: 30,
        quantity: 100,
        expiry: '2026-12-20',
        status: '未开始',
      },
    ]),
    'merchant.activities': rows(
      owned.slice(0, 2).map((p, i) => ({
        name: ['通勤数码季', '周末随拍'][i],
        product: p.name,
        discount: p.priceFee / 100 - 10,
        start: '2026-12-01',
        expiry: '2026-12-15',
        status: '未开始',
      })),
    ),
    'merchant.employees': rows(
      ['陈晓', '李明', '周悦', '王晨'].map((name, i) => ({
        name,
        account: 'shop_staff' + (i + 1),
        phone: '1380000000' + i,
        role: ['商品运营', '订单客服', '店铺管理员', '商品运营'][i],
        status: '启用',
      })),
    ),
    'merchant.roles': rows([
      {
        name: '商品运营',
        description: '维护商品与库存',
        permissions: ['商品查看', '商品编辑'],
        status: '启用',
      },
      {
        name: '订单客服',
        description: '处理订单与售后',
        permissions: ['订单查看', '订单发货', '售后审核'],
        status: '启用',
      },
    ]),
  }
}
