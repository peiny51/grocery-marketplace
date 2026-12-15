<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { canOpen, signOut, staffSession } from './features/admin/session'
import DemoRoleMenu from './features/admin/DemoRoleMenu.vue'
import { customerEmail, loadCustomerSession } from './features/customer/session'
import ShopDepartments from './features/storefront/ShopDepartments.vue'
import { useCartStore } from './features/commerce/cartStore'
import ShopSearchBox from './features/storefront/ShopSearchBox.vue'
import { blockedNavigation } from './shared/navigationFailure'

const route = useRoute()
const router = useRouter()
const sessionError = ref('')
const cart = useCartStore()

/** Rechecks the session before opening the route that was blocked. */
function retryNavigation() {
  if (blockedNavigation.value) void router.push(blockedNavigation.value)
}

/** Ends the session before leaving the administration area. */
async function logout() {
  sessionError.value = ''
  try {
    await signOut()
    await router.replace('/admin/login')
  } catch {
    sessionError.value = 'Could not sign out. Try again.'
  }
}
// Keep catalog management links within the administration pages.
const isAdmin = computed(() => Boolean(route.meta.staff) || route.path === '/admin' || route.path.startsWith('/admin/'))
const isCatalog = computed(() => route.path === '/' || route.path === '/search' || Boolean(route.meta.ranking)
  || route.path === '/flash-deals'
  || route.path.startsWith('/categories/') || route.path.startsWith('/products/'))

// Refresh customer navigation when entering the storefront from an admin page or a new tab.
watch(isAdmin, (admin, _, onCleanup) => {
  if (admin) return
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  void loadCustomerSession(controller.signal).catch(() => { /* Anonymous storefront access is allowed. */ })
}, { immediate: true })

// Refresh the shared cart count when the customer signs in or out.
watch([isAdmin, customerEmail], ([admin, email]) => {
  if (admin) return
  void cart.forCustomer(email).catch(() => { /* The cart page reports its own request errors. */ })
}, { immediate: true })
</script>

<template>
  <header class="market-header">
    <div class="shell header-content" :class="{ 'staff-header': isAdmin }">
      <RouterLink class="brand" :to="isAdmin ? '/admin' : '/'">
        Marketplace <small v-if="isAdmin">Staff</small>
      </RouterLink>
      <ShopSearchBox v-if="!isAdmin" />
      <nav v-if="isAdmin && route.path !== '/admin/login'" class="header-nav" aria-label="Administration">
        <template v-if="staffSession">
          <RouterLink v-if="canOpen(staffSession.role, 'CATALOG')" to="/admin/categories">Categories</RouterLink>
          <RouterLink v-if="canOpen(staffSession.role, 'CATALOG')" to="/admin/products">Products</RouterLink>
          <RouterLink v-if="canOpen(staffSession.role, 'CATALOG')" to="/admin/flash-deals">Flash Deals</RouterLink>
          <RouterLink v-if="canOpen(staffSession.role, 'ORDERS')" to="/admin/orders">Orders</RouterLink>
          <RouterLink v-if="staffSession.role === 'ADMIN'" to="/admin/delivery-slots">Delivery slots</RouterLink>
          <RouterLink v-if="staffSession.role === 'ADMIN'" to="/admin/staff">Staff</RouterLink>
          <RouterLink v-if="staffSession.role === 'DRIVER'" to="/admin/my-deliveries">My deliveries</RouterLink>
        </template>
        <button class="secondary" type="button" @click="logout">Sign out</button>
      </nav>
      <nav v-else-if="!isAdmin" class="header-nav shop-nav" aria-label="Shop">
        <RouterLink to="/rankings" :class="{ 'router-link-active': route.meta.ranking }">Rankings</RouterLink>
        <RouterLink to="/flash-deals">Flash Deals</RouterLink>
        <RouterLink :to="customerEmail ? '/account' : '/sign-in'">
          {{ customerEmail ? 'My account' : 'Sign in' }}
        </RouterLink>
        <RouterLink class="cart-link" to="/cart">Cart <span v-if="cart.count" class="cart-count">{{ cart.count }}</span></RouterLink>
      </nav>
      <DemoRoleMenu class="header-demo" />
    </div>
  </header>
  <ShopDepartments v-if="isCatalog" />
  <main class="shell">
    <p v-if="sessionError" class="error" role="alert">{{ sessionError }}</p>
    <div v-if="blockedNavigation" class="error">
      <p role="alert">Could not verify your session right now.</p>
      <button type="button" class="secondary" @click="retryNavigation">Retry</button>
    </div>
    <RouterView />
  </main>
</template>

<style lang="scss" scoped>
.market-header {
  background: #163b2b;
  color: #fffaf0;
}

.header-content {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto;
  align-items: center;
  gap: .75rem clamp(.75rem, 2vw, 1.5rem);
  padding-block: .85rem;

  &.staff-header { grid-template-columns: auto minmax(0, 1fr); }
}

.brand {
  color: inherit;
  font-size: 1.25rem;
  font-weight: 800;
  letter-spacing: -.025em;
  text-decoration: none;

  small {
    margin-inline-start: .3rem;
    color: #b4d2bd;
    font-size: .75rem;
    letter-spacing: 0;
  }
}

.header-nav {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: .15rem .3rem;

  a {
    display: inline-flex;
    align-items: center;
    gap: .35rem;
    min-height: 2.75rem;
    padding: .4rem .65rem;
    border-radius: .55rem;
    color: inherit;
    font-weight: 650;
    text-decoration: none;

    &:hover, &.router-link-active { background: #2d5943; }
  }

  .cart-link {
    margin-inline-start: .15rem;
    padding-inline: .85rem;
    border-radius: 999px;
    background: #fffaf0;
    color: #163b2b;

    &:hover, &.router-link-active { background: #e4efdf; }
  }
}

.cart-count {
  min-width: 1.35rem;
  padding-inline: .25rem;
  border-radius: 999px;
  background: #245e45;
  color: #fff;
  font-size: .75rem;
  text-align: center;
}

.header-demo { grid-column: 1 / -1; justify-self: end; }

@media (max-width: 55rem) {
  .header-content, .header-content.staff-header { grid-template-columns: minmax(0, 1fr); }
  .header-nav { justify-content: flex-start; }
  .header-demo { justify-self: start; }
}

@media (max-width: 30rem) {
  .shop-nav {
    gap: .15rem;

    a { padding-inline: .4rem; font-size: .875rem; }
    .cart-link { padding-inline: .65rem; }
  }
}
</style>
