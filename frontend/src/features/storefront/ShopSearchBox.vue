<script setup lang="ts">
import { moneyFromCents } from '../../shared/money'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ClickOutside as vClickOutside } from 'element-plus'
import { apiUrl } from '../../shared/api'
import { suggestShop, type ShopCard } from './shopSearch'

const historyKey = 'marketplace.recent-searches'
const route = useRoute()
const router = useRouter()
const query = ref('')
const open = ref(false)
const searchInput = ref<HTMLInputElement>()
const panel = ref<HTMLElement>()
const previews = ref<ShopCard[]>([])
const history = ref(readHistory())
const loading = ref(false)
const failed = ref(false)
const term = computed(() => query.value.trim())
const panelVisible = computed(() => open.value && (term.value.length > 0 || history.value.length > 0))

/** Loads browser-local searches and ignores invalid or unavailable storage. */
function readHistory(): string[] {
  try {
    const saved: unknown = JSON.parse(localStorage.getItem(historyKey) ?? '[]')
    if (!Array.isArray(saved)) return []
    return saved.filter((value): value is string => typeof value === 'string' && value.trim().length > 0 && value.length <= 150)
      .slice(0, 10)
  } catch {
    return []
  }
}

/** Updates the current history and persists it when browser storage is available. */
function saveHistory(terms: string[]) {
  history.value = terms
  try {
    if (terms.length) localStorage.setItem(historyKey, JSON.stringify(terms))
    else localStorage.removeItem(historyKey)
  } catch {
    // Searching remains available in browsers with local storage disabled.
  }
}

/** Records a submitted term, updating recency without adding duplicates. */
function remember(value: string) {
  const key = value.toLowerCase()
  saveHistory([value, ...history.value.filter(previous => previous.toLowerCase() !== key)].slice(0, 10))
}

/** Closes the popup while keeping the term available for editing. */
function close() {
  open.value = false
}

/** Closes the popup on Escape and returns focus to the search field. */
function dismiss() {
  searchInput.value?.focus()
  close()
}

/** Searches the catalog with the submitted text or a selected history term. */
function submit(value = term.value) {
  if (value) remember(value)
  close()
  void router.push({ path: '/search', query: value ? { q: value } : {} })
}

/** Opens the chosen product and records the query that led to it. */
function selectProduct(product: ShopCard) {
  if (term.value) remember(term.value)
  close()
  void router.push(`/products/${product.id}`)
}

/** Clears the text and reveals recent searches without deleting them. */
function clearQuery() {
  query.value = ''
  searchInput.value?.focus()
  open.value = true
}

/** Removes one search from local history and returns focus to the search field. */
function removeHistory(value: string) {
  saveHistory(history.value.filter(previous => previous !== value))
  searchInput.value?.focus()
}

/** Removes all stored searches. */
function clearHistory() {
  saveHistory([])
  searchInput.value?.focus()
}

/** Lets a keyboard user enter the preview panel from the search input. */
function focusFirstResult() {
  panel.value?.querySelector<HTMLButtonElement>('button')?.focus()
}

// Preserve a submitted term when visiting a shared search URL and close obsolete previews.
watch(() => route.fullPath, () => {
  query.value = typeof route.query.q === 'string' ? route.query.q.slice(0, 150) : ''
  close()
}, { immediate: true })

// Cancel older requests and debounce while the shopper is entering a word.
watch([open, term], ([visible, keyword], _, onCleanup) => {
  previews.value = []
  failed.value = false
  loading.value = visible && keyword.length > 0
  if (!visible || !keyword) return

  const controller = new AbortController()
  const timer = window.setTimeout(async () => {
    try {
      const products = await suggestShop(keyword, controller.signal)
      if (!controller.signal.aborted) previews.value = products
    } catch {
      if (!controller.signal.aborted) failed.value = true
    } finally {
      if (!controller.signal.aborted) loading.value = false
    }
  }, 220)
  onCleanup(() => {
    window.clearTimeout(timer)
    controller.abort()
  })
})
</script>

<template>
  <form v-click-outside="close" class="global-shop-search" role="search"
        @submit.prevent="submit()" @keydown.esc.stop.prevent="dismiss">
    <div class="search-input">
      <input ref="searchInput" v-model="query" type="search" aria-label="Search groceries"
             aria-controls="shop-search-panel" :aria-expanded="panelVisible"
             placeholder="Search groceries" autocomplete="off" maxlength="150"
             @focus="open = true" @click="open = true" @input="open = true"
             @keydown.down.prevent="focusFirstResult" />
      <button v-if="query" type="button" class="clear-query" aria-label="Clear search" @click="clearQuery">×</button>
    </div>
    <button type="submit" class="submit-search">Search</button>

    <section v-if="panelVisible" id="shop-search-panel" ref="panel" class="search-panel"
             :aria-label="term ? 'Product suggestions' : 'Recent searches'">
      <template v-if="term">
        <p v-if="loading" class="search-message" role="status">Searching…</p>
        <p v-else-if="failed" class="search-message" role="status">Suggestions are temporarily unavailable.</p>
        <p v-else-if="!previews.length" class="search-message" role="status">No matching products.</p>
        <ul v-else class="preview-list">
          <li v-for="product in previews" :key="product.id">
            <button type="button" class="preview" @click="selectProduct(product)">
              <span class="preview-image">
                <img v-if="product.imageUrl" :src="apiUrl(product.imageUrl)" alt="" />
              </span>
              <span class="preview-name">{{ product.name }}</span>
              <span class="preview-price">{{ moneyFromCents(product.priceInCents) }}</span>
            </button>
          </li>
        </ul>
        <button type="button" class="text-action all-results" @click="submit()">View all results</button>
      </template>
      <template v-else>
        <div class="history-heading">
          <h2>Recent searches</h2>
          <button type="button" class="text-action" @click="clearHistory">Clear all</button>
        </div>
        <ul class="history-list">
          <li v-for="value in history" :key="value">
            <button type="button" class="history-term" @click="submit(value)">{{ value }}</button>
            <button type="button" class="remove-history" :aria-label="`Remove search for ${value}`"
                    @click="removeHistory(value)">×</button>
          </li>
        </ul>
      </template>
    </section>
  </form>
</template>

<style scoped>
.global-shop-search { position: relative; min-width: 0; display: flex; gap: .4rem; }
.search-input { position: relative; flex: 1; min-width: 0; }
.search-input input { color: #192b24; padding-right: 2.75rem; }
.search-input input::-webkit-search-cancel-button { appearance: none; }
.clear-query { position: absolute; right: .25rem; top: 0; background: none; color: #35473c; padding-inline: .65rem; }
.submit-search { background: #f2e8cc; color: #2c351f; }
.search-panel {
  position: absolute; inset: calc(100% + .35rem) 0 auto; z-index: 20;
  max-height: min(28rem, 58vh); overflow: auto;
  border: 1px solid #d6e0d8; border-radius: .8rem; background: white; color: #192b24;
  box-shadow: 0 .5rem 1.4rem #142a2130; padding: .55rem;
}
.preview-list, .history-list { list-style: none; margin: 0; padding: 0; }
.preview { width: 100%; display: grid; grid-template-columns: 3rem minmax(0, 1fr) auto; gap: .65rem;
  align-items: center; padding: .5rem; text-align: left; background: white; color: #192b24; }
.preview:hover, .history-term:hover, .remove-history:hover { background: #edf4ee; }
.preview-image { display: grid; place-items: center; height: 2.75rem; }
.preview-image img { display: block; width: 100%; height: 2.75rem; object-fit: contain; }
.preview-name { overflow-wrap: anywhere; }
.preview-price { color: #8b3430; font-variant-numeric: tabular-nums; }
.history-heading { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; }
.history-heading h2 { margin: 0 .4rem; font-size: 1rem; }
.history-list { display: flex; flex-wrap: wrap; gap: .45rem; padding: .15rem .4rem .4rem; }
.history-list li { display: flex; align-items: stretch; max-width: 100%; border: 1px solid #d6e0d8; border-radius: 1rem; }
.history-term, .remove-history, .text-action { min-height: 2rem; background: none; color: #245e45; padding: .28rem .55rem; }
.history-term { overflow-wrap: anywhere; min-width: 0; text-align: left; }
.remove-history { flex: none; }
.text-action:hover { text-decoration: underline; }
.all-results { display: block; margin-inline-start: auto; }
.search-message { margin: .3rem .5rem; }
</style>
