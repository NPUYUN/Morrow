import type { Resource } from '../../portal/schema'
const audit = (api: string): Resource => ({
  key: 'audit-logs',
  title: '操作审计',
  group: '系统',
  api,
  columns: [],
  fields: [],
})
export const merchantExtras: Resource[] = [
  {
    key: 'messages',
    title: '消息通知',
    group: '交易',
    api: '/mall4cloud_order/m/messages/page',
    columns: [],
    fields: [],
  },
  audit('/mall4cloud_multishop/m/audit-logs/page'),
]
export const platformExtras: Resource[] = [
  {
    key: 'review-reports',
    title: '评价举报',
    group: '运营',
    api: '/mall4cloud_product/p/review-reports/page',
    columns: [],
    fields: [],
  },
  {
    key: 'notices',
    title: '平台公告',
    group: '运营',
    api: '/mall4cloud_platform/p/notices',
    columns: [],
    fields: [],
    create: '新增公告',
  },
  audit('/mall4cloud_platform/p/audit-logs/page'),
]
