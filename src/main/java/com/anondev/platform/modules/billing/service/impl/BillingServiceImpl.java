package com.anondev.platform.modules.billing.service.impl;

import com.anondev.platform.common.BusinessException;
import com.anondev.platform.modules.auth.entity.User;
import com.anondev.platform.modules.auth.repository.UserRepository;
import com.anondev.platform.modules.billing.dto.InvitationHoldResult;
import com.anondev.platform.modules.billing.dto.JobFundingResult;
import com.anondev.platform.modules.billing.dto.MockTopupRequest;
import com.anondev.platform.modules.billing.dto.SubscribeRequest;
import com.anondev.platform.modules.billing.entity.CompanySubscription;
import com.anondev.platform.modules.billing.entity.MonthlyQuotaLedger;
import com.anondev.platform.modules.billing.entity.SubscriptionPlan;
import com.anondev.platform.modules.billing.entity.WalletTransaction;
import com.anondev.platform.modules.billing.repository.CompanySubscriptionRepository;
import com.anondev.platform.modules.billing.repository.MonthlyQuotaLedgerRepository;
import com.anondev.platform.modules.billing.repository.SubscriptionPlanRepository;
import com.anondev.platform.modules.billing.repository.WalletTransactionRepository;
import com.anondev.platform.modules.billing.service.BillingService;
import com.anondev.platform.modules.company.entity.Company;
import com.anondev.platform.modules.company.repository.CompanyRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class BillingServiceImpl implements BillingService {

    private static final BigDecimal SINGLE_JOB_FEE = BigDecimal.valueOf(100000);
    private static final BigDecimal DEFAULT_UNLOCK_FEE = BigDecimal.valueOf(100000);

    private final CompanyRepository companyRepository;
    private final SubscriptionPlanRepository subscriptionPlanRepository;
    private final CompanySubscriptionRepository subscriptionRepository;
    private final MonthlyQuotaLedgerRepository quotaLedgerRepository;
    private final WalletTransactionRepository walletTransactionRepository;
    private final UserRepository userRepository;

    @Override
    @Transactional
    public BigDecimal mockTopupByUserEmail(String userEmail, MockTopupRequest request) {
        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new BusinessException("User not found"));
        Company company = companyRepository.findByOwnerUserId(user.getId())
                .orElseThrow(() -> new BusinessException("Company profile not found for user"));
        return mockTopup(company.getId(), request);
    }

    @Override
    @Transactional
    public CompanySubscription subscribeByUserEmail(String userEmail, SubscribeRequest request) {
        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new BusinessException("User not found"));
        Company company = companyRepository.findByOwnerUserId(user.getId())
                .orElseThrow(() -> new BusinessException("Company profile not found for user"));
        return subscribe(company.getId(), request);
    }

    @Override
    @Transactional
    public BigDecimal mockTopup(UUID companyId, MockTopupRequest request) {
        Company company = companyRepository.findByIdForUpdate(companyId)
                .orElseThrow(() -> new BusinessException("Company not found"));

        BigDecimal newBalance = nonNullAmount(company.getCreditBalance()).add(request.getAmount());
        company.setCreditBalance(newBalance);
        companyRepository.save(company);

        walletTransactionRepository.save(WalletTransaction.builder()
                .companyId(companyId)
                .transactionType("TOPUP")
                .amount(request.getAmount())
                .paymentGateway("INTERNAL_WALLET")
                .description("Mock Topup via Internal Gateway")
                .build());

        return newBalance;
    }

    @Override
    @Transactional
    public CompanySubscription subscribe(UUID companyId, SubscribeRequest request) {
        Company company = companyRepository.findByIdForUpdate(companyId)
                .orElseThrow(() -> new BusinessException("Company not found"));

        // Check if company already has an active subscription
        Optional<CompanySubscription> existingSub = subscriptionRepository.findByCompanyIdAndStatus(companyId, "ACTIVE");
        if (existingSub.isPresent()) {
            CompanySubscription active = existingSub.get();
            if (active.getEndDate() == null || active.getEndDate().isAfter(Instant.now())) {
                throw new BusinessException("Company already has an active subscription until " + active.getEndDate() + ". Please wait until it expires or contact support to upgrade (BR-26).");
            } else {
                active.setStatus("EXPIRED");
                subscriptionRepository.save(active);
            }
        }

        SubscriptionPlan plan = subscriptionPlanRepository.findByPlanCode(request.getPlanCode())
                .orElseThrow(() -> new BusinessException("Subscription plan not found: " + request.getPlanCode()));

        BigDecimal price = "ANNUAL".equalsIgnoreCase(request.getBillingCycle())
                ? (plan.getAnnualPrice() != null ? plan.getAnnualPrice() : (plan.getMonthlyPrice() != null ? plan.getMonthlyPrice().multiply(BigDecimal.valueOf(12)) : BigDecimal.ZERO))
                : (plan.getMonthlyPrice() != null ? plan.getMonthlyPrice() : BigDecimal.ZERO);

        // Deduct subscription fee from wallet balance if plan is not free
        if (price.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal currentCredit = nonNullAmount(company.getCreditBalance());
            BigDecimal availableCredit = currentCredit.subtract(nonNullAmount(company.getHeldCreditBalance()));

            if (availableCredit.compareTo(price) < 0) {
                throw new BusinessException("Insufficient available wallet balance to subscribe to plan '" + plan.getPlanName() + "' (" + price + " VND required). Current available: " + availableCredit + " VND");
            }

            company.setCreditBalance(currentCredit.subtract(price));
            companyRepository.save(company);

            walletTransactionRepository.save(WalletTransaction.builder()
                    .companyId(companyId)
                    .transactionType("SUBSCRIPTION_PURCHASE")
                    .amount(price)
                    .paymentGateway("INTERNAL_WALLET")
                    .description("Subscription fee for plan: " + plan.getPlanName() + " (" + request.getBillingCycle().toUpperCase() + ")")
                    .build());
        }

        Instant now = Instant.now();
        Instant end = "ANNUAL".equalsIgnoreCase(request.getBillingCycle())
                ? now.plus(365, ChronoUnit.DAYS)
                : now.plus(30, ChronoUnit.DAYS);

        BigDecimal lockedPrice = "ANNUAL".equalsIgnoreCase(request.getBillingCycle())
                ? (plan.getAnnualPrice() != null ? plan.getAnnualPrice() : price)
                : (plan.getMonthlyPrice() != null ? plan.getMonthlyPrice() : price);

        CompanySubscription sub = CompanySubscription.builder()
                .companyId(companyId)
                .planId(plan.getId())
                .billingCycle(request.getBillingCycle().toUpperCase())
                .lockedPrice(lockedPrice)
                .startDate(now)
                .endDate(end)
                .status("ACTIVE")
                .build();
        CompanySubscription savedSub = subscriptionRepository.save(sub);
        final UUID subId = savedSub.getId();

        // Allocate monthly quota
        LocalDate today = LocalDate.now();
        MonthlyQuotaLedger ledger = quotaLedgerRepository.findByCompanyIdAndCycleYearAndCycleMonth(
                companyId, today.getYear(), today.getMonthValue()
        ).orElseGet(() -> MonthlyQuotaLedger.builder()
                .companyId(companyId)
                .subscriptionId(subId)
                .cycleYear(today.getYear())
                .cycleMonth(today.getMonthValue())
                .expiresAt(end)
                .build()
        );

        ledger.setSubscriptionId(subId);
        ledger.setAllocatedQuota(plan.getMonthlyUnlockQuota());
        quotaLedgerRepository.save(ledger);

        return savedSub;
    }

    @Override
    @Transactional(readOnly = true)
    public List<SubscriptionPlan> getAllPlans() {
        return subscriptionPlanRepository.findAll();
    }

    @Override
    @Transactional
    public JobFundingResult chargeForJobPosting(UUID companyId, String jobTitle, long currentActiveJobs) {
        Company company = companyRepository.findByIdForUpdate(companyId)
                .orElseThrow(() -> new BusinessException("Company not found"));

        // Priority 1: Active subscription slot (BR-26)
        Optional<SubscriptionPlan> activePlanOpt = resolveActivePlan(companyId);
        if (activePlanOpt.isPresent()) {
            SubscriptionPlan plan = activePlanOpt.get();
            int maxJobs = plan.getMaxConcurrentJobs() != null ? plan.getMaxConcurrentJobs() : 0;
            if (currentActiveJobs < maxJobs) {
                boolean priority = Boolean.TRUE.equals(plan.getHasPriorityDisplay());
                return new JobFundingResult("SUBSCRIPTION_SLOT", priority, plan.getPlanCode());
            }
        }

        // Priority 2: Free trial job posting (BR-24)
        if (!Boolean.TRUE.equals(company.getHasUsedFreeJob())) {
            company.setHasUsedFreeJob(true);
            companyRepository.save(company);
            return new JobFundingResult("FREE_TRIAL", false, null);
        }

        // Priority 3: Single purchase from wallet credit (BR-25)
        BigDecimal currentCredit = nonNullAmount(company.getCreditBalance());
        BigDecimal availableCredit = currentCredit.subtract(nonNullAmount(company.getHeldCreditBalance()));
        if (availableCredit.compareTo(SINGLE_JOB_FEE) < 0) {
            throw new BusinessException(
                    "Insufficient available wallet balance for single job purchase (100.000 VND required - BR-25). Available: " + availableCredit + " VND"
            );
        }

        company.setCreditBalance(currentCredit.subtract(SINGLE_JOB_FEE));
        companyRepository.save(company);

        walletTransactionRepository.save(WalletTransaction.builder()
                .companyId(company.getId())
                .transactionType("SINGLE_JOB_PURCHASE")
                .amount(SINGLE_JOB_FEE)
                .paymentGateway("INTERNAL_WALLET")
                .description("Single job purchase fee for posting: " + jobTitle)
                .build());

        return new JobFundingResult("SINGLE_PURCHASE", false, null);
    }

    @Override
    @Transactional
    public String refundCancelledJob(UUID companyId, UUID jobId, String jobTitle, String fundingSource) {
        Company company = companyRepository.findByIdForUpdate(companyId)
                .orElseThrow(() -> new BusinessException("Company not found"));

        if ("SINGLE_PURCHASE".equalsIgnoreCase(fundingSource)) {
            BigDecimal newBalance = nonNullAmount(company.getCreditBalance()).add(SINGLE_JOB_FEE);
            company.setCreditBalance(newBalance);
            companyRepository.save(company);

            walletTransactionRepository.save(WalletTransaction.builder()
                    .companyId(company.getId())
                    .transactionType("JOB_CANCEL_REFUND")
                    .amount(SINGLE_JOB_FEE)
                    .paymentGateway("INTERNAL_WALLET")
                    .referenceId(jobId)
                    .description("100% refund for cancelling job within 48h (0 attempts): " + jobTitle)
                    .build());
            return "WALLET_REFUNDED";
        }

        if ("FREE_TRIAL".equalsIgnoreCase(fundingSource)) {
            int refundedCount = company.getFreeJobRefundCount() != null ? company.getFreeJobRefundCount() : 0;
            if (refundedCount < 1) {
                company.setHasUsedFreeJob(false);
                company.setFreeJobRefundCount(refundedCount + 1);
                companyRepository.save(company);
                return "FREE_TRIAL_RESTORED";
            }
            return "FREE_TRIAL_REFUND_LIMIT_REACHED";
        }

        if ("SUBSCRIPTION_SLOT".equalsIgnoreCase(fundingSource)) {
            return "SUBSCRIPTION_SLOT_RELEASED";
        }

        return "NO_REFUND";
    }

    @Override
    @Transactional
    public InvitationHoldResult holdForInvitation(UUID companyId) {
        Company company = companyRepository.findByIdForUpdate(companyId)
                .orElseThrow(() -> new BusinessException("Company not found"));

        // Priority 1: Monthly quota (BR-06)
        LocalDate now = LocalDate.now();
        Optional<MonthlyQuotaLedger> ledgerOpt = quotaLedgerRepository
                .findByCompanyIdAndCycleYearAndCycleMonthForUpdate(companyId, now.getYear(), now.getMonthValue());

        if (ledgerOpt.isPresent()) {
            MonthlyQuotaLedger ledger = ledgerOpt.get();
            int availableQuota = nonNullInt(ledger.getAllocatedQuota())
                    + nonNullInt(ledger.getRewardedQuota())
                    + nonNullInt(ledger.getRefundedQuota())
                    - nonNullInt(ledger.getUsedQuota())
                    - nonNullInt(ledger.getHeldQuota());
            if (availableQuota > 0) {
                ledger.setHeldQuota(nonNullInt(ledger.getHeldQuota()) + 1);
                quotaLedgerRepository.save(ledger);
                return new InvitationHoldResult("MONTHLY_QUOTA", BigDecimal.ZERO);
            }
        }

        // Priority 2: Fallback to wallet credit using active plan's extraUnlockPrice (BR-06, BR-22, BR-25)
        BigDecimal unlockFee = resolveActivePlan(companyId)
                .map(SubscriptionPlan::getExtraUnlockPrice)
                .orElse(DEFAULT_UNLOCK_FEE);

        BigDecimal credit = nonNullAmount(company.getCreditBalance());
        BigDecimal held = nonNullAmount(company.getHeldCreditBalance());
        BigDecimal availableCredit = credit.subtract(held);

        if (availableCredit.compareTo(unlockFee) < 0) {
            throw new BusinessException(
                    "Insufficient wallet balance. " + unlockFee + " VND hold required (BR-06, BR-25). Current available: " + availableCredit + " VND"
            );
        }

        company.setHeldCreditBalance(held.add(unlockFee));
        companyRepository.save(company);
        return new InvitationHoldResult("WALLET_CREDIT", unlockFee);
    }

    @Override
    @Transactional
    public void releaseInvitationHold(UUID companyId, String billingMethod, BigDecimal unlockFeeCharged, Instant sentAt) {
        if ("MONTHLY_QUOTA".equalsIgnoreCase(billingMethod)) {
            LocalDate cycleDate = resolveCycleDate(sentAt);
            quotaLedgerRepository.findByCompanyIdAndCycleYearAndCycleMonthForUpdate(
                    companyId, cycleDate.getYear(), cycleDate.getMonthValue())
                    .ifPresent(ledger -> {
                        ledger.setHeldQuota(Math.max(0, nonNullInt(ledger.getHeldQuota()) - 1));
                        quotaLedgerRepository.save(ledger);
                    });
        } else {
            companyRepository.findByIdForUpdate(companyId).ifPresent(company -> {
                BigDecimal unlockFee = unlockFeeCharged != null ? unlockFeeCharged : DEFAULT_UNLOCK_FEE;
                BigDecimal held = nonNullAmount(company.getHeldCreditBalance());
                company.setHeldCreditBalance(held.subtract(unlockFee).max(BigDecimal.ZERO));
                companyRepository.save(company);
            });
        }
    }

    @Override
    @Transactional
    public void captureInvitationHold(UUID companyId, UUID invitationId, String billingMethod, BigDecimal unlockFeeCharged, Instant sentAt) {
        if ("MONTHLY_QUOTA".equalsIgnoreCase(billingMethod)) {
            LocalDate cycleDate = resolveCycleDate(sentAt);
            quotaLedgerRepository.findByCompanyIdAndCycleYearAndCycleMonthForUpdate(
                    companyId, cycleDate.getYear(), cycleDate.getMonthValue())
                    .ifPresent(ledger -> {
                        ledger.setHeldQuota(Math.max(0, nonNullInt(ledger.getHeldQuota()) - 1));
                        ledger.setUsedQuota(nonNullInt(ledger.getUsedQuota()) + 1);
                        quotaLedgerRepository.save(ledger);
                    });
        } else {
            companyRepository.findByIdForUpdate(companyId).ifPresent(company -> {
                BigDecimal unlockFee = unlockFeeCharged != null ? unlockFeeCharged : DEFAULT_UNLOCK_FEE;
                BigDecimal held = nonNullAmount(company.getHeldCreditBalance());
                BigDecimal credit = nonNullAmount(company.getCreditBalance());

                company.setHeldCreditBalance(held.subtract(unlockFee).max(BigDecimal.ZERO));
                company.setCreditBalance(credit.subtract(unlockFee).max(BigDecimal.ZERO));
                companyRepository.save(company);

                walletTransactionRepository.save(WalletTransaction.builder()
                        .companyId(company.getId())
                        .transactionType("INVITATION_UNLOCK_FEE")
                        .amount(unlockFee)
                        .paymentGateway("INTERNAL_WALLET")
                        .referenceId(invitationId)
                        .description("2-Way Mutual Handshake Unlock Fee for Candidate Invitation " + invitationId)
                        .build());
            });
        }
    }

    @Override
    @Transactional
    public void awardStatusUpdateQuota(UUID companyId) {
        LocalDate now = LocalDate.now();
        quotaLedgerRepository.findByCompanyIdAndCycleYearAndCycleMonthForUpdate(
                companyId, now.getYear(), now.getMonthValue())
                .ifPresent(ledger -> {
                    ledger.setRewardedQuota(nonNullInt(ledger.getRewardedQuota()) + 1);
                    quotaLedgerRepository.save(ledger);
                });
    }

    @Override
    @Transactional
    public String refundDispute(UUID companyId, UUID disputeId, String refundReason, String originalBillingMethod, BigDecimal unlockFeeCharged) {
        if ("MONTHLY_QUOTA".equalsIgnoreCase(originalBillingMethod)) {
            LocalDate now = LocalDate.now();
            MonthlyQuotaLedger ledger = quotaLedgerRepository.findByCompanyIdAndCycleYearAndCycleMonthForUpdate(
                    companyId, now.getYear(), now.getMonthValue()
            ).orElseGet(() -> MonthlyQuotaLedger.builder()
                    .companyId(companyId)
                    .cycleYear(now.getYear())
                    .cycleMonth(now.getMonthValue())
                    .expiresAt(Instant.now().plus(30, ChronoUnit.DAYS))
                    .build());

            ledger.setRefundedQuota(nonNullInt(ledger.getRefundedQuota()) + 1);
            quotaLedgerRepository.save(ledger);
            log.info("Dispute {} approved: +1 refunded quota credited to company {}.", disputeId, companyId);
            return "MONTHLY_QUOTA";
        } else {
            Company company = companyRepository.findByIdForUpdate(companyId)
                    .orElseThrow(() -> new BusinessException("Company not found."));

            BigDecimal refundAmount = unlockFeeCharged != null ? unlockFeeCharged : DEFAULT_UNLOCK_FEE;
            BigDecimal newBalance = nonNullAmount(company.getCreditBalance()).add(refundAmount);
            company.setCreditBalance(newBalance);
            companyRepository.save(company);

            walletTransactionRepository.save(WalletTransaction.builder()
                    .companyId(company.getId())
                    .transactionType("DISPUTE_REFUND_CREDIT")
                    .amount(refundAmount)
                    .paymentGateway("INTERNAL_WALLET")
                    .referenceId(disputeId)
                    .description("Refund approved by Admin for Dispute #" + disputeId + " (" + refundReason + ")")
                    .build());

            log.info("Dispute {} approved: {} VND refunded to company {} wallet.", disputeId, refundAmount, company.getId());
            return "WALLET_CREDIT";
        }
    }

    private Optional<SubscriptionPlan> resolveActivePlan(UUID companyId) {
        Optional<CompanySubscription> subOpt = subscriptionRepository.findByCompanyIdAndStatus(companyId, "ACTIVE");
        if (subOpt.isEmpty()) {
            return Optional.empty();
        }
        CompanySubscription sub = subOpt.get();
        if (sub.getEndDate() != null && sub.getEndDate().isBefore(Instant.now())) {
            sub.setStatus("EXPIRED");
            subscriptionRepository.save(sub);
            return Optional.empty();
        }
        return subscriptionPlanRepository.findById(sub.getPlanId());
    }

    private LocalDate resolveCycleDate(Instant sentAt) {
        return sentAt != null
                ? sentAt.atZone(ZoneId.systemDefault()).toLocalDate()
                : LocalDate.now();
    }

    private BigDecimal nonNullAmount(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

    private int nonNullInt(Integer value) {
        return value != null ? value : 0;
    }
}
