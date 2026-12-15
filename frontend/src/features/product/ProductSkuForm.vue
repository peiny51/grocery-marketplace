<script setup lang="ts">
import { ref } from 'vue'
import { errorMessage } from '../../shared/api'
import { createSku, toValues, type ProductDetail, type ValueEntry } from './product'

const props = defineProps<{ productId: number }>()
const emit = defineEmits<{ saved: [product: ProductDetail]; cancel: [] }>()
const code = ref('')
const price = ref('')
const specifications = ref<ValueEntry[]>([])
const busy = ref(false)
const error = ref('')

/** Saves one SKU for the open product and reports the updated list to the detail page. */
async function save() {
  busy.value = true
  error.value = ''
  try {
    const updated = await createSku(props.productId, {
      code: code.value.trim(),
      price: Number(price.value),
      specifications: toValues(specifications.value),
    })
    emit('saved', updated)
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <form class="sku-form" @submit.prevent="save">
    <h3>New SKU</h3>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <fieldset :disabled="busy">
      <div class="grid">
        <label>SKU code<input v-model="code" required maxlength="60"></label>
        <label>Price<input v-model="price" type="number" min="0.01" max="9999999999.99" step="0.01" required></label>
      </div>
      <button class="secondary" type="button" @click="specifications.push({ name: '', value: '' })">Add specification</button>
      <div v-for="(entry, index) in specifications" :key="index" class="grid">
        <label>Specification name<input v-model="entry.name" required maxlength="100"></label>
        <label>Value<input v-model="entry.value" required></label>
        <button class="secondary danger" type="button" @click="specifications.splice(index, 1)">Remove specification</button>
      </div>
      <div class="actions">
        <button>{{ busy ? 'Saving…' : 'Save SKU' }}</button>
        <button class="secondary" type="button" @click="emit('cancel')">Cancel</button>
      </div>
    </fieldset>
  </form>
</template>

<style scoped>
.sku-form { margin-top: 1rem; border-top: 1px solid #dce4dc; padding-top: 1rem; }
.actions { justify-content: start; margin-top: .8rem; }
</style>
