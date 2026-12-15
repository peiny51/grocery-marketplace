<template>
  <div class="page-head"><h1>Store administration</h1></div>
  <div class="grid">
    <section class="panel"><h2>Catalog</h2><RouterLink to="/admin/products">Manage products</RouterLink></section>
    <section class="panel"><h2>Orders</h2><RouterLink to="/admin/orders">Open orders</RouterLink></section>
    <section class="panel"><h2>Delivery slots</h2><RouterLink to="/admin/delivery-slots">Manage time slots</RouterLink></section>
    <section class="panel"><h2>Staff</h2><RouterLink to="/admin/staff">Manage employee access</RouterLink></section>
  </div>
</template>
