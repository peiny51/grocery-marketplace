<script setup lang="ts">
import { computed, ref } from 'vue'
import { useCartStore } from '../commerce/cartStore'
import { loadShopProduct, type ProductDetail, type ProductSku } from '../product/product'
import { formatSpecifications } from '../product/formatSpecifications'
import { money, moneyFromCents } from '../../shared/money'
import { apiUrl, errorMessage } from '../../shared/api'
import type { ShopCard } from './shopSearch'

const props = defineProps<{ product: ShopCard }>()
const cart = useCartStore()
const detail = ref<ProductDetail>()
const selectedId = ref<number>()
const choosing = ref(false)
const busy = ref(false)
const error = ref('')
const lines = computed(() => cart.cart.items.filter(line => line.productId === props.product.id))
const selected = computed(() => lines.value.find(line => line.skuId === selectedId.value)
  ?? (lines.value.length === 1 ? lines.value[0] : undefined))
const purchasable = computed(() => detail.value?.skus.filter(sku => sku.availableStock > 0) ?? [])
const soldOut = computed(() => detail.value ? !purchasable.value.length : !props.product.inStock)

// Both prices on the card refer to the same catalog variant.
const discount = computed(() => {
  const { priceInCents, regularPriceInCents } = props.product
  return regularPriceInCents > priceInCents
    ? Math.round((regularPriceInCents - priceInCents) * 100 / regularPriceInCents)
    : 0
})

/** Serializes interactions on the card and presents a failed cart action next to its controls. */
async function runCartAction(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await action()
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}

/** Loads current options before adding, and prompts for a pack when several are available. */
function quickAdd() {
  // Keep the lookup and any resulting addition together while the card is busy.
  return runCartAction(async () => {
    detail.value = await loadShopProduct(String(props.product.id))
    if (!purchasable.value.length) return
    const sku = purchasable.value.length === 1 ? purchasable.value[0]
      : purchasable.value.find(option => option.id === selectedId.value)
    if (sku) await addPack(sku)
    else choosing.value = true
  })
}

/** Adds one unit of the selected pack through the shared guest or account cart. */
async function addPack(sku: ProductSku) {
  if (!detail.value) return
  await cart.add(detail.value, sku)
  selectedId.value = sku.id
  choosing.value = false
}

/** Adds a manually selected pack using the same interaction guard as the quick-add button. */
function saveOption(sku: ProductSku) {
  return runCartAction(() => addPack(sku))
}

/** Decreases the active pack or removes its last unit from the cart. */
function decrease() {
  const line = selected.value
  if (!line) return
  return runCartAction(() => line.quantity === 1 ? cart.remove(line.skuId) : cart.setQuantity(line.skuId, line.quantity - 1))
}
</script>

<template>
  <article class="shop-card">
    <div class="card-media">
      <RouterLink class="shop-card-image" :to="`/products/${product.id}`" :aria-label="product.name">
        <img v-if="product.imageUrl" :src="apiUrl(product.imageUrl)" alt="" loading="lazy" />
      </RouterLink>
      <span v-if="discount" class="deal">{{ discount }}% off</span>
      <div v-if="selected || !soldOut" class="quantity-control" :aria-busy="busy">
        <button v-if="selected" type="button"
                :aria-label="`Decrease quantity for ${product.name}`" :disabled="busy" @click="decrease">−</button>
        <output v-if="selected" :aria-label="`Quantity for ${product.name}`">{{ selected.quantity }}</output>
        <button v-if="!soldOut" type="button"
                :aria-label="`Add ${product.name} to cart`" :disabled="busy" @click="quickAdd">+</button>
      </div>
      <small v-if="soldOut" class="sold-out">Sold out</small>
    </div>
    <div class="shop-card-body">
      <RouterLink class="product-name" :to="`/products/${product.id}`">{{ product.name }}</RouterLink>
      <div class="shop-card-price">
        <span :class="{ discounted: product.priceInCents < product.regularPriceInCents }">
          {{ moneyFromCents(product.priceInCents) }}
        </span>
        <del v-if="product.priceInCents < product.regularPriceInCents">{{ moneyFromCents(product.regularPriceInCents) }}</del>
      </div>
      <button v-if="purchasable.length > 1 && selected && !choosing" type="button" class="secondary other-packs"
              @click="choosing = true">Other packs</button>
      <div v-if="choosing" role="group" :aria-label="`Pack options for ${product.name}`" class="pack-options">
        <button v-for="sku in purchasable" :key="sku.id" type="button" class="secondary" :disabled="busy"
                @click="saveOption(sku)">{{ formatSpecifications(sku.specifications) || 'Standard' }} · {{ money(sku.salePrice ?? sku.price) }}</button>
        <button type="button" class="secondary" @click="choosing = false">Close options</button>
      </div>
      <p v-if="error" class="error card-error" role="alert">{{ error }}</p>
    </div>
  </article>
</template>

<style lang="scss" scoped>
.shop-card {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-width: 0;
  overflow: hidden;
  border: 1px solid #dce5dc;
  border-radius: 1rem;
  background: #fff;
  color: #192b24;
  box-shadow: 0 1px 3px rgb(20 52 36 / .07);

  &:focus-within, &:hover { border-color: #7d9d88; }
}
.card-media { position: relative; aspect-ratio: 1 / 1; background: #f5f7f2; }
.shop-card-image {
  display: grid;
  place-items: center;
  width: 100%;
  height: 100%;
  padding: .75rem .75rem 1.55rem;

  img { display: block; width: 100%; height: 100%; min-height: 0; object-fit: contain; }
  &:focus-visible { outline-offset: -3px; }
}
.deal, .sold-out {
  position: absolute; inset-block-start: .55rem; padding: .22rem .5rem;
  border-radius: 999px; font-size: .75rem; font-weight: 750; pointer-events: none;
}
.deal { inset-inline-start: .55rem; background: #f8e7dc; color: #87362d; }
.sold-out { inset-inline-end: .55rem; background: #fff; color: #43534a; }
.quantity-control {
  position: absolute; inset-inline-end: .5rem; inset-block-end: .45rem;
  display: inline-flex; align-items: center; background: var(--el-color-primary); color: #fff;
  border: 2px solid #fff; border-radius: 999px; box-shadow: 0 2px 6px rgb(25 43 36 / .22);

  button {
    display: grid; place-items: center; min-width: 2.75rem; min-height: 2.75rem;
    border: 0; border-radius: 999px; background: transparent; padding: 0;
    font-size: 1.4rem; line-height: 1; font-weight: 500;

    &:hover:not(:disabled) { background: #194832; }
    &:focus-visible { outline-offset: -3px; outline-color: white; }
  }

  output { min-width: 1.65rem; text-align: center; font-variant-numeric: tabular-nums; }
}
.shop-card-body { display: grid; align-content: start; gap: .45rem; padding: .75rem .8rem .9rem; }
.product-name { color: inherit; text-decoration: none; font-weight: 600; line-height: 1.3; overflow-wrap: anywhere; }
.product-name:hover, .product-name:focus-visible { text-decoration: underline; }
.shop-card-price { display: flex; flex-wrap: wrap; align-items: baseline; gap: .4rem; font-size: 1.1rem; font-weight: 750; font-variant-numeric: tabular-nums; }
.shop-card-price del { color: #53645a; font-size: .875rem; font-weight: 500; }
.discounted { color: #963a30; }
.other-packs { justify-self: start; }
.pack-options { display: grid; gap: .35rem; }
.card-error { margin: 0; font-size: .875rem; }
</style>
