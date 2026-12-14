<script setup lang="ts">
import { ref } from 'vue'
import { money, toCents } from '../../lib/money'
const props = defineProps<{ levels: { memberLevelId: string; name: string }[] }>()
const prices = defineModel<{ memberLevelId: string; priceFee: number }[]>()
const level = ref(''),
  price = ref(''),
  error = ref('')
function add() {
  const fee = toCents(price.value)
  error.value = ''
  if (
    !props.levels.some((item) => item.memberLevelId === level.value) ||
    fee === undefined ||
    fee < 0 ||
    (prices.value?.length || 0) >= 20
  ) {
    error.value = '请选择有效等级，并填写非负金额；最多20档。'
    return
  }
  prices.value = [
    ...(prices.value || []).filter((item) => item.memberLevelId !== level.value),
    { memberLevelId: level.value, priceFee: fee },
  ]
  level.value = ''
  price.value = ''
}
</script>
<template>
  <fieldset>
    <legend>会员价</legend>
    <p v-for="item in prices" :key="item.memberLevelId">
      {{
        levels.find((level) => level.memberLevelId === item.memberLevelId)?.name ||
        `等级 ${item.memberLevelId}`
      }}
      · {{ money(item.priceFee) }}
      <button
        type="button"
        class="text-button"
        @click="prices = prices?.filter((value) => value.memberLevelId !== item.memberLevelId)"
      >
        移除
      </button>
    </p>
    <div class="managed-actions">
      <label class="managed-field"
        >会员等级<select v-model="level">
          <option value="">选择等级</option>
          <option v-for="item in levels" :key="item.memberLevelId" :value="item.memberLevelId">
            {{ item.name }}
          </option>
        </select></label
      >
      <label class="managed-field">价格（元）<input v-model="price" inputmode="decimal" /></label>
      <button type="button" class="button" @click="add">设置会员价</button>
    </div>
    <p v-if="error" class="field-error" role="alert">{{ error }}</p>
  </fieldset>
</template>
