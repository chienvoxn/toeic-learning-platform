package com.toeic.content.listening.adapters;

import com.toeic.content.listening.core.YoutubeUrl;
import com.toeic.content.listening.core.YoutubeVideoStatusChecker;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public final class YoutubeDataApiChecker implements YoutubeVideoStatusChecker {
    private static final int MAX_BYTES = 64 * 1024;
    private static final int MAX_CACHE_ENTRIES = 1_000;
    private static final Result UNKNOWN = Result.denied(Reason.STATUS_UNKNOWN);
    private final URI endpoint;
    private final String key;
    private final ObjectMapper json;
    private final Clock clock;
    private final Duration readTimeout;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final Map<String, Cached> cache = new LinkedHashMap<>(16, 0.75f, true);

    public YoutubeDataApiChecker(URI endpoint, String key, ObjectMapper json, Clock clock) {
        this(endpoint, key, json, clock, Duration.ofSeconds(5));
    }

    YoutubeDataApiChecker(URI endpoint, String key, ObjectMapper json, Clock clock, Duration readTimeout) {
        this.endpoint = endpoint;
        this.key = key == null ? "" : key;
        this.json = json;
        this.clock = clock;
        this.readTimeout = readTimeout;
    }

    private record Cached(Result result, Instant expiresAt) {}

    @Override
    public Result check(String videoId) {
        if (!YoutubeUrl.validId(videoId) || key.isBlank()) {
            return UNKNOWN;
        }
        synchronized (cache) {
            Cached previous = cache.get(videoId);
            if (previous != null && clock.instant().isBefore(previous.expiresAt())) {
                return previous.result();
            }
        }
        Result result = fetch(videoId);
        synchronized (cache) {
            cache.put(videoId, new Cached(result,
                    clock.instant().plusSeconds(result.reason() == Reason.STATUS_UNKNOWN ? 30 : 3600)));
            if (cache.size() > MAX_CACHE_ENTRIES) {
                cache.remove(cache.keySet().iterator().next());
            }
        }
        return result;
    }

    private Result fetch(String videoId) {
        CompletableFuture<HttpResponse<byte[]>> response = null;
        try {
            URI uri = URI.create(endpoint + "?part=id,status&id=" + videoId
                    + "&key=" + URLEncoder.encode(key, StandardCharsets.UTF_8));
            response = client.sendAsync(HttpRequest.newBuilder(uri).timeout(readTimeout).GET().build(),
                    info -> new BoundedBody());
            HttpResponse<byte[]> received = response.get(readTimeout.toMillis(), TimeUnit.MILLISECONDS);
            return received.statusCode() == 200 ? result(json.readTree(received.body()), videoId) : UNKNOWN;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return UNKNOWN;
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            // The HTTP exception can include the URL and key. Discard it entirely.
            return UNKNOWN;
        } finally {
            if (response != null && !response.isDone()) {
                response.cancel(true);
            }
        }
    }

    private static Result result(JsonNode document, String videoId) {
        JsonNode items = document.path("items");
        if (!items.isArray()) {
            return UNKNOWN;
        }
        if (items.isEmpty()) {
            return Result.denied(Reason.UNAVAILABLE);
        }
        JsonNode item = items.path(0);
        if (!videoId.equals(item.path("id").asText())) {
            return UNKNOWN;
        }
        JsonNode status = item.path("status");
        JsonNode kids = status.path("madeForKids");
        JsonNode embeddable = status.path("embeddable");
        JsonNode privacy = status.path("privacyStatus");
        JsonNode upload = status.path("uploadStatus");
        if (kids.isBoolean() && kids.asBoolean()) {
            return Result.denied(Reason.MADE_FOR_KIDS);
        }
        if (!kids.isBoolean() || !embeddable.isBoolean() || !privacy.isString() || !upload.isString()) {
            return UNKNOWN;
        }
        if (!"processed".equals(upload.asText())
                || !("public".equals(privacy.asText()) || "unlisted".equals(privacy.asText()))) {
            return Result.denied(Reason.UNAVAILABLE);
        }
        return embeddable.asBoolean() ? new Result(true, null) : Result.denied(Reason.NOT_EMBEDDABLE);
    }

    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> chunks) {
            for (ByteBuffer chunk : chunks) {
                if (chunk.remaining() > MAX_BYTES - buffer.size()) {
                    result.completeExceptionally(new IllegalStateException("YouTube response exceeded the size limit"));
                    subscription.cancel();
                    return;
                }
                byte[] bytes = new byte[chunk.remaining()];
                chunk.get(bytes);
                buffer.writeBytes(bytes);
            }
            subscription.request(1);
        }

        @Override
        public void onError(Throwable error) {
            result.completeExceptionally(new IllegalStateException("YouTube response could not be read"));
        }

        @Override
        public void onComplete() {
            result.complete(buffer.toByteArray());
        }
    }
}
