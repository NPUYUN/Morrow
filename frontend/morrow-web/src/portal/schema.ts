export interface Field {
  key: string
  label: string
  type?: 'text' | 'number' | 'textarea' | 'select' | 'image' | 'password' | 'date' | 'permissions'
  options?: string[]
  required?: boolean
}
export interface Resource {
  key: string
  title: string
  group: string
  api: string
  columns: string[]
  fields: Field[]
  create?: string
  action?: string
  detail?: boolean
}
const field = (
  key: string,
  label: string,
  type: Field['type'] = 'text',
  options?: string[],
): Field => ({ key, label, type, options })
const name = field('name', '名称'),
  status = field('status', '状态', 'select', ['启用', '停用'])
const text = field('description', '描述', 'textarea'),
  sort = field('sort', '排序', 'number')
const productFields = [
  field('name', '商品名称'),
  field('category', '商品分类', 'select', ['数码配件', '居家生活', '服饰鞋包']),
  field('brand', '品牌'),
  field('price', '销售价（元）', 'number'),
  field('stock', '库存', 'number'),
  field('image', '商品图片', 'image'),
  text,
]
const list = (
  key: string,
  title: string,
  group: string,
  api: string,
  fields: Field[],
  create = '新增',
  action?: string,
  columns?: string[],
): Resource => ({
  key,
  title,
  group,
  api,
  fields,
  columns:
    columns ||
    fields
      .filter((item) => !['textarea', 'image', 'password', 'permissions'].includes(item.type || ''))
      .slice(0, 5)
      .map((item) => item.key),
  create,
  action,
  detail: true,
})
export const merchantResources: Resource[] = [
  /* @__PURE__ */ list(
    'products',
    '商品管理',
    '商品',
    '/mall4cloud_product/admin/spu',
    [
      ...productFields.map((f) =>
        f.key === 'category'
          ? { ...f, options: ['数码配件', '居家生活', '服饰鞋包', '美妆个护', '食品饮品'] }
          : f,
      ),
      field('status', '状态', 'select', ['已上架', '已下架', '待审核', '审核驳回', '售罄']),
    ],
    '发布商品',
    '上架',
    ['name', 'category', 'price', 'stock', 'status'],
  ),
  /* @__PURE__ */ list('categories', '店铺分类', '商品', '/mall4cloud_product/admin/category', [
    name,
    field('parent', '上级分类', 'select', ['顶级分类', '数码配件', '居家生活']),
    sort,
    status,
  ]),
  /* @__PURE__ */ list('attributes', '商品属性', '商品', '/mall4cloud_product/admin/attr', [
    name,
    field('values', '属性值'),
    text,
    status,
  ]),
  /* @__PURE__ */ list(
    'inventory',
    '库存管理',
    '商品',
    '/mall4cloud_product/m/inventory',
    [
      field('name', '商品名称'),
      field('sku', '规格'),
      field('stock', '可售库存', 'number'),
      field('reserved', '预占库存', 'number'),
      field('reason', '调整原因'),
    ],
    '补充库存',
  ),
  /* @__PURE__ */ list(
    'orders',
    '订单管理',
    '交易',
    '/mall4cloud_order/m/order',
    [
      field('name', '订单号'),
      field('customer', '收件人'),
      field('total', '订单金额（元）', 'number'),
      field('status', '状态', 'select', ['待付款', '待发货', '待收货', '已完成', '已关闭']),
      field('tracking', '物流单号'),
    ],
    '',
    '发货',
  ),
  /* @__PURE__ */ list(
    'aftersales',
    '售后管理',
    '交易',
    '/mall4cloud_order/m/aftersales',
    [
      field('name', '售后单号'),
      field('customer', '买家'),
      field('total', '申请金额（元）', 'number'),
      field('reason', '申请原因'),
      field('status', '状态', 'select', [
        '待审核',
        '待寄回',
        '待验收',
        '退款中',
        '已完成',
        '已驳回',
        '已关闭',
      ]),
    ],
    '',
    '审核',
  ),
  /* @__PURE__ */ list(
    'reviews',
    '评价管理',
    '交易',
    '/mall4cloud_product/m/reviews',
    [
      field('name', '商品'),
      field('customer', '买家'),
      field('rating', '评分', 'number'),
      field('content', '评价内容', 'textarea'),
      field('reply', '商家回复', 'textarea'),
    ],
    '',
    '回复',
    ['name', 'customer', 'rating', 'content', 'reply'],
  ),
  /* @__PURE__ */ list('hot-search', '热搜管理', '店铺', '/mall4cloud_multishop/m/hot_search', [
    name,
    field('content', '搜索词'),
    sort,
    status,
  ]),
  /* @__PURE__ */ list('banners', '店铺首页运营', '店铺', '/mall4cloud_multishop/m/index_img', [
    name,
    field('image', '轮播图片', 'image'),
    field('product', '关联商品'),
    sort,
    status,
  ]),
  /* @__PURE__ */ list(
    'settings',
    '店铺资料',
    '店铺',
    '/mall4cloud_multishop/m/shop',
    [name, field('contact', '联系电话'), field('address', '经营地址'), text, status],
    '编辑店铺',
  ),
  /* @__PURE__ */ list(
    'coupons',
    '优惠券',
    '营销',
    '/mall4cloud_multishop/m/coupons',
    [
      name,
      field('threshold', '使用门槛（元）', 'number'),
      field('discount', '优惠（元）', 'number'),
      field('quantity', '发放数量', 'number'),
      field('expiry', '截止日期', 'date'),
      field('status', '状态', 'select', ['未开始', '发放中', '已结束']),
    ],
    '创建优惠券',
    undefined,
    ['name', 'threshold', 'discount', 'quantity', 'status'],
  ),
  /* @__PURE__ */ list(
    'activities',
    '限时活动',
    '营销',
    '/mall4cloud_multishop/m/activities',
    [
      name,
      field('product', '活动商品'),
      field('discount', '活动价（元）', 'number'),
      field('start', '开始日期', 'date'),
      field('expiry', '结束日期', 'date'),
      field('status', '状态', 'select', ['未开始', '进行中', '已结束']),
    ],
    '创建活动',
    undefined,
    ['name', 'product', 'discount', 'start', 'expiry', 'status'],
  ),
  /* @__PURE__ */ list('employees', '员工管理', '权限', '/mall4cloud_multishop/m/shop_user', [
    field('name', '员工姓名'),
    field('account', '登录账号'),
    field('phone', '手机号'),
    field('role', '角色', 'select', ['店铺管理员', '商品运营', '订单客服']),
    status,
  ]),
  /* @__PURE__ */ list(
    'roles',
    '角色管理',
    '权限',
    '/mall4cloud_rbac/m/role',
    [name, text, field('permissions', '权限范围', 'permissions'), status],
    '新增',
    undefined,
    ['name', 'description', 'permissions', 'status'],
  ),
]
export const platformResources: Resource[] = [
  /* @__PURE__ */ list(
    'shops',
    '店铺管理',
    '店铺与审核',
    '/mall4cloud_multishop/p/shop_detail',
    [
      field('name', '店铺名称'),
      field('owner', '负责人'),
      field('type', '店铺类型', 'select', ['自营', '入驻']),
      field('status', '经营状态', 'select', ['营业', '停业', '未开通']),
      field('contact', '联系电话'),
    ],
    '创建店铺',
  ),
  /* @__PURE__ */ list(
    'applications',
    '入驻审核',
    '店铺与审核',
    '/mall4cloud_multishop/p/shop_application',
    [
      field('name', '申请店铺'),
      field('owner', '申请人'),
      field('submitted', '申请日期', 'date'),
      field('status', '审核状态', 'select', ['待审核', '已通过', '已驳回']),
      field('reason', '审核意见', 'textarea'),
    ],
    '',
    '审核',
  ),
  /* @__PURE__ */ list(
    'product-audit',
    '商品审核',
    '店铺与审核',
    '/mall4cloud_product/p/review',
    [
      field('name', '商品名称'),
      field('shop', '所属店铺'),
      field('category', '分类'),
      field('status', '审核状态', 'select', ['待审核', '已通过', '已驳回']),
      field('reason', '审核意见', 'textarea'),
    ],
    '',
    '审核',
  ),
  /* @__PURE__ */ list(
    'aftersales',
    '售后仲裁',
    '店铺与审核',
    '/mall4cloud_order/p/aftersales',
    [
      field('name', '售后单号'),
      field('shop', '店铺'),
      field('reason', '争议原因'),
      field('total', '申请金额（元）', 'number'),
      field('decision', '处理意见', 'textarea'),
    ],
    '',
    '处理',
  ),
  /* @__PURE__ */ list(
    'products',
    '商品列表',
    '商品规范',
    '/mall4cloud_product/admin/spu/platform',
    [
      field('name', '商品名称'),
      field('shop', '店铺'),
      field('category', '分类'),
      field('price', '销售价（元）', 'number'),
      field('status', '销售状态', 'select', ['已上架', '已下架']),
    ],
    '',
    '下架',
  ),
  /* @__PURE__ */ list(
    'categories',
    '平台分类',
    '商品规范',
    '/mall4cloud_product/admin/category/platform',
    [
      name,
      field('parent', '上级分类', 'select', ['顶级分类', '数码配件', '居家生活']),
      field('level', '层级', 'select', ['一级', '二级', '三级']),
      sort,
      status,
    ],
  ),
  /* @__PURE__ */ list('brands', '品牌管理', '商品规范', '/mall4cloud_product/platform/brand', [
    name,
    field('initial', '检索首字母'),
    field('image', '品牌图片', 'image'),
    sort,
    status,
  ]),
  /* @__PURE__ */ list(
    'attributes',
    '平台属性',
    '商品规范',
    '/mall4cloud_product/admin/attr/platform',
    [
      name,
      field('type', '属性类型', 'select', ['基本属性', '销售属性']),
      field('values', '属性值'),
      field('searchable', '参与搜索', 'select', ['是', '否']),
      status,
    ],
  ),
  /* @__PURE__ */ list('hot-search', '平台热搜', '运营', '/mall4cloud_platform/p/hot_search', [
    name,
    field('content', '搜索词'),
    sort,
    status,
  ]),
  /* @__PURE__ */ list('banners', '首页运营', '运营', '/mall4cloud_platform/p/index_img', [
    name,
    field('image', '轮播图片', 'image'),
    field('product', '关联商品'),
    sort,
    status,
  ]),
  /* @__PURE__ */ list(
    'coupons',
    '平台优惠券',
    '运营',
    '/mall4cloud_platform/p/coupons',
    [
      name,
      field('threshold', '使用门槛（元）', 'number'),
      field('discount', '优惠（元）', 'number'),
      field('quantity', '发放数量', 'number'),
      field('expiry', '截止日期', 'date'),
    ],
    '创建优惠券',
  ),
  /* @__PURE__ */ list(
    'activities',
    '活动管理',
    '运营',
    '/mall4cloud_multishop/p/activities',
    [
      name,
      field('product', '参与商品'),
      field('start', '开始日期', 'date'),
      field('expiry', '截止日期', 'date'),
      status,
    ],
    '创建活动',
  ),
  /* @__PURE__ */ list('member-levels', '会员等级', '会员', '/mall4cloud_user/p/member-levels', [
    name,
    status,
  ]),
  /* @__PURE__ */ list('exchanges', '积分兑换配置', '会员', '/mall4cloud_product/p/exchanges', [
    name,
    field('pointsRequired', '积分', 'number'),
    status,
  ]),
  /* @__PURE__ */ list('members', '会员管理', '会员', '/mall4cloud_user/p/members', [
    field('name', '昵称'),
    field('phone', '手机号'),
    field('points', '积分', 'number'),
    field('joined', '注册日期', 'date'),
    status,
  ]),
  /* @__PURE__ */ list(
    'reviews',
    '评价审核',
    '会员',
    '/mall4cloud_product/p/reviews',
    [
      field('name', '商品'),
      field('customer', '买家'),
      field('content', '评价内容', 'textarea'),
      field('status', '审核状态', 'select', ['待审核', '已通过', '已驳回']),
      field('reason', '审核意见', 'textarea'),
    ],
    '',
    '审核',
  ),
  /* @__PURE__ */ list('employees', '平台员工', '权限', '/mall4cloud_platform/p/sys_user', [
    field('name', '姓名'),
    field('account', '登录账号'),
    field('phone', '手机号'),
    field('role', '角色', 'select', ['平台管理员', '审核员', '运营']),
    status,
  ]),
  /* @__PURE__ */ list('roles', '平台角色', '权限', '/mall4cloud_rbac/p/role', [
    name,
    text,
    field('permissions', '权限范围', 'permissions'),
    status,
  ]),
  /* @__PURE__ */ list('menus', '平台菜单', '权限', '/mall4cloud_rbac/p/menu', [
    name,
    field('path', '路由地址'),
    field('component', '组件'),
    field('parent', '上级菜单'),
    sort,
    status,
  ]),
  /* @__PURE__ */ list('shop-menus', '店铺菜单', '权限', '/mall4cloud_rbac/p/shop_menu', [
    name,
    field('path', '路由地址'),
    field('component', '组件'),
    field('parent', '上级菜单'),
    sort,
    status,
  ]),
  /* @__PURE__ */ list('resources', '接口资源', '权限', '/mall4cloud_rbac/p/menu_permission', [
    name,
    field('method', '请求方法', 'select', ['GET', 'POST', 'PUT', 'DELETE']),
    field('path', '接口路径'),
    field('permission', '权限标识'),
  ]),
  /* @__PURE__ */ list('settings', '系统配置', '系统', '/mall4cloud_platform/p/config', [
    name,
    field('value', '配置值'),
    text,
    status,
  ]),
  /* @__PURE__ */ list(
    'monitoring',
    '运行监控',
    '系统',
    '/mall4cloud_platform/p/monitoring',
    [
      field('name', '服务名称'),
      field('status', '状态', 'select', ['运行中', '异常']),
      field('latency', '响应时间（ms）', 'number'),
      field('updated', '检查时间'),
    ],
    '',
    '查看',
  ),
]
export const memberLinks = [
  ['overview', '会员中心', '/account'],
  ['profile', '个人资料', '/account/profile'],
  ['addresses', '收货地址', '/account/addresses'],
  ['orders', '我的订单', '/orders'],
  ['aftersales', '售后记录', '/aftersales'],
  ['points', '积分与签到', '/account/points'],
  ['coupons', '我的优惠券', '/account/coupons'],
  ['favorites', '我的收藏', '/account/favorites'],
  ['reviews', '我的评价', '/account/reviews'],
  ['messages', '消息通知', '/account/messages'],
  ['security', '账户安全', '/account/security'],
]
export const permissions = [
  '商品查看',
  '商品发布',
  '库存调整',
  '订单查看',
  '订单发货',
  '售后审核',
  '营销管理',
  '员工管理',
  '角色授权',
]
