import { request } from '../../shared/api'

const storageKey = 'marketplace.view-browser'

/** Creates a first-party browser token once and returns it for subsequent visits. */
function getOrCreateBrowserId() {
  const saved = localStorage.getItem(storageKey)
  if (saved) return saved
  const generated = crypto.randomUUID()
  localStorage.setItem(storageKey, generated)
  return generated
}

/** Reports the detail view using a first-party token shared across tabs and refreshes. */
export async function recordProductView(productId: number) {
  try {
    // Coordinate first visits from separate tabs before sending their events to Redis.
    const browserId = localStorage.getItem(storageKey) ?? (navigator.locks
      ? await navigator.locks.request(storageKey, getOrCreateBrowserId)
      : getOrCreateBrowserId())
    await request<void>(`/products/${productId}/views`, 'POST', { browserId })
  } catch {
    // Browsing works when local storage or the view endpoint is unavailable.
  }
}
