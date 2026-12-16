package com.autocut.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Định nghĩa vai trò hệ thống (bao gồm 4 role mặc định và các role do Admin tạo).
 */
@Entity
@Table(name = "system_roles")
public class SystemRoleEntity {

    @Id
    @Column(name = "code", length = 50, nullable = false)
    private String code;

    @Column(name = "name", length = 100, nullable = false)
    private String name;

    @Column(name = "description", length = 255, nullable = false)
    private String description = "";

    @Column(name = "is_system", nullable = false)
    private Boolean isSystem = false;

    @Column(name = "visibility_json", nullable = false, columnDefinition = "TEXT")
    private String visibilityJson = "[]";

    @Column(name = "features_json", nullable = false, columnDefinition = "TEXT")
    private String featuresJson = "[]";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public SystemRoleEntity() {
    }

    public SystemRoleEntity(
            String code,
            String name,
            String description,
            boolean isSystem,
            String visibilityJson,
            String featuresJson) {
        this.code = code;
        this.name = name;
        this.description = description != null ? description : "";
        this.isSystem = isSystem;
        this.visibilityJson = visibilityJson != null ? visibilityJson : "[]";
        this.featuresJson = featuresJson != null ? featuresJson : "[]";
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    @PreUpdate
    public void preUpdate() {
        this.updatedAt = Instant.now();
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description != null ? description : "";
    }

    public Boolean getIsSystem() {
        return isSystem;
    }

    public void setIsSystem(Boolean isSystem) {
        this.isSystem = isSystem;
    }

    public String getVisibilityJson() {
        return visibilityJson;
    }

    public void setVisibilityJson(String visibilityJson) {
        this.visibilityJson = visibilityJson != null ? visibilityJson : "[]";
    }

    public String getFeaturesJson() {
        return featuresJson;
    }

    public void setFeaturesJson(String featuresJson) {
        this.featuresJson = featuresJson != null ? featuresJson : "[]";
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
