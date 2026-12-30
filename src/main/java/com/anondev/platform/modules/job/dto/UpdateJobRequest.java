package com.anondev.platform.modules.job.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import lombok.*;

import java.math.BigDecimal;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateJobRequest {

    private String title;

    private String description;

    private String provinceCity;

    @Pattern(regexp = "REMOTE|OFFLINE|HYBRID", message = "Work mode must be REMOTE, OFFLINE, or HYBRID")
    private String workMode;

    @DecimalMin(value = "0.0", message = "Minimum salary cannot be negative")
    private BigDecimal salaryMin;

    @DecimalMin(value = "0.0", message = "Maximum salary cannot be negative")
    private BigDecimal salaryMax;

    @Min(value = 0, message = "Minimum pass score must be at least 0")
    @Max(value = 100, message = "Minimum pass score cannot exceed 100")
    private BigDecimal minPassScore;

    // Technical test fields (locked once startedCount >= 1)
    private String testTitle;
    private String problemStatement;

    @Min(value = 1, message = "Time limit must be at least 1 minute")
    @Max(value = 300, message = "Time limit cannot exceed 300 minutes")
    private Integer timeLimitMinutes;

    private String starterCodeJson;
    private String testCasesJson;
}
