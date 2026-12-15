<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError, errorMessage } from '../../shared/api'
import { cartSubtotal, createOrder, lineSpecifications, type FulfilmentSelection } from './commerce'
import { money } from '../../shared/money'
import { useCartStore } from './cartStore'
import CheckoutDelivery from './CheckoutDelivery.vue'
import CheckoutSteps from './CheckoutSteps.vue'

const router = useRouter()
const route = useRoute()
const cart = useCartStore()
const error = ref('')
const busy = ref(false)
const savingCart = ref(false)
const refreshReason = ref<'stock' | 'cart'>()
const ready = ref(false)
const retrySeconds = ref(0)
let retryTimer: number | undefined
const requestKey = crypto.randomUUID()
const method = ref<'PICKUP' | 'DELIVERY'>('PICKUP')
const delivery = ref<{ fulfilment: FulfilmentSelection; fee: number }>()
const reloadSlots = ref(0)
const fee = computed(() => method.value === 'DELIVERY' ? delivery.value?.fee : 0)
// Partial selection stays in the checkout URL so refresh and sign-in preserve it.
const selectedIds = computed(() => {
  const ids = route.query.skus
  if (ids === undefined) return undefined
  if (typeof ids !== 'string' || !/^[1-9]\d*(,[1-9]\d*)*$/.test(ids)) return []
  const numbers = ids.split(',').map(Number)
  return numbers.every(Number.isSafeInteger) ? [...new Set(numbers)] : []
})
const lines = computed(() => selectedIds.value === undefined ? cart.cart.items
  : cart.cart.items.filter(line => selectedIds.value?.includes(line.skuId)))
const missingSelection = computed(() => selectedIds.value !== undefined
  && (!selectedIds.value.length || lines.value.length !== selectedIds.value.length))
const subtotal = computed(() => cartSubtotal(lines.value))
const purchasable = computed(() => ready.value && !refreshReason.value && !!cart.cart.checkoutVersion
  && !missingSelection.value && !!lines.value.length && lines.value.every(item => item.purchasable))

/** Saves the pending order once and opens its simulated payment page. */
async function submit() {
  const choice = method.value === 'PICKUP' ? { method: 'PICKUP' } as const : delivery.value?.fulfilment
  const version = cart.cart.checkoutVersion
  if (!purchasable.value || !choice || !version || busy.value || savingCart.value || retrySeconds.value) return
  busy.value = true
  error.value = ''
  try {
    const order = await createOrder(requestKey, version, choice, selectedIds.value)
    await cart.refresh().catch(() => { /* The order is already saved. */ })
    await router.replace(`/account/orders/${order.summary.id}`)
  } catch (cause) {
    if (cause instanceof ApiError && cause.status === 429) {
      waitBeforeRetry(cause.retryAfterSeconds ?? 1)
    } else if (cause instanceof ApiError && (cause.code === 'CART_CHANGED' || cause.code === 'STOCK_CHANGED')) {
      refreshReason.value = cause.code === 'CART_CHANGED' ? 'cart' : 'stock'
      await refreshCart()
    } else {
      error.value = errorMessage(cause)
      if (choice.method === 'DELIVERY' && cause instanceof ApiError && cause.status === 409) reloadSlots.value++
    }
  } finally {
    busy.value = false
  }
}

/** Reloads the cart and asks the shopper to review changes before submitting again. */
async function refreshCart() {
  if (savingCart.value) return
  const reason = refreshReason.value
  error.value = ''
  savingCart.value = true
  try {
    await cart.refresh()
    ready.value = true
    refreshReason.value = undefined
    if (reason === 'cart') error.value = 'Your cart changed. Review the updated items and prices before continuing.'
    if (reason === 'stock') error.value = 'Availability changed. Review your items before continuing.'
  } catch (cause) {
    error.value = reason ? 'Could not refresh your cart. Please try again.'
      : errorMessage(cause)
  } finally {
    savingCart.value = false
  }
}

/** Updates one unavailable line or removes it, leaving the rest of the checkout intact. */
async function adjust(skuId: number, quantity?: number) {
  if (busy.value || savingCart.value) return
  savingCart.value = true
  error.value = ''
  try {
    if (quantity === undefined) {
      await cart.remove(skuId)
      if (selectedIds.value) {
        const remaining = selectedIds.value.filter(id => id !== skuId)
        await router.replace(remaining.length ? { path: '/checkout', query: { skus: remaining.join(',') } } : '/cart')
      }
    } else {
      await cart.setQuantity(skuId, quantity)
    }
  } catch (cause) {
    if (cause instanceof ApiError && cause.status === 409) {
      refreshReason.value = 'stock'
    } else {
      error.value = errorMessage(cause)
    }
  } finally {
    savingCart.value = false
  }
  if (refreshReason.value) await refreshCart()
}

/** Pauses submission for the server's retry window while keeping the cart and selections. */
function waitBeforeRetry(seconds: number) {
  retrySeconds.value = seconds
  // Re-enable submission after the advertised delay and let the shopper retry explicitly.
  retryTimer = window.setTimeout(() => { retrySeconds.value = 0 }, seconds * 1000)
}

onMounted(refreshCart)
// Release the pending timer when navigation removes the checkout page.
onUnmounted(() => window.clearTimeout(retryTimer))
</script>

<template>
  <CheckoutSteps current="checkout" />
  <div class="page-head"><h1>Checkout</h1><RouterLink to="/cart">Back to cart</RouterLink></div>
  <div v-if="error" class="error">
    <p role="alert">{{ error }}</p>
    <button v-if="!ready || refreshReason" class="secondary" type="button" :disabled="busy || savingCart" @click="refreshCart">
      {{ refreshReason === 'stock' ? 'Refresh availability' : 'Retry loading cart' }}
    </button>
  </div>
  <p v-else-if="retrySeconds" role="status">Too many checkout attempts. You can try again in {{ retrySeconds }} {{ retrySeconds === 1 ? 'second' : 'seconds' }}. Your cart is saved.</p>
  <p v-else-if="!ready" role="status">Loading checkout…</p>
  <section v-if="ready && cart.cart" class="panel" aria-label="Review order">
    <h2>Review your order</h2>
    <fieldset :disabled="busy" class="fulfilment">
      <legend>How would you like to receive your order?</legend>
      <label class="check"><input v-model="method" type="radio" value="PICKUP" @change="delivery = undefined" /> Store pickup</label>
      <label class="check"><input v-model="method" type="radio" value="DELIVERY" /> Delivery</label>
    </fieldset>
    <CheckoutDelivery v-if="method === 'DELIVERY'" :disabled="busy" :reload="reloadSlots" @selection="delivery = $event" />
    <ul class="rows">
      <li v-for="line in lines" :key="line.skuId">
        <div>
          {{ line.productName }}<small>{{ lineSpecifications(line.specifications) }} · Qty {{ line.quantity }}</small>
          <template v-if="!line.purchasable">
            <small class="danger">{{ !line.visible ? 'No longer available' : line.availableStock === 0
              ? 'Sold out' : `Only ${line.availableStock} available` }}</small>
            <div class="line-actions">
              <button v-if="line.visible && line.availableStock > 0" class="secondary" type="button"
                      :disabled="busy || savingCart || !!refreshReason" @click="adjust(line.skuId, line.availableStock)">
                Reduce to {{ line.availableStock }}
              </button>
              <button class="secondary" type="button" :disabled="busy || savingCart" @click="adjust(line.skuId)">Remove</button>
            </div>
          </template>
        </div>
        <strong v-if="line.purchasable">{{ money(line.unitPrice * line.quantity) }}</strong>
      </li>
    </ul>
    <p v-if="method === 'DELIVERY'">Delivery fee <strong>{{ fee === undefined ? 'Choose a window' : money(fee) }}</strong></p>
    <p>{{ fee === undefined ? 'Merchandise subtotal' : 'Total' }} <strong>{{ money(subtotal + (fee ?? 0)) }}</strong></p>
    <button type="button" :disabled="!purchasable || fee === undefined || busy || savingCart || retrySeconds > 0" @click="submit">{{ busy ? 'Placing order…' : 'Continue to payment' }}</button>
    <p v-if="missingSelection">Your selection changed. <RouterLink to="/cart">Choose products again</RouterLink></p>
    <p v-else-if="!lines.length">Your cart is empty. <RouterLink to="/">Continue shopping</RouterLink></p>
    <p v-else-if="!purchasable">Review your cart to continue.</p>
  </section>
</template>

<style scoped>
.fulfilment { display: flex; flex-wrap: wrap; gap: .2rem 1.35rem; margin-block-end: .5rem; }
.fulfilment legend { font-weight: 650; }
.error p { margin: 0; }
.error button { margin-top: .4rem; }
.rows .danger { color: #9b312b; }
.line-actions { display: flex; flex-wrap: wrap; gap: .4rem; margin-top: .35rem; }
</style>
