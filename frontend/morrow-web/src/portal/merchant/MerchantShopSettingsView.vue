<script setup lang="ts">
import { vLoadingImage } from '../../lib/loadingImage'
import { computed, ref, watch } from 'vue'
import { ApiError, errorMessage, request } from '../../api/client'
import PageState from '../../components/PageState.vue'
import { money, toCents } from '../../lib/money'
import { validPublicId } from '../../api/public-commerce'
import { uploadFile, fileApi, type FileInfo } from '../../api/files'
import { merchantOperationsApi, readIds, readMerchantRow } from './operations-api'
import { addressApi } from '../../api/addresses'
import { useMerchantContext } from './useMerchantContext'
import '../management/management.scss'

const context = useMerchantContext()
const shop = ref<Awaited<ReturnType<typeof merchantOperationsApi.shop>>>()
type Measurement = { mode: 'WEIGHT' | 'VOLUME'; unitSize: string; unitFee: number }
const freight = ref<{
  defaultFee: number
  freeThresholdFee: number | null
  regions: { provinceIds: string[]; fixedFee: number }[]
  measurement: Measurement | null
}>()
const loading = ref(true)
const freightLoading = ref(false)
const error = ref('')
const freightError = ref('')
const edit = ref(false)
const saving = ref(false)
const actionError = ref('')
const name = ref('')
const intro = ref('')
const phone = ref('')
const address = ref('')
const returnAddress = ref('')
const logo = ref<FileInfo>()
const freightDefault = ref('')
const threshold = ref('')
const measurementMode = ref<'FIXED' | Measurement['mode']>('FIXED')
const unitSize = ref('')
const unitFee = ref('')
const freightConfigured = ref(false)
const freightVersion = ref(0)
type ServicePolicy = {
  configured: boolean
  sevenDayEnabled: boolean
  invoiceRequestEnabled: boolean
  customerServiceHours: string
  version: number
}
const servicePolicy = ref<ServicePolicy>()
const policyError = ref('')
const policyBusy = ref(false)
const policyUncertain = ref(false)
async function loadPolicy() {
  const snapshot = context.capture()
  if (!context.can('service-policy:read')) return
  policyBusy.value = true
  policyError.value = ''
  try {
    const value = await request<ServicePolicy>('GET', '/mall4cloud_multishop/m/service-policy', {
      expectedSession: snapshot.token,
    })
    if (context.isCurrent(snapshot)) {
      servicePolicy.value = value
      policyUncertain.value = false
    }
  } catch (e) {
    if (context.isCurrent(snapshot)) policyError.value = errorMessage(e)
  } finally {
    if (context.isCurrent(snapshot)) policyBusy.value = false
  }
}
async function savePolicy() {
  const snapshot = context.capture(),
    value = servicePolicy.value
  if (!value || policyBusy.value || policyUncertain.value || !context.can('service-policy:write'))
    return
  policyBusy.value = true
  policyError.value = ''
  try {
    const updated = await request<ServicePolicy>('PUT', '/mall4cloud_multishop/m/service-policy', {
      expectedSession: snapshot.token,
      data: {
        sevenDayEnabled: value.sevenDayEnabled,
        invoiceRequestEnabled: value.invoiceRequestEnabled,
        customerServiceHours: value.customerServiceHours,
        version: value.version,
      },
    })
    if (context.isCurrent(snapshot)) servicePolicy.value = updated
  } catch (e) {
    if (context.isCurrent(snapshot)) {
      policyError.value = errorMessage(e)
      policyUncertain.value = true
    }
  } finally {
    if (context.isCurrent(snapshot)) policyBusy.value = false
  }
}
const provinceOptions = ref<{ areaId: string; name: string }[]>([])
const regionDrafts = ref<{ provinceIds: string[]; fee: string }[]>([])
async function provinceList() {
  const snapshot = context.capture()
  try {
    const rows = await addressApi.areas('0', 0)
    if (context.isCurrent(snapshot)) provinceOptions.value = rows
  } catch (e) {
    if (context.isCurrent(snapshot)) actionError.value = errorMessage(e)
  }
}
function openEdit() {
  name.value = shop.value?.name || ''
  intro.value = shop.value?.intro || ''
  phone.value = shop.value?.contactPhone || ''
  address.value = shop.value?.businessAddress || ''
  returnAddress.value = shop.value?.returnAddressId || ''
  edit.value = true
}
async function logoFile(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || saving.value) return
  saving.value = true
  try {
    logo.value = await uploadFile(file, 'SHOP_BANNER', 'shop-logo')
  } catch (e) {
    actionError.value = errorMessage(e)
  } finally {
    saving.value = false
  }
}
async function logoStatus() {
  if (!logo.value) return
  try {
    logo.value = await fileApi.get(logo.value.fileId)
  } catch (e) {
    actionError.value = errorMessage(e)
  }
}
async function saveShop() {
  if (!shop.value || saving.value || !context.can('shop:write')) return
  const snapshot = context.capture()
  actionError.value = ''
  saving.value = true
  try {
    if (!shop.value.version) throw new Error('店铺资料尚未提供可编辑版本，请稍后重新读取。')
    if (
      (!!returnAddress.value && !validPublicId(returnAddress.value)) ||
      (logo.value && logo.value.status !== 'READY')
    )
      throw new Error('请核对退货地址和图片校验状态。')
    await request('PUT', '/mall4cloud_multishop/m/shop_detail/info', {
      expectedSession: snapshot.token,
      data: {
        shopName: name.value,
        description: intro.value,
        contactPhone: phone.value,
        businessAddress: address.value,
        returnAddressId: returnAddress.value || null,
        logoFileId: logo.value?.fileId ?? shop.value.logoFileId ?? null,
        version: shop.value.version,
      },
    })
    if (context.isCurrent(snapshot)) {
      edit.value = false
      await load()
    }
  } catch (e) {
    if (context.isCurrent(snapshot)) actionError.value = errorMessage(e)
  } finally {
    saving.value = false
  }
}
async function saveFreight() {
  if (saving.value || !freight.value || !context.can('freight:write')) return
  const snapshot = context.capture()
  saving.value = true
  actionError.value = ''
  try {
    const fee = toCents(freightDefault.value),
      free = threshold.value ? toCents(threshold.value) : null
    if (freightVersion.value < 0 || fee === undefined || free === undefined)
      throw new Error('请核对运费和服务端版本。')
    let measurement: Measurement | null = null
    if (measurementMode.value !== 'FIXED') {
      const size = unitSize.value.trim()
      const stepFee = toCents(unitFee.value)
      if (
        !/^(?:0|[1-9]\d{0,11})(?:\.\d{1,3})?$/.test(size) ||
        Number(size) <= 0 ||
        stepFee === undefined ||
        stepFee <= 0 ||
        stepFee > 1000000000000
      )
        throw new Error('请填写正数计费步长（最多三位小数）和有效的每步运费。')
      measurement = { mode: measurementMode.value, unitSize: size, unitFee: stepFee }
    }
    const used = new Set<string>()
    const regions = regionDrafts.value.map((region) => {
      const fixedFee = toCents(region.fee)
      if (!region.provinceIds.length || fixedFee === undefined)
        throw new Error('请选择省份并填写地区运费。')
      for (const id of region.provinceIds) {
        if (!validPublicId(id) || used.has(id))
          throw new Error('省份不能重复出现在多条运费规则中。')
        used.add(id)
      }
      return { provinceIds: region.provinceIds, fixedFee }
    })
    await request('PUT', '/mall4cloud_multishop/m/freight-rule', {
      expectedSession: snapshot.token,
      data: {
        defaultFee: fee,
        freeThresholdFee: free,
        regions,
        measurement,
        version: freightVersion.value,
      },
    })
    if (context.isCurrent(snapshot)) await loadFreight()
  } catch (e) {
    if (context.isCurrent(snapshot)) actionError.value = errorMessage(e)
  } finally {
    saving.value = false
  }
}
const shopStatus = computed(() =>
  shop.value?.status === 1
    ? '营业中'
    : shop.value?.status === 0
      ? '停业中'
      : shop.value?.status === -1
        ? '未开通'
        : '—',
)
const fee = (value: unknown) =>
  Number.isSafeInteger(value) && Number(value) >= 0 ? Number(value) : null
const unitLabel = (mode: Measurement['mode']) => (mode === 'WEIGHT' ? 'kg' : 'm³')

async function loadFreight() {
  const session = context.capture()
  if (!context.isCurrent(session)) return
  freight.value = undefined
  freightError.value = ''
  if (!context.can('freight:read')) {
    freightError.value = '当前账号没有读取配送运费的权限。'
    return
  }
  freightLoading.value = true
  try {
    const raw = readMerchantRow(
      await request('GET', '/mall4cloud_multishop/m/freight-rule', {
        expectedSession: session.token,
      }),
    )
    if (!context.isCurrent(session)) return
    const defaultFee = fee(raw.defaultFee)
    if (defaultFee === null || !Array.isArray(raw.regions))
      throw new ApiError('运费返回的数据不完整。', 'INVALID_RESPONSE', 502)
    const regions = raw.regions.map((row) => {
      const region = readMerchantRow(row)
      const amount = fee(region.fixedFee)
      const provinceIds = readIds(region.provinceIds)
      if (!provinceIds.length || amount === null)
        throw new ApiError('地区运费返回的数据不完整。', 'INVALID_RESPONSE', 502)
      return { provinceIds, fixedFee: amount }
    })
    let measurement: Measurement | null = null
    if (raw.measurement != null) {
      const configured = readMerchantRow(raw.measurement)
      const stepFee = fee(configured.unitFee)
      if (
        (configured.mode !== 'WEIGHT' && configured.mode !== 'VOLUME') ||
        typeof configured.unitSize !== 'string' ||
        stepFee === null ||
        stepFee <= 0
      )
        throw new ApiError('计量运费返回的数据不完整。', 'INVALID_RESPONSE', 502)
      measurement = { mode: configured.mode, unitSize: configured.unitSize, unitFee: stepFee }
    }
    freight.value = {
      defaultFee,
      freeThresholdFee: fee(raw.freeThresholdFee),
      regions,
      measurement,
    }
    measurementMode.value = measurement?.mode ?? 'FIXED'
    unitSize.value = measurement?.unitSize ?? ''
    unitFee.value = measurement === null ? '' : String(measurement.unitFee / 100)
    freightConfigured.value = raw.configured === true
    regionDrafts.value = regions.map((region) => ({
      provinceIds: [...region.provinceIds],
      fee: (region.fixedFee / 100).toFixed(2),
    }))
    void provinceList()
    freightVersion.value = typeof raw.version === 'number' ? raw.version : 0
    freightDefault.value = String(defaultFee / 100)
    threshold.value = raw.freeThresholdFee == null ? '' : String(Number(raw.freeThresholdFee) / 100)
  } catch (reason) {
    if (context.isCurrent(session))
      freightError.value =
        reason instanceof ApiError && reason.status === 404
          ? '当前服务未提供配送运费配置。'
          : errorMessage(reason)
  } finally {
    if (context.isCurrent(session)) freightLoading.value = false
  }
}
async function load() {
  const session = context.capture()
  const tenantId = context.permissionSession.value?.tenantId
  if (!tenantId || !context.isCurrent(session)) return
  loading.value = true
  shop.value = undefined
  error.value = ''
  try {
    const data = await merchantOperationsApi.shop({ tenantId, sessionId: session.token })
    if (context.isCurrent(session)) shop.value = data
  } catch (reason) {
    if (context.isCurrent(session)) error.value = errorMessage(reason)
  } finally {
    if (context.isCurrent(session)) loading.value = false
  }
  if (context.isCurrent(session)) {
    void loadFreight()
    void loadPolicy()
  }
}
watch(
  context.permissionSession,
  (value) => {
    if (value) void load()
  },
  { immediate: true },
)
watch(context.sessionId, () => {
  servicePolicy.value = undefined
  policyError.value = ''
  policyUncertain.value = false
  shop.value = undefined
  freight.value = undefined
  error.value = ''
  freightError.value = ''
  loading.value = true
})
</script>

<template>
  <section class="managed-page merchant-settings">
    <header class="managed-heading">
      <h1>店铺资料</h1>
      <RouterLink class="button" to="/return-address">退货地址</RouterLink>
    </header>
    <PageState
      v-if="context.permissionError.value"
      title="无法读取账号权限"
      :message="context.permissionError.value"
      error
      @retry="context.refreshPermissions()"
    />
    <PageState v-else-if="loading" title="正在读取店铺资料" />
    <PageState v-else-if="error" title="无法读取店铺资料" :message="error" error @retry="load" />
    <article v-else-if="shop" class="managed-panel">
      <div class="shop-heading">
        <img v-loading-image v-if="shop.logo" :src="shop.logo" :alt="shop.name" />
        <div>
          <h2>{{ shop.name || '店铺名称待填写' }}</h2>
          <p>{{ shopStatus }}</p>
        </div>
      </div>
      <dl class="managed-meta">
        <div>
          <dt>店铺编号</dt>
          <dd>{{ shop.shopId }}</dd>
        </div>
        <div>
          <dt>店铺简介</dt>
          <dd>{{ shop.intro || '—' }}</dd>
        </div>
      </dl>
      <button v-if="context.can('shop:write')" class="button" @click="openEdit">
        编辑店铺资料
      </button>
      <form v-if="edit" @submit.prevent="saveShop">
        <label class="managed-field"
          >店铺名称<input v-model="name" required maxlength="100"
        /></label>
        <label class="managed-field">店铺简介<textarea v-model="intro" maxlength="500" /></label>
        <label class="managed-field"
          >联系电话<input v-model="phone" type="tel" pattern="1[3-9][0-9]{9}" required
        /></label>
        <label class="managed-field"
          >经营地址<input v-model="address" required maxlength="200"
        /></label>
        <label class="managed-field">退货地址编号<input v-model="returnAddress" /></label>
        <label class="managed-field"
          >店铺图片<input type="file" accept="image/jpeg,image/png,image/webp" @change="logoFile"
        /></label>
        <p v-if="logo">
          {{ logo.status }}
          <button type="button" class="text-button" @click="logoStatus">刷新图片状态</button>
        </p>
        <button class="button primary" type="submit" :disabled="saving">保存资料</button
        ><button class="button" type="button" @click="edit = false">取消</button>
      </form>
    </article>
    <article v-if="shop && context.can('service-policy:read')" class="managed-panel">
      <h2>店铺服务政策</h2>
      <p v-if="policyError" class="managed-error" role="alert">{{ policyError }}</p>
      <button
        v-if="!servicePolicy || policyUncertain"
        class="button"
        type="button"
        :disabled="policyBusy"
        @click="loadPolicy"
      >
        读取最新政策
      </button>
      <form v-if="servicePolicy" @submit.prevent="savePolicy">
        <label class="check-label"
          ><input
            v-model="servicePolicy.sevenDayEnabled"
            type="checkbox"
            :disabled="policyBusy || policyUncertain"
          />支持符合条件的商品七天无理由</label
        >
        <label class="check-label"
          ><input
            v-model="servicePolicy.invoiceRequestEnabled"
            type="checkbox"
            :disabled="policyBusy || policyUncertain"
          />支持发票申请</label
        >
        <label class="managed-field"
          >客服时间<input
            v-model="servicePolicy.customerServiceHours"
            maxlength="100"
            :disabled="policyBusy || policyUncertain"
        /></label>
        <button
          v-if="context.can('service-policy:write')"
          type="submit"
          class="button primary"
          :disabled="policyBusy || policyUncertain"
        >
          保存政策
        </button>
      </form>
    </article>
    <article v-if="shop" class="managed-panel">
      <h2>配送运费</h2>
      <p v-if="freightLoading" role="status">正在读取地区运费…</p>
      <p v-else-if="freightError" class="muted" role="status">
        {{ freightError }}
        <button
          v-if="context.can('freight:read')"
          type="button"
          class="text-button"
          @click="loadFreight"
        >
          重新读取
        </button>
      </p>
      <dl v-else-if="freight && freightConfigured" class="managed-meta">
        <div>
          <dt>默认运费</dt>
          <dd>{{ money(freight.defaultFee) }}</dd>
        </div>
        <div>
          <dt>包邮门槛</dt>
          <dd>{{ freight.freeThresholdFee === null ? '—' : money(freight.freeThresholdFee) }}</dd>
        </div>
        <div v-if="freight.measurement">
          <dt>计量附加费</dt>
          <dd>
            {{ money(freight.measurement.unitFee) }} / {{ freight.measurement.unitSize }}
            {{ unitLabel(freight.measurement.mode) }}
          </dd>
        </div>
        <div v-for="entry in freight.regions" :key="entry.provinceIds.join(',')">
          <dt>适用省份 {{ entry.provinceIds.join('、') }}</dt>
          <dd>{{ money(entry.fixedFee) }}</dd>
        </div>
      </dl>
      <p v-if="freight && !freightConfigured">尚未配置运费规则，请填写后保存。</p>
      <form v-if="freight && context.can('freight:write')" @submit.prevent="saveFreight">
        <label class="managed-field"
          >默认运费（元）<input v-model="freightDefault" inputmode="decimal" required
        /></label>
        <label class="managed-field"
          >包邮门槛（元）<input
            v-model="threshold"
            inputmode="decimal"
            placeholder="留空表示不设置"
        /></label>
        <label class="managed-field">
          计费方式
          <select v-model="measurementMode">
            <option value="FIXED">按地区固定运费</option>
            <option value="WEIGHT">固定运费加重量计费</option>
            <option value="VOLUME">固定运费加体积计费</option>
          </select>
        </label>
        <template v-if="measurementMode !== 'FIXED'">
          <label class="managed-field">
            计费步长（{{ unitLabel(measurementMode) }}）
            <input v-model="unitSize" inputmode="decimal" maxlength="16" required />
          </label>
          <label class="managed-field">
            每步附加费（元）
            <input v-model="unitFee" inputmode="decimal" required />
          </label>
          <p class="muted">按商品总重量或总体积计算，不足一步按一步计。达到包邮门槛时免运费。</p>
        </template>
        <fieldset v-for="(region, index) in regionDrafts" :key="index" :disabled="saving">
          <legend>地区运费 {{ index + 1 }}</legend>
          <label class="managed-field"
            >省份<select v-model="region.provinceIds" multiple>
              <option
                v-for="province in provinceOptions"
                :key="province.areaId"
                :value="province.areaId"
              >
                {{ province.name }}
              </option>
            </select></label
          ><label class="managed-field"
            >运费（元）<input v-model="region.fee" inputmode="decimal" required /></label
          ><button class="text-button" type="button" @click="regionDrafts.splice(index, 1)">
            移除规则
          </button>
        </fieldset>
        <button
          type="button"
          class="button"
          :disabled="saving"
          @click="regionDrafts.push({ provinceIds: [], fee: '' })"
        >
          添加地区规则
        </button>
        <button type="submit" class="button primary" :disabled="saving">保存运费</button>
      </form>
    </article>
    <p v-if="actionError" class="managed-error" role="alert">{{ actionError }}</p>
  </section>
</template>

<style scoped>
.merchant-settings {
  max-width: 1024px;
}
.shop-heading {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 16px;
  margin-bottom: 20px;
}
.shop-heading img {
  display: block;
  width: 60px;
  height: 60px;
  object-fit: contain;
}
.shop-heading h2,
.shop-heading p {
  margin: 0;
}
</style>
