<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ApiError, errorMessage, request } from '../../shared/api'

interface Report {
  requests: { status: number; upstream: string }[]
  orderCount: number
}

interface StockReport extends Report {
  skuId: number
  availableStock: number
  reservedUnits: number
  losingCartRetained: boolean
}

interface RateLimitReport extends Report {
  retryAfterSeconds: number
}

interface ExpiryReport {
  statusBefore: string
  finalStatus: string
  duplicateDeliveries: number
  stockBefore: number
  availableStock: number
  occupiedBefore: number
  occupiedAfter: number
  cartQuantity: number
}

interface PublishRetryReport {
  statusBefore: string
  finalStatus: string
  stockBefore: number
  availableStock: number
  confirmedBefore: boolean
  confirmedAfter: boolean
  retryScheduled: boolean
  backlogBeforeDue: number
  backlogAfterFailure: number
  backlogAfterRetry: number
}

interface FlashBurstReport {
  shoppers: number
  capacity: number
  queued: number
  accepted: number
  rejected: number
  orderCount: number
  reservedUnits: number
  remaining: number
  availableStock: number
}

interface SearchLoadReport {
  scheduledRequests: number
  searchRequests: number
  failedChecks: number
  successPercent: number
  requestsPerSecond: number
  p95Ms: number | null
  droppedIterations: number
}

interface Run {
  state: 'IDLE' | 'RUNNING' | 'PASSED' | 'FAILED'
  report: StockReport | RateLimitReport | ExpiryReport | PublishRetryReport | FlashBurstReport | SearchLoadReport | null
}

type Scenario = 'checkout' | 'rate-limit' | 'rabbitmq-expiry' | 'rabbitmq-retry' | 'flash-burst' | 'search-load'
const scenarios: { id: Scenario; title: string; description: string }[] = [
  { id: 'checkout', title: 'Concurrent checkout · Last item',
    description: 'Two shoppers check out the last unit through separate backend instances.' },
  { id: 'rate-limit', title: 'Redis checkout rate limit',
    description: 'One shopper sends six empty-cart requests across two instances, then retries after the shared limit resets.' },
  { id: 'rabbitmq-expiry', title: 'RabbitMQ · Duplicate order expiry',
    description: 'Replay an expired order event twice and verify that stock, delivery capacity and the cart are restored once.' },
  { id: 'rabbitmq-retry', title: 'RabbitMQ · Publish retry',
    description: 'Simulate a broker connection failure and verify that the pending event is delivered after retry.' },
  { id: 'flash-burst', title: 'Flash sale · 20 shoppers, 5 units',
    description: 'Start twenty shopper submissions together and verify that asynchronous ordering reserves only five units.' },
  { id: 'search-load', title: 'k6 · Product search baseline',
    description: 'Search for carrot through Nginx at 10 requests per second for 30 seconds.' },
]
const path = '/admin/test'
const controller = new AbortController()
const latest = ref<Record<Scenario, Run>>()
const busy = ref(false)
const unavailable = ref(false)
const error = ref('')
// Test scenarios share isolated infrastructure, so start only one at a time.
const running = computed(() => Object.values(latest.value ?? {}).some(run => run.state === 'RUNNING'))
// Render each scenario's specific metrics using the same definition-list layout.
const cards = computed(() => scenarios.map(scenario => {
  const run = latest.value?.[scenario.id]
  const report = run?.report
  return { ...scenario, state: run?.state, requests: report && 'requests' in report ? report.requests : [],
    metrics: metrics(report) }
}))
let timer: ReturnType<typeof setTimeout> | undefined

/** Converts the scenario's verified report into labeled values for the results panel. */
function metrics(report?: Run['report']) {
  if (!report) return []
  if ('searchRequests' in report) {
    return [
      { label: 'Requests / target', value: `${report.searchRequests} / ${report.scheduledRequests}` },
      { label: 'Failed search checks', value: report.failedChecks },
      { label: 'Successful search checks', value: `${report.successPercent.toFixed(2)}%` },
      { label: 'Throughput', value: `${report.requestsPerSecond.toFixed(2)} req/s` },
      { label: 'p95 response time', value: report.p95Ms === null ? 'Unavailable' : `${report.p95Ms.toFixed(2)} ms` },
      { label: 'Dropped iterations', value: report.droppedIterations },
    ]
  }
  if ('queued' in report) {
    return [
      { label: 'Shoppers / initial units', value: `${report.shoppers} / ${report.capacity}` },
      { label: 'Redis admitted to queue', value: report.queued },
      { label: 'Accepted / sold out', value: `${report.accepted} / ${report.rejected}` },
      { label: 'Pending orders created', value: report.orderCount },
      { label: 'Units reserved', value: report.reservedUnits },
      { label: 'Remaining deal units', value: report.remaining },
      { label: 'Available SKU stock', value: report.availableStock },
    ]
  }
  if ('retryScheduled' in report) {
    return [
      { label: 'First publish confirmed', value: report.confirmedBefore ? 'Yes' : 'No' },
      { label: 'Retry scheduled', value: report.retryScheduled ? 'Yes' : 'No' },
      { label: 'Retry confirmed', value: report.confirmedAfter ? 'Yes' : 'No' },
      { label: 'Due unconfirmed events (before due → failure → confirmed)',
        value: `${report.backlogBeforeDue} → ${report.backlogAfterFailure} → ${report.backlogAfterRetry}` },
      { label: 'Order status', value: `${report.statusBefore} → ${report.finalStatus}` },
      { label: 'Available stock', value: `${report.stockBefore} → ${report.availableStock}` },
    ]
  }
  if ('duplicateDeliveries' in report) {
    return [
      { label: 'Order status', value: `${report.statusBefore} → ${report.finalStatus}` },
      { label: 'Duplicate messages', value: report.duplicateDeliveries },
      { label: 'Available stock', value: `${report.stockBefore} → ${report.availableStock}` },
      { label: 'Booked delivery slots', value: `${report.occupiedBefore} → ${report.occupiedAfter}` },
      { label: 'Units restored to cart', value: report.cartQuantity },
    ]
  }
  if ('retryAfterSeconds' in report) {
    return [
      { label: 'Retry-After', value: `${report.retryAfterSeconds} s` },
      { label: 'Orders created', value: report.orderCount },
    ]
  }
  return [
    { label: 'Test SKU', value: report.skuId },
    { label: 'Available stock', value: report.availableStock },
    { label: 'Orders created', value: report.orderCount },
    { label: 'Units reserved', value: report.reservedUnits },
    { label: "Unsuccessful shopper's cart", value: report.losingCartRetained ? 'Retained' : 'Changed' },
  ]
}

/** Keeps the status visible while the test runs, with one outstanding poll at a time. */
async function refresh() {
  try {
    latest.value = await request<Record<Scenario, Run>>(path, 'GET', undefined, controller.signal)
    error.value = ''
    if (running.value) {
      timer = setTimeout(refresh, 1000)
    }
  } catch (cause) {
    if (controller.signal.aborted) return
    unavailable.value = cause instanceof ApiError && cause.status === 404
    error.value = unavailable.value ? 'Enable the local test page on the backend to run this check.' : errorMessage(cause)
  }
}

/** Starts the fixed verification and follows the result even if a different tab started it first. */
async function runTest(scenario: Scenario) {
  if (busy.value || running.value) return
  busy.value = true
  error.value = ''
  try {
    const started = await request<Run>(`${path}/${scenario}`, 'POST', undefined, controller.signal)
    if (latest.value) latest.value[scenario] = started
    await refresh()
  } catch (cause) {
    if (controller.signal.aborted) return
    if (cause instanceof ApiError && cause.status === 409) await refresh()
    else error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

/** Labels the observed HTTP status in the context of the selected scenario. */
function outcome(status: number, scenario: Scenario) {
  if (status === 200) return '200 · Order reserved'
  if (status === 429) return '429 · Rate limited'
  return scenario === 'rate-limit' ? '409 · Empty cart' : '409 · Stock changed'
}

onMounted(refresh)
// Stop polling when the administrator leaves the page.
onUnmounted(() => {
  clearTimeout(timer)
  controller.abort()
})
</script>

<template>
  <div class="page-head">
    <h1>Engineering tests</h1>
    <RouterLink to="/admin/overview">Back to admin</RouterLink>
  </div>
  <p v-if="error" class="error" role="alert">{{ error }}</p>
  <p v-else-if="!latest" role="status">Checking test availability…</p>
  <div class="test-cases">
    <section v-for="scenario in cards" :key="scenario.id" class="panel" :aria-labelledby="`test-${scenario.id}`">
      <h2 :id="`test-${scenario.id}`">{{ scenario.title }}</h2>
      <p>{{ scenario.description }}</p>
      <button type="button" :disabled="!latest || busy || unavailable || running" @click="runTest(scenario.id)">
        {{ scenario.state === 'RUNNING' ? 'Running…' : 'Run test' }}
      </button>
      <p v-if="scenario.state === 'RUNNING'" role="status">Running the local test…</p>
      <p v-else-if="scenario.state === 'FAILED'" class="error" role="alert">
        {{ scenario.metrics.length ? 'The run did not meet the request target or the search checks.'
          : 'The test did not finish successfully. Check the local backend log and try again.' }}
      </p>
      <template v-if="scenario.metrics.length">
        <p v-if="scenario.state === 'PASSED'" role="status"><strong>Passed</strong></p>
        <table v-if="scenario.requests.length" :aria-label="`${scenario.title} results`">
          <thead><tr><th scope="col">Request</th><th scope="col">Backend instance</th><th scope="col">Result</th></tr></thead>
          <tbody>
            <tr v-for="(attempt, index) in scenario.requests" :key="index">
              <td>{{ scenario.id === 'rate-limit' && index === scenario.requests.length - 1
                ? 'After cooldown' : index + 1 }}</td>
              <td>{{ attempt.upstream }}</td>
              <td>{{ outcome(attempt.status, scenario.id) }}</td>
            </tr>
          </tbody>
        </table>
        <dl>
          <template v-for="metric in scenario.metrics" :key="metric.label">
            <dt>{{ metric.label }}</dt><dd>{{ metric.value }}</dd>
          </template>
        </dl>
      </template>
    </section>
  </div>
</template>

<style scoped>
.test-cases { display: grid; gap: 1rem; }
table { width: 100%; text-align: left; border-collapse: collapse; }
th, td { padding: .7rem; border-bottom: 1px solid #d8e1dc; }
dl { display: grid; grid-template-columns: minmax(0, 12rem) 1fr; gap: .45rem 1rem; }
dd { margin: 0; font-weight: 600; }
</style>
