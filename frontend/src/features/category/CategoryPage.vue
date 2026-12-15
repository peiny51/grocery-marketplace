<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { computed, nextTick, onMounted, ref } from 'vue'
import { errorMessage, request } from '../../shared/api'
import { loadCategories, storefrontCategoriesKey, type Category } from './categories'

const queryClient = useQueryClient()
const items = ref<Category[]>([])
const rootCategories = computed(() => items.value.filter(item => item.parentId === null))
const activeRootId = ref<number | null>(null)
// The selected department controls the subcategory list and creation context.
const activeRoot = computed(() => rootCategories.value.find(item => item.id === activeRootId.value))
const children = computed(() => items.value.filter(item => item.parentId === activeRoot.value?.id))

type CategoryForm = { id: number | null; name: string; parentId: number | null; enabled: boolean }
const form = ref<CategoryForm | null>(null)
const nameInput = ref<HTMLInputElement | null>(null)
const busy = ref(false)
const loading = ref(true)
const error = ref('')

/** Switches the department and closes any open editor. */
function selectRoot(id: number) {
  activeRootId.value = id
  form.value = null
  error.value = ''
}

/** Opens an editor for an existing category or starts a new category under the supplied parent. */
async function openForm(parentId: number | null, category?: Category) {
  error.value = ''
  form.value = {
    id: category?.id ?? null,
    name: category?.name ?? '',
    parentId,
    enabled: category?.enabled ?? true,
  }
  await nextTick()
  nameInput.value?.focus()
}

/** Loads the directory and falls back to the first department when the selection is absent. */
async function refresh() {
  loading.value = true
  try {
    items.value = await loadCategories()
    if (!activeRoot.value) activeRootId.value = rootCategories.value[0]?.id ?? null
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    loading.value = false
  }
}

/** Writes the form and keeps the saved category's department selected. */
async function save() {
  const draft = form.value
  if (!draft) return
  busy.value = true
  error.value = ''
  try {
    const fields = { name: draft.name, enabled: draft.enabled }
    const saved = draft.id === null
      ? await request<Category>('/admin/categories', 'POST', { ...fields, parentId: draft.parentId })
      : await request<Category>(`/admin/categories/${draft.id}`, 'PUT', fields)
    void queryClient.invalidateQueries({ queryKey: storefrontCategoriesKey })
    activeRootId.value = saved.parentId ?? saved.id
    form.value = null
    await refresh()
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

/** Deletes the selected category after confirmation and refreshes the directory. */
async function remove(category: Category) {
  if (!window.confirm(`Delete "${category.name}"?`)) return
  busy.value = true
  error.value = ''
  try {
    await request(`/admin/categories/${category.id}`, 'DELETE')
    void queryClient.invalidateQueries({ queryKey: storefrontCategoriesKey })
    if (form.value?.id === category.id || form.value?.parentId === category.id) form.value = null
    await refresh()
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

onMounted(refresh)
</script>

<template>
  <div class="page-head">
    <h1>Categories</h1>
    <RouterLink class="button secondary" to="/admin/products/new">New product</RouterLink>
  </div>
  <p v-if="error" class="error" role="alert">{{ error }}</p>
  <p v-if="loading && !items.length" role="status">Loading categories…</p>

  <div v-if="!loading || items.length" class="category-layout">
    <aside class="panel" aria-labelledby="departments-heading">
      <div class="section-head">
        <h2 id="departments-heading">Departments</h2>
        <button type="button" class="secondary" :disabled="busy" @click="openForm(null)">Add department</button>
      </div>
      <ul v-if="rootCategories.length" class="department-list">
        <li v-for="root in rootCategories" :key="root.id">
          <button type="button" :aria-pressed="root.id === activeRootId" :disabled="busy" @click="selectRoot(root.id)">
            {{ root.name }}
            <small v-if="!root.enabled">Disabled</small>
          </button>
        </li>
      </ul>
      <p v-else>No departments yet.</p>
    </aside>

    <div>
      <form v-if="form" class="panel" @submit.prevent="save">
        <h2>{{ form.id === null ? (form.parentId === null ? 'Add department' : 'Add subcategory') : 'Edit category' }}</h2>
        <p v-if="form.parentId !== null && activeRoot">Parent category: {{ activeRoot.name }}</p>
        <fieldset :disabled="busy">
          <label>Name<input ref="nameInput" v-model="form.name" required maxlength="100"></label>
          <label class="check"><input v-model="form.enabled" type="checkbox"> Enabled</label>
          <div class="actions editor-actions">
            <button>{{ busy ? 'Saving…' : 'Save category' }}</button>
            <button type="button" class="secondary" @click="form = null">Cancel</button>
          </div>
        </fieldset>
      </form>

      <section v-if="activeRoot" class="panel" aria-labelledby="active-department-heading">
        <div class="section-head">
          <h2 id="active-department-heading">{{ activeRoot.name }}</h2>
          <div class="actions">
            <button type="button" class="secondary" :disabled="busy" @click="openForm(null, activeRoot)">Edit department</button>
            <button type="button" class="secondary danger" :disabled="busy" @click="remove(activeRoot)">Delete department</button>
          </div>
        </div>
        <div class="section-head subcategory-heading">
          <h3>Subcategories</h3>
          <button type="button" :disabled="busy" @click="openForm(activeRoot.id)">Add subcategory</button>
        </div>
        <ul v-if="children.length" class="rows">
          <li v-for="child in children" :key="child.id">
            <div><strong>{{ child.name }}</strong><small>{{ child.enabled ? 'Enabled' : 'Disabled' }}</small></div>
            <div class="actions">
              <button type="button" class="secondary" :disabled="busy" :aria-label="`Edit ${child.name}`" @click="openForm(child.parentId, child)">Edit</button>
              <button type="button" class="secondary danger" :disabled="busy" :aria-label="`Delete ${child.name}`" @click="remove(child)">Delete</button>
              <RouterLink class="button" :aria-label="`New product in ${child.name}`"
                          :to="{ path: '/admin/products/new', query: { categoryId: child.id } }">New product</RouterLink>
            </div>
          </li>
        </ul>
        <p v-else>No subcategories in this department yet.</p>
      </section>
    </div>
  </div>
</template>

<style scoped>
.category-layout {
  display: grid;
  grid-template-columns: minmax(14rem, 1fr) minmax(0, 2.45fr);
  gap: 1rem;
  align-items: start;
}
.department-list {
  list-style: none;
  padding: 0;
  margin: 1rem 0 0;
  display: grid;
  gap: .25rem;
}
.department-list button {
  width: 100%;
  text-align: left;
  color: #192b24;
  background: transparent;
  overflow-wrap: anywhere;
}
.department-list button:hover { background: #f3f5f1; }
.department-list button[aria-pressed="true"] {
  background: #e4f1e9;
  border-color: #afccba;
  color: #214f3a;
}
.department-list small { display: block; }
.subcategory-heading { margin: 1.25rem 0 .65rem; }
.editor-actions { justify-content: start; }
@media (max-width: 42rem) {
  .category-layout { grid-template-columns: minmax(0, 1fr); gap: 0; }
}
</style>
