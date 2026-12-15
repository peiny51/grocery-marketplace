<script setup lang="ts">
import { ref } from 'vue'
import { ElButton, ElUpload, type UploadRequestOptions } from 'element-plus'
import { apiUrl, errorMessage } from '../../shared/api'
import { uploadProductImage, type ProductDetail } from './product'

const props = defineProps<{ product: ProductDetail }>()
const emit = defineEmits<{ saved: [ProductDetail] }>()
const busy = ref(false)
const error = ref('')

/** Routes Element Plus uploads through the authenticated API client. */
async function upload({ file }: UploadRequestOptions) {
  busy.value = true
  error.value = ''
  try {
    const updated = await uploadProductImage(props.product.id, file)
    emit('saved', updated)
  } catch (cause) {
    error.value = errorMessage(cause)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section class="panel">
    <h2>Main image</h2>
    <img v-if="product.imageUrl" class="product-main-image" :src="apiUrl('/admin' + product.imageUrl)" :alt="product.name" />
    <p v-else>No main image uploaded.</p>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <ElUpload v-if="product.status !== 'ARCHIVED'" :http-request="upload" accept="image/jpeg,image/png" :show-file-list="false" :disabled="busy">
      <ElButton :loading="busy">{{ product.imageUrl ? 'Replace image' : 'Upload image' }}</ElButton>
      <template #tip><small>JPEG or PNG, up to 10 MB.</small></template>
    </ElUpload>
  </section>
</template>
<style scoped>
.product-main-image { display: block; width: min(100%, 16rem); aspect-ratio: 1; object-fit: contain; margin-bottom: .75rem; }
</style>
