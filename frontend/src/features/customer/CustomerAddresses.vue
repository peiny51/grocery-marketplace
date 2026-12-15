<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessageBox } from 'element-plus'
import { errorMessage } from '../../shared/api'
import AddressFormFields from './AddressFormFields.vue'
import { loadAddresses, removeAddress, saveAddress, type Address, type AddressFields } from './account'

const addresses = ref<Address[]>()
const editing = ref<number>()
const form = ref<AddressFields>()
const busy = ref(false)
const error = ref('')

/** Loads the names and addresses saved by the current shopper. */
async function load() {
  try {
    addresses.value = await loadAddresses()
  } catch (cause) {
    error.value = errorMessage(cause)
  }
}

/** Begins a new address or copies a saved one into the editor. */
function edit(address?: Address) {
  editing.value = address?.id
  form.value = address ? {
    recipient: address.recipient, lineOne: address.lineOne, lineTwo: address.lineTwo,
    city: address.city, province: address.province, postalCode: address.postalCode, phone: address.phone, defaultAddress: address.defaultAddress,
  } : { recipient: '', lineOne: '', lineTwo: '', city: '', province: '', postalCode: '', phone: '', defaultAddress: false }
  error.value = ''
}

/** Saves the address and refreshes which address is marked as default. */
async function submit() {
  if (!form.value || busy.value) return
  busy.value = true
  error.value = ''
  try {
    addresses.value = await saveAddress(form.value, editing.value)
    form.value = undefined
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

/** Confirms deletion before removing the address from the current account. */
async function remove(address: Address) {
  try {
    await ElMessageBox.confirm('Remove this address from your address book?', 'Remove address', {
      type: 'warning', confirmButtonText: 'Remove',
    })
  } catch {
    return
  }
  busy.value = true
  error.value = ''
  try {
    addresses.value = await removeAddress(address.id)
    if (editing.value === address.id) form.value = undefined
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page-head"><h1>Address book</h1><RouterLink to="/account">My account</RouterLink></div>
  <p v-if="error" class="error" role="alert">{{ error }}</p>
  <section class="panel" aria-label="Saved addresses">
    <div class="section-head"><h2>Saved addresses</h2><button type="button" :disabled="busy" @click="edit()">Add address</button></div>
    <p v-if="addresses && !addresses.length">You have no saved addresses.</p>
    <p v-else-if="!addresses && !error" role="status">Loading addresses…</p>
    <ul v-else class="rows">
      <li v-for="address in addresses" :key="address.id">
        <div>
          <strong>{{ address.recipient }}</strong>
          <small>{{ address.lineOne }}<template v-if="address.lineTwo">, {{ address.lineTwo }}</template></small>
          <small>{{ address.city }}, {{ address.province }} {{ address.postalCode }}</small>
          <small v-if="address.phone">{{ address.phone }}</small>
          <small v-if="address.defaultAddress">Default address</small>
        </div>
        <div class="actions">
          <button type="button" class="secondary" :disabled="busy" :aria-label="`Edit address for ${address.recipient}`" @click="edit(address)">Edit</button>
          <button type="button" class="secondary" :disabled="busy" :aria-label="`Remove address for ${address.recipient}`" @click="remove(address)">Remove</button>
        </div>
      </li>
    </ul>
  </section>
  <section v-if="form" class="panel">
    <h2>{{ editing === undefined ? 'New address' : 'Edit address' }}</h2>
    <form @submit.prevent="submit">
      <AddressFormFields v-model="form" />
      <div class="actions"><button type="submit" :disabled="busy">Save address</button>
        <button type="button" class="secondary" :disabled="busy" @click="form = undefined">Cancel</button>
      </div>
    </form>
  </section>
</template>
