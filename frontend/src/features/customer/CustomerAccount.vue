<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { errorMessage } from '../../shared/api'
import { loadProfile, replacePassword, updateProfile, type Profile } from './account'
import { signOutCustomer } from './session'

const router = useRouter()
const profile = ref<Profile>()
const displayName = ref('')
const phone = ref('')
const currentPassword = ref('')
const newPassword = ref('')
const confirmPassword = ref('')
const profileError = ref('')
const profileMessage = ref('')
const passwordError = ref('')
const passwordMessage = ref('')
const profileBusy = ref(false)
const passwordBusy = ref(false)
const sessionError = ref('')
const signingOut = ref(false)

/** Displays the normalized profile supplied by the server. */
function applyProfile(current: Profile) {
  profile.value = current
  displayName.value = current.displayName ?? ''
  phone.value = current.phone ?? ''
}

/** Loads the signed-in profile once the account overview is opened. */
async function refresh() {
  profileError.value = ''
  try {
    applyProfile(await loadProfile())
  } catch (cause) {
    profileError.value = errorMessage(cause)
  }
}

/** Saves editable contact information and confirms the persisted values. */
async function save() {
  profileBusy.value = true
  profileError.value = ''
  profileMessage.value = ''
  try {
    applyProfile(await updateProfile(displayName.value, phone.value))
    profileMessage.value = 'Profile saved.'
  } catch (cause) {
    profileError.value = errorMessage(cause)
  } finally {
    profileBusy.value = false
  }
}

/** Changes credentials without ending the session in this browser. */
async function updatePassword() {
  passwordError.value = ''
  passwordMessage.value = ''
  if (newPassword.value !== confirmPassword.value) {
    passwordError.value = 'The new passwords do not match.'
    return
  }
  passwordBusy.value = true
  try {
    await replacePassword(currentPassword.value, newPassword.value)
    currentPassword.value = ''
    newPassword.value = ''
    confirmPassword.value = ''
    passwordMessage.value = 'Password updated. Other sessions were signed out.'
  } catch (cause) {
    passwordError.value = errorMessage(cause)
  } finally {
    passwordBusy.value = false
  }
}

/** Signs out and returns to the public storefront. */
async function signOut() {
  signingOut.value = true
  sessionError.value = ''
  try {
    await signOutCustomer()
    await router.replace('/')
  } catch (cause) {
    sessionError.value = errorMessage(cause)
  } finally {
    signingOut.value = false
  }
}

onMounted(refresh)
</script>

<template>
  <div class="page-head">
    <h1>My account</h1>
    <button type="button" class="secondary" :disabled="signingOut" @click="signOut">Sign out</button>
  </div>
  <p v-if="sessionError" class="error" role="alert">{{ sessionError }}</p>
  <nav class="account-links" aria-label="Customer account">
    <RouterLink class="button secondary" to="/account/orders">My orders</RouterLink>
    <RouterLink class="button secondary" to="/account/addresses">Address book</RouterLink>
  </nav>
  <div class="split">
    <section class="panel">
      <h2>Profile</h2>
      <p v-if="profileError" class="error" role="alert">{{ profileError }}</p>
      <p v-if="profileMessage" role="status">{{ profileMessage }}</p>
      <form v-if="profile" @submit.prevent="save">
        <label>Email<input type="email" :value="profile.email" readonly /></label>
        <label>Display name<input v-model="displayName" maxlength="100" autocomplete="name" /></label>
        <label>Phone<input v-model="phone" type="tel" maxlength="30" autocomplete="tel" /></label>
        <button type="submit" :disabled="profileBusy">Save profile</button>
      </form>
    </section>
    <section class="panel">
      <h2>Change password</h2>
      <p v-if="passwordError" class="error" role="alert">{{ passwordError }}</p>
      <p v-if="passwordMessage" role="status">{{ passwordMessage }}</p>
      <form @submit.prevent="updatePassword">
        <label>Current password<input v-model="currentPassword" type="password" required maxlength="128" autocomplete="current-password" /></label>
        <label>New password<input v-model="newPassword" type="password" required minlength="8" maxlength="128" autocomplete="new-password" /></label>
        <label>Confirm new password<input v-model="confirmPassword" type="password" required minlength="8" maxlength="128" autocomplete="new-password" /></label>
        <button type="submit" :disabled="passwordBusy">Update password</button>
      </form>
    </section>
  </div>
</template>

<style scoped>
.account-links { display: flex; flex-wrap: wrap; gap: .5rem; margin-bottom: 1rem; }
</style>
