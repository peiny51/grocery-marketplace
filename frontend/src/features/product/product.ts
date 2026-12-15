import { request } from '../../shared/api'
import type { components } from './catalog-api'

type CatalogSchema = components['schemas']
export type Values = CatalogSchema['ProductValuesSchema']
export type SkuInput = CatalogSchema['CreateSkuRequest']
export type ProductSku = CatalogSchema['SkuDetail']
export type ProductDetail = CatalogSchema['ProductDetail']
export type ProductListPage = CatalogSchema['ProductListPage']
export type ProductStatus = ProductDetail['status']
export type ValueEntry = { name: string; value: string; kind?: 'number' | 'boolean' }
export const productStatusLabels = {
  DRAFT: 'Draft',
  PUBLISHED: 'Published',
  ARCHIVED: 'Archived',
} as const satisfies Record<ProductStatus, string>
export type ProductStatusFilter = '' | ProductStatus | 'SOLD_OUT'

/** Saves a draft and returns the product detail supplied by the server. */
export function createProduct(body: CatalogSchema['CreateProductRequest']) {
  return request<ProductDetail>('/admin/products', 'POST', body)
}

/** Loads one product and its persisted SKUs. */
export function loadProduct(id: string, signal?: AbortSignal) {
  return request<ProductDetail>(`/admin/products/${encodeURIComponent(id)}`, 'GET', undefined, signal)
}


/** Loads up to one page of existing products using the current admin filters. */
export function loadProducts(categoryId: string, name: string, page: number, signal?: AbortSignal, filters?: { status: ProductStatusFilter; skuCode: string }) {
  const query = new URLSearchParams({ page: String(page) })
  if (categoryId) query.set('categoryId', categoryId)
  if (name) query.set('name', name)
  if (filters?.status) query.set('status', filters.status)
  if (filters?.skuCode) query.set('skuCode', filters.skuCode)
  return request<ProductListPage>(`/admin/products?${query}`, 'GET', undefined, signal)
}

/** Appends one SKU under the product ID supplied by the detail page. */
export function createSku(productId: number, body: SkuInput) {
  return request<ProductDetail>(`/admin/products/${productId}/skus`, 'POST', body)
}

/** Trims key-value rows and rejects blank and duplicate entries before submission. */
export function toValues(entries: ValueEntry[]): Values {
  const entriesByName = new Map<string, Values[string]>()
  for (const entry of entries) {
    const key = entry.name.trim()
    const value = entry.value.trim()
    if (!key || !value) throw new Error('Enter a name and value for each entry.')
    if (entriesByName.has(key)) throw new Error(`Duplicate name: ${key}`)
    if (entry.kind === 'number' && !Number.isFinite(Number(value))) {
      throw new Error(`Enter a valid number for ${key}.`)
    }
    entriesByName.set(key, entry.kind === 'number' ? Number(value) : entry.kind === 'boolean' ? value === 'true' : value)
  }
  return Object.fromEntries(entriesByName)
}

/** Converts persisted values to editable strings while retaining their original JSON types. */
export function attributeEntries(attributes: Values): ValueEntry[] {
  return Object.entries(attributes).map(([name, value]) => ({
    name,
    value: String(value),
    kind: typeof value === 'number' ? 'number' : typeof value === 'boolean' ? 'boolean' : undefined,
  }))
}

/** Saves the product's basic fields and returns the persisted product detail. */
export function updateProductBasicInfo(id: string, body: CatalogSchema['UpdateProductBasicInfoRequest']) {
  return request<ProductDetail>(`/admin/products/${encodeURIComponent(id)}/basic-info`, 'PUT', body)
}


/** Saves only prices against one SKU owned by the selected product. */
export function updateSku(productId: number, skuId: number, body: CatalogSchema['UpdateSkuRequest']) {
  return request<ProductDetail>(`/admin/products/${productId}/skus/${skuId}`, 'PUT', body)
}

/** Saves the counted inventory against the previously observed available quantity. */
export function updateSkuStock(productId: number, skuId: number, expectedAvailableStock: number, availableStock: number) {
  return request<ProductDetail>(`/admin/products/${productId}/skus/${skuId}/inventory`, 'PUT', { expectedAvailableStock, availableStock })
}

/** Removes one variant from an unpublished product and returns the updated detail. */
export function deleteDraftSku(productId: number, skuId: number) {
  return request<ProductDetail>(`/admin/products/${productId}/skus/${skuId}`, 'DELETE')
}

/** Uploads the selected image as multipart data and returns the persisted product. */
export function uploadProductImage(productId: number, file: File) {
  const body = new FormData()
  body.append('file', file)
  return request<ProductDetail>(`/admin/products/${productId}/image`, 'PUT', body)
}

/** Requests a specific visibility state and returns the saved product. */
export function setProductPublished(productId: number, published: boolean) {
  return request<ProductDetail>(`/admin/products/${productId}/publication`, 'PUT', { published })
}

/** Archives the product or restores it to draft and returns its preserved details. */
export function setProductArchived(productId: number, archived: boolean) {
  return request<ProductDetail>(`/admin/products/${productId}/archive`, 'PUT', { archived })
}

/** Deletes an unpublished product and its catalog-only SKU records. */
export function deleteDraft(productId: number) {
  return request<void>(`/admin/products/${productId}`, 'DELETE')
}

/** Reads published product details for the storefront. */
export function loadShopProduct(id: string, signal?: AbortSignal) {
  return request<ProductDetail>(`/products/${encodeURIComponent(id)}`, 'GET', undefined, signal)
}

/** Loads products with a valid discount and available stock for the home page. */
export function loadShopOffers(signal: AbortSignal) {
  return request<ProductListPage['items']>('/products/offers', 'GET', undefined, signal)
}
