package com.marketplace.commerce.flash;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.security.Principal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** Provides public browsing, owned purchase results, and catalog staff campaign controls. */
@RestController
@RequestMapping("/api")
public class FlashDealController {
    private final FlashDealService deals;

    /** Receives the campaign service for all flash-deal operations. */
    public FlashDealController(FlashDealService deals) {
        this.deals = deals;
    }

    /** Returns scheduled and active public deals. */
    @GetMapping("/flash-deals")
    public List<FlashDealMapper.Deal> storefront() {
        return deals.storefront();
    }

    /** Accepts the customer's retryable purchase request and returns a polling ticket. */
    @PostMapping("/customer/flash-deals/{id}/requests")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public FlashDealService.Result submit(Principal principal, @PathVariable @Positive long id, @Valid @RequestBody Submit request) {
        return deals.submit(principal.getName(), id, request.requestId());
    }

    /** Reports the requesting customer's own outcome. */
    @GetMapping("/customer/flash-deals/requests/{id}")
    public FlashDealService.Result result(Principal principal, @PathVariable UUID id) {
        return deals.result(principal.getName(), id);
    }

    /** Returns recent campaigns for catalog staff. */
    @GetMapping("/admin/flash-deals")
    public List<FlashDealMapper.Deal> admin() {
        return deals.admin();
    }

    /** Publishes a scheduled campaign attached to an existing SKU. */
    @PostMapping("/admin/flash-deals")
    @ResponseStatus(HttpStatus.CREATED)
    public FlashDealMapper.Deal create(@Valid @RequestBody Create request) {
        return deals.create(request.skuId(), request.price(), request.startsAt(), request.endsAt(), request.quantity());
    }

    /** Enables or pauses new claims for a campaign. */
    @PutMapping("/admin/flash-deals/{id}/availability")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void toggle(@PathVariable @Positive long id, @Valid @RequestBody Toggle request) {
        deals.toggle(id, request.enabled());
    }

    /** Carries a stable ID for one shopper's request. */
    public record Submit(@NotNull UUID requestId) { }

    /** Carries a real SKU ID, event time range, allocation, and promotional price. */
    public record Create(@Positive long skuId, @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal price,
                         @NotNull OffsetDateTime startsAt, @NotNull OffsetDateTime endsAt, @Positive @Max(100000) int quantity) { }

    /** Indicates whether the campaign accepts new requests. */
    public record Toggle(@NotNull Boolean enabled) { }
}
