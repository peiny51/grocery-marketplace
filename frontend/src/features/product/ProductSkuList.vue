<script setup lang="ts">
import { money } from '../../shared/money'
import type { ProductSku } from './product'
import { formatSpecifications } from './formatSpecifications'

defineProps<{ skus: ProductSku[] }>()
</script>

<template>
  <ul v-if="skus.length" class="sku-list" aria-label="Existing SKUs">
    <li v-for="sku in skus" :key="sku.id">
      <div>
        <strong>{{ sku.code }}</strong>
        <small v-if="Object.keys(sku.specifications).length">{{ formatSpecifications(sku.specifications) }}</small>
      </div>
      <div>
        <template v-if="sku.salePrice != null">
          <strong>{{ money(sku.salePrice) }}</strong> <del>{{ money(sku.price) }}</del>
        </template>
        <strong v-else>{{ money(sku.price) }}</strong>
        <small>{{ sku.availableStock }} in stock</small>
      </div>
    </li>
  </ul>
  <small v-else>No SKUs yet.</small>
</template>

<style scoped>
.sku-list { list-style: none; margin: .55rem 0 0; padding: 0; }
.sku-list > li { display: flex; justify-content: space-between; gap: .5rem; flex-wrap: wrap; padding: .35rem .65rem; border: 0; background: #f3f5f1; }
.sku-list > li + li { margin-top: .25rem; }
.sku-list small { display: block; color: #486356; }
</style>
