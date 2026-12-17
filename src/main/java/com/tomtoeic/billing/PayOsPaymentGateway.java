package com.tomtoeic.billing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class PayOsPaymentGateway implements PaymentGateway {
    private static final Logger log = LoggerFactory.getLogger(PayOsPaymentGateway.class);
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final BillingProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public PayOsPaymentGateway(BillingProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    }

    @Override
    public boolean isStubMode() {
        return properties.isStubModeEnabled();
    }

    @Override
    public CreatePaymentResult createPaymentLink(CreatePaymentRequest request) {
        if (!properties.isStubModeEnabled() && properties.isLivePayOsConfigured()) {
            return createLivePayOsLink(request);
        }
        if (!properties.isStubModeEnabled()) {
            throw new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Cổng thanh toán PayOS chưa được cấu hình."
            );
        }
        return createStubLink(request);
    }

    private CreatePaymentResult createStubLink(CreatePaymentRequest request) {
        String providerOrderCode = String.valueOf(request.orderCode());
        String separator = request.returnUrl().contains("?") ? "&" : "?";
        String checkoutUrl = request.returnUrl() + separator + "orderCode=" + providerOrderCode + "&stub=true";
        String amountStr = String.valueOf(request.amountVnd());
        String amountField = String.format("54%02d%s", amountStr.length(), amountStr);
        String ref = "TOM" + providerOrderCode;
        if (ref.length() > 25) {
            ref = ref.substring(0, 25);
        }
        String addData = String.format("08%02d%s", ref.length(), ref);
        String qrCode = "00020101021238570010A000000727012700069704220113TOMTOEICSTUB0208QRIBFTTA5303704"
            + amountField + "5802VN62" + String.format("%02d", addData.length()) + addData + "6304STUB";
        return new CreatePaymentResult("PAYOS", providerOrderCode, checkoutUrl, qrCode, true);
    }

    private CreatePaymentResult createLivePayOsLink(CreatePaymentRequest request) {
        String description = truncate(request.description(), 25);
        String signaturePayload = "amount=" + request.amountVnd()
            + "&cancelUrl=" + request.cancelUrl()
            + "&description=" + description
            + "&orderCode=" + request.orderCode()
            + "&returnUrl=" + request.returnUrl();
        String signature = hmacSha256Hex(signaturePayload, properties.payosChecksumKey());

        ObjectNode payload = objectMapper.createObjectNode()
            .put("orderCode", request.orderCode())
            .put("amount", request.amountVnd())
            .put("description", description)
            .put("returnUrl", request.returnUrl())
            .put("cancelUrl", request.cancelUrl())
            .put("expiredAt", request.expiresAt().getEpochSecond())
            .put("signature", signature);

        try {
            String endpoint = properties.payosBaseUrl().replaceAll("/+$", "") + "/v2/payment-requests";
            HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .header("x-client-id", properties.payosClientId())
                .header("x-api-key", properties.payosApiKey())
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8))
                .build();

            HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("BILLING_AUDIT event=payos_create_link_failed orderCode={} httpStatus={}", request.orderCode(), response.statusCode());
                throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Không thể khởi tạo phiên thanh toán PayOS."
                );
            }
            JsonNode root = objectMapper.readTree(response.body());
            String payOsCode = root.path("code").asText("");
            if (!"00".equals(payOsCode)) {
                log.warn("BILLING_AUDIT event=payos_create_link_rejected orderCode={} payosCode={}", request.orderCode(), payOsCode);
                throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "PayOS từ chối tạo đơn thanh toán."
                );
            }
            JsonNode data = root.path("data");
            String checkoutUrl = data.path("checkoutUrl").asText("");
            String qrCode = data.path("qrCode").asText("");
            if (checkoutUrl.isBlank() && qrCode.isBlank()) {
                log.warn("BILLING_AUDIT event=payos_create_link_incomplete orderCode={}", request.orderCode());
                throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Phản hồi PayOS thiếu thông tin thanh toán."
                );
            }
            return new CreatePaymentResult("PAYOS", String.valueOf(request.orderCode()), checkoutUrl, qrCode, false);
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("BILLING_AUDIT event=payos_create_link_error orderCode={} errorType={}", request.orderCode(), ex.getClass().getSimpleName());
            throw new ResponseStatusException(
                HttpStatus.BAD_GATEWAY,
                "Lỗi kết nối tới cổng thanh toán PayOS."
            );
        }
    }

    @Override
    public VerifiedWebhook verifyWebhook(String rawBody, String headerSignature) {
        String secret = properties.effectiveWebhookSecret();
        if (secret == null || secret.isBlank()) {
            log.warn("BILLING_AUDIT event=payos_webhook_rejected reason=missing_secret");
            throw new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Chưa cấu hình khóa xác thực webhook."
            );
        }
        if (rawBody == null || rawBody.isBlank()) {
            log.warn("BILLING_AUDIT event=payos_webhook_rejected reason=empty_body");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nội dung webhook trống.");
        }

        final JsonNode root;
        try {
            root = objectMapper.readTree(rawBody);
        } catch (Exception ex) {
            log.warn("BILLING_AUDIT event=payos_webhook_rejected reason=invalid_json");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "JSON webhook không hợp lệ.");
        }

        if (!root.isObject()) {
            log.warn("BILLING_AUDIT event=payos_webhook_rejected reason=non_object_json");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "JSON webhook phải là object.");
        }

        JsonNode data = root.path("data");
        String bodySignature = root.path("signature").asText("").trim();

        boolean signatureValid;
        boolean verifiedByHeaderWholeBody = false;
        if (!bodySignature.isBlank()) {
            if (!data.isObject()) {
                log.warn("BILLING_AUDIT event=payos_webhook_rejected reason=missing_data_object");
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Chữ ký webhook không hợp lệ.");
            }
            String canonical = canonicalDataString(data);
            String expected = hmacSha256Hex(canonical, secret);
            signatureValid = constantTimeHexEquals(expected, bodySignature);
            if (!signatureValid) {
                log.warn("BILLING_AUDIT event=payos_webhook_rejected reason=invalid_body_signature");
            }
        } else if (headerSignature != null && !headerSignature.isBlank()) {
            String normalizedHeader = headerSignature.trim();
            if (normalizedHeader.toLowerCase(Locale.ROOT).startsWith("sha256=")) {
                normalizedHeader = normalizedHeader.substring("sha256=".length()).trim();
            }
            String expected = hmacSha256Hex(rawBody, secret);
            signatureValid = constantTimeHexEquals(expected, normalizedHeader);
            verifiedByHeaderWholeBody = signatureValid;
            if (!signatureValid) {
                log.warn("BILLING_AUDIT event=payos_webhook_rejected reason=invalid_header_signature");
            }
        } else {
            log.warn("BILLING_AUDIT event=payos_webhook_rejected reason=missing_signature");
            signatureValid = false;
        }

        if (!signatureValid) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Chữ ký webhook không hợp lệ.");
        }

        if (!data.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Webhook thiếu trường data.");
        }

        JsonNode orderCodeNode = data.get("orderCode");
        String orderCode = orderCodeNode == null || orderCodeNode.isNull() ? "" : orderCodeNode.asText("").trim();
        if (orderCode.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Webhook thiếu mã đơn hàng.");
        }

        Integer amountVnd = null;
        JsonNode amountNode = data.get("amount");
        if (amountNode != null && !amountNode.isNull()) {
            if (!amountNode.canConvertToInt()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Số tiền webhook không hợp lệ.");
            }
            amountVnd = amountNode.asInt();
        }

        String dataCode = data.path("code").asText("").trim();
        String rootCode = root.path("code").asText("").trim();
        String rawCode = !dataCode.isBlank() ? dataCode : rootCode;
        boolean paid;
        if (verifiedByHeaderWholeBody) {
            boolean successFlag = !root.has("success") || root.path("success").asBoolean(false);
            paid = successFlag && "00".equals(rawCode);
        } else {
            // PayOS body signature signs ONLY canonical `data`.
            // Strictly derive payment success from signed `data.code`, never letting unsigned root fields promote it.
            paid = "00".equals(dataCode);
        }

        return new VerifiedWebhook(orderCode, amountVnd, paid, rawCode);
    }

    public static String canonicalDataString(JsonNode dataObject) {
        TreeMap<String, String> sorted = new TreeMap<>();
        for (Map.Entry<String, JsonNode> entry : dataObject.properties()) {
            JsonNode value = entry.getValue();
            String formatted;
            if (value == null || value.isNull() || value.isMissingNode()) {
                formatted = "";
            } else if (value.isTextual()) {
                formatted = value.asText();
            } else if (value.isValueNode()) {
                formatted = value.asText();
            } else {
                formatted = value.toString();
            }
            sorted.put(entry.getKey(), formatted);
        }
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            if (!first) sb.append('&');
            first = false;
            sb.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return sb.toString();
    }

    public static String signData(JsonNode dataObject, String secret) {
        return hmacSha256Hex(canonicalDataString(dataObject), secret);
    }

    public static String hmacSha256Hex(String message, String secret) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            byte[] digest = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("Không thể tính chữ ký HMAC-SHA256.", ex);
        }
    }

    private static boolean constantTimeHexEquals(String expectedLowerHex, String providedHex) {
        if (providedHex == null || providedHex.length() != expectedLowerHex.length()) {
            return false;
        }
        byte[] expectedBytes = expectedLowerHex.getBytes(StandardCharsets.UTF_8);
        byte[] providedBytes = providedHex.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expectedBytes, providedBytes);
    }

    private static String truncate(String value, int maxLen) {
        if (value == null) return "";
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }
}
