<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import PageState from '../components/PageState.vue'
const route = useRoute(),
  code = computed(() => String(route.params.code)),
  title = computed(() =>
    code.value === '403' ? '没有访问权限' : code.value === '503' ? '服务暂时不可用' : '页面不存在',
  )
</script>
<template>
  <PageState
    :title="title"
    :message="
      code === '403'
        ? '请使用已授权的账号访问。'
        : code === '503'
          ? '请稍后重试。'
          : '链接可能已失效。'
    "
    ><RouterLink to="/" class="button primary">返回商城</RouterLink
    ><RouterLink v-if="code === '403'" to="/login" class="button">重新登录</RouterLink></PageState
  >
</template>
