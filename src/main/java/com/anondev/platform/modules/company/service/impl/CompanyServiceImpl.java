package com.anondev.platform.modules.company.service.impl;

import com.anondev.platform.common.BusinessException;
import com.anondev.platform.modules.auth.entity.User;
import com.anondev.platform.modules.auth.repository.UserRepository;
import com.anondev.platform.modules.billing.entity.CompanySubscription;
import com.anondev.platform.modules.billing.entity.SubscriptionPlan;
import com.anondev.platform.modules.billing.repository.CompanySubscriptionRepository;
import com.anondev.platform.modules.billing.repository.SubscriptionPlanRepository;
import com.anondev.platform.modules.company.dto.CompanyProfileResponse;
import com.anondev.platform.modules.company.dto.KybVerificationRequest;
import com.anondev.platform.modules.company.entity.Company;
import com.anondev.platform.modules.company.repository.CompanyRepository;
import com.anondev.platform.modules.company.service.CompanyService;
import com.anondev.platform.modules.job.repository.JobPostingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CompanyServiceImpl implements CompanyService {

    private static final List<String> OCCUPIED_SLOT_STATUSES = List.of("ACTIVE", "PAUSED");

    private final CompanyRepository companyRepository;
    private final UserRepository userRepository;
    private final CompanySubscriptionRepository subscriptionRepository;
    private final SubscriptionPlanRepository subscriptionPlanRepository;
    private final JobPostingRepository jobPostingRepository;

    @Override
    @Transactional(readOnly = true)
    public Company getCompanyByUserId(UUID userId) {
        return companyRepository.findByOwnerUserId(userId)
                .orElseThrow(() -> new BusinessException("Company profile not found for current user."));
    }

    @Override
    @Transactional(readOnly = true)
    public CompanyProfileResponse getCompanyProfileByUserEmail(String userEmail) {
        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new BusinessException("User not found"));
        Company company = getCompanyByUserId(user.getId());
        return toEnrichedProfile(company);
    }

    private CompanyProfileResponse toEnrichedProfile(Company company) {
        String activePlanCode = null;
        String activePlanName = null;
        Integer maxConcurrentJobs = null;

        Optional<CompanySubscription> subOpt = subscriptionRepository.findByCompanyIdAndStatus(company.getId(), "ACTIVE");
        if (subOpt.isPresent()) {
            CompanySubscription sub = subOpt.get();
            if (sub.getEndDate() == null || sub.getEndDate().isAfter(Instant.now())) {
                Optional<SubscriptionPlan> planOpt = subscriptionPlanRepository.findById(sub.getPlanId());
                if (planOpt.isPresent()) {
                    SubscriptionPlan plan = planOpt.get();
                    activePlanCode = plan.getPlanCode();
                    activePlanName = plan.getPlanName();
                    maxConcurrentJobs = plan.getMaxConcurrentJobs();
                }
            }
        }

        long usedJobSlots = jobPostingRepository.countByCompanyIdAndStatusIn(company.getId(), OCCUPIED_SLOT_STATUSES);
        return CompanyProfileResponse.fromEntity(company, activePlanCode, activePlanName, maxConcurrentJobs, usedJobSlots);
    }

    @Override
    @Transactional
    public Company updateKyb(UUID userId, KybVerificationRequest request) {
        Company company = getCompanyByUserId(userId);
        if (request.getCompanyName() != null) {
            company.setCompanyName(request.getCompanyName());
        }
        if (request.getTaxId() != null && !request.getTaxId().equals(company.getTaxId())) {
            if (companyRepository.existsByTaxId(request.getTaxId())) {
                throw new BusinessException("Tax ID already registered by another company.");
            }
            company.setTaxId(request.getTaxId());
            company.setIsTaxVerified(false); // Reset verification on tax ID change
        }
        if (request.getBusinessLicenseUrl() != null) {
            company.setBusinessLicenseUrl(request.getBusinessLicenseUrl());
        }
        return companyRepository.save(company);
    }

    @Override
    @Transactional
    public CompanyProfileResponse updateKybByUserEmail(String userEmail, KybVerificationRequest request) {
        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new BusinessException("User not found"));
        return toEnrichedProfile(updateKyb(user.getId(), request));
    }

    @Override
    @Transactional
    public CompanyProfileResponse verifyCompanyTaxId(UUID companyId, boolean isVerified) {
        Company company = companyRepository.findById(companyId)
                .orElseThrow(() -> new BusinessException("Company not found."));
        company.setIsTaxVerified(isVerified);
        return toEnrichedProfile(companyRepository.save(company));
    }
}
