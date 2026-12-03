<script setup lang="ts">
import { computed, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ApiError, errorMessage, operationState } from '../api/client'
import { tradeApi, type Address, type AddressWriteInput, type Area } from '../api/trade'
import { useSession } from '../stores/session'
import { siteStorageKey } from '../lib/site'
import PageState from '../components/PageState.vue'

const session = useSession()
const route = useRoute()
const addresses = ref<Address[]>([])
const provinces = ref<Area[]>([])
const cities = ref<Area[]>([])
const districts = ref<Area[]>([])
const loading = ref(true)
const busy = ref(false)
const error = ref('')
const notice = ref('')
const editorOpen = ref(false)
const editorError = ref('')
const pendingDeleteId = ref('')
const writeUnconfirmed = ref(false)
const recoveryVerified = ref(false)
const form = reactive({
  addrId: '' as string,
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
  postCode: '',
  isDefault: 0 as 0 | 1,
})
const editing = computed(() => Boolean(form.addrId))
const atLimit = computed(() => addresses.value.length >= 10)
let listController: AbortController | undefined
const areaControllers: Array<AbortController | undefined> = []
let disposed = false
let contextGeneration = 0
let editorRevision = 0

const ownerContext = () => `${session.accessToken}:${contextGeneration}`

function recoveryKey() {
  // This browser marker contains no address, request body, or raw access token.
  let fingerprint = 0x811c9dc5
  for (const character of session.accessToken)
    fingerprint = Math.imul(fingerprint ^ character.charCodeAt(0), 0x01000193) >>> 0
  return siteStorageKey(`address.writeUnconfirmed.${session.accessToken.length}-${fingerprint}`)
}

function current(owner: string, path: string) {
  return !disposed && owner === ownerContext() && path === route.fullPath
}

function cancelAreaRequests(from = 0) {
  for (let index = from; index < areaControllers.length; index++) {
    areaControllers[index]?.abort()
    areaControllers[index] = undefined
  }
}

function resetForm() {
  editorRevision++
  Object.assign(form, {
    addrId: '',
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
    postCode: '',
    isDefault: addresses.value.length ? 0 : 1,
  })
  provinces.value = []
  cities.value = []
  districts.value = []
  cancelAreaRequests()
  editorError.value = ''
}

async function refreshAddresses(owner = ownerContext(), path = route.fullPath) {
  listController?.abort()
  const controller = new AbortController()
  listController = controller
  loading.value = true
  error.value = ''
  try {
    const rows = await tradeApi.addresses(controller.signal)
    if (!current(owner, path) || controller.signal.aborted) return false
    addresses.value = rows
    if (writeUnconfirmed.value) recoveryVerified.value = true
    return true
  } catch (reason) {
    if (current(owner, path) && !controller.signal.aborted) {
      error.value = errorMessage(reason)
      if (writeUnconfirmed.value) recoveryVerified.value = false
    }
    return false
  } finally {
    if (current(owner, path) && !controller.signal.aborted) loading.value = false
  }
}

async function load() {
  const owner = ownerContext()
  const path = route.fullPath
  addresses.value = []
  notice.value = ''
  const refreshed = await refreshAddresses(owner, path)
  if (current(owner, path) && writeUnconfirmed.value)
    notice.value = refreshed
      ? '地址列表已重新读取，请先核对上次操作的结果，再确认继续操作。'
      : '上次写入结果仍未核对，地址刷新失败；请继续查询，暂不能再次写入。'
}

async function loadAreas(slot: 0 | 1 | 2, parentId: string, owner: string, path: string) {
  const revision = editorRevision
  areaControllers[slot]?.abort()
  const controller = new AbortController()
  areaControllers[slot] = controller
  try {
    const rows = await tradeApi.areas(parentId, controller.signal)
    if (
      !current(owner, path) ||
      controller.signal.aborted ||
      !editorOpen.value ||
      revision !== editorRevision
    )
      return
    if (slot === 0) provinces.value = rows
    else if (slot === 1) cities.value = rows
    else districts.value = rows
  } catch (reason) {
    if (
      !controller.signal.aborted &&
      current(owner, path) &&
      editorOpen.value &&
      revision === editorRevision
    )
      editorError.value = errorMessage(reason)
  }
}

async function openCreate() {
  if (busy.value || writeUnconfirmed.value || atLimit.value) return
  resetForm()
  editorOpen.value = true
  const owner = ownerContext()
  const path = route.fullPath
  await loadAreas(0, '0', owner, path)
}

async function openEdit(address: Address) {
  if (busy.value || writeUnconfirmed.value) return
  resetForm()
  Object.assign(form, {
    addrId: address.addrId,
    version: address.version,
    consignee: address.consignee,
    mobile: address.mobile,
    provinceId: address.provinceId || '',
    cityId: address.cityId || '',
    areaId: address.areaId || '',
    province: address.provinceId ? address.province : '',
    city: address.cityId ? address.city : '',
    area: address.areaId ? address.area : '',
    addr: address.addr,
    postCode: address.postCode,
    isDefault: Number(address.isDefault) === 1 ? 1 : 0,
  })
  editorOpen.value = true
  const owner = ownerContext()
  const path = route.fullPath
  const revision = editorRevision
  const isCurrentEditor = () =>
    current(owner, path) && editorOpen.value && revision === editorRevision
  await loadAreas(0, '0', owner, path)
  if (!isCurrentEditor()) return
  if (!provinces.value.some((area) => area.areaId === form.provinceId)) {
    form.provinceId = ''
    form.cityId = ''
    form.areaId = ''
    form.province = ''
    form.city = ''
    form.area = ''
    return
  }
  if (form.provinceId) {
    await loadAreas(1, form.provinceId, owner, path)
    if (!isCurrentEditor()) return
    if (!cities.value.some((area) => area.areaId === form.cityId)) {
      form.cityId = ''
      form.areaId = ''
      form.city = ''
      form.area = ''
      return
    }
  }
  if (form.cityId) {
    await loadAreas(2, form.cityId, owner, path)
    if (!isCurrentEditor()) return
    if (!districts.value.some((area) => area.areaId === form.areaId)) {
      form.areaId = ''
      form.area = ''
    }
  }
}

function closeEditor() {
  editorOpen.value = false
  resetForm()
}

function selectedName(options: Area[], id: string) {
  return options.find((option) => option.areaId === id)?.name || ''
}

async function changeProvince() {
  editorRevision++
  form.province = selectedName(provinces.value, form.provinceId)
  form.cityId = ''
  form.areaId = ''
  form.city = ''
  form.area = ''
  cities.value = []
  districts.value = []
  cancelAreaRequests(1)
  if (form.provinceId) await loadAreas(1, form.provinceId, ownerContext(), route.fullPath)
}

async function changeCity() {
  editorRevision++
  form.city = selectedName(cities.value, form.cityId)
  form.areaId = ''
  form.area = ''
  districts.value = []
  cancelAreaRequests(2)
  if (form.cityId) await loadAreas(2, form.cityId, ownerContext(), route.fullPath)
}

function changeDistrict() {
  editorRevision++
  form.area = selectedName(districts.value, form.areaId)
}

function inputBody(): AddressWriteInput {
  return {
    consignee: form.consignee.trim(),
    mobile: form.mobile.trim(),
    provinceId: form.provinceId,
    cityId: form.cityId,
    areaId: form.areaId,
    province: form.province,
    city: form.city,
    area: form.area,
    addr: form.addr.trim(),
    postCode: form.postCode.trim(),
    isDefault: form.isDefault,
  }
}

function isVersionConflict(reason: unknown) {
  return reason instanceof ApiError && (reason.status === 409 || reason.code === 'VERSION_CONFLICT')
}

async function recoverConflict(owner: string, path: string) {
  editorOpen.value = false
  pendingDeleteId.value = ''
  resetForm()
  const refreshed = await refreshAddresses(owner, path)
  if (current(owner, path))
    notice.value = refreshed
      ? '地址已被其他操作修改，列表已刷新。请重新核对地址后再编辑或操作。'
      : '地址已被其他操作修改，但刷新失败；请重新加载并核对后再操作。'
}

async function recoverUnknown(owner: string, path: string) {
  writeUnconfirmed.value = true
  recoveryVerified.value = false
  sessionStorage.setItem(recoveryKey(), '1')
  closeEditor()
  pendingDeleteId.value = ''
  const refreshed = await refreshAddresses(owner, path)
  if (current(owner, path))
    notice.value = refreshed
      ? '写入结果暂未确认，地址列表已重新读取；请核对是否已保存，再确认继续操作。'
      : '写入结果仍未核对，地址刷新失败；请继续查询，暂不能再次写入。'
}

function confirmRecovered() {
  if (busy.value || loading.value || !recoveryVerified.value) return
  sessionStorage.removeItem(recoveryKey())
  writeUnconfirmed.value = false
  recoveryVerified.value = false
  notice.value = '已确认核对当前地址列表，可以继续操作。'
}

async function save() {
  if (busy.value || writeUnconfirmed.value || !editorOpen.value) return
  if (
    !form.provinceId ||
    !form.cityId ||
    !form.areaId ||
    !form.province ||
    !form.city ||
    !form.area
  ) {
    editorError.value = '请逐级选择省、市和区县。'
    return
  }
  const owner = ownerContext()
  const path = route.fullPath
  busy.value = true
  editorError.value = ''
  notice.value = ''
  const wasEditing = editing.value
  const body = inputBody()
  try {
    if (editing.value) {
      await tradeApi.updateAddress({ ...body, addrId: form.addrId, version: form.version })
    } else {
      await tradeApi.createAddress(body)
    }
    if (!current(owner, path)) return
    closeEditor()
    notice.value = wasEditing ? '地址已保存。' : '地址已新增。'
    await refreshAddresses(owner, path)
  } catch (reason) {
    if (!current(owner, path)) return
    if (isVersionConflict(reason)) {
      await recoverConflict(owner, path)
    } else {
      editorError.value = errorMessage(reason)
      if (operationState(reason) === 'UNKNOWN' || operationState(reason) === 'PROCESSING') {
        await recoverUnknown(owner, path)
      }
    }
  } finally {
    if (current(owner, path)) busy.value = false
  }
}

async function setDefault(address: Address) {
  if (busy.value || writeUnconfirmed.value) return
  if (address.unavailableReason || !address.provinceId || !address.cityId || !address.areaId) {
    notice.value = address.unavailableReason || '请先编辑并重新选择此地址的完整地区信息。'
    return
  }
  const owner = ownerContext()
  const path = route.fullPath
  busy.value = true
  notice.value = ''
  try {
    await tradeApi.updateAddress({
      addrId: address.addrId,
      version: address.version,
      consignee: address.consignee,
      mobile: address.mobile,
      provinceId: address.provinceId,
      cityId: address.cityId,
      areaId: address.areaId,
      province: address.province,
      city: address.city,
      area: address.area,
      addr: address.addr,
      postCode: address.postCode,
      isDefault: 1,
    })
    if (!current(owner, path)) return
    notice.value = '默认地址已更新。'
    await refreshAddresses(owner, path)
  } catch (reason) {
    if (!current(owner, path)) return
    if (isVersionConflict(reason)) await recoverConflict(owner, path)
    else {
      notice.value = errorMessage(reason)
      if (operationState(reason) === 'UNKNOWN' || operationState(reason) === 'PROCESSING') {
        await recoverUnknown(owner, path)
      }
    }
  } finally {
    if (current(owner, path)) busy.value = false
  }
}

async function remove(address: Address) {
  if (busy.value || writeUnconfirmed.value || Number(address.isDefault) === 1) return
  if (pendingDeleteId.value !== address.addrId) {
    pendingDeleteId.value = address.addrId
    return
  }
  const owner = ownerContext()
  const path = route.fullPath
  busy.value = true
  notice.value = ''
  try {
    await tradeApi.deleteAddress(address.addrId, address.version)
    if (!current(owner, path)) return
    pendingDeleteId.value = ''
    notice.value = '地址已删除。'
    await refreshAddresses(owner, path)
  } catch (reason) {
    if (!current(owner, path)) return
    if (isVersionConflict(reason)) await recoverConflict(owner, path)
    else {
      pendingDeleteId.value = ''
      notice.value = errorMessage(reason)
      if (operationState(reason) === 'UNKNOWN' || operationState(reason) === 'PROCESSING') {
        await recoverUnknown(owner, path)
      }
    }
  } finally {
    if (current(owner, path)) busy.value = false
  }
}

watch(
  () => [session.accessToken, route.fullPath] as const,
  () => {
    contextGeneration++
    listController?.abort()
    cancelAreaRequests()
    addresses.value = []
    loading.value = false
    error.value = ''
    notice.value = ''
    editorOpen.value = false
    pendingDeleteId.value = ''
    busy.value = false
    writeUnconfirmed.value = sessionStorage.getItem(recoveryKey()) === '1'
    recoveryVerified.value = false
    resetForm()
    if (session.accessToken) void load()
  },
  { immediate: true },
)

onUnmounted(() => {
  disposed = true
  listController?.abort()
  cancelAreaRequests()
})
</script>

<template>
  <nav class="breadcrumb" aria-label="当前位置">
    <RouterLink to="/">首页</RouterLink><span>/</span><span>收货地址</span>
  </nav>
  <div class="surface-heading">
    <h1>收货地址</h1>
    <RouterLink v-if="route.query.from === 'checkout'" to="/checkout" class="button"
      >返回结算</RouterLink
    >
  </div>
  <p v-if="notice" class="address-notice" role="status">{{ notice }}</p>
  <section v-if="writeUnconfirmed" class="address-notice" role="status">
    <p>上次地址写入结果尚待核对。请先查询列表，确认后再继续修改地址。</p>
    <button class="button" :disabled="busy || loading" @click="load">查询地址列表</button>
    <button
      class="button"
      :disabled="busy || loading || !recoveryVerified"
      @click="confirmRecovered"
    >
      已核对，继续操作
    </button>
  </section>
  <p v-if="loading" role="status">正在加载地址…</p>
  <PageState v-else-if="error" title="地址暂时无法加载" :message="error" error @retry="load" />
  <template v-else>
    <section class="address-toolbar" aria-label="地址操作">
      <p>地址归当前登录账号所有，最多保存 10 条。默认地址不能直接删除。</p>
      <button
        class="button primary"
        :disabled="busy || writeUnconfirmed || atLimit"
        @click="openCreate"
      >
        新增地址
      </button>
    </section>
    <p v-if="atLimit" class="muted" role="status">
      已达到 10 条地址上限，请先删除可删除的非默认地址。
    </p>
    <PageState v-if="!addresses.length" title="暂无收货地址" />
    <article v-for="address in addresses" :key="address.addrId" class="trade-section address-card">
      <header class="address-card-heading">
        <div>
          <h2>{{ address.consignee }}</h2>
          <span v-if="Number(address.isDefault) === 1" class="order-state">默认地址</span>
        </div>
        <span class="muted">版本 {{ address.version }}</span>
      </header>
      <p>{{ address.mobile }}</p>
      <p class="public-content">
        {{ address.province }} {{ address.city }} {{ address.area }} {{ address.addr }}
      </p>
      <p v-if="address.postCode" class="muted">邮编 {{ address.postCode }}</p>
      <p v-if="address.unavailableReason" class="field-error" role="status">
        {{ address.unavailableReason }}
      </p>
      <div class="address-actions">
        <button class="text-button" :disabled="busy || writeUnconfirmed" @click="openEdit(address)">
          编辑
        </button>
        <button
          v-if="Number(address.isDefault) !== 1"
          class="text-button"
          :disabled="busy || writeUnconfirmed"
          @click="setDefault(address)"
        >
          设为默认
        </button>
        <button
          class="text-button danger-action"
          :disabled="
            busy ||
            writeUnconfirmed ||
            Number(address.isDefault) === 1 ||
            pendingDeleteId === address.addrId
          "
          :title="
            Number(address.isDefault) === 1
              ? '默认地址不能直接删除，请先设置其他默认地址。'
              : undefined
          "
          @click="remove(address)"
        >
          删除
        </button>
        <template v-if="pendingDeleteId === address.addrId">
          <button class="text-button" :disabled="busy" @click="pendingDeleteId = ''">取消</button>
          <button class="button danger-button" :disabled="busy" @click="remove(address)">
            确认删除
          </button>
        </template>
      </div>
      <p v-if="pendingDeleteId === address.addrId" class="muted" role="status">
        删除后无法恢复，请确认后继续。
      </p>
      <p v-if="Number(address.isDefault) === 1" class="muted">
        默认地址不能直接取消默认或删除；请先将其他地址设为默认。
      </p>
    </article>

    <section
      v-if="editorOpen"
      class="address-editor trade-section"
      role="dialog"
      aria-modal="true"
      :aria-label="editing ? '编辑收货地址' : '新增收货地址'"
    >
      <header class="address-card-heading">
        <h2>{{ editing ? '编辑收货地址' : '新增收货地址' }}</h2>
        <button class="text-button" type="button" :disabled="busy" @click="closeEditor">
          关闭
        </button>
      </header>
      <p v-if="editorError" class="field-error" role="alert">{{ editorError }}</p>
      <p v-if="editing && !form.provinceId" class="muted" role="status">
        此历史地址没有完整地区编号；请选择省、市和区县后才能保存。
      </p>
      <form class="address-form" @submit.prevent="save">
        <label
          >收货人
          <input
            v-model="form.consignee"
            required
            minlength="2"
            maxlength="20"
            autocomplete="name"
          />
        </label>
        <label
          >手机号
          <input
            v-model="form.mobile"
            required
            type="tel"
            inputmode="numeric"
            pattern="1[3-9][0-9]{9}"
            maxlength="11"
            autocomplete="tel"
          />
        </label>
        <div class="region-fields">
          <label
            >省份
            <select v-model="form.provinceId" required aria-label="省份" @change="changeProvince">
              <option value="" disabled>请选择省份</option>
              <option v-for="area in provinces" :key="area.areaId" :value="area.areaId">
                {{ area.name }}
              </option>
            </select>
          </label>
          <label
            >城市
            <select
              v-model="form.cityId"
              required
              aria-label="城市"
              :disabled="!form.provinceId"
              @change="changeCity"
            >
              <option value="" disabled>请选择城市</option>
              <option v-for="area in cities" :key="area.areaId" :value="area.areaId">
                {{ area.name }}
              </option>
            </select>
          </label>
          <label
            >区县
            <select
              v-model="form.areaId"
              required
              aria-label="区县"
              :disabled="!form.cityId"
              @change="changeDistrict"
            >
              <option value="" disabled>请选择区县</option>
              <option v-for="area in districts" :key="area.areaId" :value="area.areaId">
                {{ area.name }}
              </option>
            </select>
          </label>
        </div>
        <label
          >详细地址
          <textarea
            v-model="form.addr"
            required
            minlength="5"
            maxlength="100"
            rows="3"
            autocomplete="street-address"
          />
        </label>
        <label
          >邮政编码（选填）
          <input v-model="form.postCode" inputmode="numeric" pattern="[0-9]{6}" maxlength="6" />
        </label>
        <label class="address-default-toggle">
          <input
            v-model.number="form.isDefault"
            type="checkbox"
            :true-value="1"
            :false-value="0"
            :disabled="
              busy ||
              (editing &&
                Number(addresses.find((address) => address.addrId === form.addrId)?.isDefault) ===
                  1)
            "
          />
          设为默认收货地址
        </label>
        <p
          v-if="
            editing &&
            Number(addresses.find((address) => address.addrId === form.addrId)?.isDefault) === 1
          "
          class="muted"
        >
          当前默认地址不能直接取消默认，请在另一条地址上执行“设为默认”。
        </p>
        <footer class="address-editor-actions">
          <button class="button" type="button" :disabled="busy" @click="closeEditor">取消</button>
          <button class="button primary" :disabled="busy">
            {{ busy ? '正在保存…' : '保存地址' }}
          </button>
        </footer>
      </form>
    </section>
  </template>
</template>

<style scoped>
.address-toolbar,
.address-card-heading,
.address-actions,
.address-editor-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.address-toolbar {
  margin: 16px 0;
}
.address-toolbar p {
  margin: 0;
  color: var(--muted);
}
.address-card-heading h2 {
  display: inline;
  margin: 0 10px 0 0;
  font-size: 18px;
}
.address-card-heading > div {
  display: flex;
  align-items: center;
  gap: 10px;
}
.address-card {
  margin: 14px 0;
}
.address-actions {
  justify-content: flex-start;
  flex-wrap: wrap;
  margin-top: 12px;
}
.danger-action {
  color: var(--error);
}
.danger-button {
  background: var(--error);
  color: #fff;
}
.address-notice {
  padding: 12px 14px;
  border-radius: var(--radius-sm);
  background: var(--brand-soft);
}
.address-editor {
  margin-top: 18px;
}
.address-form {
  display: grid;
  gap: 14px;
  margin-top: 16px;
}
.address-form label {
  display: grid;
  gap: 6px;
}
.address-form input:not([type='checkbox']),
.address-form select,
.address-form textarea {
  width: 100%;
  min-height: 44px;
  padding: 10px 12px;
  border: 1px solid var(--field-border);
  border-radius: var(--radius-sm);
  color: var(--ink);
  background: #fff;
  font: inherit;
}
.address-form textarea {
  resize: vertical;
}
.region-fields {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
.address-default-toggle {
  display: flex !important;
  align-items: center;
  gap: 9px !important;
}
.address-editor-actions {
  justify-content: flex-end;
  margin-top: 4px;
}
@media (max-width: 600px) {
  .address-toolbar {
    align-items: flex-start;
    flex-direction: column;
  }
  .region-fields {
    grid-template-columns: 1fr;
  }
  .address-card-heading {
    align-items: flex-start;
  }
}
</style>
