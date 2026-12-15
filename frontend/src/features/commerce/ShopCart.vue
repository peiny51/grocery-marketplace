<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { apiUrl, errorMessage } from '../../shared/api'
import { cartSubtotal, lineSpecifications, loadOrders, type OrderSummary } from './commerce'
import { money } from '../../shared/money'
import { useCartStore } from './cartStore'
import { customerEmail } from '../customer/session'
import CheckoutSteps from './CheckoutSteps.vue'

const cart = useCartStore()
const error = ref('')
const loading = ref(true)
const editing = ref<number>()
const excluded = ref(new Set<number>())
const available = computed(() => cart.cart.items.filter(line => line.purchasable))
const selected = computed(() => available.value.filter(line => !excluded.value.has(line.skuId)))
const subtotal = computed(() => cartSubtotal(selected.value))
const checkoutPath = computed(() => ({
  path: '/checkout',
  query: selected.value.length === cart.cart.items.length ? {} : { skus: selected.value.map(line => line.skuId).join(',') },
}))

/** Changes selection without removing the SKU from the cart. */
function select(skuId: number, event: Event) {
  if ((event.target as HTMLInputElement).checked) excluded.value.delete(skuId)
  else excluded.value.add(skuId)
}

/** Toggles all currently available lines without selecting unusable products. */
function selectAll(event: Event) {
  excluded.value = (event.target as HTMLInputElement).checked ? new Set() : new Set(available.value.map(line => line.skuId))
}

const pendingOrder = ref<OrderSummary>()

// A shopper who leaves the payment page via browser navigation can still find the unpaid order.
watch([customerEmail, () => cart.count], async ([email, count], _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  pendingOrder.value = undefined
  if (!email || count) return
  try {
    const result = await loadOrders(1, 'UNPAID', controller.signal)
    if (!controller.signal.aborted) pendingOrder.value = result.items[0]
  } catch {
    // The order history remains available if this optional shortcut fails to load.
  }
}, { immediate: true })

/** Loads current stock and prices each time the cart opens. */
async function refresh() {
  loading.value = true
  error.value = ''
  try {
    await cart.refresh()
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    loading.value = false
  }
}

/** Applies a valid quantity change or removes the selected cart line. */
async function updateLine(id: number, event?: Event) {
  if (editing.value !== undefined) return
  const input = event?.target as HTMLInputElement | undefined
  if (input && !input.reportValidity()) return
  editing.value = id
  error.value = ''
  try {
    if (input) await cart.setQuantity(id, input.valueAsNumber)
    else await cart.remove(id)
  } catch (cause) {
    if (input) input.value = String(cart.cart?.items.find(line => line.skuId === id)?.quantity ?? '')
    error.value = errorMessage(cause)
  } finally {
    editing.value = undefined
  }
}

onMounted(refresh)
</script>

<template>
  <CheckoutSteps current="cart" />
  <div class="page-head">
    <h1>Shopping cart</h1>
    <RouterLink to="/search">Continue shopping</RouterLink>
  </div>
  <p v-if="cart.notice" role="status">{{ cart.notice }}</p>
  <p v-if="error" class="error" role="alert">{{ error }}</p>
  <p v-if="loading" role="status">Loading cart…</p>
  <div v-else-if="cart.cart?.items.length" class="split">
    <section class="panel" aria-label="Items in cart">
      <label class="check">
        <input type="checkbox" :checked="selected.length > 0 && selected.length === available.length"
               :indeterminate="selected.length > 0 && selected.length < available.length"
               :disabled="!available.length" @change="selectAll" />
        Select all available products
      </label>
      <ul class="rows">
        <li v-for="line in cart.cart.items" :key="line.skuId">
          <div class="cart-product">
            <input type="checkbox" :aria-label="`Select ${line.productName} (${line.skuCode})`"
                   :checked="line.purchasable && !excluded.has(line.skuId)" :disabled="!line.purchasable"
                   @change="select(line.skuId, $event)" />
            <img v-if="line.visible && line.imageUrl" :src="apiUrl(line.imageUrl)" alt="" />
            <div>
              <RouterLink v-if="line.visible" :to="`/products/${line.productId}`">{{ line.productName }}</RouterLink>
              <strong v-else>{{ line.productName }}</strong>
              <small>{{ lineSpecifications(line.specifications) }} · {{ money(line.unitPrice) }} each</small>
              <small v-if="!line.purchasable">{{ line.visible ? `Only ${line.availableStock} available` : 'This item is unavailable' }}</small>
            </div>
          </div>
          <div class="cart-actions">
            <input type="number" :aria-label="`Quantity for ${line.productName} (${line.skuCode})`"
                   min="1" :max="Math.min(99, line.availableStock)" :value="line.quantity"
                   :disabled="!line.visible || line.availableStock < 1 || editing !== undefined" required
                   @change="updateLine(line.skuId, $event)" />
            <strong>{{ money(line.unitPrice * line.quantity) }}</strong>
            <button type="button" class="secondary" :disabled="editing !== undefined"
                    :aria-label="`Remove ${line.productName} (${line.skuCode})`"
                    @click="updateLine(line.skuId)">Remove</button>
          </div>
        </li>
      </ul>
    </section>
    <aside class="panel">
      <h2>Order summary</h2>
      <p>Choose delivery or store pickup at checkout.</p>
      <p>Selected subtotal <strong>{{ money(subtotal) }}</strong></p>
      <RouterLink v-if="selected.length && editing === undefined" :to="checkoutPath" class="button">Checkout</RouterLink>
      <p v-else-if="!selected.length">Select an available product to continue.</p>
    </aside>
  </div>
  <section v-else class="panel" aria-label="Empty cart">
    <p>Your cart is empty.</p>
    <p v-if="pendingOrder">
      You have an order awaiting payment.
      <RouterLink :to="`/account/orders/${pendingOrder.id}`">Open pending order</RouterLink>
    </p>
    <button v-if="error" type="button" class="secondary" @click="refresh">Retry</button>
  </section>
</template>

<style scoped>
.cart-product, .cart-actions { display: flex; align-items: center; gap: .6rem; }
.cart-product img { width: 3.75rem; height: 3.75rem; object-fit: contain; }
.cart-actions input { width: 4.2rem; }
</style>
