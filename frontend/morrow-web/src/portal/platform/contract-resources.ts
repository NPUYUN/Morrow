export type ColumnStyle = 'money' | 'date' | 'status'
export type Column = [key: string, label: string, style?: ColumnStyle]

interface Queue {
  title: string
  permission: string
  path: string
  columns: Column[]
  idKey?: string
  detail?: { path: string; idParam?: string; columns: Column[] }
  filters?: [string, string][]
  scope?: 1 | 2
  plainList?: boolean
}

const schedule: Column[] = [
  ['name', '名称'],
  ['status', '状态', 'status'],
  ['startsAt', '开始时间', 'date'],
]
const siteKeys = [
  'site.name',
  'site.logoUrl',
  'site.customerService',
  'site.agreementVersion',
  'site.privacyVersion',
]
export const platformQueues: Record<string, Queue> = {
  applications: {
    title: '入驻审核',
    permission: 'application:review',
    path: '/mall4cloud_multishop/p/shop_applications/page',
    idKey: 'applicationId',
    columns: [
      ['shopName', '申请店铺'],
      ['contactName', '联系人'],
      ['status', '状态', 'status'],
      ['submittedAt', '提交时间', 'date'],
    ],
    detail: {
      path: '/mall4cloud_multishop/p/shop_applications',
      columns: [
        ['shopName', '申请店铺'],
        ['contactName', '联系人'],
        ['businessAddress', '经营地址'],
        ['description', '店铺简介'],
        ['status', '状态', 'status'],
        ['rejectionReason', '驳回原因'],
      ],
    },
    filters: [
      ['SUBMITTED', '待审核'],
      ['APPROVED', '已通过'],
      ['REJECTED', '已驳回'],
    ],
  },
  aftersales: {
    title: '售后仲裁',
    permission: 'aftersale:arbitrate',
    path: '/mall4cloud_order/p/aftersales/page',
    idKey: 'aftersaleId',
    columns: [
      ['aftersaleId', '售后单号'],
      ['orderId', '订单号'],
      ['status', '状态', 'status'],
      ['refundTotalFee', '申请退款', 'money'],
    ],
    detail: {
      path: '/mall4cloud_order/p/aftersales',
      columns: [
        ['aftersaleId', '售后单号'],
        ['orderId', '订单号'],
        ['shopId', '店铺编号'],
        ['status', '状态', 'status'],
        ['description', '售后说明'],
        ['refundGoodsFee', '商品金额', 'money'],
        ['refundFreightFee', '运费金额', 'money'],
        ['reviewDeadline', '处理时限', 'date'],
      ],
    },
    filters: [
      ['PLATFORM_PENDING', '平台处理中'],
      ['COMPLETED', '已完成'],
      ['REJECTED', '已驳回'],
    ],
  },
  coupons: {
    title: '平台优惠券',
    permission: 'p-coupon:read',
    path: '/mall4cloud_platform/p/coupons/page',
    idKey: 'couponId',
    columns: [
      ...schedule,
      ['thresholdFee', '使用门槛', 'money'],
      ['discountFee', '优惠金额', 'money'],
      ['expiresAt', '截止时间', 'date'],
    ],
    detail: {
      path: '/mall4cloud_platform/p/coupons',
      idParam: 'couponId',
      columns: [
        ...schedule,
        ['thresholdFee', '使用门槛', 'money'],
        ['discountFee', '优惠金额', 'money'],
        ['expiresAt', '截止时间', 'date'],
        ['remainingQuantity', '剩余数量'],
        ['perUserLimit', '每人限领'],
      ],
    },
  },
  activities: {
    title: '活动管理',
    permission: 'p-act:read',
    path: '/mall4cloud_platform/p/activities/page',
    idKey: 'activityId',
    columns: [...schedule, ['endsAt', '结束时间', 'date']],
    detail: {
      path: '/mall4cloud_platform/p/activities',
      idParam: 'activityId',
      columns: [...schedule, ['endsAt', '结束时间', 'date']],
    },
  },
  members: {
    title: '会员管理',
    permission: 'member:read',
    path: '/mall4cloud_user/p/members/page',
    idKey: 'userId',
    columns: [
      ['nickname', '昵称'],
      ['maskedPhone', '手机号'],
      ['memberLevel', '会员等级'],
      ['joinedAt', '注册时间', 'date'],
      ['status', '状态', 'status'],
    ],
    detail: {
      path: '/mall4cloud_user/p/members',
      columns: [
        ['nickname', '昵称'],
        ['maskedPhone', '手机号'],
        ['memberLevel', '会员等级'],
        ['joinedAt', '注册时间', 'date'],
        ['status', '状态', 'status'],
      ],
    },
  },
  menus: {
    title: '平台菜单',
    permission: 'p-menu:read',
    path: '/mall4cloud_rbac/menu/page',
    idKey: 'menuId',
    scope: 2,
    columns: [
      ['title', '菜单名称'],
      ['path', '路由'],
      ['seq', '排序'],
      ['status', '状态', 'status'],
    ],
  },
  'shop-menus': {
    title: '店铺菜单',
    permission: 'p-menu:read',
    path: '/mall4cloud_rbac/menu/page',
    idKey: 'menuId',
    scope: 1,
    columns: [
      ['title', '菜单名称'],
      ['path', '路由'],
      ['seq', '排序'],
      ['status', '状态', 'status'],
    ],
  },
  resources: {
    title: '接口资源',
    permission: 'p-resource:read',
    path: '/mall4cloud_rbac/menu_permission/page',
    idKey: 'menuPermissionId',
    columns: [
      ['name', '名称'],
      ['method', '请求方法'],
      ['path', '接口路径'],
      ['permission', '权限标识'],
    ],
  },
  settings: {
    title: '系统配置',
    permission: 'config:read',
    path: '/mall4cloud_platform/p/config/page',
    columns: [
      ['key', '配置项'],
      ['value', '配置值'],
      ['updatedAt', '更新时间', 'date'],
    ],
  },
  monitoring: {
    title: '运行监控',
    permission: 'monitor:read',
    path: '/mall4cloud_platform/p/monitoring',
    plainList: true,
    columns: [
      ['service', '服务'],
      ['status', '状态', 'status'],
      ['responseTimeMs', '响应时间（毫秒）'],
      ['checkedAt', '检查时间', 'date'],
    ],
  },
}

export function allowedSetting(key: unknown) {
  return typeof key === 'string' && siteKeys.includes(key)
}
