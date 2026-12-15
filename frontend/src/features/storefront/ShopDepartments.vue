<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { useStorefrontCategories } from './storefront'

const route = useRoute()
const { categories, loading, error } = useStorefrontCategories()
const departments = computed(() => categories.value.filter(category => category.parentId === null))
const activeDepartment = computed(() => {
  if (!route.path.startsWith('/categories/')) return null
  const category = categories.value.find(item => String(item.id) === route.params.id)
  return category?.parentId ?? category?.id ?? null
})
</script>

<template>
  <nav id="departments" class="department-nav" aria-label="Departments">
    <div class="shell department-bar">
      <span class="department-title">Departments</span>
      <p v-if="loading" role="status">Loading departments…</p>
      <p v-else-if="error" role="status">Departments are temporarily unavailable.</p>
      <ul v-else class="department-links">
        <li v-for="department in departments" :key="department.id">
          <RouterLink :to="`/categories/${department.id}`" class="department-link"
                      :class="{ 'department-link-active': activeDepartment === department.id }">
            {{ department.name }}
          </RouterLink>
        </li>
      </ul>
    </div>
  </nav>
</template>

<style scoped>
.department-nav { display: block; background: #fff; border-bottom: 1px solid #d6e0d8; }
.department-bar { display: flex; align-items: center; gap: .4rem .8rem; min-height: 3.4rem; }
.department-title {
  flex: none;
  color: #18372c;
  font-weight: 750;
  background: #eaf3e4;
  white-space: nowrap;
  border-radius: .4rem;
  padding: .45rem .7rem;
}
.department-links {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: .15rem .3rem;
  list-style: none;
  margin: 0;
  padding: .3rem 0;
}
.department-link { display: block; color: #31563e; white-space: nowrap; padding: .45rem .55rem; }
.department-link:hover, .department-link-active, .department-link.router-link-active { background: #edf4ee; color: #18372c; }
.department-bar p { margin: .4rem 0; color: #486356; }
@media (max-width: 48rem) {
  .department-bar { flex-wrap: wrap; gap: 0; padding-block: .4rem; }
  .department-title { padding-block: .3rem; }
  .department-links {
    flex: 1 0 100%;
    flex-wrap: nowrap;
    overflow-x: auto;
    overscroll-behavior-inline: contain;
    padding-block: .4rem;
  }
}
</style>
