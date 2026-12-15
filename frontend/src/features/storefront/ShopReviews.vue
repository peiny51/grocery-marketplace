<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { errorMessage } from '../../shared/api'
import { loadReviews } from '../commerce/commerce'
import { liveStorefrontQuery } from './storefront'

const props = defineProps<{ id: string }>()
const { data: reviews, error } = useQuery({
  ...liveStorefrontQuery,
  queryKey: computed(() => ['shop-reviews', props.id] as const),
  // Leaving the product page aborts its in-flight review request.
  queryFn: ({ queryKey: [, id], signal }) => loadReviews(id, signal),
})
</script>

<template>
  <section class="panel product-reviews" aria-label="Customer reviews">
    <h2>Customer reviews</h2>
    <p v-if="error" role="alert">{{ errorMessage(error) }}</p>
    <p v-else-if="!reviews" role="status">Loading reviews…</p>
    <p v-else-if="!reviews.count">No reviews yet.</p>
    <template v-else>
      <p><strong>{{ reviews.average?.toFixed(1) }} / 5</strong> · {{ reviews.count }} {{ reviews.count === 1 ? 'review' : 'reviews' }}</p>
      <p v-if="reviews.count > reviews.reviews.length">Showing the latest {{ reviews.reviews.length }} reviews.</p>
      <ul class="rows">
        <li v-for="(review, index) in reviews.reviews" :key="index">
          <div>
            <strong>{{ review.rating }} / 5</strong>
            <small>Verified purchase · {{ new Date(review.createdAt).toLocaleDateString('en-CA') }}</small>
            <p class="review-text">{{ review.comment }}</p>
          </div>
        </li>
      </ul>
    </template>
  </section>
</template>

<style scoped>
.product-reviews { margin-block-start: 1rem; }
.review-text { white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
