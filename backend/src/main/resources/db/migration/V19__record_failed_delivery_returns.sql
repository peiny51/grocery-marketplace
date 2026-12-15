ALTER TABLE order_deliveries
    ADD COLUMN failure_reason VARCHAR(30),
    ADD COLUMN failure_note VARCHAR(500),
    ADD COLUMN failed_at TIMESTAMPTZ,
    ADD COLUMN returned_at TIMESTAMPTZ,
    DROP CONSTRAINT delivery_status_timestamps,
    ADD CONSTRAINT delivery_status_timestamps CHECK (
        (
            failure_reason IS NULL AND failure_note IS NULL AND failed_at IS NULL AND returned_at IS NULL
            AND (
                (delivery_status = 'BOOKED' AND dispatched_at IS NULL AND delivered_at IS NULL)
                OR (delivery_status = 'OUT_FOR_DELIVERY' AND driver_id IS NOT NULL
                    AND dispatched_at IS NOT NULL AND delivered_at IS NULL)
                OR (delivery_status = 'DELIVERED' AND driver_id IS NOT NULL
                    AND dispatched_at IS NOT NULL AND delivered_at IS NOT NULL AND delivered_at >= dispatched_at)
            )
        ) OR (
            driver_id IS NOT NULL AND dispatched_at IS NOT NULL AND delivered_at IS NULL
            AND failure_reason IS NOT NULL
            AND failure_reason IN ('RECIPIENT_UNAVAILABLE', 'ADDRESS_INACCESSIBLE', 'REFUSED', 'OTHER')
            AND failed_at IS NOT NULL AND failed_at >= dispatched_at
            AND (
                (delivery_status = 'FAILED' AND returned_at IS NULL)
                OR (delivery_status = 'RETURNED' AND returned_at IS NOT NULL AND returned_at >= failed_at)
            )
        )
    );
