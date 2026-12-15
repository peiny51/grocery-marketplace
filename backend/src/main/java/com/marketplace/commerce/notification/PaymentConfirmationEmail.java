package com.marketplace.commerce.notification;

import com.marketplace.commerce.api.DeliveryView;
import com.marketplace.commerce.api.ShopOrder;
import java.math.BigDecimal;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.stream.Collectors;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

/** Builds the English HTML and plain-text versions from the saved order. */
record PaymentConfirmationEmail(String subject, String plainText, String html) {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE, MMMM d, uuuu", Locale.CANADA);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a z", Locale.CANADA);

    /** Formats an order's original items, agreed fulfilment, and paid total for the account holder. */
    static PaymentConfirmationEmail render(ShopOrder order, String orderUrl, TemplateEngine templates) {
        long orderId = order.summary().id();
        String subject = "We received order #" + orderId;
        String fulfilment = fulfilment(order.delivery());
        BigDecimal deliveryFee = order.delivery() == null ? BigDecimal.ZERO : order.delivery().fee();
        BigDecimal total = order.summary().total();
        BigDecimal subtotal = total.subtract(deliveryFee);
        // Prepare formatted lines once for both versions of the same message.
        var lines = order.items().stream().map(line -> new Line(line.productName(), line.skuCode(), line.quantity(),
                cad(line.unitPrice()), cad(line.unitPrice().multiply(BigDecimal.valueOf(line.quantity()))))).toList();
        String items = lines.stream().map(Line::plainText).collect(Collectors.joining(System.lineSeparator()));
        String plain = """
                %s
                Test payment confirmed. No funds were charged.
                %s

                %s
                Subtotal: %s
                Delivery fee: %s
                Order total: %s

                View order: %s
                """.formatted(subject, fulfilment, items,
                cad(subtotal), cad(deliveryFee), cad(total), orderUrl);
        var context = new Context(Locale.CANADA);
        context.setVariable("subject", subject);
        context.setVariable("fulfilment", fulfilment);
        context.setVariable("step", order.delivery() == null ? "Ready for pickup" : "Out for delivery");
        context.setVariable("lines", lines);
        context.setVariable("subtotal", cad(subtotal));
        context.setVariable("deliveryFee", cad(deliveryFee));
        context.setVariable("total", cad(total));
        context.setVariable("orderUrl", orderUrl);
        return new PaymentConfirmationEmail(subject, plain, templates.process("mail/payment-confirmation", context));
    }

    /** Carries an item and its formatted prices to both email variants. */
    public record Line(String name, String sku, int quantity, String unitPrice, String amount) {
        /** Renders the item as a single readable line for plain-text email clients. */
        String plainText() {
            return "%s (SKU %s) · %d × %s = %s".formatted(name, sku, quantity, unitPrice, amount);
        }
    }

    /** Formats the booked window in the store's time zone without including the street address or phone. */
    private static String fulfilment(DeliveryView.Snapshot delivery) {
        if (delivery == null) return "Store pickup. Check your order for pickup status.";
        ZoneId zone = ZoneId.of(delivery.timeZone());
        var start = delivery.startsAt().atZoneSameInstant(zone);
        var end = delivery.endsAt().atZoneSameInstant(zone);
        return "Delivery to %s, %s on %s, %s to %s."
                .formatted(delivery.city(), delivery.province(), DAY.format(start), TIME.format(start), TIME.format(end));
    }

    /** Renders an exact order amount in Canadian dollars. */
    private static String cad(BigDecimal amount) {
        return "CA$" + amount.setScale(2).toPlainString();
    }
}
