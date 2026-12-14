<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'

const route = useRoute()
const title = computed(() => String(route.meta.title || '功能暂不可用'))
</script>

<template>
  <section class="admin-surface unavailable-feature">
    <h1>{{ title }}</h1>
    <p role="status">此功能暂未开放。</p>
    <RouterLink to="/" class="button">返回首页</RouterLink>
  </section>
</template>
