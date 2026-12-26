<script setup lang="ts">
import { vLoadingImage } from '../lib/loadingImage'
import { nextTick, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { portalApi } from './api'
import { merchantResources } from './schema'
import { errorMessage } from '../api/client'
import { readImage } from '../lib/image-input'
import { prototypeMode } from '../lib/mode'
import { adminPath } from '../lib/site'
const route = useRoute(),
  router = useRouter(),
  schema = merchantResources[0]
const form = ref<Record<string, any>>({
    name: '',
    category: '数码配件',
    brand: '',
    price: 299,
    stock: 50,
    image: '',
    description: '',
  }),
  skus = ref([{ name: '标准款', price: 299, stock: 50, code: 'XD-001' }]),
  step = ref(1),
  saving = ref(false),
  error = ref(''),
  imageLoading = ref(false),
  loading = ref(Boolean(route.params.id))
const steps = ['基础信息', '图片与详情', '销售规格', '检查并提交']
onMounted(async () => {
  if (route.params.id) {
    try {
      const row = (await portalApi.list(schema.api)).list.find((row) => row.id === route.params.id)
      if (row) {
        form.value = { ...row }
        if (Array.isArray(row.skus)) skus.value = row.skus
      } else error.value = '商品不存在或已下架，请返回列表。'
    } catch (e) {
      error.value = errorMessage(e)
    } finally {
      loading.value = false
    }
  }
})
async function upload(event: Event) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (!file) return
  imageLoading.value = true
  error.value = ''
  try {
    form.value.image = await readImage(file)
  } catch (e) {
    error.value = errorMessage(e)
    ;(event.target as HTMLInputElement).value = ''
  } finally {
    imageLoading.value = false
  }
}
function validate(target: number) {
  if (!String(form.value.name || '').trim()) {
    step.value = 1
    return '请填写商品名称。'
  }
  if (!form.value.category) {
    step.value = 1
    return '请选择商品分类。'
  }
  if (target >= 2 && !form.value.image) {
    step.value = 2
    return '请上传商品主图。'
  }
  if (
    target >= 3 &&
    (!skus.value.length ||
      skus.value.some(
        (s) =>
          !s.name.trim() ||
          !Number.isFinite(s.price) ||
          s.price <= 0 ||
          !Number.isInteger(s.stock) ||
          s.stock < 0,
      ))
  ) {
    step.value = 3
    return '请填写规格、正数价格和非负整数库存。'
  }
  if (target >= 3 && new Set(skus.value.map((s) => s.name.trim())).size !== skus.value.length) {
    step.value = 3
    return '规格名称不能重复。'
  }
  return ''
}
async function showError(message: string) {
  error.value = message
  await nextTick()
  document.querySelector<HTMLElement>('.product-editor [role=alert]')?.focus()
}
async function goStep(target: number) {
  if (saving.value || imageLoading.value || loading.value) return
  if (target > step.value) {
    const message = validate(target - 1)
    if (message) {
      await showError(message)
      return
    }
  }
  error.value = ''
  step.value = target
}
function next() {
  goStep(Math.min(4, step.value + 1))
}
async function submit() {
  if (saving.value || imageLoading.value || loading.value) return
  const validation = validate(3)
  if (validation) {
    await showError(validation)
    return
  }
  if (!prototypeMode && /^(data:|blob:)/.test(String(form.value.image))) {
    await showError('图片尚未上传成功，请稍后重试。')
    return
  }
  form.value.price = Math.min(...skus.value.map((s) => s.price))
  form.value.stock = skus.value.reduce((sum, s) => sum + s.stock, 0)
  saving.value = true
  try {
    await portalApi.save(
      schema.api,
      { ...form.value, skus: skus.value, status: '待审核' },
      Boolean(route.params.id),
    )
    sessionStorage.setItem('morrow.merchant.productSaved', '1')
    await router.push(adminPath('merchant', 'products'))
  } catch (e) {
    error.value = errorMessage(e)
  } finally {
    saving.value = false
  }
}
</script>
<template>
  <div class="admin-page-heading">
    <h1>{{ route.params.id ? '编辑商品' : '发布商品' }}</h1>
    <RouterLink :to="adminPath('merchant', 'products')" class="button">返回商品列表</RouterLink>
  </div>
  <ol class="editor-steps">
    <li
      v-for="(name, index) in steps"
      :key="name"
      :class="{ active: step === index + 1, done: step > index + 1 }"
    >
      <button
        :disabled="saving || imageLoading || loading"
        :aria-current="step === index + 1 ? 'step' : undefined"
        @click="goStep(index + 1)"
      >
        <span>{{ index + 1 }}</span>{{ name }}
      </button>
    </li>
  </ol>
  <section class="admin-surface">
    <p v-if="loading" role="status">正在加载商品…</p>
    <form v-else class="product-editor" novalidate @submit.prevent="step < 4 ? next() : submit()">
      <template v-if="step === 1"
        ><h2>基础信息</h2>
        <label
          >商品名称<input
            v-model="form.name"
            maxlength="100"
            required
            aria-required="true" /></label
        ><label
          >商品分类<select v-model="form.category">
            <option>数码配件</option>
            <option>居家生活</option>
            <option>服饰鞋包</option>
            <option>美妆个护</option>
            <option>食品饮品</option>
          </select></label
        ><label>品牌<input v-model="form.brand" /></label
        ><label>商品卖点<input v-model="form.sellingPoint" maxlength="80" /></label></template
      ><template v-if="step === 2"
        ><h2>图片与详情</h2>
        <label
          >商品主图
          <div class="editor-image">
            <img v-loading-image v-if="form.image" :src="form.image" alt="商品主图预览" /><input
              type="file"
              accept="image/png,image/jpeg,image/webp"
              @change="upload"
              :disabled="imageLoading || saving"
            />
          </div>
          <span class="muted">PNG、JPEG或WebP，2MB以内</span
          ><span v-if="imageLoading" role="status">正在检查图片…</span></label
        ><label
          >商品详情<textarea
            v-model="form.description"
            rows="9"
            placeholder="介绍材质、尺寸、使用方式等信息"
          /></label></template
      ><template v-if="step === 3"
        ><div class="surface-heading">
          <h2>SKU 价格与库存</h2>
          <button
            type="button"
            class="button"
            @click="skus.push({ name: '', price: 0, stock: 0, code: '' })"
          >
            添加规格
          </button>
        </div>
        <div class="table-scroll">
          <table class="data-table sku-editor">
            <thead>
              <tr>
                <th>规格</th>
                <th>售价（元）</th>
                <th>库存</th>
                <th>商家编码</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(sku, index) in skus" :key="index">
                <td><input v-model="sku.name" :aria-label="`规格 ${index + 1}`" required /></td>
                <td>
                  <input
                    v-model.number="sku.price"
                    type="number"
                    min="0.01"
                    step="0.01"
                    aria-label="SKU 售价"
                    required
                  />
                </td>
                <td>
                  <input
                    v-model.number="sku.stock"
                    type="number"
                    min="0"
                    step="1"
                    aria-label="SKU 库存"
                    required
                  />
                </td>
                <td><input v-model="sku.code" aria-label="商家编码" /></td>
                <td>
                  <button
                    class="text-button"
                    type="button"
                    :disabled="skus.length === 1"
                    @click="skus.splice(index, 1)"
                  >
                    移除
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div></template
      ><template v-if="step === 4"
        ><h2>检查商品信息</h2>
        <dl class="detail-list">
          <div>
            <dt>商品名称</dt>
            <dd>{{ form.name || '未填写' }}</dd>
          </div>
          <div>
            <dt>商品分类</dt>
            <dd>{{ form.category }}</dd>
          </div>
          <div>
            <dt>品牌</dt>
            <dd>{{ form.brand || '未填写' }}</dd>
          </div>
          <div>
            <dt>规格数量</dt>
            <dd>{{ skus.length }}</dd>
          </div>
          <div>
            <dt>发布后状态</dt>
            <dd>待平台审核</dd>
          </div>
        </dl></template
      >
      <p v-if="error" class="field-error" role="alert" tabindex="-1">{{ error }}</p>
      <footer class="editor-actions">
        <button
          v-if="step > 1"
          class="button"
          type="button"
          :disabled="saving || imageLoading"
          @click="goStep(step - 1)"
        >
          上一步</button
        ><button class="button primary" :disabled="saving || imageLoading">
          {{ step < 4 ? '下一步' : saving ? '正在提交…' : '提交审核' }}
        </button>
      </footer>
    </form>
  </section>
</template>
