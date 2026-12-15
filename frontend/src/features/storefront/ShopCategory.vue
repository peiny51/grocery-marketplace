<script setup lang="ts">
import { computed } from 'vue'
import ShopResults from './ShopResults.vue'
import { useStorefrontCategories } from './storefront'

const props = defineProps<{ id: string }>()
const { categories, loading, error } = useStorefrontCategories()
const category = computed(() => categories.value.find(item => String(item.id) === props.id))
const parent = computed(() => categories.value.find(item => item.id === category.value?.parentId))
const subcategories = computed(() => categories.value.filter(item => item.parentId === category.value?.id))
</script>

<template>
  <nav class="shop-breadcrumb" aria-label="Breadcrumb">
    <RouterLink to="/#departments">Departments</RouterLink>
    <RouterLink v-if="parent" :to="`/categories/${parent.id}`">{{ parent.name }}</RouterLink>
  </nav>
  <p v-if="loading" role="status">Loading category…</p>
  <p v-else-if="error" class="error" role="alert">{{ error }}</p>
  <template v-else-if="category">
    <h1>{{ category.name }}</h1>
    <section v-if="subcategories.length" class="shop-section" aria-labelledby="subcategory-title">
      <h2 id="subcategory-title">Shop by subcategory</h2>
      <ul class="shop-links">
        <li v-for="child in subcategories" :key="child.id">
          <RouterLink :to="`/categories/${child.id}`">{{ child.name }}</RouterLink>
        </li>
      </ul>
    </section>
    <section class="shop-section" aria-labelledby="products-title">
      <h2 id="products-title">Products</h2>
      <ShopResults :category-id="id" />
    </section>
  </template>
  <h1 v-else>Category not found</h1>
</template>

<style lang="scss" scoped>
.shop-breadcrumb {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: .7rem;
  margin-bottom: 1rem;

  a + a { border-inline-start: 1px solid #aebdb2; padding-inline-start: .7rem; }
}

.shop-links {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 10.5rem), 1fr));
  gap: .65rem;
  margin: 0;
  padding: 0;
  list-style: none;

  a {
    display: flex;
    align-items: center;
    min-height: 3.5rem;
    height: 100%;
    padding: .65rem .85rem;
    border: 1px solid #dce4dc;
    border-radius: .65rem;
    background: #fff;
    color: #192b24;
    font-weight: 650;
    text-decoration: none;

    &:hover { background: #eaf3ed; border-color: #619a79; }
  }
}
</style>
