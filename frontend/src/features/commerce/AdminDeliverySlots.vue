<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElDialog } from 'element-plus'
import { ApiError, errorMessage, request } from '../../shared/api'
import { deliveryWindow } from './commerce'
import { money } from '../../shared/money'

interface DeliveryZone { code: string; name: string }
interface ManagedSlot {
  id: number
  zoneCode: string
  zoneName: string
  startsAt: string
  endsAt: string
  cutoffAt: string
  capacity: number
  fee: number
  enabled: boolean
  revision: number
  paid: number
  held: number
  remaining: number
  editable: boolean
}
interface Schedule { date: string; timeZone: string; zones: DeliveryZone[]; slots: ManagedSlot[] }

const date = ref('')
const zone = ref('')
const schedule = ref<Schedule>()
const loading = ref(true)
const error = ref('')
const editorError = ref('')
const refreshing = ref(0)
const editorOpen = ref(false)
const saving = ref(false)
const selected = ref<ManagedSlot>()
const capacity = ref<number>()
const fee = ref<number>()
const enabled = ref(true)
const timeZone = computed(() => schedule.value?.timeZone ?? 'UTC')

// Load the corresponding store-local date and zone whenever the controls change.
watch([date, zone, refreshing], async ([day, area], _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  loading.value = true
  error.value = ''
  try {
    const query = new URLSearchParams()
    if (day) query.set('date', day)
    if (area) query.set('zone', area)
    const result = await request<Schedule>(`/admin/delivery-slots?${query}`, 'GET', undefined, controller.signal)
    if (controller.signal.aborted) return
    schedule.value = result
    if (!day) date.value = result.date
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}, { immediate: true })

/** Opens the editor with the exact revision read from the schedule. */
function edit(slot: ManagedSlot) {
  selected.value = slot
  capacity.value = slot.capacity
  fee.value = slot.fee
  enabled.value = slot.enabled
  editorError.value = ''
  editorOpen.value = true
}

/** Saves settings and asks the server for current counts if the displayed slot was stale. */
async function save() {
  const slot = selected.value
  if (!slot || saving.value || capacity.value === undefined || fee.value === undefined) return
  saving.value = true
  editorError.value = ''
  try {
    await request<ManagedSlot>(`/admin/delivery-slots/${slot.id}`, 'PUT',
      { capacity: capacity.value, fee: fee.value, enabled: enabled.value, revision: slot.revision })
    editorOpen.value = false
    refreshing.value++
  } catch (cause) {
    editorError.value = errorMessage(cause)
    if (cause instanceof ApiError && cause.status === 409) refreshing.value++
  } finally {
    saving.value = false
  }
}

/** Distinguishes a paused window, a closed date and an open window that has filled. */
function bookingStatus(slot: ManagedSlot) {
  if (!slot.editable) return 'Booking closed'
  if (!slot.enabled) return 'Paused'
  return slot.remaining === 0 ? 'Full' : 'Open'
}
</script>

<template>
  <div class="page-head"><h1>Delivery slots</h1><RouterLink to="/admin">Store administration</RouterLink></div>
  <section class="panel">
    <div class="filters">
      <label>Delivery date<input v-model="date" type="date" required /></label>
      <div>
        <label for="delivery-zone-filter">Delivery zone</label>
        <select id="delivery-zone-filter" v-model="zone">
          <option value="">All zones</option>
          <option v-for="area in schedule?.zones" :key="area.code" :value="area.code">{{ area.name }}</option>
        </select>
      </div>
      <button type="button" class="secondary" :disabled="loading" @click="refreshing++">Refresh availability</button>
    </div>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-else-if="loading" role="status">Loading delivery slots…</p>
    <p v-else-if="!schedule?.slots.length">No delivery slots for this date and zone.</p>
    <ul v-else class="rows" aria-label="Delivery windows">
      <li v-for="slot in schedule.slots" :key="slot.id">
        <div>
          <strong>{{ deliveryWindow(slot, timeZone) }}</strong>
          <small>{{ slot.zoneName }} · {{ bookingStatus(slot) }}</small>
        </div>
        <dl class="slot-counts">
          <div><dt>Capacity</dt><dd>{{ slot.capacity }}</dd></div>
          <div><dt>Paid</dt><dd>{{ slot.paid }}</dd></div>
          <div><dt>Held</dt><dd>{{ slot.held }}</dd></div>
          <div><dt>Remaining</dt><dd>{{ slot.remaining }}</dd></div>
          <div><dt>Fee</dt><dd>{{ money(slot.fee) }}</dd></div>
        </dl>
        <button type="button" class="secondary" :disabled="!slot.editable" @click="edit(slot)">Edit slot</button>
      </li>
    </ul>
  </section>

  <ElDialog v-model="editorOpen" title="Edit delivery slot" width="min(31rem, calc(100% - 2rem))"
            :close-on-click-modal="!saving" :close-on-press-escape="!saving" :show-close="!saving">
    <p v-if="selected">{{ deliveryWindow(selected, timeZone) }} · {{ selected.zoneName }}</p>
    <p v-if="editorError" class="error" role="alert">{{ editorError }}</p>
    <form @submit.prevent="save">
      <fieldset :disabled="saving">
        <div class="grid">
          <label>Order capacity<input v-model.number="capacity" type="number" required min="1" :max="2147483647" step="1" /></label>
          <label>Delivery fee (CAD)<input v-model.number="fee" type="number" required min="0" max="9999999999.99" step=".01" /></label>
        </div>
        <label class="check"><input v-model="enabled" type="checkbox" /> Accept new bookings</label>
        <p>Existing orders keep their reserved place and delivery fee.</p>
        <div class="actions">
          <button type="button" class="secondary" @click="editorOpen = false">Close</button>
          <button type="submit">Save slot</button>
        </div>
      </fieldset>
    </form>
  </ElDialog>
</template>

<style scoped>
.filters { display: flex; flex-wrap: wrap; gap: .7rem 1rem; align-items: end; margin-block-end: .8rem; }
.filters label { margin: 0; }
.filters > div { flex: 1 1 12rem; }
.filters > div label { margin-block-end: .3rem; }
.slot-counts { display: flex; flex-wrap: wrap; gap: .6rem 1rem; margin: 0; }
.slot-counts dt { font-size: .8rem; color: #486356; }
.slot-counts dd { font-weight: 650; margin: 0; }
</style>
