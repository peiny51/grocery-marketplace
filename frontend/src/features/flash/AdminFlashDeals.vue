<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { errorMessage } from '../../shared/api'
import { money } from '../../shared/money'
import { loadProduct } from '../product/product'
import { createDeal, loadDeals, setDealEnabled, type Deal } from './flashDeals'

const route = useRoute()
const deals = ref<Deal[]>()
const sku = ref<{ id: number; code: string; productName: string }>()
const price = ref<number>()
const quantity = ref(1)
const startsAt = ref('')
const endsAt = ref('')
const error = ref('')
const busy = ref(false)
const timeZone = Intl.DateTimeFormat().resolvedOptions().timeZone

/** Loads campaigns and resolves the purchasing SKU chosen in Product Details. */
async function load() {
  try {
    deals.value = await loadDeals(true)
    if (typeof route.query.product !== 'string' || typeof route.query.sku !== 'string') return
    const product = await loadProduct(route.query.product)
    const selected = product.skus.find(entry => String(entry.id) === route.query.sku)
    if (selected && product.status === 'PUBLISHED') sku.value = { id: selected.id, code: selected.code, productName: product.name }
  } catch (cause) {
    error.value = errorMessage(cause)
  }
}

/** Saves a new campaign with staff-entered dates converted to instants. */
async function save() {
  if (!sku.value || !price.value || busy.value) return
  busy.value = true
  error.value = ''
  try {
    await createDeal({ skuId: sku.value.id, price: price.value, quantity: quantity.value,
      startsAt: new Date(startsAt.value).toISOString(), endsAt: new Date(endsAt.value).toISOString() })
    sku.value = undefined
    deals.value = await loadDeals(true)
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

/** Updates campaign availability without changing held orders. */
async function toggle(deal: Deal) {
  busy.value = true
  error.value = ''
  try {
    await setDealEnabled(deal.id, !deal.enabled)
    deals.value = await loadDeals(true)
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page-head">
    <h1>Flash Deals</h1><RouterLink class="button secondary" to="/admin/products">Choose a product SKU</RouterLink>
  </div>
  <p v-if="error" class="error" role="alert">{{ error }}</p>
  <section v-if="sku" class="panel" aria-label="Schedule a flash deal">
    <h2>Schedule a flash deal</h2>
    <p>{{ sku.productName }} · {{ sku.code }}</p>
    <p>Campaign times use {{ timeZone }}.</p>
    <form @submit.prevent="save">
      <fieldset :disabled="busy">
        <div class="grid">
          <label>Flash price <input v-model.number="price" type="number" required min="0.01" step="0.01"></label>
          <label>Campaign units <input v-model.number="quantity" type="number" required min="1" max="100000"></label>
          <label>Starts at <input v-model="startsAt" type="datetime-local" required></label>
          <label>Ends at <input v-model="endsAt" type="datetime-local" required></label>
        </div>
        <button type="submit">Publish deal</button>
      </fieldset>
    </form>
  </section>
  <section class="panel">
    <h2>Campaigns</h2>
    <p v-if="!deals">Loading flash deals…</p>
    <p v-else-if="!deals.length">No flash deals yet. Open a published product to start.</p>
    <ul v-else class="rows">
      <li v-for="deal in deals" :key="deal.id">
        <div>
          <strong>{{ deal.productName }}</strong> · {{ deal.skuCode }}
          <small>{{ new Date(deal.startsAt).toLocaleString('en-CA') }} – {{ new Date(deal.endsAt).toLocaleString('en-CA') }}</small>
          <small>{{ money(deal.price) }} · {{ deal.remaining }} remaining</small>
        </div>
        <button class="secondary" type="button" :disabled="busy" @click="toggle(deal)">{{ deal.enabled ? 'Pause' : 'Resume' }}</button>
      </li>
    </ul>
  </section>
</template>
