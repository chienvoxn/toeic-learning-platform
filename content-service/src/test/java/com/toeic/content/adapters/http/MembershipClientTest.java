package com.toeic.content.adapters.http;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sun.net.httpserver.HttpServer;
import com.toeic.content.adapters.http.MembershipClient.EntitlementStatus;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class MembershipClientTest {

    private HttpServer server;
    private MembershipClient client;
    private final AtomicInteger statusCode = new AtomicInteger(200);
    private final AtomicReference<String> responseBody = new AtomicReference<>("{\"planCode\":\"FREE\"}");
    private final AtomicReference<String> receivedServiceKey = new AtomicReference<>();
    private final AtomicReference<String> receivedPath = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/", exchange -> {
            receivedServiceKey.set(exchange.getRequestHeaders().getFirst("X-Service-Key"));
            receivedPath.set(exchange.getRequestURI().getPath());
            byte[] bytes = responseBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(statusCode.get(), bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        String baseUrl = "http://localhost:" + server.getAddress().getPort();
        client = new MembershipClient(new ObjectMapper(), baseUrl, "test-internal-key");
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void returnsProWhenPlanCodeIsProAndSendsServiceKey() {
        UUID userId = UUID.randomUUID();
        statusCode.set(200);
        responseBody.set("{\"planCode\":\"PRO\",\"maxPracticePerDay\":999}");

        assertEquals(EntitlementStatus.PRO, client.checkEntitlement(userId));
        assertEquals("test-internal-key", receivedServiceKey.get());
        assertEquals("/api/v1/memberships/internal/" + userId, receivedPath.get());
    }

    @Test
    void returnsNotProWhenPlanCodeIsFree() {
        statusCode.set(200);
        responseBody.set("{\"planCode\":\"FREE\",\"maxPracticePerDay\":10}");

        assertEquals(EntitlementStatus.NOT_PRO, client.checkEntitlement(UUID.randomUUID()));
    }

    @Test
    void returnsUnavailableOn404NeverNotPro() {
        statusCode.set(404);
        responseBody.set("{\"error\":\"not found\"}");

        assertEquals(EntitlementStatus.UNAVAILABLE, client.checkEntitlement(UUID.randomUUID()));
    }

    @Test
    void returnsUnavailableOn500() {
        statusCode.set(500);
        responseBody.set("error");

        assertEquals(EntitlementStatus.UNAVAILABLE, client.checkEntitlement(UUID.randomUUID()));
    }

    @Test
    void returnsUnavailableOnMalformedJsonOrMissingPlanCode() {
        statusCode.set(200);
        responseBody.set("{not-json");
        assertEquals(EntitlementStatus.UNAVAILABLE, client.checkEntitlement(UUID.randomUUID()));

        responseBody.set("{\"maxPracticePerDay\":10}");
        assertEquals(EntitlementStatus.UNAVAILABLE, client.checkEntitlement(UUID.randomUUID()));

        responseBody.set("{\"planCode\":\"UNKNOWN\"}");
        assertEquals(EntitlementStatus.UNAVAILABLE, client.checkEntitlement(UUID.randomUUID()));
    }

    @Test
    void returnsUnavailableWhenServerIsUnreachable() {
        MembershipClient unreachable = new MembershipClient(new ObjectMapper(), "http://127.0.0.1:1", "k");
        assertEquals(EntitlementStatus.UNAVAILABLE, unreachable.checkEntitlement(UUID.randomUUID()));
    }
}
