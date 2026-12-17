package com.tomtoeic.common;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Shared LLM HTTP transport with strict URI/model validation, streaming response size cap,
 * and a lightweight per-provider failure-window circuit breaker so provider outages fail fast
 * to heuristic fallback instead of blocking Tomcat request threads.
 */
@Component
public class LlmClient {
    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);

    public static final URI OPENAI_RESPONSES_URI = URI.create("https://api.openai.com/v1/responses");
    public static final URI GEMINI_DECISIONS_URI = URI.create("https://generativelanguage.googleapis.com/v1beta/decisions");
    private static final Pattern GEMINI_MODEL_PATTERN = Pattern.compile("gemini-[a-zA-Z0-9.-]{1,100}");
    private static final Pattern GENERIC_MODEL_PATTERN = Pattern.compile("[a-zA-Z0-9._-]{1,100}");

    private static final HttpClient SHARED_HTTP = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(4))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build();

    private static final LlmClient SHARED_DEFAULT = new LlmClient(5, Duration.ofSeconds(30), Clock.systemUTC());

    private final HttpClient http;
    private final int failureThreshold;
    private final Duration openDuration;
    private final Clock clock;
    private final ConcurrentHashMap<String, BreakerState> breakers = new ConcurrentHashMap<>();

    @Autowired
    public LlmClient(
        @Value("${app.llm.circuit-failure-threshold:5}") int failureThreshold,
        @Value("${app.llm.circuit-open-seconds:30}") long openSeconds
    ) {
        this(failureThreshold, Duration.ofSeconds(Math.max(1L, openSeconds)), Clock.systemUTC());
    }

    public LlmClient(int failureThreshold, Duration openDuration, Clock clock) {
        this.http = SHARED_HTTP;
        this.failureThreshold = Math.max(1, failureThreshold);
        this.openDuration = openDuration == null || openDuration.isNegative() ? Duration.ofSeconds(30) : openDuration;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public static LlmClient sharedDefault() {
        return SHARED_DEFAULT;
    }

    /** Creates an LlmClient reusing the shared HttpClient with isolated circuit-breaker state (useful for unit tests). */
    public static LlmClient newIsolated() {
        return new LlmClient(5, Duration.ofSeconds(30), Clock.systemUTC());
    }

    public static boolean isValidGeminiModel(String model) {
        return model != null && GEMINI_MODEL_PATTERN.matcher(model).matches();
    }

    public static boolean isValidModel(String model) {
        return model != null && GENERIC_MODEL_PATTERN.matcher(model).matches();
    }

    /** Safely builds a Gemini generateContent URI without throwing on malformed model names. */
    public static URI geminiGenerateUri(String model) {
        if (!isValidGeminiModel(model)) return null;
        return URI.create("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent");
    }

    public boolean isCircuitOpen(String provider) {
        BreakerState state = breakers.get(normalizeProvider(provider));
        return state != null && state.isOpen(clock.instant());
    }

    public void resetCircuit(String provider) {
        breakers.remove(normalizeProvider(provider));
    }

    public void resetAllCircuits() {
        breakers.clear();
    }

    public Optional<byte[]> postJson(
        String provider,
        String feature,
        URI endpoint,
        Map<String, String> headers,
        byte[] body,
        Duration timeout,
        int maxResponseBytes
    ) {
        if (endpoint == null) return Optional.empty();
        String key = normalizeProvider(provider);
        Instant now = clock.instant();
        BreakerState breaker = breakers.computeIfAbsent(key, k -> new BreakerState());
        if (breaker.isOpen(now)) {
            log.debug("llm.circuit_open provider={} feature={}", key, feature);
            return Optional.empty();
        }

        CompletableFuture<HttpResponse<byte[]>> future = null;
        try {
            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder(endpoint)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
            if (headers != null) {
                headers.forEach(reqBuilder::header);
            }
            HttpRequest request = reqBuilder.build();
            future = http.sendAsync(request, info -> new BoundedBody(maxResponseBytes));
            HttpResponse<byte[]> response = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            int status = response.statusCode();
            if (status == 200) {
                breaker.recordSuccess();
                return Optional.of(response.body());
            }
            if (status == 429 || status >= 500) {
                boolean opened = breaker.recordFailure(clock.instant(), failureThreshold, openDuration);
                log.warn("llm.provider_unavailable provider={} feature={} http={}{}",
                    key, feature, status, opened ? " circuit=OPEN" : "");
            } else {
                log.warn("llm.provider_rejected provider={} feature={} http={}", key, feature, status);
            }
            return Optional.empty();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception ex) {
            boolean opened = breaker.recordFailure(clock.instant(), failureThreshold, openDuration);
            log.warn("llm.provider_error provider={} feature={} cause={}{}",
                key, feature, ex.getClass().getSimpleName(), opened ? " circuit=OPEN" : "");
            return Optional.empty();
        } finally {
            if (future != null && !future.isDone()) {
                future.cancel(true);
            }
        }
    }

    private static String normalizeProvider(String provider) {
        return provider == null || provider.isBlank() ? "default" : provider.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static final class BreakerState {
        private int consecutiveFailures;
        private Instant openUntil;

        synchronized boolean isOpen(Instant now) {
            return openUntil != null && now.isBefore(openUntil);
        }

        synchronized void recordSuccess() {
            consecutiveFailures = 0;
            openUntil = null;
        }

        synchronized boolean recordFailure(Instant now, int threshold, Duration openDuration) {
            consecutiveFailures++;
            if (consecutiveFailures >= threshold) {
                openUntil = now.plus(openDuration);
                return true;
            }
            return false;
        }
    }

    public static class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int maxBytes;
        public final CompletableFuture<byte[]> body = new CompletableFuture<>();
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private Flow.Subscription subscription;

        public BoundedBody(int maxBytes) {
            this.maxBytes = maxBytes;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return body;
        }

        @Override
        public void onSubscribe(Flow.Subscription s) {
            this.subscription = s;
            s.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> chunks) {
            for (var b : chunks) {
                if (out.size() + b.remaining() > maxBytes) {
                    subscription.cancel();
                    body.completeExceptionally(new IllegalArgumentException("Provider response too large"));
                    return;
                }
                byte[] bytes = new byte[b.remaining()];
                b.get(bytes);
                out.writeBytes(bytes);
            }
            subscription.request(1);
        }

        @Override
        public void onError(Throwable e) {
            body.completeExceptionally(e);
        }

        @Override
        public void onComplete() {
            body.complete(out.toByteArray());
        }
    }
}
