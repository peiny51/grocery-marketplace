<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { apiUrl, errorMessage } from '../../shared/api'
import { customerEmail } from '../customer/session'
import { lineSpecifications } from '../commerce/commerce'
import { money } from '../../shared/money'
import { loadDeals, loadTicket, reserveDeal, type Deal, type Ticket } from './flashDeals'

const router = useRouter()
const route = useRoute()
const deals = ref<Deal[]>()
const now = ref(Date.now())
const error = ref('')
const ticket = ref<Ticket>()
const selected = ref<number>()
const busy = ref(false)
const controller = new AbortController()
let requestId: string | undefined
let clock: number | undefined
let polling: number | undefined

/** Retrieves the store's current offers and updates the list without discarding a queued request. */
async function load() {
  try {
    deals.value = await loadDeals(false, controller.signal)
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  }
}

/** Reports whether the deal can accept a new browser request. */
function canReserve(deal: Deal) {
  return now.value >= Date.parse(deal.startsAt) && now.value < Date.parse(deal.endsAt) && deal.remaining > 0
}

/** Posts the request and reuses its ID on a network retry. */
async function reserve(dealId: number) {
  if (!customerEmail.value) {
    await router.push({ path: '/sign-in', query: { next: '/flash-deals' } })
    return
  }
  if (busy.value || ticket.value?.status === 'QUEUED') return
  if (selected.value !== dealId || ticket.value) requestId = undefined
  selected.value = dealId
  requestId ??= crypto.randomUUID()
  busy.value = true
  error.value = ''
  ticket.value = undefined
  try {
    const accepted = await reserveDeal(dealId, requestId, controller.signal)
    showTicket(accepted)
    void router.replace({ query: { request: accepted.id } })
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

/** Displays the current state and schedules another read only for queued requests. */
function showTicket(result: Ticket) {
  if (controller.signal.aborted) return
  ticket.value = result
  if (result.status === 'QUEUED') {
    // Polling queries the existing request. It never creates another order.
    polling = window.setTimeout(() => void poll(result.id), 1_000)
  } else {
    void load()
  }
}

/** Follows the persisted purchase result until an order or a rejection is available. */
async function poll(id: string) {
  error.value = ''
  try {
    showTicket(await loadTicket(id, controller.signal))
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  }
}

// Refresh the event clock while the shopper is looking at the offers.
onMounted(() => {
  void load()
  clock = window.setInterval(() => { now.value = Date.now() }, 1_000)
  if (typeof route.query.request === 'string' && /^[a-f\d-]{36}$/i.test(route.query.request)) {
    void poll(route.query.request)
  }
})

// Release both timers and cancel network reads when the shopper leaves.
onUnmounted(() => {
  controller.abort()
  window.clearInterval(clock)
  window.clearTimeout(polling)
})
</script>

<template>
  <h1>Flash Deals</h1>
  <p>Limited-time pickup offers. One per customer.</p>
  <div v-if="error" class="error" role="alert">
    {{ error }}
    <button v-if="ticket?.status === 'QUEUED'" class="secondary" type="button" @click="poll(ticket.id)">Check request again</button>
    <button v-else-if="!deals" class="secondary" type="button" @click="load">Retry</button>
  </div>
  <div v-if="ticket" class="panel" role="status">
    <template v-if="ticket.status === 'QUEUED'">Your request is in the queue.</template>
    <template v-else-if="ticket.status === 'ACCEPTED' && ticket.orderId">
      Item reserved. <RouterLink :to="`/account/orders/${ticket.orderId}`">Continue to payment</RouterLink>
    </template>
    <template v-else>{{ ticket.message }}</template>
  </div>
  <p v-if="!deals && !error" role="status">Loading flash deals…</p>
  <p v-else-if="deals && !deals.length">There are no current flash deals.</p>
  <ul v-else-if="deals" class="catalog-grid">
    <li v-for="deal in deals" :key="deal.id" class="panel flash-card">
      <img v-if="deal.imageUrl" :src="apiUrl(deal.imageUrl)" alt="" loading="lazy">
      <h2><RouterLink :to="`/products/${deal.productId}`">{{ deal.productName }}</RouterLink></h2>
      <small>{{ lineSpecifications(deal.specifications) || deal.skuCode }}</small>
      <p><strong>{{ money(deal.price) }}</strong> <del>{{ money(deal.regularPrice) }}</del></p>
      <p v-if="now < Date.parse(deal.startsAt)">Starts {{ new Date(deal.startsAt).toLocaleString('en-CA') }}</p>
      <p v-else-if="deal.remaining > 0">Ends {{ new Date(deal.endsAt).toLocaleString('en-CA') }}</p>
      <p v-else>Sold out</p>
      <button type="button" :disabled="busy || ticket?.status === 'QUEUED' || !canReserve(deal)"
              @click="reserve(deal.id)">Reserve deal</button>
    </li>
  </ul>
</template>

<style scoped>
.catalog-grid { grid-template-columns: repeat(auto-fill, minmax(min(100%, 14rem), 1fr)); }
.flash-card { margin: 0; }
.flash-card img { width: 100%; aspect-ratio: 4 / 3; object-fit: contain; }
.flash-card h2 { margin-block: .5rem; }
.flash-card del { margin-inline-start: .25rem; }
</style>
