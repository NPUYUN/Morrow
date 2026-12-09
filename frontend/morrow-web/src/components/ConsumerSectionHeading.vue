<script setup lang="ts">
defineProps<{ title: string; to?: string; action?: string }>()
</script>
<template>
  <header class="consumer-section-heading">
    <h2>{{ title }}</h2>
    <RouterLink v-if="to" :to="to"
      >{{ action || '查看全部' }}<span aria-hidden="true"> ›</span></RouterLink
    ><slot />
  </header>
</template>
