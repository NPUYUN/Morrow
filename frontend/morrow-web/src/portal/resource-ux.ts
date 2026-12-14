import type { Row } from './api'
import type { Resource } from './schema'

export function requiredResourceField(key: string, field: string) {
  return (
    field === 'name' ||
    (
      (
        {
          categories: ['parent', 'sort', 'status'],
          attributes: ['values', 'status'],
          inventory: ['sku', 'stock', 'reason'],
          employees: ['account', 'phone', 'role', 'status'],
          roles: ['permissions', 'status'],
          banners: ['image', 'product', 'sort', 'status'],
          coupons: ['threshold', 'discount', 'quantity', 'expiry'],
          activities: ['product', 'discount', 'start', 'expiry'],
          settings: ['contact', 'address'],
          'hot-search': ['content', 'sort', 'status'],
        } as Record<string, string[]>
      )[key] || []
    ).includes(field)
  )
}

export function merchantAction(key: string, row: Row): string {
  if (key === 'orders') return row.status === '待发货' ? '发货' : ''
  if (key === 'products')
    return row.status === '已上架' ? '下架' : row.status === '已下架' ? '上架' : ''
  if (key === 'aftersales')
    return row.status === '待审核' ? '审核' : row.status === '待验收' ? '验收' : ''
  if (key === 'reviews') return row.reply ? '' : '回复'
  return ''
}
export function validateResource(schema: Resource, form: Record<string, any>, action = ''): string {
  if (action === '发货') {
    if (!form.carrier) return '请选择承运商。'
    if (!/^[a-zA-Z0-9-]{6,40}$/.test(String(form.tracking || '').trim()))
      return '请填写6—40位字母、数字或短横线组成的物流单号。'
    return ''
  }
  if (['审核', '处理', '验收'].includes(action)) {
    if (!form.decision) return '请选择处理结果。'
    if (['已驳回', '不通过'].includes(form.decision) && !String(form.reason || '').trim())
      return '请填写驳回原因。'
    return ''
  }
  if (action === '回复') return String(form.reply || '').trim() ? '' : '请填写回复内容。'
  if (action) return ''
  for (const field of schema.fields) {
    const value = form[field.key]
    if (
      (requiredResourceField(schema.key, field.key) || field.required) &&
      (value === undefined || value === null || String(value).trim() === '')
    )
      return `请填写${field.label}。`
    if (
      field.type === 'number' &&
      value !== '' &&
      value !== undefined &&
      (!Number.isFinite(Number(value)) || Number(value) < 0)
    )
      return `${field.label}须为非负数。`
    if (
      ['sort', 'stock', 'quantity', 'reserved'].includes(field.key) &&
      !Number.isSafeInteger(Number(value))
    )
      return `${field.label}须为非负整数。`
  }
  if (schema.key === 'attributes' && !String(form.values || '').trim())
    return '请填写属性值，多个值用逗号分隔。'
  if (schema.key === 'attributes') {
    const values = String(form.values || '')
      .split(/[,，]/)
      .map((value) => value.trim())
      .filter(Boolean)
    if (!values.length) return '请填写有效属性值。'
    if (new Set(values).size !== values.length) return '属性值不能重复。'
  }
  if (
    schema.key === 'coupons' &&
    (!(Number(form.discount) > 0) || !(Number(form.quantity) > 0) || !form.expiry)
  )
    return '请填写大于0的优惠金额、发放数量和截止日期。'
  if (
    schema.key === 'activities' &&
    (!form.product ||
      !form.start ||
      !form.expiry ||
      form.start >= form.expiry ||
      (schema.fields.some((f) => f.key === 'discount') && !(Number(form.discount) > 0)))
  )
    return schema.fields.some((f) => f.key === 'discount')
      ? '请填写活动商品、正数活动价，结束日期须晚于开始日期。'
      : '请填写活动商品，结束日期须晚于开始日期。'
  if (schema.key === 'employees' && (!/^1\d{10}$/.test(String(form.phone || '')) || !form.account))
    return '请填写登录账号和11位手机号。'
  return ''
}
export function csvText(columns: { key: string; label: string }[], rows: Row[]) {
  const escape = (value: unknown) => {
    let text = Array.isArray(value) ? value.join('、') : String(value ?? '')
    if (/^\s*[=+\-@\t\r]/.test(text)) text = "'" + text
    return '"' + text.replaceAll('"', '""') + '"'
  }
  return (
    '\uFEFF' +
    [
      columns.map((c) => escape(c.label)).join(','),
      ...rows.map((row) => columns.map((c) => escape(row[c.key])).join(',')),
    ].join('\r\n')
  )
}
