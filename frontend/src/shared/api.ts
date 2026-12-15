const apiBase = (import.meta.env.VITE_API_BASE_URL || '/api').replace(/\/$/, '')

interface Problem {
  detail?: string
  errors?: Record<string, string>
  code?: string
}

/** Preserves the HTTP status alongside the customer-facing error message. */
export class ApiError extends Error {
  /** Carries the HTTP status, optional retry delay and machine-readable business code. */
  constructor(public readonly status: number, message: string, public readonly retryAfterSeconds?: number,
              public readonly code?: string) {
    super(message)
  }
}

/** Resolves an API-relative path using the configured deployment base. */
export function apiUrl(path: string): string {
  return apiBase + path
}

/** Sends an API request with the current session and protects account and administrative writes. */
export async function request<T>(path: string, method = 'GET', body?: unknown, signal?: AbortSignal): Promise<T> {
  const headers = new Headers()
  const nativeBody = body instanceof FormData || body instanceof URLSearchParams
  if (body !== undefined && !nativeBody) headers.set('Content-Type', 'application/json')
  const sessionBase = path.startsWith('/admin/') ? '/admin' : path.startsWith('/customer/') ? '/customer' : undefined
  if (sessionBase && method !== 'GET') {
    const csrf = await request<{ headerName: string; token: string }>(`${sessionBase}/session/csrf`, 'GET', undefined, signal)
    headers.set(csrf.headerName, csrf.token)
  }
  const response = await fetch(apiUrl(path), {
    method, signal, headers,
    body: nativeBody ? body : body === undefined ? undefined : JSON.stringify(body),
  })
  if (response.status === 401 && path.startsWith('/admin/') && !path.startsWith('/admin/session')) {
    window.dispatchEvent(new Event('admin-session-expired'))
  }
  if (!response.ok) {
    const problem: Problem = await response.json().catch(() => ({}))
    const fields = Object.entries(problem.errors ?? {}).map(([field, message]) => `${field}: ${message}`)
    const retryAfter = Number(response.headers.get('Retry-After'))
    const retryAfterSeconds = Number.isSafeInteger(retryAfter) && retryAfter > 0 ? retryAfter : undefined
    throw new ApiError(response.status, [problem.detail ?? `Request failed (${response.status}).`, ...fields].join(' '),
      retryAfterSeconds, problem.code)
  }
  if (response.status === 204) return undefined as T
  return response.json()
}

/** Provides an error message suitable for the current page. */
export function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : 'Something went wrong.'
}

/** Distinguishes a rejected sign-in from a service or connection failure. */
export function signInError(error: unknown, unauthorizedMessage: string): string {
  if (error instanceof ApiError && error.status === 401) return unauthorizedMessage
  if (error instanceof TypeError || (error instanceof ApiError && error.status >= 500)) {
    return 'Sign-in is temporarily unavailable. Try again shortly.'
  }
  if (error instanceof ApiError && error.status === 403) return 'Refresh the page and try signing in again.'
  return 'Could not sign in. Try again.'
}
