package dev.orderflow.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AuthController {
    private final AuthService service;

    AuthController(AuthService service) {
        this.service = service;
    }

    @PostMapping("/api/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    UserView register(@Valid @RequestBody RegisterRequest request) {
        return service.register(request);
    }

    @PostMapping("/api/auth/login")
    TokenView login(@Valid @RequestBody LoginRequest request) {
        return service.login(request);
    }

    @GetMapping("/api/users/me")
    UserView profile(@AuthenticationPrincipal Jwt jwt) {
        return service.profile(UUID.fromString(jwt.getSubject()));
    }

    record RegisterRequest(@NotBlank @Email @Size(max = 254) String email,
                           @NotBlank @Size(max = 100) String name,
                           @NotBlank @Size(min = 12, max = 72) String password) {}

    record LoginRequest(@NotBlank @Email @Size(max = 254) String email,
                        @NotBlank @Size(max = 72) String password) {}

    record UserView(UUID id, String email, String name, String role, Instant createdAt) {
        static UserView of(Account account) {
            return new UserView(account.id, account.email, account.name, account.role.name(), account.createdAt);
        }
    }

    record TokenView(String accessToken, String tokenType, long expiresIn) {}
}
