<script setup lang="ts">
import { ref, watch } from 'vue'
import { errorMessage } from '../../shared/api'
import { loadDispatch, deliveryLabels, loadAdminOrders, orderStatus, storeDateTime, type AdminOrderFilter, type AdminOrderPage, type DeliveryStatus } from './commerce'
import { money } from '../../shared/money'

const filter = ref<AdminOrderFilter>('ALL')
const page = ref(1)
const date = ref('')
const deliveryStatus = ref<DeliveryStatus | ''>('')
const zone = ref('')
let usedDate = false
const results = ref<AdminOrderPage>()
const error = ref('')

// Use a fresh request when an employee selects a pickup status or page.
watch([filter, page, date, deliveryStatus], async ([status, currentPage, day, progress], _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  results.value = undefined
  error.value = ''
  try {
    if (status === 'DELIVERY' && !usedDate) {
      const dispatch = await loadDispatch(controller.signal)
      if (controller.signal.aborted) return
      usedDate = true
      zone.value = dispatch.timeZone
      date.value = dispatch.today
      return
    }
    const response = await loadAdminOrders(status, currentPage, controller.signal, day, progress)
    if (!controller.signal.aborted) results.value = response
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  }
}, { immediate: true })
</script>

<template>
  <div class="page-head"><h1>Orders</h1></div>
  <section class="panel">
    <label>Status
      <select v-model="filter" @change="page = 1">
        <option value="ALL">All orders</option>
        <option value="UNPAID">Awaiting payment</option>
        <option value="DELIVERY">Booked deliveries</option>
        <option value="DELIVERY_EXCEPTIONS">Delivery exceptions awaiting return</option>
        <option value="PREPARING">Preparing for pickup</option>
        <option value="READY">Ready for pickup</option>
        <option value="COLLECTED">Collected</option>
        <option value="CANCELLED">Cancelled</option>
      </select>
    </label>
    <div v-if="filter === 'DELIVERY'" class="grid">
      <label>Scheduled delivery date<input v-model="date" type="date" @change="page = 1" /></label>
      <div>
        <label for="dispatch-progress">Delivery progress</label>
        <select id="dispatch-progress" v-model="deliveryStatus" @change="page = 1">
          <option value="">Any delivery progress</option>
          <option v-for="(label, value) in deliveryLabels" :key="value" :value="value">{{ label }}</option>
        </select>
      </div>
    </div>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-else-if="!results" role="status">Loading orders…</p>
    <template v-else>
      <p v-if="!results.items.length">No matching orders.</p>
      <ul v-else class="rows">
        <li v-for="order in results.items" :key="order.id">
          <div>
            <RouterLink :to="`/admin/orders/${order.id}`">Order #{{ order.id }}</RouterLink>
            <small v-if="order.deliveryStartsAt && zone">
              {{ storeDateTime(order.deliveryStartsAt, zone) }}
            </small>
            <small>{{ order.customerEmail }} · {{ new Date(order.createdAt).toLocaleDateString('en-CA') }}</small>
          </div>
          <div>{{ orderStatus(order.status, order.pickupStatus, order.deliveryStatus) }}<small>{{ money(order.total) }}</small></div>
        </li>
      </ul>
      <div v-if="page > 1 || results.hasNext" class="actions">
        <button type="button" :disabled="page === 1" @click="page--">Previous</button>
        <button type="button" :disabled="!results.hasNext" @click="page++">Next</button>
      </div>
    </template>
  </section>
</template>
