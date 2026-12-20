package com.cip.controlplane.support;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One Mailpit container per test JVM (test spec 003 section 2): the SMTP server of tenant realms in tests, reachable
 * from Keycloak as {@code mailpit:1025}. Tests read captured email through Mailpit's HTTP API.
 */
public final class MailpitTestServer {

    /** Keep in step with {@code local/docker-compose.yml}. */
    private static final String IMAGE = "axllent/mailpit:v1.35.1";

    public static final String SMTP_HOST = "mailpit";
    public static final int SMTP_PORT = 1025;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final GenericContainer<?> CONTAINER = start();

    /** One captured email. */
    public record Message(String id, String subject, String to, String text) {
    }

    private MailpitTestServer() {
    }

    /** Ensures the container is running (it starts with this class). */
    public static void ensureStarted() {
        CONTAINER.getHost();
    }

    public static void deleteAll() {
        send(HttpRequest.newBuilder(api("/api/v1/messages")).DELETE().build());
    }

    /** Messages sent to {@code address}, newest first, with their text body. */
    public static List<Message> messagesTo(String address) {
        String query = URLEncoder.encode("to:\"" + address + "\"", StandardCharsets.UTF_8);
        JsonNode found = JSON.readTree(send(HttpRequest.newBuilder(api("/api/v1/search?query=" + query)).GET().build()));
        List<Message> messages = new ArrayList<>();
        for (JsonNode summary : found.get("messages")) {
            String id = summary.get("ID").asString();
            JsonNode message = JSON.readTree(send(HttpRequest.newBuilder(api("/api/v1/message/" + id)).GET().build()));
            messages.add(new Message(id, message.get("Subject").asString(), address, message.get("Text").asString()));
        }
        return messages;
    }

    private static GenericContainer<?> start() {
        GenericContainer<?> container = new GenericContainer<>(DockerImageName.parse(IMAGE))
                .withNetwork(TestNetwork.NETWORK)
                .withNetworkAliases(SMTP_HOST)
                .withExposedPorts(8025, SMTP_PORT)
                .waitingFor(Wait.forHttp("/api/v1/info").forPort(8025).forStatusCode(200));
        container.start();
        return container;
    }

    private static URI api(String path) {
        return URI.create("http://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(8025) + path);
    }

    private static String send(HttpRequest request) {
        try {
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("Mailpit returned " + response.statusCode());
            }
            return response.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
