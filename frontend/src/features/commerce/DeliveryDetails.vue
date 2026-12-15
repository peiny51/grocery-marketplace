<script setup lang="ts">
import { deliveryWindow, type DeliverySnapshot } from './commerce'
import { money } from '../../shared/money'
defineProps<{ delivery: DeliverySnapshot }>()
</script>

<template>
  <section aria-label="Delivery details" class="delivery-details">
    <h3>Delivery details</h3>
    <address>
      {{ delivery.recipient }} · {{ delivery.phone }}<br />
      {{ delivery.lineOne }}<template v-if="delivery.lineTwo">, {{ delivery.lineTwo }}</template><br />
      {{ delivery.city }}, {{ delivery.province }} {{ delivery.postalCode }}
    </address>
    <p>{{ deliveryWindow(delivery, delivery.timeZone) }} (store time)</p>
    <p>Delivery fee <strong>{{ money(delivery.fee) }}</strong></p>
  </section>
</template>

<style scoped>
.delivery-details { border-block: 1px solid #dce4dc; padding-block: .75rem; }
.delivery-details address { font-style: normal; }
.delivery-details h3 { margin-block-start: 0; }
</style>
