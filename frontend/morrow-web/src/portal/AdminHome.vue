<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ArrowRight } from '@element-plus/icons-vue'
import { ApiError, errorMessage } from '../api/client'
import { displayTime, orderStatus } from '../lib/trade'
import { money } from '../lib/money'
import { adminPath, adminRole } from '../lib/site'
import PageState from '../components/PageState.vue'
import StatusBadge from '../components/StatusBadge.vue'
import { dashboardApi, type Dashboard } from './api'
import { siteResources } from '@site/resources'

type CountField =
  | 'pendingOrders'
  | 'pendingAftersales'
  | 'pendingApplications'
  | 'pendingProducts'
  | 'unrepliedReviews'
interface Queue {
  key: string
  title: string
  status?: string
  metric: CountField
}

const route = useRoute()
const role = computed(() => adminRole(route))
const resources = computed(() => siteResources(role.value))
const dashboard = ref<Dashboard | null>(null)
const loading = ref(true)
const error = ref('')
const errorDetails = ref<string[]>([])
const permissionDenied = ref(false)
const queues = computed<Queue[]>(() =>
  role.value === 'merchant'
    ? [
        { key: 'orders', title: '待发货订单', status: '待发货', metric: 'pendingOrders' },
        { key: 'aftersales', title: '待处理售后', status: '待审核', metric: 'pendingAftersales' },
        { key: 'products', title: '待上架商品', status: '停用', metric: 'pendingProducts' },
        { key: 'reviews', title: '待回复评价', metric: 'unrepliedReviews' },
      ]
    : [
        {
          key: 'applications',
          title: '待审核店铺',
          status: '待审核',
          metric: 'pendingApplications',
        },
        { key: 'product-audit', title: '待审核商品', status: '待审核', metric: 'pendingProducts' },
        { key: 'aftersales', title: '售后仲裁', metric: 'pendingAftersales' },
        { key: 'reviews', title: '评价审核', status: '待审核', metric: 'unrepliedReviews' },
      ],
)

const recentOrders = computed(() => dashboard.value?.recentOrders ?? [])
const recentApplications = computed(() => dashboard.value?.recentApplications ?? [])
const generatedAt = computed(() => dashboard.value?.generatedAt)
const recentTitle = computed(() => (role.value === 'merchant' ? '最近订单' : '最近入驻申请'))
const recentPath = computed(() =>
  adminPath(role.value, role.value === 'merchant' ? 'orders' : 'applications'),
)

function dashboardError(errorValue: unknown) {
  if (!(errorValue instanceof ApiError))
    return { message: errorMessage(errorValue), details: [] as string[] }
  const details = (errorValue.details.fieldErrors || []).map(
    (item) => `${item.field}：${item.message}`,
  )
  return { message: errorValue.message, details }
}

async function load() {
  loading.value = true
  error.value = ''
  errorDetails.value = []
  permissionDenied.value = false
  dashboard.value = null
  try {
    dashboard.value = await dashboardApi.dashboard(role.value)
  } catch (reason) {
    const result = dashboardError(reason)
    error.value = result.message
    errorDetails.value = result.details
    permissionDenied.value = reason instanceof ApiError && reason.status === 403
  } finally {
    loading.value = false
  }
}

function count(value: CountField) {
  return dashboard.value?.[value] ?? '—'
}
function hasPending(value: CountField) {
  const result = dashboard.value?.[value]
  return !error.value && !loading.value && typeof result === 'number' && result > 0
}
function orderAmount(value: number | null) {
  return value === null ? '—' : money(value)
}
function applicationStatus(value: string) {
  return (
    (
      { DRAFT: '草稿', SUBMITTED: '待审核', APPROVED: '已通过', REJECTED: '已驳回' } as Record<
        string,
        string
      >
    )[value] || value
  )
}

onMounted(load)
</script>

<template>
  <div class="admin-page-heading">
    <h1>工作台</h1>
    <p v-if="generatedAt" class="dashboard-updated">数据更新时间：{{ displayTime(generatedAt) }}</p>
  </div>
  <section class="work-queues" aria-label="工作队列">
    <RouterLink
      v-for="item in queues"
      :key="item.metric"
      :to="{
        path: adminPath(role, item.key),
        query: item.status ? { status: item.status } : undefined,
      }"
      :class="{ 'has-pending': hasPending(item.metric) }"
    >
      <h2>{{ item.title }}</h2>
      <ArrowRight class="queue-arrow" aria-hidden="true" />
      <strong>{{ loading ? '—' : count(item.metric) }}</strong>
    </RouterLink>
  </section>
  <PageState
    v-if="loading"
    title="正在加载工作台"
    message="正在读取当前账号有权限查看的工作台数据。"
  />
  <PageState
    v-else-if="error"
    :title="permissionDenied ? '权限不足' : '工作台数据暂时无法加载'"
    :message="error"
    error
    :retryable="!permissionDenied"
    @retry="load"
  >
    <ul v-if="errorDetails.length" class="dashboard-errors">
      <li v-for="detail in errorDetails" :key="detail">{{ detail }}</li>
    </ul>
  </PageState>
  <template v-else-if="dashboard">
    <section class="admin-surface">
      <div class="surface-heading">
        <h2>{{ recentTitle }}</h2>
        <RouterLink :to="recentPath">查看全部</RouterLink>
      </div>
      <div v-if="role === 'merchant'" class="table-scroll">
        <table class="data-table">
          <thead>
            <tr>
              <th>订单号</th>
              <th>店铺</th>
              <th>实付</th>
              <th>状态</th>
              <th>创建时间</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="order in recentOrders" :key="order.orderId">
              <td>
                <RouterLink :to="adminPath(role, `orders/${order.orderId}`)">{{
                  order.orderId
                }}</RouterLink>
              </td>
              <td>{{ order.shopName }}</td>
              <td>{{ orderAmount(order.actualTotal) }}</td>
              <td><StatusBadge :value="orderStatus(order.status)" /></td>
              <td>{{ displayTime(order.createTime) }}</td>
            </tr>
          </tbody>
        </table>
        <p v-if="!recentOrders.length" class="table-empty">暂无最近订单</p>
      </div>
      <div v-else class="table-scroll">
        <table class="data-table">
          <thead>
            <tr>
              <th>申请店铺</th>
              <th>负责人</th>
              <th>申请状态</th>
              <th>提交时间</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="application in recentApplications" :key="application.applicationId">
              <td>
                <RouterLink :to="adminPath(role, `applications/${application.applicationId}`)">{{
                  application.shopName
                }}</RouterLink>
              </td>
              <td>{{ application.contactName }}</td>
              <td><StatusBadge :value="applicationStatus(application.status)" /></td>
              <td>{{ displayTime(application.submittedAt) }}</td>
            </tr>
          </tbody>
        </table>
        <p v-if="!recentApplications.length" class="table-empty">暂无最近入驻申请</p>
      </div>
    </section>
    <section class="admin-surface">
      <h2>常用操作</h2>
      <div class="quick-actions">
        <RouterLink
          v-for="item in resources.filter((resource) => resource.create).slice(0, 6)"
          :key="item.key"
          :to="adminPath(role, item.key)"
          class="button"
        >
          {{ item.title }}
        </RouterLink>
      </div>
    </section>
  </template>
</template>
