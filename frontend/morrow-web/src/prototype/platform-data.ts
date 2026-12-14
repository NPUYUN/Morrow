import { platformResources } from '../portal/schema'
export function platformData(products: any[]) {
  const timestamp = '2026-11-29T02:30:00Z'
  const names: Record<string, string[]> = {
    shops: ['鑫动数码生活馆', '日常生活馆'],
    applications: ['校园摄影店', '轻运动生活店'],
    categories: ['数码配件', '生活好物'],
    brands: ['鑫动自选', '生活精选'],
    attributes: ['颜色', '包装'],
    'hot-search': ['通勤数码', '旅行记录'],
    banners: ['通勤聆听', '周末生活'],
    coupons: ['新客礼券', '周末优惠'],
    activities: ['通勤数码季', '周末生活提案'],
    members: ['林同学', '陈同学'],
    employees: ['周悦', '李明'],
    roles: ['平台管理员', '审核员'],
    menus: ['商品管理', '订单管理'],
    'shop-menus': ['商品管理', '售后管理'],
    resources: ['查询商品', '查询订单'],
    settings: ['商城名称', '售后联系电话'],
    monitoring: ['商品服务', '订单服务'],
    aftersales: ['AS20261129001', 'AS20261129002'],
    reviews: ['通勤耳机使用评价', '轻量运动鞋使用评价'],
  }
  const result: Record<string, any[]> = {}
  for (const schema of platformResources) {
    result['platform.' + schema.key] = Array.from(
      { length: ['products', 'product-audit'].includes(schema.key) ? 8 : 2 },
      (_, i) => {
        const product = products[i],
          row: Record<string, any> = { id: String(1001 + i), updated: timestamp }
        const values: Record<string, any> = {
          name: names[schema.key]?.[i] || product.name,
          shop: ['鑫动数码生活馆', '日常生活馆'][i % 2],
          category: (
            {
              '10': '耳机音响',
              '11': '腕表配饰',
              '12': '服饰鞋包',
              '13': '摄影设备',
              '14': '美妆香氛',
              '15': '食品饮品',
            } as Record<string, string>
          )[product.categoryId],
          owner: ['周同学', '李同学'][i % 2],
          customer: ['林同学', '陈同学'][i % 2],
          phone: '1380000000' + i,
          contact: '1380000000' + i,
          address: ['校园东路1号', '校园西路2号'][i % 2],
          account: ['platform_zhou', 'audit_li'][i % 2],
          role: ['平台管理员', '审核员'][i % 2],
          price: product.priceFee / 100,
          threshold: [199, 99][i % 2],
          discount: [20, 10][i % 2],
          quantity: [100, 200][i % 2],
          submitted: '2026-11-28',
          joined: '2026-11-20',
          start: '2026-11-29',
          expiry: '2026-12-15',
          content:
            schema.key === 'reviews'
              ? '包装完整，商品与描述一致。'
              : ['通勤数码', '旅行记录'][i % 2],
          description:
            schema.key === 'roles' ? '按授权范围处理商品与交易' : schema.title + '日常配置',
          reason: schema.key === 'aftersales' ? '买卖双方对商品状态存在争议' : '',
          decision: '',
          product: product.name,
          image: product.mainImgUrl,
          total: product.priceFee / 100,
          parent: '顶级分类',
          sort: i + 1,
          level: '一级',
          initial: ['X', 'S'][i % 2],
          values: '黑色，银色',
          searchable: '是',
          type: '基本属性',
          points: [1280, 360][i % 2],
          permissions: ['商品管理', '交易管理'],
          method: 'GET',
          path: ['/products', '/orders'][i % 2],
          component: ['ResourceView', 'OrderListView'][i % 2],
          permission: ['product:read', 'order:read'][i % 2],
          value: ['鑫动商城', '4000000000'][i % 2],
          latency: [42, 67][i % 2],
        }
        for (const field of schema.fields)
          row[field.key] =
            field.key === 'status'
              ? field.options?.[i % field.options.length] || '启用'
              : (values[field.key] ?? (field.type === 'number' ? 0 : ''))
        if (schema.key === 'products' || schema.key === 'product-audit')
          Object.assign(row, {
            spuId: product.spuId,
            name: product.name,
            image: product.mainImgUrl,
          })
        return row
      },
    )
  }
  return result
}
