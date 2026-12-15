package com.marketplace.commerce.service;

import com.marketplace.commerce.api.AdminOrderView;
import com.marketplace.commerce.api.CartView;
import com.marketplace.commerce.api.DeliveryView;
import com.marketplace.commerce.api.ShopOrder;
import com.marketplace.commerce.api.ProductReview;
import com.marketplace.commerce.api.CommerceController.GuestLine;
import java.util.ArrayList;
import com.marketplace.commerce.persistence.CommerceMapper;
import com.marketplace.commerce.persistence.FulfilmentMapper;
import com.marketplace.commerce.persistence.OrderExpiryOutboxMapper;
import com.marketplace.commerce.flash.FlashDealMapper;
import com.marketplace.commerce.notification.OrderEmailMapper;
import java.time.LocalDate;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.springframework.beans.factory.annotation.Value;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CommerceService {
    private final CommerceMapper orders;
    private final DeliveryService delivery;
    private final FulfilmentMapper fulfilment;
    private final OrderExpiryOutboxMapper expiryOutbox;
    private final FlashDealMapper flashDeals;
    private final OrderEmailMapper orderEmails;
    private final Duration stockHoldDuration;

    /** Receives the order dependencies and the checkout hold duration. */
    public CommerceService(CommerceMapper orders, DeliveryService delivery, FulfilmentMapper fulfilment,
                           OrderExpiryOutboxMapper expiryOutbox, FlashDealMapper flashDeals, OrderEmailMapper orderEmails,
                           @Value("${marketplace.checkout.stock-hold-duration:PT15M}") Duration stockHoldDuration) {
        this.orders = orders;
        this.delivery = delivery;
        this.fulfilment = fulfilment;
        this.expiryOutbox = expiryOutbox;
        this.flashDeals = flashDeals;
        this.orderEmails = orderEmails;
        if (stockHoldDuration.isZero() || stockHoldDuration.isNegative()) {
            throw new IllegalArgumentException("Checkout stock hold duration must be positive.");
        }
        this.stockHoldDuration = stockHoldDuration;
    }

    /** Calculates the live cart for the signed-in customer. */
    @Transactional(readOnly = true)
    public CartView cart(String email) {
        return cartFor(customer(email, false));
    }

    /** Adds units to a cart line or replaces its quantity after checking current stock. */
    @Transactional
    public CartView setQuantity(String email, long skuId, int units, boolean add) {
        long customer = customer(email, true);
        Integer previous = add ? orders.quantity(customer, skuId) : null;
        int quantity = (previous == null ? 0 : previous) + units;
        Integer stock = orders.availableStock(skuId);
        if (stock == null) throw conflict("This product is no longer available.");
        if (quantity > stock || quantity > 99) throw conflict("The requested quantity is unavailable.");
        orders.saveQuantity(customer, skuId, quantity);
        return cartFor(customer);
    }

    /** Removes an owned cart line and returns the updated cart. */
    @Transactional
    public CartView remove(String email, long skuId) {
        long customer = customer(email, true);
        orders.remove(customer, skuId);
        return cartFor(customer);
    }

    /** Captures current prices and quantities once for this checkout key. */
    @Transactional
    public ShopOrder checkout(String email, UUID requestKey, String checkoutVersion, DeliveryView.Selection selection,
                              List<Long> skuIds) {
        long customer = customer(email, true);
        var selected = skuIds == null ? null : new HashSet<>(skuIds);
        var existing = orders.findByKey(customer, requestKey);
        if (existing != null) {
            ShopOrder previous = details(existing);
            if (!matchesFulfilment(selection, previous.delivery())) {
                throw conflict("This checkout was already submitted with a different fulfilment selection.");
            }
            if (selected != null && !selected.equals(new HashSet<>(previous.items().stream().map(ShopOrder.Line::skuId).toList()))) {
                throw conflict("This checkout was already submitted with different products.");
            }
            return previous;
        }
        CartView cart = cartFor(customer);
        var lines = selected == null ? cart.items() : cart.items().stream().filter(line -> selected.contains(line.skuId())).toList();
        if (selected != null && lines.size() != selected.size()) throw cartChanged();
        var unavailable = lines.stream().filter(line -> !line.purchasable())
                .map(line -> shortage(line, line.visible() ? line.availableStock() : null)).toList();
        if (!unavailable.isEmpty()) throw stockConflict(unavailable);
        if (!cart.checkoutVersion().equals(checkoutVersion)) throw cartChanged();
        if (lines.isEmpty()) throw conflict(selected == null ? "Your cart is empty." : "Select at least one product.");

        var reservation = delivery.reserve(customer, selection);
        // Acquire SKU locks in stable order. A failure rolls back each earlier deduction in this checkout.
        for (CartView.Line line : lines) {
            if (orders.deductStock(line.skuId(), line.quantity()) != 1) {
                throw stockConflict(List.of(shortage(line, orders.availableStock(line.skuId()))));
            }
        }
        OffsetDateTime now = orders.databaseTime();
        OffsetDateTime holdUntil = reservation == null ? now.plus(stockHoldDuration) : reservation.holdUntil();
        if (!holdUntil.isAfter(now)) throw conflict("This delivery window is unavailable. Choose another time.");
        BigDecimal subtotal = subtotal(lines);
        BigDecimal total = reservation == null ? subtotal : subtotal.add(reservation.fee());
        long id = savePendingOrder(customer, requestKey, total, holdUntil, reservation, lines);
        orders.removeCheckedOut(customer, lines.stream().map(CartView.Line::skuId).toList());
        return details(orders.findOrder(customer, id));
    }

    /** Creates a pickup order for an already locked campaign and shopper without touching the cart. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Long createFlashOrder(long customer, CartView.Line line) {
        if (orders.deductStock(line.skuId(), 1) != 1) return null;
        var deadline = orders.databaseTime().plus(stockHoldDuration);
        return savePendingOrder(customer, UUID.randomUUID(), line.unitPrice(), deadline, null, List.of(line));
    }

    /** Stores the order, its already-held stock, and the expiry event in the caller's transaction. */
    private long savePendingOrder(long customer, UUID requestKey, BigDecimal total, OffsetDateTime expiresAt,
                                  DeliveryService.Reservation reservation, List<CartView.Line> lines) {
        long id = orders.insertOrder(customer, requestKey, total, expiresAt);
        delivery.save(id, reservation);
        for (CartView.Line line : lines) {
            orders.insertOrderLine(id, line);
            orders.recordReservation(id, line.skuId(), line.quantity());
        }
        expiryOutbox.enqueue(id, expiresAt);
        return id;
    }

    /** Checks that a checkout retry matches the order's saved fulfilment agreement. */
    private static boolean matchesFulfilment(DeliveryView.Selection selection, DeliveryView.Snapshot saved) {
        if (selection == null || selection.method() != DeliveryView.Method.DELIVERY) return saved == null;
        return saved != null
                && Objects.equals(selection.slotId(), saved.slotId())
                && Objects.equals(selection.addressId(), saved.selectedAddressId())
                && selection.quotedFee() != null && selection.quotedFee().compareTo(saved.fee()) == 0
                && (selection.phone() == null || selection.phone().isBlank() || selection.phone().strip().equals(saved.phone()));
    }

    /** Reads delivery availability for an address owned by the current shopper. */
    @Transactional(readOnly = true)
    public DeliveryView.Availability deliverySlots(String email, long addressId) {
        return delivery.availability(customer(email, false), addressId);
    }

    /** Returns the current customer's own order history. */
    @Transactional(readOnly = true)
    public OrderPage history(String email, int page, HistoryFilter filter) {
        var results = orders.orders(customer(email, false), (page - 1L) * 20, filter.name());
        boolean hasNext = results.size() > 20;
        return new OrderPage(hasNext ? results.subList(0, 20) : results, hasNext);
    }

    /** Groups customer orders according to the storefront's order tabs. */
    public enum HistoryFilter { ALL, UNPAID, PROCESSING, COMPLETED, DELIVERY_ISSUES, CANCELLED }

    /** Opens only an order belonging to this customer. */
    @Transactional(readOnly = true)
    public ShopOrder order(String email, long id) {
        return details(orders.findOrder(customer(email, false), id));
    }

    /** Finalizes a trusted test-provider payment once while its order still owns a valid reservation. */
    @Transactional
    public boolean confirmTestProviderPayment(long id, BigDecimal amount) {
        String owner = orders.orderOwner(id);
        if (owner == null) return false;
        var order = details(orders.lockOrder(customer(owner, false), id));
        var summary = order.summary();
        if (!"PENDING_PAYMENT".equals(summary.status()) || summary.total().compareTo(amount) != 0
                || summary.stockHoldUntil() == null || !summary.stockHoldUntil().isAfter(orders.databaseTime())) {
            return false;
        }
        try {
            delivery.verifyPayment(order.delivery());
        } catch (ResponseStatusException expiredDelivery) {
            return false;
        }
        orders.settleReservations(id);
        recordPaid(id);
        return true;
    }

    /** Records payment and the pending customer email in the same order transaction. */
    private void recordPaid(long id) {
        orders.markPaid(id);
        orderEmails.enqueuePaymentConfirmation(id);
    }

    /** Merges an anonymous cart once and returns the live account cart and any skipped variants. */
    @Transactional
    public CartTransfer mergeCart(String email, UUID batchId, List<GuestLine> lines) {
        long customer = customer(email, true);
        var skipped = new ArrayList<Long>();
        if (orders.registerImport(customer, batchId) == 1) {
            for (GuestLine line : lines) {
                if (!mergeLine(customer, line.skuId(), line.quantity(), true)) {
                    skipped.add(line.skuId());
                }
            }
        }
        return new CartTransfer(cartFor(customer), skipped, List.of());
    }

    /** Cancels an unpaid order and restores items exactly once under the cart and order locks. */
    @Transactional
    public CartTransfer returnToCart(String email, long id) {
        long customer = customer(email, true);
        ShopOrder order = details(orders.lockOrder(customer, id));
        var skipped = new ArrayList<Long>();
        if ("PENDING_PAYMENT".equals(order.summary().status())) {
            delivery.lockForRelease(order.delivery());
            restoreCancelled(customer, order, skipped);
        } else if (!"CANCELLED".equals(order.summary().status())) {
            throw conflict("Only unpaid orders can be returned to the cart.");
        }
        CartView cart = cartFor(customer);
        var oldPrices = new java.util.HashMap<Long, BigDecimal>();
        for (ShopOrder.Line line : order.items()) oldPrices.put(line.skuId(), line.unitPrice());
        var changed = cart.items().stream()
                .filter(line -> oldPrices.containsKey(line.skuId()) && line.unitPrice().compareTo(oldPrices.get(line.skuId())) != 0)
                .map(CartView.Line::skuId).toList();
        return new CartTransfer(cart, skipped, changed);
    }

    /** Restores expired reservations once, including delivery orders created before stock reservations. */
    @Transactional
    public void expireOrder(String email, long id) {
        expireIfDue(email, id);
    }

    /** Resolves an internal event's order owner and expires the order in one transaction. */
    @Transactional
    public void expireOrder(long id) {
        String email = orders.orderOwner(id);
        if (email != null) expireIfDue(email, id);
    }

    /** Locks the customer and order before deciding whether to release the reservation. */
    private void expireIfDue(String email, long id) {
        Long customer = orders.lockCustomer(email);
        if (customer == null) return;
        var summary = orders.lockOrder(customer, id);
        if (summary == null || !"PENDING_PAYMENT".equals(summary.status())) return;
        ShopOrder order = details(summary);
        delivery.lockForRelease(order.delivery());
        boolean expiredStock = summary.stockHoldUntil() != null && !summary.stockHoldUntil().isAfter(orders.databaseTime());
        if (expiredStock || (order.delivery() != null && delivery.hasExpired(order.delivery()))) {
            restoreCancelled(customer, order, new ArrayList<>());
        }
    }

    /** Reuses the original saved lines and transitions the locked order to cancelled. */
    private void restoreCancelled(long customer, ShopOrder order, List<Long> skipped) {
        long id = order.summary().id();
        boolean flashOrder = flashDeals.restoreCancelled(id) == 1;
        if (order.summary().stockHoldUntil() != null) {
            for (var held : orders.stockHolds(id)) orders.releaseStock(held.skuId(), held.quantity());
            orders.settleReservations(id);
        }
        if (!flashOrder) {
            for (ShopOrder.Line line : order.items()) {
                if (!mergeLine(customer, line.skuId(), line.quantity(), false)) skipped.add(line.skuId());
            }
        }
        orders.cancel(id);
    }

    /** Retains existing items and reports any variant whose quantity could not be fully restored. */
    private boolean mergeLine(long customer, long skuId, int quantity, boolean visibleOnly) {
        if (visibleOnly && orders.availableStock(skuId) == null) return false;
        Integer existing = orders.quantity(customer, skuId);
        return orders.restoreLine(customer, skuId, quantity) == 1
                && (existing == null || existing + quantity <= 99);
    }

    /** Accepts one review per ordered product after the owner's order was collected. */
    @Transactional
    public ShopOrder review(String email, long orderId, long skuId, int rating, String comment) {
        long customer = customer(email, false);
        ShopOrder order = details(orders.lockOrder(customer, orderId));
        if (!"COLLECTED".equals(order.summary().pickupStatus()) && !"DELIVERED".equals(order.summary().deliveryStatus())) {
            throw conflict("Receive the order before submitting a review.");
        }
        if (orders.review(orderId, skuId, rating, comment.strip()) != 1) {
            throw conflict("This product is unavailable for review or was already reviewed.");
        }
        return details(orders.findOrder(customer, orderId));
    }

    /** Reads aggregate ratings and the latest verified comments for a public product. */
    @Transactional(readOnly = true)
    public ProductReview.Page reviews(long productId) {
        var summary = orders.reviewSummary(productId);
        return new ProductReview.Page(summary.count(), summary.average(), orders.reviews(productId));
    }

    /** Returns live cart contents and the variants that could not be restored. */
    public record CartTransfer(CartView cart, List<Long> skippedSkuIds, List<Long> changedPriceSkuIds) { }

    /** Pages the store's orders using a payment or pickup status filter. */
    @Transactional(readOnly = true)
    public AdminOrderView.Page adminOrders(AdminOrderView.Filter filter, int page, LocalDate date, String deliveryStatus) {
        var results = orders.adminOrders(filter.name(), (page - 1L) * 20,
                date == null ? null : delivery.localDayStart(date),
                date == null ? null : delivery.localDayStart(date.plusDays(1)), deliveryStatus);
        boolean hasNext = results.size() > 20;
        return new AdminOrderView.Page(hasNext ? results.subList(0, 20) : results, hasNext);
    }

    /** Gives an authorized store employee the order lines and buyer identity. */
    @Transactional(readOnly = true)
    public AdminOrderView adminOrder(long id) {
        var order = details(orders.adminOrder(id));
        return new AdminOrderView(orders.orderEmail(id), order,
                order.delivery() == null ? null : fulfilment.currentDriver(id),
                order.delivery() == null ? null : fulfilment.storeFailure(id));
    }

    /** Advances a paid pickup order one step and accepts safe retries of the current state. */
    @Transactional
    public AdminOrderView advancePickup(long id, PickupTarget target) {
        ShopOrder current = details(orders.lockAdminOrder(id));
        if (current.delivery() != null || !"PAID".equals(current.summary().status())) {
            throw conflict("Only paid pickup orders can be prepared for pickup.");
        }
        String requested = target.name();
        String previous = current.summary().pickupStatus();
        if (!requested.equals(previous)) {
            String required = target == PickupTarget.READY ? "WAITING" : "READY";
            if (!required.equals(previous)) throw conflict("This pickup status cannot be selected yet.");
            orders.updatePickup(id, requested);
        }
        return adminOrder(id);
    }

    /** Lists the pickup states a staff member can request. */
    public enum PickupTarget { READY, COLLECTED }

    /** Sums purchasable lines and derives a stable version from the same rows. */
    private CartView cartFor(long customer) {
        var items = orders.cart(customer);
        return new CartView(items, subtotal(items), checkoutVersion(items));
    }

    /** Sums the effective unit prices of purchasable lines using exact decimals. */
    private static BigDecimal subtotal(List<CartView.Line> items) {
        return items.stream().filter(CartView.Line::purchasable)
                .map(line -> line.unitPrice().multiply(BigDecimal.valueOf(line.quantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Hashes SKU, quantity, and effective price in the mapper's stable SKU order. */
    private static String checkoutVersion(List<CartView.Line> items) {
        var contents = new StringBuilder();
        for (CartView.Line line : items) {
            contents.append(line.skuId()).append(':').append(line.quantity()).append(':')
                    .append(line.unitPrice().stripTrailingZeros().toPlainString()).append('\n');
        }
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(contents.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required for checkout versions.", exception);
        }
    }

    /** Resolves the authenticated identity, optionally locking its cart owner row. */
    private long customer(String email, boolean lock) {
        Long id = lock ? orders.lockCustomer(email) : orders.customerId(email);
        if (id == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Customer session is unavailable.");
        return id;
    }

    /** Reads the immutable line snapshots for an order returned by an ownership-checked lookup. */
    private ShopOrder details(ShopOrder.Summary summary) {
        if (summary == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found.");
        return new ShopOrder(summary, orders.orderLines(summary.id()), delivery.snapshot(summary.id()));
    }

    /** Identifies the exact affected variant and quantity for checkout recovery. */
    private static StockIssue shortage(CartView.Line line, Integer available) {
        return new StockIssue(line.skuId(), line.productName(), line.skuCode(), line.quantity(),
                available == null ? 0 : available, available != null);
    }

    /** Returns structured conflicts so checkout can flag the affected variants. */
    private static ResponseStatusException stockConflict(List<StockIssue> items) {
        var conflict = conflict("Some items are no longer available in the quantities you selected.");
        conflict.getBody().setProperty("code", "STOCK_CHANGED");
        conflict.getBody().setProperty("items", items);
        return conflict;
    }

    /** Asks the shopper to review current products, quantities, and prices before ordering. */
    private static ResponseStatusException cartChanged() {
        var changed = conflict("Your cart changed. Review the updated items and prices before continuing.");
        changed.getBody().setProperty("code", "CART_CHANGED");
        return changed;
    }

    /** Contains the live shortage information for one selected variant. */
    public record StockIssue(long skuId, String productName, String skuCode, int requested, int available, boolean visible) { }

    /** Explains an invalid checkout or cart condition with HTTP 409. */
    private static ResponseStatusException conflict(String detail) {
        return new ResponseStatusException(HttpStatus.CONFLICT, detail);
    }

    /** Contains up to twenty of the current account's newest orders. */
    public record OrderPage(List<ShopOrder.Summary> items, boolean hasNext) {
    }
}
