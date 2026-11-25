package dev.orderflow.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import dev.orderflow.common.http.ApiException;
import dev.orderflow.common.security.JwtSettings;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {
    @Mock Accounts accounts;
    @Mock JdbcTemplate jdbc;
    @Mock JwtSettings jwt;
    private AuthService service;

    @BeforeEach
    void setUp() {
        service = new AuthService(accounts, jdbc, jwt, "admin@example.test", "admin-password-for-tests");
    }

    @Test
    void registrationNormalizesIdentityAndPersistsOnlyAHash() {
        when(accounts.saveAndFlush(any(Account.class))).thenAnswer(invocation -> {
            Account account = invocation.getArgument(0);
            assertThat(account.email).isEqualTo("customer@example.test");
            assertThat(account.name).isEqualTo("Customer");
            assertThat(account.passwordHash).isNotEqualTo("my-password-123");
            assertThat(new BCryptPasswordEncoder().matches("my-password-123", account.passwordHash)).isTrue();
            return account;
        });

        var view = service.register(new AuthController.RegisterRequest(
                "CUSTOMER@EXAMPLE.TEST", " Customer ", "my-password-123"));

        assertThat(view.role()).isEqualTo("CUSTOMER");
    }

    @Test
    void registrationReservesTheConfiguredAdminEmail() {
        assertThatThrownBy(() -> service.register(new AuthController.RegisterRequest(
                "ADMIN@EXAMPLE.TEST", "Customer", "my-password-123")))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(accounts, jwt);
    }

    @Test
    void badCredentialsNeverIssueAToken() {
        when(accounts.findByEmail("missing@example.test")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.login(new AuthController.LoginRequest(
                "missing@example.test", "my-password-123")))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(HttpStatus.UNAUTHORIZED));
        verifyNoInteractions(jwt);
    }
}
