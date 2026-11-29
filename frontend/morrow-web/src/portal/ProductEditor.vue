<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { portalApi } from './api'
import { merchantResources } from './schema'
import { errorMessage } from '../api/client'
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
  error = ref('')
const steps = ['基础信息', '图片与详情', '销售规格', '检查并提交']
onMounted(async () => {
  if (route.params.id) {
    try {
      const row = (await portalApi.list(schema.api)).list.find((row) => row.id === route.params.id)
      if (row) {
        form.value = { ...row }
        if (Array.isArray(row.skus)) skus.value = row.skus
      }
    } catch (e) {
      error.value = errorMessage(e)
    }
  }
})
function upload(event: Event) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (file) form.value.image = URL.createObjectURL(file)
}
function next() {
  if (step.value === 1 && !String(form.value.name).trim()) {
    error.value = '请填写商品名称。'
    return
  }
  error.value = ''
  step.value = Math.min(4, step.value + 1)
}
async function submit() {
  if (!String(form.value.name).trim()) {
    step.value = 1
    error.value = '请填写商品名称。'
    return
  }
  if (
    skus.value.some(
      (s) =>
        !s.name.trim() ||
        !Number.isFinite(s.price) ||
        s.price <= 0 ||
        !Number.isInteger(s.stock) ||
        s.stock < 0,
    )
  ) {
    step.value = 3
    error.value = '请填写规格、正数价格和非负整数库存。'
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
    router.push(adminPath('merchant', 'products'))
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
      <button @click="step = index + 1">
        <span>{{ index + 1 }}</span>{{ name }}
      </button>
    </li>
  </ol>
  <section class="admin-surface">
    <form class="product-editor" @submit.prevent="step < 4 ? next() : submit()">
      <template v-if="step === 1"
        ><h2>基础信息</h2>
        <label>商品名称<input v-model="form.name" maxlength="100" required /></label
        ><label
          >商品分类<select v-model="form.category">
            <option>数码配件</option>
            <option>居家生活</option>
            <option>服饰鞋包</option>
          </select></label
        ><label>品牌<input v-model="form.brand" /></label
        ><label>商品卖点<input v-model="form.sellingPoint" maxlength="80" /></label></template
      ><template v-if="step === 2"
        ><h2>图片与详情</h2>
        <label
          >商品主图
          <div class="editor-image">
            <img v-if="form.image" :src="form.image" alt="商品主图预览" /><input
              type="file"
              accept="image/png,image/jpeg,image/webp"
              @change="upload"
            /></div></label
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
      <p v-if="error" class="field-error" role="alert">{{ error }}</p>
      <footer class="editor-actions">
        <button v-if="step > 1" class="button" type="button" @click="step--">上一步</button
        ><button class="button primary" :disabled="saving">
          {{ step < 4 ? '下一步' : saving ? '正在提交…' : '提交审核' }}
        </button>
      </footer>
    </form>
  </section>
</template>
