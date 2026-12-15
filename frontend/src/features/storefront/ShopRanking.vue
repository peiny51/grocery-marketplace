<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { errorMessage, request } from '../../shared/api'
import type { ProductListPage } from '../product/product'
import ShopProductCard from './ShopProductCard.vue'
import type { ShopCard } from './shopSearch'
import { liveStorefrontQuery } from './storefront'

type RankedProduct = { product: ProductListPage['items'][number] }
const props = defineProps<{
  title: string
  endpoint: 'best-sellers' | 'trending'
  description: string
  emptyMessage: string
  rankingLabel: string
}>()

/** Uses the cheapest purchasable SKU for both prices on the card, with a sold-out fallback. */
function toCard({ product }: RankedProduct): ShopCard[] {
  const inStock = product.skus.filter(sku => sku.availableStock > 0)
  const candidates = inStock.length ? inStock : product.skus
  // Compare effective prices on a copy to preserve the SKU order used elsewhere.
  const sku = [...candidates].sort((first, second) =>
    (first.salePrice ?? first.price) - (second.salePrice ?? second.price))[0]
  if (!sku) return []
  return [{
    id: product.id, categoryId: product.categoryId, name: product.name, imageUrl: product.imageUrl,
    priceInCents: Math.round((sku.salePrice ?? sku.price) * 100),
    regularPriceInCents: Math.round(sku.price * 100), inStock: inStock.length > 0,
  }]
}

const { data: cards, error, isFetching, refetch } = useQuery({
  ...liveStorefrontQuery,
  queryKey: computed(() => ['shop-ranking', props.endpoint] as const),
  // Use the query key so an older fetch always uses its original endpoint.
  queryFn: ({ queryKey: [, endpoint], signal }) => request<RankedProduct[]>(`/products/${endpoint}`, 'GET', undefined, signal),
  select: ranking => ranking.flatMap(toCard),
})
</script>

<template>
  <nav class="ranking-nav" aria-label="Rankings">
    <RouterLink to="/rankings">Trending</RouterLink>
    <RouterLink to="/best-sellers">Best Sellers</RouterLink>
  </nav>
  <h1>{{ title }}</h1>
  <p>{{ description }}</p>
  <p v-if="isFetching" role="status">Loading products…</p>
  <div v-else-if="error" class="error" role="alert">
    {{ errorMessage(error) }}
    <button class="secondary" type="button" @click="refetch()">Retry</button>
  </div>
  <p v-else-if="!cards?.length">{{ emptyMessage }}</p>
  <ol v-else class="catalog-grid" :aria-label="rankingLabel" role="list">
    <li v-for="(product, index) in cards" :key="product.id">
      <span class="rank">#{{ index + 1 }}</span>
      <ShopProductCard :product="product" />
    </li>
  </ol>
</template>

<style scoped>
.ranking-nav { display: flex; flex-wrap: wrap; gap: .5rem; margin-bottom: 1rem; }
.ranking-nav a { background: #f0f5f0; color: #245239; padding: .45rem .7rem; border-radius: .4rem; text-decoration: none; }
.ranking-nav a.router-link-exact-active { background: #356750; color: #fff; }
.catalog-grid li { display: flex; flex-direction: column; }
.catalog-grid :deep(.shop-card) { flex: 1; height: auto; }
.rank { display: block; margin-bottom: .25rem; font-weight: 650; }
</style>
