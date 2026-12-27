import { ApiError, request } from '../../api/client'
import type { ProductReviewStatus, RequestContext } from './api'

export interface ProductAttributeInput {
  attrId: string
  name: string
  value: string
  saleAttribute: boolean
}

export interface ProductSkuInput {
  skuId?: string
  skuName: string
  properties: string
  priceFee: number
  marketPriceFee: number
  initialStock: number
  imgFileId?: string
  merchantCode: string
  weightKg?: string | null
  volumeM3?: string | null
  memberPrices?: { memberLevelId: string; priceFee: number }[]
}

export interface ProductInput {
  name: string
  sellingPoint: string
  categoryId: string
  shopCategoryId: string
  brandId: string | null
  originPlace?: string | null
  launchDate?: string | null
  mainImgFileId: string | null
  imageFileIds: string[]
  detail: string
  spuAttrValues: ProductAttributeInput[]
  skuList: ProductSkuInput[]
  seq: number
  supportsSevenDay: boolean
}

interface ProductProjection {
  spuId: string
  shopId: string
  version: number
  reviewStatus: ProductReviewStatus
  reviewReason: string | null
  mainImgUrl: string | null
  images: string[]
  editable: ProductInput
}

export interface ProductCategory {
  id: string
  name: string
  pathName: string
  parentId: string
  level: number
  status: number
}

export interface ProductAttributeOption {
  attrId: string
  name: string
  values: string[]
}

export const productId = (value: unknown) =>
  typeof value === 'string' && /^[1-9]\d{0,18}$/.test(value)
    ? value
    : typeof value === 'number' && Number.isSafeInteger(value) && value > 0
      ? String(value)
      : null

function bodyObject(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return {}
  return value as Record<string, unknown>
}

function rows(value: unknown): Record<string, unknown>[] {
  return Array.isArray(value) ? value.map(bodyObject) : []
}

export function normalizeProductCategories(raw: unknown): ProductCategory[] {
  function flatten(value: unknown): ProductCategory[] {
    return rows(value).flatMap((row) => {
      const id = productId(row.categoryId)
      if (!id || typeof row.name !== 'string') return []
      return [
        {
          id,
          name: row.name,
          pathName: row.name,
          parentId: productId(row.parentId) || '0',
          level: Number(row.level),
          status: Number(row.status),
        },
        ...flatten(row.categories),
      ]
    })
  }
  const categories = flatten(raw)
  const indexed = new Map(categories.map((row) => [row.id, row]))
  return categories.map((row) => {
    const path = [row.name]
    const visited = new Set([row.id])
    let parent = indexed.get(row.parentId)
    while (parent && !visited.has(parent.id)) {
      visited.add(parent.id)
      path.unshift(parent.name)
      parent = indexed.get(parent.parentId)
    }
    return { ...row, pathName: path.join(' / ') }
  })
}

function normalizeProduct(raw: unknown): ProductProjection {
  const row = bodyObject(raw)
  const input = bodyObject(row.editable)
  const spuId = productId(row.spuId)
  const shopId = productId(row.shopId)
  const categoryId = productId(input.categoryId)
  const shopCategoryId = productId(input.shopCategoryId)
  const version = row.version
  if (
    !spuId ||
    !shopId ||
    !categoryId ||
    !shopCategoryId ||
    typeof version !== 'number' ||
    !Number.isSafeInteger(version) ||
    version < 1 ||
    typeof input.name !== 'string' ||
    !Array.isArray(input.skuList) ||
    !['DRAFT', 'PENDING', 'APPROVED', 'REJECTED', 'LEGACY_UNVERIFIED'].includes(
      String(row.reviewStatus),
    )
  ) {
    throw new ApiError('商品返回的数据不完整。', 'INVALID_RESPONSE', 502)
  }
  return {
    spuId,
    shopId,
    version,
    reviewStatus: row.reviewStatus as ProductReviewStatus,
    reviewReason: typeof row.reviewReason === 'string' ? row.reviewReason : null,
    mainImgUrl: typeof row.mainImgUrl === 'string' ? row.mainImgUrl : null,
    images: Array.isArray(row.images)
      ? row.images.filter((image): image is string => typeof image === 'string')
      : [],
    editable: {
      name: input.name,
      sellingPoint: typeof input.sellingPoint === 'string' ? input.sellingPoint : '',
      categoryId,
      shopCategoryId,
      brandId: productId(input.brandId),
      originPlace: typeof input.originPlace === 'string' ? input.originPlace : null,
      launchDate: typeof input.launchDate === 'string' ? input.launchDate : null,
      mainImgFileId: productId(input.mainImgFileId),
      imageFileIds: Array.isArray(input.imageFileIds)
        ? input.imageFileIds.map(productId).filter((id): id is string => id !== null)
        : [],
      detail: typeof input.detail === 'string' ? input.detail : '',
      spuAttrValues: rows(input.spuAttrValues).flatMap((item) => {
        const attrId = productId(item.attrId)
        return attrId && typeof item.name === 'string' && typeof item.value === 'string'
          ? [
              {
                attrId,
                name: item.name,
                value: item.value,
                saleAttribute: item.saleAttribute === true,
              },
            ]
          : []
      }),
      skuList: rows(input.skuList).map((sku) => {
        const skuId = productId(sku.skuId)
        if (!skuId || typeof sku.skuName !== 'string')
          throw new ApiError('商品 SKU 返回的数据不完整。', 'INVALID_RESPONSE', 502)
        return {
          skuId,
          skuName: sku.skuName,
          properties: typeof sku.properties === 'string' ? sku.properties : '',
          priceFee: typeof sku.priceFee === 'number' ? sku.priceFee : -1,
          marketPriceFee: typeof sku.marketPriceFee === 'number' ? sku.marketPriceFee : -1,
          initialStock: 0,
          imgFileId: productId(sku.imgFileId) || undefined,
          merchantCode: typeof sku.merchantCode === 'string' ? sku.merchantCode : '',
          weightKg: typeof sku.weightKg === 'string' ? sku.weightKg : undefined,
          volumeM3: typeof sku.volumeM3 === 'string' ? sku.volumeM3 : undefined,
          memberPrices: rows(sku.memberPrices ?? []).map((price) => {
            const level = productId(price.memberLevelId)
            if (
              !level ||
              typeof price.priceFee !== 'number' ||
              !Number.isSafeInteger(price.priceFee) ||
              price.priceFee < 0
            )
              throw new ApiError('会员价数据不完整。', 'INVALID_RESPONSE', 502)
            return { memberLevelId: level, priceFee: price.priceFee }
          }),
        }
      }),
      seq: typeof input.seq === 'number' ? input.seq : 0,
      supportsSevenDay: input.supportsSevenDay === true,
    },
  }
}

const product = '/mall4cloud_product/admin'
const options = (ctx: RequestContext) => ({ expectedSession: ctx.sessionId, signal: ctx.signal })

export const productEditorApi = {
  async categories(scope: 'platform' | 'shop', ctx: RequestContext) {
    return normalizeProductCategories(
      await request<unknown>('GET', `${product}/category/${scope}_categories`, options(ctx)),
    )
  },
  async attributes(categoryId: string, ctx: RequestContext) {
    const [basic, sales] = await Promise.allSettled([
      request<unknown>('GET', `${product}/attr/get_attrs_by_category_id`, {
        ...options(ctx),
        params: { categoryId },
      }),
      request<unknown>('GET', `${product}/attr/get_shop_attrs`, options(ctx)),
    ])
    return [
      ...rows(basic.status === 'fulfilled' ? basic.value : []),
      ...rows(sales.status === 'fulfilled' ? sales.value : []),
    ].flatMap((row): ProductAttributeOption[] => {
      const attrId = productId(row.attrId)
      if (!attrId || typeof row.name !== 'string') return []
      return [
        {
          attrId,
          name: row.name,
          values: rows(row.attrValues)
            .map((record) => record.value)
            .filter((value): value is string => typeof value === 'string'),
        },
      ]
    })
  },
  async brands(categoryId: string, ctx: RequestContext) {
    const raw = await request<unknown>('GET', `${product}/brand/get_brand_by_category_id`, {
      ...options(ctx),
      params: { categoryId },
    })
    return rows(raw).flatMap((row) => {
      const id = productId(row.brandId)
      return id && typeof row.name === 'string' ? [{ id, name: row.name }] : []
    })
  },
  async get(spuId: string, ctx: RequestContext) {
    return normalizeProduct(
      await request('GET', `${product}/spu`, {
        ...options(ctx),
        params: { spuId },
      }),
    )
  },
  async save(
    data: ProductInput,
    ctx: RequestContext,
    existing?: { spuId: string; version: number },
  ) {
    return normalizeProduct(
      await request(existing ? 'PUT' : 'POST', `${product}/spu`, {
        ...options(ctx),
        data: existing ? { ...data, ...existing } : data,
      }),
    )
  },
  async submitReview(spuId: string, version: number, ctx: RequestContext) {
    return normalizeProduct(
      await request('POST', `/mall4cloud_product/m/spu/${spuId}/submit-review`, {
        ...options(ctx),
        data: { version },
      }),
    )
  },
}
