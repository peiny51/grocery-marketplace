import { ref } from 'vue'
import { ApiError, request } from '../../shared/api'

export const customerEmail = ref('')
export const demoCustomer = ref(false)

/** Checks the customer session and exposes its email to the storefront navigation. */
export async function loadCustomerSession(signal?: AbortSignal) {
  try {
    const account = await request<{ email: string; demo?: boolean }>('/customer/session', 'GET', undefined, signal)
    if (!signal?.aborted) {
      demoCustomer.value = account.demo === true
      customerEmail.value = account.email
    }
    return account
  } catch (cause) {
    if (!signal?.aborted && cause instanceof ApiError && cause.status === 401) {
      demoCustomer.value = false
      customerEmail.value = ''
    }
    throw cause
  }
}

/** Registers the specified email and keeps login as a separate security operation. */
export function registerCustomer(email: string, password: string) {
  return request<{ email: string }>('/customer/register', 'POST', { email, password })
}

/** Submits credentials through the standard Spring Security customer login. */
export function signInCustomer(email: string, password: string) {
  return request<void>('/customer/session/login', 'POST', new URLSearchParams({ email, password }))
}

/** Ends the current session and clears the storefront navigation's cached identity. */
export async function signOutCustomer() {
  await request<void>('/customer/session/logout', 'POST')
  demoCustomer.value = false
  customerEmail.value = ''
}
