<script setup lang="ts">
import { ref, watch } from 'vue'
import { errorMessage } from '../../shared/api'
import { loadOrders, orderStatus, type OrderPage, type HistoryFilter } from './commerce'
import { money } from '../../shared/money'

const page = ref(1)
const filter = ref<HistoryFilter>('ALL')
const filters: { value: HistoryFilter; label: string }[] = [
  { value: 'ALL', label: 'All orders' },
  { value: 'UNPAID', label: 'Awaiting payment' },
  { value: 'PROCESSING', label: 'In progress' },
  { value: 'COMPLETED', label: 'Completed' },
  { value: 'DELIVERY_ISSUES', label: 'Delivery issues' },
  { value: 'CANCELLED', label: 'Cancelled' },
]

/** Changes the order group and restarts its pagination. */
function selectFilter(value: HistoryFilter) {
  page.value = 1
  filter.value = value
}
const orders = ref<OrderPage>()
const error = ref('')

// Read one page of the signed-in customer's orders.
watch([page, filter], async ([next, status], _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  orders.value = undefined
  error.value = ''
  try {
    const result = await loadOrders(next, status, controller.signal)
    if (!controller.signal.aborted) orders.value = result
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  }
}, { immediate: true })
</script>

<template>
  <div class="page-head"><h1>My orders</h1><RouterLink to="/account">My account</RouterLink></div>
  <div class="actions" role="group" aria-label="Filter orders">
    <button v-for="choice in filters" :key="choice.value" type="button" :class="{ secondary: filter !== choice.value }"
            :aria-pressed="filter === choice.value" @click="selectFilter(choice.value)">{{ choice.label }}</button>
  </div>
  <p v-if="error" class="error" role="alert">{{ error }}</p>
  <p v-else-if="!orders" role="status">Loading orders…</p>
  <section v-else class="panel" aria-label="Order history">
    <p v-if="!orders.items.length">You have no orders on this page.</p>
    <ul v-else class="rows">
      <li v-for="order in orders.items" :key="order.id">
        <div>
          <RouterLink :to="`/account/orders/${order.id}`">Order #{{ order.id }}</RouterLink>
          <small>{{ new Date(order.createdAt).toLocaleDateString('en-CA') }} · {{ orderStatus(order.status, order.pickupStatus, order.deliveryStatus) }}</small>
        </div>
        <div>
          <strong>{{ money(order.total) }}</strong>
          <small v-if="order.status === 'PENDING_PAYMENT'"><RouterLink :to="`/account/orders/${order.id}`">Continue payment</RouterLink></small>
          <small v-if="order.pickupStatus === 'COLLECTED' || order.deliveryStatus === 'DELIVERED'"><RouterLink :to="`/account/orders/${order.id}#reviews`">Product reviews</RouterLink></small>
        </div>
      </li>
    </ul>
    <div v-if="page > 1 || orders.hasNext" class="actions">
      <button type="button" :disabled="page === 1" @click="page--">Previous</button>
      <button type="button" :disabled="!orders.hasNext" @click="page++">Next</button>
    </div>
  </section>
</template>
