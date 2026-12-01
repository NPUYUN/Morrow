<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { dashboardApi, portalApi, type Row } from './api'
import { prototypeMode } from '../lib/mode'
import { money } from '../lib/money'
import { displayTime, orderStatus } from '../lib/trade'
import { siteResources } from '@site/resources'
import { adminRole, adminPath } from '../lib/site'
import { ApiError, errorMessage } from '../api/client'
import PageState from '../components/PageState.vue'
import StatusBadge from '../components/StatusBadge.vue'
import { ArrowRight } from '@element-plus/icons-vue'
const route = useRoute(),
  rows = ref<Row[]>([]),
  error = ref(''),
  loading = ref(true)
const counts = ref<Record<string, number>>({})
const forbidden = ref(false),
  generatedAt = ref('')
const role = computed(() => adminRole(route))
const resources = computed(() => siteResources(role.value))
const shortcuts = computed(() =>
  role.value === 'merchant'
    ? ['orders', 'aftersales', 'products', 'inventory', 'reviews', 'coupons']
        .map((key) => resources.value.find((r) => r.key === key)!)
        .filter(Boolean)
    : resources.value.filter((r) => r.create).slice(0, 6),
)
const queues = computed(() =>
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
async function load() {
  loading.value = true
  error.value = ''
  forbidden.value = false
  generatedAt.value = ''
  try {
    if (!prototypeMode) {
      const dashboard = await dashboardApi.dashboard(role.value)
      generatedAt.value = dashboard.generatedAt
      counts.value = Object.fromEntries(
        Object.entries(dashboard).filter(
          (entry): entry is [string, number] => typeof entry[1] === 'number',
        ),
      )
      rows.value =
        role.value === 'merchant'
          ? dashboard.recentOrders.map((order) => ({
              id: order.orderId,
              name: order.orderId,
              customer: '—',
              shopName: order.shopName,
              displayAmount: money(order.actualTotal),
              createTime: order.createTime,
              status: orderStatus(order.status),
            }))
          : dashboard.recentApplications.map((application) => ({
              id: application.applicationId,
              name: application.shopName,
              owner: application.contactName,
              status: application.status,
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
    counts.value = dashboard as Record<string, number>
    rows.value = result.list
  } catch (e) {
    forbidden.value = e instanceof ApiError && e.status === 403
    error.value =
      (e instanceof ApiError
        ? e.details.fieldErrors?.find((field) => field.field === 'dataSources')?.message
        : undefined) || errorMessage(e)
  } finally {
    loading.value = false
  }
}
onMounted(load)
</script>
<template>
  <div class="admin-page-heading">
    <h1>工作台</h1>
    <time v-if="generatedAt" :datetime="generatedAt" class="muted"
      >更新于 {{ displayTime(generatedAt) }}</time
    >
  </div>
  <section class="work-queues">
    <RouterLink
      v-for="[key, title, status, metric] in queues"
      :key="key"
      :to="{ path: adminPath(role, key), query: status ? { status } : undefined }"
      :class="{ 'has-pending': !error && !loading && counts[metric] > 0 }"
      ><h2>{{ title }}</h2>
      <ArrowRight class="queue-arrow" aria-hidden="true" />
      <strong>{{ loading || error ? '—' : (counts[metric] ?? '—') }}</strong>
    </RouterLink>
  </section>
  <section class="admin-surface" :class="{ 'merchant-home': role === 'merchant' }">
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
            <th>{{ role === 'merchant' ? (prototypeMode ? '收件人' : '店铺') : '负责人' }}</th>
            <th v-if="role === 'merchant'">金额（元）</th>
            <th v-if="role === 'merchant'">创建时间</th>
            <th>状态</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in rows" :key="row.id">
            <td data-label="订单号">
              <RouterLink
                v-if="!prototypeMode"
                :to="
                  adminPath(role, (role === 'merchant' ? 'orders' : 'applications') + '/' + row.id)
                "
                >{{ row.name }}</RouterLink><template v-else>{{ row.name }}</template>
            </td>
            <td :data-label="!prototypeMode && role === 'merchant' ? '店铺' : '收件人'">
              {{ !prototypeMode && role === 'merchant' ? row.shopName : row.customer || row.owner }}
            </td>
            <td v-if="role === 'merchant'" data-label="金额（元）">
              {{ row.displayAmount ?? Number(row.total).toFixed(2) }}
            </td>
            <td v-if="role === 'merchant'" data-label="创建时间">
              {{
                row.createTime
                  ? new Date(String(row.createTime)).toLocaleString('zh-CN', {
                      timeZone: 'Asia/Shanghai',
                    })
                  : '—'
              }}
            </td>
            <td data-label="状态">
              <StatusBadge :value="row.status" />
            </td>
            <td>
              <RouterLink
                :to="
                  adminPath(role, (role === 'merchant' ? 'orders' : 'applications') + '/' + row.id)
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
  <section class="admin-surface" :class="{ 'merchant-home': role === 'merchant' }">
    <h2>常用操作</h2>
    <div class="quick-actions">
      <RouterLink
        v-for="item in shortcuts"
        :key="item.key"
        :to="adminPath(role, item.key)"
        class="button"
        >{{ item.title }}</RouterLink
      >
    </div>
  </section>
</template>
