<script setup lang="ts">
import { vLoadingImage } from '../../lib/loadingImage'
import { computed, nextTick, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError, errorMessage, operationState, request } from '../../api/client'
import { recoverableUploads, refreshFileStatus, uploadFile, type FileStatus } from '../../api/files'
import SkuMemberPrices from './SkuMemberPrices.vue'
import PageState from '../../components/PageState.vue'
import { siteStorageKey } from '../../lib/site'
import { merchantApi } from './api'
import { productReviewLabel } from './format'
import {
  productEditorApi,
  productId,
  type ProductAttributeInput,
  type ProductAttributeOption,
  type ProductCategory,
  type ProductInput,
  type ProductSkuInput,
} from './product-editor-api'
import { useMerchantContext } from './useMerchantContext'
import '../management/management.scss'

type Product = Awaited<ReturnType<typeof productEditorApi.get>>
type Picture = { fileId: string; name: string; url: string | null; status: FileStatus }
type Variant = Omit<ProductSkuInput, 'priceFee' | 'marketPriceFee' | 'initialStock'> & {
  key: string
  price: string
  marketPrice: string
  stock: string
}

function dimensionInput(value: string | null | undefined) {
  if (value === undefined) return undefined
  const trimmed = value?.trim() || ''
  if (!trimmed) return null
  if (!/^(?:0|[1-9]\d{0,11})(?:\.\d{1,3})?$/.test(trimmed) || Number(trimmed) <= 0)
    throw new Error('SKU 重量和体积须为正数，最多保留三位小数。')
  return trimmed.replace(/(\.\d*?)0+$/, '$1').replace(/\.$/, '')
}
interface Editor {
  name: string
  sellingPoint: string
  categoryId: string
  shopCategoryId: string
  brandId: string
  originPlace: string
  launchDate: string
  mainImgFileId: string
  images: Picture[]
  detail: string
  attributes: ProductAttributeInput[]
  skus: Variant[]
  seq: number
  supportsSevenDay: boolean
}
type Pending = {
  kind: 'save' | 'review'
  name: string
  version: number | null
  data?: ProductInput
}

const route = useRoute()
const router = useRouter()
const context = useMerchantContext()
const id = computed(() => (typeof route.params.id === 'string' ? route.params.id : ''))
const mediaContext = computed(() => 'product-editor:' + (id.value || 'new'))
const draftKey = computed(() => siteStorageKey('merchantWrite.productDraft.' + (id.value || 'new')))
const pendingKey = computed(() =>
  siteStorageKey('merchantWrite.productPending.' + (id.value || 'new')),
)
const saved = ref<Product>()
const form = ref<Editor>(emptyForm())
const pending = ref<Pending>()
const previousDraft = ref<{ owner: string; version: number | null; form: Editor }>()
const detailInput = ref<HTMLTextAreaElement>()
const platformCategories = ref<ProductCategory[]>([])
const shopCategories = ref<ProductCategory[]>([])
const attributeOptions = ref<ProductAttributeOption[]>([])
const memberLevels = ref<{ memberLevelId: string; name: string }[]>([])
const brandOptions = ref<{ id: string; name: string }[]>([])
const loading = ref(true)
const saving = ref(false)
const uploading = ref(false)
const recoveringFiles = ref(false)
const ready = ref(false)
const loadError = ref('')
const optionError = ref('')
const error = ref('')
const notice = ref('')
const fieldErrors = ref<{ field: string; message: string }[]>([])
const baseline = ref('')
let loadVersion = 0
let optionVersion = 0

const canEdit = computed(
  () => context.can('product:write') && saved.value?.reviewStatus !== 'PENDING',
)
const dirty = computed(() => ready.value && JSON.stringify(form.value) !== baseline.value)
const canReview = computed(
  () =>
    Boolean(
      saved.value && ['DRAFT', 'REJECTED', 'LEGACY_UNVERIFIED'].includes(saved.value.reviewStatus),
    ) &&
    context.can('product:publish') &&
    !dirty.value &&
    !pending.value,
)
const saleAttributes = computed(() => form.value.attributes.filter((item) => item.saleAttribute))

function newVariant(properties = '-'): Variant {
  return {
    key: crypto.randomUUID(),
    skuName: '',
    properties,
    merchantCode: '',
    price: '',
    marketPrice: '',
    stock: '0',
    memberPrices: [],
  }
}
function emptyForm(): Editor {
  return {
    name: '',
    sellingPoint: '',
    categoryId: '',
    shopCategoryId: '',
    brandId: '',
    originPlace: '',
    launchDate: '',
    mainImgFileId: '',
    images: [],
    detail: '',
    attributes: [],
    skus: [newVariant()],
    seq: 0,
    supportsSevenDay: false,
  }
}
function yuan(fee: number) {
  return Number.isSafeInteger(fee) && fee >= 0
    ? `${Math.floor(fee / 100)}.${String(fee % 100).padStart(2, '0')}`
    : ''
}
function project(value: Product): Editor {
  const edit = value.editable
  return {
    name: edit.name,
    sellingPoint: edit.sellingPoint,
    categoryId: edit.categoryId,
    shopCategoryId: edit.shopCategoryId,
    brandId: edit.brandId || '',
    originPlace: edit.originPlace || '',
    launchDate: edit.launchDate || '',
    mainImgFileId: edit.mainImgFileId || '',
    detail: edit.detail,
    seq: edit.seq,
    supportsSevenDay: edit.supportsSevenDay,
    attributes: edit.spuAttrValues.map((row) => ({ ...row })),
    images: edit.imageFileIds.map((fileId, index) => ({
      fileId,
      name: '商品图片 ' + (index + 1),
      status: 'READY',
      url: value.images[index] || (fileId === edit.mainImgFileId ? value.mainImgUrl : null),
    })),
    skus: edit.skuList.map((sku) => ({
      ...sku,
      key: sku.skuId || crypto.randomUUID(),
      price: yuan(sku.priceFee),
      marketPrice: yuan(sku.marketPriceFee),
      stock: '0',
      memberPrices: sku.memberPrices || [],
    })),
  }
}
function readStorage<T>(key: string): T | undefined {
  try {
    return JSON.parse(sessionStorage.getItem(key) || 'null') || undefined
  } catch {
    return undefined
  }
}
function persist(key: string, value: unknown) {
  sessionStorage.setItem(key, JSON.stringify(value))
}
function setPending(value?: Pending) {
  if (value) persist(pendingKey.value, { owner: context.sessionId.value, value })
  else sessionStorage.removeItem(pendingKey.value)
  pending.value = value
}
function checkOwned(result: Product) {
  const tenant = context.permissionSession.value?.tenantId
  if (tenant && result.shopId !== tenant) throw new Error('该商品不属于当前店铺。')
  return result
}
function accept(result: Product) {
  saved.value = checkOwned(result)
  form.value = project(result)
  baseline.value = JSON.stringify(form.value)
}
function restoreDraft() {
  if (!previousDraft.value) return
  if (previousDraft.value.version !== (saved.value?.version || null)) {
    error.value = '服务器商品已更新，旧草稿无法直接恢复。'
    return
  }
  form.value = previousDraft.value.form
  previousDraft.value = undefined
  notice.value = '已恢复本机编辑内容。'
}
function discardDraft() {
  sessionStorage.removeItem(draftKey.value)
  previousDraft.value = undefined
}
watch(
  form,
  () => {
    if (!dirty.value || !context.sessionId.value) return
    try {
      persist(draftKey.value, {
        owner: context.sessionId.value,
        version: saved.value?.version || null,
        form: form.value,
      })
    } catch {
      error.value = '浏览器无法保存编辑内容，请保持此页面打开。'
    }
  },
  { deep: true, flush: 'sync' },
)

async function load() {
  const version = ++loadVersion
  const session = context.capture()
  const item = id.value
  if (!session.token) return
  ready.value = false
  loading.value = true
  loadError.value = ''
  optionError.value = ''
  error.value = ''
  previousDraft.value = readStorage(draftKey.value)
  if (previousDraft.value?.owner !== session.token) previousDraft.value = undefined
  const record = readStorage<{ owner: string; value: Pending }>(pendingKey.value)
  pending.value = record?.owner === session.token ? record.value : undefined
  const ctx = { sessionId: session.token }
  const current = () => version === loadVersion && context.isCurrent(session)
  try {
    if (item && !productId(item)) throw new Error('无效的商品编号。')
    const result = item ? await productEditorApi.get(item, ctx) : undefined
    if (!current()) return
    if (result) {
      if (result.spuId !== item) throw new Error('商品响应与当前页面不一致。')
      accept(result)
    } else {
      saved.value = undefined
      form.value = emptyForm()
      baseline.value = JSON.stringify(form.value)
    }
    ready.value = true
    try {
      const levels = await request<{ memberLevelId: string; name: string }[]>(
        'GET',
        '/mall4cloud_user/m/member-levels',
        { expectedSession: session.token },
      )
      if (current()) memberLevels.value = levels
    } catch (reason) {
      if (current()) optionError.value = '会员等级加载失败：' + errorMessage(reason)
    }
    const [platform, shop] = await Promise.allSettled([
      productEditorApi.categories('platform', ctx),
      productEditorApi.categories('shop', ctx),
    ])
    if (!current()) return
    platformCategories.value = platform.status === 'fulfilled' ? platform.value : []
    shopCategories.value = shop.status === 'fulfilled' ? shop.value : []
    if (platform.status === 'rejected' || shop.status === 'rejected')
      optionError.value = '部分分类未加载，请检查店铺分类和平台分类的读取权限。'
    const uploads = await recoverableUploads('PRODUCT', mediaContext.value)
    if (current())
      for (const file of uploads) {
        if (!form.value.images.some((image) => image.fileId === file.fileId))
          form.value.images.push({ ...file, url: null })
      }
  } catch (cause) {
    if (current()) loadError.value = errorMessage(cause)
  } finally {
    if (current()) loading.value = false
  }
}

watch([id, context.sessionId], load, { immediate: true })
watch(
  () => form.value.categoryId,
  async (categoryId) => {
    const session = context.capture()
    const version = ++optionVersion
    attributeOptions.value = []
    brandOptions.value = []
    if (!session.token || !categoryId) return
    const ctx = { sessionId: session.token }
    const [attributes, brands] = await Promise.allSettled([
      productEditorApi.attributes(categoryId, ctx),
      productEditorApi.brands(categoryId, ctx),
    ])
    if (version !== optionVersion || !context.isCurrent(session)) return
    if (attributes.status === 'fulfilled') attributeOptions.value = attributes.value
    if (brands.status === 'fulfilled') brandOptions.value = brands.value
  },
  { immediate: true },
)

function changePlatformCategory(event: Event) {
  form.value.categoryId = (event.target as HTMLSelectElement).value
  form.value.brandId = ''
  form.value.attributes = []
}
function addAttribute(event: Event) {
  const select = event.target as HTMLSelectElement
  const option = attributeOptions.value.find((item) => item.attrId === select.value)
  if (option && !form.value.attributes.some((item) => item.attrId === option.attrId))
    form.value.attributes.push({
      attrId: option.attrId,
      name: option.name,
      value: '',
      saleAttribute: false,
    })
  select.value = ''
}
function propertyValues(value: string) {
  return [
    ...new Set(
      value
        .split(/[,，\n]/)
        .map((part) => part.trim())
        .filter(Boolean),
    ),
  ]
}
function makeCombinations() {
  if (
    !saleAttributes.value.length ||
    saleAttributes.value.length > 2 ||
    saleAttributes.value.some(
      (item) =>
        /[:;]+/.test(item.name) ||
        !propertyValues(item.value).length ||
        propertyValues(item.value).some((value) => /[:;]+/.test(value)),
    )
  ) {
    error.value = '请选择一至两种销售属性，并用逗号分开规格值。'
    return
  }
  const next = saleAttributes.value.reduce<string[][]>(
    (existing, item) =>
      existing.flatMap((parts) =>
        propertyValues(item.value).map((value) => [...parts, item.name + ':' + value]),
      ),
    [[]],
  )
  const current = new Map(form.value.skus.map((sku) => [sku.properties, sku]))
  if (next.length > 500) {
    error.value = 'SKU 组合最多 500 个。'
    return
  }
  const keys = next.map((parts) => parts.join(';'))
  if (form.value.skus.some((sku) => sku.skuId && !keys.includes(sku.properties))) {
    error.value = '生成组合会移除已存在的 SKU。请保留对应规格，或先检查这些 SKU 的库存。'
    return
  }
  error.value = ''
  form.value.skus = keys.map(
    (properties) =>
      current.get(properties) || {
        ...newVariant(properties),
        skuName: properties
          .split(';')
          .map((value) => value.slice(value.indexOf(':') + 1))
          .join(' / '),
      },
  )
}
function wrapDetail(tag: 'strong' | 'p' | 'h3' | 'ul') {
  const input = detailInput.value
  if (!input) return
  const { selectionStart, selectionEnd } = input
  const selection = input.value.slice(selectionStart, selectionEnd)
  const content =
    tag === 'ul' && selection
      ? selection
          .split('\n')
          .map((line) => '<li>' + line + '</li>')
          .join('')
      : selection
  form.value.detail =
    input.value.slice(0, selectionStart) +
    '<' +
    tag +
    '>' +
    content +
    '</' +
    tag +
    '>' +
    input.value.slice(selectionEnd)
  void nextTick(() => {
    input.focus()
    input.setSelectionRange(
      selectionStart + tag.length + 2,
      selectionStart + tag.length + 2 + content.length,
    )
  })
}

async function addImages(event: Event) {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files || [])
  input.value = ''
  if (!files.length) return
  if (files.length + form.value.images.length > 9) {
    error.value = '图集最多 9 张。'
    return
  }
  const session = context.capture()
  const currentMedia = mediaContext.value
  uploading.value = true
  error.value = ''
  let failure = ''
  try {
    for (const file of files) {
      if (!context.isCurrent(session)) return
      try {
        const row = await uploadFile(file, 'PRODUCT', currentMedia)
        if (!context.isCurrent(session) || currentMedia !== mediaContext.value) return
        if (!form.value.images.some((image) => image.fileId === row.fileId))
          form.value.images.push({
            fileId: row.fileId,
            name: file.name,
            url: row.url,
            status: row.status,
          })
        if (!form.value.mainImgFileId && row.status === 'READY')
          form.value.mainImgFileId = row.fileId
      } catch (cause) {
        failure = errorMessage(cause)
      }
    }
    error.value = failure
  } finally {
    if (context.isCurrent(session)) uploading.value = false
  }
}
async function refreshImages() {
  const session = context.capture()
  recoveringFiles.value = true
  error.value = ''
  try {
    const unresolved = await recoverableUploads('PRODUCT', mediaContext.value)
    if (!context.isCurrent(session)) return
    for (const row of unresolved) {
      if (!form.value.images.some((picture) => picture.fileId === row.fileId))
        form.value.images.push({ ...row, url: null })
    }
    const targets = form.value.images.filter((picture) => picture.status !== 'READY')
    for (const picture of targets) {
      const latest = await refreshFileStatus(picture.fileId, session.token)
      if (!context.isCurrent(session)) return
      picture.status = latest.status
      picture.url = latest.url
      if (!form.value.mainImgFileId && latest.status === 'READY')
        form.value.mainImgFileId = latest.fileId
    }
  } catch (cause) {
    if (context.isCurrent(session)) error.value = errorMessage(cause)
  } finally {
    if (context.isCurrent(session)) recoveringFiles.value = false
  }
}
function removePicture(fileId: string) {
  form.value.images = form.value.images.filter((item) => item.fileId !== fileId)
  if (form.value.mainImgFileId === fileId)
    form.value.mainImgFileId =
      form.value.images.find((item) => item.status === 'READY')?.fileId || ''
  for (const sku of form.value.skus) if (sku.imgFileId === fileId) sku.imgFileId = undefined
}
function fee(field: string) {
  const [whole, decimal = ''] = field.split('.')
  if (!/^\d{1,11}(\.\d{1,2})?$/.test(field)) throw new Error('请填写有效的金额，最多两位小数。')
  const amount = Number(whole) * 100 + Number(decimal.padEnd(2, '0'))
  if (amount > 1_000_000_000_000) throw new Error('商品金额超出可用范围。')
  return amount
}
function createInput(): ProductInput {
  const draft = form.value
  if (!draft.name.trim() || !productId(draft.categoryId) || !productId(draft.shopCategoryId))
    throw new Error('请输入商品名并选择平台分类和店铺分类。')
  if (
    !draft.mainImgFileId ||
    !draft.images.length ||
    draft.images.length > 9 ||
    !draft.images.some((image) => image.fileId === draft.mainImgFileId) ||
    draft.images.some((image) => image.status !== 'READY')
  )
    throw new Error('请选择主图并等待所有图集图片审核通过。')
  if (draft.attributes.some((item) => !item.value.trim()) || saleAttributes.value.length > 2)
    throw new Error('请填写已选属性的值。每个商品最多两种销售属性。')
  if (!Number.isSafeInteger(draft.seq) || draft.seq < 0 || draft.seq > 999999)
    throw new Error('排序须为 0 至 999999 的整数。')
  const skuList = draft.skus.map((sku): ProductSkuInput => {
    if (!sku.skuName.trim() || !sku.merchantCode.trim() || !sku.properties.trim())
      throw new Error('请填写每个 SKU 的名称、商家编码和规格。')
    if (!sku.skuId && (!/^\d+$/.test(sku.stock) || Number(sku.stock) > 2147483647))
      throw new Error('初始库存须为非负整数。')
    if (saleAttributes.value.length) {
      const properties = sku.properties.split(';')
      if (
        properties.length !== saleAttributes.value.length ||
        !saleAttributes.value.every((item) =>
          propertyValues(item.value).some((value) => properties.includes(item.name + ':' + value)),
        )
      )
        throw new Error('SKU 规格须覆盖每一种销售属性。')
    }
    return {
      skuId: sku.skuId,
      skuName: sku.skuName.trim(),
      merchantCode: sku.merchantCode.trim(),
      properties: saleAttributes.value.length ? sku.properties.trim() : '-',
      imgFileId: sku.imgFileId || undefined,
      priceFee: fee(sku.price),
      marketPriceFee: fee(sku.marketPrice),
      initialStock: sku.skuId ? 0 : Number(sku.stock),
      weightKg: dimensionInput(sku.weightKg),
      volumeM3: dimensionInput(sku.volumeM3),
      memberPrices: sku.memberPrices || [],
    }
  })
  if (
    !skuList.length ||
    skuList.length > 500 ||
    new Set(skuList.map((sku) => sku.properties)).size !== skuList.length ||
    new Set(skuList.map((sku) => sku.merchantCode)).size !== skuList.length
  )
    throw new Error('SKU 的组合和商家编码必须唯一。')
  return {
    name: draft.name.trim(),
    sellingPoint: draft.sellingPoint.trim(),
    categoryId: draft.categoryId,
    shopCategoryId: draft.shopCategoryId,
    brandId: draft.brandId || null,
    originPlace: draft.originPlace?.trim() || null,
    launchDate: draft.launchDate || null,
    mainImgFileId: draft.mainImgFileId,
    imageFileIds: draft.images.map((image) => image.fileId),
    detail: draft.detail,
    spuAttrValues: draft.attributes.map((item) => ({ ...item, value: item.value.trim() })),
    skuList,
    seq: draft.seq,
    supportsSevenDay: draft.supportsSevenDay,
  }
}
function showError(cause: unknown) {
  error.value = errorMessage(cause)
  fieldErrors.value = cause instanceof ApiError ? cause.details.fieldErrors || [] : []
}
async function save(kind: 'save' | 'review') {
  if (
    saving.value ||
    pending.value ||
    uploading.value ||
    recoveringFiles.value ||
    (kind === 'save' ? !canEdit.value : !canReview.value)
  )
    return
  const session = context.capture()
  const ctx = { sessionId: session.token }
  const existing = saved.value
  error.value = ''
  notice.value = ''
  fieldErrors.value = []
  let data: ProductInput | undefined
  try {
    if (kind === 'save') data = createInput()
    setPending({ kind, name: form.value.name, version: existing?.version || null, data })
  } catch (cause) {
    showError(cause)
    return
  }
  saving.value = true
  try {
    const result =
      kind === 'save'
        ? await productEditorApi.save(
            data!,
            ctx,
            existing && { spuId: existing.spuId, version: existing.version },
          )
        : await productEditorApi.submitReview(existing!.spuId, existing!.version, ctx)
    if (!context.isCurrent(session)) return
    if (existing && result.spuId !== existing.spuId)
      throw new Error('商品保存响应与当前编号不一致。')
    accept(result)
    setPending()
    discardDraft()
    notice.value = kind === 'save' ? '已保存商品草稿。' : '商品已提交审核。'
    if (!existing)
      await router.replace({ path: `/products/${result.spuId}/edit`, query: { saved: '1' } })
  } catch (cause) {
    if (!context.isCurrent(session)) return
    if (operationState(cause) === 'REJECTED') setPending()
    showError(cause)
  } finally {
    if (context.isCurrent(session)) saving.value = false
  }
}
function matchesWrite(result: Product, expected: ProductInput) {
  const actual = result.editable
  const skuKey = (sku: ProductSkuInput) =>
    [
      sku.skuName,
      sku.properties,
      sku.priceFee,
      sku.marketPriceFee,
      sku.merchantCode,
      JSON.stringify(sku.memberPrices || []),
    ].join('\n')
  const skuKeys = (items: ProductSkuInput[]) => items.map(skuKey).sort()
  return (
    [
      'name',
      'sellingPoint',
      'categoryId',
      'shopCategoryId',
      'brandId',
      'mainImgFileId',
      'detail',
      'seq',
      'supportsSevenDay',
    ].every((key) => actual[key as keyof ProductInput] === expected[key as keyof ProductInput]) &&
    (expected.originPlace === undefined || actual.originPlace === expected.originPlace) &&
    (expected.launchDate === undefined || actual.launchDate === expected.launchDate) &&
    actual.imageFileIds.join(',') === expected.imageFileIds.join(',') &&
    JSON.stringify(skuKeys(actual.skuList)) === JSON.stringify(skuKeys(expected.skuList)) &&
    expected.skuList.every((requested) => {
      const saved = actual.skuList.find((sku) => sku.merchantCode === requested.merchantCode)
      return (
        saved &&
        (requested.weightKg === undefined || (saved.weightKg ?? null) === requested.weightKg) &&
        (requested.volumeM3 === undefined || (saved.volumeM3 ?? null) === requested.volumeM3)
      )
    })
  )
}
async function recoverWrite() {
  const original = pending.value
  const session = context.capture()
  const ctx = { sessionId: session.token }
  if (!original || saving.value || !session.token) return
  saving.value = true
  error.value = ''
  try {
    let item = id.value
    if (!item && original.data) {
      const first = await merchantApi.productPage(
        { pageNum: 1, pageSize: 20, name: original.name },
        ctx,
      )
      const matches = await Promise.all(
        first.list
          .filter((product) => product.name === original.name)
          .map((product) => productEditorApi.get(product.spuId, ctx)),
      )
      const confirmed = matches.filter((product) =>
        matchesWrite(checkOwned(product), original.data!),
      )
      if (confirmed.length !== 1)
        throw new Error('尚未查到唯一匹配的商品。请检查商品列表，避免重复创建。')
      item = confirmed[0]!.spuId
    }
    if (!item) return
    const latest = checkOwned(await productEditorApi.get(item, ctx))
    if (!context.isCurrent(session)) return
    const confirmed =
      original.kind === 'review'
        ? latest.version > (original.version || 0) &&
          latest.reviewStatus !== 'DRAFT' &&
          latest.reviewStatus !== 'LEGACY_UNVERIFIED'
        : original.data &&
          latest.version > (original.version || 0) &&
          matchesWrite(latest, original.data)
    if (!confirmed) {
      error.value = '当前商品状态无法确认上次操作。请先查看最新商品资料。'
      return
    }
    accept(latest)
    setPending()
    discardDraft()
    notice.value = '已核对服务器商品状态。'
    if (!id.value)
      await router.replace({ path: `/products/${latest.spuId}/edit`, query: { saved: '1' } })
  } catch (cause) {
    if (context.isCurrent(session)) showError(cause)
  } finally {
    if (context.isCurrent(session)) saving.value = false
  }
}
</script>

<template>
  <section class="managed-page product-editor">
    <header class="managed-heading">
      <h1>{{ id ? '编辑商品' : '新增商品' }}</h1>
      <div class="managed-actions">
        <RouterLink v-if="id" class="button" :to="`/products/${id}`">查看商品</RouterLink>
        <RouterLink class="button" to="/products">返回列表</RouterLink>
      </div>
    </header>
    <PageState v-if="loading && !ready" title="正在读取商品" />
    <PageState
      v-else-if="loadError && !ready"
      title="无法读取商品资料"
      :message="loadError"
      error
      @retry="load"
    />
    <template v-else-if="ready">
      <p v-if="saved" class="inline-notice" role="status">
        {{ productReviewLabel(saved.reviewStatus)
        }}<template v-if="saved.reviewReason"> · {{ saved.reviewReason }}</template>
      </p>
      <p v-if="route.query.saved === '1' && !notice" class="inline-notice" role="status">
        已保存商品草稿。
      </p>
      <p v-if="context.permissionError.value" class="field-error" role="alert">
        {{ context.permissionError.value }}
        <button type="button" class="text-button" @click="context.refreshPermissions()">
          重试
        </button>
      </p>
      <p v-else-if="!canEdit && saved?.reviewStatus !== 'PENDING'" class="inline-notice">
        当前账号没有编辑商品的权限。
      </p>
      <p v-if="optionError || loadError" class="field-error" role="alert">
        {{ optionError || loadError }}
      </p>
      <section v-if="pending" class="managed-panel" aria-label="恢复商品操作">
        <p role="status">上次操作待确认。请读取商品状态后再处理。</p>
        <div class="managed-actions">
          <button type="button" class="button" :disabled="saving" @click="recoverWrite">
            查询操作结果
          </button>
          <RouterLink class="button" :to="{ path: '/products', query: { keyword: pending.name } }"
            >查看相关商品</RouterLink
          >
        </div>
      </section>
      <section
        v-if="previousDraft && !pending && canEdit"
        class="managed-panel"
        aria-label="恢复本机编辑"
      >
        <div class="managed-actions">
          <button type="button" class="button" @click="restoreDraft">恢复上次编辑</button>
          <button type="button" class="text-button" @click="discardDraft">放弃本机草稿</button>
        </div>
      </section>
      <form @submit.prevent="save('save')">
        <fieldset :disabled="!canEdit || saving || Boolean(pending)">
          <section class="managed-panel">
            <h2>基本信息</h2>
            <label class="managed-field"
              >商品名<input v-model="form.name" required maxlength="100"
            /></label>
            <label class="managed-field"
              >卖点<input v-model="form.sellingPoint" maxlength="80"
            /></label>
            <div class="editor-grid">
              <label class="managed-field"
                >平台分类
                <select :value="form.categoryId" required @change="changePlatformCategory">
                  <option value="">请选择</option>
                  <option
                    v-if="
                      form.categoryId &&
                      !platformCategories.some((row) => row.id === form.categoryId)
                    "
                    :value="form.categoryId"
                  >
                    当前分类（{{ form.categoryId }}）
                  </option>
                  <option
                    v-for="row in platformCategories"
                    :key="row.id"
                    :value="row.id"
                    :disabled="row.status === 0"
                  >
                    {{ row.pathName }}
                  </option>
                </select>
              </label>
              <label class="managed-field"
                >店铺分类
                <select v-model="form.shopCategoryId" required>
                  <option value="">请选择</option>
                  <option
                    v-if="
                      form.shopCategoryId &&
                      !shopCategories.some((row) => row.id === form.shopCategoryId)
                    "
                    :value="form.shopCategoryId"
                  >
                    当前分类（{{ form.shopCategoryId }}）
                  </option>
                  <option
                    v-for="row in shopCategories"
                    :key="row.id"
                    :value="row.id"
                    :disabled="row.status === 0"
                  >
                    {{ row.pathName }}
                  </option>
                </select>
              </label>
              <label class="managed-field"
                >品牌
                <select v-model="form.brandId">
                  <option value="">无品牌</option>
                  <option
                    v-if="form.brandId && !brandOptions.find((row) => row.id === form.brandId)"
                    :value="form.brandId"
                  >
                    当前品牌（{{ form.brandId }}）
                  </option>
                  <option v-for="brand in brandOptions" :key="brand.id" :value="brand.id">
                    {{ brand.name }}
                  </option>
                </select>
              </label>
              <label class="managed-field">
                产地<input v-model.trim="form.originPlace" maxlength="80" />
              </label>
              <label class="managed-field">
                上市日期<input
                  v-model="form.launchDate"
                  type="date"
                  min="1000-01-01"
                  max="9999-12-31"
                />
              </label>
              <label class="managed-field"
                >排序<input v-model.number="form.seq" required type="number" min="0" max="999999"
              /></label>
            </div>
            <label
              ><input v-model="form.supportsSevenDay" type="checkbox" /> 支持七天无理由退货</label
            >
          </section>
          <section class="managed-panel">
            <h2>商品图片</h2>
            <p v-if="saved && !saved.editable.imageFileIds.length" class="inline-notice">
              已有图片缺少文件编号，请重新上传图集。
            </p>
            <div class="managed-actions">
              <label class="managed-field"
                >上传图片
                <input
                  type="file"
                  accept="image/jpeg,image/png,image/webp"
                  multiple
                  :disabled="uploading || recoveringFiles || form.images.length >= 9"
                  @change="addImages"
                />
              </label>
              <button
                class="button"
                type="button"
                :disabled="uploading || recoveringFiles"
                @click="refreshImages"
              >
                {{ recoveringFiles ? '正在查询…' : '刷新图片状态' }}
              </button>
            </div>
            <p v-if="uploading" role="status">正在上传图片…</p>
            <ul v-if="form.images.length" class="editor-pictures">
              <li v-for="picture in form.images" :key="picture.fileId">
                <img
                  v-loading-image
                  v-if="picture.url && picture.status === 'READY'"
                  :src="picture.url"
                  :alt="picture.name"
                />
                <span>{{ picture.name }}</span>
                <label v-if="picture.status === 'READY'"
                  ><input
                    v-model="form.mainImgFileId"
                    type="radio"
                    name="main-photo"
                    :value="picture.fileId"
                  />
                  主图</label
                >
                <small v-else>{{
                  picture.status === 'REJECTED' ? '审核未通过' : '等待文件处理'
                }}</small>
                <button type="button" class="text-button" @click="removePicture(picture.fileId)">
                  移除
                </button>
              </li>
            </ul>
          </section>
          <section class="managed-panel">
            <h2>商品属性</h2>
            <label class="managed-field"
              >添加属性
              <select :disabled="!form.categoryId" @change="addAttribute">
                <option value="">{{ form.categoryId ? '请选择属性' : '请先选择平台分类' }}</option>
                <option
                  v-for="item in attributeOptions.filter(
                    (option) => !form.attributes.some((attr) => attr.attrId === option.attrId),
                  )"
                  :key="item.attrId"
                  :value="item.attrId"
                >
                  {{ item.name }}
                </option>
              </select>
            </label>
            <div
              v-for="(item, index) in form.attributes"
              :key="item.attrId"
              class="editor-attribute"
            >
              <label class="managed-field"
                >{{ item.name }}
                <input
                  v-model="item.value"
                  maxlength="255"
                  :list="'attribute-' + item.attrId"
                  :placeholder="item.saleAttribute ? '多个值以逗号分隔' : undefined"
                />
              </label>
              <datalist :id="'attribute-' + item.attrId">
                <option
                  v-for="option in attributeOptions.find((entry) => entry.attrId === item.attrId)
                    ?.values || []"
                  :key="option"
                  :value="option"
                />
              </datalist>
              <label><input v-model="item.saleAttribute" type="checkbox" /> 销售属性</label>
              <button type="button" class="text-button" @click="form.attributes.splice(index, 1)">
                删除
              </button>
            </div>
          </section>
          <section class="managed-panel">
            <h2>SKU</h2>
            <div v-if="saleAttributes.length" class="managed-actions">
              <button type="button" class="button" @click="makeCombinations">生成 SKU 组合</button>
            </div>
            <fieldset v-for="(sku, index) in form.skus" :key="sku.key" class="editor-variant">
              <legend>{{ sku.properties === '-' ? '标准规格' : sku.properties }}</legend>
              <div class="editor-grid">
                <label class="managed-field"
                  >SKU 名称<input v-model="sku.skuName" maxlength="100" required
                /></label>
                <label class="managed-field"
                  >商家编码<input v-model="sku.merchantCode" maxlength="64" required
                /></label>
                <label v-if="saleAttributes.length" class="managed-field"
                  >规格<input v-model="sku.properties" maxlength="500" required
                /></label>
                <label class="managed-field"
                  >销售价（元）<input v-model="sku.price" required inputmode="decimal"
                /></label>
                <label class="managed-field"
                  >划线价（元）<input v-model="sku.marketPrice" required inputmode="decimal"
                /></label>
                <label v-if="!sku.skuId" class="managed-field"
                  >初始库存<input v-model="sku.stock" required inputmode="numeric"
                /></label>
                <label class="managed-field"
                  >单件重量（kg）<input v-model="sku.weightKg" inputmode="decimal" maxlength="16"
                /></label>
                <label class="managed-field"
                  >单件体积（m³）<input v-model="sku.volumeM3" inputmode="decimal" maxlength="16"
                /></label>
                <label class="managed-field"
                  >规格图片
                  <select v-model="sku.imgFileId">
                    <option :value="undefined">使用主图</option>
                    <option
                      v-if="
                        sku.imgFileId &&
                        !form.images.some((image) => image.fileId === sku.imgFileId)
                      "
                      :value="sku.imgFileId"
                    >
                      保留当前规格图片
                    </option>
                    <option
                      v-for="picture in form.images.filter((image) => image.status === 'READY')"
                      :key="picture.fileId"
                      :value="picture.fileId"
                    >
                      {{ picture.name }}
                    </option>
                  </select>
                </label>
              </div>
              <SkuMemberPrices v-model="sku.memberPrices" :levels="memberLevels" />
              <RouterLink v-if="sku.skuId" to="/inventory">调整已有 SKU 库存</RouterLink>
              <button
                v-else-if="form.skus.length > 1"
                type="button"
                class="text-button"
                @click="form.skus.splice(index, 1)"
              >
                移除此 SKU
              </button>
            </fieldset>
          </section>
          <section class="managed-panel">
            <h2>商品详情</h2>
            <div class="managed-actions detail-tools" aria-label="文字格式">
              <button type="button" class="button" @click="wrapDetail('p')">段落</button>
              <button type="button" class="button" @click="wrapDetail('h3')">小标题</button>
              <button type="button" class="button" @click="wrapDetail('strong')">加粗</button>
              <button type="button" class="button" @click="wrapDetail('ul')">列表</button>
            </div>
            <textarea
              ref="detailInput"
              v-model="form.detail"
              aria-label="商品详情正文"
              rows="10"
              maxlength="100000"
            />
          </section>
        </fieldset>
        <p v-if="error" class="field-error" role="alert">{{ error }}</p>
        <ul v-if="fieldErrors.length" class="field-error">
          <li v-for="item in fieldErrors" :key="item.field + item.message">{{ item.message }}</li>
        </ul>
        <p v-if="notice" class="inline-notice" role="status">{{ notice }}</p>
        <div class="managed-actions">
          <button
            class="button primary"
            type="submit"
            :disabled="!canEdit || saving || uploading || recoveringFiles || Boolean(pending)"
          >
            {{ saving ? '正在处理…' : '保存草稿' }}
          </button>
          <button
            v-if="saved && context.can('product:publish')"
            class="button"
            type="button"
            :disabled="!canReview || saving"
            @click="save('review')"
          >
            提交审核
          </button>
        </div>
      </form>
    </template>
  </section>
</template>

<style scoped>
.product-editor {
  max-width: 1040px;
}
.editor-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 18px;
}
.editor-pictures {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(124px, 1fr));
  gap: 14px;
  margin: 14px 0 0;
  padding: 0;
  list-style: none;
}
.editor-pictures li {
  display: grid;
  align-content: start;
  gap: 6px;
  overflow-wrap: anywhere;
}
.editor-pictures img {
  width: 100%;
  aspect-ratio: 1;
  object-fit: contain;
  background: var(--soft);
}
.editor-pictures .text-button {
  justify-self: start;
}
.editor-attribute {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto auto;
  align-items: center;
  gap: 12px;
}
.editor-variant {
  border-top: 1px solid var(--line);
  margin-top: 18px;
  padding: 12px 0;
}
.editor-variant legend {
  font-weight: 600;
  overflow-wrap: anywhere;
  padding-right: 10px;
}
.detail-tools {
  margin-bottom: 12px;
}
@media (max-width: 620px) {
  .editor-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  .editor-attribute {
    grid-template-columns: minmax(0, 1fr) auto;
  }
  .editor-attribute .managed-field {
    grid-column: 1 / -1;
  }
}
</style>
