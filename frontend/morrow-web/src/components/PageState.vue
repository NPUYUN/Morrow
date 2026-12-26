<script setup lang="ts">
import { Warning as StoreWarning, Magnify } from '../consumer/icons'
import { Warning as DefaultWarning, Search as DefaultSearch } from '@element-plus/icons-vue'
const Warning = __MORROW_SITE__ === 'consumer' ? StoreWarning : DefaultWarning
const Search = __MORROW_SITE__ === 'consumer' ? Magnify : DefaultSearch
withDefaults(
  defineProps<{ title: string; message?: string; error?: boolean; retryable?: boolean }>(),
  { retryable: true },
)
defineEmits<{ retry: [] }>()
</script>
<template>
  <section class="page-state" :role="error ? 'alert' : 'status'">
    <component :is="error ? Warning : Search" class="state-icon" aria-hidden="true" />
    <h2>{{ title }}</h2>
    <p v-if="message">{{ message }}</p>
    <button v-if="error && retryable !== false" class="button primary" @click="$emit('retry')">
      重新加载
    </button>
    <slot />
  </section>
</template>
