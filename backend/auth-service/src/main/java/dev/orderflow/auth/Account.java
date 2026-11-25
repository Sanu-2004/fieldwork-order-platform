package dev.orderflow.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "accounts")
class Account {
    @Id
    UUID id;
    @Column(nullable = false, length = 254)
    String email;
    @Column(nullable = false, length = 100)
    String name;
    @Column(nullable = false, length = 60)
    String passwordHash;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    Role role;
    @Column(nullable = false)
    Instant createdAt;

    protected Account() {}

    Account(String email, String name, String passwordHash) {
        this.id = UUID.randomUUID();
        this.email = email;
        this.name = name;
        this.passwordHash = passwordHash;
        this.role = Role.CUSTOMER;
        this.createdAt = Instant.now();
    }

    enum Role { CUSTOMER, ADMIN }
}
