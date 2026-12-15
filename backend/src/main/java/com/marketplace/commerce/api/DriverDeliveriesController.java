package com.marketplace.commerce.api;

import com.marketplace.commerce.service.FulfilmentService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import org.springframework.web.bind.annotation.*;

/** Exposes the assigned delivery workspace for a signed-in driver. */
@RestController
@RequestMapping("/api/admin/my-deliveries")
public class DriverDeliveriesController {
    private final FulfilmentService deliveries;

    /** Receives the service that checks each assignment against the current driver. */
    public DriverDeliveriesController(FulfilmentService deliveries) {
        this.deliveries = deliveries;
    }

    /** Lists assigned stops for the authenticated employee. */
    @GetMapping
    public DriverDelivery.Page list(Principal principal, @RequestParam(defaultValue = "1") @Positive int page) {
        return deliveries.assigned(principal.getName(), page);
    }

    /** Returns only the information necessary for the assigned stop. */
    @GetMapping("/{id}")
    public DriverDelivery detail(Principal principal, @PathVariable @Positive long id) {
        return deliveries.detail(principal.getName(), id);
    }

    /** Records departure or completed handoff for the driver's own delivery. */
    @PutMapping("/{id}/status")
    public DriverDelivery advance(Principal principal, @PathVariable @Positive long id, @Valid @RequestBody Progress request) {
        return deliveries.advance(principal.getName(), id, request.status());
    }

    /** Reports an unsuccessful handoff for a stop assigned to the current driver. */
    @PutMapping("/{id}/failure")
    public DriverDelivery fail(Principal principal, @PathVariable @Positive long id, @Valid @RequestBody Failure request) {
        return deliveries.reportFailure(principal.getName(), id, request.reason(), request.note());
    }

    /** Accepts a reason and optional staff-only note about the failed delivery. */
    public record Failure(@NotNull DriverDelivery.FailureReason reason, @Size(max = 500) String note) { }

    /** Describes the requested next driver action. */
    public record Progress(@NotNull FulfilmentService.Target status) { }
}
