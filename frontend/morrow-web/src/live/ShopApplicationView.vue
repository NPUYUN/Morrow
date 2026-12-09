<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { consumerCenter, type ApplicationDraft } from '../api/consumer-center'
import { errorMessage } from '../api/client'
import { shopApi, type Category } from '../api/shop'
import { uploadFile, fileApi, type FileInfo } from '../api/files'
import { useSession } from '../stores/session'
import PageState from '../components/PageState.vue'
import { sendConsumerIntent, useConsumerProjection } from './useConsumerProjection'
const session = useSession()
const { value, loading, error, load } = useConsumerProjection(consumerCenter.application)
const categories = ref<Category[]>([])
const form = ref<ApplicationDraft>({
  shopName: '',
  contactName: '',
  contactPhone: '',
  categoryIds: [],
  description: '',
  businessAddress: '',
  qualificationFileIds: [],
  version: 0,
})
const uploads = ref<FileInfo[]>([])
const busy = ref(false)
const notice = ref('')
const editable = computed(
  () =>
    !loading.value &&
    !error.value &&
    (!value.value || ['DRAFT', 'REJECTED'].includes(value.value.status)),
)
const ready = computed(() => [
  ...new Set([
    ...form.value.qualificationFileIds,
    ...uploads.value.filter((file) => file.status === 'READY').map((file) => file.fileId),
  ]),
])
const labels = { DRAFT: '草稿', SUBMITTED: '审核中', APPROVED: '已通过', REJECTED: '审核未通过' }
watch(value, (application) => {
  if (!application) return
  const {
    shopName,
    contactName,
    contactPhone,
    categoryIds,
    description,
    businessAddress,
    qualificationFileIds,
    version,
  } = application
  form.value = {
    shopName,
    contactName,
    contactPhone,
    categoryIds: [...categoryIds],
    description,
    businessAddress,
    qualificationFileIds: [...qualificationFileIds],
    version,
  }
})
shopApi
  .categories()
  .then((result) => {
    categories.value = result.filter((entry) => entry.level === 2)
  })
  .catch(() => {})
async function upload(event: Event) {
  const element = event.target as HTMLInputElement
  const file = element.files?.[0]
  element.value = ''
  if (!file || busy.value || ready.value.length >= 9) return
  busy.value = true
  notice.value = ''
  try {
    uploads.value.push(await uploadFile(file, 'SHOP_QUALIFICATION', 'shop-application'))
  } catch (reason) {
    notice.value = errorMessage(reason)
  } finally {
    busy.value = false
  }
}
async function refresh(file: FileInfo) {
  try {
    Object.assign(file, await fileApi.get(file.fileId))
  } catch (reason) {
    notice.value = errorMessage(reason)
  }
}
async function save(submit: boolean) {
  if (busy.value || !editable.value) return
  busy.value = true
  notice.value = ''
  const owner = session.sessionId
  const input = { ...form.value, qualificationFileIds: ready.value }
  try {
    if (submit && (ready.value.length < 1 || uploads.value.some((item) => item.status !== 'READY')))
      throw new Error('请等待资质文件校验通过，或移除无效文件。')
    const result = submit
      ? await sendConsumerIntent('shop-application.submit', input, consumerCenter.submitApplication)
      : await consumerCenter.saveApplication(input)
    if (session.sessionId !== owner) return
    if (!result?.applicationId) throw new Error('申请结果尚未确认，请重新加载。')
    uploads.value = []
    await load()
    notice.value = submit ? '申请已提交。' : '草稿已保存。'
  } catch (reason) {
    if (session.sessionId === owner) notice.value = errorMessage(reason)
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <h1>申请开店</h1>
  <p v-if="loading" role="status">正在加载开店申请…</p>
  <PageState v-else-if="error" title="开店申请加载失败" :message="error" error @retry="load" />
  <template v-else>
    <section v-if="value" class="trade-section">
      <h2>{{ labels[value.status] }}</h2>
      <p v-if="value.rejectionReason">{{ value.rejectionReason }}</p>
      <p v-if="value.merchantUserName">商家账号 {{ value.merchantUserName }}</p>
      <RouterLink v-if="value.shopId" :to="`/shops/${value.shopId}`">查看店铺</RouterLink>
    </section>
    <form class="trade-section member-form" @submit.prevent="save(true)">
      <fieldset :disabled="busy || !editable">
        <label
          >店铺名称<input v-model="form.shopName" required minlength="2" maxlength="30"
        /></label>
        <label
          >负责人<input v-model="form.contactName" required minlength="2" maxlength="20"
        /></label>
        <label
          >联系电话<input
            v-model="form.contactPhone"
            required
            type="tel"
            pattern="1[3-9][0-9]{9}"
            maxlength="11"
        /></label>
        <label
          >经营地址<input v-model="form.businessAddress" required minlength="5" maxlength="200"
        /></label>
        <label>店铺介绍<textarea v-model="form.description" maxlength="500" /></label>
        <fieldset>
          <legend>经营分类</legend>
          <label v-for="category in categories" :key="category.categoryId" class="check-label"
            ><input type="checkbox" v-model="form.categoryIds" :value="category.categoryId" />{{
              category.name
            }}</label
          >
        </fieldset>
        <label
          >资质文件<input
            type="file"
            accept="image/jpeg,image/png,image/webp,application/pdf"
            @change="upload"
        /></label>
        <p v-for="file in uploads" :key="file.fileId">
          {{ file.fileId }} · {{ file.status }}
          <button
            type="button"
            class="text-button"
            v-if="file.status === 'PROCESSING'"
            @click="refresh(file)"
          >
            刷新状态
          </button>
          <button
            type="button"
            class="text-button"
            @click="uploads = uploads.filter((item) => item.fileId !== file.fileId)"
          >
            移除
          </button>
        </p>
        <p v-for="id in form.qualificationFileIds" :key="id">
          资质文件 {{ id }}
          <button
            type="button"
            class="text-button"
            @click="
              form.qualificationFileIds = form.qualificationFileIds.filter((item) => item !== id)
            "
          >
            移除
          </button>
        </p>
        <button type="button" class="button" @click="save(false)">保存草稿</button>
        <button type="submit" class="button primary">提交申请</button>
      </fieldset>
    </form>
  </template>
  <p v-if="notice" role="status">{{ notice }}</p>
</template>
<style scoped>
fieldset {
  border: 0;
  padding: 0;
  display: grid;
  gap: 16px;
  min-width: 0;
}
</style>
