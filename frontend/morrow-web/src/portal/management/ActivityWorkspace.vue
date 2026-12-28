<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { request, errorMessage, operationState } from '../../api/client'
import { adminRole, siteStorageKey } from '../../lib/site'
import { useRoute, useRouter } from 'vue-router'
import { money, toCents } from '../../lib/money'
import { uploadFile, fileApi, type FileInfo } from '../../api/files'
import { validPublicId } from '../../api/public-commerce'
import { useManagementPage } from './useManagementPage'
import { sendConsumerIntent } from '../../live/useConsumerProjection'
import ManagedProductPicker from './ManagedProductPicker.vue'
import './management.scss'
import { useSession } from '../../stores/session'

type Sku = { skuId: string; activityPriceFee: number; activityStock: number; perUserLimit: number }
type Activity = {
  activityId: string
  name: string
  bannerFileId: string
  startsAt: string
  endsAt: string
  status: string
  version: number
  skus: Sku[]
}
const route = useRoute(),
  router = useRouter(),
  account = useSession()
const role = adminRole(route)
const pageNum = computed(() =>
  Math.min(500, Math.max(1, Math.trunc(Number(route.query.pageNum) || 1))),
)
const keyword = computed(() =>
  typeof route.query.keyword === 'string' ? route.query.keyword.trim().slice(0, 100) : '',
)
const search = ref(keyword.value)
watch(keyword, (value) => (search.value = value))
const base =
  role === 'merchant' ? '/mall4cloud_multishop/m/activities' : '/mall4cloud_multishop/p/activities'
const prefix = role === 'merchant' ? 'm-act' : 'p-act'
const page = useManagementPage(role, prefix + ':read', async (_session, ctx) =>
  request<{ list: Activity[]; pages: number; total: number }>('GET', base + '/page', {
    expectedSession: ctx.token,
    signal: ctx.signal,
    params: { pageNum: pageNum.value, pageSize: 20, keyword: keyword.value || undefined },
  }),
)
const { data, loading, error } = page
const form = ref<{
  name: string
  startsAt: string
  endsAt: string
  skus: { skuId: string; price: string; stock: number; limit: number }[]
}>()
const selected = ref<Activity>()
const skuNames = ref<Record<string, string>>({})
function chooseSku(value: { skuId?: string; name: string }) {
  if (!form.value || !value.skuId) return
  if (form.value.skus.length >= 100 && !form.value.skus.some((row) => !row.skuId)) {
    notice.value = '最多选择100个规格。'
    return
  }
  if (form.value.skus.some((row) => row.skuId === value.skuId)) {
    notice.value = '该规格已选择。'
    return
  }
  skuNames.value[value.skuId] = value.name
  const empty = form.value.skus.find((row) => !row.skuId)
  if (empty) empty.skuId = value.skuId
  else form.value.skus.push({ skuId: value.skuId, price: '', stock: 0, limit: 1 })
}
const image = ref<FileInfo>()
const busy = ref(false)
const notice = ref('')
const unresolved = ref(false),
  readBack = ref(false)
const deleteTarget = ref<Activity>()
const marker = () => siteStorageKey(`manage.activity.${role}.${account.sessionId}`)
watch(
  () => [account.sessionId, route.fullPath],
  () => {
    form.value = undefined
    selected.value = undefined
    image.value = undefined
    busy.value = false
    notice.value = ''
    unresolved.value = Boolean(sessionStorage.getItem(marker()))
    readBack.value = false
  },
  { immediate: true },
)
watch(data, (value) => {
  if (value && unresolved.value) readBack.value = true
  if (!value || unresolved.value) return
  if (route.params.id === 'new') edit()
  else if (typeof route.params.id === 'string' && validPublicId(route.params.id))
    void detail(route.params.id)
})
async function detail(activityId: string) {
  const snapshot = page.capture()
  try {
    const item = await request<Activity>('GET', base, {
      expectedSession: snapshot.token,
      params: { activityId },
    })
    if (page.isCurrent(snapshot)) {
      if (item.activityId !== activityId) throw new Error('活动记录不一致。')
      edit(item)
    }
  } catch (e) {
    if (page.isCurrent(snapshot)) notice.value = errorMessage(e)
  }
}
function acknowledge() {
  if (!readBack.value || loading.value || error.value) return
  sessionStorage.removeItem(marker())
  unresolved.value = false
}
function go(value: number) {
  void router.push({
    path: '/activities',
    query: { pageNum: value, keyword: keyword.value || undefined },
  })
}
function submitSearch() {
  void router.push({
    path: '/activities',
    query: { pageNum: 1, keyword: search.value.trim() || undefined },
  })
}
function clearSearch() {
  search.value = ''
  submitSearch()
}
const canSave = computed(() => page.can(prefix + ':write'))
function edit(item?: Activity) {
  if (unresolved.value) return
  selected.value = item
  image.value = undefined
  const date = (text: string) => {
    const d = new Date(text)
    return Number.isFinite(d.getTime())
      ? new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 16)
      : ''
  }
  form.value = item
    ? {
        name: item.name,
        startsAt: date(item.startsAt),
        endsAt: date(item.endsAt),
        skus: item.skus.map((s) => ({
          skuId: s.skuId,
          price: (s.activityPriceFee / 100).toFixed(2),
          stock: s.activityStock,
          limit: s.perUserLimit,
        })),
      }
    : { name: '', startsAt: '', endsAt: '', skus: [{ skuId: '', price: '', stock: 0, limit: 1 }] }
}
async function upload(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || busy.value) return
  busy.value = true
  const snapshot = page.capture()
  try {
    const value = await uploadFile(file, 'SHOP_BANNER', 'activity')
    if (page.isCurrent(snapshot)) image.value = value
  } catch (e) {
    if (page.isCurrent(snapshot)) notice.value = errorMessage(e)
  } finally {
    if (page.isCurrent(snapshot)) busy.value = false
  }
}
async function refreshImage() {
  if (!image.value) return
  const snapshot = page.capture()
  try {
    const value = await fileApi.get(image.value.fileId)
    if (page.isCurrent(snapshot)) image.value = value
  } catch (e) {
    if (page.isCurrent(snapshot)) notice.value = errorMessage(e)
  }
}
async function save() {
  if (!form.value || busy.value || unresolved.value) return
  busy.value = true
  notice.value = ''
  const snapshot = page.capture()
  let sent = false
  const key = marker()
  try {
    if (!(await page.authorize(prefix + ':write', snapshot))) return
    const bannerFileId = image.value?.fileId || selected.value?.bannerFileId
    if (!bannerFileId || (image.value && image.value.status !== 'READY'))
      throw new Error('请上传并校验活动图片。')
    const draft = form.value
    if (new Date(draft.endsAt).getTime() <= new Date(draft.startsAt).getTime())
      throw new Error('结束时间须晚于开始时间。')
    if (!draft.name.trim() || draft.name.trim().length > 100 || !draft.skus.length)
      throw new Error('请填写活动名称并添加规格。')
    const skus = draft.skus.map((s) => {
      const price = toCents(s.price)
      if (
        !validPublicId(s.skuId) ||
        price === undefined ||
        !Number.isSafeInteger(s.stock) ||
        s.stock < 0 ||
        !Number.isSafeInteger(s.limit) ||
        s.limit < 1 ||
        s.limit > 999
      )
        throw new Error('请核对规格编号、价格、库存与限购数量。')
      return {
        skuId: s.skuId,
        activityPriceFee: price,
        activityStock: s.stock,
        perUserLimit: s.limit,
      }
    })
    if (new Set(skus.map((s) => s.skuId)).size !== skus.length)
      throw new Error('规格编号不能重复。')
    if (
      selected.value &&
      (!Number.isSafeInteger(selected.value.version) || selected.value.version < 1)
    )
      throw new Error('活动版本无效，请重新读取。')
    sessionStorage.setItem(key, 'save')
    sent = true
    await request(selected.value ? 'PUT' : 'POST', base, {
      expectedSession: snapshot.token,
      data: {
        name: draft.name,
        bannerFileId,
        startsAt: new Date(draft.startsAt).toISOString(),
        endsAt: new Date(draft.endsAt).toISOString(),
        skus,
        ...(selected.value
          ? { activityId: selected.value.activityId, version: selected.value.version }
          : {}),
      },
    })
    if (page.isCurrent(snapshot)) {
      sessionStorage.removeItem(key)
      form.value = undefined
      await page.load()
    }
  } catch (e) {
    if (page.isCurrent(snapshot)) {
      if (sent && operationState(e) !== 'REJECTED') {
        unresolved.value = true
        readBack.value = false
      } else if (sent) sessionStorage.removeItem(key)
      notice.value = errorMessage(e)
    }
  } finally {
    if (page.isCurrent(snapshot)) busy.value = false
  }
}
async function action(item: Activity, verb: 'publish' | 'disable') {
  if (busy.value || unresolved.value) return
  busy.value = true
  notice.value = ''
  const snapshot = page.capture()
  try {
    if (!(await page.authorize('promotion:' + verb, snapshot))) return
    const body =
      verb === 'disable'
        ? { version: item.version, reason: '管理人员停止活动' }
        : { version: item.version }
    await sendConsumerIntent(`${role}.activity.${item.activityId}.${verb}`, body, (data, key) =>
      request('POST', base + '/' + item.activityId + '/' + verb, {
        expectedSession: snapshot.token,
        data,
        headers: { 'Idempotency-Key': key },
      }),
    )
    if (page.isCurrent(snapshot)) await page.load()
  } catch (e) {
    if (page.isCurrent(snapshot)) notice.value = errorMessage(e)
  } finally {
    if (page.isCurrent(snapshot)) busy.value = false
  }
}
async function removeActivity() {
  const item = deleteTarget.value
  if (!item || busy.value || unresolved.value) return
  const snapshot = page.capture(),
    key = marker()
  let sent = false
  busy.value = true
  notice.value = ''
  try {
    if (!(await page.authorize(prefix + ':delete', snapshot))) return
    if (!Number.isSafeInteger(item.version) || item.version < 1)
      throw new Error('活动版本无效，请重新读取。')
    sessionStorage.setItem(key, 'delete')
    sent = true
    await request('DELETE', base, {
      expectedSession: snapshot.token,
      params: { activityId: item.activityId, version: item.version },
    })
    if (page.isCurrent(snapshot)) {
      sessionStorage.removeItem(key)
      deleteTarget.value = undefined
      await page.load()
    }
  } catch (e) {
    if (page.isCurrent(snapshot)) {
      if (sent && operationState(e) !== 'REJECTED') {
        unresolved.value = true
        readBack.value = false
      } else if (sent) sessionStorage.removeItem(key)
      notice.value = errorMessage(e)
    }
  } finally {
    if (page.isCurrent(snapshot)) busy.value = false
  }
}
</script>
<template>
  <section class="managed-page">
    <header class="managed-heading">
      <h1>活动管理</h1>
      <button class="button primary" v-if="canSave" :disabled="busy || unresolved" @click="edit()">
        新建活动
      </button>
    </header>
    <form class="managed-filters" role="search" @submit.prevent="submitSearch">
      <label class="managed-field">搜索活动<input v-model="search" maxlength="100" /></label>
      <button class="button" type="submit">查询</button>
      <button class="text-button" type="button" @click="clearSearch">清除</button>
    </form>
    <div v-if="unresolved" class="managed-panel">
      <p>上次保存结果待确认。</p>
      <button class="button" @click="page.load">读取最新活动</button
      ><button
        class="button"
        :disabled="!readBack || loading || Boolean(error)"
        @click="acknowledge"
      >
        已核对结果
      </button>
    </div>
    <p v-if="notice" role="alert" class="managed-error">{{ notice }}</p>
    <p v-if="loading" role="status">正在读取活动…</p>
    <p v-else-if="error" role="alert">
      {{ error }} <button class="text-button" @click="page.load">重试</button>
    </p>
    <p v-else-if="data && data.list.length === 0" role="status">
      <template v-if="keyword">没有找到与“{{ keyword }}”匹配的活动。</template>
      <template v-else>{{ canSave ? '暂无活动，您可以创建活动草稿。' : '暂无活动。' }}</template>
    </p>
    <article v-for="item in data?.list" :key="item.activityId" class="managed-panel">
      <h2>{{ item.name }}</h2>
      <p>{{ item.status }}</p>
      <p v-for="sku in item.skus" :key="sku.skuId">
        规格 {{ sku.skuId }} · {{ money(sku.activityPriceFee) }} · 库存 {{ sku.activityStock }}
      </p>
      <button class="button" v-if="canSave && item.status === 'DRAFT'" @click="edit(item)">
        编辑
      </button>
      <button
        class="button"
        v-if="page.can(prefix + ':delete') && item.status === 'DRAFT'"
        :disabled="busy || unresolved"
        @click="deleteTarget = item"
      >
        删除
      </button>
      <button
        class="button primary"
        v-if="page.can('promotion:publish') && item.status === 'DRAFT'"
        :disabled="busy || unresolved"
        @click="action(item, 'publish')"
      >
        发布
      </button>
      <button
        class="button"
        v-if="page.can('promotion:disable') && ['ACTIVE', 'SCHEDULED'].includes(item.status)"
        :disabled="busy || unresolved"
        @click="action(item, 'disable')"
      >
        停止活动
      </button>
    </article>
    <nav v-if="data && data.pages > 1" class="managed-actions" aria-label="活动分页">
      <button class="button" :disabled="pageNum <= 1" @click="go(pageNum - 1)">上一页</button
      ><span>{{ pageNum }} / {{ data.pages }}</span
      ><button class="button" :disabled="pageNum >= data.pages" @click="go(pageNum + 1)">
        下一页
      </button>
    </nav>
    <div v-if="deleteTarget" class="managed-panel" role="alert">
      <p>确认删除活动「{{ deleteTarget.name }}」？</p>
      <button class="button" :disabled="busy || unresolved" @click="removeActivity">确认删除</button
      ><button class="text-button" :disabled="busy" @click="deleteTarget = undefined">保留</button>
    </div>
    <form v-if="form" class="managed-panel" @submit.prevent="save">
      <fieldset :disabled="busy || unresolved">
        <label class="managed-field"
          >活动名称<input v-model="form.name" required maxlength="100"
        /></label>
        <label class="managed-field"
          >开始时间<input v-model="form.startsAt" type="datetime-local" required
        /></label>
        <label class="managed-field"
          >结束时间<input v-model="form.endsAt" type="datetime-local" required
        /></label>
        <label class="managed-field"
          >活动图片<input type="file" accept="image/jpeg,image/png,image/webp" @change="upload"
        /></label>
        <p v-if="image">
          {{ image.status }}
          <button type="button" class="text-button" @click="refreshImage">刷新图片状态</button>
        </p>
        <ManagedProductPicker
          :shop-id="role === 'merchant' ? page.permissionSession.value?.tenantId : '0'"
          sku
          :disabled="busy || unresolved"
          @select="chooseSku"
        />
        <div v-for="(sku, index) in form.skus" :key="index" class="managed-filters">
          <label class="managed-field"
            >商品规格<input :value="skuNames[sku.skuId] || sku.skuId" readonly required /><small>{{
              sku.skuId
            }}</small></label
          ><label class="managed-field"
            >活动价格（元）<input v-model="sku.price" inputmode="decimal" required
          /></label>
          <label class="managed-field"
            >活动库存<input v-model.number="sku.stock" type="number" min="0" required /></label
          ><label class="managed-field"
            >每人限购<input v-model.number="sku.limit" type="number" min="1" max="999" required
          /></label>
          <button
            type="button"
            class="text-button"
            v-if="form.skus.length > 1"
            @click="form.skus.splice(index, 1)"
          >
            移除
          </button>
        </div>
        <button
          type="button"
          class="button"
          @click="form.skus.push({ skuId: '', price: '', stock: 0, limit: 1 })"
        >
          添加规格
        </button>
        <button type="submit" class="button primary">保存草稿</button
        ><button type="button" class="button" @click="form = undefined">取消</button>
      </fieldset>
    </form>
  </section>
</template>
