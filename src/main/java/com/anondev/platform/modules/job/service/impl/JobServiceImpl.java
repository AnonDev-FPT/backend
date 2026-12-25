package com.anondev.platform.modules.job.service.impl;

import com.anondev.platform.common.BusinessException;
import com.anondev.platform.integration.ai.AiSanitizerService;
import com.anondev.platform.modules.assessment.entity.TechnicalTest;
import com.anondev.platform.modules.assessment.repository.TechnicalTestRepository;
import com.anondev.platform.modules.auth.entity.User;
import com.anondev.platform.modules.auth.repository.UserRepository;
import com.anondev.platform.modules.billing.dto.JobFundingResult;
import com.anondev.platform.modules.billing.service.BillingService;
import com.anondev.platform.modules.company.entity.Company;
import com.anondev.platform.modules.company.repository.CompanyRepository;
import com.anondev.platform.modules.job.dto.CreateJobRequest;
import com.anondev.platform.modules.job.dto.JobPostingResponse;
import com.anondev.platform.modules.job.entity.JobPosting;
import com.anondev.platform.modules.job.repository.JobPostingRepository;
import com.anondev.platform.modules.job.service.JobService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class JobServiceImpl implements JobService {

    private final JobPostingRepository jobPostingRepository;
    private final CompanyRepository companyRepository;
    private final TechnicalTestRepository technicalTestRepository;
    private final AiSanitizerService aiSanitizerService;
    private final BillingService billingService;
    private final UserRepository userRepository;

    @Override
    @Transactional
    public JobPostingResponse createJob(String userEmail, CreateJobRequest request) {
        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new BusinessException("User not found"));
        return createJob(user.getId(), request);
    }

    @Override
    @Transactional
    public JobPostingResponse createJob(UUID userId, CreateJobRequest request) {
        // Validate salary range consistency
        if (request.getSalaryMin() != null && request.getSalaryMax() != null
                && request.getSalaryMin().compareTo(request.getSalaryMax()) > 0) {
            throw new BusinessException("Minimum salary cannot exceed maximum salary.");
        }

        // Lock company record for transaction integrity (BR-24, BR-25)
        Company company = companyRepository.findByOwnerUserIdForUpdate(userId)
                .orElseThrow(() -> new BusinessException("Company profile not found for user"));

        // BR-17: Verified Tax ID required
        if (company.getIsTaxVerified() == null || !company.getIsTaxVerified()) {
            throw new BusinessException("Company Tax ID (KYB) must be verified before posting jobs (BR-17).");
        }

        // BR-09: Check blocked status due to overdue 14-day update
        if (company.getIsBlockedByOverdueStatus() != null && company.getIsBlockedByOverdueStatus()) {
            throw new BusinessException("Job posting blocked: Company has overdue candidate status updates (BR-09).");
        }

        // Auto-select funding source via BillingService (SUBSCRIPTION_SLOT -> FREE_TRIAL -> SINGLE_PURCHASE)
        long currentActiveJobs = jobPostingRepository.countByCompanyIdAndStatus(company.getId(), "ACTIVE");
        JobFundingResult funding = billingService.chargeForJobPosting(company.getId(), request.getTitle(), currentActiveJobs);

        // BR-03: Sanitize job description
        String sanitizedDesc = aiSanitizerService.sanitizeText(request.getDescription());

        JobPosting job = JobPosting.builder()
                .companyId(company.getId())
                .title(request.getTitle())
                .descriptionSanitized(sanitizedDesc)
                .provinceCity(request.getProvinceCity())
                .workMode(request.getWorkMode())
                .salaryMin(request.getSalaryMin())
                .salaryMax(request.getSalaryMax())
                .minPassScore(request.getMinPassScore() != null ? request.getMinPassScore() : BigDecimal.valueOf(50.00))
                .fundingSource(funding.fundingSource())
                .isPriorityDisplay(funding.priorityDisplay())
                .status("ACTIVE")
                .build();
        job = jobPostingRepository.save(job);

        // BR-11: Create accompanying Technical Test
        TechnicalTest test = TechnicalTest.builder()
                .jobPostingId(job.getId())
                .title(request.getTestTitle() != null ? request.getTestTitle() : "Technical Test: " + job.getTitle())
                .creationMethod("MANUAL")
                .problemStatement(request.getProblemStatement() != null ? request.getProblemStatement() : "Complete the algorithmic assignment.")
                .timeLimitMinutes(request.getTimeLimitMinutes() != null ? request.getTimeLimitMinutes() : 45)
                .starterCodeJson(request.getStarterCodeJson() != null ? request.getStarterCodeJson() : "{}")
                .testCasesJson(request.getTestCasesJson() != null ? request.getTestCasesJson() : "[]")
                .build();
        technicalTestRepository.save(test);

        return JobPostingResponse.fromEntity(job);
    }

    @Override
    @Transactional(readOnly = true)
    public List<JobPostingResponse> getJobsByCompany(String userEmail) {
        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new BusinessException("User not found"));
        return getJobsByCompany(user.getId());
    }

    @Override
    @Transactional(readOnly = true)
    public List<JobPostingResponse> getJobsByCompany(UUID userId) {
        Company company = companyRepository.findByOwnerUserId(userId)
                .orElseThrow(() -> new BusinessException("Company profile not found for user"));
        return jobPostingRepository.findByCompanyId(company.getId())
                .stream()
                .map(JobPostingResponse::fromEntity)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<JobPostingResponse> getActiveJobs() {
        return jobPostingRepository.findByStatus("ACTIVE")
                .stream()
                .map(JobPostingResponse::fromEntity)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public JobPostingResponse getJobById(UUID jobId) {
        JobPosting job = jobPostingRepository.findById(jobId)
                .orElseThrow(() -> new BusinessException("Job posting not found"));
        return JobPostingResponse.fromEntity(job);
    }
}
