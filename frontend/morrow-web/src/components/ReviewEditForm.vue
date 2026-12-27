<script setup lang="ts">
import { onUnmounted, ref } from 'vue'
import { serviceApi, type ReviewMine } from '../api/services'
import { errorMessage, operationState } from '../api/client'
import { fileApi, uploadFile, type FileInfo } from '../api/files'
import { useSession } from '../stores/session'
import ProductImage from './ProductImage.vue'
import ReviewContentCheck from './ReviewContentCheck.vue'
const props = defineProps<{ review: ReviewMine }>(),
  emit = defineEmits<{ close: []; refresh: [] }>()
const session = useSession(),
  content = ref(props.review.content),
  busy = ref(false),
  unknown = ref(false),
  notice = ref('')
const original = ref(
    (props.review.imageFileIds || []).map((id, index) => ({ id, url: props.review.images[index] })),
  ),
  files = ref<FileInfo[]>([])
let alive = true
const current = () => session.sessionId + ':' + props.review.reviewId
async function upload(event: Event) {
  const input = event.target as HTMLInputElement,
    file = input.files?.[0]
  input.value = ''
  if (!file || busy.value || unknown.value || original.value.length + files.value.length >= 9)
    return
  const owner = current()
  busy.value = true
  try {
    const result = await uploadFile(file, 'REVIEW', `review-edit-${props.review.reviewId}`)
    if (alive && current() === owner) files.value.push(result)
  } catch (error) {
    if (alive && current() === owner) notice.value = errorMessage(error)
  } finally {
    if (alive && current() === owner) busy.value = false
  }
}
async function refreshFile(id: string) {
  const owner = current()
  try {
    const value = await fileApi.get(id)
    if (alive && owner === current())
      files.value = files.value.map((file) => (file.fileId === id ? value : file))
  } catch (error) {
    if (alive && owner === current()) notice.value = errorMessage(error)
  }
}
async function submit() {
  if (busy.value || unknown.value || props.review.canEdit !== true) return
  if (!Array.isArray(props.review.imageFileIds)) {
    notice.value = '图片信息尚未确认，请刷新评价。'
    return
  }
  if (files.value.some((file) => file.status !== 'READY')) {
    notice.value = '请等待图片校验完成，或移除未通过的图片。'
    return
  }
  const owner = current()
  busy.value = true
  notice.value = ''
  try {
    const result = await serviceApi.editReview(props.review.reviewId, {
      content: content.value.trim(),
      imageFileIds: [
        ...original.value.map((file) => file.id),
        ...files.value.map((file) => file.fileId),
      ],
      version: props.review.version,
    })
    if (!alive || owner !== current()) return
    if (
      result.reviewId !== props.review.reviewId ||
      result.version <= props.review.version ||
      result.status !== 'PENDING'
    )
      throw new Error('修改结果待确认，请读取最新评价。')
    emit('refresh')
    emit('close')
  } catch (error) {
    if (alive && owner === current()) {
      unknown.value = ['UNKNOWN', 'PROCESSING'].includes(operationState(error) || 'UNKNOWN')
      notice.value = unknown.value ? '修改结果待确认，请先读取最新评价。' : errorMessage(error)
    }
  } finally {
    if (alive && owner === current()) busy.value = false
  }
}
onUnmounted(() => {
  alive = false
})
</script>
<template>
  <form class="trade-section member-form" @submit.prevent="submit">
    <h3>编辑评价</h3>
    <label
      >内容<textarea v-model="content" maxlength="500" :disabled="busy || unknown" required />
    </label>
    <ReviewContentCheck :content="content" :disabled="busy || unknown" />
    <div v-for="file in original" :key="file.id">
      <ProductImage :src="file.url || undefined" alt="原评价图片" /><button
        type="button"
        class="button"
        :disabled="busy || unknown"
        @click="original = original.filter((item) => item.id !== file.id)"
      >
        移除
      </button>
    </div>
    <label
      >添加图片<input
        type="file"
        accept="image/jpeg,image/png,image/webp"
        :disabled="busy || unknown || original.length + files.length >= 9"
        @change="upload"
    /></label>
    <div v-for="file in files" :key="file.fileId">
      <ProductImage :src="file.url || undefined" alt="新评价图片" /><span>{{
        file.status === 'READY' ? '已就绪' : file.status === 'REJECTED' ? '未通过校验' : '正在校验'
      }}</span
      ><button
        v-if="file.status !== 'READY'"
        type="button"
        class="button"
        @click="refreshFile(file.fileId)"
      >
        查询图片状态</button
      ><button
        type="button"
        class="button"
        :disabled="busy || unknown"
        @click="files = files.filter((item) => item.fileId !== file.fileId)"
      >
        移除
      </button>
    </div>
    <p v-if="notice" role="status">{{ notice }}</p>
    <button class="button primary" :disabled="busy || unknown || !content.trim()">
      保存并重新审核</button
    ><button type="button" class="button" :disabled="busy" @click="emit('refresh')">
      读取最新评价</button
    ><button type="button" class="button" :disabled="busy" @click="emit('close')">取消编辑</button>
  </form>
</template>
