import { request } from '../../shared/api'

export interface Deal {
  id: number
  skuId: number
  productId: number
  productName: string
  skuCode: string
  specifications: string
  regularPrice: number
  price: number
  startsAt: string
  endsAt: string
  remaining: number
  enabled: boolean
  imageUrl: string | null
}

export interface Ticket {
  id: string
  status: 'QUEUED' | 'ACCEPTED' | 'REJECTED'
  orderId: number | null
  message: string | null
}

/** Loads visible or staff-only campaign summaries. */
export function loadDeals(admin = false, signal?: AbortSignal) {
  return request<Deal[]>(admin ? '/admin/flash-deals' : '/flash-deals', 'GET', undefined, signal)
}

/** Submits one retryable purchase request without modifying the ordinary cart. */
export function reserveDeal(id: number, requestId: string, signal: AbortSignal) {
  return request<Ticket>(`/customer/flash-deals/${id}/requests`, 'POST', { requestId }, signal)
}

/** Reads the signed-in shopper's durable queue result. */
export function loadTicket(id: string, signal: AbortSignal) {
  return request<Ticket>(`/customer/flash-deals/requests/${id}`, 'GET', undefined, signal)
}

/** Schedules an existing SKU at an activity price and allocation. */
export function createDeal(body: { skuId: number; price: number; quantity: number; startsAt: string; endsAt: string }) {
  return request<Deal>('/admin/flash-deals', 'POST', body)
}

/** Pauses or resumes new reservations for an existing campaign. */
export function setDealEnabled(id: number, enabled: boolean) {
  return request<void>(`/admin/flash-deals/${id}/availability`, 'PUT', { enabled })
}
