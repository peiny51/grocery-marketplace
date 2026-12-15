import { shallowRef } from 'vue'
import { ApiError, request } from '../../shared/api'

export type StaffRole = 'ADMIN' | 'CATALOG' | 'ORDERS' | 'DRIVER'
export type EmployeeRole = Exclude<StaffRole, 'ADMIN'>
interface StaffSession { username: string; role: StaffRole }

export const staffSession = shallowRef<StaffSession>()

/** Returns the landing page for the employee's actual duties. */
export function staffHome(role: StaffRole) {
  return { ADMIN: '/admin/overview', CATALOG: '/admin/products', ORDERS: '/admin/orders', DRIVER: '/admin/my-deliveries' }[role]
}

/** Matches route capabilities to the same fixed roles as the server. */
export function canOpen(role: StaffRole, required?: StaffRole) {
  return !required || role === required || (role === 'ADMIN' && required !== 'DRIVER')
}

/** Confirms the current staff session and publishes its role for navigation. */
export async function loadAdminSession() {
  try {
    const result = await request<StaffSession>('/admin/session')
    staffSession.value = result
    return result
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) staffSession.value = undefined
    throw error
  }
}

/** Submits credentials through Spring Security's form login. */
export function signIn(username: string, password: string) {
  return request<void>('/admin/session/login', 'POST', new URLSearchParams({ username, password }))
}

/** Ends the current session and discards cached staff navigation. */
export async function signOut() {
  await request<void>('/admin/session/logout', 'POST')
  staffSession.value = undefined
}
