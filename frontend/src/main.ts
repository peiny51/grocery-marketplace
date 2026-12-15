import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { VueQueryPlugin } from '@tanstack/vue-query'
import { createRouter, createWebHistory } from 'vue-router'
import App from './App.vue'
import './element-theme.scss'
import './style.css'
import { canOpen, loadAdminSession, staffHome, type StaffRole } from './features/admin/session'
import { loadCustomerSession } from './features/customer/session'
import { ApiError } from './shared/api'
import { blockedNavigation } from './shared/navigationFailure'

const router = createRouter({
  history: createWebHistory(),
  // Scroll to the department list for the storefront navigation link.
  scrollBehavior(to, _from, savedPosition) {
    return savedPosition ?? (to.hash ? { el: to.hash } : { top: 0 })
  },
  routes: [
    { path: '/', component: () => import('./features/storefront/ShopHome.vue') },
    {
      path: '/best-sellers', component: () => import('./features/storefront/ShopRanking.vue'),
      meta: { ranking: true },
      props: { title: 'Best Sellers', endpoint: 'best-sellers', description: 'Our most purchased products over the last 7 days.',
        emptyMessage: 'There are no best sellers yet.', rankingLabel: 'Best seller ranking' },
    },
    {
      path: '/rankings', alias: '/trending', component: () => import('./features/storefront/ShopRanking.vue'),
      meta: { ranking: true },
      props: { title: 'Trending', endpoint: 'trending', description: 'The most-viewed products today.',
        emptyMessage: 'There are no trending products yet.', rankingLabel: 'Trending products ranking' },
    },
    { path: '/search', component: () => import('./features/storefront/ShopSearch.vue') },
    { path: '/flash-deals', component: () => import('./features/flash/ShopFlashDeals.vue') },
    { path: '/categories/:id', component: () => import('./features/storefront/ShopCategory.vue'), props: true },
    { path: '/products/:id', component: () => import('./features/storefront/ShopProduct.vue'), props: true },
    { path: '/sign-in', component: () => import('./features/customer/CustomerAuth.vue'), props: { register: false } },
    { path: '/register', component: () => import('./features/customer/CustomerAuth.vue'), props: { register: true } },
    { path: '/account', component: () => import('./features/customer/CustomerAccount.vue'), meta: { customer: true } },
    { path: '/account/addresses', component: () => import('./features/customer/CustomerAddresses.vue'), meta: { customer: true } },
    { path: '/cart', component: () => import('./features/commerce/ShopCart.vue') },
    { path: '/checkout', component: () => import('./features/commerce/ShopCheckout.vue'), meta: { customer: true } },
    { path: '/account/orders', component: () => import('./features/commerce/ShopOrderHistory.vue'), meta: { customer: true } },
    { path: '/account/orders/:id', component: () => import('./features/commerce/ShopOrder.vue'), props: true, meta: { customer: true } },
    { path: '/admin', component: () => import('./features/admin/AdminOverview.vue') },
    { path: '/test', component: () => import('./features/admin/CheckoutTest.vue'), meta: { staff: 'ADMIN' } },
    { path: '/admin/overview', component: () => import('./features/admin/AdminOverview.vue'), meta: { staff: 'ADMIN' } },
    { path: '/admin/forbidden', component: () => import('./features/admin/AdminForbidden.vue') },
    { path: '/admin/delivery-slots', component: () => import('./features/commerce/AdminDeliverySlots.vue'), meta: { staff: 'ADMIN' } },
    { path: '/admin/staff', component: () => import('./features/admin/StaffPage.vue'), meta: { staff: 'ADMIN' } },
    { path: '/admin/my-deliveries', component: () => import('./features/commerce/DriverDeliveryList.vue'), meta: { staff: 'DRIVER' } },
    { path: '/admin/my-deliveries/:id', component: () => import('./features/commerce/DriverDeliveryDetail.vue'), props: true, meta: { staff: 'DRIVER' } },
    { path: '/admin/login', component: () => import('./features/admin/AdminLogin.vue') },
    { path: '/admin/orders', component: () => import('./features/commerce/AdminOrderList.vue'), meta: { staff: 'ORDERS' } },
    { path: '/admin/orders/:id', component: () => import('./features/commerce/AdminOrderDetail.vue'), props: true, meta: { staff: 'ORDERS' } },
    { path: '/admin/categories', component: () => import('./features/category/CategoryPage.vue'), meta: { staff: 'CATALOG' } },
    { path: '/admin/flash-deals', component: () => import('./features/flash/AdminFlashDeals.vue'), meta: { staff: 'CATALOG' } },
    { path: '/admin/products', component: () => import('./features/product/ProductList.vue'), meta: { staff: 'CATALOG' } },
    { path: '/admin/products/new', component: () => import('./features/product/ProductCreate.vue'), meta: { staff: 'CATALOG' } },
    { path: '/admin/products/:id/edit', component: () => import('./features/product/ProductEdit.vue'), props: true, meta: { staff: 'CATALOG' } },
    { path: '/admin/products/:id', component: () => import('./features/product/ProductDetail.vue'), props: true, meta: { staff: 'CATALOG' } },
  ],
})

let latestNavigation = 0

// Check the role-specific server session before loading a protected view.
router.beforeEach(async to => {
  const navigation = ++latestNavigation
  blockedNavigation.value = ''
  if (to.meta.customer) {
    try {
      await loadCustomerSession()
      return true
    } catch (error) {
      if (navigation !== latestNavigation) return false
      if (error instanceof ApiError && error.status === 401) {
        return { path: '/sign-in', query: { next: to.path === '/checkout' ? to.fullPath : to.path } }
      }
      blockedNavigation.value = to.fullPath
      return false
    }
  }
  if ((!to.meta.staff && to.path !== '/admin' && !to.path.startsWith('/admin/')) || to.path === '/admin/login') return true
  try {
    const staff = await loadAdminSession()
    if (to.path === '/admin') return staffHome(staff.role)
    return canOpen(staff.role, to.meta.staff as StaffRole | undefined) ? true : '/admin/forbidden'
  } catch (error) {
    if (navigation !== latestNavigation) return false
    if (error instanceof ApiError && error.status === 401) {
      return { path: '/admin/login', query: { next: to.fullPath } }
    }
    blockedNavigation.value = to.fullPath
    return false
  }
})

/** Returns to sign-in when an open administrative page loses its session. */
function returnToLogin() {
  const current = router.currentRoute.value
  if ((current.meta.staff || current.path.startsWith('/admin/')) && current.path !== '/admin/login') {
    void router.replace({ path: '/admin/login', query: { next: current.fullPath } })
  }
}
window.addEventListener('admin-session-expired', returnToLogin)

createApp(App).use(createPinia()).use(VueQueryPlugin).use(router).mount('#app')
