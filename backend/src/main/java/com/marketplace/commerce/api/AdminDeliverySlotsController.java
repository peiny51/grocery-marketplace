package com.marketplace.commerce.api;

import com.marketplace.commerce.persistence.DeliveryMapper.Zone;
import com.marketplace.commerce.service.DeliveryService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

/** Exposes the store administrator's delivery capacity and pricing controls. */
@RestController
@RequestMapping("/api/admin/delivery-slots")
public class AdminDeliverySlotsController {
    private final DeliveryService deliveries;

    /** Receives the shared service so management and checkout use the same slot locking rules. */
    public AdminDeliverySlotsController(DeliveryService deliveries) {
        this.deliveries = deliveries;
    }

    /** Lists a store-local day's windows with their live occupancy and booking status. */
    @GetMapping
    public Schedule list(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                         @RequestParam(required = false) @Size(max = 30) String zone) {
        return deliveries.schedule(date, zone);
    }

    /** Updates an open-to-edit slot using the revision displayed to the administrator. */
    @PutMapping("/{id}")
    public ManagedSlot update(@PathVariable @Positive long id, @Valid @RequestBody Edit request) {
        return deliveries.updateSlot(id, request);
    }

    /** Carries the date, available zone filters and slots for the same manager view. */
    public record Schedule(LocalDate date, String timeZone, List<Zone> zones, List<ManagedSlot> slots) { }

    /** Represents the operational settings and current order counts for a delivery window. */
    public record ManagedSlot(long id, String zoneCode, String zoneName, OffsetDateTime startsAt, OffsetDateTime endsAt,
                              OffsetDateTime cutoffAt, int capacity, BigDecimal fee, boolean enabled, long revision,
                              int paid, int held, int remaining, boolean editable) { }

    /** Specifies the settings intended for the slot version the manager saw. */
    public record Edit(@NotNull @Positive Integer capacity,
                       @NotNull @DecimalMin("0") @Digits(integer = 10, fraction = 2) BigDecimal fee,
                       @NotNull Boolean enabled, @NotNull @PositiveOrZero Long revision) { }
}
