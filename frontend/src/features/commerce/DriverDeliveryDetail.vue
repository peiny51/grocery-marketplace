<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import { errorMessage } from '../../shared/api'
import { deliveryLabels, deliveryWindow, failureLabels, lineSpecifications, loadDriverStop, updateDriverStop, reportDriverFailure, type FailureReason, type DriverDelivery } from './commerce'

import StaffDeliveryFailure from './StaffDeliveryFailure.vue'

const props = defineProps<{ id: string }>()
const delivery = ref<DriverDelivery>()
const busy = ref(false)
const error = ref('')
const reporting = ref(false)
const reason = ref<FailureReason | ''>('')
const note = ref('')

// Load the assigned stop when the driver opens a route.
watch(() => props.id, async (id, _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  delivery.value = undefined
  reporting.value = false
  reason.value = ''
  note.value = ''
  error.value = ''
  try {
    const result = await loadDriverStop(id, controller.signal)
    if (!controller.signal.aborted) delivery.value = result
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  }
}, { immediate: true })

/** Records departure or confirms the customer received their groceries. */
async function advance(status: 'OUT_FOR_DELIVERY' | 'DELIVERED') {
  const id = delivery.value?.stop.id
  if (!id || busy.value) return
  busy.value = true
  error.value = ''
  try {
    if (status === 'DELIVERED') {
      try {
        await ElMessageBox.confirm('Has the order been handed over or left at the agreed location?', 'Confirm delivery',
          { confirmButtonText: 'Mark delivered' })
      } catch {
        return
      }
    }
    const updated = await updateDriverStop(id, status)
    if (String(id) === props.id) delivery.value = updated
  } catch (cause) {
    if (String(id) === props.id) error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

/** Saves a report once for the current assigned stop. */
async function reportFailure() {
  const id = delivery.value?.stop.id
  if (!id || !reason.value || busy.value) return
  busy.value = true
  error.value = ''
  try {
    const result = await reportDriverFailure(id, reason.value, note.value)
    if (String(id) === props.id) {
      delivery.value = result
      reporting.value = false
    }
  } catch (cause) {
    if (String(id) === props.id) error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section class="driver-workspace">
    <div class="page-head"><h1>Delivery #{{ id }}</h1><RouterLink to="/admin/my-deliveries">My deliveries</RouterLink></div>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-if="!delivery && !error" role="status">Loading delivery…</p>
    <template v-if="delivery">
      <section class="panel">
        <h2>{{ deliveryLabels[delivery.stop.status] }}</h2>
        <p>{{ deliveryWindow(delivery.stop, delivery.stop.timeZone) }} (store time)</p>
        <address>
          <strong>{{ delivery.stop.recipient }}</strong><br />
          {{ delivery.lineOne }}<template v-if="delivery.lineTwo">, {{ delivery.lineTwo }}</template><br />
          {{ delivery.stop.city }}, {{ delivery.stop.province }} {{ delivery.stop.postalCode }}<br />
          <a :href="`tel:${delivery.phone.replace(/[^+0-9]/g, '')}`">{{ delivery.phone }}</a>
        </address>
      </section>
      <section v-if="delivery.failure" class="panel">
        <StaffDeliveryFailure :failure="delivery.failure" :time-zone="delivery.stop.timeZone" />
      </section>
      <section class="panel">
        <h2>Items to deliver</h2>
        <ul class="rows">
          <li v-for="(item, index) in delivery.items" :key="index">
            <div>{{ item.productName }}<small>{{ lineSpecifications(item.specifications) }}</small></div>
            <strong>Qty {{ item.quantity }}</strong>
          </li>
        </ul>
        <button v-if="delivery.stop.status === 'BOOKED'" type="button" class="next-step" :disabled="busy" @click="advance('OUT_FOR_DELIVERY')">Start delivery</button>
        <template v-else-if="delivery.stop.status === 'OUT_FOR_DELIVERY'">
          <template v-if="!reporting">
            <button type="button" class="next-step" :disabled="busy" @click="advance('DELIVERED')">Confirm delivery</button>
            <button type="button" class="next-step secondary" :disabled="busy" @click="reporting = true">Report failed delivery</button>
          </template>
          <form v-else @submit.prevent="reportFailure">
            <fieldset :disabled="busy">
              <legend>Report failed delivery</legend>
              <label for="delivery-failure-reason">Reason</label>
              <select id="delivery-failure-reason" v-model="reason" required>
                <option value="" disabled>Choose a reason</option>
                <option v-for="(label, value) in failureLabels" :key="value" :value="value">{{ label }}</option>
              </select>
              <label for="delivery-failure-note">Internal note (optional)</label>
              <textarea id="delivery-failure-note" v-model="note" maxlength="500" rows="3"></textarea>
              <button type="submit" :disabled="!reason">Submit failure report</button>
              <button type="button" class="secondary" @click="reporting = false">Cancel</button>
            </fieldset>
          </form>
        </template>
      </section>
    </template>
  </section>
</template>

<style scoped>
.driver-workspace { max-width: 41rem; margin-inline: auto; }
address { font-style: normal; overflow-wrap: anywhere; }
.next-step { width: 100%; min-height: 3rem; margin-block-start: .5rem; }
</style>
