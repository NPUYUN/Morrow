<script setup lang="ts">
import { computed, watch, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { dashboardApi, portalApi, type Row } from './api'
import { prototypeMode } from '../lib/mode'
import { money } from '../lib/money'
import { displayTime, orderStatus } from '../lib/trade'
import { matchesMenu, useAdminAccess } from './adminAccess'
import { siteResources } from '@site/resources'
import { adminRole, adminPath } from '../lib/site'
import { ApiError, errorMessage } from '../api/client'
import PageState from '../components/PageState.vue'
import StatusBadge from '../components/StatusBadge.vue'
import {
  ArrowRight,
  Search,
  Refresh,
  Box,
  Tickets,
  ChatDotSquare,
  Shop,
  Van,
  Ticket,
  Goods,
  Memo,
  Promotion,
  DataAnalysis,
  SetUp,
  Notebook,
  Platform,
  User,
  DocumentChecked,
  Picture,
  Message,
} from '@element-plus/icons-vue'
const route = useRoute(),
  rows = ref<Row[]>([]),
  error = ref(''),
  loading = ref(true)
const counts = ref<Record<string, number>>({})
const forbidden = ref(false),
  generatedAt = ref('')
const role = computed(() => adminRole(route))
const access = useAdminAccess()
const resources = computed(() => (access ? access.resources.value : siteResources(role.value)))
const canOpen = (key: string) => resources.value.some((r) => r.key === key)
const showRecent = computed(() => canOpen(role.value === 'merchant' ? 'orders' : 'applications'))
const router = useRouter()
const term = ref('')
const finder = ref<HTMLInputElement>()
const matches = computed(() => resources.value.filter((r) => matchesMenu(r, term.value)))
const tools: Record<string, typeof Box> = {
  products: Box,
  orders: Tickets,
  aftersales: Van,
  reviews: ChatDotSquare,
  coupons: Ticket,
  inventory: Goods,
  shops: Shop,
  applications: Memo,
  'product-audit': DocumentChecked,
  activities: Promotion,
  banners: Picture,
  monitoring: DataAnalysis,
  members: User,
  settings: SetUp,
  'audit-logs': Notebook,
  messages: Message,
}
const shortcuts = computed(() => {
  const order =
    role.value === 'merchant'
      ? [
          'orders',
          'products',
          'inventory',
          'aftersales',
          'reviews',
          'messages',
          'coupons',
          'activities',
          'settings',
        ]
      : [
          'applications',
          'product-audit',
          'shops',
          'members',
          'banners',
          'reviews',
          'monitoring',
          'audit-logs',
        ]
  const primary = order.flatMap((key) => resources.value.filter((r) => r.key === key))
  return [...primary, ...resources.value.filter((r) => !order.includes(r.key))].slice(0, 8)
})
function find() {
  if (!term.value.trim()) {
    finder.value?.focus()
    return
  }
  const first = matches.value[0]
  if (first) void router.push(adminPath(role.value, first.key))
}
function target(key: string, label: string) {
  const filters: Record<string, Record<string, string>> = role.value === 'merchant'
    ? {
        orders: { status: '2' },
        products: { saleStatus: 'OFF_SHELF' },
        reviews: { replied: 'false' },
      }
    : {
        applications: { status: 'SUBMITTED' },
        'product-audit': { status: 'PENDING' },
        aftersales: { status: 'PLATFORM_PENDING' },
        reviews: { status: 'PENDING' },
      }
  return {
    path: adminPath(role.value, key),
    query: prototypeMode ? (label ? { status: label } : {}) : filters[key],
  }
}
const applicationStates: Record<string, string> = {
  DRAFT: '草稿',
  SUBMITTED: '待审核',
  APPROVED: '已通过',
  REJECTED: '已驳回',
}
function rowTime(value: unknown) {
  if (typeof value !== 'string' || !Number.isFinite(Date.parse(value))) return '—'
  return displayTime(value)
}
function rowMoney(row: Row) {
  if (!prototypeMode) return row.displayAmount
  return row.total != null && Number.isFinite(Number(row.total))
    ? '¥' + Number(row.total).toFixed(2)
    : '—'
}
const allQueues = computed(() =>
  role.value === 'merchant'
    ? [
        ['orders', '待发货订单', '待发货', 'pendingOrders'],
        ['aftersales', '待处理售后', '待审核', 'pendingAftersales'],
        ['products', '待上架商品', '已下架', 'pendingProducts'],
        ['reviews', '待回复评价', '', 'unrepliedReviews'],
      ]
    : [
        ['applications', '待审核店铺', '待审核', 'pendingApplications'],
        ['product-audit', '待审核商品', '待审核', 'pendingProducts'],
        ['aftersales', '售后仲裁', '', 'pendingAftersales'],
        ['reviews', '评价审核', '待审核', 'unrepliedReviews'],
      ],
)
const queues = computed(() => allQueues.value.filter(([key]) => canOpen(key)))
const dashboardKey = computed(() =>
  showRecent.value || queues.value.length ? (access ? access.dashboardKey.value : role.value) : '',
)
let generation = 0
async function load() {
  const version = ++generation
  counts.value = {}
  rows.value = []
  loading.value = true
  error.value = ''
  forbidden.value = false
  generatedAt.value = ''
  if (!dashboardKey.value) {
    loading.value = false
    return
  }
  try {
    if (!prototypeMode) {
      const dashboard = await dashboardApi.dashboard(role.value)
      if (version !== generation) return
      generatedAt.value = dashboard.generatedAt
      counts.value = Object.fromEntries(
        Object.entries(dashboard).filter(
          (entry): entry is [string, number] => typeof entry[1] === 'number',
        ),
      )
      if (!showRecent.value) return
      rows.value =
        role.value === 'merchant'
          ? dashboard.recentOrders.map((order) => ({
              id: order.orderId,
              name: order.orderId,
              customer: '—',
              summary: order.orderItems.map((i) => i.spuName).join('、') || order.shopName,
              displayAmount: money(order.actualTotal),
              createTime: order.createTime,
              status: orderStatus(order.status),
            }))
          : dashboard.recentApplications.map((application) => ({
              id: application.applicationId,
              name: application.shopName,
              createTime: application.submittedAt,
              status: applicationStates[application.status] || '待确认',
            }))
      return
    }
    const [dashboard, result] = await Promise.all([
      portalApi.dashboard(role.value),
      portalApi.list(
        resources.value.find(
          (r) => r.key === (role.value === 'merchant' ? 'orders' : 'applications'),
        )!.api,
      ),
    ])
    if (version !== generation) return
    counts.value = dashboard as Record<string, number>
    rows.value = result.list
  } catch (e) {
    if (version !== generation) return
    forbidden.value = e instanceof ApiError && e.status === 403
    error.value =
      (e instanceof ApiError
        ? e.details.fieldErrors?.find((field) => field.field === 'dataSources')?.message
        : undefined) || errorMessage(e)
  } finally {
    if (version === generation) loading.value = false
  }
}
watch(dashboardKey, load, { immediate: true })
</script>
<template>
  <section class="desk-search" aria-label="工作台导航">
    <form role="search" @submit.prevent="find">
      <Search /><input
        ref="finder"
        type="search"
        aria-label="搜索功能"
        v-model="term"
        @keydown.esc="term = ''"
        :placeholder="
          role === 'merchant' ? '搜索功能，例如商品、发货、售后' : '搜索功能，例如审核、广告、会员'
        "
        maxlength="45"
      />
      <button>搜索</button>
    </form>
    <nav v-if="term.trim()" class="desk-hits">
      <RouterLink v-for="r in matches" :key="r.key" :to="adminPath(role, r.key)">{{
        r.title
      }}</RouterLink>
      <span v-if="!matches.length" role="status">没有匹配的功能，请换个关键词</span>
    </nav>
    <nav v-else class="desk-hot">
      <RouterLink v-for="r in shortcuts.slice(0, 5)" :key="r.key" :to="adminPath(role, r.key)">{{
        r.title
      }}</RouterLink>
    </nav>
  </section>
  <div class="admin-page-heading desk-title">
    <h1>工作台</h1>
    <button v-if="dashboardKey" class="desk-refresh" :disabled="loading" @click="load">
      <Refresh />刷新
    </button>
    <time v-if="generatedAt" :datetime="generatedAt" class="muted"
      >更新于 {{ displayTime(generatedAt) }}</time
    >
  </div>
  <p v-if="error && !showRecent" role="alert" class="field-error">{{ error }}</p>
  <section v-if="dashboardKey && queues.length" class="work-queues">
    <RouterLink
      v-for="[key, title, status, metric] in queues"
      :key="key"
      :to="target(key, status)"
      :class="{ 'has-pending': !error && !loading && counts[metric] > 0 }"
      ><component :is="tools[key] || Platform" class="desk-symbol" />
      <h2>{{ title }}</h2>
      <ArrowRight class="queue-arrow" aria-hidden="true" />
      <strong>{{ loading || error ? '—' : (counts[metric] ?? '—') }}</strong>
    </RouterLink>
  </section>
  <div
    v-if="resources.length"
    class="desk-content"
    :class="{ 'desk-only-tools': !showRecent || !dashboardKey }"
  >
    <section
      v-if="showRecent && dashboardKey"
      class="admin-surface desk-recent"
      :class="{ 'merchant-home': role === 'merchant' }"
    >
      <div class="surface-heading">
        <h2>{{ role === 'merchant' ? '最近订单' : '最近入驻申请' }}</h2>
        <RouterLink :to="adminPath(role, role === 'merchant' ? 'orders' : 'applications')"
          >查看全部</RouterLink
        >
      </div>
      <p v-if="loading" role="status">正在加载…</p>
      <PageState
        v-else-if="error"
        :title="forbidden ? '权限不足' : '工作台数据暂时无法加载'"
        :message="error"
        error
        :retryable="!forbidden"
        @retry="load"
      />
      <div v-else class="table-scroll">
        <table class="data-table">
          <thead>
            <tr>
              <th>{{ role === 'merchant' ? '订单号' : '申请店铺' }}</th>
              <th>
                {{
                  role === 'merchant'
                    ? prototypeMode
                      ? '收件人'
                      : '商品'
                    : prototypeMode
                      ? '负责人'
                      : '提交时间'
                }}
              </th>
              <th v-if="role === 'merchant'">实付金额</th>
              <th v-if="role === 'merchant'">创建时间</th>
              <th>状态</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in rows" :key="row.id">
              <td :data-label="role === 'merchant' ? '订单号' : '申请店铺'">
                <RouterLink
                  v-if="!prototypeMode"
                  :to="
                    adminPath(
                      role,
                      (role === 'merchant' ? 'orders' : 'applications') + '/' + row.id,
                    )
                  "
                  >{{ row.name }}</RouterLink><template v-else>{{ row.name }}</template>
              </td>
              <td
                :data-label="
                  role === 'merchant'
                    ? prototypeMode
                      ? '收件人'
                      : '商品'
                    : prototypeMode
                      ? '负责人'
                      : '提交时间'
                "
              >
                {{
                  prototypeMode
                    ? row.customer || row.owner || '—'
                    : role === 'merchant'
                      ? row.summary
                      : rowTime(row.createTime)
                }}
              </td>
              <td v-if="role === 'merchant'" data-label="实付金额">{{ rowMoney(row) }}</td>
              <td v-if="role === 'merchant'" data-label="创建时间">
                {{ rowTime(row.createTime) }}
              </td>
              <td data-label="状态">
                <StatusBadge :value="row.status" />
              </td>
              <td data-label="操作">
                <RouterLink
                  :to="
                    adminPath(
                      role,
                      (role === 'merchant' ? 'orders' : 'applications') + '/' + row.id,
                    )
                  "
                  class="text-button"
                  >查看</RouterLink
                >
              </td>
            </tr>
          </tbody>
        </table>
        <p v-if="!rows.length" class="table-empty">暂无待办记录</p>
      </div>
    </section>
    <section class="admin-surface desk-tools">
      <h2>常用操作</h2>
      <nav>
        <RouterLink v-for="item in shortcuts" :key="item.key" :to="adminPath(role, item.key)">
          <component :is="tools[item.key] || Platform" />{{ item.title }}
        </RouterLink>
      </nav>
    </section>
  </div>
</template>
