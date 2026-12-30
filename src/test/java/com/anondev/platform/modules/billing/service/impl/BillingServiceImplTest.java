package com.anondev.platform.modules.billing.service.impl;

import com.anondev.platform.common.BusinessException;
import com.anondev.platform.modules.auth.repository.UserRepository;
import com.anondev.platform.modules.billing.dto.InvitationHoldResult;
import com.anondev.platform.modules.billing.dto.JobFundingResult;
import com.anondev.platform.modules.billing.entity.CompanySubscription;
import com.anondev.platform.modules.billing.entity.MonthlyQuotaLedger;
import com.anondev.platform.modules.billing.entity.SubscriptionPlan;
import com.anondev.platform.modules.billing.entity.WalletTransaction;
import com.anondev.platform.modules.billing.repository.CompanySubscriptionRepository;
import com.anondev.platform.modules.billing.repository.MonthlyQuotaLedgerRepository;
import com.anondev.platform.modules.billing.repository.SubscriptionPlanRepository;
import com.anondev.platform.modules.billing.repository.WalletTransactionRepository;
import com.anondev.platform.modules.company.entity.Company;
import com.anondev.platform.modules.company.repository.CompanyRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BillingServiceImplTest {

    @Mock private CompanyRepository companyRepository;
    @Mock private SubscriptionPlanRepository subscriptionPlanRepository;
    @Mock private CompanySubscriptionRepository subscriptionRepository;
    @Mock private MonthlyQuotaLedgerRepository quotaLedgerRepository;
    @Mock private WalletTransactionRepository walletTransactionRepository;
    @Mock private UserRepository userRepository;

    @InjectMocks
    private BillingServiceImpl billingService;

    @Test
    void chargeForJobPosting_prefersSubscriptionSlotAndEnablesPriorityForPro() {
        UUID companyId = UUID.randomUUID();
        Company company = Company.builder().id(companyId).hasUsedFreeJob(false).creditBalance(BigDecimal.valueOf(500000)).build();
        CompanySubscription sub = CompanySubscription.builder()
                .companyId(companyId).planId(4).status("ACTIVE").endDate(Instant.now().plus(10, ChronoUnit.DAYS)).build();
        SubscriptionPlan proPlan = SubscriptionPlan.builder()
                .id(4).planCode("PRO").maxConcurrentJobs(5).hasPriorityDisplay(true).build();

        when(companyRepository.findByIdForUpdate(companyId)).thenReturn(Optional.of(company));
        when(subscriptionRepository.findByCompanyIdAndStatus(companyId, "ACTIVE")).thenReturn(Optional.of(sub));
        when(subscriptionPlanRepository.findById(4)).thenReturn(Optional.of(proPlan));

        JobFundingResult result = billingService.chargeForJobPosting(companyId, "Senior Java", 2);

        assertEquals("SUBSCRIPTION_SLOT", result.fundingSource());
        assertEquals("PRO", result.billingPlanCode());
        assertTrue(result.priorityDisplay());
        assertFalse(company.getHasUsedFreeJob());
        verifyNoInteractions(walletTransactionRepository);
    }

    @Test
    void refundCancelledJob_handlesSinglePurchaseAndFreeTrialCapAndSlotRelease() {
        UUID companyId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        Company company = Company.builder()
                .id(companyId)
                .creditBalance(BigDecimal.valueOf(50000))
                .hasUsedFreeJob(true)
                .freeJobRefundCount(0)
                .build();

        when(companyRepository.findByIdForUpdate(companyId)).thenReturn(Optional.of(company));

        // SINGLE_PURCHASE refunds 100k into wallet + logs WalletTransaction
        String singleOutcome = billingService.refundCancelledJob(companyId, jobId, "Backend Java", "SINGLE_PURCHASE");
        assertEquals("WALLET_REFUNDED", singleOutcome);
        assertEquals(BigDecimal.valueOf(150000), company.getCreditBalance());
        verify(walletTransactionRepository, times(1)).save(any(WalletTransaction.class));

        // FREE_TRIAL restores once (freeJobRefundCount: 0 -> 1)
        String freeFirst = billingService.refundCancelledJob(companyId, jobId, "Free Job 1", "FREE_TRIAL");
        assertEquals("FREE_TRIAL_RESTORED", freeFirst);
        assertFalse(company.getHasUsedFreeJob());
        assertEquals(1, company.getFreeJobRefundCount());

        // Second FREE_TRIAL refund blocked by anti-abuse cap (1/MST)
        company.setHasUsedFreeJob(true);
        String freeSecond = billingService.refundCancelledJob(companyId, jobId, "Free Job 2", "FREE_TRIAL");
        assertEquals("FREE_TRIAL_REFUND_LIMIT_REACHED", freeSecond);
        assertTrue(company.getHasUsedFreeJob());
        assertEquals(1, company.getFreeJobRefundCount());

        // SUBSCRIPTION_SLOT simply releases slot
        String slotOutcome = billingService.refundCancelledJob(companyId, jobId, "Slot Job", "SUBSCRIPTION_SLOT");
        assertEquals("SUBSCRIPTION_SLOT_RELEASED", slotOutcome);
    }

    @Test
    void chargeForJobPosting_fallsBackFromFullSubscriptionToFreeTrialThenSinglePurchase() {
        UUID companyId = UUID.randomUUID();
        Company company = Company.builder()
                .id(companyId).hasUsedFreeJob(false)
                .creditBalance(BigDecimal.valueOf(250000))
                .heldCreditBalance(BigDecimal.valueOf(100000))
                .build();
        CompanySubscription sub = CompanySubscription.builder()
                .companyId(companyId).planId(3).status("ACTIVE").endDate(Instant.now().plus(10, ChronoUnit.DAYS)).build();
        SubscriptionPlan basicPlan = SubscriptionPlan.builder()
                .id(3).planCode("BASIC").maxConcurrentJobs(3).hasPriorityDisplay(false).build();

        when(companyRepository.findByIdForUpdate(companyId)).thenReturn(Optional.of(company));
        when(subscriptionRepository.findByCompanyIdAndStatus(companyId, "ACTIVE")).thenReturn(Optional.of(sub));
        when(subscriptionPlanRepository.findById(3)).thenReturn(Optional.of(basicPlan));

        // Slots full (3/3) -> falls back to FREE_TRIAL
        JobFundingResult first = billingService.chargeForJobPosting(companyId, "Job 1", 3);
        assertEquals("FREE_TRIAL", first.fundingSource());
        assertFalse(first.priorityDisplay());
        assertTrue(company.getHasUsedFreeJob());

        // Slots full & free trial already used -> falls back to SINGLE_PURCHASE (100k)
        JobFundingResult second = billingService.chargeForJobPosting(companyId, "Job 2", 3);
        assertEquals("SINGLE_PURCHASE", second.fundingSource());
        assertFalse(second.priorityDisplay());
        assertEquals(BigDecimal.valueOf(150000), company.getCreditBalance());

        ArgumentCaptor<WalletTransaction> txCaptor = ArgumentCaptor.forClass(WalletTransaction.class);
        verify(walletTransactionRepository).save(txCaptor.capture());
        assertEquals("SINGLE_JOB_PURCHASE", txCaptor.getValue().getTransactionType());
        assertEquals(BigDecimal.valueOf(100000), txCaptor.getValue().getAmount());
    }

    @Test
    void chargeForJobPosting_throwsWhenInsufficientAvailableWalletBalance() {
        UUID companyId = UUID.randomUUID();
        Company company = Company.builder()
                .id(companyId).hasUsedFreeJob(true)
                .creditBalance(BigDecimal.valueOf(150000))
                .heldCreditBalance(BigDecimal.valueOf(100000)) // only 50k available
                .build();

        when(companyRepository.findByIdForUpdate(companyId)).thenReturn(Optional.of(company));
        when(subscriptionRepository.findByCompanyIdAndStatus(companyId, "ACTIVE")).thenReturn(Optional.empty());

        assertThrows(BusinessException.class,
                () -> billingService.chargeForJobPosting(companyId, "Job X", 0));
        verifyNoInteractions(walletTransactionRepository);
    }

    @Test
    void holdForInvitation_prefersMonthlyQuotaWhenAvailable() {
        UUID companyId = UUID.randomUUID();
        LocalDate now = LocalDate.now();
        Company company = Company.builder().id(companyId).creditBalance(BigDecimal.valueOf(500000)).heldCreditBalance(BigDecimal.ZERO).build();
        MonthlyQuotaLedger ledger = MonthlyQuotaLedger.builder()
                .companyId(companyId).cycleYear(now.getYear()).cycleMonth(now.getMonthValue())
                .allocatedQuota(5).rewardedQuota(1).refundedQuota(0).usedQuota(4).heldQuota(1)
                .expiresAt(Instant.now().plus(10, ChronoUnit.DAYS)).build();

        when(companyRepository.findByIdForUpdate(companyId)).thenReturn(Optional.of(company));
        when(quotaLedgerRepository.findByCompanyIdAndCycleYearAndCycleMonthForUpdate(
                companyId, now.getYear(), now.getMonthValue())).thenReturn(Optional.of(ledger));

        InvitationHoldResult result = billingService.holdForInvitation(companyId);

        assertEquals("MONTHLY_QUOTA", result.billingMethod());
        assertEquals(BigDecimal.ZERO, result.unlockFeeCharged());
        assertEquals(2, ledger.getHeldQuota());
        verify(quotaLedgerRepository).save(ledger);
    }

    @Test
    void holdForInvitation_fallsBackToWalletUsingActivePlanExtraUnlockPrice() {
        UUID companyId = UUID.randomUUID();
        LocalDate now = LocalDate.now();
        Company company = Company.builder()
                .id(companyId).creditBalance(BigDecimal.valueOf(200000)).heldCreditBalance(BigDecimal.ZERO).build();
        CompanySubscription sub = CompanySubscription.builder()
                .companyId(companyId).planId(4).status("ACTIVE").endDate(Instant.now().plus(10, ChronoUnit.DAYS)).build();
        SubscriptionPlan proPlan = SubscriptionPlan.builder()
                .id(4).planCode("PRO").extraUnlockPrice(BigDecimal.valueOf(75000)).build();

        when(companyRepository.findByIdForUpdate(companyId)).thenReturn(Optional.of(company));
        when(quotaLedgerRepository.findByCompanyIdAndCycleYearAndCycleMonthForUpdate(
                companyId, now.getYear(), now.getMonthValue())).thenReturn(Optional.empty());
        when(subscriptionRepository.findByCompanyIdAndStatus(companyId, "ACTIVE")).thenReturn(Optional.of(sub));
        when(subscriptionPlanRepository.findById(4)).thenReturn(Optional.of(proPlan));

        InvitationHoldResult result = billingService.holdForInvitation(companyId);

        assertEquals("WALLET_CREDIT", result.billingMethod());
        assertEquals(BigDecimal.valueOf(75000), result.unlockFeeCharged());
        assertEquals(BigDecimal.valueOf(75000), company.getHeldCreditBalance());
        verify(companyRepository).save(company);
    }

    @Test
    void holdForInvitation_defaultsTo100kWhenNoActiveSubscription() {
        UUID companyId = UUID.randomUUID();
        LocalDate now = LocalDate.now();
        Company company = Company.builder()
                .id(companyId).creditBalance(BigDecimal.valueOf(200000)).heldCreditBalance(BigDecimal.ZERO).build();

        when(companyRepository.findByIdForUpdate(companyId)).thenReturn(Optional.of(company));
        when(quotaLedgerRepository.findByCompanyIdAndCycleYearAndCycleMonthForUpdate(
                companyId, now.getYear(), now.getMonthValue())).thenReturn(Optional.empty());
        when(subscriptionRepository.findByCompanyIdAndStatus(companyId, "ACTIVE")).thenReturn(Optional.empty());

        InvitationHoldResult result = billingService.holdForInvitation(companyId);

        assertEquals("WALLET_CREDIT", result.billingMethod());
        assertEquals(BigDecimal.valueOf(100000), result.unlockFeeCharged());
        assertEquals(BigDecimal.valueOf(100000), company.getHeldCreditBalance());
    }

    @Test
    void releaseAndCaptureInvitationHold_useSentAtCycleMonth() {
        UUID companyId = UUID.randomUUID();
        UUID invitationId = UUID.randomUUID();
        Instant sentAt = Instant.now().minus(45, ChronoUnit.DAYS);
        LocalDate expectedCycle = sentAt.atZone(ZoneId.systemDefault()).toLocalDate();

        MonthlyQuotaLedger ledger = MonthlyQuotaLedger.builder()
                .companyId(companyId).cycleYear(expectedCycle.getYear()).cycleMonth(expectedCycle.getMonthValue())
                .allocatedQuota(5).heldQuota(1).usedQuota(0)
                .expiresAt(Instant.now().plus(10, ChronoUnit.DAYS)).build();

        when(quotaLedgerRepository.findByCompanyIdAndCycleYearAndCycleMonthForUpdate(
                companyId, expectedCycle.getYear(), expectedCycle.getMonthValue())).thenReturn(Optional.of(ledger));

        billingService.captureInvitationHold(companyId, invitationId, "MONTHLY_QUOTA", BigDecimal.ZERO, sentAt);
        assertEquals(0, ledger.getHeldQuota());
        assertEquals(1, ledger.getUsedQuota());

        ledger.setHeldQuota(1);
        billingService.releaseInvitationHold(companyId, "MONTHLY_QUOTA", BigDecimal.ZERO, sentAt);
        assertEquals(0, ledger.getHeldQuota());

        verify(quotaLedgerRepository, times(2)).findByCompanyIdAndCycleYearAndCycleMonthForUpdate(
                companyId, expectedCycle.getYear(), expectedCycle.getMonthValue());
    }
}
