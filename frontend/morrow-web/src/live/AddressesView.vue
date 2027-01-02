<script setup lang="ts">
import { computed, nextTick, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import 'element-plus/es/components/message-box/style/css'
import { Plus } from '../consumer/icons'
import { useSession } from '../stores/session'
import {
  addressApi,
  addressInput,
  type AddressInput,
  type ManagedAddress,
  type AreaOption,
} from '../api/addresses'
import { ApiError, errorMessage, operationState } from '../api/client'
import { siteStorageKey } from '../lib/site'
import { serviceIntentScope } from '../lib/service-intents'
import PageState from '../components/PageState.vue'

const session = useSession(),
  route = useRoute()
const addresses = ref<ManagedAddress[]>([]),
  loading = ref(true),
  error = ref(''),
  message = ref('')
const busy = ref(false),
  editing = ref(false),
  original = ref<ManagedAddress>()
const form = reactive({
  consignee: '',
  mobile: '',
  provinceId: '',
  cityId: '',
  areaId: '',
  addr: '',
  postCode: '',
  isDefault: false,
})
const fields = ref<Record<string, string>>({}),
  formError = ref('')
const options = reactive<AreaOption[][]>([[], [], []]),
  regionLoading = reactive([false, false, false]),
  regionErrors = reactive(['', '', ''])
const unknownKey = ref('')
const unknown = ref(false)
const locked = computed(
  () => !unknownKey.value || busy.value || unknown.value || loading.value || Boolean(error.value),
)
const regionsBusy = computed(() => regionLoading.some(Boolean))
let controller: AbortController | undefined,
  disposed = false,
  epoch = 0,
  editorEpoch = 0,
  confirming = false
const regionControllers: (AbortController | undefined)[] = []
const context = () => `${epoch}:${session.sessionId}`
const current = (owner: string) => !disposed && owner === context()
function closeEditor() {
  editorEpoch++
  regionControllers.forEach((controller) => controller?.abort())
  regionLoading.fill(false)
  editing.value = false
  original.value = undefined
  fields.value = {}
  formError.value = ''
  Object.assign(form, {
    consignee: '',
    mobile: '',
    provinceId: '',
    cityId: '',
    areaId: '',
    addr: '',
    postCode: '',
    isDefault: false,
  })
}
async function load() {
  controller?.abort()
  const request = new AbortController(),
    owner = context()
  controller = request
  loading.value = true
  error.value = ''
  try {
    const value = await addressApi.list(request.signal)
    if (current(owner) && !request.signal.aborted) addresses.value = value
  } catch (reason) {
    if (current(owner) && !request.signal.aborted) error.value = errorMessage(reason)
  } finally {
    if (current(owner) && !request.signal.aborted) loading.value = false
  }
}
async function fetchRegion(level: number, parent: string): Promise<boolean> {
  regionControllers[level]?.abort()
  const request = new AbortController(),
    owner = context(),
    edit = editorEpoch
  regionControllers[level] = request
  regionLoading[level] = true
  regionErrors[level] = ''
  try {
    const value = await addressApi.areas(parent, level, request.signal)
    if (!current(owner) || edit !== editorEpoch || request.signal.aborted) return false
    if (!value.length) throw new Error('该地区暂无下级地区，请重新选择或稍后重试。')
    options[level] = value
    return true
  } catch (reason) {
    if (current(owner) && edit === editorEpoch && !request.signal.aborted)
      regionErrors[level] = errorMessage(reason)
    return false
  } finally {
    if (current(owner) && edit === editorEpoch && !request.signal.aborted)
      regionLoading[level] = false
  }
}
async function openEditor(address?: ManagedAddress) {
  if (locked.value) return
  closeEditor()
  options.splice(0, 3, [], [], [])
  regionErrors.fill('')
  original.value = address
  if (address)
    Object.assign(form, {
      consignee: address.consignee,
      mobile: address.mobile,
      addr: address.addr,
      postCode: address.postCode,
      isDefault: address.isDefault === 1,
    })
  else form.isDefault = addresses.value.length === 0
  editing.value = true
  const edit = editorEpoch
  await nextTick()
  if (edit !== editorEpoch || disposed) return
  document.getElementById('address-name')?.focus()
  if (!(await fetchRegion(0, '0')) || edit !== editorEpoch) return
  if (
    address?.provinceId &&
    options[0]!.some((row) => row.areaId === address.provinceId && row.name === address.province)
  ) {
    form.provinceId = address.provinceId
    if (!(await fetchRegion(1, form.provinceId)) || edit !== editorEpoch) return
    if (
      address.cityId &&
      options[1]!.some((row) => row.areaId === address.cityId && row.name === address.city)
    ) {
      form.cityId = address.cityId
      if (!(await fetchRegion(2, form.cityId)) || edit !== editorEpoch) return
      if (options[2]!.some((row) => row.areaId === address.areaId && row.name === address.area))
        form.areaId = address.areaId || ''
    }
  }
}
async function changeProvince() {
  regionControllers[1]?.abort()
  regionControllers[2]?.abort()
  regionLoading[1] = regionLoading[2] = false
  form.cityId = form.areaId = ''
  options[1] = []
  options[2] = []
  regionErrors[1] = regionErrors[2] = ''
  if (form.provinceId) await fetchRegion(1, form.provinceId)
}
async function changeCity() {
  regionControllers[2]?.abort()
  regionLoading[2] = false
  form.areaId = ''
  options[2] = []
  regionErrors[2] = ''
  if (form.cityId) await fetchRegion(2, form.cityId)
}
function input(): AddressInput | undefined {
  const errors: Record<string, string> = {}
  const size = (text: string) => Array.from(text.trim()).length
  if (size(form.consignee) < 2 || size(form.consignee) > 20)
    errors.consignee = '收货人姓名需为2–20个字。'
  if (!/^1[3-9]\d{9}$/.test(form.mobile.trim())) errors.mobile = '请输入11位有效手机号。'
  const ids = [form.provinceId, form.cityId, form.areaId]
  const selected = ids.map((id, level) => options[level]!.find((row) => row.areaId === id))
  if (selected.some((value) => !value)) errors.region = '请完整选择省、市、区县。'
  if (size(form.addr) < 5 || size(form.addr) > 100) errors.addr = '详细地址需为5–100个字。'
  if (form.postCode.trim() && !/^\d{6}$/.test(form.postCode.trim()))
    errors.postCode = '邮编需为6位数字，或留空。'
  fields.value = errors
  if (Object.keys(errors).length) return
  return {
    consignee: form.consignee.trim(),
    mobile: form.mobile.trim(),
    provinceId: ids[0]!,
    cityId: ids[1]!,
    areaId: ids[2]!,
    province: selected[0]!.name,
    city: selected[1]!.name,
    area: selected[2]!.name,
    addr: form.addr.trim(),
    postCode: form.postCode.trim(),
    isDefault: form.isDefault ? 1 : 0,
  }
}
async function mutate(kind: 'save' | 'default' | 'delete', address?: ManagedAddress) {
  if (locked.value || (kind === 'save' && regionsBusy.value)) return
  let data: AddressInput | undefined
  if (kind === 'save') {
    data = input()
    if (!data) return
  }
  if (kind === 'default') {
    try {
      data = { ...addressInput(address!), isDefault: 1 }
    } catch {
      message.value = '请先编辑此地址，补齐省、市、区县后再设为默认。'
      return
    }
  }
  const owner = context(),
    beforeIds = addresses.value.map((row) => row.addrId)
  busy.value = true
  formError.value = ''
  message.value = ''
  if (kind === 'delete') {
    confirming = true
    try {
      await ElMessageBox.confirm(`删除${address!.consignee}的收货地址？`, '删除地址', {
        confirmButtonText: '删除',
        cancelButtonText: '保留',
      })
    } catch {
      if (current(owner)) busy.value = false
      return
    } finally {
      if (current(owner)) confirming = false
    }
  }
  if (!current(owner)) return
  // The API has no mutation lookup/key; preserve a read-before-retry gate across navigation.
  sessionStorage.setItem(unknownKey.value, '1')
  try {
    if (kind === 'delete') {
      const result = await addressApi.remove(address!)
      if (result !== null)
        throw new ApiError('删除结果尚未确认，请查看地址列表。', 'INVALID_RESPONSE', 502)
    } else {
      const source = kind === 'default' ? address : original.value
      const result = source
        ? await addressApi.update(source, data!)
        : await addressApi.create(data!)
      if (!current(owner)) return
      if (
        (!source && beforeIds.includes(result.addrId)) ||
        Object.entries(data!).some(
          ([key, value]) => key !== 'isDefault' && result[key as keyof ManagedAddress] !== value,
        ) ||
        (data!.isDefault === 1 && result.isDefault !== 1)
      )
        throw new ApiError('保存结果尚未确认，请核对地址列表。', 'INVALID_RESPONSE', 502)
    }
    if (!current(owner)) return
    sessionStorage.removeItem(unknownKey.value)
    closeEditor()
    message.value =
      kind === 'delete' ? '地址已删除。' : kind === 'default' ? '默认地址已更新。' : '地址已保存。'
    await load()
  } catch (reason) {
    if (!current(owner)) return
    if (operationState(reason) !== 'REJECTED') {
      unknown.value = true
      sessionStorage.setItem(unknownKey.value, '1')
      closeEditor()
      await load()
    } else if (
      reason instanceof ApiError &&
      ['VERSION_CONFLICT', 'NOT_FOUND', 'ADDRESS_LIMIT', 'DEFAULT_ADDRESS_REQUIRED'].includes(
        reason.code,
      )
    ) {
      sessionStorage.removeItem(unknownKey.value)
      closeEditor()
      await load()
      if (current(owner)) {
        message.value =
          reason.code === 'VERSION_CONFLICT'
            ? error.value
              ? '地址已被更新，请重新加载地址列表。'
              : '地址已被更新，已刷新地址列表，请根据最新内容重新操作。'
            : errorMessage(reason)
      }
    } else {
      sessionStorage.removeItem(unknownKey.value)
      if (editing.value) {
        formError.value = errorMessage(reason)
        if (reason instanceof ApiError)
          fields.value = Object.fromEntries(
            (reason.details.fieldErrors || []).map((row) => [row.field, row.message]),
          )
      } else message.value = errorMessage(reason)
    }
  } finally {
    if (current(owner)) busy.value = false
  }
}
function acknowledge() {
  if (loading.value || error.value || busy.value) return
  unknown.value = false
  sessionStorage.removeItem(unknownKey.value)
  message.value = '请按当前地址列表继续操作。'
}
watch(
  () => session.sessionId,
  async () => {
    epoch++
    if (confirming) ElMessageBox.close()
    confirming = false
    closeEditor()
    addresses.value = []
    busy.value = false
    message.value = ''
    unknownKey.value = ''
    unknown.value = false
    if (session.loggedIn) {
      const owner = context()
      loading.value = true
      error.value = ''
      try {
        const scope = await serviceIntentScope('address')
        if (!current(owner)) return
        unknownKey.value = siteStorageKey(`address.writeUnconfirmed.${scope.split('.').at(-1)}`)
        // Preserve an unresolved write from the previous, site-wide marker on upgrade.
        const legacyKey = siteStorageKey('address.write-unknown')
        if (sessionStorage.getItem(legacyKey) === '1') {
          sessionStorage.setItem(unknownKey.value, '1')
          sessionStorage.removeItem(legacyKey)
        }
        unknown.value = sessionStorage.getItem(unknownKey.value) === '1'
        await load()
      } catch (reason) {
        if (current(owner)) {
          error.value = errorMessage(reason)
          loading.value = false
        }
      }
    } else {
      controller?.abort()
      loading.value = false
    }
  },
  { immediate: true },
)
onUnmounted(() => {
  disposed = true
  controller?.abort()
  closeEditor()
  if (confirming) ElMessageBox.close()
})
</script>

<template>
  <nav class="breadcrumb" aria-label="当前位置">
    <RouterLink to="/">首页</RouterLink><span>/</span><span>收货地址</span>
  </nav>
  <div class="surface-heading address-heading">
    <h1>收货地址</h1>
    <div class="address-actions">
      <RouterLink v-if="route.query.from === 'checkout'" to="/checkout" class="button"
        >返回结算</RouterLink
      >
      <button
        class="button primary"
        :disabled="locked || editing || addresses.length >= 10"
        @click="openEditor()"
      >
        <Plus aria-hidden="true" />新增地址
      </button>
    </div>
  </div>
  <p v-if="message" class="payment-note" role="status">{{ message }}</p>
  <section v-if="unknown" class="trade-section address-recovery" aria-label="核对操作结果">
    <h2>操作结果尚未确认</h2>
    <p v-if="error" role="alert">写入结果仍未核对，地址刷新失败；请继续查询，暂不能再次写入。</p>
    <p v-else>请先核对下方地址，避免重复新增或覆盖修改。</p>
    <div class="address-actions">
      <button class="button" :disabled="loading || busy" @click="load">查询地址列表</button
      ><button class="button primary" :disabled="loading || busy || !!error" @click="acknowledge">
        已核对，继续操作
      </button>
    </div>
  </section>
  <form
    v-if="editing"
    class="trade-section address-editor"
    novalidate
    @submit.prevent="mutate('save')"
  >
    <h2>{{ original ? '编辑地址' : '新增地址' }}</h2>
    <fieldset :disabled="busy || unknown">
      <div class="address-fields">
        <div class="address-field">
          <label for="address-name">收货人</label
          ><input
            id="address-name"
            v-model="form.consignee"
            autocomplete="shipping name"
            maxlength="40"
            :aria-invalid="!!fields.consignee"
            aria-describedby="address-name-error"
          /><span id="address-name-error" class="field-error">{{ fields.consignee }}</span>
        </div>
        <div class="address-field">
          <label for="address-phone">手机号</label
          ><input
            id="address-phone"
            v-model="form.mobile"
            type="tel"
            autocomplete="shipping tel"
            maxlength="11"
            :aria-invalid="!!fields.mobile"
            aria-describedby="address-phone-error"
          /><span id="address-phone-error" class="field-error">{{ fields.mobile }}</span>
        </div>
      </div>
      <div class="address-field">
        <label for="address-province">所在地区</label>
        <div class="address-regions">
          <select
            id="address-province"
            v-model="form.provinceId"
            aria-label="省份"
            :disabled="regionLoading[0]"
            :aria-invalid="!!fields.region"
            aria-describedby="address-region-error"
            @change="changeProvince"
          >
            <option value="">{{ regionLoading[0] ? '加载省份…' : '请选择省份' }}</option>
            <option v-for="item in options[0]" :key="item.areaId" :value="item.areaId">
              {{ item.name }}
            </option>
          </select>
          <select
            v-model="form.cityId"
            aria-label="城市"
            :disabled="!form.provinceId || regionLoading[1]"
            :aria-invalid="!!fields.region"
            aria-describedby="address-region-error"
            @change="changeCity"
          >
            <option value="">{{ regionLoading[1] ? '加载城市…' : '请选择城市' }}</option>
            <option v-for="item in options[1]" :key="item.areaId" :value="item.areaId">
              {{ item.name }}
            </option>
          </select>
          <select
            v-model="form.areaId"
            aria-label="区县"
            :disabled="!form.cityId || regionLoading[2]"
            :aria-invalid="!!fields.region"
            aria-describedby="address-region-error"
          >
            <option value="">{{ regionLoading[2] ? '加载区县…' : '请选择区县' }}</option>
            <option v-for="item in options[2]" :key="item.areaId" :value="item.areaId">
              {{ item.name }}
            </option>
          </select>
        </div>
        <span id="address-region-error" class="field-error">{{
          fields.region || fields.provinceId || fields.cityId || fields.areaId
        }}</span>
        <template v-for="(regionError, level) in regionErrors" :key="level"
          ><p v-if="regionError" class="field-error" role="alert">
            {{ regionError }}
            <button
              type="button"
              class="text-button"
              :disabled="busy || regionLoading[level]"
              @click="
                fetchRegion(level, level === 0 ? '0' : level === 1 ? form.provinceId : form.cityId)
              "
            >
              重试加载{{ ['省份', '城市', '区县'][level] }}
            </button>
          </p></template
        >
      </div>
      <div class="address-field">
        <label for="address-detail">详细地址</label
        ><textarea
          id="address-detail"
          v-model="form.addr"
          autocomplete="shipping street-address"
          maxlength="200"
          rows="3"
          placeholder="街道、门牌号等，5–100个字"
          :aria-invalid="!!fields.addr"
          aria-describedby="address-detail-error"
        /><span id="address-detail-error" class="field-error">{{ fields.addr }}</span>
      </div>
      <div class="address-field address-post">
        <label for="address-post">邮编（选填）</label
        ><input
          id="address-post"
          v-model="form.postCode"
          inputmode="numeric"
          autocomplete="shipping postal-code"
          maxlength="6"
          :aria-invalid="!!fields.postCode"
          aria-describedby="address-post-error"
        /><span id="address-post-error" class="field-error">{{ fields.postCode }}</span>
      </div>
      <label class="address-default"
        ><input
          v-model="form.isDefault"
          type="checkbox"
          :disabled="original?.isDefault === 1 || addresses.length === 0"
        />设为默认地址</label
      >
      <p v-if="formError" class="field-error" role="alert">{{ formError }}</p>
      <div class="address-actions address-form-actions">
        <button class="button primary" type="submit" :disabled="busy || regionsBusy">
          {{ busy ? '正在保存…' : '保存地址' }}</button><button
          class="button"
          type="button"
          :disabled="busy"
          @click="closeEditor"
        >
          取消
        </button>
      </div>
    </fieldset>
  </form>
  <p v-if="loading" role="status">正在加载地址…</p>
  <PageState v-else-if="error" title="地址暂时无法加载" :message="error" error @retry="load" />
  <template v-else>
    <article
      v-for="address in addresses"
      :key="address.addrId"
      :data-address-id="address.addrId"
      class="trade-section public-address"
    >
      <header>
        <h2>{{ address.consignee }}</h2>
        <span v-if="address.isDefault === 1" class="order-state">默认地址</span>
      </header>
      <p>{{ address.mobile }}</p>
      <p class="public-content">
        {{ address.province }} {{ address.city }} {{ address.area }} {{ address.addr }}
      </p>
      <p v-if="address.unavailableReason" class="muted">{{ address.unavailableReason }}</p>
      <div class="address-actions">
        <button class="button" :disabled="locked" @click="openEditor(address)">编辑</button
        ><button
          v-if="address.isDefault !== 1"
          class="button"
          :disabled="locked || editing"
          @click="mutate('default', address)"
        >
          设为默认</button
        ><button
          v-if="address.isDefault !== 1"
          class="text-button"
          :disabled="locked || editing"
          @click="mutate('delete', address)"
        >
          删除
        </button>
      </div>
    </article>
    <PageState
      v-if="!addresses.length && !editing"
      title="暂无收货地址"
      message="添加地址后可用于结算。"
    />
    <p v-if="addresses.length >= 10" class="muted">最多保存10个地址，请编辑或删除已有地址。</p>
  </template>
</template>

<style scoped>
.address-heading,
.address-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.address-actions svg {
  width: 18px;
  height: 18px;
}
.cx-account-page .address-actions .button {
  min-height: 44px;
}
.address-editor {
  max-width: 800px;
}
.address-editor h2,
.address-recovery h2 {
  margin: 0 0 20px;
}
.address-editor fieldset {
  border: 0;
  padding: 0;
  margin: 0;
  min-width: 0;
}
.address-fields {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 20px;
}
.address-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-bottom: 12px;
  min-width: 0;
}
.address-field label {
  font-weight: 600;
}
.address-editor .address-field input,
.address-editor .address-field select,
.address-editor .address-field textarea {
  width: 100%;
  min-width: 0;
  min-height: 44px;
  padding: 10px 12px;
  font: inherit;
  font-size: 16px;
  color: var(--ink);
  border: 1px solid var(--field-border, #bdc6cf);
  border-radius: 6px;
  background: var(--surface, #fff);
}
.address-field textarea {
  resize: vertical;
}
.address-field [aria-invalid='true'] {
  border-color: var(--error, #b42318);
}
.address-regions {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}
.field-error {
  margin: 0;
  min-height: 20px;
  font-size: 14px;
  color: var(--error, #b42318);
  overflow-wrap: anywhere;
}
.address-post {
  max-width: 240px;
}
.address-default {
  display: flex;
  align-items: center;
  gap: 8px;
  width: fit-content;
  min-height: 44px;
  cursor: pointer;
}
.address-default input {
  width: 18px;
  height: 18px;
  accent-color: var(--action, #bd3d26);
}
.address-form-actions {
  margin-top: 20px;
}
.public-address .address-actions {
  margin-top: 20px;
}
.public-address p {
  overflow-wrap: anywhere;
}
.address-recovery {
  border-color: var(--brand-line, #edc1b5);
}
.address-actions .text-button {
  min-height: 44px;
  padding: 10px 12px;
}
@media (max-width: 600px) {
  .address-fields {
    grid-template-columns: 1fr;
    gap: 0;
  }
  .address-regions {
    grid-template-columns: 1fr;
    gap: 10px;
  }
  .address-heading {
    align-items: flex-start;
  }
  .address-heading .address-actions {
    width: 100%;
  }
}
</style>
