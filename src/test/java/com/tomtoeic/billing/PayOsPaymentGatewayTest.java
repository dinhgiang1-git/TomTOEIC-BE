package com.tomtoeic.billing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.*;

class PayOsPaymentGatewayTest {
    private final ObjectMapper json = new ObjectMapper();

    private BillingProperties props(String secret, Boolean stubMode) {
        return new BillingProperties("", "", "", null, secret, stubMode, null, null, 30, 5);
    }

    @Test
    void stubFallbackCreatesCheckoutAndVietQrWhenKeysUnset() {
        var gateway = new PayOsPaymentGateway(props("secret", null), json);
        assertThat(gateway.isStubMode()).isTrue();

        var created = gateway.createPaymentLink(new PaymentGateway.CreatePaymentRequest(
            "01JTESTORDER00000000000001",
            123456789L,
            149000,
            "TOMTOEIC PRO_MONTHLY",
            "http://localhost:3000/nang-cap?status=success",
            "http://localhost:3000/nang-cap?status=cancel",
            Instant.parse("2026-12-09T18:00:00Z")
        ));

        assertThat(created.stubMode()).isTrue();
        assertThat(created.provider()).isEqualTo("PAYOS");
        assertThat(created.providerOrderCode()).isEqualTo("123456789");
        assertThat(created.checkoutUrl()).contains("orderCode=123456789").contains("stub=true");
        assertThat(created.qrCode()).startsWith("000201").contains("149000");
    }

    @Test
    void rejectsOrderCreationWhenStubDisabledAndKeysMissing() {
        var gateway = new PayOsPaymentGateway(props("secret", false), json);
        assertThat(gateway.isStubMode()).isFalse();

        assertThatThrownBy(() -> gateway.createPaymentLink(new PaymentGateway.CreatePaymentRequest(
            "01JTESTORDER00000000000001",
            123456789L,
            149000,
            "TOMTOEIC PRO_MONTHLY",
            "http://localhost:3000/nang-cap?status=success",
            "http://localhost:3000/nang-cap?status=cancel",
            Instant.parse("2026-12-09T18:00:00Z")
        )))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void verifiesPayOsCanonicalDataHmacSignature() throws Exception {
        String secret = "payos-checksum-secret-key-for-unit-test";
        var gateway = new PayOsPaymentGateway(props(secret, true), json);

        ObjectNode data = json.createObjectNode()
            .put("orderCode", 987654321L)
            .put("amount", 149000)
            .put("description", "TOMTOEIC PRO_MONTHLY")
            .put("code", "00");
        String sig = PayOsPaymentGateway.signData(data, secret);

        ObjectNode body = json.createObjectNode()
            .put("code", "00")
            .put("desc", "success")
            .put("success", true)
            .put("signature", sig);
        body.set("data", data);

        var verified = gateway.verifyWebhook(body.toString(), null);
        assertThat(verified.providerOrderCode()).isEqualTo("987654321");
        assertThat(verified.amountVnd()).isEqualTo(149000);
        assertThat(verified.paid()).isTrue();
    }

    @Test
    void verifiesRawBodyHeaderHmacSignatureWhenBodySignatureOmitted() throws Exception {
        String secret = "webhook-header-secret-for-unit-test";
        var gateway = new PayOsPaymentGateway(props(secret, true), json);

        ObjectNode data = json.createObjectNode()
            .put("orderCode", 11223344L)
            .put("amount", 349000);
        ObjectNode body = json.createObjectNode()
            .put("code", "00")
            .put("success", true);
        body.set("data", data);
        String raw = body.toString();
        String sig = "sha256=" + PayOsPaymentGateway.hmacSha256Hex(raw, secret);

        var verified = gateway.verifyWebhook(raw, sig);
        assertThat(verified.providerOrderCode()).isEqualTo("11223344");
        assertThat(verified.amountVnd()).isEqualTo(349000);
        assertThat(verified.paid()).isTrue();
    }

    @Test
    void rejectsTamperedPayloadOrInvalidOrMissingSignatureWith401() throws Exception {
        String secret = "payos-checksum-secret-key-for-unit-test";
        var gateway = new PayOsPaymentGateway(props(secret, true), json);

        ObjectNode data = json.createObjectNode()
            .put("orderCode", 987654321L)
            .put("amount", 149000);
        String validSig = PayOsPaymentGateway.signData(data, secret);

        // Tamper amount after signing
        data.put("amount", 990000);
        ObjectNode tampered = json.createObjectNode()
            .put("code", "00")
            .put("success", true)
            .put("signature", validSig);
        tampered.set("data", data);

        assertThatThrownBy(() -> gateway.verifyWebhook(tampered.toString(), null))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.UNAUTHORIZED);

        // Missing signature altogether
        ObjectNode unsigned = json.createObjectNode().put("code", "00").put("success", true);
        unsigned.set("data", data);
        assertThatThrownBy(() -> gateway.verifyWebhook(unsigned.toString(), null))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.UNAUTHORIZED);

        // Missing webhook secret configuration
        var noSecretGateway = new PayOsPaymentGateway(props("", true), json);
        assertThatThrownBy(() -> noSecretGateway.verifyWebhook(tampered.toString(), null))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
            .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void marksFailedPaymentAsNotPaidWhenSignatureValid() throws Exception {
        String secret = "payos-checksum-secret-key-for-unit-test";
        var gateway = new PayOsPaymentGateway(props(secret, true), json);

        ObjectNode data = json.createObjectNode()
            .put("orderCode", 555666L)
            .put("amount", 149000);
        ObjectNode body = json.createObjectNode()
            .put("code", "01")
            .put("success", false)
            .put("signature", PayOsPaymentGateway.signData(data, secret));
        body.set("data", data);

        var verified = gateway.verifyWebhook(body.toString(), null);
        assertThat(verified.paid()).isFalse();
        assertThat(verified.rawCode()).isEqualTo("01");
    }
}
