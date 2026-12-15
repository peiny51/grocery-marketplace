<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElAlert, ElButton, ElEmpty, ElForm, ElFormItem, ElInput, ElOption, ElSelect, ElTag } from 'element-plus'
import { apiUrl, errorMessage } from '../../shared/api'
import { categoryPath, loadCategories, type Category } from '../category/categories'
import ProductSkuList from './ProductSkuList.vue'
import { loadProducts, productStatusLabels, type ProductStatusFilter } from './product'

const route = useRoute()
const router = useRouter()
const categories = ref<Category[]>([])
const categoriesById = computed(() => new Map(categories.value.map(category => [category.id, category])))
const subcategories = computed(() => categories.value.filter(category => category.parentId !== null))
const categoryId = ref('')
const name = ref('')
const status = ref<ProductStatusFilter>('')
const skuCode = ref('')
const page = ref(1)
const results = ref<Awaited<ReturnType<typeof loadProducts>>>()
const loading = ref(true)
const error = ref('')
const categoryError = ref('')
const statusTags = { DRAFT: 'warning', PUBLISHED: 'success', ARCHIVED: 'info' } as const

/** Applies the form filters from the first results page. */
function search() {
  return router.push({ query: {
    categoryId: categoryId.value || undefined,
    name: name.value.trim() || undefined,
    status: status.value || undefined,
    skuCode: skuCode.value.trim() || undefined,
  } })
}

/** Changes the page for the filters currently applied in the URL. */
function showPage(targetPage: number) {
  return router.push({ query: {
    ...route.query,
    page: targetPage === 1 ? undefined : String(targetPage),
  } })
}

// A shared URL or the New product shortcut opens the same filtered list.
watch(() => route.query, async (query, _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  categoryId.value = typeof query.categoryId === 'string' ? query.categoryId : ''
  name.value = typeof query.name === 'string' ? query.name : ''
  status.value = query.status === 'PUBLISHED' || query.status === 'DRAFT' || query.status === 'ARCHIVED' || query.status === 'SOLD_OUT'
    ? query.status : ''
  skuCode.value = typeof query.skuCode === 'string' ? query.skuCode : ''
  const requestedPage = Number(query.page ?? 1)
  page.value = Number.isInteger(requestedPage) && requestedPage > 0 && requestedPage <= 2147483647
    ? requestedPage : 1
  loading.value = true
  error.value = ''
  results.value = undefined
  try {
    const data = await loadProducts(categoryId.value, name.value, page.value, controller.signal, {
      status: status.value, skuCode: skuCode.value,
    })
    if (!controller.signal.aborted) results.value = data
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}, { immediate: true })

// Read category labels separately so product results can still load if this request fails.
onMounted(async () => {
  try { categories.value = await loadCategories() }
  catch (cause) { categoryError.value = errorMessage(cause) }
})
</script>

<template>
  <div class="page-head">
    <h1>Products</h1>
    <RouterLink class="button" to="/admin/products/new">New product</RouterLink>
  </div>

  <ElForm class="panel catalog-filters" label-position="top" aria-label="Product filters" @submit.prevent="search">
    <div class="filter-fields">
      <ElFormItem label="Product name" for="catalog-name">
        <ElInput id="catalog-name" v-model="name" inputmode="search" maxlength="150" clearable />
      </ElFormItem>
      <ElFormItem label="Subcategory" for="catalog-subcategory">
        <ElSelect id="catalog-subcategory" v-model="categoryId" filterable aria-label="Subcategory"
                  :empty-values="[null, undefined]">
          <ElOption value="" label="All subcategories" />
          <ElOption v-for="category in subcategories" :key="category.id" :value="String(category.id)"
                    :label="categoryPath(category.id, categoriesById)" />
        </ElSelect>
      </ElFormItem>
      <ElFormItem label="Status" for="catalog-status">
        <ElSelect id="catalog-status" v-model="status" aria-label="Status" :empty-values="[null, undefined]">
          <ElOption value="" label="Active products" />
          <ElOption value="DRAFT" label="Draft" />
          <ElOption value="PUBLISHED" label="Published" />
          <ElOption value="SOLD_OUT" label="Sold out" />
          <ElOption value="ARCHIVED" label="Archived" />
        </ElSelect>
      </ElFormItem>
      <ElFormItem label="SKU code" for="catalog-sku">
        <ElInput id="catalog-sku" v-model="skuCode" inputmode="search" maxlength="60" placeholder="Exact code" clearable />
      </ElFormItem>
    </div>
    <div class="filter-actions">
      <ElButton native-type="submit" type="primary">Search products</ElButton>
      <RouterLink v-if="route.query.name || route.query.categoryId || route.query.skuCode || route.query.status"
                  to="/admin/products">Clear filters</RouterLink>
    </div>
    <ElAlert v-if="categoryError" :title="categoryError" :closable="false" type="warning" />
  </ElForm>

  <section class="catalog-results" aria-label="Product results" :aria-busy="loading">
    <p v-if="loading" role="status">Loading products…</p>
    <p v-else-if="error" class="error" role="alert">{{ error }}</p>
    <template v-else-if="results">
      <ul v-if="results.items.length" class="product-results">
        <li v-for="product in results.items" :key="product.id">
          <div class="section-head">
            <div class="result-title">
              <img v-if="product.imageUrl" :src="apiUrl('/admin' + product.imageUrl)" alt="" loading="lazy" />
              <div>
                <div class="result-name">
                  <RouterLink :to="`/admin/products/${product.id}`">{{ product.name }}</RouterLink>
                  <ElTag :type="statusTags[product.status]" size="small" round>{{ productStatusLabels[product.status] }}</ElTag>
                </div>
                <small>{{ categoryPath(product.categoryId, categoriesById) || `#${product.categoryId}` }}</small>
              </div>
            </div>
            <div v-if="product.status !== 'ARCHIVED'" class="result-actions">
              <RouterLink class="button secondary" :aria-label="`Edit ${product.name}`"
                          :to="`/admin/products/${product.id}/edit`">Edit</RouterLink>
              <RouterLink class="button secondary" :aria-label="`Add SKU to ${product.name}`"
                          :to="{ path: `/admin/products/${product.id}`, query: { addSku: '1' } }">Add SKU</RouterLink>
            </div>
          </div>
          <ProductSkuList :skus="product.skus" />
        </li>
      </ul>
      <ElEmpty v-else class="panel" :image-size="80" description="No matching products" />
      <div v-if="page > 1 || results.hasNext" class="page-controls">
        <ElButton :disabled="page === 1" @click="showPage(page - 1)">Previous</ElButton>
        <span>Page {{ page }}</span>
        <ElButton :disabled="!results.hasNext" @click="showPage(page + 1)">Next</ElButton>
      </div>
    </template>
  </section>
</template>


<style lang="scss" scoped>
.filter-fields {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 0 .8rem;
}

.filter-actions, .page-controls, .result-actions, .result-name {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: .5rem .7rem;
}

.catalog-filters > .el-alert { margin-top: .8rem; }

.product-results {
  display: grid;
  gap: .75rem;
  padding: 0;
  margin: 0;
  list-style: none;

  > li {
    min-width: 0;
    overflow-wrap: anywhere;
    padding: clamp(.75rem, 2vw, 1.15rem);
    border: 1px solid #dce5dc;
    border-radius: .9rem;
    background: #fff;
  }
}

.result-title {
  display: flex;
  align-items: center;
  gap: .8rem;
  min-width: 0;

  img {
    flex: none;
    width: 3.5rem;
    height: 3.5rem;
    border-radius: .5rem;
    background: #f5f7f2;
    object-fit: contain;
  }

  small { color: #486356; }
}

.result-name a {
  font-weight: 750;
  text-decoration: none;

  &:hover { text-decoration: underline; }
}

.result-actions .button { display: inline-flex; align-items: center; }
.page-controls { justify-content: center; margin-top: 1rem; }

@media (max-width: 52rem) {
  .filter-fields { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}

@media (max-width: 28rem) {
  .filter-fields { grid-template-columns: minmax(0, 1fr); }
}
</style>
