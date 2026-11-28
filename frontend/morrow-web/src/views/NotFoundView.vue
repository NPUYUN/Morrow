<script setup lang="ts">
import PageState from '../components/PageState.vue'
</script>
<template>
  <PageState title="页面不存在" message="链接可能已失效。"
    ><RouterLink to="/" class="button primary">返回商城</RouterLink></PageState
  >
</template>
