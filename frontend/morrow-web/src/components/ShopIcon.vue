<script setup lang="ts">
import type { Component } from 'vue'
import {
  Grid,
  Shop,
  Ticket,
  Timer,
  Present,
  Calendar,
  Heart,
  User,
  Share,
  Check,
  Van,
  RefreshLeft,
  Shield,
  ChatDotRound,
  DeviceMobile,
  Headset,
} from '../consumer/icons'
defineProps<{ name: string }>()
const icons: Record<string, Component> = {
  category: Grid,
  shop: Shop,
  coupon: Ticket,
  activity: Timer,
  gift: Present,
  calendar: Calendar,
  heart: Heart,
  user: User,
  share: Share,
  check: Check,
  truck: Van,
  return: RefreshLeft,
  shield: Shield,
  message: ChatDotRound,
  digital: DeviceMobile,
  service: Headset,
}
</script>
<template><component :is="icons[name] || Shield" aria-hidden="true" /></template>
