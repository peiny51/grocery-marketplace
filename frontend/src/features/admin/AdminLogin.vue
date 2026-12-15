<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElButton, ElForm, ElFormItem, ElInput } from 'element-plus'
import { signInError } from '../../shared/api'
import { canOpen, loadAdminSession, signIn, staffHome, type StaffRole } from './session'

const username = ref('')
const password = ref('')
const error = ref('')
const busy = ref(false)
const route = useRoute()
const router = useRouter()

/** Starts a session and resumes the original administrative page if available. */
async function submit() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  let credentialsAccepted = false
  try {
    await signIn(username.value, password.value)
    credentialsAccepted = true
    const { role } = await loadAdminSession()
    const next = route.query.next
    const destination = typeof next === 'string' && (next === '/test' || next.startsWith('/admin/'))
      ? router.resolve(next) : undefined
    await router.replace(destination?.matched.length && destination.path !== '/admin/login'
      && canOpen(role, destination.meta.staff as StaffRole | undefined) ? destination.fullPath : staffHome(role))
  } catch (cause) {
    error.value = signInError(cause, credentialsAccepted ? 'Your session could not be verified. Sign in again.'
      : 'Sign-in failed. Check your username and password.')
  } finally {
    password.value = ''
    busy.value = false
  }
}
</script>

<template>
  <section class="panel admin-login">
    <h1>Staff sign in</h1>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <ElForm label-position="top" @submit.prevent="submit">
      <ElFormItem label="Username" for="admin-username">
        <ElInput id="admin-username" v-model="username" autocomplete="username" required />
      </ElFormItem>
      <ElFormItem label="Password" for="admin-password">
        <ElInput id="admin-password" v-model="password" type="password" autocomplete="current-password" required />
      </ElFormItem>
      <ElButton native-type="submit" type="primary" :loading="busy">Sign in</ElButton>
    </ElForm>
  </section>
</template>

<style scoped>
.admin-login { max-width: 26rem; margin: 3rem auto; }
</style>
