import { computed, ref } from 'vue'
import type { BuyNowQuoteInput, InvoiceInput, QuoteInput } from '../api/trade'
import type { Id } from '../api/shop'
import { siteStorageKey } from './site'

export type CheckoutIntent =
  | { source: 'CART'; input: QuoteInput }
  | { source: 'BUY_NOW'; input: BuyNowQuoteInput & { spuId: Id } }

type PendingSubmission = { quoteId: string } & CheckoutIntent

const recoveryKey = siteStorageKey('checkout.pendingSubmission')

function readPendingSubmission(): PendingSubmission | null {
  try {
    const stored = JSON.parse(sessionStorage.getItem(recoveryKey) || 'null') as {
      quoteId?: unknown
      source?: unknown
      input?: Record<string, unknown>
    } | null
    if (!stored || typeof stored.quoteId !== 'string' || !stored.quoteId || !stored.input)
      return null
    // Migrate pre-v0.6 recovery records in place. Their original quote and key remain unchanged.
    const source = stored.source || (Array.isArray(stored.input.cartItemIds) ? 'CART' : undefined)
    if (typeof stored.input.addressId !== 'string') return null
    if (source === 'CART' && Array.isArray(stored.input.cartItemIds))
      return {
        quoteId: stored.quoteId,
        source,
        input: stored.input as unknown as QuoteInput,
      }
    if (
      source === 'BUY_NOW' &&
      isDecimalId(stored.input.spuId) &&
      isDecimalId(stored.input.skuId) &&
      isBuyNowCount(stored.input.count)
    )
      return {
        quoteId: stored.quoteId,
        source,
        input: stored.input as unknown as BuyNowQuoteInput & { spuId: Id },
      }
  } catch {
    /* An unreadable browser marker cannot determine the server outcome. */
  }
  return null
}

/** Keep the original quote and input available until submission is definitively resolved. */
export function useCheckoutSubmissionRecovery() {
  const pending = ref<PendingSubmission | null>(readPendingSubmission())
  const frozen = computed(() => pending.value !== null)

  function begin(quoteId: string, input: QuoteInput, source?: 'CART'): void
  function begin(quoteId: string, input: BuyNowQuoteInput & { spuId: Id }, source: 'BUY_NOW'): void
  function begin(
    quoteId: string,
    input: QuoteInput | (BuyNowQuoteInput & { spuId: Id }),
    source: 'CART' | 'BUY_NOW' = 'CART',
  ) {
    if (pending.value && pending.value.quoteId !== quoteId) {
      throw new Error('上次订单提交结果尚未确定，请先恢复同一报价。')
    }
    if (!pending.value)
      pending.value = {
        quoteId,
        source,
        input: JSON.parse(JSON.stringify(input)) as QuoteInput | (BuyNowQuoteInput & { spuId: Id }),
      } as PendingSubmission
    sessionStorage.setItem(recoveryKey, JSON.stringify(pending.value))
  }

  function resolve() {
    sessionStorage.removeItem(recoveryKey)
    pending.value = null
  }

  return { pending, frozen, begin, resolve }
}

export function isDecimalId(value: unknown): value is Id {
  return typeof value === 'string' && /^[1-9]\d{0,18}$/.test(value)
}

export function isBuyNowCount(value: unknown): value is number {
  return Number.isSafeInteger(value) && Number(value) >= 1 && Number(value) <= 999
}

export function quoteInputMatches(snapshot: string | null, input: unknown): boolean {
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
