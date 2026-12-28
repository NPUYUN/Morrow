<script setup lang="ts">
import { vLoadingImage } from '../../lib/loadingImage'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError, errorMessage, operationState } from '../../api/client'
import { tradeApi, type Area } from '../../api/trade'
import {
  forgetRecoverableUpload,
  recoverableUploads,
  refreshFileStatus,
  uploadFile,
  type FileStatus,
} from '../../api/files'
import { siteStorageKey } from '../../lib/site'
import PageState from '../../components/PageState.vue'
import { formatChinaTime, formatCnyFee } from './format'
import { useMerchantContext } from './useMerchantContext'
import {
  managementApi,
  type Aftersale,
  type AftersaleQuery,
  type ReturnAddressWrite,
  type RefundProjection,
} from '../management-api'
import {
  clearManagementWriteIntent,
  createManagementWriteIntent,
  managementTokenFingerprint,
  readManagementWriteIntent,
  managementWriteStorageKey,
  type ManagementWriteIntent,
} from '../management-write-intents'

import MerchantWriteConfirm from './MerchantWriteConfirm.vue'
const router = useRouter()
const route = useRoute()
const confirming = ref<'review' | 'inspect' | null>(null)
const receiptConfirmed = ref(false)
const context = useMerchantContext()
const inspectionOwnerSnapshot = ref<ReturnType<typeof context.capture> | null>(null)
const inspectionOwnerVersion = ref(0)
const permissionError = context.permissionError
const permissionLoading = context.permissionLoading
const permissionSession = context.permissionSession
const selectedId = computed(() => (typeof route.params.id === 'string' ? route.params.id : ''))
const pageData = ref<Awaited<ReturnType<typeof managementApi.aftersalePage>> | null>(null)
const selected = ref<Aftersale | null>(null)
const loading = ref(true)
const error = ref('')
const actionError = ref('')
const notice = ref('')
const addressError = ref('')
const addressNotice = ref('')
const address = ref<Awaited<ReturnType<typeof managementApi.returnAddress>>>(null)
const provinces = ref<Area[]>([])
const cities = ref<Area[]>([])
const districts = ref<Area[]>([])
const addressForm = ref<ReturnAddressWrite>(blankAddress())
const addressLoading = ref(false)
const addressSaving = ref(false)
const keyword = ref('')
const status = ref<AftersaleQuery['status'] | ''>('')
const pageNum = ref(1)
const pageSize = ref<10 | 20 | 50>(20)
const decision = ref<'APPROVE' | 'REJECT'>('APPROVE')
const decisionReason = ref('')
const inspectionRemark = ref('')
const receivedQuantities = ref<
  Array<{ orderItemId: string; quantity: number; resellableQuantity: number }>
>([])
const inspectionUploads = ref<
  Array<{ fileId: string; name: string; status: FileStatus | 'UNKNOWN'; reason?: string | null }>
>([])
const inspectionUploading = ref(false)
const inspectionRefreshingIds = ref<string[]>([])
const inspectionUploadError = ref('')
const pending = ref<Record<string, ManagementWriteIntent | null>>({})
const saving = ref(false)
const refund = ref<RefundProjection | null>(null)
const refundError = ref('')
const refundLoading = ref(false)
const refundSaving = ref(false)
const pendingRefund = ref<ManagementWriteIntent | null>(null)
const inspectionSelectionKey = (aftersaleId: string) =>
  siteStorageKey(`merchant.inspection-files.${aftersaleId}`)
let refundRequestVersion = 0
let requestVersion = 0
let controller: AbortController | undefined
let mounted = true

function blankAddress(): ReturnAddressWrite {
  return {
    version: 0,
    consignee: '',
    mobile: '',
    provinceId: '',
    cityId: '',
    areaId: '',
    province: '',
    city: '',
    area: '',
    addr: '',
    isDefault: 0,
    postCode: '',
  }
}

const pageCount = computed(() => Math.max(pageData.value?.pages || 0, 1))
const hasReadPermission = computed(() => context.can('aftersale:read'))
const canReview = computed(
  () =>
    Boolean(selected.value) &&
    selected.value?.status === 'PENDING_REVIEW' &&
    selected.value.version > 0 &&
    context.can('aftersale:review'),
)
const canInspect = computed(
  () =>
    Boolean(selected.value) &&
    selected.value?.status === 'RETURNING' &&
    selected.value.version > 0 &&
    context.can('aftersale:inspect'),
)
const returnAddressReadable = computed(() => context.can('shop:read'))

function current(snapshot: ReturnType<typeof context.capture>, version: number) {
  return mounted && context.isCurrent(snapshot) && version === requestVersion
}

function hasProviderRefund(refundId: string | null | undefined): refundId is string {
  return Boolean(refundId && !refundId.startsWith('zero-'))
}

function clearData(message = '') {
  pageData.value = null
  confirming.value = null
  receiptConfirmed.value = false
  decision.value = 'APPROVE'
  decisionReason.value = ''
  inspectionRemark.value = ''
  selected.value = null
  address.value = null
  addressForm.value = blankAddress()
  provinces.value = []
  cities.value = []
  districts.value = []
  pending.value = {}
  inspectionUploads.value = []
  inspectionOwnerSnapshot.value = null
  inspectionOwnerVersion.value = 0
  inspectionUploading.value = false
  inspectionRefreshingIds.value = []
  inspectionUploadError.value = ''
  saving.value = false
  addressSaving.value = false
  addressLoading.value = false
  addressError.value = ''
  addressNotice.value = ''
  refund.value = null
  refundError.value = ''
  refundLoading.value = false
  refundSaving.value = false
  pendingRefund.value = null
  refundRequestVersion++
  error.value = message
}

function persistInspectionSelection(aftersaleId: string, token: string) {
  const fileIds = [...new Set(inspectionUploads.value.map((file) => file.fileId))]
  const key = inspectionSelectionKey(aftersaleId)
  if (!fileIds.length) {
    sessionStorage.removeItem(key)
    return
  }
  sessionStorage.setItem(
    key,
    JSON.stringify({ tokenFingerprint: managementTokenFingerprint(token), fileIds }),
  )
}

function readInspectionSelection(aftersaleId: string, token: string): string[] {
  const key = inspectionSelectionKey(aftersaleId)
  try {
    const value = JSON.parse(sessionStorage.getItem(key) || 'null') as {
      tokenFingerprint?: unknown
      fileIds?: unknown
    } | null
    if (
      value?.tokenFingerprint !== managementTokenFingerprint(token) ||
      !Array.isArray(value.fileIds) ||
      !value.fileIds.every((id) => typeof id === 'string' && /^[1-9]\d{0,18}$/.test(id))
    ) {
      if (value) sessionStorage.removeItem(key)
      return []
    }
    return [...new Set(value.fileIds as string[])]
  } catch {
    sessionStorage.removeItem(key)
    return []
  }
}

async function restoreInspectionUploads(detail: Aftersale, version: number, token: string) {
  const snapshot = context.capture()
  if (snapshot.token !== token) return
  let pending: Awaited<ReturnType<typeof recoverableUploads>>
  try {
    pending = await recoverableUploads('AFTERSALE_INSPECTION', detail.aftersaleId)
  } catch (caught) {
    if (current(snapshot, version)) inspectionUploadError.value = errorMessage(caught)
    return
  }
  if (!current(snapshot, version)) return
  const boundFileIds = new Set(detail.inspectionEvidence.map((file) => file.fileId))
  for (const fileId of boundFileIds) forgetRecoverableUpload(fileId, detail.aftersaleId)
  const ids = [
    ...new Set([
      ...readInspectionSelection(detail.aftersaleId, token),
      ...pending.map((file) => file.fileId),
    ]),
  ].filter((fileId) => !boundFileIds.has(fileId))
  if (!ids.length) {
    sessionStorage.removeItem(inspectionSelectionKey(detail.aftersaleId))
    return
  }
  const rows = await Promise.all(
    ids.map(async (fileId) => {
      try {
        const file = await refreshFileStatus(fileId, token)
        return {
          fileId,
          name: pending.find((item) => item.fileId === fileId)?.name || `文件 ${fileId}`,
          status: file.status,
          reason: file.rejectionReason || file.failureReason || null,
        }
      } catch {
        return {
          fileId,
          name: pending.find((item) => item.fileId === fileId)?.name || `文件 ${fileId}`,
          status: 'UNKNOWN' as const,
        }
      }
    }),
  )
  if (!current(snapshot, version) || selected.value?.aftersaleId !== detail.aftersaleId) return
  inspectionUploads.value = rows
  persistInspectionSelection(detail.aftersaleId, token)
}

async function uploadInspectionSelection(event: Event) {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files || [])
  const detail = selected.value
  const snapshot = context.capture()
  const version = requestVersion
  if (
    !detail ||
    !canInspect.value ||
    saving.value ||
    pending.value[`inspect:${detail.aftersaleId}`] ||
    !files.length
  ) {
    input.value = ''
    return
  }
  if (files.length + inspectionUploads.value.length + detail.inspectionEvidence.length > 9) {
    inspectionUploadError.value = '每笔售后最多保留 9 个验货凭证。'
    input.value = ''
    return
  }
  inspectionUploading.value = true
  inspectionUploadError.value = ''
  try {
    const permissions = await context.refreshPermissions(snapshot)
    if (!current(snapshot, version) || selected.value?.aftersaleId !== detail.aftersaleId) return
    if (!permissions?.permissions.includes('aftersale:inspect')) {
      inspectionUploadError.value = '当前会话未确认 aftersale:inspect，未申请凭证上传。'
      return
    }
    for (const file of files) {
      const result = await uploadFile(file, 'AFTERSALE_INSPECTION', detail.aftersaleId)
      if (!current(snapshot, version) || selected.value?.aftersaleId !== detail.aftersaleId) return
      inspectionUploads.value = [
        ...inspectionUploads.value.filter((row) => row.fileId !== result.fileId),
        {
          fileId: result.fileId,
          name: file.name,
          status: result.status,
          reason: result.rejectionReason || result.failureReason || null,
        },
      ]
      persistInspectionSelection(detail.aftersaleId, snapshot.token)
      if (result.status === 'REJECTED')
        inspectionUploadError.value = `文件 ${file.name} 未通过安全检查；请移除后重新选择。`
      else if (result.status === 'PROCESSING')
        notice.value = `文件 ${file.name} 正在安全检查，确认 READY 后才能提交验货。`
    }
  } catch (caught) {
    if (current(snapshot, version) && selected.value?.aftersaleId === detail.aftersaleId) {
      inspectionUploadError.value = errorMessage(caught)
      await restoreInspectionUploads(detail, version, snapshot.token)
    }
  } finally {
    if (current(snapshot, version) && selected.value?.aftersaleId === detail.aftersaleId) {
      inspectionUploading.value = false
      input.value = ''
    }
  }
}

async function refreshInspectionFile(fileId: string) {
  const detail = selected.value
  const snapshot = context.capture()
  const version = requestVersion
  if (!detail || inspectionRefreshingIds.value.includes(fileId)) return
  inspectionRefreshingIds.value = [...inspectionRefreshingIds.value, fileId]
  inspectionUploadError.value = ''
  try {
    const file = await refreshFileStatus(fileId, snapshot.token)
    if (!current(snapshot, version) || selected.value?.aftersaleId !== detail.aftersaleId) return
    inspectionUploads.value = inspectionUploads.value.map((row) =>
      row.fileId === fileId
        ? {
            ...row,
            status: file.status,
            reason: file.rejectionReason || file.failureReason || null,
          }
        : row,
    )
    persistInspectionSelection(detail.aftersaleId, snapshot.token)
    notice.value =
      file.status === 'READY'
        ? '验货凭证已通过检查，可以提交。'
        : file.status === 'REJECTED'
          ? '验货凭证未通过安全检查；请移除后重新选择。'
          : `验货凭证状态为 ${file.status}，尚不可提交。`
  } catch (caught) {
    if (current(snapshot, version) && selected.value?.aftersaleId === detail.aftersaleId)
      inspectionUploadError.value = errorMessage(caught)
  } finally {
    if (current(snapshot, version) && selected.value?.aftersaleId === detail.aftersaleId)
      inspectionRefreshingIds.value = inspectionRefreshingIds.value.filter((id) => id !== fileId)
  }
}

function removeInspectionUpload(fileId: string) {
  const detail = selected.value
  const owner = inspectionOwnerSnapshot.value
  if (
    !detail ||
    !owner ||
    !context.isCurrent(owner) ||
    inspectionOwnerVersion.value !== requestVersion ||
    saving.value ||
    pending.value[`inspect:${detail.aftersaleId}`]
  )
    return
  inspectionUploads.value = inspectionUploads.value.filter((file) => file.fileId !== fileId)
  forgetRecoverableUpload(fileId, detail.aftersaleId)
  inspectionUploadError.value = ''
  persistInspectionSelection(detail.aftersaleId, owner.token)
}

function invalidateData() {
  requestVersion++
  controller?.abort()
  clearData()
  loading.value = false
}

function readPending(row: Aftersale, token: string) {
  const intents: typeof pending.value = {}
  for (const kind of ['review', 'inspect'] as const) {
    const operation = kind === 'review' ? 'aftersale-review' : 'aftersale-inspect'
    const key = managementWriteStorageKey(operation, row.aftersaleId)
    const intent = readManagementWriteIntent(operation, row.aftersaleId, token)
    if (sessionStorage.getItem(key) !== null && !intent) return null
    intents[`${kind}:${row.aftersaleId}`] = intent
  }
  return intents
}

function validateShop(row: Aftersale) {
  const tenantId = context.permissionSession.value?.tenantId
  if (tenantId && row.shopId !== tenantId) {
    clearData('服务端返回了其他店铺的售后记录，已停止展示和操作。')
    return false
  }
  return true
}

async function loadAddress(snapshot: ReturnType<typeof context.capture>, version: number) {
  if (!context.can('shop:read')) {
    address.value = null
    addressError.value = '当前会话未取得 shop:read，退货地址已隐藏。'
    return
  }
  addressLoading.value = true
  addressError.value = ''
  try {
    const result = await managementApi.returnAddress({
      sessionId: snapshot.token,
      signal: controller?.signal,
    })
    if (!current(snapshot, version)) return
    address.value = result
    addressForm.value = result
      ? {
          version: result.version,
          consignee: result.consignee,
          mobile: result.mobile,
          provinceId: result.provinceId,
          cityId: result.cityId,
          areaId: result.areaId,
          province: result.province,
          city: result.city,
          area: result.area,
          addr: result.addr,
          isDefault: result.isDefault,
          postCode: result.postCode,
        }
      : blankAddress()
    const provinceRows = await tradeApi.areas('0', controller?.signal)
    if (!current(snapshot, version)) return
    provinces.value = provinceRows
    const province = provinces.value.find((item) => item.areaId === addressForm.value.provinceId)
    const cityRows = province ? await tradeApi.areas(province.areaId, controller?.signal) : []
    if (!current(snapshot, version)) return
    cities.value = cityRows
    const city = cities.value.find((item) => item.areaId === addressForm.value.cityId)
    const districtRows = city ? await tradeApi.areas(city.areaId, controller?.signal) : []
    if (!current(snapshot, version)) return
    districts.value = districtRows
  } catch (caught) {
    if (current(snapshot, version) && !controller?.signal.aborted)
      addressError.value = errorMessage(caught)
  } finally {
    if (current(snapshot, version)) addressLoading.value = false
  }
}

async function refresh() {
  const snapshot = context.capture()
  if (permissionLoading.value) return load()
  const version = requestVersion
  await context.refreshPermissions(snapshot)
  if (current(snapshot, version)) await load()
}

async function load() {
  const snapshot = context.capture()
  const version = ++requestVersion
  controller?.abort()
  controller = new AbortController()
  loading.value = true
  error.value = ''
  actionError.value = ''
  notice.value = ''
  clearData()
  if (!snapshot.token) {
    loading.value = false
    return
  }
  if (context.permissionError.value) {
    error.value = `权限会话不可用：${context.permissionError.value}`
    loading.value = false
    return
  }
  if (!context.permissionSession.value) {
    loading.value = false
    return
  }
  if (!hasReadPermission.value) {
    error.value = '当前会话未取得 aftersale:read，售后数据已隐藏。'
    loading.value = false
    void loadAddress(snapshot, version)
    return
  }
  try {
    if (selectedId.value) {
      const detail = await managementApi.aftersale(selectedId.value, {
        sessionId: snapshot.token,
        signal: controller.signal,
      })
      if (!current(snapshot, version)) return
      if (!validateShop(detail)) return
      const intents = readPending(detail, snapshot.token)
      if (!intents) {
        clearData('操作记录无法读取，请联系管理员核对此售后记录。')
        return
      }
      pending.value = intents
      selected.value = detail
      inspectionOwnerSnapshot.value = snapshot
      inspectionOwnerVersion.value = version
      receivedQuantities.value = detail.items.map((item) => ({
        orderItemId: item.orderItemId,
        // The current order service only accepts the requested quantity here. Keep this as a
        // visible constraint until its inspection contract supports actual short receipts.
        quantity: item.quantity,
        resellableQuantity: item.quantity,
      }))
      await restoreInspectionUploads(detail, version, snapshot.token)
    } else {
      const query: AftersaleQuery = {
        pageNum: pageNum.value,
        pageSize: pageSize.value,
        ...(keyword.value.trim() ? { keyword: keyword.value.trim() } : {}),
        ...(status.value ? { status: status.value } : {}),
      }
      const data = await managementApi.aftersalePage(query, {
        sessionId: snapshot.token,
        signal: controller.signal,
      })
      if (!current(snapshot, version)) return
      if (data.list.some((row) => row.shopId !== context.permissionSession.value?.tenantId)) {
        clearData('列表中包含其他店铺的售后记录，已停止展示和操作。')
        return
      }
      pageData.value = data
      pending.value = Object.fromEntries(
        data.list.flatMap((row) => [
          [
            `review:${row.aftersaleId}`,
            readManagementWriteIntent('aftersale-review', row.aftersaleId, snapshot.token),
          ],
          [
            `inspect:${row.aftersaleId}`,
            readManagementWriteIntent('aftersale-inspect', row.aftersaleId, snapshot.token),
          ],
        ]),
      )
    }
  } catch (caught) {
    if (current(snapshot, version) && !controller.signal.aborted) clearData(errorMessage(caught))
  } finally {
    if (current(snapshot, version)) {
      await loadAddress(snapshot, version)
      if (current(snapshot, version) && hasProviderRefund(selected.value?.refundId))
        await loadRefund(snapshot, version)
      if (current(snapshot, version)) loading.value = false
    }
  }
}

function quickFilter(value: 'PENDING_REVIEW' | 'RETURNING' | 'WAIT_INSPECTION') {
  status.value = value
  keyword.value = ''
  applyFilters()
}
const listLocation = computed(() => ({
  path: '/aftersales',
  query: {
    ...(keyword.value.trim() ? { keyword: keyword.value.trim() } : {}),
    ...(status.value ? { status: status.value } : {}),
    pageNum: String(pageNum.value),
    pageSize: String(pageSize.value),
  },
}))

function applyFilters() {
  pageNum.value = 1
  if (router.resolve(listLocation.value).fullPath === route.fullPath) void load()
  else void router.replace(listLocation.value)
}

function resetFilters() {
  keyword.value = ''
  status.value = ''
  applyFilters()
}

function changePage(next: number) {
  if (next < 1 || next > pageCount.value) return
  pageNum.value = next
  void router.replace(listLocation.value)
}

function changePageSize(event: Event) {
  const size = Number((event.target as HTMLSelectElement).value)
  if (size === 10 || size === 20 || size === 50) {
    pageSize.value = size
    applyFilters()
  }
}

function editAddress() {
  addressForm.value = address.value
    ? {
        version: address.value.version,
        consignee: address.value.consignee,
        mobile: address.value.mobile,
        provinceId: address.value.provinceId,
        cityId: address.value.cityId,
        areaId: address.value.areaId,
        province: address.value.province,
        city: address.value.city,
        area: address.value.area,
        addr: address.value.addr,
        isDefault: address.value.isDefault,
        postCode: address.value.postCode,
      }
    : blankAddress()
}

async function selectProvince(event: Event) {
  const value = (event.target as HTMLSelectElement).value
  const selectedArea = provinces.value.find((area) => area.areaId === value)
  addressForm.value.provinceId = value
  addressForm.value.province = selectedArea?.name || ''
  addressForm.value.cityId = ''
  addressForm.value.city = ''
  addressForm.value.areaId = ''
  addressForm.value.area = ''
  districts.value = []
  cities.value = []
  if (value) {
    const snapshot = context.capture()
    const rows = await tradeApi.areas(value)
    if (context.isCurrent(snapshot)) cities.value = rows
  }
}

async function selectCity(event: Event) {
  const value = (event.target as HTMLSelectElement).value
  const selectedArea = cities.value.find((area) => area.areaId === value)
  addressForm.value.cityId = value
  addressForm.value.city = selectedArea?.name || ''
  addressForm.value.areaId = ''
  addressForm.value.area = ''
  districts.value = []
  if (value) {
    const snapshot = context.capture()
    const rows = await tradeApi.areas(value)
    if (context.isCurrent(snapshot)) districts.value = rows
  }
}

function selectDistrict(event: Event) {
  const value = (event.target as HTMLSelectElement).value
  const selectedArea = districts.value.find((area) => area.areaId === value)
  addressForm.value.areaId = value
  addressForm.value.area = selectedArea?.name || ''
}

function validReturnAddress() {
  return (
    addressForm.value.consignee.trim().length >= 2 &&
    addressForm.value.consignee.length <= 20 &&
    /^1[3-9]\d{9}$/.test(addressForm.value.mobile) &&
    Boolean(addressForm.value.provinceId && addressForm.value.cityId && addressForm.value.areaId) &&
    addressForm.value.addr.trim().length >= 5 &&
    addressForm.value.addr.length <= 100 &&
    (!addressForm.value.postCode || /^\d{1,6}$/.test(addressForm.value.postCode))
  )
}

async function saveAddress() {
  if (addressSaving.value || !validReturnAddress() || !context.can('shop:write')) return
  const snapshot = context.capture()
  const permission = await context.refreshPermissions(snapshot)
  if (!context.isCurrent(snapshot) || !permission?.permissions.includes('shop:write')) {
    addressError.value = '当前权限未确认，退货地址未保存。'
    return
  }
  const version = requestVersion
  const body = {
    ...addressForm.value,
    consignee: addressForm.value.consignee.trim(),
    addr: addressForm.value.addr.trim(),
  }
  addressSaving.value = true
  addressError.value = ''
  addressNotice.value = ''
  try {
    const result = await managementApi.saveReturnAddress(body, { sessionId: snapshot.token })
    if (!current(snapshot, version)) return
    address.value = result
    addressForm.value.version = result.version
    addressNotice.value = '店铺退货地址已由服务端保存。已有售后单仍保留审核时的地址快照。'
  } catch (caught) {
    if (!current(snapshot, version)) return
    addressError.value = errorMessage(caught)
    if (caught instanceof ApiError && caught.status === 409)
      addressError.value += ' 请先重新读取最新地址版本。'
  } finally {
    if (current(snapshot, version)) addressSaving.value = false
  }
}

function operationKey(kind: 'review' | 'inspect') {
  return `${kind}:${selected.value?.aftersaleId || ''}`
}

function validateRefund(result: RefundProjection, detail: Aftersale) {
  if (
    result.refundId !== detail.refundId ||
    result.aftersaleId !== detail.aftersaleId ||
    result.orderId !== detail.orderId ||
    result.amountFee !== detail.refundTotalFee
  )
    throw new ApiError(
      '退款记录与当前售后或授权金额不一致，已停止操作。',
      'INVALID_RESPONSE',
      502,
      {
        operationState: 'UNKNOWN',
      },
    )
  return result
}

async function loadRefund(snapshot = context.capture(), version = requestVersion) {
  const detail = selected.value
  if (!hasProviderRefund(detail?.refundId) || !context.can('aftersale:read')) return
  const sequence = ++refundRequestVersion
  refundLoading.value = true
  refundError.value = ''
  try {
    const result = await managementApi.merchantRefund(detail.refundId, {
      sessionId: snapshot.token,
      signal: controller?.signal,
    })
    if (!current(snapshot, version) || sequence !== refundRequestVersion) return
    refund.value = validateRefund(result, detail)
    pendingRefund.value = readManagementWriteIntent('refund-retry', result.refundId, snapshot.token)
    if (result.status === 'SUCCEEDED' && pendingRefund.value) {
      clearManagementWriteIntent('refund-retry', result.refundId, pendingRefund.value.operationId)
      pendingRefund.value = null
    }
  } catch (caught) {
    if (!current(snapshot, version) || sequence !== refundRequestVersion) return
    refund.value = null
    refundError.value = errorMessage(caught)
  } finally {
    if (current(snapshot, version) && sequence === refundRequestVersion) refundLoading.value = false
  }
}

async function retryRefund() {
  if (
    refundSaving.value ||
    refundLoading.value ||
    !selected.value?.refundId ||
    refund.value?.status !== 'FAILED' ||
    !context.can('refund:retry')
  )
    return
  const detail = selected.value
  const snapshot = context.capture()
  const version = requestVersion
  let intent: ManagementWriteIntent | null = null
  refundSaving.value = true
  refundError.value = ''
  try {
    const permissions = await context.refreshPermissions(snapshot)
    if (!current(snapshot, version)) return
    if (
      !permissions?.permissions.includes('aftersale:read') ||
      !permissions.permissions.includes('refund:retry')
    ) {
      refundError.value = '当前会话未确认退款读取和重试权限，未提交操作。'
      return
    }
    const latest = await managementApi.merchantRefund(detail.refundId!, {
      sessionId: snapshot.token,
    })
    if (!current(snapshot, version)) return
    refund.value = validateRefund(latest, detail)
    if (latest.status !== 'FAILED') {
      refundError.value = '原退款单状态已变化，仅更新查询结果，不发起重试。'
      return
    }
    intent = readManagementWriteIntent('refund-retry', latest.refundId, snapshot.token)
    if (!intent)
      intent = createManagementWriteIntent(
        'refund-retry',
        latest.refundId,
        `/mall4cloud_payment/m/refunds/${latest.refundId}/retry`,
        { version: latest.version },
        snapshot.token,
      )
    if (
      intent.path !== `/mall4cloud_payment/m/refunds/${latest.refundId}/retry` ||
      !Number.isSafeInteger(intent.body.version) ||
      (intent.body.version as number) < 1
    )
      throw new ApiError('原退款重试记录无效，请保留记录并核验。', 'INVALID_RESPONSE', 502, {
        operationState: 'UNKNOWN',
      })
    pendingRefund.value = intent
    const result = await managementApi.retryRefund(
      latest.refundId,
      intent.body.version as number,
      intent.idempotencyKey,
      { sessionId: snapshot.token },
    )
    if (!current(snapshot, version)) return
    refund.value = validateRefund(result, detail)
    if (result.status === 'SUCCEEDED' || result.status === 'FAILED') {
      clearManagementWriteIntent('refund-retry', result.refundId, intent.operationId)
      pendingRefund.value = null
    }
  } catch (caught) {
    if (!current(snapshot, version)) return
    if (intent && operationState(caught) === 'REJECTED') {
      clearManagementWriteIntent('refund-retry', detail.refundId!, intent.operationId)
      pendingRefund.value = null
    }
    // Until another original-refund GET succeeds, do not offer a second write after an uncertain result.
    refund.value = null
    refundError.value = errorMessage(caught)
  } finally {
    if (current(snapshot, version)) refundSaving.value = false
  }
}

async function submitAftersaleDecision(confirmed = false) {
  if (!selected.value || saving.value || !canReview.value) return
  if (decision.value === 'REJECT' && !decisionReason.value.trim()) {
    actionError.value = '驳回时必须填写原因。'
    return
  }
  const currentDetail = selected.value
  const body = {
    version: currentDetail.version,
    decision: decision.value,
    reason: decisionReason.value.trim(),
  }
  if (pending.value[operationKey('review')]) return
  if (confirmed && confirming.value !== 'review') return
  confirming.value = null
  const snapshot = context.capture()
  const permission = await context.refreshPermissions(snapshot)
  if (
    !context.isCurrent(snapshot) ||
    selected.value !== currentDetail ||
    saving.value ||
    pending.value[operationKey('review')]
  )
    return
  if (!permission?.permissions.includes('aftersale:review')) {
    actionError.value = '当前会话未确认售后审核权限，未提交操作。'
    return
  }
  if (selected.value.status !== 'PENDING_REVIEW') {
    actionError.value = '售后状态或版本已变化，请刷新详情后再操作。'
    return
  }
  if (!confirmed) {
    actionError.value = ''
    confirming.value = 'review'
    return
  }
  const id = currentDetail.aftersaleId
  const intent = createManagementWriteIntent(
    'aftersale-review',
    id,
    `/mall4cloud_order/m/aftersales/${id}/review`,
    body,
    snapshot.token,
  )
  await sendAftersaleDecision(intent, currentDetail, snapshot)
}

async function sendAftersaleDecision(
  intent: ManagementWriteIntent,
  currentDetail: Aftersale,
  snapshot = context.capture(),
) {
  if (saving.value) return
  const version = requestVersion
  if (!context.isCurrent(snapshot) || selected.value?.aftersaleId !== currentDetail.aftersaleId)
    return
  saving.value = true
  actionError.value = ''
  try {
    const response = await managementApi.reviewAftersale(
      currentDetail.aftersaleId,
      intent.body as { version: number; decision: 'APPROVE' | 'REJECT'; reason: string },
      intent.idempotencyKey,
      { sessionId: snapshot.token },
    )
    if (!current(snapshot, version)) return
    if (!validateShop(response)) return
    selected.value = response
    pending.value = { ...pending.value, [`review:${response.aftersaleId}`]: null }
    clearManagementWriteIntent('aftersale-review', response.aftersaleId, intent.operationId)
    notice.value = '审核结果已由服务端确认；退款状态仍以独立退款结果为准。'
    saving.value = false
  } catch (caught) {
    if (!current(snapshot, version)) return
    if (operationState(caught) === 'PROCESSING' || operationState(caught) === 'UNKNOWN') {
      pending.value = { ...pending.value, [`review:${currentDetail.aftersaleId}`]: intent }
      actionError.value = '审核结果暂未确认。保留原幂等键，请通过“恢复本次审核”查询同一操作。'
    } else {
      clearManagementWriteIntent('aftersale-review', currentDetail.aftersaleId, intent.operationId)
      pending.value = { ...pending.value, [`review:${currentDetail.aftersaleId}`]: null }
      if (caught instanceof ApiError && caught.status === 409) {
        await load()
        return
      }
      actionError.value = errorMessage(caught)
    }
  } finally {
    if (current(snapshot, version)) saving.value = false
  }
}

async function recoverDecision(kind: 'review' | 'inspect') {
  if (!selected.value || saving.value) return
  const detail = selected.value
  const intent = pending.value[operationKey(kind)]
  if (!intent) return
  const snapshot = context.capture()
  const permissionName = kind === 'review' ? 'aftersale:review' : 'aftersale:inspect'
  const permission = await context.refreshPermissions(snapshot)
  if (
    !context.isCurrent(snapshot) ||
    selected.value !== detail ||
    pending.value[operationKey(kind)] !== intent
  )
    return
  if (!permission?.permissions.includes(permissionName)) {
    actionError.value = `当前会话未确认 ${permissionName}，没有恢复请求。`
    return
  }
  if (kind === 'review') await sendAftersaleDecision(intent, selected.value, snapshot)
  else await sendInspection(intent, selected.value, snapshot)
}

async function submitInspection(confirmed = false) {
  if (!selected.value || saving.value || !canInspect.value || !receiptConfirmed.value) return
  const currentDetail = selected.value
  const version = requestVersion
  const invalidLine = receivedQuantities.value.some(
    (line, index) =>
      line.orderItemId !== currentDetail.items[index]?.orderItemId ||
      !Number.isSafeInteger(line.quantity) ||
      line.quantity < 1 ||
      line.quantity > currentDetail.items[index].quantity ||
      !Number.isSafeInteger(line.resellableQuantity) ||
      line.resellableQuantity < 0 ||
      line.resellableQuantity > line.quantity,
  )
  if (invalidLine) {
    actionError.value = '请逐行填写实际收到数量和可再售数量，且不可超过申请数量。'
    return
  }
  if (pending.value[operationKey('inspect')]) return
  if (confirmed && confirming.value !== 'inspect') return
  if (inspectionUploading.value) {
    actionError.value = '验货凭证仍在上传，请等待上传与安全检查结果。'
    return
  }
  if (inspectionUploads.value.some((file) => file.status !== 'READY')) {
    actionError.value = '所有已选择的验货凭证都须达到 READY；可刷新 PROCESSING 状态或移除失败文件。'
    return
  }
  if (!confirmed) {
    actionError.value = ''
    confirming.value = 'inspect'
    return
  }
  const body = {
    received: true,
    resellable: receivedQuantities.value.every((line) => line.quantity === line.resellableQuantity),
    receivedQuantities: receivedQuantities.value.map((line) => ({ ...line })),
    evidenceFileIds: inspectionUploads.value.map((file) => file.fileId),
    remark: inspectionRemark.value.trim(),
    version: currentDetail.version,
  }
  confirming.value = null
  const snapshot = context.capture()
  const permission = await context.refreshPermissions(snapshot)
  if (
    !current(snapshot, version) ||
    selected.value !== currentDetail ||
    saving.value ||
    pending.value[operationKey('inspect')]
  )
    return
  if (!permission?.permissions.includes('aftersale:inspect')) {
    actionError.value = '当前会话未确认验货权限，未提交操作。'
    return
  }
  if (selected.value.status !== 'RETURNING') {
    actionError.value = '售后状态或版本已变化，请刷新详情后再操作。'
    return
  }
  const intent = createManagementWriteIntent(
    'aftersale-inspect',
    currentDetail.aftersaleId,
    `/mall4cloud_order/m/aftersales/${currentDetail.aftersaleId}/inspect`,
    body,
    snapshot.token,
  )
  await sendInspection(intent, currentDetail, snapshot)
}

async function sendInspection(
  intent: ManagementWriteIntent,
  currentDetail: Aftersale,
  snapshot = context.capture(),
) {
  if (saving.value) return
  const version = requestVersion
  if (!context.isCurrent(snapshot) || selected.value?.aftersaleId !== currentDetail.aftersaleId)
    return
  saving.value = true
  actionError.value = ''
  try {
    const response = await managementApi.inspectAftersale(
      currentDetail.aftersaleId,
      intent.body as Parameters<typeof managementApi.inspectAftersale>[1],
      intent.idempotencyKey,
      { sessionId: snapshot.token },
    )
    if (!current(snapshot, version)) return
    if (!validateShop(response)) return
    selected.value = response
    const boundFiles = intent.body.evidenceFileIds
    if (Array.isArray(boundFiles))
      for (const fileId of boundFiles)
        if (typeof fileId === 'string') forgetRecoverableUpload(fileId, response.aftersaleId)
    inspectionUploads.value = []
    sessionStorage.removeItem(inspectionSelectionKey(response.aftersaleId))
    pending.value = { ...pending.value, [`inspect:${response.aftersaleId}`]: null }
    clearManagementWriteIntent('aftersale-inspect', response.aftersaleId, intent.operationId)
    notice.value = '验货结果已由服务端记录；退款和回库结果请以服务端后续状态为准。'
    saving.value = false
  } catch (caught) {
    if (!current(snapshot, version)) return
    if (operationState(caught) === 'PROCESSING' || operationState(caught) === 'UNKNOWN') {
      pending.value = { ...pending.value, [`inspect:${currentDetail.aftersaleId}`]: intent }
      actionError.value = '验货结果暂未确认。保留原幂等键，请通过“恢复本次验货”查询同一操作。'
    } else {
      clearManagementWriteIntent('aftersale-inspect', currentDetail.aftersaleId, intent.operationId)
      pending.value = { ...pending.value, [`inspect:${currentDetail.aftersaleId}`]: null }
      if (caught instanceof ApiError && caught.status === 409) {
        await load()
        return
      }
      actionError.value = errorMessage(caught)
    }
  } finally {
    if (current(snapshot, version)) saving.value = false
  }
}

const aftersaleLabels: Record<Aftersale['status'], string> = {
  PENDING_REVIEW: '待商家审核',
  WAIT_RETURN: '待消费者寄回',
  RETURNING: '消费者寄回中',
  WAIT_INSPECTION: '待验货',
  REFUNDING: '退款处理中',
  COMPLETED: '已完成',
  REJECTED: '已驳回',
  PLATFORM_PENDING: '待平台处理',
  CLOSED: '已关闭',
}
function statusLabel(value: Aftersale['status']) {
  return aftersaleLabels[value]
}

watch(
  () => route.fullPath,
  () => {
    const query = route.query
    keyword.value = typeof query.keyword === 'string' ? query.keyword.trim().slice(0, 100) : ''
    status.value =
      typeof query.status === 'string' && Object.hasOwn(aftersaleLabels, query.status)
        ? (query.status as Aftersale['status'])
        : ''
    const page = Number(query.pageNum)
    pageNum.value = Number.isSafeInteger(page) && page > 0 ? page : 1
    const size = Number(query.pageSize)
    pageSize.value = size === 10 || size === 50 ? size : 20
    void load()
  },
  { immediate: true },
)
watch(context.sessionId, () => {
  invalidateData()
  actionError.value = ''
  notice.value = ''
  void load()
})
watch(
  () => {
    const permission = context.permissionSession.value
    return permission
      ? `${permission.sysType}:${permission.tenantId}:${permission.employeeId}:${permission.permissionVersion}:${[...permission.permissions].sort().join('|')}`
      : ''
  },
  (signature) => {
    if (signature) void load()
    else invalidateData()
  },
)
onBeforeUnmount(() => {
  mounted = false
  controller?.abort()
})
</script>

<template>
  <section class="merchant-resource management-resource">
    <MerchantWriteConfirm
      v-if="selected && confirming"
      :title="confirming === 'review' ? '核对售后审核' : '核对验货结果'"
      @cancel="confirming = null"
      @confirm="confirming === 'review' ? submitAftersaleDecision(true) : submitInspection(true)"
    >
      <p>
        售后单 {{ selected.aftersaleId }} · 申请退款 {{ formatCnyFee(selected.refundTotalFee) }}
      </p>
      <p v-if="confirming === 'review'">
        {{ decision === 'REJECT' ? '驳回' : '同意' }} · {{ decisionReason.trim() || '未填写说明' }}
      </p>
      <template v-else>
        <p v-for="line in receivedQuantities" :key="line.orderItemId">
          明细 {{ line.orderItemId }} · 实收 {{ line.quantity }} 件 · 可再售
          {{ line.resellableQuantity }} 件
        </p>
      </template>
    </MerchantWriteConfirm>
    <div class="admin-page-heading">
      <div>
        <h1>售后管理</h1>
        <p class="muted">审核、验货、退款状态和地址快照均以服务端记录为准。</p>
      </div>
      <button class="button" :disabled="loading" @click="refresh">刷新</button>
    </div>

    <p v-if="permissionError" class="merchant-warning" role="alert">
      权限信息暂不可用，售后写入已关闭：{{ permissionError }}
      <button class="text-button" :disabled="permissionLoading" @click="refresh">重试授权</button>
    </p>
    <p
      v-else-if="permissionSession && !context.can('aftersale:read')"
      class="merchant-warning"
      role="status"
    >
      当前会话未取得 aftersale:read，售后数据已隐藏。
    </p>

    <nav
      class="desk-state-filter"
      v-if="!selectedId && context.can('aftersale:read')"
      aria-label="售后待办"
    >
      <button
        type="button"
        v-for="choice in ['PENDING_REVIEW', 'RETURNING', 'WAIT_INSPECTION'] as const"
        :key="choice"
        :aria-pressed="status === choice"
        @click="quickFilter(choice)"
      >
        {{
          { PENDING_REVIEW: '待审核', RETURNING: '买家已寄回', WAIT_INSPECTION: '待验货' }[choice]
        }}
      </button>
    </nav>
    <form v-if="!selectedId" class="admin-filter merchant-filter" @submit.prevent="applyFilters">
      <label
        >关键词<input
          v-model="keyword"
          aria-label="搜索售后单或订单"
          maxlength="100"
          placeholder="售后单号或订单号"
      /></label>
      <label
        >售后状态<select v-model="status">
          <option value="">全部状态</option>
          <option value="PENDING_REVIEW">待审核</option>
          <option value="WAIT_RETURN">待寄回</option>
          <option value="RETURNING">寄回中</option>
          <option value="WAIT_INSPECTION">待验货</option>
          <option value="REFUNDING">退款处理中</option>
          <option value="COMPLETED">已完成</option>
          <option value="REJECTED">已驳回</option>
          <option value="PLATFORM_PENDING">待平台处理</option>
          <option value="CLOSED">已关闭</option>
        </select></label
      >
      <button class="button primary" :disabled="loading">查询</button>
      <button class="button" type="button" @click="resetFilters">重置</button>
    </form>

    <PageState v-if="loading" title="正在读取售后记录" message="请稍候。" />
    <PageState
      v-else-if="error && !permissionError"
      title="售后记录暂时无法查看"
      :message="error"
      error
      @retry="load"
    />

    <template v-else-if="!selectedId && pageData">
      <div v-if="!pageData.list.length" class="admin-surface empty-state" role="status">
        暂无售后记录。
      </div>
      <div v-else class="management-list">
        <article
          v-for="row in pageData.list"
          :key="row.aftersaleId"
          class="admin-surface management-card"
        >
          <header>
            <div>
              <strong>售后单 {{ row.aftersaleId }}</strong
              ><span class="status-chip">{{ statusLabel(row.status) }}</span>
            </div>
            <RouterLink
              class="button"
              :to="{ path: `/aftersales/${row.aftersaleId}`, query: route.query }"
              >查看详情</RouterLink
            >
          </header>
          <p>订单 {{ row.orderId }} · {{ row.type === 'RETURN_REFUND' ? '退货退款' : '仅退款' }}</p>
          <p>{{ row.reasonCode }} · {{ row.description || '未填写说明' }}</p>
          <p>
            申请金额 {{ formatCnyFee(row.refundTotalFee) }} · {{ formatChinaTime(row.createdAt) }}
          </p>
          <p v-if="row.refundId">
            <template v-if="row.refundId.startsWith('zero-')">零金额权益结算</template>
            <template v-else>退款编号 {{ row.refundId }}</template>
            · 售后状态：{{ statusLabel(row.status) }}
          </p>
          <p
            v-if="pending[`review:${row.aftersaleId}`] || pending[`inspect:${row.aftersaleId}`]"
            class="merchant-warning"
            role="status"
          >
            此记录有待确认的写入结果，请进入详情恢复原操作。
          </p>
        </article>
      </div>
      <div v-if="pageData" class="table-pagination merchant-pagination">
        <label
          >每页<select :value="pageSize" @change="changePageSize">
            <option>10</option>
            <option>20</option>
            <option>50</option>
          </select></label
        >
        <span>共 {{ pageData.total }} 项 · 第 {{ pageData.pageNum }} / {{ pageCount }} 页</span>
        <button class="button" :disabled="pageNum <= 1" @click="changePage(pageNum - 1)">
          上一页
        </button>
        <button class="button" :disabled="pageNum >= pageCount" @click="changePage(pageNum + 1)">
          下一页
        </button>
      </div>
    </template>

    <template v-else-if="selectedId && selected">
      <div class="admin-page-heading management-back">
        <RouterLink :to="listLocation" class="button">返回售后列表</RouterLink>
        <button class="button" :disabled="loading" @click="load">重新读取详情与附件链接</button>
      </div>
      <article class="admin-surface management-detail">
        <header>
          <div>
            <h2>售后单 {{ selected.aftersaleId }}</h2>
            <h3 class="status-chip">{{ statusLabel(selected.status) }}</h3>
          </div>
          <p>版本 {{ selected.version }}</p>
        </header>
        <dl class="management-facts">
          <div>
            <dt>订单</dt>
            <dd>{{ selected.orderId }}</dd>
          </div>
          <div>
            <dt>类型</dt>
            <dd>{{ selected.type === 'RETURN_REFUND' ? '退货退款' : '仅退款' }}</dd>
          </div>
          <div>
            <dt>退款金额</dt>
            <dd>{{ formatCnyFee(selected.refundTotalFee) }}</dd>
          </div>
          <div>
            <dt>审核期限</dt>
            <dd>
              {{ selected.reviewDeadline ? formatChinaTime(selected.reviewDeadline) : '未提供' }}
            </dd>
          </div>
          <div>
            <dt>申请原因</dt>
            <dd>
              {{ selected.reasonCode }} · <span>{{ selected.description }}</span>
            </dd>
          </div>
          <div v-if="selected.rejectionReason">
            <dt>驳回原因</dt>
            <dd>{{ selected.rejectionReason }}</dd>
          </div>
        </dl>
        <section class="management-section">
          <h3>申请明细</h3>
          <ul>
            <li v-for="line in selected.items" :key="line.orderItemId">
              订单明细 {{ line.orderItemId }} · 申请 {{ line.quantity }} 件 · 商品退款
              {{ formatCnyFee(line.refundGoodsFee) }}
            </li>
          </ul>
        </section>
        <section class="management-section">
          <h3>消费者提交的附件</h3>
          <p v-if="!selected.evidence.length" class="muted">没有附件。</p>
          <ul v-else class="management-attachments">
            <li v-for="file in selected.evidence" :key="file.fileId">
              <template v-if="file.status === 'READY' && file.url">
                <img
                  v-loading-image
                  v-if="file.contentType.startsWith('image/')"
                  :src="file.thumbnailUrl || file.url"
                  alt="售后凭证"
                />
                <a :href="file.url" target="_blank" rel="noopener noreferrer"
                  >查看授权附件 {{ file.fileId }}</a
                >
              </template>
              <span v-else
                >{{ file.fileId }} · {{ file.status }} · 非 READY 文件不可读取或引用</span
              >
            </li>
          </ul>
          <p class="muted">附件链接失效时，请使用上方“重新读取详情与附件链接”更新访问链接。</p>
        </section>
        <section v-if="selected.inspectionEvidence.length" class="management-section">
          <h3>本店验货凭证</h3>
          <ul class="management-attachments">
            <li v-for="file in selected.inspectionEvidence" :key="file.fileId">
              <template v-if="file.status === 'READY' && file.url">
                <img
                  v-loading-image
                  v-if="file.contentType.startsWith('image/')"
                  :src="file.thumbnailUrl || file.url"
                  alt="本店验货凭证"
                />
                <a :href="file.url" target="_blank" rel="noopener noreferrer">
                  查看授权验货凭证 {{ file.fileId }}
                </a>
                <span v-if="file.expiresAt" class="muted">
                  链接有效至 {{ formatChinaTime(file.expiresAt) }}
                </span>
              </template>
              <span v-else>{{ file.fileId }} · {{ file.status }} · 当前不可读取或引用</span>
            </li>
          </ul>
          <p class="muted">链接过期后重新读取售后详情以获取新的授权链接。</p>
        </section>
        <section v-if="selected.returnAddress" class="management-section">
          <h3>审核时固定的退货地址快照</h3>
          <p>{{ selected.returnAddress.consignee }} · {{ selected.returnAddress.mobile }}</p>
          <p>
            {{ selected.returnAddress.province }} {{ selected.returnAddress.city }}
            {{ selected.returnAddress.area }} {{ selected.returnAddress.addr }}
          </p>
          <p>
            地址编号 {{ selected.returnAddress.addrId }} · 地址版本
            {{ selected.returnAddress.version }}
          </p>
        </section>
        <section v-if="selected.returnInfo" class="management-section">
          <h3>消费者寄回信息</h3>
          <p>
            {{ selected.returnInfo.method === 'PICKUP' ? 'TEST 预约取件' : '自行寄回' }} ·
            {{ selected.returnInfo.carrierCode || '承运商未提供' }} ·
            {{ selected.returnInfo.trackingNumber || '运单未提供' }}
          </p>
        </section>
        <section class="management-section">
          <h3>退款与库存结果</h3>
          <p v-if="selected.refundId">
            <template v-if="selected.refundId.startsWith('zero-')">零金额权益结算</template>
            <template v-else>退款编号 {{ selected.refundId }}</template>
          </p>
          <p v-if="selected.refundId?.startsWith('zero-')" class="muted">
            该记录为零现金权益结算，不会创建渠道退款单。
          </p>
          <p>售后状态：{{ statusLabel(selected.status) }}。退款处理中不表示退款已成功。</p>
          <p v-if="selected.status === 'COMPLETED'">后端已将该售后记录置为完成。</p>
          <button
            v-if="hasProviderRefund(selected.refundId)"
            class="button"
            :disabled="refundLoading || refundSaving"
            @click="loadRefund()"
          >
            {{ refundLoading ? '正在查询…' : '查询原退款单' }}
          </button>
          <p v-if="refundError" class="field-error" role="alert">{{ refundError }}</p>
          <template v-if="refund">
            <p>退款状态：{{ refund.status }} · {{ formatCnyFee(refund.amountFee) }}</p>
            <p v-if="refund.failureReason">渠道原因：{{ refund.failureReason }}</p>
            <p
              v-if="['PENDING', 'UNKNOWN'].includes(refund.marketingCompensationStatus || '')"
              role="status"
            >
              积分和优惠券权益正在恢复，请查询原退款结果。
            </p>
            <p v-else-if="refund.marketingCompensationStatus === 'COMPLETED'">
              已返还积分 {{ refund.refundedPoints }}，撤销奖励积分
              {{ refund.reversedRewardPoints }}，返还优惠券
              {{ refund.returnedCouponIds?.length }} 张。
            </p>
            <p v-if="refund.completedAt">完成时间：{{ formatChinaTime(refund.completedAt) }}</p>
            <p v-if="['UNKNOWN', 'PENDING', 'PROCESSING'].includes(refund.status)" role="status">
              原退款结果尚未确认，请继续查询；当前不能再次发起退款。
            </p>
            <button
              v-if="refund.status === 'FAILED' && context.can('refund:retry')"
              class="button"
              :disabled="refundLoading || refundSaving"
              @click="retryRefund"
            >
              {{ refundSaving ? '正在恢复…' : pendingRefund ? '恢复原退款重试' : '重试原退款单' }}
            </button>
          </template>
        </section>
        <section class="management-section">
          <h3>售后进度</h3>
          <ol class="management-timeline">
            <li v-for="(event, index) in selected.timeline" :key="`${event.code}:${index}`">
              <time>{{ formatChinaTime(event.time) }}</time><strong>{{ event.title }}</strong>
              <p>{{ event.content }}</p>
            </li>
          </ol>
        </section>
      </article>

      <div v-if="canReview" class="admin-surface management-action">
        <h3>审核售后申请</h3>
        <p class="muted">同意退货后，该申请使用审核时确认的退货地址。审核通过不代表退款成功。</p>
        <p class="muted">可执行的操作由当前权限和售后状态决定，提交前会再次核验。</p>
        <label
          >审核结果<select v-model="decision">
            <option value="APPROVE">同意</option>
            <option value="REJECT">驳回</option>
          </select></label
        >
        <label
          >{{ decision === 'REJECT' ? '驳回理由' : '审核说明'
          }}<textarea v-model="decisionReason" maxlength="500" rows="3" />
        </label>
        <p v-if="actionError" class="field-error" role="alert">{{ actionError }}</p>
        <button
          class="button primary"
          :disabled="saving || Boolean(pending[`review:${selected.aftersaleId}`])"
          @click="submitAftersaleDecision()"
        >
          {{ saving ? '正在提交…' : '提交审核' }}
        </button>
        <button
          v-if="pending[`review:${selected.aftersaleId}`]"
          class="button"
          :disabled="saving"
          @click="recoverDecision('review')"
        >
          恢复本次审核
        </button>
      </div>

      <div v-if="canInspect" class="admin-surface management-action">
        <h3>退货验货</h3>
        <label
          ><input type="checkbox" v-model="receiptConfirmed" />确认本次售后所列商品均已收到</label
        >
        <p class="merchant-warning">
          当前服务端仅接受每行收到数量等于申请数量；缺件实收数量的合同与校验仍待后端修正。此处展示真实数量输入和边界，服务端错误不会被改写为成功。
        </p>
        <div
          v-for="(line, index) in receivedQuantities"
          :key="line.orderItemId"
          class="inspection-row"
        >
          <strong
            >订单明细 {{ line.orderItemId }} · 申请 {{ selected.items[index]?.quantity }} 件</strong
          >
          <label
            >实际收到数量<input
              v-model.number="line.quantity"
              type="number"
              min="1"
              :max="selected.items[index]?.quantity"
              step="1"
          /></label>
          <label
            >其中可再售数量<input
              v-model.number="line.resellableQuantity"
              :aria-label="`明细${line.orderItemId}可再售数量`"
              type="number"
              min="0"
              :max="line.quantity"
              step="1"
          /></label>
        </div>
        <label>验货说明<textarea v-model="inspectionRemark" maxlength="500" rows="3" /></label>
        <label>
          上传本店验货凭证
          <input
            type="file"
            accept="image/jpeg,image/png,image/webp,video/mp4"
            multiple
            :disabled="
              inspectionUploading || saving || Boolean(pending[`inspect:${selected.aftersaleId}`])
            "
            @change="uploadInspectionSelection"
          />
        </label>
        <p class="muted">
          凭证使用商家专属 AFTERSALE_INSPECTION 场景并绑定当前售后。只有服务端确认 READY
          的文件会随验货提交；预览和文件名不会代替真实 fileId。
        </p>
        <ul v-if="inspectionUploads.length" class="management-attachments inspection-upload-list">
          <li v-for="file in inspectionUploads" :key="file.fileId">
            <span>{{ file.name }} · {{ file.fileId }} · {{ file.status }}</span>
            <span v-if="file.reason" class="field-error">安全检查说明：{{ file.reason }}</span>
            <button
              v-if="
                file.status === 'PROCESSING' ||
                file.status === 'UNKNOWN' ||
                file.status === 'UPLOADING'
              "
              type="button"
              class="button"
              :disabled="inspectionRefreshingIds.includes(file.fileId)"
              @click="refreshInspectionFile(file.fileId)"
            >
              {{ inspectionRefreshingIds.includes(file.fileId) ? '查询中…' : '刷新状态' }}
            </button>
            <button
              type="button"
              class="button"
              :disabled="
                inspectionUploading || saving || Boolean(pending[`inspect:${selected.aftersaleId}`])
              "
              @click="removeInspectionUpload(file.fileId)"
            >
              从本次验货移除
            </button>
          </li>
        </ul>
        <p v-if="inspectionUploading" role="status">正在上传并提交文件安全检查…</p>
        <p v-if="inspectionUploadError" class="field-error" role="alert">
          {{ inspectionUploadError }}
        </p>
        <p v-if="actionError" class="field-error" role="alert">{{ actionError }}</p>
        <button
          class="button primary"
          :disabled="
            saving ||
            !receiptConfirmed ||
            inspectionUploading ||
            inspectionUploads.some((file) => file.status !== 'READY') ||
            Boolean(pending[`inspect:${selected.aftersaleId}`])
          "
          @click="submitInspection()"
        >
          {{ saving ? '正在提交…' : '提交验货结果' }}
        </button>
        <button
          v-if="pending[`inspect:${selected.aftersaleId}`]"
          class="button"
          :disabled="saving"
          @click="recoverDecision('inspect')"
        >
          恢复本次验货
        </button>
      </div>

      <div
        v-if="
          (!canReview &&
            context.can('aftersale:review') &&
            pending[`review:${selected.aftersaleId}`]) ||
          (!canInspect &&
            context.can('aftersale:inspect') &&
            pending[`inspect:${selected.aftersaleId}`])
        "
        class="admin-surface management-action"
      >
        <h3>恢复未确认操作</h3>
        <p class="muted">
          当前售后状态已有变化。恢复只使用已保存的原请求，不会创建新的审核或验货。
        </p>
        <button
          v-if="
            !canReview &&
            context.can('aftersale:review') &&
            pending[`review:${selected.aftersaleId}`]
          "
          class="button"
          :disabled="saving"
          @click="recoverDecision('review')"
        >
          恢复本次审核
        </button>
        <button
          v-if="
            !canInspect &&
            context.can('aftersale:inspect') &&
            pending[`inspect:${selected.aftersaleId}`]
          "
          class="button"
          :disabled="saving"
          @click="recoverDecision('inspect')"
        >
          恢复本次验货
        </button>
      </div>

      <p v-if="notice" class="inline-notice" role="status">{{ notice }}</p>
      <p v-if="actionError && !canReview && !canInspect" class="field-error" role="alert">
        {{ actionError }}
      </p>
    </template>

    <template v-if="returnAddressReadable">
      <section class="admin-surface management-address">
        <div class="admin-page-heading">
          <div>
            <h2>本店退货地址</h2>
            <p class="muted">本店单例设置。已经批准寄回的售后保留原地址快照。</p>
          </div>
          <button class="button" :disabled="addressLoading" @click="load">刷新地址</button>
        </div>
        <p v-if="addressError" class="field-error" role="alert">{{ addressError }}</p>
        <p v-else-if="addressLoading || (loading && !address)" role="status">正在读取店铺地址…</p>
        <p v-else-if="address" class="muted">
          当前地址 {{ address.consignee }} · {{ address.mobile }} · {{ address.province }}
          {{ address.city }} {{ address.area }} {{ address.addr }} · 版本 {{ address.version }}
        </p>
        <p v-else-if="!addressError" class="muted">本店尚未设置退货地址。</p>
        <form
          v-if="!loading && !addressLoading && !addressError && context.can('shop:write')"
          class="management-address-form"
          @submit.prevent="saveAddress"
        >
          <label
            >收件人<input v-model="addressForm.consignee" required minlength="2" maxlength="20"
          /></label>
          <label
            >联系电话<input
              v-model="addressForm.mobile"
              required
              inputmode="tel"
              pattern="1[3-9][0-9]{9}"
              maxlength="11"
          /></label>
          <label
            >省份<select :value="addressForm.provinceId" required @change="selectProvince">
              <option value="">选择省份</option>
              <option v-for="item in provinces" :key="item.areaId" :value="item.areaId">
                {{ item.name }}
              </option>
            </select></label
          >
          <label
            >城市<select
              :value="addressForm.cityId"
              required
              :disabled="!cities.length"
              @change="selectCity"
            >
              <option value="">选择城市</option>
              <option v-for="item in cities" :key="item.areaId" :value="item.areaId">
                {{ item.name }}
              </option>
            </select></label
          >
          <label
            >区县<select
              :value="addressForm.areaId"
              required
              :disabled="!districts.length"
              @change="selectDistrict"
            >
              <option value="">选择区县</option>
              <option v-for="item in districts" :key="item.areaId" :value="item.areaId">
                {{ item.name }}
              </option>
            </select></label
          >
          <label class="address-wide"
            >详细地址<textarea
              v-model="addressForm.addr"
              required
              minlength="5"
              maxlength="100"
              rows="2"
            />
          </label>
          <label
            >邮编<input
              v-model="addressForm.postCode"
              inputmode="numeric"
              maxlength="6"
              pattern="[0-9]{0,6}"
          /></label>
          <input type="hidden" :value="addressForm.version" />
          <p class="muted address-wide">
            保存后的地址用于后续退货申请，已经批准寄回的申请继续使用原地址。
          </p>
          <p v-if="addressError" class="field-error address-wide" role="alert">
            {{ addressError }}
          </p>
          <p v-if="addressNotice" class="inline-notice address-wide" role="status">
            {{ addressNotice }}
          </p>
          <button class="button primary" :disabled="addressSaving || !validReturnAddress()">
            {{ addressSaving ? '正在保存…' : '保存店铺退货地址' }}
          </button>
        </form>
        <p v-else-if="!context.can('shop:write')" class="merchant-warning" role="status">
          当前会话没有 shop:write，地址保持只读。
        </p>
      </section>
    </template>
  </section>
</template>

<style scoped>
.management-resource {
  display: grid;
  gap: 1rem;
}
.management-card,
.management-detail,
.management-address,
.management-action {
  padding: 1rem;
}
.management-card header,
.management-detail header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 1rem;
}
.management-card header > div,
.management-detail header > div {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 0.65rem;
}
.management-card p {
  margin: 0.45rem 0;
  overflow-wrap: anywhere;
}
.management-list {
  display: grid;
  gap: 0.75rem;
}
.status-chip {
  border-radius: 999px;
  padding: 0.2rem 0.65rem;
  background: #eef2f6;
  font-size: 0.85rem;
}
.management-detail h2 {
  margin: 0.1rem 0;
}
.management-facts {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0.8rem 1.5rem;
}
.management-facts div {
  min-width: 0;
}
.management-facts dt {
  color: #667085;
  font-size: 0.9rem;
}
.management-facts dd {
  margin: 0.2rem 0 0;
  overflow-wrap: anywhere;
}
.management-section {
  border-top: 1px solid #e6e9ed;
  padding-top: 0.75rem;
  margin-top: 0.75rem;
}
.management-section h3,
.management-action h3,
.management-address h2 {
  margin: 0.25rem 0 0.7rem;
}
.management-attachments {
  display: flex;
  flex-wrap: wrap;
  gap: 0.8rem;
  padding: 0;
  list-style: none;
}
.management-attachments li {
  display: grid;
  gap: 0.35rem;
  max-width: 16rem;
  overflow-wrap: anywhere;
}
.management-attachments img {
  max-width: 12rem;
  max-height: 10rem;
  object-fit: contain;
  border: 1px solid #ddd;
  border-radius: 0.4rem;
}
.management-timeline {
  display: grid;
  gap: 0.8rem;
  padding-left: 1.25rem;
}
.management-timeline li time,
.management-timeline li strong {
  display: block;
}
.management-timeline li p {
  margin: 0.2rem 0;
  overflow-wrap: anywhere;
}
.management-action {
  display: grid;
  gap: 0.75rem;
}
.management-action label,
.management-address-form label {
  display: grid;
  gap: 0.3rem;
}
.management-action input,
.management-action textarea,
.management-action select,
.management-address-form input,
.management-address-form textarea,
.management-address-form select {
  min-width: 0;
  width: 100%;
}
.inspection-row {
  display: grid;
  grid-template-columns: 1.5fr 1fr 1fr;
  gap: 0.75rem;
  align-items: end;
  padding: 0.65rem 0;
  border-top: 1px solid #eee;
}
.management-address-form {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 0.75rem;
}
.address-wide {
  grid-column: 1 / -1;
}
.management-back {
  justify-content: space-between;
}
@media (max-width: 700px) {
  .management-facts,
  .management-address-form,
  .inspection-row {
    grid-template-columns: 1fr;
  }
  .management-card header,
  .management-detail header {
    display: grid;
  }
  .management-back {
    align-items: start;
  }
}
</style>
