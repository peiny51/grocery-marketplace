package com.marketplace.commerce.payment;

import com.marketplace.commerce.api.ShopOrder;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.security.Principal;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** Exposes owned customer payment actions and a separately signed provider callback. */
@RestController
@RequestMapping("/api")
public class TestPaymentController {
    private final TestPaymentService payments;
    private final StripeTestGateway stripe;

    /** Receives the test payment service and webhook signature verifier. */
    public TestPaymentController(TestPaymentService payments, StripeTestGateway stripe) {
        this.payments = payments;
        this.stripe = stripe;
    }

    /** Reports whether the development deployment has a configured Stripe test environment. */
    @GetMapping("/customer/payments/options")
    public Map<String, Boolean> options() {
        return Map.of("stripeTest", stripe.available());
    }

    /** Starts the selected provider using the owned order's stored amount. */
    @PostMapping("/customer/orders/{id}/payments")
    public TestPaymentService.PaymentView start(Principal principal, @PathVariable long id, @Valid @RequestBody Start request) {
        return payments.start(principal.getName(), id, request.provider());
    }

    /** Finishes the shopper's own local WeChat simulation with a selected test outcome. */
    @PostMapping("/customer/orders/{id}/payments/{attempt}/wechat")
    public ShopOrder wechat(Principal principal, @PathVariable long id, @PathVariable UUID attempt, @Valid @RequestBody Result request) {
        return payments.simulateWechat(principal.getName(), id, attempt, request.outcome());
    }

    /** Hands off a valid Stripe test event only after verifying its provider signature. */
    @PostMapping("/payments/stripe/webhook")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void webhook(@RequestBody String body, @RequestHeader("Stripe-Signature") String signature) {
        var confirmation = stripe.verify(body, signature);
        if (confirmation != null) payments.confirmStripe(confirmation);
    }

    /** Specifies which test payment provider should start. */
    public record Start(@NotNull TestPaymentService.Provider provider) { }

    /** Carries the outcome chosen in the local test simulator. */
    public record Result(@NotNull TestPaymentService.Outcome outcome) { }
}
