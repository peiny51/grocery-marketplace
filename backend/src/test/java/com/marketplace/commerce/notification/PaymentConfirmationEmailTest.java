package com.marketplace.commerce.notification;

import com.marketplace.commerce.api.ShopOrder;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentConfirmationEmailTest {
    /** Renders the real template with the paid totals and escapes names that include markup. */
    @Test
    void rendersBothEmailFormats() {
        var resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        var templates = new SpringTemplateEngine();
        templates.setTemplateResolver(resolver);
        var price = new BigDecimal("3.49");
        var paidAt = OffsetDateTime.parse("2026-11-27T12:00:00-07:00");
        var summary = new ShopOrder.Summary(42, "PAID", new BigDecimal("6.98"), paidAt, paidAt,
                "PREPARING", false, null, null);
        var line = new ShopOrder.Line(7, "Apples <crate>", "APPLES", "{}", price, 2, 8L, false);

        var email = PaymentConfirmationEmail.render(new ShopOrder(summary, List.of(line), null),
                "http://127.0.0.1:8088/account/orders/42", templates);

        assertThat(email.plainText()).contains("Apples <crate>", "2 × CA$3.49 = CA$6.98");
        assertThat(email.html()).contains("Apples &lt;crate&gt;", "SKU APPLES", "CA$6.98", "/account/orders/42")
                .doesNotContain("<crate>");
    }
}
