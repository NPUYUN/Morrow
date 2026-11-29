<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElDialog, ElMessageBox } from 'element-plus'
import 'element-plus/es/components/dialog/style/css'
import 'element-plus/es/components/message-box/style/css'
import { merchantResources, platformResources, permissions, type Field } from './schema'
import { portalApi, type Row } from './api'
import { errorMessage } from '../api/client'
import PageState from '../components/PageState.vue'
const route = useRoute(),
  router = useRouter()
const role = computed(() => (route.path.startsWith('/platform') ? 'platform' : 'merchant'))
const schema = computed(() =>
  (role.value === 'merchant' ? merchantResources : platformResources).find(
    (item) => item.key === String(route.params.resource),
  ),
)
const rows = ref<Row[]>([]),
  total = ref(0),
  page = ref(1),
  keyword = ref(''),
  status = ref(''),
  loading = ref(true),
  error = ref(''),
  actionError = ref(''),
  saving = ref(false),
  notice = ref('')
const dialog = ref(false),
  selected = ref<Row | null>(null),
  mode = ref<'edit' | 'detail' | 'action'>('edit'),
  form = ref<Record<string, any>>({})
const actionTitle = computed(() =>
  mode.value === 'detail'
    ? '查看详情'
    : mode.value === 'action'
      ? schema.value?.action || '处理'
      : selected.value
        ? '编辑' + schema.value?.title
        : schema.value?.create || '新增',
)
function searchRows() {
  page.value = 1
  load()
}
function reset() {
  keyword.value = ''
  status.value = ''
  searchRows()
}
function paginate(delta: number) {
  page.value += delta
  load()
}
async function load() {
  if (!schema.value) return
  loading.value = true
  error.value = ''
  try {
    const result = await portalApi.list(schema.value.api, {
      keyword: keyword.value,
      status: status.value,
      pageNum: page.value,
      pageSize: 10,
    })
    rows.value = result.list
    total.value = result.total
    if (route.params.id) {
      const row = rows.value.find((row) => row.id === String(route.params.id))
      if (row) show(row, 'detail')
    }
  } catch (e) {
    error.value = errorMessage(e)
  } finally {
    loading.value = false
  }
}
function show(row: Row | null, kind: 'edit' | 'detail' | 'action') {
  selected.value = row
  mode.value = kind
  form.value = row
    ? JSON.parse(JSON.stringify(row))
    : Object.fromEntries(
        schema.value!.fields.map((field) => [
          field.key,
          field.type === 'permissions'
            ? []
            : field.type === 'select'
              ? field.options?.[0] || ''
              : field.type === 'number'
                ? 0
                : '',
        ]),
      )
  if (kind === 'action') {
    form.value.reason = ''
    form.value.decision = ''
    form.value.carrier = ''
  }
  actionError.value = ''
  dialog.value = true
}
function create() {
  if (schema.value?.key === 'products' && role.value === 'merchant') {
    router.push('/merchant/products/new')
    return
  }
  show(null, 'edit')
}
async function save() {
  if (!schema.value || saving.value) return
  if (
    mode.value === 'action' &&
    ['审核', '下架', '处理'].includes(schema.value.action || '') &&
    form.value.decision === '已驳回' &&
    !String(form.value.reason || '').trim()
  ) {
    actionError.value = '请填写驳回原因。'
    return
  }
  saving.value = true
  actionError.value = ''
  try {
    if (mode.value === 'action')
      await portalApi.action(schema.value.api, selected.value!.id, schema.value.action!, form.value)
    else await portalApi.save(schema.value.api, form.value, Boolean(selected.value))
    dialog.value = false
    notice.value = '已保存'
    await load()
  } catch (e) {
    actionError.value = errorMessage(e)
  } finally {
    saving.value = false
  }
}
async function remove(row: Row) {
  try {
    await ElMessageBox.confirm(`删除“${row.name}”？`, '删除记录', {
      confirmButtonText: '删除',
      cancelButtonText: '保留',
    })
    await portalApi.remove(schema.value!.api, row.id)
    await load()
    notice.value = '已删除'
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') notice.value = errorMessage(e)
  }
}
function upload(event: Event, field: Field) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (file) {
    if (file.size > 10 * 1024 * 1024) {
      actionError.value = '图片不能超过 10MB。'
      return
    }
    form.value[field.key] = URL.createObjectURL(file)
  }
}
function format(value: unknown) {
  return Array.isArray(value)
    ? value.join('、')
    : value === undefined || value === ''
      ? '—'
      : String(value)
}
watch(
  () => route.fullPath,
  () => {
    keyword.value = String(route.query.keyword || '')
    status.value = String(route.query.status || '')
    page.value = 1
    load()
  },
  { immediate: true },
)
</script>
<template>
  <template v-if="schema"
    ><div class="admin-page-heading">
      <h1>{{ schema.title }}</h1>
      <button v-if="schema.create" class="button primary" @click="create">
        {{ schema.create }}
      </button>
    </div>
    <p v-if="notice" class="inline-notice" role="status">
      {{ notice }}<button @click="notice = ''">关闭</button>
    </p>
    <section class="admin-surface">
      <form class="admin-filter" @submit.prevent="searchRows">
        <label>关键词<input v-model="keyword" placeholder="名称、编号或账号" /></label
        ><label
          >状态<select v-model="status">
            <option value="">全部</option>
            <option
              v-for="item in schema.fields.find((field) => field.key === 'status')?.options || [
                '启用',
                '停用',
              ]"
              :key="item"
            >
              {{ item }}
            </option>
          </select></label
        ><button class="button primary">查询</button
        ><button type="button" class="button" @click="reset">重置</button>
      </form>
      <p v-if="loading" class="table-empty" role="status">正在加载…</p>
      <PageState v-else-if="error" title="列表暂时无法加载" :message="error" error @retry="load" />
      <div v-else class="table-scroll">
        <table class="data-table">
          <thead>
            <tr>
              <th v-for="key in schema.columns" :key="key">
                {{ schema.fields.find((field) => field.key === key)?.label }}
              </th>
              <th>更新时间</th>
              <th class="operation-column">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in rows" :key="row.id">
              <td v-for="key in schema.columns" :key="key">
                <span
                  v-if="key === 'status'"
                  class="status-pill"
                  :class="{ muted: ['停用', '已关闭', '已驳回'].includes(String(row[key])) }"
                  >{{ format(row[key]) }}</span><span v-else>{{ format(row[key]) }}</span>
              </td>
              <td class="muted">{{ row.updated || '—' }}</td>
              <td class="row-actions">
                <button @click="show(row, 'detail')">查看</button
                ><button
                  v-if="schema.create"
                  @click="
                    schema.key === 'products' && role === 'merchant'
                      ? router.push(`/merchant/products/${row.id}/edit`)
                      : show(row, 'edit')
                  "
                >
                  编辑</button
                ><button v-if="schema.action" @click="show(row, 'action')">
                  {{ schema.action }}</button
                ><button v-if="schema.create && schema.key !== 'settings'" @click="remove(row)">
                  删除
                </button>
              </td>
            </tr>
          </tbody>
        </table>
        <div v-if="!rows.length" class="table-empty">
          <h2>暂无相关记录</h2>
          <p>调整查询条件，或创建第一条记录。</p>
        </div>
      </div>
      <div class="table-pagination">
        <span>共 {{ total }} 条</span
        ><button class="button" :disabled="page <= 1" @click="paginate(-1)">上一页</button
        ><span>{{ page }} / {{ Math.max(1, Math.ceil(total / 10)) }}</span
        ><button class="button" :disabled="page * 10 >= total" @click="paginate(1)">下一页</button>
      </div>
    </section>
    <ElDialog v-model="dialog" :title="actionTitle" width="680px" :close-on-click-modal="!saving"
      ><form class="resource-form" @submit.prevent="save">
        <template v-if="mode === 'action'"
          ><dl class="detail-list">
            <div v-for="field in schema.fields.slice(0, 4)" :key="field.key">
              <dt>{{ field.label }}</dt>
              <dd>{{ format(selected?.[field.key]) }}</dd>
            </div>
          </dl>
          <template v-if="schema.action === '发货'"
            ><label
              >承运商<select v-model="form.carrier" required>
                <option value="">请选择</option>
                <option>顺丰速运</option>
                <option>圆通速递</option>
                <option>中通快递</option>
              </select></label
            ><label>物流单号<input v-model="form.tracking" required /></label></template
          ><template v-else-if="schema.action === '审核' || schema.action === '处理'"
            ><label
              >审核结果<select v-model="form.decision" required>
                <option value="">请选择</option>
                <option>已通过</option>
                <option>已驳回</option>
              </select></label
            ><label
              >处理意见<textarea
                v-model="form.reason"
                :required="form.decision === '已驳回'"
                rows="4"
              /></label></template
          ><label v-else-if="schema.action === '回复'"
            >回复内容<textarea v-model="form.reply" required rows="4" /></label
          ><label v-else>操作说明<textarea v-model="form.reason" rows="3" /></label></template
        ><template v-else
          ><label
            v-for="field in schema.fields"
            :key="field.key"
            :class="{ wide: field.type === 'textarea' || field.type === 'permissions' }"
            ><span>{{ field.label }}</span
            ><select
              v-if="field.type === 'select'"
              v-model="form[field.key]"
              :disabled="mode === 'detail'"
            >
              <option v-for="option in field.options" :key="option">{{ option }}</option></select
            ><textarea
              v-else-if="field.type === 'textarea'"
              v-model="form[field.key]"
              rows="4"
              :readonly="mode === 'detail'" />
            <div v-else-if="field.type === 'permissions'" class="permission-options">
              <label v-for="permission in permissions" :key="permission"
                ><input
                  v-model="form[field.key]"
                  type="checkbox"
                  :value="permission"
                  :disabled="mode === 'detail'"
                />{{ permission }}</label
              >
            </div>
            <div v-else-if="field.type === 'image'" class="upload-field">
              <img v-if="form[field.key]" :src="form[field.key]" alt="图片预览" /><input
                v-if="mode !== 'detail'"
                type="file"
                accept="image/png,image/jpeg,image/webp"
                @change="upload($event, field)"
              /><span v-else-if="!form[field.key]">暂无图片</span>
            </div>
            <input
              v-else
              v-model="form[field.key]"
              :type="
                field.type === 'number'
                  ? 'number'
                  : field.type === 'date'
                    ? 'date'
                    : field.type === 'password'
                      ? 'password'
                      : 'text'
              "
              :min="field.type === 'number' ? 0 : undefined"
              :step="field.type === 'number' ? 'any' : undefined"
              :required="field.key === 'name' || field.required"
              :readonly="mode === 'detail'"
              maxlength="100" /></label
        ></template>
        <p v-if="actionError" class="field-error wide" role="alert">{{ actionError }}</p>
        <footer class="dialog-actions wide">
          <button type="button" class="button" @click="dialog = false">
            {{ mode === 'detail' ? '关闭' : '取消' }}</button><button
            v-if="mode !== 'detail'"
            class="button primary"
            :disabled="saving"
          >
            {{ saving ? '正在保存…' : mode === 'action' ? '确认' + schema.action : '保存' }}
          </button>
        </footer>
      </form></ElDialog
    ></template
  ><PageState v-else title="页面不存在"
    ><RouterLink :to="`/${role}`" class="button">返回工作台</RouterLink></PageState
  >
</template>
