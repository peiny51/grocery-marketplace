<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElButton, ElForm, ElFormItem, ElInput } from 'element-plus'
import { errorMessage, signInError } from '../../shared/api'
import { useCartStore } from '../commerce/cartStore'
import { customerEmail, loadCustomerSession, registerCustomer, signInCustomer } from './session'

const props = defineProps<{ register?: boolean }>()
const router = useRouter()
const cart = useCartStore()
const route = useRoute()
const email = ref('')
const password = ref('')
const busy = ref(false)
const error = ref('')

/** Registers an account when requested, then signs in through the standard form login. */
async function submit() {
  if (busy.value) return
  const creatingAccount = props.register
  const address = email.value.trim()
  busy.value = true
  error.value = ''
  try {
    if (creatingAccount) await registerCustomer(address, password.value)
    let credentialsAccepted = false
    try {
      await signInCustomer(address, password.value)
      credentialsAccepted = true
      await loadCustomerSession()
    } catch (cause) {
      if (creatingAccount) {
        await router.replace({ path: '/sign-in', query: { registered: '1', next: route.query.next } })
        return
      }
      error.value = signInError(cause, credentialsAccepted ? 'Your session could not be verified. Sign in again.'
        : 'Sign-in failed. Check your email and password.')
      return
    }
    const next = route.query.next
    const destination = typeof next === 'string' && /^\/(?:products\/[1-9]\d*|cart|checkout(?:\?skus=[0-9,%]+)?|account(?:\/(?:addresses|orders(?:\/[1-9]\d*)?))?)$/.test(next)
      ? next : '/account'
    await cart.forCustomer(customerEmail.value).catch(() => { /* The cart page can retry the saved guest import. */ })
    await router.replace(destination)
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    password.value = ''
    busy.value = false
  }
}
</script>

<template>
  <section class="panel customer-auth">
    <h1>{{ register ? 'Create an account' : 'Sign in' }}</h1>
    <p v-if="$route.query.registered === '1'" role="status">Account created. Sign in to continue.</p>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <ElForm label-position="top" :disabled="busy" @submit.prevent="submit">
      <ElFormItem label="Email" for="customer-email">
        <ElInput id="customer-email" v-model="email" type="email" autocomplete="email" maxlength="254" required />
      </ElFormItem>
      <ElFormItem label="Password" for="customer-password">
        <ElInput id="customer-password" v-model="password" type="password" maxlength="128"
                 :minlength="register ? 8 : undefined" :autocomplete="register ? 'new-password' : 'current-password'" required />
        <small v-if="register">Use at least 8 characters.</small>
      </ElFormItem>
      <ElButton native-type="submit" type="primary" :loading="busy">{{ register ? 'Create account' : 'Sign in' }}</ElButton>
    </ElForm>
    <p v-if="register">Already have an account? <RouterLink :to="{ path: '/sign-in', query: { next: route.query.next } }">Sign in</RouterLink></p>
    <p v-else>New to Marketplace? <RouterLink :to="{ path: '/register', query: { next: route.query.next } }">Create an account</RouterLink></p>
  </section>
</template>

<style scoped>
.customer-auth { max-width: 28rem; margin: 2rem auto; }
.customer-auth p:last-child { margin-bottom: 0; }
</style>
