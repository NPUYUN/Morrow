<script setup lang="ts">
import { ref, watch } from 'vue'
import { errorMessage, operationState, request } from '../../api/client'
import { siteStorageKey, type AdminRole } from '../../lib/site'
const props = defineProps<{
  role: AdminRole
  employeeId: string
  token: string
  hasAccount: boolean
  employeeVersion?: unknown
  authorize: () => Promise<boolean>
}>()
const base =
  props.role === 'merchant'
    ? '/mall4cloud_multishop/shop_user/account'
    : '/mall4cloud_platform/sys_user/account'
const idKey = props.role === 'merchant' ? 'shopUserId' : 'sysUserId'
const username = ref(''),
  password = ref(''),
  status = ref(1),
  version = ref(0),
  busy = ref(false),
  notice = ref(''),
  uncertain = ref(false),
  loaded = ref(false)
const marker = () =>
  siteStorageKey(`manage.employee-account.${props.role}.${props.token}.${props.employeeId}`)
let generation = 0
watch(
  () => [props.token, props.employeeId],
  () => {
    generation++
    username.value = ''
    password.value = ''
    version.value = 0
    notice.value = ''
    busy.value = false
    loaded.value = false
    uncertain.value = Boolean(sessionStorage.getItem(marker()))
  },
  { immediate: true },
)
async function load() {
  const era = generation
  busy.value = true
  notice.value = ''
  try {
    if (!(await props.authorize()) || era !== generation) return
    if (props.hasAccount) {
      const value = await request<{
        username?: string
        userName?: string
        status: number
        version?: number
      }>('GET', base, { expectedSession: props.token, params: { [idKey]: props.employeeId } })
      if (era !== generation) return
      username.value = value.userName || value.username || ''
      status.value = value.status
      version.value = value.version || 0
    }
    loaded.value = true
    if (uncertain.value) notice.value = '请核对账号状态。密码修改结果请通过本人登录确认。'
  } catch (e) {
    if (era === generation) notice.value = errorMessage(e)
  } finally {
    if (era === generation) busy.value = false
  }
}
async function save() {
  if (busy.value || uncertain.value || !loaded.value) return
  const era = generation,
    key = marker()
  let sent = false
  busy.value = true
  notice.value = ''
  try {
    if (!(await props.authorize()) || era !== generation) return
    if (!/^(?![0-9]+$)[A-Za-z0-9_]{4,16}$/.test(username.value))
      throw new Error('账号须为4至16位字母、数字或下划线，不能为纯数字。')
    if (
      (!props.hasAccount || password.value) &&
      (password.value.length < 4 || password.value.length > 20)
    )
      throw new Error('密码须为4至20位。')
    if (
      (props.hasAccount && !version.value) ||
      (!props.hasAccount &&
        (!Number.isSafeInteger(props.employeeVersion) || Number(props.employeeVersion) < 1))
    )
      throw new Error('当前数据服务未提供版本号，请更新接口后操作。')
    const body = {
      [idKey]: props.employeeId,
      userName: username.value,
      status: status.value,
      ...(password.value ? { password: password.value } : {}),
      version: props.hasAccount ? version.value : Number(props.employeeVersion),
    }
    sessionStorage.setItem(key, 'pending')
    sent = true
    await request(props.hasAccount ? 'PUT' : 'POST', base, {
      expectedSession: props.token,
      data: body,
    })
    if (era !== generation) return
    sessionStorage.removeItem(key)
    password.value = ''
    loaded.value = false
    notice.value = '已提交，请重新读取员工及账号状态。'
  } catch (e) {
    if (era === generation) {
      if (sent && operationState(e) !== 'REJECTED') uncertain.value = true
      else if (sent) sessionStorage.removeItem(key)
      notice.value = errorMessage(e)
    }
  } finally {
    if (era === generation) {
      password.value = ''
      busy.value = false
    }
  }
}
function acknowledge() {
  if (!loaded.value || busy.value) return
  sessionStorage.removeItem(marker())
  uncertain.value = false
  password.value = ''
}
</script>
<template>
  <section class="managed-panel">
    <h3>登录账号</h3>
    <button class="button" type="button" :disabled="busy" @click="load">
      {{ hasAccount ? '读取账号' : '开通账号' }}
    </button>
    <p v-if="notice" role="status">{{ notice }}</p>
    <form v-if="loaded" @submit.prevent="save">
      <label class="managed-field"
        >账号<input
          v-model="username"
          autocomplete="off"
          maxlength="16"
          :disabled="busy || uncertain"
          required /></label
      ><label class="managed-field"
        >{{ hasAccount ? '新密码（留空保留原密码）' : '初始密码'
        }}<input
          v-model="password"
          type="password"
          autocomplete="new-password"
          maxlength="20"
          :disabled="busy || uncertain"
          :required="!hasAccount" /></label
      ><label class="managed-field"
        >状态<select v-model="status" :disabled="busy || uncertain">
          <option :value="1">启用</option>
          <option :value="0">停用</option>
        </select></label
      ><button class="button primary" type="submit" :disabled="busy || uncertain">保存账号</button
      ><button v-if="uncertain" class="button" type="button" :disabled="busy" @click="acknowledge">
        已核对结果
      </button>
    </form>
  </section>
</template>
