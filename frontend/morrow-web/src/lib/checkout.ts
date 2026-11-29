import { computed, ref } from 'vue'
import type { InvoiceInput, QuoteInput } from '../api/trade'
import { siteStorageKey } from './site'

interface PendingSubmission {
  quoteId: string
  input: QuoteInput
}

const recoveryKey = siteStorageKey('checkout.pendingSubmission')

function readPendingSubmission(): PendingSubmission | null {
  try {
    const stored = JSON.parse(
      sessionStorage.getItem(recoveryKey) || 'null',
    ) as PendingSubmission | null
    if (
      stored &&
      typeof stored.quoteId === 'string' &&
      stored.quoteId &&
      typeof stored.input?.addressId === 'string' &&
      Array.isArray(stored.input.cartItemIds)
    )
      return stored
  } catch {
    /* An unreadable browser marker cannot determine the server outcome. */
  }
  return null
}

/** Keep the original quote and input available until submission is definitively resolved. */
export function useCheckoutSubmissionRecovery() {
  const pending = ref<PendingSubmission | null>(readPendingSubmission())
  const frozen = computed(() => pending.value !== null)

  function begin(quoteId: string, input: QuoteInput) {
    if (pending.value && pending.value.quoteId !== quoteId) {
      throw new Error('上次订单提交结果尚未确定，请先恢复同一报价。')
    }
    if (!pending.value)
      pending.value = { quoteId, input: JSON.parse(JSON.stringify(input)) as QuoteInput }
    sessionStorage.setItem(recoveryKey, JSON.stringify(pending.value))
  }

  function resolve() {
    sessionStorage.removeItem(recoveryKey)
    pending.value = null
  }

  return { pending, frozen, begin, resolve }
}

export function quoteInputMatches(snapshot: string | null, input: QuoteInput): boolean {
  return snapshot !== null && snapshot === JSON.stringify(input)
}

export function buildInvoiceInput(input: InvoiceInput): InvoiceInput {
  if (input.type === 'NONE') return { type: 'NONE' }
  const basic = {
    type: input.type,
    title: input.title?.trim() || '',
    taxNumber: input.taxNumber?.trim() || '',
  }
  if (input.type === 'ORDINARY') return basic
  return {
    ...basic,
    bankName: input.bankName?.trim() || '',
    bankAccount: input.bankAccount?.trim() || '',
    companyAddress: input.companyAddress?.trim() || '',
    companyPhone: input.companyPhone?.trim() || '',
  }
}

export function invoiceValidationError(invoice?: InvoiceInput): string | null {
  if (!invoice || invoice.type === 'NONE') return null
  const required: [keyof InvoiceInput, string, number][] = [
    ['title', '发票抬头', 100],
    ['taxNumber', '纳税人识别号', 30],
  ]
  if (invoice.type === 'VAT') {
    required.push(
      ['bankName', '开户银行', 100],
      ['bankAccount', '银行账户', 40],
      ['companyAddress', '企业地址', 200],
      ['companyPhone', '企业电话', 30],
    )
  }
  for (const [field, label, limit] of required) {
    const value = invoice[field]?.trim() || ''
    if (!value) return `请填写${label}。`
    if (value.length > limit) return `${label}最多${limit}个字符。`
  }
  return null
}
