package com.toeic.content.adapters.http;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class MembershipClient {

    public enum EntitlementStatus {
        PRO,
        NOT_PRO,
        UNAVAILABLE
    }

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(3);

    private final HttpClient http;
    private final ObjectMapper json;
    private final String membershipUrl;
    private final String internalKey;

    @Autowired
    public MembershipClient(
            ObjectMapper json,
            @Value("${services.membership-url:http://localhost:8082}") String membershipUrl,
            @Value("${services.internal-key}") String internalKey) {
        this(HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build(), json, membershipUrl, internalKey);
    }

    MembershipClient(HttpClient http, ObjectMapper json, String membershipUrl, String internalKey) {
        this.http = http;
        this.json = json;
        this.membershipUrl = membershipUrl == null ? "" : membershipUrl.replaceAll("/+$", "");
        this.internalKey = internalKey;
    }

    public EntitlementStatus checkEntitlement(UUID userId) {
        if (userId == null || membershipUrl.isBlank()) {
            return EntitlementStatus.UNAVAILABLE;
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create(membershipUrl + "/api/v1/memberships/internal/" + userId))
                    .header("X-Service-Key", internalKey)
                    .timeout(READ_TIMEOUT)
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return EntitlementStatus.UNAVAILABLE;
            }
            JsonNode body = json.readTree(response.body());
            if (body == null || !body.hasNonNull("planCode")) {
                return EntitlementStatus.UNAVAILABLE;
            }
            String planCode = body.get("planCode").asText("");
            if ("PRO".equalsIgnoreCase(planCode)) {
                return EntitlementStatus.PRO;
            }
            if ("FREE".equalsIgnoreCase(planCode)) {
                return EntitlementStatus.NOT_PRO;
            }
            return EntitlementStatus.UNAVAILABLE;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return EntitlementStatus.UNAVAILABLE;
        } catch (Exception ex) {
            return EntitlementStatus.UNAVAILABLE;
        }
    }
}
