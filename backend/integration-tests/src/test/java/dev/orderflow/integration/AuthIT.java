package dev.orderflow.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AuthIT extends LivePlatform {
    @Test
    void registersAuthenticatesAndProtectsTheUniqueIdentity() throws Exception {
        var customer = register();
        var user = get("/api/users/me", customer.token(), 200);
        assertThat(user.path("id").asText()).isEqualTo(customer.id());
        assertThat(user.path("email").asText()).isEqualTo(customer.email());
        assertThat(user.path("role").asText()).isEqualTo("CUSTOMER");
        assertThat(user.has("passwordHash")).isFalse();
        post("/api/auth/register", null, Map.of("email", customer.email().toUpperCase(Locale.ROOT),
                "name", "Duplicate", "password", customer.password()), 409);
        post("/api/auth/login", null, Map.of("email", customer.email(), "password", "wrong-password"), 401);
        post("/api/auth/register", null, Map.of("email", "invalid-email", "name", "", "password", "short"), 400);
        assertThat(get("/api/users/me", admin(), 200).path("role").asText()).isEqualTo("ADMIN");
    }
}
