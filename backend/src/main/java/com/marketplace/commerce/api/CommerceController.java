package com.marketplace.commerce.api;

import com.marketplace.commerce.service.CheckoutRateLimiter;
import com.marketplace.commerce.service.CommerceService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.security.Principal;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/customer")
public class CommerceController {
    private final CommerceService service;
    private final CheckoutRateLimiter rateLimiter;

    /** Receives the shopper transaction service and the shared checkout quota. */
    public CommerceController(CommerceService service, CheckoutRateLimiter rateLimiter) {
        this.service = service;
        this.rateLimiter = rateLimiter;
    }

    /** Loads the authenticated shopper's cart. */
    @GetMapping("/cart")
    public CartView cart(Principal principal) {
        return service.cart(principal.getName());
    }

    /** Adds the selected quantity to a SKU in the authenticated shopper's cart. */
    @PostMapping("/cart/{skuId}")
    public CartView add(Principal principal, @PathVariable @Positive long skuId, @Valid @RequestBody Quantity request) {
        return service.setQuantity(principal.getName(), skuId, request.quantity(), true);
    }

    /** Replaces the total cart quantity for a variant. */
    @PutMapping("/cart/{skuId}")
    public CartView setQuantity(Principal principal, @PathVariable @Positive long skuId, @Valid @RequestBody Quantity request) {
        return service.setQuantity(principal.getName(), skuId, request.quantity(), false);
    }

    /** Removes the selected variant from this account's cart. */
    @DeleteMapping("/cart/{skuId}")
    public CartView remove(Principal principal, @PathVariable @Positive long skuId) {
        return service.remove(principal.getName(), skuId);
    }

    /** Reads open and full windows for the current customer's saved address. */
    @GetMapping("/delivery/slots")
    public DeliveryView.Availability deliverySlots(Principal principal, @RequestParam @Positive long addressId) {
        return service.deliverySlots(principal.getName(), addressId);
    }

    /** Checks the account quota before opening the order transaction. */
    @PostMapping("/orders")
    public ResponseEntity<?> checkout(Principal principal, @Valid @RequestBody Checkout request) {
        String account = principal.getName();
        long retryAfter = rateLimiter.retryAfterSeconds(account);
        if (retryAfter > 0) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many checkout attempts. Please try again shortly.");
            return ResponseEntity.of(problem).header(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter)).build();
        }
        return ResponseEntity.ok(service.checkout(account, request.requestKey(), request.checkoutVersion(), request.fulfilment(), request.skuIds()));
    }

    /** Lists the signed-in shopper's orders. */
    @GetMapping("/orders")
    public CommerceService.OrderPage history(Principal principal, @RequestParam(defaultValue = "1") @Positive int page,
                                             @RequestParam(defaultValue = "ALL") CommerceService.HistoryFilter filter) {
        return service.history(principal.getName(), page, filter);
    }

    /** Loads an order from this account's history. */
    @GetMapping("/orders/{id}")
    public ShopOrder order(Principal principal, @PathVariable @Positive long id) {
        return service.order(principal.getName(), id);
    }

    /** Merges a bounded guest cart into the signed-in account. */
    @PostMapping("/cart/import")
    public CommerceService.CartTransfer merge(Principal principal, @Valid @RequestBody GuestCart request) {
        return service.mergeCart(principal.getName(), request.batchId(), request.lines());
    }

    /** Cancels an unpaid order and restores its merchandise to the shopper's cart. */
    @PostMapping("/orders/{id}/return-to-cart")
    public CommerceService.CartTransfer returnToCart(Principal principal, @PathVariable @Positive long id) {
        return service.returnToCart(principal.getName(), id);
    }

    /** Submits a verified review for the specified order variant. */
    @PostMapping("/orders/{id}/reviews")
    public ShopOrder review(Principal principal, @PathVariable @Positive long id, @Valid @RequestBody Review request) {
        return service.review(principal.getName(), id, request.skuId(), request.rating(), request.comment());
    }

    /** Collects the ordered variant, rating, and public review text. */
    public record Review(@NotNull @Positive Long skuId, @NotNull @Positive @Max(5) Integer rating,
                         @NotBlank @Size(max = 1000) String comment) { }

    /** Carries the allowed SKU and quantity from a guest cart. */
    public record GuestLine(@NotNull @Positive Long skuId, @NotNull @Positive @Max(99) Integer quantity) { }

    /** Carries the guest cart retry key and the lines submitted at sign-in. */
    public record GuestCart(@NotNull UUID batchId, @NotNull @Size(max = 100) List<@NotNull @Valid GuestLine> lines) { }

    /** Specifies a positive number of units selected by the shopper. */
    public record Quantity(@NotNull @Positive @Max(99) Integer quantity) { }

    /** Carries the retry key and reviewed cart version for one checkout submission. */
    public record Checkout(@NotNull UUID requestKey, @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String checkoutVersion,
                           @Valid DeliveryView.Selection fulfilment,
                           @Size(min = 1) List<@NotNull @Positive Long> skuIds) { }
}
