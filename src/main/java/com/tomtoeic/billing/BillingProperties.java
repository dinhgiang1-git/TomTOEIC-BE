package com.tomtoeic.billing;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.billing")
public record BillingProperties(
    String payosClientId,
    String payosApiKey,
    String payosChecksumKey,
    String payosBaseUrl,
    String webhookSecret,
    Boolean stubMode,
    String returnUrl,
    String cancelUrl,
    Integer orderExpiryMinutes,
    Integer freeAiDailyLimit
) {
    public BillingProperties {
        if (payosClientId == null) payosClientId = "";
        if (payosApiKey == null) payosApiKey = "";
        if (payosChecksumKey == null) payosChecksumKey = "";
        if (payosBaseUrl == null || payosBaseUrl.isBlank()) payosBaseUrl = "https://api-merchant.payos.vn";
        if (webhookSecret == null) webhookSecret = "";
        if (returnUrl == null || returnUrl.isBlank()) returnUrl = "http://localhost:3000/nang-cap?status=success";
        if (cancelUrl == null || cancelUrl.isBlank()) cancelUrl = "http://localhost:3000/nang-cap?status=cancel";
        if (orderExpiryMinutes == null || orderExpiryMinutes < 1) orderExpiryMinutes = 30;
        if (freeAiDailyLimit == null || freeAiDailyLimit < 1) freeAiDailyLimit = 5;
    }

    public boolean isLivePayOsConfigured() {
        return !payosClientId.isBlank() && !payosApiKey.isBlank() && !payosChecksumKey.isBlank();
    }

    public boolean isStubModeEnabled() {
        if (stubMode != null) {
            return stubMode;
        }
        return !isLivePayOsConfigured();
    }

    public String effectiveWebhookSecret() {
        if (!webhookSecret.isBlank()) {
            return webhookSecret;
        }
        if (!payosChecksumKey.isBlank()) {
            return payosChecksumKey;
        }
        return "";
    }
}
