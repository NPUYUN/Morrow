<script setup lang="ts">
import { computed } from 'vue'
const props = defineProps<{ value: unknown }>()
const tone = computed(() => {
  const value = String(props.value ?? '')
  if (/驳回|失败|异常|拒绝/.test(value)) return 'error'
  if (/停用|关闭|过期|草稿|下架/.test(value)) return 'muted'
  if (/待审核|待处理|待付款|待发货|待寄回|待验收|未开始/.test(value)) return 'warning'
  if (/待收货|处理中|配送中|退货中|退款中/.test(value)) return 'info'
  return 'success'
})
</script>
<template>
  <span class="status-pill" :class="tone">{{ value }}</span>
</template>
