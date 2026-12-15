<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElForm, ElFormItem, ElInput, type FormInstance, type FormRules } from 'element-plus'
import { errorMessage } from '../../shared/api'
import { loadCategories, type Category } from '../category/categories'
import ProductAttributesForm from './ProductAttributesForm.vue'
import { attributeEntries, loadProduct, toValues, updateProductBasicInfo, type ValueEntry } from './product'

const props = defineProps<{ id: string }>()
const router = useRouter()
const categories = ref<Category[]>([])
const departments = computed(() => categories.value.filter(category => category.parentId === null))
const fields = reactive({ name: '', description: '' })
const categoryId = ref<number | ''>('')
const loaded = ref(false)
const published = ref(false)
const attributes = ref<ValueEntry[]>([])
const loading = ref(true)
const busy = ref(false)
const error = ref('')
const form = ref<FormInstance>()
const rules = computed<FormRules>(() => ({
  name: [{ required: true, whitespace: true, message: 'Enter a product name.' }],
  description: published.value ? [{ required: true, whitespace: true, message: 'Enter a product description.' }] : [],
}))

// Load the current product and category options together and cancel stale route requests.
watch(() => props.id, async (id, _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  loading.value = true
  error.value = ''
  loaded.value = false
  try {
    const [product, options] = await Promise.all([
      loadProduct(id, controller.signal),
      loadCategories(controller.signal),
    ])
    if (controller.signal.aborted) return
    if (product.status === 'ARCHIVED') {
      error.value = 'Restore the archived product before making changes.'
      return
    }
    categories.value = options
    fields.name = product.name
    fields.description = product.description ?? ''
    categoryId.value = options.some(category => category.id === product.categoryId && category.parentId !== null)
      ? product.categoryId : ''
    published.value = product.status === 'PUBLISHED'
    attributes.value = attributeEntries(product.attributes)
    loaded.value = true
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}, { immediate: true })

/** Saves the current product fields, then returns to its detail page. */
async function save() {
  if (categoryId.value === '' || busy.value) return
  const id = props.id
  busy.value = true
  error.value = ''
  try {
    if (!await form.value?.validate().catch(() => false) || props.id !== id) return
    await updateProductBasicInfo(id, {
      categoryId: categoryId.value,
      ...fields,
      attributes: toValues(attributes.value),
    })
    if (props.id === id) await router.push(`/admin/products/${id}`)
  } catch (cause) {
    if (props.id === id) error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="page-head">
    <h1>{{ published ? 'Edit product' : 'Edit draft' }}</h1>
    <RouterLink class="button secondary" :to="`/admin/products/${id}`">Back to product</RouterLink>
  </div>
  <p v-if="error" class="error" role="alert">{{ error }}</p>
  <p v-if="loading" role="status">Loading product…</p>
  <ElForm v-else-if="loaded" ref="form" class="panel" label-position="top" :model="fields" :rules="rules" @submit.prevent="save">
    <fieldset :disabled="busy">
      <ElFormItem label="Product name" prop="name">
        <ElInput v-model="fields.name" maxlength="150" />
      </ElFormItem>
      <label>Subcategory
        <select v-model="categoryId" required>
          <option value="" disabled>Select a subcategory</option>
          <optgroup v-for="department in departments" :key="department.id" :label="department.name">
            <option v-for="category in categories.filter(item => item.parentId === department.id)"
                    :key="category.id" :value="category.id">{{ category.name }}</option>
          </optgroup>
        </select>
      </label>
      <ElFormItem label="Description" prop="description">
        <ElInput v-model="fields.description" type="textarea" :rows="5" maxlength="4000" />
      </ElFormItem>
      <ProductAttributesForm v-model="attributes" />
      <button>{{ busy ? 'Saving…' : 'Save changes' }}</button>
    </fieldset>
  </ElForm>
</template>
