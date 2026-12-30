package com.anondev.platform.modules.job.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Entity
@Table(name = "job_postings")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JobPosting {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "company_id", nullable = false)
    private UUID companyId;

    @Column(nullable = false)
    private String title;

    @Column(name = "description_sanitized", nullable = false, columnDefinition = "TEXT")
    private String descriptionSanitized;

    @Column(name = "province_city", nullable = false, length = 100)
    private String provinceCity;

    @Column(name = "work_mode", nullable = false, length = 20)
    private String workMode; // REMOTE, OFFLINE, HYBRID

    @Column(name = "salary_min", precision = 12, scale = 2)
    private BigDecimal salaryMin;

    @Column(name = "salary_max", precision = 12, scale = 2)
    private BigDecimal salaryMax;

    @Column(name = "min_pass_score", nullable = false, precision = 5, scale = 2)
    @Builder.Default
    private BigDecimal minPassScore = BigDecimal.valueOf(50.00);

    @Column(name = "funding_source", nullable = false, length = 20)
    private String fundingSource; // FREE_TRIAL, SINGLE_PURCHASE, SUBSCRIPTION_SLOT

    @Column(name = "billing_plan_code", length = 30)
    private String billingPlanCode; // BASIC, PRO, ULTRA (when funded via SUBSCRIPTION_SLOT)

    @Column(name = "is_priority_display")
    @Builder.Default
    private Boolean isPriorityDisplay = false;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    @Builder.Default
    private Instant publishedAt = Instant.now();

    @Column(name = "expires_at", nullable = false)
    @Builder.Default
    private Instant expiresAt = Instant.now().plus(30, ChronoUnit.DAYS);

    @Column(name = "paused_at")
    private Instant pausedAt;

    @Column(name = "paused_days_used", nullable = false)
    @Builder.Default
    private Integer pausedDaysUsed = 0;

    @Column(name = "paused_seconds_used", nullable = false)
    @Builder.Default
    private Long pausedSecondsUsed = 0L;

    @Column(name = "pause_count", nullable = false)
    @Builder.Default
    private Integer pauseCount = 0;

    @Column(name = "pause_reminder_48h_sent_at")
    private Instant pauseReminder48hSentAt;

    @Column(nullable = false, length = 20)
    @Builder.Default
    private String status = "ACTIVE"; // DRAFT, ACTIVE, PAUSED, EXPIRED, ARCHIVED, CLOSED, CANCELLED

    @PrePersist
    void ensureTimestamps() {
        Instant now = Instant.now();
        if (this.publishedAt == null) {
            this.publishedAt = now;
        }
        if (this.expiresAt == null) {
            this.expiresAt = now.plus(30, ChronoUnit.DAYS);
        }
        if (this.pausedDaysUsed == null) {
            this.pausedDaysUsed = 0;
        }
        if (this.pausedSecondsUsed == null) {
            this.pausedSecondsUsed = 0L;
        }
        if (this.pauseCount == null) {
            this.pauseCount = 0;
        }
    }
}
