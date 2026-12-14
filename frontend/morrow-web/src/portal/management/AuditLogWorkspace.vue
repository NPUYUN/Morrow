<script setup lang="ts">
import { ref } from 'vue'
import { request } from '../../api/client'
import { adminRole } from '../../lib/site'
import { displayTime } from '../../lib/trade'
import { useRoute, useRouter } from 'vue-router'
import { useManagementPage } from './useManagementPage'
import { pageQuery } from './format'
import { asRows, type Row } from '../platform/resources'
import './management.scss'
const route = useRoute(),
  router = useRouter(),
  role = adminRole(route),
  resourceId = ref('')
const page = useManagementPage(role, 'audit:read', async (_, context) => {
  const query = pageQuery(route.query)
  const result = await request<{ list: unknown; pages: number; total: number }>(
    'GET',
    role === 'merchant'
      ? '/mall4cloud_multishop/m/audit-logs/page'
      : '/mall4cloud_platform/p/audit-logs/page',
    {
      expectedSession: context.token,
      signal: context.signal,
      params: {
        pageNum: query.pageNum,
        pageSize: query.pageSize,
        ...(route.query.resourceId ? { resourceId: String(route.query.resourceId) } : {}),
      },
    },
  )
  return {
    list: asRows(result.list),
    pages: result.pages,
    total: result.total,
    pageNum: query.pageNum,
  }
})
const columns = [
  ['createdAt', '时间'],
  ['actorId', '操作人'],
  ['action', '动作'],
  ['resourceType', '资源'],
  ['resourceId', '资源编号'],
  ['result', '结果'],
  ['reason', '说明'],
] as const
const value = (row: Row, key: string) =>
  key === 'createdAt' ? displayTime(String(row[key])) : String(row[key] ?? '')
function search() {
  void router.replace({ query: { resourceId: resourceId.value.trim() || undefined, pageNum: '1' } })
}
function move(delta: number) {
  void router.replace({
    query: { ...route.query, pageNum: String((page.data.value?.pageNum || 1) + delta) },
  })
}
</script>
<template>
  <main class="managed-page">
    <h1>操作审计</h1>
    <form class="managed-toolbar" @submit.prevent="search">
      <label>资源编号<input v-model="resourceId" maxlength="128" /></label
      ><button class="button">查询</button
      ><button type="button" class="button" @click="page.load()">刷新</button>
    </form>
    <p v-if="page.loading.value" role="status">正在读取…</p>
    <p v-else-if="page.error.value" role="alert">{{ page.error.value }}</p>
    <template v-else-if="page.data.value"
      ><p v-if="!page.data.value.list.length">暂无符合条件的审计记录。</p>
      <div v-else class="managed-table-wrap">
        <table class="managed-table">
          <thead>
            <tr>
              <th v-for="column in columns" :key="column[0]">{{ column[1] }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in page.data.value.list" :key="String(row.auditId)">
              <td v-for="column in columns" :key="column[0]">{{ value(row, column[0]) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <nav class="managed-actions">
        <button class="button" :disabled="page.data.value.pageNum <= 1" @click="move(-1)">
          上一页</button
        ><span>{{ page.data.value.pageNum }} / {{ Math.max(1, page.data.value.pages) }}</span
        ><button
          class="button"
          :disabled="page.data.value.pageNum >= page.data.value.pages"
          @click="move(1)"
        >
          下一页
        </button>
      </nav></template
    >
  </main>
</template>
