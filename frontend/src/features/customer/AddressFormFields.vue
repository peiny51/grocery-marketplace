<script setup lang="ts">
import type { AddressFields } from './account'

const form = defineModel<AddressFields>({ required: true })
defineProps<{ requirePhone?: boolean }>()
</script>

<template>
  <div class="grid">
    <label>Recipient<input v-model="form.recipient" required maxlength="100" autocomplete="section-address name" /></label>
    <label>Contact phone<input v-model="form.phone" type="tel" :required="requirePhone" maxlength="30" autocomplete="section-address tel" /></label>
    <label>Street address<input v-model="form.lineOne" required maxlength="150" autocomplete="section-address address-line1" /></label>
    <label>Apartment or unit<input v-model="form.lineTwo" maxlength="150" autocomplete="section-address address-line2" /></label>
    <label>City<input v-model="form.city" required maxlength="100" autocomplete="section-address address-level2" /></label>
    <label>Province<input v-model="form.province" required maxlength="50" autocomplete="section-address address-level1" /></label>
    <label>Postal code<input v-model="form.postalCode" required maxlength="20" autocomplete="section-address postal-code" /></label>
  </div>
  <label class="check"><input v-model="form.defaultAddress" type="checkbox" /> Use as default address</label>
</template>
