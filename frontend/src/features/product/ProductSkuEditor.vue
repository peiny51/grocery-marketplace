<script setup lang="ts">
import { reactive, ref } from 'vue'
import { ElButton, ElDialog, ElForm, ElFormItem, ElInputNumber, type FormInstance, type FormRules } from 'element-plus'
import { ApiError, errorMessage } from '../../shared/api'
import { loadProduct, updateSku, updateSkuStock, type ProductDetail, type ProductSku } from './product'

const props = defineProps<{ sku: ProductSku; mode: 'prices' | 'inventory' }>()
const emit = defineEmits<{ close: []; saved: [ProductDetail] }>()
const form = ref<FormInstance>()
const fields = reactive({
  price: props.sku.price as number | undefined,
  salePrice: props.sku.salePrice ?? undefined,
  availableStock: props.sku.availableStock as number | undefined,
})
const rules: FormRules<typeof fields> = {
  price: [{ required: true, message: 'Enter a regular price.' }],
  availableStock: [{ required: true, message: 'Enter an available stock quantity.' }],
}
const expectedStock = ref(props.sku.availableStock)
const error = ref('')
const busy = ref(false)

/** Saves the selected variant and keeps the editor open if the server rejects the change. */
async function save() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    if (!await form.value?.validate().catch(() => false)) return
    const { availableStock, price, salePrice } = fields
    if (props.mode === 'inventory') {
      if (availableStock != null) emit('saved', await updateSkuStock(props.sku.productId, props.sku.id, expectedStock.value, availableStock))
    } else if (price != null) {
      emit('saved', await updateSku(props.sku.productId, props.sku.id, { price, salePrice: salePrice ?? null }))
    }
  } catch (cause) {
    error.value = errorMessage(cause)
    if (cause instanceof ApiError && cause.code === 'INVENTORY_CHANGED') await reloadStock()
  } finally {
    busy.value = false
  }
}

/** Reloads the count without automatically submitting the old adjustment. */
async function reloadStock() {
  try {
    const current = (await loadProduct(String(props.sku.productId))).skus.find(sku => sku.id === props.sku.id)
    if (!current) return
    expectedStock.value = current.availableStock
    fields.availableStock = current.availableStock
    error.value = `Available stock changed to ${current.availableStock}. Enter a new count to continue.`
  } catch {
    error.value = 'Could not load the current count. Close this editor and refresh the product.'
  }
}
</script>

<template>
  <ElDialog :model-value="true" :title="`${mode === 'inventory' ? 'Adjust stock' : 'Edit prices'} · ${sku.code}`" width="min(28rem, 90vw)"
            :show-close="!busy" :close-on-click-modal="false" :close-on-press-escape="!busy"
            @update:model-value="emit('close')">
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <ElForm ref="form" :model="fields" :rules="rules" label-position="top" :disabled="busy" @submit.prevent="save">
      <ElFormItem v-if="mode === 'prices'" label="Regular price" for="sku-price" prop="price">
        <ElInputNumber id="sku-price" v-model="fields.price" :min="0.01" :max="9999999999.99" :step="0.01" :precision="2" :controls="false" />
      </ElFormItem>
      <ElFormItem v-if="mode === 'prices'" label="Sale price (optional)" for="sku-sale">
        <ElInputNumber id="sku-sale" v-model="fields.salePrice" :min="0.01" :max="9999999999.99" :step="0.01" :precision="2" :controls="false" />
      </ElFormItem>
      <ElFormItem v-if="mode === 'inventory'" label="Available stock" for="sku-stock" prop="availableStock">
        <ElInputNumber id="sku-stock" v-model="fields.availableStock" :min="0" :max="2147483647" :precision="0" :controls="false" />
      </ElFormItem>
      <ElButton native-type="submit" type="primary" :loading="busy">{{ mode === 'inventory' ? 'Save stock' : 'Save prices' }}</ElButton>
      <ElButton :disabled="busy" @click="emit('close')">Cancel</ElButton>
    </ElForm>
  </ElDialog>
</template>
