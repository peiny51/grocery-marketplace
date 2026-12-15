<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import QRCode from 'qrcode'
import { errorMessage, request } from '../../shared/api'
import { loadOrder, type ShopOrder } from './commerce'

type Provider = 'STRIPE_TEST' | 'WECHAT_SIMULATED'
type Outcome = 'SUCCESS' | 'FAILED' | 'CANCELLED'
type Attempt = { id: string; checkoutUrl: string | null; simulationUrl: string | null }
const props = defineProps<{ orderId: number; disabled: boolean }>()
const emit = defineEmits<{ updated: [ShopOrder]; busy: [boolean] }>()
const route = useRoute()
const busy = ref(false)
const stripeConfigured = ref(false)
const qr = ref('')
const wechat = ref('')
const error = ref('')
const note = ref('')
const controller = new AbortController()
let verificationTimer: number | undefined

/** Opens hosted Stripe checkout or creates the local WeChat QR and simulator controls. */
async function start(provider: Provider) {
  if (busy.value || props.disabled) return
  busy.value = true
  emit('busy', true)
  error.value = ''
  note.value = ''
  try {
    const attempt = await request<Attempt>(`/customer/orders/${props.orderId}/payments`, 'POST', { provider }, controller.signal)
    if (attempt.checkoutUrl) {
      window.location.assign(attempt.checkoutUrl)
    } else if (attempt.simulationUrl) {
      qr.value = await QRCode.toDataURL(attempt.simulationUrl, { width: 180, margin: 2 })
      wechat.value = attempt.id
    }
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  } finally {
    busy.value = false
    emit('busy', false)
  }
}

/** Applies a local simulator outcome and displays the server's durable order state. */
async function simulate(outcome: Outcome) {
  if (busy.value || props.disabled || !wechat.value) return
  busy.value = true
  emit('busy', true)
  error.value = ''
  try {
    const order = await request<ShopOrder>(
      `/customer/orders/${props.orderId}/payments/${wechat.value}/wechat`, 'POST', { outcome }, controller.signal)
    emit('updated', order)
    wechat.value = ''
    qr.value = ''
    if (order.summary.status === 'PENDING_PAYMENT') {
      note.value = outcome === 'FAILED' ? 'Test payment declined. The order is still unpaid.'
        : outcome === 'CANCELLED' ? 'Test payment cancelled. The order is still unpaid.'
          : 'The test payment could not be applied. Check the order status.'
    }
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  } finally {
    busy.value = false
    emit('busy', false)
  }
}

/** Reads order status after returning from Stripe and allows time for its verified webhook. */
async function checkStatus(remaining = 5) {
  try {
    const order = await loadOrder(String(props.orderId), controller.signal)
    if (controller.signal.aborted) return
    emit('updated', order)
    if (order.summary.status === 'PENDING_PAYMENT') {
      note.value = 'Waiting for the payment confirmation.'
      if (remaining > 0) {
        // The hosted return only starts polling. The webhook confirms the order independently.
        verificationTimer = window.setTimeout(() => void checkStatus(remaining - 1), 1_000)
      }
    }
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  }
}

// Read payment availability and interpret only the UI hints from a return URL.
onMounted(async () => {
  const attempt = route.query.wechat
  if (typeof attempt === 'string' && /^[a-f\d-]{36}$/i.test(attempt)) wechat.value = attempt
  if (route.query.payment === 'stripe') void checkStatus()
  if (route.query.payment === 'cancelled') note.value = 'Stripe checkout was cancelled. The order is still unpaid.'
  try {
    stripeConfigured.value = (await request<{ stripeTest: boolean }>('/customer/payments/options', 'GET', undefined, controller.signal)).stripeTest
  } catch {
    // The local simulator remains available if provider discovery fails.
  }
})

// Discard temporary fetches and polling when the order page changes.
onUnmounted(() => {
  controller.abort()
  window.clearTimeout(verificationTimer)
})
</script>

<template>
  <div class="test-payments">
    <p>Test payments. No funds are moved.</p>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-if="note" role="status">{{ note }}</p>
    <div class="actions test-payments-actions">
      <button type="button" :disabled="busy || disabled || !stripeConfigured" @click="start('STRIPE_TEST')">Stripe test card</button>
      <button type="button" class="secondary" :disabled="busy || disabled" @click="start('WECHAT_SIMULATED')">WeChat Pay simulation</button>
      <button v-if="route.query.payment === 'stripe'" class="secondary" type="button"
              :disabled="busy || disabled" @click="checkStatus(0)">Check payment status</button>
    </div>
    <small v-if="!stripeConfigured">Stripe test credentials are not configured.</small>
    <section v-if="wechat" class="payment-simulator" aria-label="WeChat Pay simulator">
      <h3>WeChat Pay simulator</h3>
      <img v-if="qr" :src="qr" alt="QR code for this local test order" width="180" height="180">
      <div class="actions test-payments-actions">
        <button type="button" :disabled="busy || disabled" @click="simulate('SUCCESS')">Simulate success</button>
        <button type="button" class="secondary" :disabled="busy || disabled" @click="simulate('FAILED')">Simulate decline</button>
        <button type="button" class="secondary" :disabled="busy || disabled" @click="simulate('CANCELLED')">Simulate cancellation</button>
      </div>
    </section>
  </div>
</template>

<style scoped>
.test-payments { margin-block-end: .9rem; }
.test-payments-actions { justify-content: flex-start; }
.payment-simulator { margin-block-start: 1rem; }
.payment-simulator img { display: block; margin-block: .5rem; }
</style>
