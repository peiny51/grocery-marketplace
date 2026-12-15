import { request } from '../../shared/api'

export interface Profile { email: string; displayName: string | null; phone: string | null }
export interface AddressFields {
  recipient: string
  lineOne: string
  lineTwo: string | null
  city: string
  province: string
  postalCode: string
  defaultAddress: boolean
  phone?: string | null
}
export interface Address extends AddressFields { id: number }

/** Reads the customer's own editable account details. */
export function loadProfile() {
  return request<Profile>('/customer/profile')
}

/** Updates the customer's display name and contact phone. */
export function updateProfile(displayName: string, phone: string) {
  return request<Profile>('/customer/profile', 'PUT', { displayName, phone })
}

/** Changes the password after the server checks the current password. */
export function replacePassword(currentPassword: string, newPassword: string) {
  return request<void>('/customer/password', 'PUT', { currentPassword, newPassword })
}

/** Reads addresses belonging to the signed-in shopper. */
export function loadAddresses() {
  return request<Address[]>('/customer/addresses')
}

/** Creates or updates an address and returns the refreshed address book. */
export function saveAddress(form: AddressFields, id?: number) {
  return request<Address[]>(id === undefined ? '/customer/addresses' : `/customer/addresses/${id}`,
    id === undefined ? 'POST' : 'PUT', form)
}

/** Deletes one owned address and returns the remaining records. */
export function removeAddress(id: number) {
  return request<Address[]>(`/customer/addresses/${id}`, 'DELETE')
}
