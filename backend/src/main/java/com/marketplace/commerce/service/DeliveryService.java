package com.marketplace.commerce.service;

import com.marketplace.commerce.api.DeliveryView;
import com.marketplace.commerce.api.AdminDeliverySlotsController.Edit;
import com.marketplace.commerce.api.AdminDeliverySlotsController.ManagedSlot;
import com.marketplace.commerce.api.AdminDeliverySlotsController.Schedule;
import com.marketplace.commerce.persistence.DeliveryMapper;
import com.marketplace.commerce.persistence.DeliveryMapper.Window;
import com.marketplace.commerce.persistence.DeliveryMapper.Zone;
import com.marketplace.customer.api.CustomerAccountView.Address;
import com.marketplace.customer.persistence.CustomerAccountMapper;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Resolves delivery addresses and guards all changes that consume a slot. */
@Service
public class DeliveryService {
    private static final Pattern POSTAL_CODE = Pattern.compile("[ABCEGHJ-NPRSTVXY]\\d[ABCEGHJ-NPRSTV-Z]\\d[ABCEGHJ-NPRSTV-Z]\\d");
    private static final Pattern PHONE_CHARACTERS = Pattern.compile("[+0-9(). -]+");
    private final DeliveryMapper deliveries;
    private final CustomerAccountMapper accounts;
    private final String timeZone;
    private final Duration holdDuration;

    /** Uses the store's scheduling zone and configured payment hold. */
    public DeliveryService(DeliveryMapper deliveries, CustomerAccountMapper accounts,
                           @Value("${marketplace.delivery.time-zone:America/Edmonton}") String timeZone,
                           @Value("${marketplace.delivery.hold-duration:PT15M}") Duration holdDuration) {
        this.deliveries = deliveries;
        this.accounts = accounts;
        this.timeZone = ZoneId.of(timeZone).getId();
        if (holdDuration.isNegative() || holdDuration.isZero()) {
            throw new IllegalArgumentException("Delivery payment hold must be positive.");
        }
        this.holdDuration = holdDuration;
    }

    /** Returns upcoming windows only for a serviceable address owned by the shopper. */
    public DeliveryView.Availability availability(long customer, long addressId) {
        Destination destination = destination(customer, addressId);
        return new DeliveryView.Availability(destination.zone().name(), timeZone,
                deliveries.availability(destination.zone().code()));
    }

    /** Lists a store-local day without exposing order or address data. */
    @Transactional(readOnly = true)
    public Schedule schedule(LocalDate date, String zone) {
        var zones = deliveries.zones();
        if (zone != null && zones.stream().noneMatch(area -> area.code().equals(zone))) {
            throw invalid("Choose a known delivery zone.");
        }
        LocalDate day = date == null ? deliveries.firstEditableDate(timeZone, zone) : date;
        if (day == null) day = LocalDate.now(ZoneId.of(timeZone));
        return new Schedule(day, timeZone, zones,
                deliveries.managedSlots(localDayStart(day), localDayStart(day.plusDays(1)), zone));
    }

    /** Changes the live slot under the checkout lock while preserving committed capacity. */
    @Transactional
    public ManagedSlot updateSlot(long id, Edit request) {
        Window slot = deliveries.lockSlot(id);
        if (slot == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Delivery window not found.");
        if (!slot.cutoffAt().isAfter(deliveries.databaseTime())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Booking has already closed for this delivery window.");
        }
        if (slot.revision() != request.revision()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This window was updated. Refresh and try again.");
        }
        long occupied = deliveries.occupancy(id);
        if (request.capacity() < occupied) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Capacity cannot be below the " + occupied + " places already booked or held.");
        }
        deliveries.updateSlot(id, request.capacity(), request.fee(), request.enabled());
        return deliveries.managedSlot(id);
    }

    /** Reserves capacity in the caller's checkout transaction until its order and snapshot are saved. */
    public Reservation reserve(long customer, DeliveryView.Selection selection) {
        if (selection == null || selection.method() == DeliveryView.Method.PICKUP) return null;
        if (selection.method() == null || selection.addressId() == null || selection.slotId() == null) {
            throw invalid("Choose a delivery address and time.");
        }
        Destination destination = destination(customer, selection.addressId());
        String contact = selection.phone() == null || selection.phone().isBlank()
                ? destination.address().phone() : selection.phone().strip();
        if (contact == null || !PHONE_CHARACTERS.matcher(contact).matches() || contact.replaceAll("[^0-9]", "").length() < 10) {
            throw invalid("Enter a valid delivery contact phone number.");
        }

        Window window = deliveries.lockSlot(selection.slotId());
        OffsetDateTime now = deliveries.databaseTime();
        if (window == null || !window.zoneCode().equals(destination.zone().code()) || !window.enabled()
                || !window.cutoffAt().isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This delivery window is unavailable. Choose another time.");
        }
        if (selection.quotedFee() == null) throw invalid("Confirm the current delivery fee before checkout.");
        if (selection.quotedFee().compareTo(window.fee()) != 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Delivery fee changed. Review the updated total before continuing.");
        }
        if (deliveries.occupancy(window.id()) >= window.capacity()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This delivery window is full. Choose another time.");
        }
        OffsetDateTime requestedDeadline = now.plus(holdDuration);
        OffsetDateTime deadline = window.cutoffAt().isBefore(requestedDeadline) ? window.cutoffAt() : requestedDeadline;
        return new Reservation(window, destination.address(), contact, destination.postalCode(), deadline);
    }

    /** Saves the delivery snapshot for the order while the slot remains locked. */
    public void save(long orderId, Reservation reservation) {
        if (reservation == null) return;
        deliveries.save(orderId, reservation.window(), reservation.holdUntil(), timeZone, reservation.address(),
                reservation.phone(), reservation.postalCode());
    }

    /** Reads the immutable agreement of an already authorized order. */
    public DeliveryView.Snapshot snapshot(long orderId) {
        return deliveries.snapshot(orderId);
    }

    /** Prevents a payment from reviving a hold whose capacity can already be booked again. */
    public void verifyPayment(DeliveryView.Snapshot delivery) {
        if (delivery == null) return;
        deliveries.lockSlot(delivery.slotId());
        if (hasExpired(delivery)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The delivery hold expired. Return to your cart and choose a new time.");
        }
    }

    /** Locks the slot before an order releases its place. */
    public void lockForRelease(DeliveryView.Snapshot delivery) {
        if (delivery != null) deliveries.lockSlot(delivery.slotId());
    }

    /** Compares an already locked hold with the database clock. */
    public boolean hasExpired(DeliveryView.Snapshot delivery) {
        return !delivery.holdUntil().isAfter(deliveries.databaseTime());
    }

    /** Converts the store's calendar boundaries to their true offsets, including DST changes. */
    public OffsetDateTime localDayStart(LocalDate date) {
        return date.atStartOfDay(ZoneId.of(timeZone)).toOffsetDateTime();
    }

    /** Returns the configured store time zone for date filters. */
    public String timeZone() {
        return timeZone;
    }

    /** Generates rolling store-local windows without overwriting previously configured slots. */
    public void generateWindows() {
        deliveries.generateWindows(timeZone);
    }

    /** Validates saved address ownership, postal format, and service area. */
    private Destination destination(long customer, long id) {
        Address address = accounts.address(customer, id);
        if (address == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Delivery address not found.");
        String province = address.province().strip().toUpperCase(Locale.ROOT);
        if ("ALBERTA".equals(province)) province = "AB";
        String postal = address.postalCode().replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        if (!POSTAL_CODE.matcher(postal).matches()) throw invalid("Enter a valid Canadian postal code.");
        Zone zone = deliveries.zone(province, postal);
        if (zone == null) throw invalid("This postal code is outside our delivery area.");
        return new Destination(zone, address, postal.substring(0, 3) + " " + postal.substring(3));
    }

    /** Reports an address or contact input the shopper can correct. */
    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /** Carries the validated destination, associated service area and normalized postal code. */
    private record Destination(Zone zone, Address address, String postalCode) { }

    /** Holds the selected capacity and order snapshot until checkout commits. */
    public record Reservation(Window window, Address address, String phone, String postalCode, OffsetDateTime holdUntil) {
        /** Returns the fee fixed by the selected delivery window. */
        public BigDecimal fee() {
            return window.fee();
        }
    }
}
