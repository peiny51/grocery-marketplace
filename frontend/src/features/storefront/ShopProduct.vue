<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useCartStore } from '../commerce/cartStore'
import { money } from '../../shared/money'
import ShopReviews from './ShopReviews.vue'
import { apiUrl, errorMessage } from '../../shared/api'
import { formatSpecifications } from '../product/formatSpecifications'
import { loadShopProduct, type ProductDetail } from '../product/product'
import { recordProductView } from './productViews'

const props = defineProps<{ id: string }>()
const product = ref<ProductDetail>()
const error = ref('')

const cart = useCartStore()
const selectedId = ref<number>()
const quantity = ref(1)
const message = ref('')
const adding = ref(false)
const selected = computed(() => product.value?.skus.find(sku => sku.id === selectedId.value))

/** Adds the selected pack to either the guest or signed-in cart. */
async function addToCart() {
  const sku = selected.value
  if (!sku || !product.value || adding.value) return
  adding.value = true
  error.value = ''
  message.value = ''
  try {
    await cart.add(product.value, sku, quantity.value)
    if (sku.productId === Number(props.id)) message.value = 'Added to cart.'
  } catch (cause) {
    if (sku.productId === Number(props.id)) error.value = errorMessage(cause)
  } finally {
    adding.value = false
  }
}

// Fetch the latest customer-visible detail and cancel when navigating away.
watch(() => props.id, async (id, _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  error.value = ''
  product.value = undefined
  message.value = ''
  selectedId.value = undefined
  quantity.value = 1
  try {
    const result = await loadShopProduct(id, controller.signal)
    if (!controller.signal.aborted) {
      product.value = result
      selectedId.value = (result.skus.find(sku => sku.availableStock > 0) ?? result.skus[0])?.id
      void recordProductView(result.id)
    }
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  }
}, { immediate: true })
</script>

<template>
  <p v-if="error" class="error" role="alert">{{ error }}</p>
  <p v-if="!product && !error" role="status">Loading product…</p>
  <article v-if="product" class="panel">
    <RouterLink :to="`/categories/${product.categoryId}`">Back to category</RouterLink>
    <h1>{{ product.name }}</h1>
    <img v-if="product.imageUrl" :src="apiUrl(product.imageUrl)" :alt="product.name" />
    <p class="description">{{ product.description }}</p>
    <form v-if="selected" class="buy-form" @submit.prevent="addToCart">
      <label>Pack option
        <select v-model="selectedId" @change="quantity = 1">
          <option v-for="sku in product.skus" :key="sku.id" :value="sku.id">
            {{ formatSpecifications(sku.specifications) || 'Standard' }} · {{ money(sku.salePrice ?? sku.price) }}{{ sku.availableStock > 0 ? '' : ' · Sold out' }}
          </option>
        </select>
      </label>
      <p>
        <strong>{{ money(selected.salePrice ?? selected.price) }}</strong>
        <del v-if="selected.salePrice !== null"> {{ money(selected.price) }}</del>
        · {{ selected.availableStock > 0 ? 'In stock' : 'Sold out' }}
      </p>
      <label>Quantity<input v-model.number="quantity" type="number" min="1" :max="Math.min(99, selected.availableStock)"
                            :disabled="!selected.availableStock" required /></label>
      <button type="submit" :disabled="adding || !selected.availableStock">{{ adding ? 'Adding…' : 'Add to cart' }}</button>
      <p v-if="message" role="status">{{ message }} <RouterLink to="/cart">View cart</RouterLink></p>
    </form>
  </article>
  <ShopReviews v-if="product" :id="id" />
</template>
<style scoped>
img { width: min(100%, 20rem); aspect-ratio: 1; object-fit: contain; }
.buy-form { max-width: 24rem; }
.description { white-space: pre-wrap; }
</style>
