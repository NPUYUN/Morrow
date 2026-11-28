<script setup lang="ts">
import { Warning, Search } from '@element-plus/icons-vue'
defineProps<{ title: string; message?: string; error?: boolean }>()
defineEmits<{ retry: [] }>()
</script>
<template>
  <section class="page-state" :role="error ? 'alert' : 'status'">
    <component :is="error ? Warning : Search" class="state-icon" aria-hidden="true" />
    <h2>{{ title }}</h2>
    <p v-if="message">{{ message }}</p>
    <button v-if="error" class="button primary" @click="$emit('retry')">重新加载</button>
    <slot />
  </section>
</template>
