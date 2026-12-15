<script setup lang="ts">
import { money } from '../../shared/money'
import { ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElButton, ElMessageBox, ElTable, ElTableColumn } from 'element-plus'
import { errorMessage } from '../../shared/api'
import { categoryPath, loadCategories } from '../category/categories'
import ProductSkuForm from './ProductSkuForm.vue'
import ProductImageForm from './ProductImageForm.vue'
import ProductSkuEditor from './ProductSkuEditor.vue'
import { formatSpecifications } from './formatSpecifications'
import { deleteDraft, deleteDraftSku, loadProduct, productStatusLabels, setProductArchived, setProductPublished, type ProductDetail, type ProductSku } from './product'

const props = defineProps<{ id: string }>()
const product = ref<ProductDetail>()
const error = ref('')
const breadcrumb = ref('')
const route = useRoute()
const router = useRouter()
const selectedSku = ref<ProductSku>()
const skuEditor = ref<'prices' | 'inventory'>('prices')
const updating = ref(false)

/** Applies a saved response only to the product still open on this page. */
function productSaved(updated: ProductDetail) {
  if (String(updated.id) === props.id) product.value = updated
}

/** Applies the updated SKU and closes its editor. */
function skuUpdated(updated: ProductDetail) {
  productSaved(updated)
  selectedSku.value = undefined
}

/** Changes the current publication state through the server's validation rules. */
async function changePublication(current: ProductDetail) {
  updating.value = true
  error.value = ''
  try {
    productSaved(await setProductPublished(current.id, current.status !== 'PUBLISHED'))
  } catch (cause) {
    if (String(current.id) === props.id) error.value = errorMessage(cause)
  } finally {
    updating.value = false
  }
}

/** Archives a draft after confirmation or restores an archived product to draft. */
async function changeArchive(current: ProductDetail, archived: boolean) {
  if (archived) {
    try {
      await ElMessageBox.confirm(`Archive "${current.name}"? You can restore it from the product list.`, 'Archive product', {
        confirmButtonText: 'Archive', type: 'warning',
      })
    } catch {
      return
    }
  }
  updating.value = true
  error.value = ''
  try {
    const updated = await setProductArchived(current.id, archived)
    if (String(updated.id) === props.id) {
      productSaved(updated)
      selectedSku.value = undefined
      showSkuForm.value = false
    }
  } catch (cause) {
    if (String(current.id) === props.id) error.value = errorMessage(cause)
  } finally {
    updating.value = false
  }
}

/** Confirms removal of one SKU while the product is a draft. */
async function removeSku(sku: ProductSku) {
  try {
    await ElMessageBox.confirm(`Remove SKU "${sku.code}" from this product?`, 'Remove SKU', {
      confirmButtonText: 'Remove', type: 'warning',
    })
  } catch {
    return
  }
  updating.value = true
  error.value = ''
  try {
    productSaved(await deleteDraftSku(sku.productId, sku.id))
  } catch (cause) {
    if (String(sku.productId) === props.id) error.value = errorMessage(cause)
  } finally {
    updating.value = false
  }
}

/** Looks up the typed variant represented by one Element Plus table row. */
function selectSku(id: number, action: 'prices' | 'inventory' | 'remove') {
  const sku = product.value?.skus.find(item => item.id === id)
  if (!sku) return
  if (action === 'remove') void removeSku(sku)
  else {
    skuEditor.value = action
    selectedSku.value = sku
  }
}

/** Requires an explicit confirmation before deleting a draft and returning to the list. */
async function removeDraft(current: ProductDetail) {
  try {
    await ElMessageBox.confirm(`Delete "${current.name}" and its SKUs?`, 'Delete draft', {
      confirmButtonText: 'Delete', type: 'warning',
    })
  } catch {
    return
  }
  updating.value = true
  error.value = ''
  try {
    await deleteDraft(current.id)
    if (String(current.id) === props.id) await router.push('/admin/products')
  } catch (cause) {
    if (String(current.id) === props.id) error.value = errorMessage(cause)
  } finally {
    updating.value = false
  }
}
const showSkuForm = ref(false)

/** Displays the updated SKU list after a successful append. */
function skuSaved(updated: ProductDetail) {
  if (String(updated.id) !== props.id) return
  product.value = updated
  showSkuForm.value = false
}

// Reload on route changes and discard results from an obsolete request.
watch(() => props.id, async (id, _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  product.value = undefined
  error.value = ''
  breadcrumb.value = ''
  selectedSku.value = undefined
  showSkuForm.value = route.query.addSku === '1'
  try {
    const result = await loadProduct(id, controller.signal)
    if (controller.signal.aborted) return
    product.value = result

    const categories = await loadCategories(controller.signal)
    if (controller.signal.aborted) return
    breadcrumb.value = categoryPath(result.categoryId, new Map(categories.map(item => [item.id, item])))
  } catch (cause) {
    if (!controller.signal.aborted) error.value = errorMessage(cause)
  }
}, { immediate: true })
</script>

<template>
  <p v-if="error" class="error" role="alert">{{ error }}</p>
  <p v-if="!product && !error" role="status">Loading product…</p>
  <template v-if="product">
    <div class="page-head">
      <div><p class="eyebrow">{{ productStatusLabels[product.status] }}</p><h1>{{ product.name }}</h1></div>
      <div class="product-actions">
        <ElButton v-if="product.status === 'ARCHIVED'" type="primary" :loading="updating"
                  @click="changeArchive(product, false)">Restore</ElButton>
        <template v-else>
          <RouterLink class="button secondary" :to="`/admin/products/${product.id}/edit`">
            {{ product.status === 'PUBLISHED' ? 'Edit product' : 'Edit draft' }}
          </RouterLink>
          <ElButton type="primary" :loading="updating" @click="changePublication(product)">
            {{ product.status === 'PUBLISHED' ? 'Unpublish' : 'Publish' }}
          </ElButton>
          <ElButton v-if="product.status === 'DRAFT'" :disabled="updating"
                    @click="changeArchive(product, true)">Archive</ElButton>
          <ElButton v-if="product.status === 'DRAFT'" type="danger" plain :disabled="updating" @click="removeDraft(product)">Delete draft</ElButton>
        </template>
      </div>
    </div>
    <section class="panel">
      <h2>Product details</h2>
      <dl>
        <dt>Description</dt>
        <dd class="product-description" :class="{ 'description-empty': !product.description }">
          {{ product.description || 'No description added.' }}
        </dd>
        <dt>Category</dt>
        <dd>{{ breadcrumb || `#${product.categoryId}` }}</dd>
        <template v-for="(value, key) in product.attributes" :key="key">
          <dt>{{ key }}</dt>
          <dd>{{ value }}</dd>
        </template>
      </dl>
    </section>
    <ProductImageForm :key="product.id" :product="product" @saved="productSaved" />
    <section class="panel">
      <div class="section-head">
        <h2>SKUs</h2>
        <button v-if="product.status !== 'ARCHIVED' && !showSkuForm" type="button" @click="showSkuForm = true">Add SKU</button>
      </div>
      <ElTable :data="product.skus" row-key="id" empty-text="No SKUs yet" aria-label="Existing SKUs">
        <ElTableColumn prop="code" label="SKU" min-width="135" />
        <ElTableColumn label="Specifications" min-width="150">
          <template #default="{ row }">{{ formatSpecifications(row.specifications) || '—' }}</template>
        </ElTableColumn>
        <ElTableColumn label="Regular price" width="115">
          <template #default="{ row }">{{ money(row.price) }}</template>
        </ElTableColumn>
        <ElTableColumn label="Sale price" width="105">
          <template #default="{ row }">{{ row.salePrice == null ? '—' : money(row.salePrice) }}</template>
        </ElTableColumn>
        <ElTableColumn prop="availableStock" label="Stock" width="80" />
        <ElTableColumn v-if="product.status !== 'ARCHIVED'" label="Actions" min-width="300">
          <template #default="{ row }">
            <ElButton link type="primary" :disabled="updating" @click="selectSku(row.id, 'prices')">Edit prices</ElButton>
            <ElButton link type="primary" :disabled="updating" @click="selectSku(row.id, 'inventory')">Adjust stock</ElButton>
            <RouterLink v-if="product?.status === 'PUBLISHED'"
                        :to="{ path: '/admin/flash-deals', query: { product: row.productId, sku: row.id } }">Create flash deal</RouterLink>
            <ElButton v-if="product.status === 'DRAFT'" link type="danger" :disabled="updating"
                      @click="selectSku(row.id, 'remove')">Remove</ElButton>
          </template>
        </ElTableColumn>
      </ElTable>
      <ProductSkuEditor v-if="selectedSku" :key="`${selectedSku.id}-${skuEditor}`" :sku="selectedSku" :mode="skuEditor"
                        @close="selectedSku = undefined" @saved="skuUpdated" />
      <ProductSkuForm v-if="product.status !== 'ARCHIVED' && showSkuForm" :key="product.id" :product-id="product.id"
                      @saved="skuSaved" @cancel="showSkuForm = false" />
    </section>
  </template>
</template>

<style scoped>
.product-actions { display: flex; flex-wrap: wrap; gap: .5rem; align-items: center; }
.product-actions .el-button { margin-left: 0; }
.product-description { white-space: pre-wrap; overflow-wrap: anywhere; }
.description-empty { color: #486356; }
</style>
