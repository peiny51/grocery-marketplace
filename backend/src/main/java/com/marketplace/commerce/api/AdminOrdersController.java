package com.marketplace.commerce.api;

import com.marketplace.commerce.service.CommerceService;
import com.marketplace.commerce.service.FulfilmentService;
import com.marketplace.commerce.service.DeliveryService;
import com.marketplace.admin.StaffMapper;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/orders")
public class AdminOrdersController {
    private final CommerceService orders;
    private final FulfilmentService fulfilment;
    private final DeliveryService delivery;
    private final StaffMapper staff;

    /** Receives the store order service behind the administrator role gate. */
    public AdminOrdersController(CommerceService orders, FulfilmentService fulfilment, DeliveryService delivery, StaffMapper staff) {
        this.orders = orders;
        this.fulfilment = fulfilment;
        this.delivery = delivery;
        this.staff = staff;
    }

    /** Lists orders filtered by payment or pickup status. */
    @GetMapping
    public AdminOrderView.Page list(@RequestParam(defaultValue = "ALL") AdminOrderView.Filter filter,
                                    @RequestParam(defaultValue = "1") @Positive int page,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                    @RequestParam(required = false) DeliveryStatus deliveryStatus) {
        return orders.adminOrders(filter, page, date, deliveryStatus == null ? null : deliveryStatus.name());
    }

    /** Returns options for the assignment form and the store-local default schedule date. */
    @GetMapping("/dispatch")
    public Dispatch dispatch() {
        return new Dispatch(LocalDate.now(ZoneId.of(delivery.timeZone())), delivery.timeZone(), staff.availableDrivers());
    }

    /** Assigns a paid shipment to an enabled driver. */
    @PutMapping("/{id}/assignment")
    public DriverDelivery.Driver assign(@PathVariable @Positive long id, @Valid @RequestBody Assign request) {
        return fulfilment.assign(id, request.driverId());
    }

    /** Exposes the dates and employees available at the dispatch desk. */
    public record Dispatch(LocalDate today, String timeZone, List<StaffMapper.Driver> drivers) { }
    /** Carries the employee selected by a dispatcher. */
    public record Assign(@NotNull @Positive Long driverId) { }
    /** Filters paid deliveries by their current stage. */
    public enum DeliveryStatus { BOOKED, OUT_FOR_DELIVERY, DELIVERED, FAILED, RETURNED }

    /** Loads an order for store preparation or collection. */
    @GetMapping("/{id}")
    public AdminOrderView get(@PathVariable @Positive long id) {
        return orders.adminOrder(id);
    }

    /** Confirms that goods from a failed delivery were physically received at the store. */
    @PutMapping("/{id}/delivery-return")
    public AdminOrderView confirmStoreReturn(@PathVariable @Positive long id) {
        fulfilment.confirmStoreReturn(id);
        return orders.adminOrder(id);
    }

    /** Marks a paid order ready for pickup or collected. */
    @PutMapping("/{id}/pickup")
    public AdminOrderView advancePickup(@PathVariable @Positive long id, @Valid @RequestBody Pickup request) {
        return orders.advancePickup(id, request.status());
    }

    /** Requests the intended next pickup status. */
    public record Pickup(@NotNull CommerceService.PickupTarget status) { }
}
