package com.aiinterview.v2.career.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 用户自维护公司字典，不做企业数据集成。 */
@Entity
@Table(name = "companies")
public class Company {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, length = 64)
    private String industry = "";

    @Column(nullable = false, length = 32)
    private String size = "";

    @Column(nullable = false, length = 512)
    private String website = "";

    @Column(nullable = false, columnDefinition = "text")
    private String notes = "";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Company() {
    }

    public static Company create(String id, String userId, String name, String industry,
                                 String size, String website, String notes) {
        Company company = new Company();
        Instant now = Instant.now();
        company.id = id;
        company.userId = userId;
        company.name = name;
        company.industry = orEmpty(industry);
        company.size = orEmpty(size);
        company.website = orEmpty(website);
        company.notes = orEmpty(notes);
        company.createdAt = now;
        company.updatedAt = now;
        return company;
    }

    public void update(String name, String industry, String size, String website, String notes) {
        if (name != null && !name.isBlank()) {
            this.name = name.trim();
        }
        if (industry != null) {
            this.industry = industry;
        }
        if (size != null) {
            this.size = size;
        }
        if (website != null) {
            this.website = website;
        }
        if (notes != null) {
            this.notes = notes;
        }
        this.updatedAt = Instant.now();
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public String getName() {
        return name;
    }

    public String getIndustry() {
        return industry;
    }

    public String getSize() {
        return size;
    }

    public String getWebsite() {
        return website;
    }

    public String getNotes() {
        return notes;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
