package com.toeic.interaction.listening.adapters;

import com.toeic.interaction.listening.core.LessonAccessPort;
import com.toeic.interaction.listening.core.ListeningException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class ContentAccessClient implements LessonAccessPort {
    private static final Logger LOG = LoggerFactory.getLogger(ContentAccessClient.class);
    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(3);

    private final ObjectMapper json;
    private final String baseUrl;
    private final String internalKey;
    private final Duration requestTimeout;
    private final HttpClient http;

    @Autowired
    public ContentAccessClient(
            ObjectMapper json,
            @Value("${content.url:http://content-service:8085}") String contentUrl,
            @Value("${services.internal-key:}") String internalKey) {
        this(json, contentUrl, internalKey, DEFAULT_CONNECT_TIMEOUT, DEFAULT_READ_TIMEOUT);
    }

    public ContentAccessClient(
            ObjectMapper json,
            String contentUrl,
            String internalKey,
            Duration connectTimeout,
            Duration requestTimeout) {
        this.json = Objects.requireNonNull(json);
        this.baseUrl = normalizeBaseUrl(contentUrl);
        this.internalKey = internalKey == null ? "" : internalKey;
        this.requestTimeout = Objects.requireNonNull(requestTimeout);
        this.http = HttpClient.newBuilder()
                .connectTimeout(Objects.requireNonNull(connectTimeout))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public void requireAccessible(UUID userId, UUID lessonId) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(lessonId, "lessonId");
        if (internalKey.isBlank() || baseUrl.isEmpty()) {
            LOG.warn("Content access check skipped because internal service key or content URL is missing");
            throw ListeningException.dependencyUnavailable();
        }
        URI target = URI.create(
                baseUrl + "/ms/v1/contents/listening/internal/lessons/" + lessonId + "/access?userId=" + userId);
        HttpRequest request = HttpRequest.newBuilder(target)
                .timeout(requestTimeout)
                .header("X-Service-Key", internalKey)
                .header("Accept", "application/json")
                .GET()
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                LOG.warn("Content access check returned HTTP {} for lesson {}", response.statusCode(), lessonId);
                throw ListeningException.dependencyUnavailable();
            }
            JsonNode payload = json.readTree(response.body());
            if (payload == null || !payload.isObject()) {
                LOG.warn("Content access check returned non-object JSON for lesson {}", lessonId);
                throw ListeningException.dependencyUnavailable();
            }
            JsonNode accessibleNode = payload.get("accessible");
            if (accessibleNode == null || !accessibleNode.isBoolean()) {
                LOG.warn("Content access check missing boolean accessible flag for lesson {}", lessonId);
                throw ListeningException.dependencyUnavailable();
            }
            if (!accessibleNode.asBoolean()) {
                throw ListeningException.notFound("Lesson not found");
            }
        } catch (ListeningException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("Content access check interrupted for lesson {}", lessonId);
            throw ListeningException.dependencyUnavailable();
        } catch (Exception e) {
            LOG.warn("Content access check failed for lesson {} ({})", lessonId, e.getClass().getSimpleName());
            throw ListeningException.dependencyUnavailable();
        }
    }

    private static String normalizeBaseUrl(String contentUrl) {
        if (contentUrl == null) {
            return "";
        }
        String trimmed = contentUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
