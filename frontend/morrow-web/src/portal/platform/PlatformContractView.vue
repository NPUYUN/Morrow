<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError, request } from '../../api/client'
import { money } from '../../lib/money'
import { useManagementPage } from '../management/useManagementPage'
import { aftersaleLabel, pageQuery } from '../management/format'
import { asId, asRows, stringValue, validId, type Row } from './resources'
import { allowedSetting, platformQueues, type ColumnStyle } from './contract-resources'
import '../management/management.scss'
import MemberPointsForm from './MemberPointsForm.vue'
import MemberBalanceForm from './MemberBalanceForm.vue'
import PlatformDecisionForm from './PlatformDecisionForm.vue'

const route = useRoute()
const router = useRouter()
const resource = String(route.meta.resource)
const config = platformQueues[resource]!
const base = '/' + resource
const filter = ref('')
const selectedId = computed(() => (typeof route.params.id === 'string' ? route.params.id : ''))
const page = useManagementPage('platform', config.permission, async (_, context) => {
  const options = { expectedSession: context.token, signal: context.signal }
  const id = selectedId.value
  try {
    if (id && config.detail && config.idKey) {
      if (!validId(id)) throw new Error('记录编号无效。')
      const { path, idParam } = config.detail
      const detail = await request<Row>('GET', idParam ? path : path + '/' + id, {
        ...options,
        ...(idParam ? { params: { [idParam]: id } } : {}),
      })
      if (!detail || detail[config.idKey] !== id) throw new Error('当前记录未返回，请重新读取。')
      return { detail, list: [], pages: 0, pageNum: 1 }
    }

    const query = pageQuery(route.query)
    const queryStatus = stringValue(route.query.status)
    const params = {
      ...query,
      ...(config.filters?.some(([value]) => value === queryStatus) ? { status: queryStatus } : {}),
      ...(config.scope ? { sysType: config.scope } : {}),
      ...(config.path.includes('/coupons') || config.path.includes('/activities')
        ? { scope: 'PLATFORM' }
        : {}),
    }
    const result = await request<{ list: unknown; pages: number } | unknown[]>('GET', config.path, {
      ...options,
      ...(config.plainList ? {} : { params }),
    })
    let list = asRows(
      Array.isArray(result) && config.plainList
        ? result
        : !Array.isArray(result)
          ? result?.list
          : undefined,
    )
    if (config.scope) list = list.filter((row) => row.sysType === config.scope)
    if (resource === 'settings') list = list.filter((row) => allowedSetting(row.key))
    if (resource === 'coupons' || resource === 'activities')
      list = list.filter((row) => row.scope === 'PLATFORM')
    const pages = Array.isArray(result) ? 0 : result.pages
    if (!Number.isSafeInteger(pages) || pages < 0) throw new Error('分页数据暂不可读。')
    return { detail: null, list, pages, pageNum: query.pageNum }
  } catch (failure) {
    if (failure instanceof ApiError && failure.status === 404)
      throw new Error(config.title + '的数据服务尚未开放。')
    throw failure
  }
})
const { data, loading, error } = page

watch(
  () => route.fullPath,
  () => {
    filter.value = stringValue(route.query.status)
  },
  { immediate: true },
)

function go(pageNum = 1) {
  void router.push({
    path: base,
    query: { status: filter.value || undefined, pageNum: pageNum === 1 ? undefined : pageNum },
  })
}

function show(value: unknown, format?: ColumnStyle) {
  if (typeof value === 'boolean') return value ? '是' : '否'
  if (Array.isArray(value) && value.every((v) => typeof v === 'string' || typeof v === 'number'))
    return value.join('、') || '—'
  if (format === 'money')
    return typeof value === 'number' && Number.isSafeInteger(value) ? money(value) : '—'
  if (format === 'date') {
    const date = typeof value === 'string' ? new Date(value) : null
    return date && Number.isFinite(date.getTime())
      ? date.toLocaleString('zh-CN', { hour12: false, timeZone: 'Asia/Shanghai' })
      : '—'
  }
  const text = stringValue(value)
  if (format === 'status') {
    if (resource === 'aftersales') return aftersaleLabel(text)
    return (
      (
        {
          '0': '停用',
          '1': '启用',
          DRAFT: '草稿',
          SUBMITTED: '待审核',
          APPROVED: '已通过',
          REJECTED: '已驳回',
          SCHEDULED: '已排期',
          ACTIVE: '进行中',
          ENDED: '已结束',
          DISABLED: '已停用',
          UP: '运行中',
          DOWN: '异常',
          DEGRADED: '降级',
          UNKNOWN: '待确认',
        } as Record<string, string>
      )[text] || '待确认'
    )
  }
  return text || '—'
}
function detailRows(key: string): Row[] {
  const value = data.value?.detail?.[key]
  return Array.isArray(value)
    ? value.filter(
        (row): row is Row => Boolean(row) && typeof row === 'object' && !Array.isArray(row),
      )
    : []
}
async function qualification(file: unknown) {
  const context = page.capture()
  try {
    if (!(await page.authorize('application:read', context))) return
    const result = await request<{ url: string }>(
      'GET',
      `/mall4cloud_multishop/p/shop_applications/${selectedId.value}/qualifications/${asId(file)}`,
      { expectedSession: context.token },
    )
    if (page.isCurrent(context) && fileLink(result.url))
      window.open(result.url, '_blank', 'noopener,noreferrer')
  } catch (error) {
    if (page.isCurrent(context))
      qualificationError.value = error instanceof Error ? error.message : '资质链接读取失败。'
  }
}
const qualificationError = ref('')
function fileLink(value: unknown) {
  if (typeof value !== 'string') return ''
  try {
    const url = new URL(value)
    return ['https:', 'http:'].includes(url.protocol) && !url.username && !url.password
      ? url.href
      : ''
  } catch {
    return ''
  }
}
</script>

<template>
  <section class="managed-page">
    <header class="managed-heading">
      <h1>{{ config.title }}</h1>
      <RouterLink v-if="selectedId" :to="{ path: base, query: route.query }" class="button"
        >返回列表</RouterLink
      >
      <button
        v-else-if="config.plainList"
        type="button"
        class="button"
        :disabled="loading"
        @click="page.load"
      >
        刷新
      </button>
    </header>
    <section class="managed-panel" :aria-busy="loading">
      <form v-if="!selectedId && config.filters" class="managed-filters" @submit.prevent="go()">
        <label class="managed-field"
          >状态
          <select v-model="filter">
            <option value="">全部</option>
            <option v-for="[value, label] in config.filters" :key="value" :value="value">
              {{ label }}
            </option>
          </select>
        </label>
        <button class="button primary" type="submit">查询</button>
      </form>
      <p v-if="loading" role="status">正在读取记录…</p>
      <div v-else-if="error">
        <p class="managed-error" role="alert">{{ error }}</p>
        <button class="button" type="button" @click="page.load">重试</button>
      </div>
      <template v-else-if="data?.detail && config.detail">
        <dl class="managed-meta">
          <div v-for="[key, label, format] in config.detail.columns" :key="key">
            <dt>{{ label }}</dt>
            <dd>{{ show(data.detail[key], format) }}</dd>
          </div>
        </dl>
        <template v-if="resource === 'aftersales'">
          <section
            v-for="[key, label] in [
              ['evidence', '申请凭证'],
              ['inspectionEvidence', '验货凭证'],
            ]"
            :key="key"
          >
            <h2>{{ label }}</h2>
            <p v-if="!detailRows(key!).length">暂无凭证。</p>
            <ul v-else>
              <li v-for="file in detailRows(key!)" :key="stringValue(file.fileId)">
                <a
                  v-if="file.status === 'READY' && fileLink(file.url)"
                  :href="fileLink(file.url)"
                  target="_blank"
                  rel="noopener noreferrer"
                  >查看凭证 {{ file.fileId }}</a
                ><span v-else
                  >凭证 {{ file.fileId }} ·
                  {{ file.status === 'READY' ? '链接待刷新' : '尚未就绪' }}</span
                >
              </li>
            </ul>
          </section>
          <h2>处理记录</h2>
          <ol>
            <li v-for="(event, index) in detailRows('timeline')" :key="index">
              <time>{{ show(event.time, 'date') }}</time> {{ event.title }} {{ event.content }}
            </li>
          </ol>
        </template>
        <section v-if="resource === 'applications'">
          <h2>申请资质</h2>
          <button
            v-for="file in (data.detail.qualificationFileIds as string[]) || []"
            :key="file"
            type="button"
            class="button"
            @click="qualification(file)"
          >
            查看资质 {{ file }}
          </button>
          <p v-if="qualificationError" role="alert">{{ qualificationError }}</p>
        </section>
        <MemberPointsForm
          v-if="resource === 'members' && page.can('points:adjust')"
          :user-id="selectedId"
          :points="
            data.detail.points as {
              availablePoints: number
              reservedPoints: number
              ledgerBalance: number
              version: number
            }
          "
          :token="page.capture().token"
          :authorize="() => page.authorize('points:adjust', page.capture())"
          @refresh="page.load"
        />
        <MemberBalanceForm
          v-if="resource === 'members' && page.can('balance:read')"
          :user-id="selectedId"
          :token="page.capture().token"
          :can-credit="page.can('balance:test-credit')"
          :authorize="(permission) => page.authorize(permission, page.capture())"
        />
        <PlatformDecisionForm
          v-if="['applications', 'aftersales', 'members'].includes(resource)"
          :resource="resource as 'applications' | 'aftersales' | 'members'"
          :record="data.detail"
          :token="page.capture().token"
          :blocked="loading"
          :authorize="(permission) => page.authorize(permission, page.capture())"
          @refresh="page.load"
        />
      </template>
      <template v-else-if="data">
        <p v-if="!data.list.length" role="status">没有符合条件的记录。</p>
        <div v-else class="managed-table">
          <table>
            <thead>
              <tr>
                <th v-for="[key, label] in config.columns" :key="key" scope="col">{{ label }}</th>
                <th v-if="config.detail" scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="(row, index) in data.list"
                :key="asId(row[config.idKey || '']) || show(row.service || row.key) + index"
              >
                <td v-for="[key, , format] in config.columns" :key="key">
                  {{ show(row[key], format) }}
                </td>
                <td v-if="config.detail && config.idKey">
                  <RouterLink
                    v-if="validId(row[config.idKey])"
                    :to="{ path: base + '/' + asId(row[config.idKey]), query: route.query }"
                  >
                    查看
                  </RouterLink>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <nav v-if="data.pages > 1" class="managed-pagination" aria-label="记录分页">
          <button
            v-if="data.pageNum > 1"
            type="button"
            class="button"
            @click="go(data.pageNum - 1)"
          >
            上一页
          </button>
          <span>第 {{ data.pageNum }} 页，共 {{ data.pages }} 页</span>
          <button
            v-if="data.pageNum < data.pages"
            type="button"
            class="button"
            @click="go(data.pageNum + 1)"
          >
            下一页
          </button>
        </nav>
      </template>
    </section>
  </section>
</template>
