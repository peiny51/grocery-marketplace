<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import ShopProductCard from './ShopProductCard.vue'
import type { ShopCard } from './shopSearch'
import { loadShopOffers, type ProductSku } from '../product/product'
import { apiUrl } from '../../shared/api'
import { liveStorefrontQuery } from './storefront'

const { data: offers, isError: offersUnavailable } = useQuery({
  ...liveStorefrontQuery,
  queryKey: ['shop-offers'],
  // Let the shared query cancel offers when the shopper leaves the home page.
  queryFn: ({ signal }) => loadShopOffers(signal),
})

const rail = ref<HTMLUListElement>()
const canScrollBack = ref(false)
const canScrollForward = ref(false)

/** Enables direction controls only when there are more cards in that direction. */
function updateRail() {
  const list = rail.value
  if (!list) return
  canScrollBack.value = list.scrollLeft > 1
  canScrollForward.value = list.scrollLeft + list.clientWidth < list.scrollWidth - 1
}

/** Advances the specials rail by one visible group of cards. */
function scrollSpecials(direction: -1 | 1) {
  const list = rail.value
  if (!list) return
  const motion = window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth'
  list.scrollBy({ left: list.clientWidth * direction, behavior: motion })
}

// Read the scroll range once the offers mount and update it on resize.
watch(rail, (list, _, onCleanup) => {
  if (!list) return
  updateRail()
  const observer = new ResizeObserver(updateRail)
  observer.observe(list)
  onCleanup(() => observer.disconnect())
}, { flush: 'post' })

/** Selects the lowest sale price and keeps both prices tied to the same in-stock SKU. */
function featuredSku(skus: ProductSku[]) {
  let featured: (ProductSku & { salePrice: number }) | undefined
  for (const sku of skus) {
    if (sku.availableStock > 0 && sku.salePrice !== null &&
        (!featured || sku.salePrice < featured.salePrice)) {
      featured = { ...sku, salePrice: sku.salePrice }
    }
  }
  return featured
}

// Prepare each card from the same SKU for the regular and discounted prices.
const specials = computed<ShopCard[]>(() => (offers.value ?? []).flatMap(product => {
  const sku = featuredSku(product.skus)
  return sku ? [{
    id: product.id, categoryId: product.categoryId, name: product.name, imageUrl: product.imageUrl,
    priceInCents: Math.round(sku.salePrice * 100), regularPriceInCents: Math.round(sku.price * 100), inStock: true,
  }] : []
}))

</script>

<template>
  <section class="shop-banner" aria-labelledby="shop-title">
    <div class="hero-copy">
      <h1 id="shop-title">Shop groceries</h1>
      <div class="hero-actions">
        <RouterLink class="button" to="/search">Shop all products</RouterLink>
        <a v-if="specials.length" class="button secondary" href="#specials">See specials</a>
      </div>
    </div>
    <img v-if="specials[0]?.imageUrl" :src="apiUrl(specials[0].imageUrl)" alt="" class="hero-image" />
  </section>

  <p v-if="offersUnavailable" role="status">Specials are unavailable right now.</p>
  <section v-else-if="specials.length" id="specials" class="home-specials" aria-labelledby="specials-title">
    <div class="specials-heading">
      <h2 id="specials-title">Specials</h2>
      <div v-if="canScrollBack || canScrollForward" class="rail-controls" aria-label="Browse specials">
        <button type="button" class="secondary" aria-controls="specials-rail" aria-label="Previous specials"
                :disabled="!canScrollBack" @click="scrollSpecials(-1)">←</button>
        <button type="button" class="secondary" aria-controls="specials-rail" aria-label="Next specials"
                :disabled="!canScrollForward" @click="scrollSpecials(1)">→</button>
      </div>
    </div>
    <ul id="specials-rail" ref="rail" class="specials-rail" @scroll.passive="updateRail">
      <li v-for="product in specials" :key="product.id"><ShopProductCard :product="product" /></li>
    </ul>
  </section>

</template>


<style lang="scss" scoped>
.shop-banner {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  align-items: center;
  gap: clamp(1.25rem, 5vw, 4rem);
  padding: clamp(1.25rem, 5vw, 3.5rem);
  border-radius: 1.25rem;
  background: radial-gradient(ellipse at 100% 110%, #3d7958, transparent 65%), #163b2b;
  color: #fffaf0;

  h1 {
    max-width: 14ch;
    margin-bottom: clamp(.9rem, 3vw, 1.5rem);
    font-size: clamp(2rem, 5vw, 4rem);
    line-height: 1.04;
    letter-spacing: -.035em;
    text-wrap: balance;
  }

  .hero-image {
    display: none;
    width: 100%;
    aspect-ratio: 4 / 3;
    object-fit: cover;
    border-radius: .9rem;
    background: #e7ede4;
  }

  @media (min-width: 36rem) {
    &:has(.hero-image) {
      grid-template-columns: minmax(0, 1fr) minmax(0, .85fr);
    }

    .hero-image {
      display: block;
    }
  }
}

.hero-copy { min-width: 0; }

.hero-actions {
  display: flex;
  flex-wrap: wrap;
  gap: .65rem;

  .button {
    display: inline-flex;
    align-items: center;
    border-radius: 999px;
    background: #fffaf0;
    color: #163b2b;

    &:hover { background: #eaeedb; }
    &:focus-visible { outline-color: #fffaf0; }
  }

  .secondary {
    border-color: #a5c1ae;
    background: transparent;
    color: #fffaf0;

    &:hover { background: #315d46; }
  }
}

.home-specials {
  margin-top: clamp(1.25rem, 4vw, 2.5rem);
  padding: clamp(.75rem, 3vw, 1.5rem);
  scroll-margin-top: 1rem;
  border: 1px solid #dce7dd;
  border-radius: 1.25rem;
  background: #edf4ed;
}

.specials-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: .75rem;
  margin-bottom: .75rem;

  h2 { margin: 0; font-size: clamp(1.4rem, 3vw, 1.75rem); }
}

.rail-controls {
  display: flex;
  gap: .4rem;

  button {
    width: 2.75rem;
    padding-inline: 0;
    border-radius: 50%;
    background: #fff;

    &:hover:not(:disabled) { background: #dcebdd; }
  }
}

.specials-rail {
  --rail-gap: clamp(.55rem, 1.6vw, 1rem);
  display: grid;
  grid-auto-flow: column;
  grid-auto-columns: calc((100% - 3 * var(--rail-gap)) / 4);
  gap: var(--rail-gap);
  margin: 0;
  padding: 0 0 .5rem;
  overflow-x: auto;
  list-style: none;
  scroll-snap-type: x mandatory;

  li { min-width: 0; scroll-snap-align: start; }

  @media (max-width: 50rem) {
    grid-auto-columns: calc((100% - 2 * var(--rail-gap)) / 3);
  }

  @media (max-width: 37rem) {
    grid-auto-columns: calc((100% - var(--rail-gap)) / 2);
  }

  @media (max-width: 20rem) {
    grid-auto-columns: 70%;
  }
}
</style>
