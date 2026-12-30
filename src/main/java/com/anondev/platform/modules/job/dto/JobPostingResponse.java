package com.anondev.platform.modules.job.dto;

import com.anondev.platform.modules.assessment.entity.TechnicalTest;
import com.anondev.platform.modules.job.entity.JobPosting;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class JobPostingResponse {
    private UUID id;
    private UUID companyId;
    private String title;
    private String descriptionSanitized;
    private String provinceCity;
    private String workMode;
    private BigDecimal salaryMin;
    private BigDecimal salaryMax;
    private BigDecimal minPassScore;
    private String fundingSource;
    private String billingSource;
    private Boolean isPriorityDisplay;
    private Instant createdAt;
    private Instant publishedAt;
    private Instant expiresAt;
    private Instant pausedAt;
    private Integer pausedDaysUsed;
    private Integer pauseCount;
    private Instant pauseReminder48hSentAt;
    private String status;

    // Employer-only enrichment fields (never populated on public candidate endpoints)
    private String testTitle;
    private String problemStatement;
    private Integer timeLimitMinutes;
    private Long startedCount;
    private Long submittedCount;
    private Long qualifiedCount;
    private Long unlockedCount;

    public static String resolveBillingSource(JobPosting entity) {
        if (entity == null || entity.getFundingSource() == null) {
            return null;
        }
        return switch (entity.getFundingSource().toUpperCase()) {
            case "FREE_TRIAL" -> "FREE";
            case "SINGLE_PURCHASE" -> "PAY_PER_USE";
            case "SUBSCRIPTION_SLOT" -> (entity.getBillingPlanCode() != null && !entity.getBillingPlanCode().isBlank())
                    ? entity.getBillingPlanCode().toUpperCase()
                    : "SUBSCRIPTION_SLOT";
            default -> entity.getFundingSource().toUpperCase();
        };
    }

    /**
     * Public-safe projection: never exposes technical test problemStatement or funnel metrics.
     */
    public static JobPostingResponse fromEntity(JobPosting entity) {
        if (entity == null) {
            return null;
        }
        return JobPostingResponse.builder()
                .id(entity.getId())
                .companyId(entity.getCompanyId())
                .title(entity.getTitle())
                .descriptionSanitized(entity.getDescriptionSanitized())
                .provinceCity(entity.getProvinceCity())
                .workMode(entity.getWorkMode())
                .salaryMin(entity.getSalaryMin())
                .salaryMax(entity.getSalaryMax())
                .minPassScore(entity.getMinPassScore())
                .fundingSource(entity.getFundingSource())
                .billingSource(resolveBillingSource(entity))
                .isPriorityDisplay(entity.getIsPriorityDisplay())
                .createdAt(entity.getCreatedAt())
                .publishedAt(entity.getPublishedAt())
                .expiresAt(entity.getExpiresAt())
                .pausedAt(entity.getPausedAt())
                .pausedDaysUsed(entity.getPausedDaysUsed() != null ? entity.getPausedDaysUsed() : 0)
                .pauseCount(entity.getPauseCount() != null ? entity.getPauseCount() : 0)
                .pauseReminder48hSentAt(entity.getPauseReminder48hSentAt())
                .status(entity.getStatus())
                .build();
    }

    /**
     * Employer-only projection with test metadata and candidate funnel counts.
     */
    public static JobPostingResponse fromEntityForEmployer(
            JobPosting entity,
            TechnicalTest test,
            long startedCount,
            long submittedCount,
            long qualifiedCount,
            long unlockedCount
    ) {
        JobPostingResponse response = fromEntity(entity);
        if (response == null) {
            return null;
        }
        if (test != null) {
            response.setTestTitle(test.getTitle());
            response.setProblemStatement(test.getProblemStatement());
            response.setTimeLimitMinutes(test.getTimeLimitMinutes());
        }
        response.setStartedCount(startedCount);
        response.setSubmittedCount(submittedCount);
        response.setQualifiedCount(qualifiedCount);
        response.setUnlockedCount(unlockedCount);
        return response;
    }
}
