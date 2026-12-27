<script setup lang="ts">
import { onMounted, ref } from 'vue'

defineProps<{ title: string }>()
const emit = defineEmits<{ cancel: []; confirm: [] }>()
const dialog = ref<HTMLDialogElement>()
onMounted(() => dialog.value?.showModal())
</script>

<template>
  <dialog ref="dialog" aria-labelledby="write-title" @cancel.prevent="emit('cancel')">
    <h3 id="write-title">{{ title }}</h3>
    <slot />
    <footer>
      <button type="button" class="button" autofocus @click="emit('cancel')">返回核对</button>
      <button type="button" class="button primary" @click="emit('confirm')">确认提交</button>
    </footer>
  </dialog>
</template>

<style scoped>
dialog {
  color: inherit;
  border: 0;
  border-radius: 14px;
  padding: 24px;
  width: min(420px, 90vw);
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}
dialog::backdrop {
  background: rgb(10 24 42 / 45%);
}
footer {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 12px;
  margin-top: 20px;
}
</style>
