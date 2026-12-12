<script setup lang="ts">
import { onUnmounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { consumerCenter } from '../api/consumer-center'
import { errorMessage, operationState } from '../api/client'
import { useSession } from '../stores/session'
import SmsVerification from './SmsVerification.vue'
const props = defineProps<{ version: number }>()
const session = useSession(),
  router = useRouter(),
  busy = ref(false),
  unknown = ref(false),
  notice = ref('')
const form = reactive({
  oldPhone: '',
  newPhone: '',
  oldRequest: '',
  oldCode: '',
  newRequest: '',
  newCode: '',
})
type Input = Parameters<typeof consumerCenter.changePhone>[0]
let pending: Input | undefined,
  alive = true
function reset() {
  pending = undefined
  unknown.value = false
  busy.value = false
  Object.assign(form, {
    oldPhone: '',
    newPhone: '',
    oldRequest: '',
    oldCode: '',
    newRequest: '',
    newCode: '',
  })
}
watch(() => session.sessionId, reset)
onUnmounted(() => {
  alive = false
  reset()
})
async function submit() {
  if (busy.value || !session.loggedIn) return
  if (
    !pending &&
    (!/^1[3-9][0-9]{9}$/.test(form.newPhone) ||
      form.oldPhone === form.newPhone ||
      !form.oldRequest ||
      !form.newRequest ||
      !/^[0-9]{6}$/.test(form.oldCode) ||
      !/^[0-9]{6}$/.test(form.newCode))
  ) {
    notice.value = '请验证不同的新旧手机号。'
    return
  }
  pending ??= {
    newPhone: form.newPhone,
    oldSmsRequestId: form.oldRequest,
    oldCode: form.oldCode,
    newSmsRequestId: form.newRequest,
    newCode: form.newCode,
    version: props.version,
  }
  const owner = session.sessionId
  busy.value = true
  notice.value = ''
  try {
    await consumerCenter.changePhone(pending)
    if (!alive || owner !== session.sessionId) return
    session.clear()
    await router.replace({ name: 'login', query: { phoneChanged: '1' } })
  } catch (error) {
    if (alive && owner === session.sessionId) {
      unknown.value = ['UNKNOWN', 'PROCESSING'].includes(operationState(error) || 'UNKNOWN')
      notice.value = unknown.value
        ? '修改结果暂未确认。可用原请求查询，或使用新手机号尝试登录。'
        : errorMessage(error)
      if (!unknown.value) pending = undefined
    }
  } finally {
    if (alive && owner === session.sessionId) busy.value = false
  }
}
</script>
<template>
  <form class="trade-section member-form" @submit.prevent="submit">
    <h2>更换登录手机号</h2>
    <SmsVerification
      v-model:phone="form.oldPhone"
      v-model:request-id="form.oldRequest"
      v-model:code="form.oldCode"
      scene="CHANGE_PHONE"
      phone-label="当前手机号"
      :disabled="busy || unknown"
    /><SmsVerification
      v-model:phone="form.newPhone"
      v-model:request-id="form.newRequest"
      v-model:code="form.newCode"
      scene="CHANGE_PHONE"
      phone-label="新手机号"
      :disabled="busy || unknown"
    />
    <p>更换成功后需重新登录，安全消息会保留在站内。</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <button class="button primary" :disabled="busy">
      {{ unknown ? '查询原修改结果' : '确认更换' }}</button><RouterLink
      v-if="unknown"
      to="/login"
      class="button"
      >重新登录</RouterLink
    >
  </form>
</template>
