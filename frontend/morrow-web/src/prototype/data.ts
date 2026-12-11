import { platformData } from './platform-data'
import headphones from './assets/headphones.jpg'
import watch from './assets/watch.jpg'
import sneakers from './assets/sneakers.jpg'
import camera from './assets/camera.jpg'
import perfume from './assets/perfume.jpg'
import coffee from './assets/coffee.jpg'
import backpack from './assets/backpack.jpg'
import mug from './assets/mug.jpg'
import candle from './assets/candle.jpg'
import bottle from './assets/bottle.jpg'
import tote from './assets/tote.jpg'
import { merchantData } from './merchant-data'
import { merchantResources, platformResources } from '../portal/schema'

export const prototypeMarker = 'MORROW_PROTOTYPE_DATA_ONLY'
export const pictures = [
  headphones,
  watch,
  sneakers,
  camera,
  perfume,
  coffee,
  backpack,
  mug,
  candle,
  bottle,
  tote,
]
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
/** 演示商品目录：一个 type 展开 3 个规格变体；leaf 为真实叶子类目 id */
interface CatalogType {
  leaf: string
  name: string
  img: string
  price: number
  desc: string
  sales: number[]
  variants: string[]
}
const CATALOG: CatalogType[] = [
  {
    leaf: '10',
    name: '无线头戴式耳机',
    img: headphones,
    price: 29900,
    desc: '头戴式设计，搭配柔软耳罩与可调节头梁。标准款适合日常聆听，礼盒装增加独立收纳包装。请根据所选规格查看价格与库存。',
    sales: [86, 74, 63],
    variants: ['轻盈佩戴 长续航', '便携折叠款', '柔软耳罩款'],
  },
  {
    leaf: '13',
    name: '便携数码相机',
    img: camera,
    price: 129900,
    desc: '便携机身适合随身携带，记录旅行与生活片段。包装内容与套装配置以所选规格为准，使用前请阅读随附说明。',
    sales: [59, 32, 48],
    variants: ['旅行随拍套装', '街头随拍款', '周末旅行款'],
  },
  {
    leaf: '11',
    name: '简约腕表',
    img: watch,
    price: 18900,
    desc: '简洁表盘搭配日常表带，适合通勤与休闲穿搭。取下后请保持干燥，避免与硬物摩擦。款式与包装以所选规格为准。',
    sales: [213, 168, 95],
    variants: ['日常通勤系列', '细表带系列', '方形表盘系列'],
  },
  {
    leaf: '12',
    name: '轻量运动鞋',
    img: sneakers,
    price: 23900,
    desc: '轻量鞋身搭配透气织物鞋面，适合日常步行。建议参考商品参数选择款式，清洁后置于通风处自然晾干。',
    sales: [127, 251, 176],
    variants: ['透气休闲款', '城市漫步款', '日常训练款'],
  },
  {
    leaf: '18',
    name: '通勤双肩包',
    img: backpack,
    price: 25900,
    desc: '分层收纳设计，可放入 14 英寸笔记本。肩带可调节，背板透气。容量与内袋结构以所选规格为准。',
    sales: [42, 68, 31],
    variants: ['标准通勤款', '轻量旅行款', '防泼水款'],
  },
  {
    leaf: '14',
    name: '清新淡香水 50ml',
    img: perfume,
    price: 15900,
    desc: '50ml日常香氛，适合少量喷洒于衣物外侧。请避开眼周与破损皮肤，并置于阴凉处保存。香调见对应款式。',
    sales: [342, 119, 227],
    variants: ['日常香氛', '木质香调', '花果香调'],
  },
  {
    leaf: '15',
    name: '手冲咖啡 风味拼配',
    img: coffee,
    price: 8900,
    desc: '日常手冲风味拼配，独立包装方便分次取用。建议根据个人口味调整粉水比例，开封后密封避光保存。',
    sales: [198, 407, 17],
    variants: ['中烘拼配', '浅烘拼配', '深烘拼配'],
  },
  {
    leaf: '19',
    name: '陶瓷马克杯',
    img: mug,
    price: 6900,
    desc: '厚壁陶瓷杯身，握感温润，可微波炉加热。容量与包装数量以所选规格为准，建议手洗以延长釉面寿命。',
    sales: [156, 88, 64],
    variants: ['单只装 350ml', '情侣对杯', '办公带盖款'],
  },
  {
    leaf: '19',
    name: '香薰蜡烛',
    img: candle,
    price: 9900,
    desc: '大豆蜡搭配棉芯，燃烧时间约 30 小时。首次点燃建议燃烧至表面完全融化，使用时请远离易燃物。',
    sales: [92, 57, 120],
    variants: ['小号 120g', '中号 220g', '礼盒装'],
  },
  {
    leaf: '20',
    name: '保温水壶',
    img: bottle,
    price: 12900,
    desc: '双层真空内胆，冷热两用。杯盖可拆卸清洗，请勿放入微波炉或洗碗机。容量以所选规格为准。',
    sales: [74, 51, 38],
    variants: ['500ml', '750ml', '运动壶嘴款'],
  },
  {
    leaf: '20',
    name: '轻量跑鞋',
    img: sneakers,
    price: 29900,
    desc: '缓震中底搭配透气鞋面，适合日常慢跑与健走。建议按实际脚长选择尺码，穿着后置于通风处晾干。',
    sales: [66, 44, 29],
    variants: ['缓震训练款', '越野抓地款', '轻量竞速款'],
  },
  {
    leaf: '21',
    name: '帆布托特包',
    img: tote,
    price: 4900,
    desc: '加厚帆布包身，可容纳 A4 文件与日常随身物品。支持积分兑换，兑换规则以积分商城页面说明为准。',
    sales: [210, 143, 76],
    variants: ['小号', '大号', '加厚款'],
  },
]
/** 叶子类目 -> 一级类目：供商品归属与首页楼层使用 */
const PRIMARY_BY_LEAF: Record<string, string> = {
  '10': '1',
  '13': '1',
  '11': '2',
  '12': '3',
  '18': '3',
  '14': '4',
  '15': '5',
  '19': '6',
  '20': '7',
  '21': '8',
}
export function createState() {
  const products = CATALOG.flatMap((type, typeIndex) =>
    type.variants.map((variant, variantIndex) => {
      const index = typeIndex * 3 + variantIndex
      const priceFee = type.price + variantIndex * 1000
      const hasStock = index !== 17 && index !== 29
      return {
        spuId: String(100 + index),
        spuName: `${type.name} ${variant}`,
        name: `${type.name} ${variant}`,
        sellingPoint: ['适合通勤与日常使用', '简洁设计，轻松搭配', '轻盈手感，舒适体验'][
          variantIndex
        ],
        priceFee,
        marketPriceFee: priceFee + 6000,
        mainImgUrl: type.img,
        imgUrls: type.img,
        hasStock,
        saleNum: type.sales[variantIndex],
        shopId: String((typeIndex % 2) + 1),
        shopName: typeIndex % 2 ? '日常生活馆' : '鑫动数码生活馆',
        categoryId: type.leaf,
        primaryCategoryId: PRIMARY_BY_LEAF[type.leaf] ?? '1',
        totalStock: hasStock ? 104 : 0,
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
        detail: type.desc,
        skus: [
          {
            skuId: String(200 + index * 3),
            skuName: '标准款',
            priceFee,
            stock: hasStock ? 80 : 0,
            imgUrl: type.img,
          },
          {
            skuId: String(201 + index * 3),
            skuName: '礼盒装',
            priceFee: priceFee + 3000,
            stock: hasStock ? 24 : 0,
            imgUrl: type.img,
          },
          {
            skuId: String(202 + index * 3),
            skuName: '限定款',
            priceFee: priceFee + 5000,
            stock: 0,
            imgUrl: type.img,
          },
        ],
      }
    }),
  )
  const categories = [
    {
      categoryId: '1',
      parentId: '0',
      level: 0,
      name: '数码电器',
      categories: [
        {
          categoryId: '31',
          parentId: '1',
          level: 1,
          name: '影音与摄影',
          categories: [
            { categoryId: '10', parentId: '31', level: 2, name: '耳机音响' },
            { categoryId: '13', parentId: '31', level: 2, name: '摄影设备' },
          ],
        },
      ],
    },
    {
      categoryId: '2',
      parentId: '0',
      level: 0,
      name: '腕表配饰',
      categories: [
        {
          categoryId: '32',
          parentId: '2',
          level: 1,
          name: '腕表与首饰',
          categories: [{ categoryId: '11', parentId: '32', level: 2, name: '腕表' }],
        },
      ],
    },
    {
      categoryId: '3',
      parentId: '0',
      level: 0,
      name: '服饰鞋包',
      categories: [
        {
          categoryId: '33',
          parentId: '3',
          level: 1,
          name: '鞋靴箱包',
          categories: [
            { categoryId: '12', parentId: '33', level: 2, name: '鞋靴' },
            { categoryId: '18', parentId: '33', level: 2, name: '箱包' },
          ],
        },
      ],
    },
    {
      categoryId: '4',
      parentId: '0',
      level: 0,
      name: '美妆个护',
      categories: [
        {
          categoryId: '34',
          parentId: '4',
          level: 1,
          name: '香氛与护理',
          categories: [{ categoryId: '14', parentId: '34', level: 2, name: '香氛' }],
        },
      ],
    },
    {
      categoryId: '5',
      parentId: '0',
      level: 0,
      name: '食品生鲜',
      categories: [
        {
          categoryId: '35',
          parentId: '5',
          level: 1,
          name: '冲饮与零食',
          categories: [{ categoryId: '15', parentId: '35', level: 2, name: '咖啡冲饮' }],
        },
      ],
    },
    {
      categoryId: '6',
      parentId: '0',
      level: 0,
      name: '家居日用',
      categories: [
        {
          categoryId: '36',
          parentId: '6',
          level: 1,
          name: '居家好物',
          categories: [{ categoryId: '19', parentId: '36', level: 2, name: '家居日用' }],
        },
      ],
    },
    {
      categoryId: '7',
      parentId: '0',
      level: 0,
      name: '运动户外',
      categories: [
        {
          categoryId: '37',
          parentId: '7',
          level: 1,
          name: '运动装备',
          categories: [{ categoryId: '20', parentId: '37', level: 2, name: '运动装备' }],
        },
      ],
    },
    {
      categoryId: '8',
      parentId: '0',
      level: 0,
      name: '积分好物',
      categories: [
        {
          categoryId: '38',
          parentId: '8',
          level: 1,
          name: '积分兑换',
          categories: [{ categoryId: '21', parentId: '38', level: 2, name: '积分好物' }],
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
