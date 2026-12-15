<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { useRoute, useRouter } from 'vue-router'
import { ElButton, ElCheckbox, ElEmpty, ElOption, ElSelect } from 'element-plus'
import { errorMessage } from '../../shared/api'
import { categoryPath } from '../category/categories'
import { liveStorefrontQuery, type StorefrontCategory } from './storefront'
import ShopProductCard from './ShopProductCard.vue'
import { searchShop, type ShopSort } from './shopSearch'

const props = defineProps<{ categoryId?: string; categories?: StorefrontCategory[] }>()
const route = useRoute()
const router = useRouter()
const categoryMap = computed(() => new Map(props.categories?.map(category => [category.id, category])))
const applied = computed(() => {
  const { sort, inStock, categoryId } = route.query
  return {
    sort: sort === 'PRICE_ASC' || sort === 'PRICE_DESC' ? sort : 'RELEVANCE',
    inStock: inStock === '1',
    categoryId: typeof categoryId === 'string' ? categoryId : '',
  } satisfies { sort: ShopSort; inStock: boolean; categoryId: string }
})
const page = computed(() => {
  const requested = typeof route.query.page === 'string' ? Number(route.query.page) : 1
  return Number.isInteger(requested) && requested >= 1 && requested <= 499 ? requested : 1
})

const draft = ref({ ...applied.value })
// Restore the form from the URL when navigating back or opening a shared link.
watch(applied, filters => { draft.value = { ...filters } })

// Use only the submitted filters as the query key, leaving draft form edits local.
const queryKey = computed(() => {
  const { sort, inStock, categoryId } = applied.value
  const filters = new URLSearchParams({ sort, inStock: String(inStock), page: String(page.value) })
  const category = props.categoryId || categoryId
  if (/^[1-9][0-9]*$/.test(category)) filters.set('categoryId', category)
  if (typeof route.query.q === 'string') filters.set('q', route.query.q.slice(0, 150))
  return ['shop-results', filters.toString()] as const
})
const { data: products, error, isFetching, refetch } = useQuery({
  ...liveStorefrontQuery,
  queryKey,
  // The request always uses the filters captured in its own key.
  queryFn: ({ queryKey: [, filters], signal }) => searchShop(new URLSearchParams(filters), signal),
})

/** Puts the current filter selection in the URL and restarts at the first result page. */
function applyFilters() {
  const { categoryId, sort, inStock } = draft.value
  void router.push({ query: {
    q: route.query.q,
    categoryId: !props.categoryId && categoryId ? categoryId : undefined,
    sort: sort === 'RELEVANCE' ? undefined : sort,
    inStock: inStock ? '1' : undefined,
  } })
}

/** Clears optional filters while keeping the requested search or category. */
function clearFilters() {
  void router.push({ query: { q: route.query.q } })
}

/** Opens a different page with all currently applied filters. */
function changePage(next: number) {
  void router.push({ query: { ...route.query, page: next === 1 ? undefined : String(next) } })
}

</script>

<template>
  <form class="catalog-filters panel" @submit.prevent="applyFilters">
    <div v-if="categories?.length && !categoryId">
      <label for="catalog-category">Category</label>
      <ElSelect id="catalog-category" v-model="draft.categoryId" filterable aria-label="Category">
        <ElOption label="All departments" value="" />
        <ElOption v-for="category in categories" :key="category.id" :label="categoryPath(category.id, categoryMap)" :value="String(category.id)" />
      </ElSelect>
    </div>
    <div>
      <label for="catalog-sort">Sort by</label>
      <ElSelect id="catalog-sort" v-model="draft.sort" aria-label="Sort by">
        <ElOption label="Recommended" value="RELEVANCE" />
        <ElOption label="Price: low to high" value="PRICE_ASC" />
        <ElOption label="Price: high to low" value="PRICE_DESC" />
      </ElSelect>
    </div>
    <ElCheckbox v-model="draft.inStock">In stock only</ElCheckbox>
    <div class="catalog-filter-actions">
      <ElButton native-type="submit" type="primary">Apply filters</ElButton>
      <ElButton v-if="route.query.sort || route.query.inStock || route.query.categoryId" @click="clearFilters">Clear filters</ElButton>
    </div>
  </form>

  <p v-if="isFetching" role="status">Loading products…</p>
  <div v-else-if="error" class="error" role="alert">
    {{ errorMessage(error) }}
    <ElButton link @click="refetch()">Retry</ElButton>
  </div>
  <template v-else-if="products">
    <ul v-if="products.items.length" class="catalog-grid">
      <li v-for="product in products.items" :key="product.id"><ShopProductCard :product="product" /></li>
    </ul>
    <ElEmpty v-else description="No matching products" />
    <div v-if="page > 1 || (products.hasNext && page < 499)" class="catalog-pagination" aria-label="Product pages">
      <ElButton :disabled="page === 1" @click="changePage(page - 1)">Previous</ElButton>
      <span>Page {{ page }}</span>
      <ElButton :disabled="!products.hasNext || page === 499" @click="changePage(page + 1)">Next</ElButton>
    </div>
  </template>
</template>

<style scoped>
.catalog-filters, .catalog-filter-actions, .catalog-pagination { display: flex; flex-wrap: wrap; gap: .65rem; align-items: end; }
.catalog-filters > div { min-width: min(100%, 10rem); }
.catalog-filters label { margin: 0 0 .2rem; }
.catalog-filters :deep(.el-checkbox) { margin: 0; }
.catalog-filters :deep(.el-button + .el-button) { margin-left: 0; }
.catalog-pagination { justify-content: center; align-items: center; margin-block: 1rem; }
</style>
