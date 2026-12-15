<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import ShopResults from './ShopResults.vue'
import { useStorefrontCategories } from './storefront'

const route = useRoute()
const { categories } = useStorefrontCategories()
const term = computed(() => typeof route.query.q === 'string' ? route.query.q.trim() : '')
</script>

<template>
  <section aria-labelledby="search-title">
    <h1 id="search-title">{{ term ? `Results for “${term}”` : 'Shop all products' }}</h1>
    <div class="shop-section"><ShopResults :categories="categories" /></div>
  </section>
</template>
