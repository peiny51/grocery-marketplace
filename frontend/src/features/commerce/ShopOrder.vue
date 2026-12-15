<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { errorMessage } from '../../shared/api'
import { lineSpecifications, loadOrder, orderStatus, restoreOrderCart, submitReview, type ShopOrder } from './commerce'
import { money } from '../../shared/money'

import { useCartStore } from './cartStore'
import DeliveryDetails from './DeliveryDetails.vue'
import CheckoutSteps from './CheckoutSteps.vue'
import OrderTestPayment from './OrderTestPayment.vue'

const router = useRouter()
const route = useRoute()
const cart = useCartStore()
const props = defineProps<{ id: string }>()
const order = ref<ShopOrder>()
const error = ref('')
const paying = ref(false)
const returning = ref(false)
const reviewing = ref<number>()
const savingReview = ref(false)
const rating = ref(5)
const comment = ref('')
const reviewable = computed(() => {
  const products = new Set<number>()
  // Show one review entry per product even when an order contains multiple pack sizes.
  return order.value?.items.filter(line => {
    if (line.productId === null || products.has(line.productId)) return false
    products.add(line.productId)
    return true
  }) ?? []
})

// Load order history or checkout details as the route changes.
watch(() => props.id, async (id, _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  order.value = undefined
  reviewing.value = undefined
  error.value = ''
  try {
    const result = await loadOrder(id, controller.signal)
    if (!controller.signal.aborted) {
      order.value = result
      if (route.hash === '#reviews') {
        await nextTick()
        document.getElementById('reviews')?.scrollIntoView()
      }
    }
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  }
}, { immediate: true })

/** Cancels the still-unpaid order, recovers the merchandise, and opens the cart. */
async function returnToCart() {
  if (!order.value || paying.value || returning.value) return
  returning.value = true
  error.value = ''
  try {
    const result = await restoreOrderCart(order.value.summary.id)
    cart.applyTransfer(result)
    await router.push('/cart')
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    returning.value = false
  }
}

/** Opens the verified review form for a single purchased product. */
function startReview(skuId: number) {
  reviewing.value = skuId
  rating.value = 5
  comment.value = ''
}

/** Submits the rating and marks the line reviewed from the returned order. */
async function saveReview() {
  if (!order.value || reviewing.value === undefined || savingReview.value) return
  const id = order.value.summary.id
  savingReview.value = true
  error.value = ''
  try {
    const result = await submitReview(id, { skuId: reviewing.value, rating: rating.value, comment: comment.value.trim() })
    if (String(id) === props.id) {
      order.value = result
      reviewing.value = undefined
    }
  } catch (cause) {
    if (String(id) === props.id) error.value = errorMessage(cause)
  } finally {
    savingReview.value = false
  }
}
</script>

<template>
  <CheckoutSteps v-if="order?.summary.status === 'PENDING_PAYMENT'" current="payment" />
  <div class="page-head"><h1>{{ order ? `Order #${order.summary.id}` : 'Order' }}</h1><RouterLink to="/account/orders">My orders</RouterLink></div>
  <p v-if="error" class="error" role="alert">{{ error }}</p>
  <p v-if="!error && !order" role="status">Loading order…</p>
  <div v-if="order" class="split">
    <section class="panel">
      <h2>Order items</h2>
      <ul class="rows">
        <li v-for="line in order.items" :key="line.skuId">
          <div>{{ line.productName }}<small>{{ lineSpecifications(line.specifications) }} · Qty {{ line.quantity }}</small></div>
          <strong>{{ money(line.unitPrice * line.quantity) }}</strong>
        </li>
      </ul>
    </section>
    <section class="panel">
      <h2>{{ order.summary.status === 'PAID' ? 'Payment successful' : order.summary.status === 'CANCELLED' ? 'Order cancelled' : 'Payment' }}</h2>
      <DeliveryDetails v-if="order.delivery" :delivery="order.delivery" />
      <p>Total <strong>{{ money(order.summary.total) }}</strong></p>
      <template v-if="order.summary.status === 'PAID'">
        <p role="status">Paid · {{ orderStatus(order.summary.status, order.summary.pickupStatus, order.summary.deliveryStatus) }}</p>
        <p v-if="order.summary.deliveryStatus === 'FAILED'">The store is reviewing this delivery.</p>
        <p v-if="order.summary.deliveryStatus === 'RETURNED'">Your order was returned to the store.</p>
      </template>
      <template v-else-if="order.summary.status === 'PENDING_PAYMENT'">
        <p v-if="order.delivery">Delivery held until {{ new Date(order.delivery.holdUntil).toLocaleTimeString('en-CA', { hour: 'numeric', minute: '2-digit', timeZone: order.delivery.timeZone }) }} (store time).</p>
        <p v-else-if="order.summary.stockHoldUntil">Items held until {{ new Date(order.summary.stockHoldUntil).toLocaleTimeString('en-CA', { hour: 'numeric', minute: '2-digit' }) }} (local time).</p>
        <OrderTestPayment :key="order.summary.id" :order-id="order.summary.id" :disabled="returning"
                          @busy="paying = $event" @updated="order = $event" />
        <button type="button" class="secondary" :disabled="paying || returning" @click="returnToCart">Cancel payment and return to cart</button>
        <RouterLink to="/account/orders">Pay later</RouterLink>
      </template>
      <RouterLink v-else to="/cart">Go to cart</RouterLink>
    </section>
  </div>
  <section v-if="(order?.summary.pickupStatus === 'COLLECTED' || order?.summary.deliveryStatus === 'DELIVERED') && reviewable.length" id="reviews" class="panel order-reviews" aria-label="Review purchased products">
    <h2>Review purchased products</h2>
    <ul class="rows">
      <li v-for="line in reviewable" :key="line.skuId">
        <span>{{ line.productName }}</span>
        <RouterLink v-if="line.reviewed" :to="`/products/${line.productId}`">Reviewed</RouterLink>
        <button v-else type="button" class="secondary" :disabled="savingReview" @click="startReview(line.skuId)">Write a review</button>
      </li>
    </ul>
    <form v-if="reviewing !== undefined" @submit.prevent="saveReview">
      <label for="review-rating">Rating</label>
      <select id="review-rating" v-model.number="rating">
        <option v-for="stars in 5" :key="stars" :value="stars">{{ stars }} / 5</option>
      </select>
      <label for="review-comment">Review</label>
      <textarea id="review-comment" v-model="comment" required maxlength="1000" rows="4"></textarea>
      <button type="submit" :disabled="savingReview || !comment.trim()">Submit review</button>
    </form>
  </section>
</template>

<style scoped>
.order-reviews { margin-block-start: 1rem; }
.order-reviews textarea { width: 100%; }
</style>
