<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { errorMessage } from '../../shared/api'
import { loadAddresses, saveAddress, type Address, type AddressFields } from '../customer/account'
import AddressFormFields from '../customer/AddressFormFields.vue'
import { deliveryWindow, loadDeliverySlots, type DeliveryAvailability, type DeliverySlot, type FulfilmentSelection } from './commerce'
import { money } from '../../shared/money'

const props = defineProps<{ reload: number; disabled: boolean }>()
const emit = defineEmits<{ selection: [choice: { fulfilment: FulfilmentSelection; fee: number } | undefined] }>()
const addresses = ref<Address[]>([])
const addressId = ref<number>()
const slotId = ref<number>()
const phone = ref('')
const availability = ref<DeliveryAvailability>()
const loadingAddresses = ref(true)
const addressLoadError = ref('')
const loadingSlots = ref(false)
const addressError = ref('')
const slotError = ref('')
const slotRetry = ref(0)
const adding = ref<AddressFields>()
const saving = ref(false)
const selectedSlot = computed(() => availability.value?.slots.find(slot => slot.id === slotId.value && slot.remaining > 0))
const days = computed(() => {
  const groups = new Map<string, DeliverySlot[]>()
  const available = availability.value
  if (!available) return groups
  const format = new Intl.DateTimeFormat('en-CA', { timeZone: available.timeZone, weekday: 'long', month: 'short', day: 'numeric' })
  for (const slot of available.slots) {
    const day = format.format(new Date(slot.startsAt))
    const windows = groups.get(day) ?? []
    windows.push(slot)
    groups.set(day, windows)
  }
  return groups
})

/** Loads saved addresses, selecting the default and retaining an explicit retry on failure. */
async function refreshAddresses() {
  loadingAddresses.value = true
  addressLoadError.value = ''
  try {
    addresses.value = await loadAddresses()
    addressId.value = addresses.value.find(address => address.defaultAddress)?.id ?? addresses.value[0]?.id
  } catch (failure) {
    addressLoadError.value = errorMessage(failure)
  } finally {
    loadingAddresses.value = false
  }
}

/** Opens a local form that saves directly to the existing account address book. */
function openAddressForm() {
  addressError.value = ''
  adding.value = { recipient: '', phone: '', lineOne: '', lineTwo: '', city: '', province: '', postalCode: '', defaultAddress: false }
}

/** Saves the new contact and selects it without navigating away from checkout. */
async function addAddress() {
  const form = adding.value
  if (!form || saving.value) return
  saving.value = true
  addressError.value = ''
  try {
    const previous = new Set(addresses.value.map(address => address.id))
    addresses.value = await saveAddress(form)
    const created = addresses.value.find(address => !previous.has(address.id)
      && address.lineOne === form.lineOne.trim() && address.recipient === form.recipient.trim())
    if (created) addressId.value = created.id
    adding.value = undefined
  } catch (failure) {
    addressError.value = errorMessage(failure)
  } finally {
    saving.value = false
  }
}

// Switching the address resets both the old reservation choice and the contact number.
watch(addressId, id => { phone.value = addresses.value.find(address => address.id === id)?.phone ?? '' })

// Only the latest address or refresh request may update the available windows.
watch([addressId, () => props.reload, slotRetry], async ([id], previous, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  const retrySlot = previous?.[0] === id ? slotId.value : undefined
  availability.value = undefined
  slotId.value = retrySlot
  slotError.value = ''
  loadingSlots.value = !!id
  if (!id) return
  try {
    const result = await loadDeliverySlots(id, controller.signal)
    if (!controller.signal.aborted) {
      availability.value = result
      if (!result.slots.some(slot => slot.id === retrySlot && slot.remaining > 0)) slotId.value = undefined
    }
  } catch (failure) {
    if (!controller.signal.aborted) slotError.value = errorMessage(failure)
  } finally {
    if (!controller.signal.aborted) loadingSlots.value = false
  }
}, { immediate: true })

// The checkout button becomes available only after a complete delivery selection.
watch([addressId, selectedSlot, phone], ([id, slot, contact]) => {
  emit('selection', id && slot && contact.replace(/[^0-9]/g, '').length >= 10
    ? { fulfilment: { method: 'DELIVERY', addressId: id, slotId: slot.id, phone: contact.trim(), quotedFee: slot.fee }, fee: slot.fee }
    : undefined)
}, { immediate: true })

onMounted(refreshAddresses)
</script>

<template>
  <section class="delivery-fields" aria-label="Delivery selection">
    <p v-if="loadingAddresses" role="status">Loading saved addresses…</p>
    <div v-else-if="addressLoadError" class="error">
      <p role="alert">{{ addressLoadError }}</p>
      <button type="button" class="secondary" :disabled="disabled" @click="refreshAddresses">Retry loading addresses</button>
    </div>
    <p v-if="addressError" class="error" role="alert">{{ addressError }}</p>
    <label v-if="addresses.length" for="delivery-address">Delivery address</label>
    <select v-if="addresses.length" id="delivery-address" v-model="addressId" :disabled="disabled">
      <option v-for="address in addresses" :key="address.id" :value="address.id">
        {{ address.recipient }} · {{ address.lineOne }}{{ address.lineTwo ? `, ${address.lineTwo}` : '' }}, {{ address.city }} {{ address.postalCode }}{{ address.defaultAddress ? ' (Default)' : '' }}
      </option>
    </select>
    <button v-if="!adding && !loadingAddresses && !addressLoadError" type="button" class="secondary add-address" :disabled="disabled" @click="openAddressForm">Add a delivery address</button>
    <form v-if="adding" @submit.prevent="addAddress">
      <fieldset :disabled="saving || disabled">
        <legend>New delivery address</legend>
        <AddressFormFields v-model="adding" require-phone />
        <button type="submit">Save delivery address</button>
        <button type="button" class="secondary" @click="adding = undefined">Cancel</button>
      </fieldset>
    </form>
    <template v-if="addressId">
      <label for="delivery-phone">Delivery contact phone</label>
      <input id="delivery-phone" v-model="phone" type="tel" maxlength="30" autocomplete="section-delivery tel" :disabled="disabled" />
      <p v-if="loadingSlots" role="status">Checking delivery windows…</p>
      <div v-else-if="slotError" class="error">
        <p role="alert">{{ slotError }}</p>
        <button type="button" class="secondary" :disabled="disabled" @click="slotRetry++">Retry loading windows</button>
      </div>
      <template v-else-if="availability?.slots.length">
        <label for="delivery-window">Delivery window</label>
        <select id="delivery-window" v-model="slotId" :disabled="disabled">
          <option :value="undefined" disabled>Choose a delivery window</option>
          <optgroup v-for="[day, slots] in days" :key="day" :label="day">
            <option v-for="slot in slots" :key="slot.id" :value="slot.id" :disabled="slot.remaining === 0">
              {{ deliveryWindow(slot, availability.timeZone) }} · {{ money(slot.fee) }} · {{ slot.remaining ? `${slot.remaining} left` : 'Full' }}
            </option>
          </optgroup>
        </select>
        <small>All times are local to the store. Your window is held when you continue to payment.</small>
      </template>
      <p v-else>No delivery windows are open for this address.</p>
    </template>
  </section>
</template>

<style scoped>
.delivery-fields { margin-block: .8rem; }
.delivery-fields form { background: #f5f8f4; border: 1px solid #dce4dc; border-radius: .55rem; padding: .75rem; }
.add-address { margin-block: .6rem; }
</style>
