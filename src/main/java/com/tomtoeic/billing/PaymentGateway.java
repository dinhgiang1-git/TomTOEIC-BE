package com.tomtoeic.billing;

import java.time.Instant;

public interface PaymentGateway {

    record CreatePaymentRequest(
        String orderId,
        long orderCode,
        int amountVnd,
        String description,
        String returnUrl,
        String cancelUrl,
        Instant expiresAt
    ) {}

    record CreatePaymentResult(
        String provider,
        String providerOrderCode,
        String checkoutUrl,
        String qrCode,
        boolean stubMode
    ) {}

    record VerifiedWebhook(
        String providerOrderCode,
        Integer amountVnd,
        boolean paid,
        String rawCode
    ) {}

    CreatePaymentResult createPaymentLink(CreatePaymentRequest request);

    VerifiedWebhook verifyWebhook(String rawBody, String headerSignature);

    boolean isStubMode();
}
