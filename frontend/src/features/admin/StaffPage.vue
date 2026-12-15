<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { errorMessage, request } from '../../shared/api'
import type { EmployeeRole } from './session'

interface Employee { id: number; username: string; displayName: string; role: EmployeeRole; enabled: boolean }
const staff = ref<Employee[]>()
const form = reactive({ username: '', displayName: '', password: '', role: 'CATALOG' as EmployeeRole })
const busy = ref(false)
const error = ref('')
const roles = { CATALOG: 'Catalog employee', ORDERS: 'Order clerk', DRIVER: 'Delivery driver' }

/** Refreshes the workforce directory after changes. */
async function load() {
  try {
    staff.value = await request<Employee[]>('/admin/staff')
  } catch (cause) {
    error.value = errorMessage(cause)
  }
}

/** Provisions an employee with the chosen workspace role. */
async function create() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await request<void>('/admin/staff', 'POST', form)
    form.username = ''
    form.displayName = ''
    form.password = ''
    await load()
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

/** Updates whether an employee can access the store workspace. */
async function setEnabled(employee: Employee) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await request<void>(`/admin/staff/${employee.id}/enabled`, 'PUT', { enabled: !employee.enabled })
    await load()
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page-head"><h1>Staff access</h1></div>
  <p v-if="error" class="error" role="alert">{{ error }}</p>
  <div class="split">
    <section class="panel">
      <h2>Employees</h2>
      <p v-if="staff?.length === 0">No employee accounts yet.</p>
      <ul v-else-if="staff" class="rows">
        <li v-for="employee in staff" :key="employee.id">
          <div><strong>{{ employee.displayName }}</strong><small>{{ employee.username }} · {{ roles[employee.role] }} · {{ employee.enabled ? 'Enabled' : 'Disabled' }}</small></div>
          <button type="button" class="secondary" :disabled="busy" @click="setEnabled(employee)">
            {{ employee.enabled ? 'Disable' : 'Enable' }}
          </button>
        </li>
      </ul>
    </section>
    <section class="panel">
      <h2>Add employee</h2>
      <form @submit.prevent="create">
        <label>Display name<input v-model="form.displayName" required maxlength="100" /></label>
        <label>Username<input v-model.trim="form.username" autocomplete="off" required pattern="[a-zA-Z0-9._\-]{3,60}" /></label>
        <label>Password<input v-model="form.password" autocomplete="new-password" type="password" required minlength="10" maxlength="128" /></label>
        <label for="staff-role">Role</label>
        <select id="staff-role" v-model="form.role">
          <option v-for="(label, value) in roles" :key="value" :value="value">{{ label }}</option>
        </select>
        <button type="submit" :disabled="busy">Create employee</button>
      </form>
    </section>
  </div>
</template>
