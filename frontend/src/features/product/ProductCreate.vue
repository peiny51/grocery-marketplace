<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import ProductAttributesForm from './ProductAttributesForm.vue'
import { errorMessage } from '../../shared/api'
import { loadCategories, type Category } from '../category/categories'
import ProductSkuList from './ProductSkuList.vue'
import { createProduct, loadProducts, toValues, type ValueEntry } from './product'

const router = useRouter()
const route = useRoute()
const categories = ref<Category[]>([])
const parentId = ref<number | ''>('')
const categoryId = ref<number | ''>('')
const name = ref('')
const description = ref('')
const values = ref<ValueEntry[]>([])
const price = ref<number | ''>('')
const salePrice = ref<number | ''>('')
const stock = ref<number | ''>('')
const specifications = ref<ValueEntry[]>([])
const hasSkuDetails = computed(() => salePrice.value !== '' || stock.value !== '' || specifications.value.length > 0)
// The first select lists departments. The second lists only their direct subcategories.
const rootCategories = computed(() => categories.value.filter(category => category.parentId === null))
const subcategories = computed(() => categories.value.filter(category => category.parentId === parentId.value))
const busy = ref(false)
const loading = ref(true)
const error = ref('')

// Accept a shortcut only when the URL identifies an actual second-level category.
const requestedCategoryId = computed(() => route.query.categoryId)
const presetCategory = computed(() => categories.value.find(category =>
  String(category.id) === requestedCategoryId.value
  && rootCategories.value.some(root => root.id === category.parentId)))
const presetParent = computed(() => rootCategories.value.find(root => root.id === presetCategory.value?.parentId))
const existingPage = ref(1)
const existingProducts = ref<Awaited<ReturnType<typeof loadProducts>>>()
const existingLoading = ref(false)
const existingError = ref('')

// Preselect the department and subcategory after the category directory has loaded.
watch(presetCategory, category => {
  parentId.value = category?.parentId ?? ''
  categoryId.value = category?.id ?? ''
})

// Load summaries for the current selection and cancel requests for an earlier selection.
watch([categoryId, existingPage], async ([selectedId, page], [previousId], onCleanup) => {
  existingProducts.value = undefined
  existingError.value = ''
  existingLoading.value = selectedId !== ''
  if (selectedId !== previousId && page !== 1) {
    existingPage.value = 1
    return
  }
  if (selectedId === '') return

  const controller = new AbortController()
  onCleanup(() => controller.abort())
  try {
    const pageResult = await loadProducts(String(selectedId), '', page, controller.signal)
    if (!controller.signal.aborted) existingProducts.value = pageResult
  } catch (cause) {
    if (!controller.signal.aborted) existingError.value = errorMessage(cause)
  } finally {
    if (!controller.signal.aborted) existingLoading.value = false
  }
})

/** Loads categories before the draft form becomes available. */
async function initialize() {
  try { categories.value = await loadCategories() }
  catch (cause) { error.value = errorMessage(cause) }
  finally { loading.value = false }
}

/** Saves the draft and includes the first SKU only when a price is provided. */
async function save() {
  if (busy.value || categoryId.value === '') return
  busy.value = true
  error.value = ''
  try {
    const result = await createProduct({
      categoryId: categoryId.value,
      name: name.value,
      description: description.value,
      attributes: toValues(values.value),
      initialSku: price.value === '' ? undefined : {
        price: Number(price.value),
        salePrice: salePrice.value === '' ? undefined : Number(salePrice.value),
        availableStock: stock.value === '' ? undefined : Number(stock.value),
        specifications: toValues(specifications.value),
      },
    })
    await router.push(`/admin/products/${result.id}`)
  } catch (cause) { error.value = errorMessage(cause) }
  finally { busy.value = false }
}

onMounted(initialize)
</script>

<template>
  <div class="page-head"><div><p class="eyebrow">Catalog</p><h1>New product</h1></div></div>
  <p v-if="error" class="error" role="alert">{{ error }}</p>
  <p v-if="loading" role="status">Loading categories…</p>
  <p v-else-if="!rootCategories.length">Create a category first. <RouterLink to="/admin/categories">Manage categories</RouterLink></p>
  <form v-else @submit.prevent="save">
    <fieldset :disabled="busy">
      <section class="panel" aria-label="Product category">
        <h2>Category</h2>
        <p v-if="presetCategory && presetParent">{{ presetParent.name }} / {{ presetCategory.name }}</p>
        <template v-else>
          <p v-if="requestedCategoryId !== undefined" role="status">This subcategory is unavailable. Choose another one.</p>
          <div class="grid">
            <label>Category
              <select v-model="parentId" required @change="categoryId = ''">
                <option value="" disabled>Select a category</option>
                <option v-for="category in rootCategories" :key="category.id" :value="category.id">
                  {{ category.name }}{{ category.enabled ? '' : ' (Disabled)' }}
                </option>
              </select>
            </label>
            <label>Subcategory
              <select v-model="categoryId" required :disabled="parentId === ''">
                <option value="" disabled>Select a subcategory</option>
                <option v-for="category in subcategories" :key="category.id" :value="category.id">
                  {{ category.name }}{{ category.enabled ? '' : ' (Disabled)' }}
                </option>
              </select>
            </label>
          </div>
          <p v-if="parentId !== '' && !subcategories.length">
            This category has no subcategories. <RouterLink to="/admin/categories">Manage categories</RouterLink>
          </p>
        </template>
      </section>

      <section v-if="categoryId !== ''" class="panel" aria-labelledby="existing-products-title">
        <h2 id="existing-products-title">Existing products</h2>
        <p v-if="existingLoading" role="status">Loading products…</p>
        <p v-else-if="existingError" class="error" role="alert">{{ existingError }}</p>
        <template v-else-if="existingProducts">
          <ul v-if="existingProducts.items.length" class="rows existing-products">
            <li v-for="product in existingProducts.items" :key="product.id">
              <div class="section-head">
                <div><RouterLink :to="`/admin/products/${product.id}`">{{ product.name }}</RouterLink>
                  <small>{{ product.status }}</small></div>
                <RouterLink class="button secondary" :aria-label="`Add SKU to ${product.name}`"
                            :to="{ path: `/admin/products/${product.id}`, query: { addSku: '1' } }">Add SKU</RouterLink>
              </div>
              <ProductSkuList :skus="product.skus" />
            </li>
          </ul>
          <p v-else>No products in this subcategory.</p>
          <div v-if="existingPage > 1 || existingProducts.hasNext" class="actions">
            <button type="button" class="secondary" :disabled="existingPage === 1" @click="existingPage--">Previous</button>
            <span>Page {{ existingPage }}</span>
            <button type="button" class="secondary" :disabled="!existingProducts.hasNext" @click="existingPage++">Next</button>
          </div>
        </template>
      </section>

      <section class="panel">
        <h2>Product details</h2>
        <label>Product name<input v-model="name" required maxlength="150"></label>
        <label>Description<textarea v-model="description" rows="5" maxlength="4000"></textarea></label>
        <ProductAttributesForm v-model="values" />
      </section>
      <section class="panel" aria-labelledby="initial-sku-heading">
        <h2 id="initial-sku-heading">Pricing and stock</h2>
        <p>Enter a price to set up the first SKU automatically. Leave the price blank to save product details only.</p>
        <div class="grid">
          <label>Regular price
            <input v-model="price" type="number" min="0.01" max="9999999999.99" step="0.01" :required="hasSkuDetails">
          </label>
          <label>Sale price
            <input v-model="salePrice" type="number" min="0.01" max="9999999999.99" step="0.01">
          </label>
          <label>Initial stock
            <input v-model="stock" type="number" min="0" max="2147483647" step="1" placeholder="0">
          </label>
        </div>
        <ProductAttributesForm v-model="specifications" title="Specifications" entry-label="Specification" />
      </section>
      <button :disabled="categoryId === ''">{{ busy ? 'Saving…' : 'Save draft' }}</button>
    </fieldset>
  </form>
</template>


<style scoped>
.existing-products > li { display: block; }
</style>
