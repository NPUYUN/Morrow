<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import {
  addressApi,
  type AddressInput,
  type AreaOption,
  type ManagedAddress,
} from '../../api/addresses'
import { errorMessage } from '../../api/client'
const props = defineProps<{ initial: ManagedAddress | null; disabled: boolean }>()
const emit = defineEmits<{ save: [value: AddressInput]; cancel: [] }>()
const form = reactive({
  consignee: props.initial?.consignee || '',
  mobile: props.initial?.mobile || '',
  provinceId: '',
  cityId: '',
  areaId: '',
  addr: props.initial?.addr || '',
  postCode: props.initial?.postCode || '',
})
const options = reactive<AreaOption[][]>([[], [], []]),
  loading = reactive([false, false, false]),
  errors = reactive(['', '', '']),
  validation = ref('')
const controllers: (AbortController | undefined)[] = []
const pending = computed(() => loading.some(Boolean))
let disposed = false
async function regions(level: number, parent: string) {
  controllers[level]?.abort()
  const controller = new AbortController()
  controllers[level] = controller
  loading[level] = true
  errors[level] = ''
  try {
    const rows = await addressApi.areas(parent, level, controller.signal)
    if (disposed || controller.signal.aborted) return false
    if (!rows.length) throw new Error('该地区暂无下级地区，请重新选择。')
    options[level] = rows
    return true
  } catch (reason) {
    if (!disposed && !controller.signal.aborted) errors[level] = errorMessage(reason)
    return false
  } finally {
    if (!disposed && !controller.signal.aborted) loading[level] = false
  }
}
async function provinceChanged() {
  controllers[1]?.abort()
  controllers[2]?.abort()
  loading[1] = loading[2] = false
  form.cityId = form.areaId = ''
  options[1] = []
  options[2] = []
  errors[1] = errors[2] = ''
  if (form.provinceId) await regions(1, form.provinceId)
}
async function cityChanged() {
  controllers[2]?.abort()
  loading[2] = false
  form.areaId = ''
  options[2] = []
  errors[2] = ''
  if (form.cityId) await regions(2, form.cityId)
}
function submit() {
  if (props.disabled || pending.value) return
  const name = form.consignee.trim(),
    mobile = form.mobile.trim(),
    addr = form.addr.trim(),
    postCode = form.postCode.trim()
  const selected = [form.provinceId, form.cityId, form.areaId].map((id, level) =>
    options[level]!.find((row) => row.areaId === id),
  )
  if (
    Array.from(name).length < 2 ||
    Array.from(name).length > 20 ||
    !/^1[3-9]\d{9}$/.test(mobile) ||
    Array.from(addr).length < 5 ||
    Array.from(addr).length > 100 ||
    /[\u0000-\u001f\u007f]/.test(name + addr) ||
    (postCode && !/^\d{6}$/.test(postCode)) ||
    selected.some((row) => !row)
  ) {
    validation.value =
      '请完整选择省市区；收件人2–20字、详细地址5–100字，手机号11位，邮编为6位或留空。'
    return
  }
  validation.value = ''
  emit('save', {
    consignee: name,
    mobile,
    addr,
    postCode,
    provinceId: form.provinceId,
    cityId: form.cityId,
    areaId: form.areaId,
    province: selected[0]!.name,
    city: selected[1]!.name,
    area: selected[2]!.name,
    isDefault: 0,
  })
}
onMounted(async () => {
  if (!(await regions(0, '0')) || disposed) return
  const initial = props.initial
  if (
    !initial?.provinceId ||
    !options[0]!.some((row) => row.areaId === initial.provinceId && row.name === initial.province)
  )
    return
  form.provinceId = initial.provinceId
  if (
    !(await regions(1, form.provinceId)) ||
    disposed ||
    !initial.cityId ||
    !options[1]!.some((row) => row.areaId === initial.cityId && row.name === initial.city)
  )
    return
  form.cityId = initial.cityId
  if (!(await regions(2, form.cityId)) || disposed) return
  if (options[2]!.some((row) => row.areaId === initial.areaId && row.name === initial.area))
    form.areaId = initial.areaId || ''
})
onBeforeUnmount(() => {
  disposed = true
  controllers.forEach((controller) => controller?.abort())
})
</script>
<template>
  <form class="managed-form" @submit.prevent="submit" novalidate>
    <fieldset :disabled="disabled">
      <label class="managed-field"
        >收件人<input v-model="form.consignee" autocomplete="name" maxlength="40"
      /></label>
      <label class="managed-field"
        >联系电话<input v-model="form.mobile" type="tel" autocomplete="tel" maxlength="11"
      /></label>
      <div class="managed-regions">
        <label class="managed-field"
          >省份<select v-model="form.provinceId" :disabled="loading[0]" @change="provinceChanged">
            <option value="">{{ loading[0] ? '正在加载…' : '请选择省份' }}</option>
            <option v-for="row in options[0]" :key="row.areaId" :value="row.areaId">
              {{ row.name }}
            </option>
          </select></label
        ><label class="managed-field"
          >城市<select
            v-model="form.cityId"
            :disabled="!form.provinceId || loading[1]"
            @change="cityChanged"
          >
            <option value="">请选择城市</option>
            <option v-for="row in options[1]" :key="row.areaId" :value="row.areaId">
              {{ row.name }}
            </option>
          </select></label
        ><label class="managed-field"
          >区县<select v-model="form.areaId" :disabled="!form.cityId || loading[2]">
            <option value="">请选择区县</option>
            <option v-for="row in options[2]" :key="row.areaId" :value="row.areaId">
              {{ row.name }}
            </option>
          </select></label
        >
      </div>
      <template v-for="(error, level) in errors" :key="level"
        ><p v-if="error" class="managed-error" role="alert">
          {{ error }}
          <button
            type="button"
            class="text-button"
            :disabled="loading[level]"
            @click="regions(level, level === 0 ? '0' : level === 1 ? form.provinceId : form.cityId)"
          >
            重试加载{{ ['省份', '城市', '区县'][level] }}
          </button>
        </p></template
      >
      <label class="managed-field"
        >详细地址<textarea
          v-model="form.addr"
          autocomplete="street-address"
          maxlength="200"
        /></label
      ><label class="managed-field"
        >邮编（选填）<input
          v-model="form.postCode"
          inputmode="numeric"
          maxlength="6"
          autocomplete="postal-code"
      /></label>
      <p v-if="validation" class="managed-error" role="alert">{{ validation }}</p>
      <div class="managed-actions">
        <button class="button primary" type="submit" :disabled="disabled || pending">
          {{ disabled ? '正在保存…' : '保存退货地址' }}</button><button
          class="button"
          type="button"
          :disabled="disabled"
          @click="emit('cancel')"
        >
          取消
        </button>
      </div>
    </fieldset>
  </form>
</template>
<style scoped>
.managed-regions {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}
@media (max-width: 600px) {
  .managed-regions {
    grid-template-columns: 1fr;
    gap: 0;
  }
}
</style>
