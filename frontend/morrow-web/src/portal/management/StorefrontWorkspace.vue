<script setup lang="ts">
import { computed, ref, watch, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { formatChinaTime } from '../merchant/format'
import { request, errorMessage, operationState } from '../../api/client'
import { adminRole, adminPath, siteStorageKey } from '../../lib/site'
import { uploadFile, fileApi } from '../../api/files'
import { useManagementPage } from './useManagementPage'
import { useSession } from '../../stores/session'
import ManagedProductPicker from './ManagedProductPicker.vue'
import ProductImage from '../../components/ProductImage.vue'
import { shopApi, type Category } from '../../api/shop'
import './management.scss'
type Row = {
  imgUrl?: string
  imgId?: string
  sectionId?: string
  title: string
  subtitle?: string
  client: string
  seq: number
  version: number
  status: string
  startsAt: string
  endsAt: string
  type?: string
  categoryId?: string
  keyword?: string
  spuIds?: string[]
  limit?: number
  fileId?: string
  position?: string
  linkType?: string
  linkValue?: string
}
const route = useRoute(),
  router = useRouter(),
  account = useSession()
const role = adminRole(route)
const resource = computed(() => (route.query.tab === 'sections' ? 'sections' : 'banners'))
const base = computed(
  () => `/mall4cloud_multishop/${role === 'merchant' ? 'm' : 'p'}/storefront/${resource.value}`,
)
const page = useManagementPage(role, 'storefront:read', async (_session, ctx) =>
  request<{ list: Row[] }>('GET', base.value, { expectedSession: ctx.token, signal: ctx.signal }),
)
const draft = ref<Row>(),
  busy = ref(false),
  notice = ref(''),
  ids = ref(''),
  uncertain = ref(false),
  readBack = ref(false),
  imageStatus = ref('')
const categories = ref<Category[]>([]),
  catalogError = ref(''),
  names = ref<Record<string, string>>({}),
  imageUrl = ref(''),
  clientFilter = ref('WEB')
const selectedIds = computed(() => ids.value.split(/[,，\s]+/).filter(Boolean))
const placements: Record<string, string> = {
  HERO: '主轮播',
  SIDE_A: '右侧上方',
  SIDE_B: '右侧下方',
  FLOOR: '楼层横幅',
  SPU_LIST: '指定商品',
  CATEGORY: '分类推荐',
  KEYWORD: '关键词推荐',
}
const publication: Record<string, string> = {
  PUBLISHED: '已发布',
  DRAFT: '草稿',
  DISABLED: '已停用',
  EXPIRED: '已过期',
}
function scheduleLabel(row: Row) {
  if (row.status === 'PUBLISHED') {
    if (Date.parse(row.endsAt) < Date.now()) return '已过期'
    if (Date.parse(row.startsAt) > Date.now()) return '待展示'
  }
  return publication[row.status] || row.status
}
const visibleRows = computed(
  () => page.data.value?.list.filter((row) => row.client === clientFilter.value) || [],
)
const scopeShop = computed(() =>
  role === 'merchant' ? page.permissionSession.value?.tenantId : '0',
)
let catalogController: AbortController | undefined
async function loadCategories() {
  const snapshot = page.capture()
  catalogError.value = ''
  try {
    const result = await shopApi.categories()
    if (page.isCurrent(snapshot)) categories.value = result
  } catch (reason) {
    if (page.isCurrent(snapshot)) catalogError.value = errorMessage(reason)
  }
}
function selectProduct(value: { spuId: string; name: string; image: string }) {
  if (!draft.value) return
  names.value[value.spuId] = value.name
  if (resource.value === 'sections') {
    if (selectedIds.value.includes(value.spuId)) return
    if (selectedIds.value.length >= 10) {
      notice.value = '最多选择10件商品。'
      return
    }
    ids.value = [...selectedIds.value, value.spuId].join(',')
  } else draft.value.linkValue = value.spuId
}
function moveProduct(index: number, step: number) {
  const result = [...selectedIds.value],
    other = index + step
  if (other < 0 || other >= result.length) return
  ;[result[index], result[other]] = [result[other]!, result[index]!]
  ids.value = result.join(',')
}
function removeProduct(id: string) {
  ids.value = selectedIds.value.filter((value) => value !== id).join(',')
}
watch(draft, async (row) => {
  catalogController?.abort()
  names.value = {}
  imageUrl.value = row?.imgUrl || ''
  if (!row) return
  void loadCategories()
  const snapshot = page.capture(),
    current = new AbortController()
  catalogController = current
  const values =
    resource.value === 'sections'
      ? selectedIds.value
      : row.linkType === 'SPU' && row.linkValue
        ? [row.linkValue]
        : []
  await Promise.allSettled(
    values.slice(0, 10).map(async (id) => {
      const product = await shopApi.product(id, current.signal)
      if (!current.signal.aborted && page.isCurrent(snapshot))
        names.value = { ...names.value, [id]: product.name }
    }),
  )
})
onUnmounted(() => catalogController?.abort())
const marker = () => siteStorageKey(`storefront.${account.sessionId}.${resource.value}`)
watch(
  () => [account.sessionId, resource.value],
  () => {
    draft.value = undefined
    notice.value = ''
    uncertain.value = Boolean(sessionStorage.getItem(marker()))
    readBack.value = false
    imageStatus.value = ''
    catalogController?.abort()
  },
  { immediate: true },
)
watch(page.data, (rows) => {
  if (rows && uncertain.value) readBack.value = true
})
const local = (text: string) => {
  const date = new Date(text)
  return Number.isFinite(date.getTime())
    ? new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16)
    : ''
}
function edit(row?: Row) {
  if (uncertain.value || busy.value) return
  imageStatus.value = ''
  draft.value = row
    ? { ...row, startsAt: local(row.startsAt), endsAt: local(row.endsAt) }
    : {
        title: '',
        client: clientFilter.value,
        seq: 0,
        version: 0,
        status: 'DRAFT',
        startsAt: '',
        endsAt: '',
        type: 'SPU_LIST',
        limit: 5,
        position: 'HERO',
        linkType: 'SPU',
      }
  ids.value = row?.spuIds?.join(',') || ''
}
async function upload(event: Event) {
  const input = event.target as HTMLInputElement,
    file = input.files?.[0]
  input.value = ''
  if (!file || busy.value || !draft.value) return
  const snapshot = page.capture()
  busy.value = true
  try {
    const uploaded = await uploadFile(file, 'SHOP_BANNER', 'storefront-banner')
    if (page.isCurrent(snapshot)) {
      draft.value!.fileId = uploaded.fileId
      imageStatus.value = uploaded.status
      imageUrl.value = uploaded.url || ''
    }
  } catch (reason) {
    if (page.isCurrent(snapshot)) notice.value = errorMessage(reason)
  } finally {
    busy.value = false
  }
}
async function mutate(method: 'POST' | 'PUT', path: string, data: object) {
  if (busy.value || uncertain.value) return
  const snapshot = page.capture(),
    key = marker()
  try {
    if (!(await page.authorize('storefront:write', snapshot))) return
  } catch (reason) {
    notice.value = errorMessage(reason)
    return
  }
  busy.value = true
  notice.value = ''
  sessionStorage.setItem(key, 'pending')
  try {
    await request(method, path, { expectedSession: snapshot.token, data })
    if (page.isCurrent(snapshot)) {
      sessionStorage.removeItem(key)
      draft.value = undefined
      await page.load()
    }
  } catch (reason) {
    if (page.isCurrent(snapshot)) {
      if (operationState(reason) !== 'REJECTED') {
        uncertain.value = true
        readBack.value = false
      } else sessionStorage.removeItem(key)
      notice.value = errorMessage(reason)
    }
  } finally {
    busy.value = false
  }
}
async function save() {
  const row = draft.value
  if (!row) return
  if (resource.value === 'sections' && row.type === 'SPU_LIST' && !selectedIds.value.length) {
    notice.value = '请先选择商品。'
    return
  }
  if (resource.value === 'banners' && row.linkType && !row.linkValue) {
    notice.value = '请选择跳转目标。'
    return
  }
  if (
    resource.value === 'banners' &&
    (!row.fileId || (imageStatus.value && imageStatus.value !== 'READY'))
  ) {
    notice.value = '请先上传并校验图片。'
    return
  }
  let startsAt: string, endsAt: string
  try {
    startsAt = new Date(row.startsAt).toISOString()
    endsAt = new Date(row.endsAt).toISOString()
    if (endsAt <= startsAt) throw new Error()
  } catch {
    notice.value = '请填写有效排期，结束时间须晚于开始时间。'
    return
  }
  const common = { title: row.title, client: row.client, seq: row.seq, startsAt, endsAt }
  const id = row.imgId || row.sectionId
  let data: object
  if (resource.value === 'sections') {
    data = {
      ...common,
      type: row.type,
      subtitle: row.subtitle || '',
      limit: row.limit,
      ...(row.type === 'SPU_LIST'
        ? { spuIds: ids.value.split(/[,，\s]+/).filter(Boolean) }
        : row.type === 'CATEGORY'
          ? { categoryId: row.categoryId }
          : { keyword: row.keyword }),
      ...(id ? { sectionId: id, version: row.version } : {}),
    }
  } else
    data = {
      ...common,
      fileId: row.fileId,
      position: row.position,
      linkType: row.linkType || null,
      linkValue: row.linkType ? row.linkValue : null,
      ...(id ? { imgId: id, version: row.version } : {}),
    }
  await mutate(id ? 'PUT' : 'POST', base.value, data)
}
async function refreshImage() {
  if (!draft.value?.fileId) return
  const snapshot = page.capture()
  try {
    const result = await fileApi.get(draft.value.fileId)
    if (page.isCurrent(snapshot)) {
      imageStatus.value = result.status
      imageUrl.value = result.url || imageUrl.value
    }
  } catch (reason) {
    notice.value = errorMessage(reason)
  }
}
function acknowledge() {
  if (!readBack.value || page.loading.value || page.error.value) return
  sessionStorage.removeItem(marker())
  uncertain.value = false
}
function action(row: Row, verb: string) {
  if (verb === 'delete' && !window.confirm(`删除“${row.title}”？`)) return
  void mutate('POST', `${base.value}/${row.imgId || row.sectionId}/${verb}`, {
    version: row.version,
  })
}
</script>
<template>
  <section class="managed-page">
    <header class="managed-heading">
      <h1>首页运营</h1>
      <nav aria-label="内容类型">
        <button
          :aria-pressed="resource === 'banners'"
          class="button"
          @click="router.push({ path: adminPath(role, 'banners'), query: { tab: 'banners' } })"
        >
          Banner</button
        ><button
          class="button"
          :aria-pressed="resource === 'sections'"
          @click="router.push({ path: adminPath(role, 'banners'), query: { tab: 'sections' } })"
        >
          首页楼层
        </button>
      </nav>
      <button class="button" :disabled="busy" @click="page.load">读取最新配置</button
      ><button
        v-if="page.can('storefront:write')"
        class="button primary"
        :disabled="busy || uncertain"
        @click="edit()"
      >
        新建
      </button>
    </header>
    <label class="managed-field"
      >当前端别<select v-model="clientFilter" :disabled="busy">
        <option>WEB</option>
        <option>MINI</option>
      </select></label
    >
    <p v-if="notice" role="status">{{ notice }}</p>
    <div v-if="uncertain" class="managed-panel">
      <p>上次操作结果待确认，请读取最新记录后核对。</p>
      <button class="button" @click="page.load">重新读取</button
      ><button
        class="button"
        :disabled="!readBack || page.loading.value || !!page.error.value"
        @click="acknowledge"
      >
        已核对
      </button>
    </div>
    <p v-if="page.error.value" role="alert">{{ page.error.value }}</p>
    <p v-if="page.loading.value">正在读取…</p>
    <form v-if="draft" class="managed-panel" @submit.prevent="save">
      <fieldset :disabled="busy || uncertain || !page.can('storefront:write')">
        <label>标题<input v-model="draft.title" maxlength="100" required /></label
        ><label
          >端别<select v-model="draft.client">
            <option>WEB</option>
            <option>MINI</option>
          </select></label
        ><label
          >排序<input v-model.number="draft.seq" type="number" min="0" max="9999" required /></label
        ><label>开始时间<input v-model="draft.startsAt" type="datetime-local" required /></label
        ><label>结束时间<input v-model="draft.endsAt" type="datetime-local" required /></label>
        <template v-if="resource === 'sections'"
          ><label
            >内容类型<select v-model="draft.type">
              <option value="SPU_LIST">人工选品</option>
              <option value="CATEGORY">分类</option>
              <option value="KEYWORD">关键词</option>
            </select></label
          ><label>副标题<input v-model="draft.subtitle" maxlength="200" /></label>
          <div v-if="draft.type === 'SPU_LIST'">
            <ManagedProductPicker
              :shop-id="scopeShop"
              :disabled="busy || uncertain"
              @select="selectProduct"
            />
            <ol class="selected-products">
              <li v-for="(id, index) in selectedIds" :key="id">
                <span>{{ names[id] || id }}</span><button
                  type="button"
                  :disabled="!index || busy"
                  @click="moveProduct(index, -1)"
                >
                  上移</button
                ><button
                  type="button"
                  :disabled="index === selectedIds.length - 1 || busy"
                  @click="moveProduct(index, 1)"
                >
                  下移</button
                ><button type="button" :disabled="busy" @click="removeProduct(id)">移除</button>
              </li>
            </ol>
          </div>
          <label v-else-if="draft.type === 'CATEGORY'"
            >分类<select v-model="draft.categoryId" required>
              <option value="">选择分类</option>
              <option
                v-for="category in categories"
                :key="category.categoryId"
                :value="category.categoryId"
              >
                {{ '　'.repeat(category.level || 0) + category.name }}
              </option>
            </select></label
          ><label v-else>关键词<input v-model="draft.keyword" maxlength="100" required /></label
          ><label
            >商品数<input
              v-model.number="draft.limit"
              type="number"
              min="1"
              max="10"
              required /></label
        ></template>
        <template v-else
          ><label
            >图片<input type="file" accept="image/*" :disabled="busy" @change="upload"
          /></label>
          <p v-if="draft.fileId">
            已选择图片 {{ draft.fileId }} {{ imageStatus }}
            <button class="button" type="button" @click="refreshImage">查询校验状态</button>
          </p>
          <label
            >位置<select v-model="draft.position">
              <option>HERO</option>
              <option>SIDE_A</option>
              <option>SIDE_B</option>
              <option>FLOOR</option>
            </select></label
          ><label
            >跳转<select v-model="draft.linkType">
              <option value="">无跳转</option>
              <option value="SPU">商品</option>
              <option value="CATEGORY">分类</option>
              <option value="URL">允许的 HTTPS 地址</option>
            </select></label
          >
          <div v-if="draft.linkType === 'SPU'">
            <ManagedProductPicker
              :shop-id="scopeShop"
              :disabled="busy || uncertain"
              @select="selectProduct"
            />
            <p v-if="draft.linkValue">已选择：{{ names[draft.linkValue] || draft.linkValue }}</p>
          </div>
          <label v-else-if="draft.linkType === 'CATEGORY'"
            >分类<select v-model="draft.linkValue" required>
              <option value="">选择分类</option>
              <option
                v-for="category in categories"
                :key="category.categoryId"
                :value="category.categoryId"
              >
                {{ '　'.repeat(category.level || 0) + category.name }}
              </option>
            </select></label
          ><label v-else-if="draft.linkType === 'URL'"
            >HTTPS 地址<input v-model="draft.linkValue" type="url" required /></label
          ><ProductImage v-if="imageUrl" :src="imageUrl" alt="Banner预览" class="banner-preview"
        /></template>
        <p v-if="catalogError" role="alert">
          {{ catalogError }}
          <button type="button" class="text-button" @click="loadCategories">重读分类</button>
        </p>
        <button
          class="button primary"
          :disabled="busy || uncertain || !page.can('storefront:write')"
        >
          保存草稿</button
        ><button class="button" type="button" @click="draft = undefined">取消</button>
      </fieldset>
    </form>
    <p v-if="!page.loading.value && !page.error.value && !visibleRows.length" class="managed-panel">
      当前端别还没有配置。
    </p>
    <div class="managed-panel">
      <article class="desk-placement" v-for="row in visibleRows" :key="row.imgId || row.sectionId">
        <ProductImage v-if="row.imgUrl" :src="row.imgUrl" alt="" class="banner-preview" />
        <div>
          <h2>{{ row.title }}</h2>
          <p>
            {{ row.startsAt ? formatChinaTime(row.startsAt) : '未设开始时间' }} 至
            {{ row.endsAt ? formatChinaTime(row.endsAt) : '未设结束时间' }}
          </p>
          <p>
            {{ placements[row.position || row.type || ''] || row.type || '推荐' }} · 顺序
            {{ row.seq }} · {{ scheduleLabel(row) }}
            <span v-if="row.spuIds?.length"> · {{ row.spuIds.length }} 件商品</span>
          </p>
        </div>
        <div v-if="page.can('storefront:write')">
          <button class="button" :disabled="busy || uncertain" @click="edit(row)">编辑</button
          ><button class="button" :disabled="busy || uncertain" @click="action(row, 'publish')">
            发布</button
          ><button class="button" :disabled="busy || uncertain" @click="action(row, 'disable')">
            停用</button
          ><button class="button" :disabled="busy || uncertain" @click="action(row, 'delete')">
            删除
          </button>
        </div>
      </article>
    </div>
  </section>
</template>
<style scoped>
form {
  display: grid;
  gap: 16px;
}
form > fieldset {
  display: grid;
  gap: 16px;
  border: 0;
  padding: 0;
  min-width: 0;
}
label {
  display: grid;
  gap: 6px;
}
article {
  padding: 20px 0;
  border-bottom: 1px solid var(--line);
}
nav {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.banner-preview {
  width: min(100%, 320px);
  max-height: 160px;
  overflow: hidden;
}
.selected-products {
  padding-left: 20px;
}
.selected-products li {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
  margin: 10px 0;
}
.selected-products span {
  flex: 1;
  min-width: 120px;
}
.desk-placement {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 16px;
}
.desk-placement > div:first-of-type:not(.product-image),
.desk-placement > div:has(h2) {
  flex: 1;
  min-width: min(245px, 100%);
}
.desk-placement h2 {
  margin: 0 0 6px;
  font-size: 17px;
}
.desk-placement p {
  margin: 4px 0;
  color: #566479;
  font-size: 13px;
}
.desk-placement > div:has(button) {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-left: auto;
}
.banner-preview {
  aspect-ratio: 2.25;
  width: min(100%, 240px);
  background: #f8f9fb;
  border-radius: 9px;
}
.banner-preview :deep(img) {
  width: 100%;
  height: 100%;
  object-fit: contain;
}
</style>
