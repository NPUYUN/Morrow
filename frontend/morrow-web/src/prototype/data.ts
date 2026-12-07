import { platformData } from './platform-data'
import headphones from './assets/headphones.jpg'
import watch from './assets/watch.jpg'
import sneakers from './assets/sneakers.jpg'
import camera from './assets/camera.jpg'
import perfume from './assets/perfume.jpg'
import coffee from './assets/coffee.jpg'
import { merchantData } from './merchant-data'
import { merchantResources, platformResources } from '../portal/schema'

export const prototypeMarker = 'MORROW_PROTOTYPE_DATA_ONLY'
export const pictures = [headphones, watch, sneakers, camera, perfume, coffee]
const names = [
  '无线头戴式耳机 轻盈佩戴 长续航',
  '简约腕表 日常通勤系列',
  '轻量运动鞋 透气休闲款',
  '便携数码相机 旅行随拍套装',
  '清新淡香水 日常香氛 50ml',
  '手冲咖啡 风味拼配系列',
  '无线头戴式耳机 便携折叠款',
  '简约腕表 细表带系列',
  '轻量运动鞋 城市漫步款',
  '便携数码相机 街头随拍款',
  '清新淡香水 木质香调 50ml',
  '手冲咖啡 浅烘拼配系列',
  '无线头戴式耳机 柔软耳罩款',
  '简约腕表 方形表盘系列',
  '轻量运动鞋 日常训练款',
  '便携数码相机 周末旅行款',
  '清新淡香水 花果香调 50ml',
  '手冲咖啡 中烘拼配系列',
]
const descriptions = [
  '头戴式设计，搭配柔软耳罩与可调节头梁。标准款适合日常聆听，礼盒装增加独立收纳包装。请根据所选规格查看价格与库存。',
  '简洁表盘搭配日常表带，适合通勤与休闲穿搭。取下后请保持干燥，避免与硬物摩擦。款式与包装以所选规格为准。',
  '轻量鞋身搭配透气织物鞋面，适合日常步行。建议参考商品参数选择款式，清洁后置于通风处自然晾干。',
  '便携机身适合随身携带，记录旅行与生活片段。包装内容与套装配置以所选规格为准，使用前请阅读随附说明。',
  '50ml日常香氛，适合少量喷洒于衣物外侧。请避开眼周与破损皮肤，并置于阴凉处保存。香调见对应款式。',
  '日常手冲风味拼配，独立包装方便分次取用。建议根据个人口味调整粉水比例，开封后密封避光保存。',
]
const sales = [86, 213, 127, 59, 342, 198, 74, 168, 251, 32, 119, 407, 63, 95, 176, 48, 227, 17]
const prices = [29900, 18900, 23900, 129900, 15900, 8900]
export function createState() {
  const products = Array.from({ length: 18 }, (_, index) => ({
    spuId: String(100 + index),
    spuName: names[index],
    name: names[index],
    sellingPoint: ['适合通勤与日常聆听', '简洁设计，轻松搭配', '轻盈脚感，舒适出行'][index % 3],
    priceFee: prices[index % 6],
    marketPriceFee: prices[index % 6] + 6000,
    mainImgUrl: pictures[index % 6],
    imgUrls: pictures[index % 6],
    hasStock: index !== 17,
    saleNum: sales[index],
    shopId: String((index % 2) + 1),
    categoryId: String((index % 6) + 10),
    primaryCategoryId: String((index % 2) + 1),
    totalStock: index === 17 ? 0 : 104,
    attributes: [
      { name: '款式', value: '标准款 / 礼盒装' },
      { name: '产地', value: '中国' },
      { name: '包装', value: '独立包装' },
    ],
    reviews: [
      {
        id: 'r1',
        nickname: '林同学',
        rating: 5,
        content: '包装完整，日常使用很合适。',
        date: '2026-11-26',
      },
    ],
    detail: descriptions[index % 6],
    skus: [
      {
        skuId: String(200 + index * 3),
        skuName: '标准款',
        priceFee: prices[index % 6],
        stock: index === 17 ? 0 : 80,
        imgUrl: pictures[index % 6],
      },
      {
        skuId: String(201 + index * 3),
        skuName: '礼盒装',
        priceFee: prices[index % 6] + 3000,
        stock: index === 17 ? 0 : 24,
        imgUrl: pictures[index % 6],
      },
      {
        skuId: String(202 + index * 3),
        skuName: '限定款',
        priceFee: prices[index % 6] + 5000,
        stock: 0,
        imgUrl: pictures[index % 6],
      },
    ],
  }))
  const categories = [
    {
      categoryId: '1',
      parentId: '0',
      level: 0,
      name: '数码生活',
      categories: [
        {
          categoryId: '3',
          parentId: '1',
          level: 1,
          name: '影音与摄影',
          categories: [
            { categoryId: '10', parentId: '3', level: 2, name: '耳机音响' },
            { categoryId: '13', parentId: '3', level: 2, name: '摄影设备' },
          ],
        },
      ],
    },
    {
      categoryId: '2',
      parentId: '0',
      level: 0,
      name: '日常好物',
      categories: [
        {
          categoryId: '4',
          parentId: '2',
          level: 1,
          name: '生活方式',
          categories: [
            { categoryId: '11', parentId: '4', level: 2, name: '腕表配饰' },
            { categoryId: '12', parentId: '4', level: 2, name: '服饰鞋包' },
            { categoryId: '14', parentId: '4', level: 2, name: '美妆香氛' },
            { categoryId: '15', parentId: '4', level: 2, name: '食品饮品' },
          ],
        },
      ],
    },
  ]
  const cart = [0, 1, 5].map((index) => ({
    cartItemId: String(301 + index),
    spuId: products[index].spuId,
    skuId: products[index].skus[0].skuId,
    spuName: products[index].name,
    skuName: '标准款',
    imgUrl: products[index].mainImgUrl,
    count: 1,
    isChecked: 1,
    skuPriceFee: products[index].priceFee,
    totalAmount: products[index].priceFee,
    shopId: products[index].shopId,
  }))
  const addresses = [
    {
      addrId: '501',
      consignee: '林同学',
      mobile: '13800000000',
      province: '陕西省',
      city: '西安市',
      area: '长安区',
      addr: '长安校区 学生公寓 1 号楼',
      isDefault: 1,
      provinceId: '610000',
      cityId: '610100',
      areaId: '610116',
      postCode: '',
      version: 1,
      unavailableReason: null,
    },
    {
      addrId: '502',
      consignee: '林同学',
      mobile: '13800000000',
      province: '陕西省',
      city: '西安市',
      area: '碑林区',
      addr: '友谊西路 校园收件处',
      isDefault: 0,
      provinceId: '610000',
      cityId: '610100',
      areaId: '610103',
      postCode: '',
      version: 1,
      unavailableReason: null,
    },
  ]
  const orders = [1, 2, 3, 5, 6].map((status, index) => ({
    orderId: String(901 + index),
    version: 1,
    paymentGroupId: status === 1 ? 'G901' : undefined,
    shopId: '1',
    shopName: '鑫动数码生活馆',
    status,
    actualTotal: products[index].priceFee,
    total: products[index].priceFee,
    totalNum: 1,
    createTime: '2026-11-28T02:30:00Z',
    payTime: status !== 1 ? '2026-11-28T02:35:00Z' : undefined,
    orderAddr: { ...addresses[0] },
    orderItems: [
      {
        orderItemId: String(401 + index),
        skuId: products[index].skus[0].skuId,
        refundableFee: status !== 1 && status !== 6 ? products[index].priceFee : 0,
        refundableQuantity: status !== 1 && status !== 6 ? 1 : 0,
        paidGoodsFee: products[index].priceFee,
        reviewable: status === 5,
        appendReviewable: status === 5,
        spuId: products[index].spuId,
        spuName: products[index].name,
        skuName: '标准款',
        pic: products[index].mainImgUrl,
        count: 1,
        price: products[index].priceFee,
        spuTotalAmount: products[index].priceFee,
      },
    ],
  }))
  const resources: Record<string, any[]> = {}
  for (const [role, schemas] of [
    ['merchant', merchantResources],
    ['platform', platformResources],
  ] as const)
    for (const schema of schemas)
      resources[`${role}.${schema.key}`] = Array.from(
        { length: schema.key === 'products' ? 8 : 4 },
        (_, i) => {
          const row: Record<string, any> = { id: String(1001 + i), updated: '2026-11-28 10:30' }
          for (const f of schema.fields)
            row[f.key] =
              f.type === 'number'
                ? ['price', 'total', 'discount', 'threshold'].includes(f.key)
                  ? (i + 1) * 89
                  : 20 + i * 8
                : f.type === 'select'
                  ? f.options?.[i % (f.options.length || 1)] || '启用'
                  : f.type === 'date'
                    ? f.key === 'date'
                      ? '2026-11-27'
                      : '2026-12-31'
                    : f.type === 'image'
                      ? pictures[i % 6]
                      : f.type === 'permissions'
                        ? ['商品查看', '订单查看']
                        : f.type === 'textarea'
                          ? f.key === 'reason'
                            ? '经营类目与资质信息完整'
                            : f.key === 'description'
                              ? '商品资料齐全，支持日常使用与通勤。'
                              : '包装完整，款式简洁。'
                          : f.key === 'name'
                            ? schema.key.includes('order')
                              ? '20261128000' + (i + 1)
                              : schema.key === 'products' ||
                                  schema.key === 'product-audit' ||
                                  schema.key === 'reviews'
                                ? names[i % 6]
                                : (
                                    {
                                      shops: [
                                        '鑫动数码生活馆',
                                        '日常生活馆',
                                        '校园好物店',
                                        '周末精选店',
                                      ],
                                      applications: [
                                        '通勤数码店',
                                        '日常生活馆',
                                        '校园好物店',
                                        '周末精选店',
                                      ],
                                      categories: ['数码配件', '居家生活', '服饰鞋包', '美妆个护'],
                                      brands: ['Morrow', '通勤研究所', '日常制造', '简物'],
                                      roles: ['店铺管理员', '商品运营', '订单客服', '仓库人员'],
                                      employees: ['林同学', '周同学', '陈同学', '王同学'],
                                      coupons: [
                                        '新客礼券',
                                        '店铺满减券',
                                        '校园优惠券',
                                        '周末礼遇券',
                                      ],
                                      activities: [
                                        '通勤数码季',
                                        '周末生活提案',
                                        '校园好物节',
                                        '冬日精选',
                                      ],
                                      members: ['林同学', '周同学', '陈同学', '王同学'],
                                      attributes: ['颜色', '尺寸', '材质', '适用场景'],
                                      banners: ['数码生活', '记录出行', '腕间日常', '周末生活'],
                                      settings: [
                                        '店铺基本信息',
                                        '客服联系方式',
                                        '配送规则',
                                        '售后说明',
                                      ],
                                      monitoring: ['网关服务', '商品服务', '订单服务', '用户服务'],
                                    } as Record<string, string[]>
                                  )[schema.key]?.[i] || `${schema.title}${i + 1}`
                            : f.key === 'customer' || f.key === 'owner'
                              ? '林同学'
                              : f.key === 'account'
                                ? 'morrow_staff' + i
                                : f.key === 'phone' || f.key === 'contact'
                                  ? '13800000000'
                                  : f.key === 'shop'
                                    ? '鑫动数码生活馆'
                                    : f.key === 'sku'
                                      ? '标准款'
                                      : f.key === 'tracking'
                                        ? 'YD2026112800' + i
                                        : f.key === 'path'
                                          ? '/' + schema.key
                                          : f.key === 'permission'
                                            ? schema.key + ':view'
                                            : f.key === 'values'
                                              ? '标准款，礼盒装'
                                              : f.key === 'content'
                                                ? ['无线耳机', '咖啡礼盒', '收纳好物', '秋冬穿搭'][
                                                    i
                                                  ]
                                                : '待填写'
          return row
        },
      )
  Object.assign(resources, merchantData(products, addresses), platformData(products))
  return {
    prototypeVersion: 5,
    shops: [
      { id: '1', name: '鑫动数码生活馆', description: '数码、影音与日常配件' },
      { id: '2', name: '日常生活馆', description: '穿搭、香氛与咖啡好物' },
    ],
    activities: [
      {
        id: '1',
        name: '通勤数码季',
        image: pictures[0],
        products: ['100', '103', '106', '109'],
        endsAt: '2026-12-15',
      },
      {
        id: '2',
        name: '周末生活提案',
        image: pictures[5],
        products: ['101', '102', '104', '105'],
        endsAt: '2026-12-31',
      },
    ],
    logisticsInfo: { carrier: '圆通速递', tracking: 'YD202611280903' },
    logistics: [
      {
        name: '运输中',
        content: '快件已到达西安转运中心，等待发往收件网点。',
        date: '2026-11-28 10:30',
      },
      { name: '已揽收', content: '快件已由承运商揽收。', date: '2026-11-27 16:20' },
      { name: '商家已发货', content: '包裹已出库。', date: '2026-11-27 14:00' },
    ],
    products,
    categories,
    cart,
    addresses,
    orders,
    resources,
    quotes: {} as Record<string, any>,
    groups: {} as Record<string, any>,
    attempts: {} as Record<string, any>,
    profile: {
      nickname: '林同学',
      phone: '13800000000',
      gender: '不公开',
      birthday: '2004-06-12',
      email: '',
      points: 1280,
      balanceFee: 50000,
      signed: false,
    },
    coupons: [
      {
        id: 'c1',
        name: '新客优惠券',
        amount: 20,
        threshold: 199,
        scope: '全平台',
        expiry: '2026-12-31',
        status: '可使用',
      },
      {
        id: 'c2',
        name: '店铺满减券',
        amount: 10,
        threshold: 99,
        scope: '鑫动数码生活馆',
        expiry: '2026-12-15',
        status: '可使用',
      },
      {
        id: 'c3',
        name: '周末礼遇券',
        amount: 15,
        threshold: 159,
        scope: '日常生活馆',
        expiry: '2026-11-20',
        status: '已过期',
      },
    ],
    points: [
      { id: 'pt1', name: '购物获得积分', value: 299, date: '2026-11-27', balance: 1280 },
      { id: 'pt2', name: '签到奖励', value: 3, date: '2026-11-26', balance: 981 },
      { id: 'pt3', name: '订单抵扣', value: -500, date: '2026-11-25', balance: 978 },
    ],
    favorites: ['100', '103', '105'],
    reviews: [
      {
        id: 'rv1',
        canAppend: true,
        orderId: '904',
        orderItemId: '404',
        version: 1,
        product: '简约腕表',
        rating: 5,
        content: '包装完整，日常佩戴很合适，款式简洁。',
        status: '已公开',
        date: '2026-11-26',
        reply: '感谢你的评价。',
      },
    ],
    messages: [
      {
        id: 'm1',
        orderId: '903',
        name: '订单已发货',
        content: '订单 903 已发货，可以查看物流进度。',
        date: '2026-11-28 10:00',
        read: false,
      },
      {
        id: 'm2',
        name: '积分即将到期',
        content: '有 100 积分将于 3 天后到期。',
        date: '2026-11-27 09:00',
        read: false,
      },
    ],
    aftersales: [
      {
        id: 'AS20261128001',
        orderId: '903',
        product: names[2],
        image: pictures[2],
        type: '退货退款',
        reason: '尺码不合适',
        amountFee: 23900,
        status: '待寄回',
        date: '2026-11-28',
        tracking: '',
        returnAddress: '演示收件信息，请勿寄件',
      },
    ],
    application: { status: '草稿', name: '', contact: '', phone: '', description: '' },
  }
}
