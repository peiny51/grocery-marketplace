<script setup lang="ts">
import { ref, watch } from 'vue'
import { apiUrl, request } from '../../shared/api'
import { customerEmail } from '../customer/session'
import { staffHome, staffSession, type StaffRole } from './session'

type DemoRole = StaffRole | 'CUSTOMER'
interface DemoMode { current: DemoRole; roles: DemoRole[] }

const labels: Record<DemoRole, string> = {
  ADMIN: 'Admin', CUSTOMER: 'Customer', CATALOG: 'Catalog staff', ORDERS: 'Order staff', DRIVER: 'Driver',
}
const demo = ref<DemoMode>()
const switching = ref(false)
const error = ref('')

// Recheck visibility after sign-in or sign-out, without triggering an expired-admin redirect.
watch([() => staffSession.value?.username, customerEmail], async (_, __, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  try {
    const response = await fetch(apiUrl('/admin/demo'), { signal: controller.signal, cache: 'no-store' })
    const result: DemoMode | undefined = response.ok ? await response.json() : undefined
    if (!controller.signal.aborted) demo.value = result
  } catch {
    if (!controller.signal.aborted) demo.value = undefined
  }
}, { immediate: true })

/** Changes the server session and opens the selected role's workspace with fresh page state. */
async function changeRole(event: Event) {
  const input = event.target as HTMLSelectElement
  const role = input.value as DemoRole
  if (switching.value || !demo.value?.roles.includes(role) || role === demo.value.current) return
  error.value = ''
  switching.value = true
  try {
    const path = role === 'ADMIN' ? '/admin/demo/restore' : '/admin/demo/switch'
    await request<void>(path, 'POST', new URLSearchParams({ role }))
    window.location.replace(role === 'CUSTOMER' ? '/' : staffHome(role))
  } catch {
    input.value = demo.value.current
    error.value = 'Could not switch to this demo account.'
    switching.value = false
  }
}
</script>

<template>
  <div v-if="demo && demo.roles.length > 1" class="demo-control">
    <label>
      <span>Demo mode · View as</span>
      <select :value="demo.current" :disabled="switching" @change="changeRole">
        <option v-for="role in demo.roles" :key="role" :value="role">{{ labels[role] }}</option>
      </select>
    </label>
    <p v-if="error" role="alert">{{ error }}</p>
  </div>
</template>

<style lang="scss" scoped>
.demo-control {
  max-width: 100%;
  color: #fff;

  label {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: .4rem .6rem;
    margin: 0;
    font-size: .875rem;
  }

  select {
    width: auto;
    background: #f0f5f0;
    color: #18372c;
  }

  p { margin: .35rem 0 0; }
}
</style>
