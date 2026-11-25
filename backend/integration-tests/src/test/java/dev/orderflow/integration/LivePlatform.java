package dev.orderflow.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;

abstract class LivePlatform {
    protected static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private static final Map<String, String> ENV = loadEnv();
    private static final String API = setting("PLATFORM_URL", "http://127.0.0.1:" + setting("API_PORT", "8080"));
    protected static final String KAFKA = setting("KAFKA_BOOTSTRAP_SERVERS", "localhost:" + setting("KAFKA_PORT", "19092"));
    private final List<JsonNode> fixtures = new ArrayList<>();
    private String admin;

    protected static String setting(String name, String fallback) {
        return System.getenv().getOrDefault(name, ENV.getOrDefault(name, fallback));
    }

    private static Map<String, String> loadEnv() {
        var values = new LinkedHashMap<String, String>();
        var file = Path.of(System.getProperty("platform.env"));
        if (!Files.exists(file)) {
            return values;
        }
        try (var lines = Files.lines(file)) {
            lines.filter(line -> !line.isBlank() && !line.startsWith("#") && line.contains("="))
                    .forEach(line -> {
                        var entry = line.split("=", 2);
                        values.put(entry[0], entry[1]);
                    });
        } catch (IOException exception) {
            throw new IllegalStateException("Could not read local platform configuration", exception);
        }
        return values;
    }

    protected Response call(String verb, String path, String token, Object body, String key) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(API + path)).timeout(Duration.ofSeconds(12))
                .header("Accept", "application/json");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        request.method(verb, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        var response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
        JsonNode data = response.headers().firstValue("Content-Type").orElse("").contains("json")
                && !response.body().isBlank() ? JSON.readTree(response.body()) : JSON.missingNode();
        return new Response(verb + " " + path, response.statusCode(), data);
    }

    protected JsonNode get(String path, String token, int status) throws Exception {
        return call("GET", path, token, null, null).expect(status);
    }

    protected JsonNode post(String path, String token, Object body, int status) throws Exception {
        return call("POST", path, token, body, null).expect(status);
    }

    protected Customer register() throws Exception {
        String email = "integration-" + UUID.randomUUID() + "@example.test";
        String password = UUID.randomUUID().toString();
        var user = post("/api/auth/register", null, Map.of("email", email, "name", "Integration Customer",
                "password", password), 201);
        return new Customer(user.path("id").asText(), email, password, signIn(email, password));
    }

    private String signIn(String email, String password) throws Exception {
        String token = post("/api/auth/login", null, Map.of("email", email, "password", password), 200)
                .path("accessToken").asText();
        assertThat(token).isNotBlank();
        return token;
    }

    protected String admin() throws Exception {
        if (admin == null) {
            String password = setting("ADMIN_PASSWORD", "");
            assertThat(password).as("Generate the Compose admin password using the setup script").isNotBlank();
            admin = signIn(setting("ADMIN_EMAIL", "admin@example.test"), password);
        }
        return admin;
    }

    protected JsonNode product(long unitPrice, int available) throws Exception {
        String marker = UUID.randomUUID().toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT);
        var product = post("/api/products", admin(), Map.of("sku", "IT-" + marker, "name", "Integration " + marker,
                "description", "Temporary integration fixture", "unitPriceCents", unitPrice,
                "initialStock", available, "category", "DESK", "imageKey", "MAT"), 201);
        fixtures.add(product);
        return product;
    }

    @AfterEach
    void archiveFixtures() throws Exception {
        for (var product : fixtures) {
            call("PUT", "/api/products/" + product.path("id").asText(), admin, Map.of(
                    "name", product.path("name").asText(), "description", product.path("description").asText(),
                    "unitPriceCents", product.path("unitPriceCents").asLong(), "active", false), null).expect(200);
        }
    }

    protected JsonNode order(Customer customer, JsonNode product, int quantity, String key) throws Exception {
        return call("POST", "/api/orders", customer.token(), Map.of("items",
                List.of(Map.of("productId", product.path("id").asText(), "quantity", quantity))), key).expect(202);
    }

    protected JsonNode orderState(Customer customer, String orderId, String expected) throws Exception {
        String path = "/api/orders/" + orderId;
        await().atMost(Duration.ofSeconds(25)).pollInterval(Duration.ofMillis(275)).untilAsserted(
                () -> assertThat(get(path, customer.token(), 200).path("status").asText()).isEqualTo(expected));
        return get(path, customer.token(), 200);
    }

    protected JsonNode pay(Customer customer, String orderId, String simulation, int status) throws Exception {
        return post("/api/payments", customer.token(), Map.of("orderId", orderId, "simulation", simulation), status);
    }

    protected long stock(JsonNode product) throws Exception {
        return get("/api/products/" + product.path("id").asText() + "/stock", null, 200).path("available").asLong();
    }

    protected JsonNode inbox(Customer customer) throws Exception {
        return get("/api/notifications", customer.token(), 200);
    }

    protected record Customer(String id, String email, String password, String token) {}

    protected record Response(String request, int status, JsonNode body) {
        JsonNode expect(int expected) {
            assertThat(status).as(request).isEqualTo(expected);
            return body;
        }
    }
}
