import {
  computed,
  inject,
  onBeforeUnmount,
  onMounted,
  provide,
  ref,
  watch,
  type InjectionKey,
  type Ref,
} from 'vue'
import { siteResources } from '@site/resources'
import { useSession } from '../stores/session'
import { prototypeMode } from '../lib/mode'
import { managementApi, type ManagementRole, type ManagementSession } from './management/api'
import type { Resource } from './schema'

const shared: Record<string, string[]> = {
  products: ['product:read'],
  attributes: ['product:attr:read', 'adm-attr:read'],
  'hot-search': ['adm-hot:read'],
  banners: ['storefront:read'],
  roles: ['adm-role:read'],
  'audit-logs': ['audit:read'],
}
const rules: Record<ManagementRole, Record<string, string[]>> = {
  merchant: {
    ...shared,
    products: ['product:read', 'product:product:page'],
    categories: ['product:category:shopRead', 'adm-cat:read'],
    employees: ['m-staff:read', 'admin:shopUser:read', 'adm-user:read', 'p-user:read'],
    settings: ['shop:read'],
    'return-address': ['shop:read'],
    coupons: ['m-coupon:read'],
    activities: ['m-act:read'],
    inventory: ['inventory:read'],
    orders: ['order:read'],
    aftersales: ['aftersale:read'],
    messages: ['order:read', 'aftersale:read'],
    reviews: ['review:read'],
  },
  platform: {
    ...shared,
    categories: ['product:category:read', 'adm-cat:read'],
    brands: ['p-brand:read', 'product:brand:read', 'adm-brand:read'],
    employees: ['p-staff:read', 'system:user:read', 'adm-user:read', 'p-user:read'],
    'product-audit': ['product:review'],
    reviews: ['review:audit'],
    'review-reports': ['review:audit'],
    applications: ['application:read'],
    shops: ['shop:read'],
    aftersales: ['aftersale:arbitrate'],
    coupons: ['p-coupon:read'],
    activities: ['p-act:read'],
    members: ['member:read'],
    'member-levels': ['member:read'],
    exchanges: ['p-exchange:read'],
    menus: ['p-menu:read'],
    'shop-menus': ['p-menu:read'],
    resources: ['p-resource:read'],
    settings: ['config:read'],
    notices: ['p-notice:read'],
    monitoring: ['monitor:read'],
  },
}
export function allowedMenu(role: ManagementRole, key: string, permissions: string[]) {
  return rules[role][key]?.some((p) => permissions.includes(p)) ?? false
}
const aliases: Record<string, string> = {
  orders: '发货 快递 物流',
  messages: '通知 消息 未读 提醒',
  products: '宝贝 发布 上架 下架',
  inventory: '补货 缺货',
  aftersales: '退款 退货 仲裁',
  applications: '开店',
  banners: '广告 轮播 海报 装修 楼层 推荐',
  'product-audit': '审核 上架 审批',
  employees: '员工 账号 子账号',
  coupons: '优惠 营销 发券',
  'return-address': '退货 收货',
  members: '买家 消费者',
  reviews: '评论 回复',
  'audit-logs': '日志',
  monitoring: '运维',
}

export function matchesMenu(r: Resource, term: string) {
  return [r.title, r.group, r.key, aliases[r.key]]
    .join(' ')
    .toLowerCase()
    .includes(term.trim().toLowerCase())
}

const accessKey: InjectionKey<ReturnType<typeof provideAdminAccess>> = Symbol('admin-access')
export function provideAdminAccess(role: Ref<ManagementRole>) {
  const account = useSession()
  const current = ref<ManagementSession>()
  const pending = ref(false),
    unavailable = ref(false)
  let request: AbortController | undefined
  let updated = 0
  async function refresh() {
    if (prototypeMode) return
    request?.abort()
    const token = account.sessionId
    const controller = new AbortController()
    request = controller
    unavailable.value = false
    pending.value = true
    try {
      if (!token) throw new Error('session')
      const session = await managementApi.permissions(role.value, {
        token,
        signal: controller.signal,
      })
      if (controller.signal.aborted || token !== account.sessionId) return
      current.value = session
      updated = Date.now()
    } catch {
      if (controller.signal.aborted) return
      current.value = undefined
      unavailable.value = true
    } finally {
      if (!controller.signal.aborted) pending.value = false
    }
  }
  const resources = computed(() =>
    siteResources(role.value).filter(
      (r) => prototypeMode || allowedMenu(role.value, r.key, current.value?.permissions ?? []),
    ),
  )
  const dashboardKey = computed(() => {
    if (prototypeMode) return role.value
    const s = current.value
    return s?.permissions.includes('dashboard:read')
      ? [role.value, s.tenantId, s.employeeId, s.permissionVersion].join('/')
      : ''
  })
  watch(
    [role, () => account.sessionId],
    () => {
      current.value = undefined
      void refresh()
    },
    { immediate: true },
  )
  function onFocus() {
    if (!pending.value && Date.now() - updated > 30000) void refresh()
  }
  onMounted(() => window.addEventListener('focus', onFocus))
  onBeforeUnmount(() => {
    request?.abort()
    window.removeEventListener('focus', onFocus)
  })
  const access = { resources, dashboardKey, pending, unavailable, refresh }
  provide(accessKey, access)
  return access
}
export function useAdminAccess() {
  return inject(accessKey, null)
}
