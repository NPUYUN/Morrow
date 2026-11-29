<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'

const route = useRoute()
const title = computed(() => String(route.meta.title || '功能暂不可用'))
</script>

<template>
  <section class="admin-surface unavailable-feature">
    <h1>{{ title }}</h1>
    <p role="status">
      此功能对应的专用 v1 接口尚未接入。当前页面不会读取原型聚合接口，也不会展示模拟业务数据。
    </p>
  </section>
</template>
