<script setup lang="ts">
import { User } from '../consumer/icons'
import { computed, reactive, ref, watch } from 'vue'
import { consumerCenter } from '../api/consumer-center'
import { errorMessage } from '../api/client'
import { fileApi, uploadFile, type FileInfo } from '../api/files'
import { useSession } from '../stores/session'
import PageState from '../components/PageState.vue'
import ProductImage from '../components/ProductImage.vue'
import { useConsumerProjection } from './useConsumerProjection'

defineProps<{ overview?: boolean }>()
const session = useSession()
const { value, loading, error, load } = useConsumerProjection(consumerCenter.profile)
const form = reactive({
  nickname: '',
  gender: 'UNDISCLOSED' as 'UNDISCLOSED' | 'MALE' | 'FEMALE',
  email: '',
  birthday: '',
})
const avatar = ref<FileInfo>()
const saving = ref(false)
const uploading = ref(false)
const action = ref('')
const saved = ref(false)
const canEdit = computed(() => Number.isSafeInteger(value.value?.version))
watch(value, (data) => {
  if (!data) return
  Object.assign(form, {
    nickname: data.nickname,
    gender: data.gender ?? 'UNDISCLOSED',
    email: data.email ?? '',
    birthday: data.birthday ?? '',
  })
})
watch(
  () => session.sessionId,
  () => {
    avatar.value = undefined
    action.value = ''
    saved.value = false
  },
)

async function selectAvatar(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || uploading.value) return
  const owner = session.sessionId
  uploading.value = true
  action.value = ''
  saved.value = false
  try {
    const result = await uploadFile(file, 'AVATAR', 'consumer-profile')
    if (session.sessionId === owner) avatar.value = result
  } catch (reason) {
    if (session.sessionId === owner) action.value = errorMessage(reason)
  } finally {
    uploading.value = false
  }
}

async function checkAvatar() {
  const previous = avatar.value
  const owner = session.sessionId
  if (!previous || uploading.value) return
  uploading.value = true
  action.value = ''
  try {
    const result = await fileApi.get(previous.fileId)
    if (session.sessionId === owner) avatar.value = result
  } catch (reason) {
    if (session.sessionId === owner) action.value = errorMessage(reason)
  } finally {
    uploading.value = false
  }
}

async function save() {
  const version = value.value?.version
  if (
    saving.value ||
    uploading.value ||
    !version ||
    (avatar.value && avatar.value.status !== 'READY')
  )
    return
  const owner = session.sessionId
  saving.value = true
  action.value = ''
  saved.value = false
  try {
    const result = await consumerCenter.updateProfile({
      nickname: form.nickname.trim(),
      gender: form.gender,
      email: form.email.trim(),
      birthday: form.birthday || null,
      avatarFileId: avatar.value?.fileId,
      version,
    })
    if (session.sessionId !== owner) return
    if (result?.version !== version + 1) throw new Error('保存结果暂未确认，请重新加载资料。')
    avatar.value = undefined
    await load()
    if (session.sessionId === owner) saved.value = true
  } catch (reason) {
    if (session.sessionId === owner) action.value = errorMessage(reason)
  } finally {
    saving.value = false
  }
}
</script>
<template>
  <div class="cx-account-section cx-account-profile">
    <p v-if="loading" role="status">正在加载资料…</p>
    <PageState v-else-if="error" title="个人资料加载失败" :message="error" error @retry="load" />
    <template v-else-if="value">
      <header v-if="overview" class="member-welcome">
        <ProductImage v-if="value.avatarUrl" class="member-avatar" :src="value.avatarUrl" alt="" />
        <span class="member-initial" v-else><User /></span>
        <div>
          <h2>{{ value.nickname }}</h2>
          <p v-if="value.memberLevel && value.memberLevel !== '未设置'">{{ value.memberLevel }}</p>
        </div>
        <RouterLink to="/account/profile" class="button">个人资料</RouterLink>
      </header>
      <form v-else class="trade-section member-form" @submit.prevent="save">
        <div class="profile-avatar">
          <ProductImage
            v-if="avatar?.url || value.avatarUrl"
            :src="avatar?.url || value.avatarUrl || ''"
            alt="我的头像"
          />
          <label v-if="canEdit"
            >更换头像<input
              type="file"
              accept="image/jpeg,image/png,image/webp"
              :disabled="saving || uploading"
              @change="selectAvatar"
          /></label>
          <p v-if="uploading" role="status">正在处理头像…</p>
          <p v-if="avatar && avatar.status !== 'READY'" role="status">
            {{
              avatar.status === 'REJECTED'
                ? avatar.rejectionReason || '头像未通过校验'
                : '头像正在校验'
            }}
            <button
              type="button"
              class="text-button"
              :disabled="uploading"
              v-if="avatar.status !== 'REJECTED'"
              @click="checkAvatar"
            >
              刷新状态
            </button>
            <button type="button" class="text-button" @click="avatar = undefined">移除</button>
          </p>
        </div>
        <label
          >昵称<input v-model="form.nickname" required maxlength="20" :readonly="!canEdit"
        /></label>
        <label v-if="value.phone">手机号<input :value="value.phone" readonly /></label>
        <template v-if="canEdit">
          <label
            >性别<select v-model="form.gender">
              <option value="UNDISCLOSED">不公开</option>
              <option value="FEMALE">女</option>
              <option value="MALE">男</option>
            </select></label
          >
          <label>生日<input v-model="form.birthday" type="date" /></label>
          <label>邮箱<input v-model="form.email" type="email" maxlength="254" /></label>
          <button
            type="submit"
            class="button primary"
            :disabled="saving || uploading || Boolean(avatar && avatar.status !== 'READY')"
          >
            {{ saving ? '正在保存…' : '保存资料' }}
          </button>
        </template>
        <p v-else role="status">暂时只能查看资料。</p>
        <p v-if="saved" role="status" class="success-message">资料已保存。</p>
        <p v-if="action" role="alert" class="field-error">
          {{ action }} <button type="button" class="text-button" @click="load">重新加载</button>
        </p>
      </form>
    </template>
  </div>
</template>
<style scoped>
.profile-avatar :deep(img),
.member-avatar {
  width: 64px;
  height: 64px;
  border-radius: 50%;
  margin-bottom: 10px;
}
.profile-avatar {
  grid-column: 1 / -1;
}
</style>
