package com.tomtoeic.billing;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Record provider counters and estimated VND cost even when downstream response fails schema validation. */
public final class ProviderMeter {
    private static final Logger LOG = LoggerFactory.getLogger(ProviderMeter.class);
    private static final double VND_PER_USD = 26_000.0;
    private static final double HIGH_COST_WARN_VND = 100.0;

    private ProviderMeter() {}

    /** Estimate request cost in VND based on published USD/1M token pricing. */
    public static double estimateVnd(String model, int inputTokens, int outputIncludingReasoning) {
        String normalized = model == null ? "" : model.toLowerCase(Locale.ROOT);
        double inPerMillion;
        double outPerMillion;
        if (normalized.contains("flash-lite")) {
            inPerMillion = 0.10;
            outPerMillion = 0.40;
        } else if (normalized.contains("flash")) {
            inPerMillion = 0.30;
            outPerMillion = 2.50;
        } else if (normalized.contains("gpt-4o-mini") || normalized.contains("4.1-mini") || normalized.contains("5-mini")) {
            inPerMillion = 0.15;
            outPerMillion = 0.60;
        } else if (normalized.contains("nano")) {
            inPerMillion = 0.10;
            outPerMillion = 0.40;
        } else if (normalized.contains("gpt-4o") || normalized.contains("gpt-4.1") || normalized.contains("pro")) {
            inPerMillion = 2.50;
            outPerMillion = 10.00;
        } else {
            inPerMillion = 0.15;
            outPerMillion = 0.60;
        }
        return ((inputTokens * inPerMillion) + (outputIncludingReasoning * outPerMillion)) * VND_PER_USD / 1_000_000.0;
    }

    public static JsonNode record(String feature, String model, JsonNode tree) {
        if (tree == null) return null;
        boolean gemini = tree.has("usageMetadata");
        var usage = tree.path(gemini ? "usageMetadata" : "usage");
        if (usage.isObject()) {
            boolean decisions = usage.has("total_input_tokens");
            int input = usage.path(decisions ? "total_input_tokens" : gemini ? "promptTokenCount" : "input_tokens").asInt();
            int output = usage.path(decisions ? "total_output_tokens" : gemini ? "candidatesTokenCount" : "output_tokens").asInt();
            int thinking = gemini
                ? usage.path("thoughtsTokenCount").asInt()
                : usage.path("output_tokens_details").path("reasoning_tokens").asInt();
            int cached = gemini
                ? usage.path("cachedContentTokenCount").asInt()
                : usage.path("input_tokens_details").path("cached_tokens").asInt();
            int billedOutput = gemini ? output + thinking : output;
            double estimatedVnd = estimateVnd(model, Math.max(0, input - cached), billedOutput);
            LOG.info(
                "ai_usage feature={} model={} input={} cached={} outputIncludingReasoning={} reasoning={} estimatedVnd={}",
                feature, model, input, cached, billedOutput, thinking, String.format(Locale.ROOT, "%.2f", estimatedVnd)
            );
            if (estimatedVnd >= HIGH_COST_WARN_VND) {
                LOG.warn(
                    "ai_cost_guardrail feature={} model={} estimatedVnd={} exceeds threshold={}",
                    feature, model, String.format(Locale.ROOT, "%.2f", estimatedVnd), HIGH_COST_WARN_VND
                );
            }
        }
        return tree;
    }
}
