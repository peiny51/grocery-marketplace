<script setup lang="ts">
import { ref, watch } from 'vue'
import { errorMessage } from '../../shared/api'
import { deliveryLabels, deliveryWindow, loadDriverStops, type DriverPage } from './commerce'

const page = ref(1)
const stops = ref<DriverPage>()
const error = ref('')

// Read one work queue page and abandon requests replaced by navigation.
watch(page, async (index, _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  error.value = ''
  stops.value = undefined
  try {
    const result = await loadDriverStops(index, controller.signal)
    if (!controller.signal.aborted) stops.value = result
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  }
}, { immediate: true })
</script>

<template>
  <section class="driver-workspace">
    <div class="page-head"><h1>My deliveries</h1></div>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-else-if="!stops" role="status">Loading deliveries…</p>
    <template v-else>
      <p v-if="!stops.items.length" class="panel">No deliveries on this page.</p>
      <ul v-else class="stops">
        <li v-for="stop in stops.items" :key="stop.id">
          <RouterLink class="panel stop" :to="`/admin/my-deliveries/${stop.id}`">
            <span class="stop-heading"><strong>Order #{{ stop.id }}</strong><span>{{ deliveryLabels[stop.status] }}</span></span>
            <span>{{ deliveryWindow(stop, stop.timeZone) }}</span>
            <span>{{ stop.recipient }} · {{ stop.city }} {{ stop.postalCode }}</span>
          </RouterLink>
        </li>
      </ul>
      <div v-if="page > 1 || stops.hasNext" class="actions">
        <button type="button" :disabled="page === 1" @click="page--">Previous</button>
        <button type="button" :disabled="!stops.hasNext" @click="page++">Next</button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.driver-workspace { max-width: 41rem; margin-inline: auto; }
.stops { list-style: none; padding: 0; margin: 0; }
.stop { display: grid; gap: .3rem; color: inherit; text-decoration: none; }
.stop:hover { border-color: #6d9079; }
.stop-heading { display: flex; flex-wrap: wrap; justify-content: space-between; gap: .4rem; }
.stop-heading span { font-size: .9rem; color: #245239; }
</style>
