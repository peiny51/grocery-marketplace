<script setup lang="ts">
defineProps<{ current: 'cart' | 'checkout' | 'payment' }>()
</script>

<template>
  <nav aria-label="Checkout steps" class="checkout-steps">
    <ol>
      <li :aria-current="current === 'cart' ? 'step' : undefined">Cart</li>
      <li :aria-current="current === 'checkout' ? 'step' : undefined">Checkout</li>
      <li :aria-current="current === 'payment' ? 'step' : undefined">Payment</li>
    </ol>
  </nav>
</template>

<style scoped>
.checkout-steps ol { display: flex; flex-wrap: wrap; gap: .75rem 1.7rem; margin: 0 0 1rem; padding: .6rem .9rem .6rem 2.15rem; background: #edf4ec; border-radius: .65rem; }
.checkout-steps [aria-current] { font-weight: 750; color: #184c36; }
</style>
