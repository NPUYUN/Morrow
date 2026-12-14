<script setup lang="ts">
defineProps<{ page: number; pages: number }>()
defineEmits<{ change: [number: number] }>()
</script>
<template>
  <nav v-if="pages > 1" class="pagination" aria-label="分页">
    <button type="button" class="button" :disabled="page <= 1" @click="$emit('change', page - 1)">
      上一页
    </button>
    <span aria-current="page">{{ page }} / {{ pages }}</span>
    <button
      type="button"
      class="button"
      :disabled="page >= pages || page >= 500"
      @click="$emit('change', page + 1)"
    >
      下一页
    </button>
  </nav>
</template>
