<script setup lang="ts">
import type { ValueEntry } from './product'

withDefaults(defineProps<{ title?: string; entryLabel?: string }>(), {
  title: 'Attributes',
  entryLabel: 'Attribute',
})
const entries = defineModel<ValueEntry[]>({ required: true })
</script>

<template>
  <div class="section-head">
    <h3>{{ title }}</h3>
    <button class="secondary" type="button" @click="entries.push({ name: '', value: '' })">Add {{ entryLabel.toLowerCase() }}</button>
  </div>
  <div v-for="(entry, index) in entries" :key="index" class="grid">
    <label>{{ entryLabel }} name<input v-model="entry.name" required maxlength="100"></label>
    <label>Value
      <select v-if="entry.kind === 'boolean'" v-model="entry.value">
        <option value="true">True</option>
        <option value="false">False</option>
      </select>
      <input v-else v-model="entry.value" :inputmode="entry.kind === 'number' ? 'decimal' : 'text'" required>
    </label>
    <button class="secondary danger" type="button" @click="entries.splice(index, 1)">Remove {{ entryLabel.toLowerCase() }}</button>
  </div>
</template>
