<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { ApiError, errorMessage, request, requiresSameIntentRecovery } from '../../api/client'
import { money, toCents } from '../../lib/money'
import { siteStorageKey } from '../../lib/site'
import { asRows, stringValue, validId, type Row } from './resources'

export type DecisionResource = 'applications' | 'aftersales' | 'members'
type Attempt = { key: string; version: number; body: Row | null }
const props = defineProps<{
  resource: DecisionResource
  record: Row
  token: string
  blocked: boolean
  authorize: (permission: string) => Promise<boolean>
}>()
const emit = defineEmits<{ refresh: [] }>()
const decision = ref('')
const reason = ref('')
const username = ref('')
const password = ref('')
const goods = ref('')
const freight = ref('')
const nickname = ref('')
const status = ref('1')
const levelId = ref('')
const levels = ref<Row[]>([])
const busy = ref(false)
const opened = ref(false)
const notice = ref('')
const error = ref('')
const pending = shallowRef<Attempt | null>(null)
let generation = 0

const settings = computed(
  () =>
    ({
      applications: {
        idKey: 'applicationId',
        permission: 'application:review',
        path: '/mall4cloud_multishop/p/shop_applications',
        action: '/review',
        label: '审核入驻',
        initial: 'APPROVE',
      },
      aftersales: {
        idKey: 'aftersaleId',
        permission: 'aftersale:arbitrate',
        path: '/mall4cloud_order/p/aftersales',
        action: '/arbitrate',
        label: '处理仲裁',
        initial: 'APPROVE_RETURN',
      },
      members: {
        idKey: 'userId',
        permission: 'member:write',
        path: '/mall4cloud_user/p/members',
        action: '',
        label: '修改会员',
        initial: '',
      },
    })[props.resource],
)
const id = computed(() => stringValue(props.record[settings.value.idKey]))
const version = computed(() =>
  typeof props.record.version === 'number' && Number.isSafeInteger(props.record.version)
    ? props.record.version
    : 0,
)
const storageKey = computed(() =>
  siteStorageKey(`serviceWrite.platform.${props.resource}.${id.value}.${props.token}`),
)
const eligible = computed(
  () =>
    validId(id.value) &&
    version.value > 0 &&
    (props.resource === 'applications'
      ? props.record.status === 'SUBMITTED'
      : props.resource === 'aftersales'
        ? props.record.status === 'PLATFORM_PENDING'
        : true),
)

watch(
  storageKey,
  (key) => {
    generation++
    try {
      const item = JSON.parse(sessionStorage.getItem(key) || 'null') as Attempt | null
      pending.value =
        item && typeof item.key === 'string' && Number.isSafeInteger(item.version) ? item : null
    } catch {
      pending.value = null
    }
    busy.value = false
    opened.value = false
    username.value = ''
    password.value = ''
    error.value = ''
    notice.value = ''
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  generation++
  password.value = ''
  pending.value = null
})

function currencyInput(value: unknown) {
  return typeof value === 'number' && Number.isSafeInteger(value) && value >= 0
    ? (value / 100).toFixed(2)
    : ''
}

async function openForm() {
  if (!eligible.value || busy.value || props.blocked || pending.value) return
  const revision = generation
  const current = () => revision === generation
  busy.value = true
  error.value = ''
  reason.value = ''
  try {
    if (!(await props.authorize(settings.value.permission)) || !current()) return
    decision.value = settings.value.initial
    if (props.resource === 'aftersales') {
      goods.value = currencyInput(props.record.refundGoodsFee)
      freight.value = currencyInput(props.record.refundFreightFee)
    }
    if (props.resource === 'members') {
      const value = await request<unknown>('GET', '/mall4cloud_user/p/member-levels', {
        expectedSession: props.token,
      })
      if (!current()) return
      levels.value = asRows(value).filter((row) => validId(row.memberLevelId) && row.status === 1)
      levelId.value = stringValue(
        levels.value.find((row) => row.name === props.record.memberLevel)?.memberLevelId,
      )
      nickname.value = stringValue(props.record.nickname)
      status.value = stringValue(props.record.status)
    }
    opened.value = true
  } catch (failure) {
    if (current()) error.value = errorMessage(failure)
  } finally {
    if (current()) busy.value = false
  }
}

function payload(): Row {
  const message = reason.value.trim()
  const originalVersion = version.value
  if (props.resource === 'applications') {
    if (decision.value === 'REJECT') {
      if (!message) throw new Error('请填写驳回原因。')
      return { decision: 'REJECT', reason: message, version: originalVersion }
    }
    const name = username.value.trim()
    if (
      !/^(?![0-9]+$)[A-Za-z0-9_]{4,16}$/.test(name) ||
      !/^(?![0-9]+$)[A-Za-z0-9_]{4,16}$/.test(password.value)
    )
      throw new Error('账号和初始密码均需 4–16 位字母、数字或下划线，不能为纯数字。')
    return {
      decision: 'APPROVE',
      reason: message,
      version: originalVersion,
      merchantAccount: { userName: name, password: password.value, status: 1 },
    }
  }
  if (!message) throw new Error('请填写处理原因。')
  if (props.resource === 'members') {
    if (!nickname.value.trim() || !validId(levelId.value) || !['0', '1'].includes(status.value))
      throw new Error('请填写昵称、会员等级和账号状态。')
    return {
      nickname: nickname.value.trim(),
      memberLevelId: levelId.value,
      status: Number(status.value),
      reason: message,
      version: originalVersion,
    }
  }
  const refundGoodsFee = toCents(goods.value)
  const refundFreightFee = toCents(freight.value)
  if (
    refundGoodsFee === undefined ||
    refundFreightFee === undefined ||
    typeof props.record.refundGoodsFee !== 'number' ||
    typeof props.record.refundFreightFee !== 'number' ||
    refundGoodsFee !== props.record.refundGoodsFee ||
    refundFreightFee !== props.record.refundFreightFee
  )
    throw new Error('仲裁须沿用原申请的商品金额和运费。')
  return {
    decision: decision.value,
    reason: message,
    refundGoodsFee,
    refundFreightFee,
    version: originalVersion,
  }
}

async function submit(recovery = false) {
  if (
    busy.value ||
    props.blocked ||
    (recovery ? !pending.value?.body : pending.value || !eligible.value)
  )
    return
  const revision = generation
  const cacheKey = storageKey.value
  const current = () => revision === generation
  const operation = settings.value
  const rowId = id.value
  const token = props.token
  let saved = recovery ? pending.value : null
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    if (!(await props.authorize(operation.permission)) || !current()) return
    const body = saved?.body || payload()
    if (!saved) {
      saved = { key: crypto.randomUUID(), version: version.value, body }
      // Initial merchant credentials can only be reused by this mounted form.
      const persistent = body.merchantAccount ? { ...saved, body: null } : saved
      sessionStorage.setItem(cacheKey, JSON.stringify(persistent))
      pending.value = saved
      password.value = ''
    }
    const result = await request<Row>(
      props.resource === 'members' ? 'PUT' : 'POST',
      operation.path + '/' + rowId + operation.action,
      {
        expectedSession: token,
        data: body,
        headers: props.resource === 'members' ? undefined : { 'Idempotency-Key': saved.key },
      },
    )
    if (!current()) return
    if (
      result?.[operation.idKey] !== rowId ||
      typeof result.version !== 'number' ||
      result.version < saved.version
    )
      throw new ApiError('未能确认处理结果。', 'INVALID_RESPONSE')
    sessionStorage.removeItem(cacheKey)
    pending.value = null
    opened.value = false
    notice.value = '已更新处理结果。'
    emit('refresh')
  } catch (failure) {
    if (!current()) return
    if (
      saved &&
      (requiresSameIntentRecovery(failure) ||
        !(failure instanceof ApiError) ||
        (recovery && [401, 403].includes(failure.status)))
    ) {
      error.value = '提交结果待确认。请先查询当前状态。'
      emit('refresh')
      return
    }
    if (saved) {
      sessionStorage.removeItem(cacheKey)
      pending.value = null
    }
    error.value = errorMessage(failure)
    if (failure instanceof ApiError && failure.status === 409) emit('refresh')
  } finally {
    if (current()) busy.value = false
  }
}

function confirmNewVersion() {
  if (!pending.value || props.blocked || version.value <= pending.value.version) return
  sessionStorage.removeItem(storageKey.value)
  pending.value = null
  opened.value = false
  error.value = ''
  notice.value = '已核对当前记录。'
}
function closeDecisionForm() {
  opened.value = false
  password.value = ''
}
</script>

<template>
  <div class="decision-form">
    <p v-if="error" class="managed-error" role="alert">{{ error }}</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <div v-if="pending" class="managed-actions">
      <button type="button" class="button" :disabled="busy || blocked" @click="emit('refresh')">
        查询当前状态
      </button>
      <button
        v-if="pending.body && resource !== 'members'"
        type="button"
        class="button primary"
        :disabled="busy || blocked"
        @click="submit(true)"
      >
        恢复原操作
      </button>
      <button
        v-if="version > pending.version"
        type="button"
        class="button"
        :disabled="busy || blocked"
        @click="confirmNewVersion"
      >
        已核对当前结果
      </button>
    </div>
    <button
      v-else-if="!opened && eligible"
      type="button"
      class="button primary"
      :disabled="busy || blocked"
      @click="openForm"
    >
      {{ settings.label }}
    </button>
    <form v-else-if="opened && eligible" @submit.prevent="submit()">
      <label v-if="resource === 'applications'" class="managed-field"
        >审核决定
        <select v-model="decision">
          <option value="APPROVE">通过并开通店铺</option>
          <option value="REJECT">驳回</option>
        </select>
      </label>
      <template v-if="resource === 'applications' && decision === 'APPROVE'">
        <label class="managed-field"
          >商家管理员账号<input
            v-model="username"
            required
            minlength="4"
            maxlength="16"
            autocomplete="off"
        /></label>
        <label class="managed-field"
          >初始密码<input
            v-model="password"
            type="password"
            required
            minlength="4"
            maxlength="16"
            autocomplete="new-password"
        /></label>
      </template>
      <template v-if="resource === 'aftersales'">
        <label class="managed-field"
          >仲裁决定
          <select v-model="decision">
            <option value="APPROVE_RETURN">同意退货</option>
            <option value="APPROVE_REFUND">同意退款</option>
            <option value="REJECT">驳回</option>
          </select>
        </label>
        <template v-if="resource === 'aftersales'">
          <label class="managed-field"
            >原申请商品金额（元） <input v-model="goods" inputmode="decimal" readonly required
          /></label>
          <label class="managed-field"
            >原申请运费（元） <input v-model="freight" inputmode="decimal" readonly required
          /></label>
        </template>
      </template>
      <template v-if="resource === 'members'">
        <label class="managed-field"
          >昵称 <input v-model="nickname" maxlength="32" required
        /></label>
        <label class="managed-field"
          >会员等级
          <select v-model="levelId" required>
            <option value="">请选择</option>
            <option
              v-for="level in levels"
              :key="stringValue(level.memberLevelId)"
              :value="stringValue(level.memberLevelId)"
            >
              {{ level.name }}
            </option>
          </select>
        </label>
        <label class="managed-field"
          >账号状态
          <select v-model="status">
            <option value="1">启用</option>
            <option value="0">停用</option>
          </select>
        </label>
      </template>
      <label class="managed-field"
        >处理原因
        <textarea
          v-model="reason"
          :required="resource !== 'applications' || decision === 'REJECT'"
          :maxlength="resource === 'members' ? 200 : 500"
        />
      </label>
      <div class="managed-actions">
        <button type="submit" class="button primary" :disabled="busy || blocked">确认提交</button>
        <button type="button" class="button" :disabled="busy" @click="closeDecisionForm">
          取消
        </button>
      </div>
    </form>
  </div>
</template>

<style scoped>
.decision-form {
  margin-top: 20px;
}
.decision-form form {
  max-width: 40rem;
}
</style>
