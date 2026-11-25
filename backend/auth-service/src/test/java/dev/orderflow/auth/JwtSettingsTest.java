package dev.orderflow.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.orderflow.common.security.JwtSettings;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtException;

class JwtSettingsTest {
    private final String key = Base64.getEncoder().encodeToString(new byte[32]);
    private final JwtSettings jwt = new JwtSettings("test-platform", key);

    @Test
    void issuedTokenContainsUserRoleAndLifetime() {
        UUID userId = UUID.randomUUID();
        var token = jwt.servletDecoder().decode(jwt.issue(userId, "CUSTOMER").getTokenValue());

        assertThat(token.getSubject()).isEqualTo(userId.toString());
        assertThat(token.getClaimAsStringList("roles")).containsExactly("CUSTOMER");
        assertThat(token.getExpiresAt()).isEqualTo(token.getIssuedAt().plus(JwtSettings.TOKEN_LIFETIME));
    }

    @Test
    void decoderRejectsTokenFromAnotherIssuer() {
        var otherIssuer = new JwtSettings("another-issuer", key);
        var token = otherIssuer.issue(UUID.randomUUID(), "ADMIN").getTokenValue();

        assertThatThrownBy(() -> jwt.servletDecoder().decode(token)).isInstanceOf(JwtException.class);
    }
}
