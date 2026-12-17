package com.tomtoeic.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.tomtoeic.grammar.GeminiGrammarTranslationAi;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class LlmClientTest {

    private static Clock mutableClock(AtomicReference<Instant> now) {
        return new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
    }

    @Test
    void validatesModelsAndBuildsGeminiUriWithoutThrowingOnMalformedNames() {
        assertThat(LlmClient.isValidGeminiModel("gemini-2.5-flash-lite")).isTrue();
        assertThat(LlmClient.geminiGenerateUri("gemini-2.5-flash-lite")).isNotNull();
        assertThat(LlmClient.geminiGenerateUri("bad model with spaces")).isNull();
        assertThat(LlmClient.geminiGenerateUri("../evil")).isNull();
        assertThat(LlmClient.geminiGenerateUri("")).isNull();
        assertThat(LlmClient.geminiGenerateUri(null)).isNull();

        // Constructing GeminiGrammarTranslationAi with invalid model name must never crash startup.
        GeminiGrammarTranslationAi ai = new GeminiGrammarTranslationAi(new ObjectMapper(), true, "test-key", "invalid model name");
        assertThat(ai.available()).isFalse();
    }

    @Test
    void circuitBreakerOpensAfterConsecutiveFailuresAndRecoversAfterCooldown() throws Exception {
        AtomicInteger status = new AtomicInteger(503);
        AtomicInteger hits = new AtomicInteger(0);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/llm", exchange -> {
            hits.incrementAndGet();
            byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status.get(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-17T08:00:00Z"));
            LlmClient client = new LlmClient(5, Duration.ofSeconds(30), mutableClock(now));
            URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/llm");
            byte[] payload = "{}".getBytes(StandardCharsets.UTF_8);

            for (int i = 0; i < 5; i++) {
                assertThat(client.postJson("gemini", "TEST", endpoint, Map.of(), payload, Duration.ofSeconds(2), 4096)).isEmpty();
            }
            assertThat(hits.get()).isEqualTo(5);
            assertThat(client.isCircuitOpen("gemini")).isTrue();

            // While circuit is open, requests fail fast without hitting the network.
            assertThat(client.postJson("gemini", "TEST", endpoint, Map.of(), payload, Duration.ofSeconds(2), 4096)).isEmpty();
            assertThat(hits.get()).isEqualTo(5);

            // Advance past cooldown -> half-open probe succeeds and closes circuit.
            status.set(200);
            now.set(now.get().plusSeconds(31));
            Optional<byte[]> ok = client.postJson("gemini", "TEST", endpoint, Map.of(), payload, Duration.ofSeconds(2), 4096);
            assertThat(ok).isPresent();
            assertThat(hits.get()).isEqualTo(6);
            assertThat(client.isCircuitOpen("gemini")).isFalse();
        } finally {
            server.stop(0);
        }
    }
}
