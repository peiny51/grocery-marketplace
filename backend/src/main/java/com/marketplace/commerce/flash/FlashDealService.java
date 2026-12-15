package com.marketplace.commerce.flash;

import com.marketplace.commerce.persistence.CommerceMapper;
import com.marketplace.commerce.service.CommerceService;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Admits flash requests, then processes each reservation in one database transaction. */
@Service
public class FlashDealService {
    // A shopper gets one submission per second, and the campaign shares a twenty-per-second quota.
    private static final DefaultRedisScript<Long> ADMIT = new DefaultRedisScript<>("""
            if redis.call('EXISTS', KEYS[1]) == 1 or tonumber(redis.call('GET', KEYS[2]) or '0') >= 20 then
                return 0
            end
            redis.call('SET', KEYS[1], '1', 'PX', 1000)
            if redis.call('INCR', KEYS[2]) == 1 then redis.call('PEXPIRE', KEYS[2], 1000) end
            return 1
            """, Long.class);
    private final FlashDealMapper deals;
    private final CommerceMapper orders;
    private final CommerceService commerce;
    private final StringRedisTemplate redis;
    private final boolean messagingEnabled;

    /** Receives the durable work queue, stock transaction and Redis admission gate. */
    public FlashDealService(FlashDealMapper deals, CommerceMapper orders, CommerceService commerce, StringRedisTemplate redis,
                            @Value("${marketplace.checkout.rabbitmq.enabled}") boolean messagingEnabled) {
        this.deals = deals;
        this.orders = orders;
        this.commerce = commerce;
        this.redis = redis;
        this.messagingEnabled = messagingEnabled;
    }

    /** Lists visible scheduled and active deals using current product data. */
    public List<FlashDealMapper.Deal> storefront() {
        return deals.storefront();
    }

    /** Lists recent campaigns in the staff administration page. */
    public List<FlashDealMapper.Deal> admin() {
        return deals.admin();
    }

    /** Schedules a deal for a sellable SKU with a valid time range. */
    @Transactional
    public FlashDealMapper.Deal create(long skuId, BigDecimal price, OffsetDateTime startsAt, OffsetDateTime endsAt, int quantity) {
        if (!endsAt.isAfter(startsAt) || !endsAt.isAfter(orders.databaseTime())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose an end time after the start and the current time.");
        }
        var sku = deals.visibleLine(skuId, null);
        if (sku == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Publish the SKU's product before scheduling a deal.");
        }
        if (price.compareTo(sku.unitPrice()) >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Set a flash price below the current selling price.");
        }
        return deals.findDeal(deals.create(skuId, price, startsAt, endsAt, quantity));
    }

    /** Changes availability for new purchases while keeping existing reservations. */
    public void toggle(long id, boolean enabled) {
        if (deals.toggle(id, enabled) == 0) throw missing();
    }

    /** Applies throttling before persisting an idempotent purchase request for RabbitMQ. */
    public Result submit(String email, long dealId, UUID key) {
        long customer = customer(email);
        String id = key.toString();
        var existing = deals.owned(id, customer);
        if (existing != null) return matchingResult(existing, dealId);
        if (!messagingEnabled) throw unavailable();
        String rate = "marketplace:flash:{" + dealId + "}:";
        try {
            if (!Long.valueOf(1).equals(redis.execute(ADMIT, List.of(rate + customer, rate + "total")))) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "This deal is busy. Try again shortly.");
            }
        } catch (DataAccessException failure) {
            throw unavailable();
        }
        var deal = deals.findDeal(dealId);
        if (!open(deal, orders.databaseTime()) || deals.visibleLine(deal.skuId(), deal.price()) == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This flash deal is unavailable.");
        }
        deals.enqueue(id, dealId, customer);
        var ticket = deals.owned(id, customer);
        if (ticket == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "This request key could not be reused.");
        return matchingResult(ticket, dealId);
    }

    /** Polls only the current shopper's own purchase result. */
    public Result result(String email, UUID key) {
        var ticket = deals.owned(key.toString(), customer(email));
        if (ticket == null) throw missing();
        return new Result(ticket.id(), ticket.status(), ticket.orderId(), ticket.message());
    }

    /** Reserves campaign and ordinary stock once for each accepted RabbitMQ delivery. */
    @Transactional
    public void process(String id) {
        var ticket = deals.lockTicket(id);
        if (ticket == null || !"QUEUED".equals(ticket.status())) return;
        // Cancellation takes the customer and campaign locks in the same order.
        deals.lockCustomer(ticket.customerId());
        var deal = deals.lockDeal(ticket.dealId());
        if (!open(deal, orders.databaseTime())) {
            deals.reject(id, "This flash deal has ended or sold out.");
            return;
        }
        if (deals.activePurchase(deal.id(), ticket.customerId())) {
            deals.reject(id, "Only one per customer is allowed.");
            return;
        }
        var line = deals.visibleLine(deal.skuId(), deal.price());
        Long orderId = line == null ? null : commerce.createFlashOrder(ticket.customerId(), line);
        if (orderId == null) {
            deals.reject(id, "The product is out of stock.");
            return;
        }
        deals.reserve(deal.id());
        deals.accept(id, orderId);
    }

    /** Returns whether a deal is running, enabled, and has remaining campaign units. */
    private static boolean open(FlashDealMapper.Deal deal, OffsetDateTime now) {
        return deal != null && deal.enabled() && deal.remaining() > 0
                && !deal.startsAt().isAfter(now) && deal.endsAt().isAfter(now);
    }

    /** Protects checkout ownership using the existing customer record. */
    private long customer(String email) {
        Long id = orders.customerId(email);
        if (id == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Customer session is unavailable.");
        return id;
    }

    /** Rejects reuse of an idempotency key for a different campaign. */
    private static Result matchingResult(FlashDealMapper.Ticket ticket, long dealId) {
        if (ticket.dealId() != dealId) throw new ResponseStatusException(HttpStatus.CONFLICT, "This request key belongs to another deal.");
        return new Result(ticket.id(), ticket.status(), ticket.orderId(), ticket.message());
    }

    /** Returns a scoped not-found response for missing campaigns or tickets. */
    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Flash deal or request not found.");
    }

    /** Reports that the queue admission dependencies are temporarily unavailable. */
    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Flash deal reservations are temporarily unavailable.");
    }

    /** Carries the current queue state and the linked order after acceptance. */
    public record Result(String id, String status, Long orderId, String message) { }
}
