<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import ConsumerApp from './ConsumerApp.vue'
import AdminLayout from './portal/AdminLayout.vue'
import PrototypeToolbar from '@prototype/toolbar'
import { prototypeMode } from './lib/mode'
const route = useRoute()
const admin = computed(
  () =>
    prototypeMode &&
    /^\/(merchant|platform)(\/|$)/.test(route.path) &&
    !route.path.endsWith('/login'),
)
</script>
<template>
  <PrototypeToolbar v-if="prototypeMode" />
  <template v-if="admin">
    <AdminLayout><RouterView :key="route.path" /></AdminLayout>
  </template>
  <ConsumerApp v-else />
</template>
