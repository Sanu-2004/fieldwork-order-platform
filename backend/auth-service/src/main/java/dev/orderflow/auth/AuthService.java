package dev.orderflow.auth;

import dev.orderflow.common.http.ApiException;
import dev.orderflow.common.security.JwtSettings;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

@Service
class AuthService implements ApplicationRunner {
    private final Accounts accounts;
    private final JdbcTemplate jdbc;
    private final JwtSettings jwt;
    private final String adminEmail;
    private final String adminPassword;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();
    private final String dummyHash = passwords.encode(UUID.randomUUID().toString());

    AuthService(Accounts accounts, JdbcTemplate jdbc, JwtSettings jwt,
                @Value("${app.admin.email}") String adminEmail,
                @Value("${app.admin.password}") String adminPassword) {
        this.accounts = accounts;
        this.jdbc = jdbc;
        this.jwt = jwt;
        this.adminEmail = normalize(adminEmail);
        this.adminPassword = adminPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        checkPasswordLength(adminPassword);
        if (adminPassword.length() < 12) {
            throw new IllegalArgumentException("ADMIN_PASSWORD must have at least 12 characters");
        }
        jdbc.update("""
                INSERT INTO accounts (id, email, name, password_hash, role, created_at)
                VALUES (?, ?, 'Platform Admin', ?, 'ADMIN', now()) ON CONFLICT (email) DO NOTHING
                """, UUID.randomUUID(), adminEmail, passwords.encode(adminPassword));
        if (accounts.findByEmail(adminEmail).orElseThrow().role != Account.Role.ADMIN) {
            throw new IllegalStateException("ADMIN_EMAIL belongs to an existing customer");
        }
    }

    AuthController.UserView register(AuthController.RegisterRequest input) {
        checkPasswordLength(input.password());
        String email = normalize(input.email());
        if (email.equals(adminEmail)) {
            throw new ApiException(HttpStatus.CONFLICT, "An account already uses this email.");
        }
        try {
            return AuthController.UserView.of(accounts.saveAndFlush(
                    new Account(email, input.name().strip(), passwords.encode(input.password()))));
        } catch (DataIntegrityViolationException exception) {
            throw new ApiException(HttpStatus.CONFLICT, "An account already uses this email.");
        }
    }

    AuthController.TokenView login(AuthController.LoginRequest input) {
        checkPasswordLength(input.password());
        Account account = accounts.findByEmail(normalize(input.email())).orElse(null);
        boolean valid = passwords.matches(input.password(), account == null ? dummyHash : account.passwordHash);
        if (account == null || !valid) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Invalid email or password.");
        }
        var token = jwt.issue(account.id, account.role.name());
        return new AuthController.TokenView(token.getTokenValue(), "Bearer", JwtSettings.TOKEN_LIFETIME.toSeconds());
    }

    AuthController.UserView profile(UUID userId) {
        return accounts.findById(userId).map(AuthController.UserView::of)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Account not found."));
    }

    private static String normalize(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    private static void checkPasswordLength(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Password must fit in 72 UTF-8 bytes.");
        }
    }
}
