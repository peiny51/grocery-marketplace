import { request } from '../../shared/api'

export interface ShopCard {
  id: number
  categoryId: number
  name: string
  imageUrl: string | null
  priceInCents: number
  regularPriceInCents: number
  inStock: boolean
}

export interface ShopSearchPage {
  items: ShopCard[]
  hasNext: boolean
}

export type ShopSort = 'RELEVANCE' | 'PRICE_ASC' | 'PRICE_DESC'

/** Loads the current Elasticsearch results using the same route filters as the browser. */
export function searchShop(query: URLSearchParams, signal: AbortSignal) {
  return request<ShopSearchPage>(`/products/search?${query}`, 'GET', undefined, signal)
}

/** Loads the product previews displayed while the shopper types. */
export function suggestShop(term: string, signal: AbortSignal) {
  const query = new URLSearchParams({ q: term })
  return request<ShopCard[]>(`/products/suggestions?${query}`, 'GET', undefined, signal)
}
