import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { ApiError } from '../../shared/api'
import { loadShopProduct, type ProductDetail, type ProductSku } from '../product/product'
import { demoCustomer } from '../customer/session'
import { cartSubtotal, importCart, loadCart, saveCartLine, type CartLine, type CartTransfer, type CartView } from './commerce'

const guestStorage = 'marketplace.guest-cart'
type GuestCart = { batchId: string; items: CartLine[] }
type Method = 'POST' | 'PUT' | 'DELETE'

/** Reads locally saved merchandise after a refresh, or starts a fresh guest cart. */
function readGuest(): GuestCart {
  try {
    const saved = JSON.parse(localStorage.getItem(guestStorage) ?? 'null') as GuestCart | null
    if (saved && typeof saved.batchId === 'string' && Array.isArray(saved.items)) return saved
  } catch {
    // A browser that blocks storage can still shop during the current page session.
  }
  return { batchId: crypto.randomUUID(), items: [] }
}

/** Builds a preview from the public catalog; the server recalculates account checkout prices. */
function guestLine(product: ProductDetail, sku: ProductSku, quantity: number): CartLine {
  return {
    skuId: sku.id, productId: product.id, productName: product.name, skuCode: sku.code,
    specifications: JSON.stringify(sku.specifications), unitPrice: sku.salePrice ?? sku.price,
    quantity, availableStock: sku.availableStock, visible: true,
    purchasable: quantity <= sku.availableStock, imageUrl: product.imageUrl,
  }
}

/** Builds the guest cart subtotal from purchasable lines using integer cents. */
function preview(items: CartLine[]): CartView {
  return { items, checkoutVersion: null, subtotal: cartSubtotal(items) }
}

export const useCartStore = defineStore('cart', () => {
  let guest = readGuest()
  const cart = ref<CartView>(preview(guest.items))
  const notice = ref('')
  let owner = ''
  let pending = Promise.resolve()
  const count = computed(() => cart.value.items.reduce((total, line) => total + line.quantity, 0))

  /** Preserves write order across cards, the full cart, and the sign-in merge. */
  function enqueue(task: () => Promise<void>) {
    const next = pending.then(task)
    pending = next.catch(() => { /* A failed action does not block later cart requests. */ })
    return next
  }

  /** Stores guest merchandise locally without changing the stable import key. */
  function saveGuest(items: CartLine[]) {
    guest = { ...guest, items }
    try {
      if (items.length) localStorage.setItem(guestStorage, JSON.stringify(guest))
      else localStorage.removeItem(guestStorage)
    } catch {
      // Keep an in-memory cart when storage is restricted.
    }
  }

  /** Loads the current account cart and discards the guest cart only after a successful merge. */
  function forCustomer(email: string) {
    return enqueue(async () => {
      if (owner !== email) {
        owner = email
        notice.value = ''
        cart.value = preview(email ? [] : guest.items)
      }
      if (!email) return
      await loadAccount()
    })
  }

  /** Imports local items once for a regular login or reads the demo account's own cart. */
  async function loadAccount() {
    if (guest.items.length && !demoCustomer.value) {
      const result = await importCart(guest.batchId, guest.items.map(({ skuId, quantity }) => ({ skuId, quantity })))
      saveGuest([])
      guest = { batchId: crypto.randomUUID(), items: [] }
      applyTransfer(result)
      return
    }
    cart.value = await loadCart()
  }

  /** Refreshes live account or guest prices and availability without removing unavailable lines. */
  function refresh() {
    return enqueue(async () => {
      if (owner) {
        await loadAccount()
        return
      }
      const products = new Map<number, Promise<ProductDetail | null>>()
      // Each distinct product is requested once even when it has multiple variants in the cart.
      const items = await Promise.all(guest.items.map(async line => {
        let product = products.get(line.productId)
        if (!product) {
          product = loadShopProduct(String(line.productId)).catch(error => {
            if (error instanceof ApiError && error.status === 404) return null
            throw error
          })
          products.set(line.productId, product)
        }
        const detail = await product
        const sku = detail?.skus.find(option => option.id === line.skuId)
        return detail && sku ? guestLine(detail, sku, line.quantity)
          : { ...line, purchasable: false, visible: false, availableStock: 0 }
      }))
      saveGuest(items)
      cart.value = preview(items)
    })
  }

  /** Updates a selected SKU; a newly added guest item requires its public catalog data. */
  function save(skuId: number, method: Method, quantity?: number, offer?: { product: ProductDetail; sku: ProductSku }) {
    return enqueue(async () => {
      if (owner) {
        if (guest.items.length && !demoCustomer.value) await loadAccount()
        cart.value = await saveCartLine(skuId, method, quantity)
        return
      }
      const existing = guest.items.find(line => line.skuId === skuId)
      const other = guest.items.filter(line => line.skuId !== skuId)
      if (method !== 'DELETE') {
        const selected = (quantity ?? 0) + (method === 'POST' ? existing?.quantity ?? 0 : 0)
        const line = offer ? guestLine(offer.product, offer.sku, selected)
          : existing && { ...existing, quantity: selected, purchasable: existing.visible && selected <= existing.availableStock }
        if (!line?.purchasable || !Number.isInteger(selected) || selected < 1 || selected > 99) {
          throw new Error('The requested quantity is unavailable.')
        }
        if (other.length >= 100) throw new Error('Your guest cart can hold up to 100 different items.')
        other.push(line)
      }
      saveGuest(other.sort((first, second) => first.skuId - second.skuId))
      cart.value = preview(guest.items)
    })
  }

  /** Adds units of a selected variant and supplies the public catalog data for guest carts. */
  function add(product: ProductDetail, sku: ProductSku, quantity = 1) {
    return save(sku.id, 'POST', quantity, { product, sku })
  }

  /** Replaces the quantity of an existing cart line with a positive unit count. */
  function setQuantity(skuId: number, quantity: number) {
    return save(skuId, 'PUT', quantity)
  }

  /** Removes the selected cart line for the current guest or customer. */
  function remove(skuId: number) {
    return save(skuId, 'DELETE')
  }

  /** Displays the latest returned merchandise and explains any unavailable items. */
  function applyTransfer(result: CartTransfer) {
    cart.value = result.cart
    const messages = []
    if (result.skippedSkuIds.length) messages.push('Some items or quantities could not be restored.')
    const changes = result.cart.items.filter(line => result.changedPriceSkuIds.includes(line.skuId))
    if (changes.length) {
      messages.push(`Prices were updated for: ${changes.map(line => line.productName).join(', ')}.`)
    }
    notice.value = messages.join(' ')
  }

  return { cart, count, notice, forCustomer, refresh, add, setQuantity, remove, applyTransfer }
})
