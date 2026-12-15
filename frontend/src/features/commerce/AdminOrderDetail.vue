<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import { errorMessage } from '../../shared/api'
import { assignDriver, confirmDeliveryReturn, loadDispatch, lineSpecifications, loadAdminOrder, orderStatus, setPickupStatus, type AdminOrder, type DriverOption } from './commerce'
import { money } from '../../shared/money'

import DeliveryDetails from './DeliveryDetails.vue'
import StaffDeliveryFailure from './StaffDeliveryFailure.vue'

const props = defineProps<{ id: string }>()
const details = ref<AdminOrder>()
const error = ref('')
const busy = ref(false)
const drivers = ref<DriverOption[]>([])
const selectedDriver = ref<number>()

// Load the staff order detail and discard reads from a previous order route.
watch(() => props.id, async (id, _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  details.value = undefined
  drivers.value = []
  selectedDriver.value = undefined
  error.value = ''
  try {
    const result = await loadAdminOrder(id, controller.signal)
    if (controller.signal.aborted) return
    details.value = result
    selectedDriver.value = result.driver?.id
    if (result.order.summary.status === 'PAID' && result.order.summary.deliveryStatus === 'BOOKED') {
      const dispatch = await loadDispatch(controller.signal)
      if (!controller.signal.aborted) drivers.value = dispatch.drivers
    }
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  }
}, { immediate: true })

/** Confirms a pickup handoff or records that the shopping is ready. */
async function advance(status: 'READY' | 'COLLECTED') {
  const id = details.value?.order.summary.id
  if (!id || busy.value) return
  if (status === 'COLLECTED') {
    try {
      await ElMessageBox.confirm('Has the customer received the order?', 'Confirm pickup', { confirmButtonText: 'Mark collected' })
    } catch {
      return
    }
  }
  busy.value = true
  error.value = ''
  try {
    const updated = await setPickupStatus(id, status)
    if (String(id) === props.id) details.value = updated
  } catch (cause) {
    if (String(id) === props.id) error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}
/** Assigns the selected employee to the order while it is still awaiting dispatch. */
async function assign() {
  const id = details.value?.order.summary.id
  const driverId = selectedDriver.value
  if (!id || !driverId || busy.value) return
  error.value = ''
  busy.value = true
  try {
    const driver = await assignDriver(id, driverId)
    if (details.value?.order.summary.id === id) details.value = { ...details.value, driver }
  } catch (cause) {
    if (String(id) === props.id) error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

/** Confirms the goods were received before saving the store return. */
async function confirmReturn() {
  const id = details.value?.order.summary.id
  if (!id || busy.value) return
  busy.value = true
  error.value = ''
  try {
    try {
      await ElMessageBox.confirm('Have the goods from this delivery arrived back at the store?', 'Confirm store return',
        { confirmButtonText: 'Mark returned' })
    } catch {
      return
    }
    const updated = await confirmDeliveryReturn(id)
    if (String(id) === props.id) details.value = updated
  } catch (cause) {
    if (String(id) === props.id) error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="page-head"><h1>Order #{{ id }}</h1><RouterLink to="/admin/orders">Back to orders</RouterLink></div>
  <p v-if="error" class="error" role="alert">{{ error }}</p>
  <p v-if="!details && !error" role="status">Loading order…</p>
  <div v-if="details" class="split">
    <section class="panel">
      <h2>Items to prepare</h2>
      <ul class="rows">
        <li v-for="line in details.order.items" :key="line.skuId">
          <div>{{ line.productName }}<small>{{ line.skuCode }} · {{ lineSpecifications(line.specifications) }}</small></div>
          <strong>Qty {{ line.quantity }}</strong>
        </li>
      </ul>
    </section>
    <section class="panel">
      <h2>{{ details.order.delivery ? 'Fulfilment' : 'Pickup' }}</h2>
      <dl><dt>Customer</dt><dd>{{ details.customerEmail }}</dd>
        <dt>Total</dt><dd>{{ money(details.order.summary.total) }}</dd>
        <dt>Status</dt><dd>{{ orderStatus(details.order.summary.status, details.order.summary.pickupStatus, details.order.summary.deliveryStatus) }}</dd>
      </dl>
      <template v-if="details.order.delivery">
        <DeliveryDetails :delivery="details.order.delivery" />
        <p>Assigned driver <strong>{{ details.driver?.displayName ?? 'Unassigned' }}</strong></p>
        <StaffDeliveryFailure v-if="details.deliveryFailure" :failure="details.deliveryFailure" :time-zone="details.order.delivery.timeZone" />
        <button v-if="details.order.summary.deliveryStatus === 'FAILED'" type="button" :disabled="busy" @click="confirmReturn">
          Confirm return to store
        </button>
        <form v-if="details.order.summary.status === 'PAID' && details.order.summary.deliveryStatus === 'BOOKED'" @submit.prevent="assign">
          <label for="assigned-driver">Delivery driver</label>
          <select id="assigned-driver" v-model="selectedDriver" :disabled="busy || !drivers.length" required>
            <option :value="undefined" disabled>Select a driver</option>
            <option v-for="driver in drivers" :key="driver.id" :value="driver.id">{{ driver.displayName }}</option>
          </select>
          <p v-if="!drivers.length">No enabled delivery employees are available.</p>
          <button type="submit" :disabled="busy || !selectedDriver || selectedDriver === details.driver?.id">Assign driver</button>
        </form>
      </template>
      <template v-else-if="details.order.summary.status === 'PAID'">
        <p v-if="details.order.summary.pickupStatus === 'WAITING'">
          <button type="button" :disabled="busy" @click="advance('READY')">Mark ready for pickup</button>
        </p>
        <p v-else-if="details.order.summary.pickupStatus === 'READY'">
          <button type="button" :disabled="busy" @click="advance('COLLECTED')">Mark collected</button>
        </p>
      </template>
    </section>
  </div>
</template>
