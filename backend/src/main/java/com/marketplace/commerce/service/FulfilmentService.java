package com.marketplace.commerce.service;

import com.marketplace.admin.StaffMapper;
import com.marketplace.commerce.api.DriverDelivery;
import com.marketplace.commerce.persistence.CommerceMapper;
import com.marketplace.commerce.persistence.FulfilmentMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Enforces dispatch assignment and delivery progress independently of shopping and payment. */
@Service
public class FulfilmentService {
    private final FulfilmentMapper fulfilment;
    private final CommerceMapper orders;
    private final StaffMapper staff;

    /** Receives the mappers used for assignment and scoped driver reads. */
    public FulfilmentService(FulfilmentMapper fulfilment, CommerceMapper orders, StaffMapper staff) {
        this.fulfilment = fulfilment;
        this.orders = orders;
        this.staff = staff;
    }

    /** Returns a page of the current employee's paid, assigned deliveries. */
    public DriverDelivery.Page assigned(String driver, int page) {
        var rows = fulfilment.assigned(driver, (page - 1L) * 20);
        boolean hasNext = rows.size() > 20;
        return new DriverDelivery.Page(hasNext ? rows.subList(0, 20) : rows, hasNext);
    }

    /** Returns one assigned stop from a consistent snapshot, including contact and packed items. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public DriverDelivery detail(String driver, long id) {
        return loadStop(driver, id);
    }

    /** Assigns an enabled driver before dispatch and accepts repeat assignment of the same employee. */
    @Transactional
    public DriverDelivery.Driver assign(long orderId, long driverId) {
        var order = orders.lockAdminOrder(orderId);
        if (order == null) throw missing();
        var assignment = fulfilment.lockAssignment(orderId);
        if (!"PAID".equals(order.status()) || assignment == null) throw conflict("Assign a paid delivery order.");
        if (java.util.Objects.equals(assignment.driverId(), driverId)) return fulfilment.currentDriver(orderId);
        if (!"BOOKED".equals(assignment.status())) throw conflict("This delivery has already started.");
        if (!staff.activeDriver(driverId)) throw conflict("Choose an enabled delivery employee.");
        fulfilment.assign(orderId, driverId);
        return fulfilment.currentDriver(orderId);
    }

    /** Advances only an assigned stop, rejecting skipped states and preserving transition timestamps. */
    @Transactional
    public DriverDelivery advance(String driver, long id, Target target) {
        var assignment = fulfilment.lockDriverStop(driver, id);
        if (assignment == null) throw missing();
        if (!target.name().equals(assignment.status())) {
            String required = target == Target.OUT_FOR_DELIVERY ? "BOOKED" : "OUT_FOR_DELIVERY";
            if (!required.equals(assignment.status())) throw conflict("This delivery cannot move to that status yet.");
            fulfilment.advance(id, target.name());
        }
        return loadStop(driver, id);
    }

    /** Records a failed handoff only for the assigned driver after departure. */
    @Transactional
    public DriverDelivery reportFailure(String driver, long id, DriverDelivery.FailureReason reason, String note) {
        var assignment = fulfilment.lockDriverStop(driver, id);
        if (assignment == null) throw missing();
        if ("FAILED".equals(assignment.status()) || "RETURNED".equals(assignment.status())) return loadStop(driver, id);
        if (!"OUT_FOR_DELIVERY".equals(assignment.status())) throw conflict("Only an active delivery can be reported as failed.");
        String comment = note == null || note.isBlank() ? null : note.strip();
        fulfilment.fail(id, reason.name(), comment);
        return loadStop(driver, id);
    }

    /** Confirms return to the store after an unsuccessful delivery, keeping the first return timestamp. */
    @Transactional
    public void confirmStoreReturn(long id) {
        var order = orders.lockAdminOrder(id);
        if (order == null) throw missing();
        var assignment = fulfilment.lockAssignment(id);
        if (assignment == null || !"PAID".equals(order.status())) {
            throw conflict("Only a paid delivery can be returned to the store.");
        }
        if ("RETURNED".equals(assignment.status())) return;
        if (!"FAILED".equals(assignment.status())) throw conflict("Report the failed delivery before confirming a return.");
        fulfilment.returnToStore(id);
    }

    /** Builds the restricted delivery view after verifying current assignment. */
    private DriverDelivery loadStop(String driver, long id) {
        var stop = fulfilment.stop(driver, id);
        if (stop == null) throw missing();
        var contact = fulfilment.contact(driver, id);
        if (contact == null) throw missing();
        return new DriverDelivery(stop, contact.phone(), contact.lineOne(), contact.lineTwo(), fulfilment.items(driver, id),
                fulfilment.driverFailure(driver, id));
    }

    /** Hides the existence of stops beyond the caller's assigned work. */
    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Delivery not found.");
    }

    /** Reports an invalid transition or assignment. */
    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    /** Enumerates the next states a delivery employee can submit. */
    public enum Target { OUT_FOR_DELIVERY, DELIVERED }
}
