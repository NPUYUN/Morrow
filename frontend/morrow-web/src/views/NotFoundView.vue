<script setup lang="ts">
import PageState from '../components/PageState.vue'
import { siteRole } from '../lib/site'
const admin = siteRole === 'merchant' || siteRole === 'platform'
</script>
<template>
  <PageState title="页面不存在" message="链接可能已失效。"
    ><RouterLink to="/" class="button primary">{{
      admin ? '返回工作台' : '返回商城'
    }}</RouterLink></PageState
  >
</template>
