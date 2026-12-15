<script setup lang="ts">
import { failureLabels, storeDateTime, type DeliveryFailure } from './commerce'

defineProps<{ failure: DeliveryFailure; timeZone: string }>()
</script>

<template>
  <section aria-label="Delivery failure report" class="failure-report">
    <h3>Delivery failure report</h3>
    <dl>
      <dt>Reason</dt><dd>{{ failureLabels[failure.reason] }}</dd>
      <dt>Reported at</dt><dd>{{ storeDateTime(failure.failedAt, timeZone) }}</dd>
      <template v-if="failure.note"><dt>Internal note</dt><dd class="report-note">{{ failure.note }}</dd></template>
      <template v-if="failure.returnedAt"><dt>Returned at</dt><dd>{{ storeDateTime(failure.returnedAt, timeZone) }}</dd></template>
    </dl>
  </section>
</template>

<style scoped>
.failure-report { border-block: 1px solid #dce4dc; margin-block: .75rem; padding-block: .65rem; }
.failure-report dt { font-weight: 650; }
.failure-report dd { margin: 0 0 .45rem; }
.report-note { white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
