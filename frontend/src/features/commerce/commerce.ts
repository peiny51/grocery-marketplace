import { request } from '../../shared/api'
import { formatSpecifications } from '../product/formatSpecifications'

export interface CartLine {
  skuId: number
  productId: number
  productName: string
  skuCode: string
  specifications: string
  unitPrice: number
  quantity: number
  availableStock: number
  visible: boolean
  purchasable: boolean
  imageUrl: string | null
}

export interface CartView { items: CartLine[]; subtotal: number; checkoutVersion: string | null }

/** Adds the amounts of purchasable lines using cents to avoid display rounding drift. */
export function cartSubtotal(items: CartLine[]) {
  return items.reduce((total, line) =>
    line.purchasable ? total + Math.round(line.unitPrice * 100) * line.quantity : total, 0) / 100
}
export interface OrderSummary {
  id: number
  status: 'PENDING_PAYMENT' | 'PAID' | 'CANCELLED'
  total: number
  createdAt: string
  paidAt: string | null
  stockHoldUntil: string | null
  pickupStatus: PickupStatus
  homeDelivery: boolean
  deliveryStatus: DeliveryStatus | null
}
export interface ShopOrder {
  summary: OrderSummary
  delivery: DeliverySnapshot | null
  items: (Pick<CartLine, 'skuId' | 'productName' | 'skuCode' | 'specifications' | 'unitPrice' | 'quantity'> & { productId: number | null; reviewed: boolean })[]
}
export type HistoryFilter = 'ALL' | 'UNPAID' | 'PROCESSING' | 'COMPLETED' | 'DELIVERY_ISSUES' | 'CANCELLED'
export interface OrderPage { items: OrderSummary[]; hasNext: boolean }

/** Formats the saved JSON variant properties stored on a cart or order line. */
export function lineSpecifications(value: string) {
  return formatSpecifications(JSON.parse(value)) || 'Standard'
}

/** Reads the latest cart from PostgreSQL via the authenticated API. */
export function loadCart() {
  return request<CartView>('/customer/cart')
}

/** Adds, replaces, or removes a cart line through its matching API operation. */
export function saveCartLine(skuId: number, method: 'POST' | 'PUT' | 'DELETE', quantity?: number) {
  return request<CartView>(`/customer/cart/${skuId}`, method, quantity === undefined ? undefined : { quantity })
}

/** Creates a pending order for the cart the shopper reviewed, using a stable retry key. */
export function createOrder(requestKey: string, checkoutVersion: string, fulfilment: FulfilmentSelection, skuIds?: number[]) {
  return request<ShopOrder>('/customer/orders', 'POST', { requestKey, checkoutVersion, fulfilment, skuIds })
}

/** Reads a customer-owned order from the server. */
export function loadOrder(id: string, signal: AbortSignal) {
  return request<ShopOrder>(`/customer/orders/${encodeURIComponent(id)}`, 'GET', undefined, signal)
}

/** Lists the customer's order history. */
export function loadOrders(page: number, filter: HistoryFilter, signal: AbortSignal) {
  return request<OrderPage>(`/customer/orders?page=${page}&filter=${filter}`, 'GET', undefined, signal)
}

export type PickupStatus = 'WAITING' | 'READY' | 'COLLECTED'
export type AdminOrderFilter = 'ALL' | 'UNPAID' | 'PREPARING' | 'READY' | 'COLLECTED' | 'CANCELLED' | 'DELIVERY' | 'DELIVERY_EXCEPTIONS'
export interface AdminOrder { customerEmail: string; order: ShopOrder; driver: DriverOption | null; deliveryFailure: DeliveryFailure | null }
export interface AdminOrderRow extends Pick<OrderSummary, 'id' | 'status' | 'pickupStatus' | 'total' | 'createdAt' | 'homeDelivery' | 'deliveryStatus'> {
  customerEmail: string
  deliveryStartsAt: string | null
}
export interface AdminOrderPage { items: AdminOrderRow[]; hasNext: boolean }

/** Selects a customer-facing status for an unpaid or pickup order. */
export function orderStatus(status: OrderSummary['status'], pickup: PickupStatus, delivery: DeliveryStatus | null) {
  if (status === 'CANCELLED') return 'Cancelled'
  if (status === 'PENDING_PAYMENT') return 'Awaiting payment'
  if (delivery) return deliveryLabels[delivery]
  return { WAITING: 'Preparing for pickup', READY: 'Ready for pickup', COLLECTED: 'Collected' }[pickup]
}

/** Lists orders for authorized store staff using the selected pickup filter. */
export function loadAdminOrders(filter: AdminOrderFilter, page: number, signal: AbortSignal, date?: string, deliveryStatus?: DeliveryStatus | '') {
  const query = new URLSearchParams({ filter, page: String(page) })
  if (filter === 'DELIVERY' && date) query.set('date', date)
  if (filter === 'DELIVERY' && deliveryStatus) query.set('deliveryStatus', deliveryStatus)
  return request<AdminOrderPage>(`/admin/orders?${query}`, 'GET', undefined, signal)
}

/** Loads the buyer and order items for store preparation and handoff. */
export function loadAdminOrder(id: string, signal: AbortSignal) {
  return request<AdminOrder>(`/admin/orders/${encodeURIComponent(id)}`, 'GET', undefined, signal)
}

/** Advances a paid order through the pickup workflow. */
export function setPickupStatus(id: number, status: Exclude<PickupStatus, 'WAITING'>) {
  return request<AdminOrder>(`/admin/orders/${id}/pickup`, 'PUT', { status })
}

export interface CartTransfer { cart: CartView; skippedSkuIds: number[]; changedPriceSkuIds: number[] }
export interface ProductReviews {
  count: number
  average: number | null
  reviews: { rating: number; comment: string; createdAt: string }[]
}

/** Imports the guest selections using the same key for safe retries. */
export function importCart(batchId: string, lines: Pick<CartLine, 'skuId' | 'quantity'>[]) {
  return request<CartTransfer>('/customer/cart/import', 'POST', { batchId, lines })
}

/** Cancels a pending order and returns its restored live cart. */
export function restoreOrderCart(id: number) {
  return request<CartTransfer>(`/customer/orders/${id}/return-to-cart`, 'POST')
}

/** Saves a verified rating and comment against the collected order. */
export function submitReview(id: number, body: { skuId: number; rating: number; comment: string }) {
  return request<ShopOrder>(`/customer/orders/${id}/reviews`, 'POST', body)
}

/** Reads ratings and verified comments for a customer-visible product. */
export function loadReviews(id: string, signal: AbortSignal) {
  return request<ProductReviews>(`/products/${encodeURIComponent(id)}/reviews`, 'GET', undefined, signal)
}

export type FulfilmentSelection = { method: 'PICKUP' } | { method: 'DELIVERY'; addressId: number; slotId: number; phone: string; quotedFee: number }
export interface DeliverySlot { id: number; startsAt: string; endsAt: string; fee: number; remaining: number }
export interface DeliveryAvailability { zone: string; timeZone: string; slots: DeliverySlot[] }
export interface DeliverySnapshot extends Pick<DeliverySlot, 'startsAt' | 'endsAt' | 'fee'> {
  holdUntil: string
  timeZone: string
  recipient: string
  phone: string
  lineOne: string
  lineTwo: string | null
  city: string
  province: string
  postalCode: string
}

/** Loads current delivery availability for an owned address. */
export function loadDeliverySlots(addressId: number, signal: AbortSignal) {
  return request<DeliveryAvailability>(`/customer/delivery/slots?addressId=${addressId}`, 'GET', undefined, signal)
}

/** Displays an order's window using the store's time zone rather than the viewer's time zone. */
export function deliveryWindow(slot: Pick<DeliverySlot, 'startsAt' | 'endsAt'>, timeZone: string) {
  const start = new Date(slot.startsAt)
  const end = new Date(slot.endsAt)
  const date = new Intl.DateTimeFormat('en-CA', { timeZone, weekday: 'short', month: 'short', day: 'numeric' })
  const time = new Intl.DateTimeFormat('en-CA', { timeZone, hour: 'numeric', minute: '2-digit' })
  return `${date.format(start)} · ${time.formatRange(start, end)}`
}

/** Formats a staff-facing delivery timestamp in the store's time zone. */
export function storeDateTime(timestamp: string, timeZone: string) {
  return new Date(timestamp).toLocaleString('en-CA', { timeZone, dateStyle: 'medium', timeStyle: 'short' })
}

export type DeliveryStatus = 'BOOKED' | 'OUT_FOR_DELIVERY' | 'DELIVERED' | 'FAILED' | 'RETURNED'
export const deliveryLabels = {
  BOOKED: 'Delivery booked', OUT_FOR_DELIVERY: 'Out for delivery', DELIVERED: 'Delivered',
  FAILED: 'Delivery unsuccessful', RETURNED: 'Returned to store',
}
export const failureLabels = {
  RECIPIENT_UNAVAILABLE: 'Recipient unavailable',
  ADDRESS_INACCESSIBLE: 'Address inaccessible',
  REFUSED: 'Delivery refused',
  OTHER: 'Other',
}
export type FailureReason = keyof typeof failureLabels
export interface DeliveryFailure { reason: FailureReason; note: string | null; failedAt: string; returnedAt: string | null }
export interface DriverOption { id: number; displayName: string }
export interface Dispatch { today: string; timeZone: string; drivers: DriverOption[] }

/** Loads the dispatch desk's employee options and business date. */
export function loadDispatch(signal?: AbortSignal) {
  return request<Dispatch>('/admin/orders/dispatch', 'GET', undefined, signal)
}

/** Assigns an enabled employee before an order is dispatched. */
export function assignDriver(id: number, driverId: number) {
  return request<DriverOption>(`/admin/orders/${id}/assignment`, 'PUT', { driverId })
}

export interface DriverStop {
  id: number
  startsAt: string
  endsAt: string
  timeZone: string
  status: DeliveryStatus
  recipient: string
  city: string
  province: string
  postalCode: string
}
export interface DriverPage { items: DriverStop[]; hasNext: boolean }
export interface DriverDelivery {
  stop: DriverStop
  phone: string
  lineOne: string
  lineTwo: string | null
  items: { productName: string; specifications: string; quantity: number }[]
  failure: DeliveryFailure | null
}

/** Lists only deliveries assigned to the logged-in employee. */
export function loadDriverStops(page: number, signal: AbortSignal) {
  return request<DriverPage>(`/admin/my-deliveries?page=${page}`, 'GET', undefined, signal)
}

/** Loads contact and pack details for an assigned stop. */
export function loadDriverStop(id: string, signal: AbortSignal) {
  return request<DriverDelivery>(`/admin/my-deliveries/${encodeURIComponent(id)}`, 'GET', undefined, signal)
}

/** Records the driver's next delivery action. */
export function updateDriverStop(id: number, status: 'OUT_FOR_DELIVERY' | 'DELIVERED') {
  return request<DriverDelivery>(`/admin/my-deliveries/${id}/status`, 'PUT', { status })
}

/** Records an unsuccessful handoff with the assigned driver's reason and private note. */
export function reportDriverFailure(id: number, reason: FailureReason, note: string) {
  return request<DriverDelivery>(`/admin/my-deliveries/${id}/failure`, 'PUT', { reason, note })
}

/** Confirms that a failed delivery actually returned to the store. */
export function confirmDeliveryReturn(id: number) {
  return request<AdminOrder>(`/admin/orders/${id}/delivery-return`, 'PUT')
}
