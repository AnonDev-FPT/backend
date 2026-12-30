package com.anondev.platform.modules.company.dto;

import com.anondev.platform.modules.company.entity.Company;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CompanyProfileResponse {
    private UUID id;
    private UUID ownerUserId;
    private String companyName;
    private String taxId;
    private String businessLicenseUrl;
    private Boolean isTaxVerified;
    private Boolean hasUsedFreeJob;
    private Integer freeJobRefundCount;
    private BigDecimal creditBalance;
    private BigDecimal heldCreditBalance;
    private Integer statusUpdateCounter;
    private Boolean isBlockedByOverdueStatus;
    private String activePlanCode;
    private String activePlanName;
    private Integer maxConcurrentJobs;
    private Long usedJobSlots;
    private Instant createdAt;

    public static CompanyProfileResponse fromEntity(Company entity) {
        return fromEntity(entity, null, null, null, null);
    }

    public static CompanyProfileResponse fromEntity(
            Company entity,
            String activePlanCode,
            String activePlanName,
            Integer maxConcurrentJobs,
            Long usedJobSlots
    ) {
        if (entity == null) {
            return null;
        }
        return CompanyProfileResponse.builder()
                .id(entity.getId())
                .ownerUserId(entity.getOwnerUserId())
                .companyName(entity.getCompanyName())
                .taxId(entity.getTaxId())
                .businessLicenseUrl(entity.getBusinessLicenseUrl())
                .isTaxVerified(entity.getIsTaxVerified())
                .hasUsedFreeJob(entity.getHasUsedFreeJob())
                .freeJobRefundCount(entity.getFreeJobRefundCount() != null ? entity.getFreeJobRefundCount() : 0)
                .creditBalance(entity.getCreditBalance())
                .heldCreditBalance(entity.getHeldCreditBalance())
                .statusUpdateCounter(entity.getStatusUpdateCounter())
                .isBlockedByOverdueStatus(entity.getIsBlockedByOverdueStatus())
                .activePlanCode(activePlanCode)
                .activePlanName(activePlanName)
                .maxConcurrentJobs(maxConcurrentJobs)
                .usedJobSlots(usedJobSlots)
                .createdAt(entity.getCreatedAt())
                .build();
    }
}
