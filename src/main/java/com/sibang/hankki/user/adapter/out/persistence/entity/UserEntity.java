package com.sibang.hankki.user.adapter.out.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

@Entity
@Table(name = "users")
public class UserEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 30)
    private String userid;

    @Column(length = 320)
    private String email;

    @Column(nullable = false, length = 255)
    private String passwordHash;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(length = 30)
    private String phone;

    @Column(columnDefinition = "text")
    private String profileImage;

    @Column(nullable = false, length = 20)
    private String role = "CUSTOMER";

    @Column(nullable = false, length = 20)
    private String status = "ACTIVE";

    private UUID restaurantId;

    @Column(nullable = false)
    private Instant statusChangedAt = Instant.now();

    private Instant deletedAt;

    // Read-only here: the reward module writes it (set once by the customer, overwritten by support).
    @Column(insertable = false, updatable = false)
    private LocalDate birthDate;

    @CreationTimestamp
    @Column(nullable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private Instant updatedAt;

    protected UserEntity() {
    }

    public UserEntity(String userid, String passwordHash, String name, String role, UUID restaurantId) {
        this.userid = userid;
        this.passwordHash = passwordHash;
        this.name = name;
        this.role = role;
        this.restaurantId = restaurantId;
    }

    public UserEntity(String userid, String email, String passwordHash, String name) {
        this.userid = userid;
        this.email = email;
        this.passwordHash = passwordHash;
        this.name = name;
    }

    public UUID getId() {
        return id;
    }

    public String getUserid() {
        return userid;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void updatePasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public String getEmail() {
        return email;
    }

    public String getName() {
        return name;
    }

    public String getPhone() {
        return phone;
    }

    public void updateProfile(String name, String email, String phone) {
        this.name = name;
        this.email = email;
        this.phone = phone;
    }

    public String getRole() {
        return role;
    }

    public String getStatus() {
        return status;
    }

    public UUID getRestaurantId() {
        return restaurantId;
    }

    public LocalDate getBirthDate() {
        return birthDate;
    }

    public Instant getStatusChangedAt() {
        return statusChangedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void updateStatus(String status, Instant statusChangedAt) {
        this.status = status;
        this.statusChangedAt = statusChangedAt;
    }

    public void updateRestaurantAccess(String role, UUID restaurantId) {
        this.role = role;
        this.restaurantId = restaurantId;
    }
}
