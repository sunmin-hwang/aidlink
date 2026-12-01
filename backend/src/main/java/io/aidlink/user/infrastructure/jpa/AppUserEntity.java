package io.aidlink.user.infrastructure.jpa;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;

@Entity
@Table(name = "app_user")
@org.hibernate.annotations.DynamicUpdate
public class AppUserEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 320)
    private String email;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(nullable = false, length = 30)
    private String role;

    @Column(name = "credential_version", nullable = false)
    private long credentialVersion;

    public long getCredentialVersion() { return credentialVersion; }

    @Column(name="account_status",nullable=false,length=20)
    private String accountStatus="ACTIVE";

    public boolean isActive() { return "ACTIVE".equals(accountStatus); }

    @Column(name = "email_verified_at")
    private Instant emailVerifiedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AppUserEntity() {
    }

    public AppUserEntity(String email, String passwordHash, String role, Instant now) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.role = role;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getRole() {
        return role;
    }

    public boolean isEmailVerified() {
        return emailVerifiedAt != null;
    }

    public Instant getEmailVerifiedAt() {
        return emailVerifiedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void markEmailVerified(Instant verifiedAt) {
        if (emailVerifiedAt == null) {
            this.emailVerifiedAt = Objects.requireNonNull(verifiedAt, "verifiedAt");
            this.updatedAt = verifiedAt;
        }
    }

    public void updateAdminCredentials(String encodedPassword, Instant now) {
        this.passwordHash = encodedPassword;
        this.role = "ROLE_ADMIN";
        this.updatedAt = now;
    }
}
