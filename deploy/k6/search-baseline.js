import { check } from 'k6'
import http from 'k6/http'

const rate = 10
const durationSeconds = 30
const url = 'http://127.0.0.1:8088/api/products/search?q=carrot'
const expectedProduct = 'Fresh Carrots'

export const options = {
  scenarios: {
    search: {
      executor: 'constant-arrival-rate',
      rate,
      timeUnit: '1s',
      duration: `${durationSeconds}s`,
      preAllocatedVUs: 10,
      maxVUs: 20,
    },
  },
  maxRedirects: 0,
}

/** Checks both the HTTP response and the expected grocery result in one metric. */
function containsCarrots(response) {
  if (response.status !== 200) return false
  try {
    const items = response.json('items')
    return Array.isArray(items) && items.some(item => item.name === expectedProduct)
  } catch {
    return false
  }
}

/** Runs one real search through the local Nginx storefront. */
export default function search() {
  check(http.get(url, { timeout: '3s' }), { 'search returns Fresh Carrots': containsCarrots })
}

/** Exports the browser report and optionally saves k6's original metrics locally. */
export function handleSummary(data) {
  const metrics = data.metrics
  const requests = metrics.http_reqs?.values.count ?? 0
  const passed = metrics.checks?.values.passes ?? 0
  const dropped = metrics.dropped_iterations?.values.count ?? 0
  const target = rate * durationSeconds
  const report = {
    scheduledRequests: target,
    searchRequests: requests,
    failedChecks: requests - passed,
    successPercent: requests ? 100 * passed / requests : 0,
    requestsPerSecond: metrics.http_reqs?.values.rate ?? 0,
    p95Ms: metrics.http_req_duration?.values['p(95)'] ?? null,
    droppedIterations: dropped,
    // The arrival executor can start one extra iteration at the duration boundary.
    workloadMet: requests >= target && passed === requests && dropped === 0,
  }
  const outputs = { stdout: `CHECKOUT_TEST_REPORT ${JSON.stringify(report)}\n` }
  if (__ENV.MARKETPLACE_K6_SUMMARY_PATH) {
    outputs[__ENV.MARKETPLACE_K6_SUMMARY_PATH] = JSON.stringify(data, null, 2)
  }
  return outputs
}
