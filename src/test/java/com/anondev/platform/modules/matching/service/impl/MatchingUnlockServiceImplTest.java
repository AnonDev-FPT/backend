package com.anondev.platform.modules.matching.service.impl;

import com.anondev.platform.integration.ai.AiSanitizerService;
import com.anondev.platform.modules.assessment.entity.TestAttempt;
import com.anondev.platform.modules.assessment.repository.TestAttemptRepository;
import com.anondev.platform.modules.auth.repository.UserRepository;
import com.anondev.platform.modules.billing.entity.MonthlyQuotaLedger;
import com.anondev.platform.modules.billing.repository.MonthlyQuotaLedgerRepository;
import com.anondev.platform.modules.billing.repository.WalletTransactionRepository;
import com.anondev.platform.modules.candidate.entity.CandidateBlindProfile;
import com.anondev.platform.modules.candidate.repository.BlindProfileRepository;
import com.anondev.platform.modules.candidate.repository.IdentityVaultRepository;
import com.anondev.platform.modules.company.entity.Company;
import com.anondev.platform.modules.company.repository.CompanyRepository;
import com.anondev.platform.modules.job.entity.JobPosting;
import com.anondev.platform.modules.job.repository.JobPostingRepository;
import com.anondev.platform.modules.matching.dto.BlindCandidateCardDto;
import com.anondev.platform.modules.matching.dto.RespondInvitationRequest;
import com.anondev.platform.modules.matching.entity.InterviewInvitation;
import com.anondev.platform.modules.matching.repository.InterviewInvitationRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MatchingUnlockServiceImplTest {

    @Mock private InterviewInvitationRepository invitationRepository;
    @Mock private CompanyRepository companyRepository;
    @Mock private TestAttemptRepository testAttemptRepository;
    @Mock private BlindProfileRepository blindProfileRepository;
    @Mock private IdentityVaultRepository identityVaultRepository;
    @Mock private JobPostingRepository jobPostingRepository;
    @Mock private MonthlyQuotaLedgerRepository quotaLedgerRepository;
    @Mock private WalletTransactionRepository walletTransactionRepository;
    @Mock private AiSanitizerService aiSanitizerService;
    @Mock private UserRepository userRepository;
    @Spy private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private MatchingUnlockServiceImpl service;

    @Test
    void getQualifiedCandidatesForJob_batchesBlindProfilesAndInvitations() {
        UUID companyId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID cand1 = UUID.randomUUID();
        UUID cand2 = UUID.randomUUID();

        JobPosting job = JobPosting.builder().id(jobId).companyId(companyId).title("Backend Java").build();
        TestAttempt a1 = TestAttempt.builder().id(UUID.randomUUID()).jobPostingId(jobId).candidateId(cand1)
                .totalScore(BigDecimal.valueOf(90)).isPassedThreshold(true).build();
        TestAttempt a2 = TestAttempt.builder().id(UUID.randomUUID()).jobPostingId(jobId).candidateId(cand2)
                .totalScore(BigDecimal.valueOf(80)).isPassedThreshold(true).build();

        CandidateBlindProfile p1 = CandidateBlindProfile.builder().candidateId(cand1).candidateCode("CAND-11111")
                .provinceCity("HCM").workMode("HYBRID").primaryTechStack("[\"Java\"]").build();
        CandidateBlindProfile p2 = CandidateBlindProfile.builder().candidateId(cand2).candidateCode("CAND-22222")
                .provinceCity("HN").workMode("REMOTE").primaryTechStack("[\"Spring\"]").build();

        InterviewInvitation inv1 = InterviewInvitation.builder().id(UUID.randomUUID()).jobPostingId(jobId)
                .candidateId(cand1).invitationStatus("ACCEPTED_UNLOCKED").build();

        when(jobPostingRepository.findById(jobId)).thenReturn(Optional.of(job));
        when(testAttemptRepository.findByJobPostingIdAndIsPassedThreshold(jobId, true)).thenReturn(List.of(a1, a2));
        when(blindProfileRepository.findAllById(anyCollection())).thenReturn(List.of(p1, p2));
        when(invitationRepository.findByJobPostingIdAndCandidateIdIn(eq(jobId), anyCollection())).thenReturn(List.of(inv1));

        List<BlindCandidateCardDto> result = service.getQualifiedCandidatesForJob(jobId, companyId);

        assertEquals(2, result.size());
        assertTrue(result.get(0).getIsUnlocked());
        assertEquals("ACCEPTED_UNLOCKED", result.get(0).getInvitationStatus());
        assertFalse(result.get(1).getIsUnlocked());
        assertEquals("NONE", result.get(1).getInvitationStatus());

        verify(blindProfileRepository, times(1)).findAllById(anyCollection());
        verify(invitationRepository, times(1)).findByJobPostingIdAndCandidateIdIn(eq(jobId), anyCollection());
        verify(blindProfileRepository, never()).findById(any());
        verify(invitationRepository, never()).findByJobPostingIdAndCandidateId(any(), any());
    }

    @Test
    void respondAndReleaseHold_useSentAtCycleMonthRatherThanCurrentMonth() {
        UUID companyId = UUID.randomUUID();
        UUID candidateId = UUID.randomUUID();
        UUID invitationId = UUID.randomUUID();

        // Sent 45 days ago (guarantees a different month from LocalDate.now())
        Instant sentAt = Instant.now().minus(45, ChronoUnit.DAYS);
        LocalDate expectedCycle = sentAt.atZone(ZoneId.systemDefault()).toLocalDate();

        InterviewInvitation invitation = InterviewInvitation.builder()
                .id(invitationId)
                .companyId(companyId)
                .candidateId(candidateId)
                .billingMethod("MONTHLY_QUOTA")
                .invitationStatus("PENDING")
                .sentAt(sentAt)
                .expiresAt(Instant.now().plus(1, ChronoUnit.DAYS))
                .build();

        MonthlyQuotaLedger ledger = MonthlyQuotaLedger.builder()
                .id(UUID.randomUUID())
                .companyId(companyId)
                .cycleYear(expectedCycle.getYear())
                .cycleMonth(expectedCycle.getMonthValue())
                .allocatedQuota(5)
                .heldQuota(1)
                .usedQuota(0)
                .expiresAt(Instant.now().plus(10, ChronoUnit.DAYS))
                .build();

        when(invitationRepository.findByIdForUpdate(invitationId)).thenReturn(Optional.of(invitation));
        when(quotaLedgerRepository.findByCompanyIdAndCycleYearAndCycleMonthForUpdate(
                companyId, expectedCycle.getYear(), expectedCycle.getMonthValue()))
                .thenReturn(Optional.of(ledger));
        when(invitationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        InterviewInvitation result = service.respondInvitation(
                candidateId, invitationId, RespondInvitationRequest.builder().action("ACCEPT").build());

        assertEquals("ACCEPTED_UNLOCKED", result.getInvitationStatus());
        assertEquals(0, ledger.getHeldQuota());
        assertEquals(1, ledger.getUsedQuota());

        // Also verify releaseHold uses sentAt's cycle
        ledger.setHeldQuota(1);
        service.releaseHold(invitation);
        assertEquals(0, ledger.getHeldQuota());

        verify(quotaLedgerRepository, times(2)).findByCompanyIdAndCycleYearAndCycleMonthForUpdate(
                companyId, expectedCycle.getYear(), expectedCycle.getMonthValue());
    }

    @Test
    void expireInvitation_skipsReleaseHoldWhenAlreadyFinalized() {
        UUID invitationId = UUID.randomUUID();
        InterviewInvitation input = InterviewInvitation.builder().id(invitationId).invitationStatus("PENDING").build();
        InterviewInvitation locked = InterviewInvitation.builder().id(invitationId).invitationStatus("ACCEPTED_UNLOCKED").build();

        when(invitationRepository.findByIdForUpdate(invitationId)).thenReturn(Optional.of(locked));

        service.expireInvitation(input);

        verify(invitationRepository, never()).save(any());
        verifyNoInteractions(companyRepository, quotaLedgerRepository);
    }

    @Test
    void updateHiringStatus_countsFirstTransitionOnlyGrantsRewardAndUnblocksCompany() {
        UUID companyId = UUID.randomUUID();
        UUID invitationId = UUID.randomUUID();

        InterviewInvitation invitation = InterviewInvitation.builder()
                .id(invitationId)
                .companyId(companyId)
                .invitationStatus("ACCEPTED_UNLOCKED")
                .postUnlockHiringStatus("AWAITING_UPDATE")
                .build();

        Company company = Company.builder()
                .id(companyId)
                .statusUpdateCounter(4) // 5th update will trigger +1 rewardedQuota
                .isBlockedByOverdueStatus(true)
                .build();

        LocalDate now = LocalDate.now();
        MonthlyQuotaLedger ledger = MonthlyQuotaLedger.builder()
                .id(UUID.randomUUID())
                .companyId(companyId)
                .cycleYear(now.getYear())
                .cycleMonth(now.getMonthValue())
                .rewardedQuota(0)
                .expiresAt(Instant.now().plus(10, ChronoUnit.DAYS))
                .build();

        when(invitationRepository.findByIdForUpdate(invitationId)).thenReturn(Optional.of(invitation));
        when(companyRepository.findByIdForUpdate(companyId)).thenReturn(Optional.of(company));
        when(quotaLedgerRepository.findByCompanyIdAndCycleYearAndCycleMonthForUpdate(
                companyId, now.getYear(), now.getMonthValue())).thenReturn(Optional.of(ledger));
        when(invitationRepository.existsOverdueStatusInvitationsByCompanyId(eq(companyId), any(Instant.class)))
                .thenReturn(false);

        // First transition: AWAITING_UPDATE -> INTERVIEW_SCHEDULED
        service.updateHiringStatus(companyId, invitationId, "INTERVIEW_SCHEDULED");

        assertEquals(5, company.getStatusUpdateCounter());
        assertEquals(1, ledger.getRewardedQuota());
        assertFalse(company.getIsBlockedByOverdueStatus());

        // Second transition on same invitation: INTERVIEW_SCHEDULED -> HIRED (must NOT increment counter again)
        service.updateHiringStatus(companyId, invitationId, "HIRED");

        assertEquals(5, company.getStatusUpdateCounter());
        assertEquals(1, ledger.getRewardedQuota());
    }
}
