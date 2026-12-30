package com.anondev.platform.modules.job.service.impl;

import com.anondev.platform.common.BusinessException;
import com.anondev.platform.integration.ai.AiSanitizerService;
import com.anondev.platform.modules.assessment.entity.TechnicalTest;
import com.anondev.platform.modules.assessment.repository.TechnicalTestRepository;
import com.anondev.platform.modules.assessment.repository.TestAttemptRepository;
import com.anondev.platform.modules.auth.entity.User;
import com.anondev.platform.modules.auth.repository.UserRepository;
import com.anondev.platform.modules.billing.dto.JobFundingResult;
import com.anondev.platform.modules.billing.service.BillingService;
import com.anondev.platform.modules.company.entity.Company;
import com.anondev.platform.modules.company.repository.CompanyRepository;
import com.anondev.platform.modules.job.dto.CancelJobResult;
import com.anondev.platform.modules.job.dto.JobPostingResponse;
import com.anondev.platform.modules.job.dto.UpdateJobRequest;
import com.anondev.platform.modules.job.entity.JobPosting;
import com.anondev.platform.modules.job.repository.JobPostingRepository;
import com.anondev.platform.modules.job.service.JobLifecycleScheduler;
import com.anondev.platform.modules.matching.repository.InterviewInvitationRepository;
import com.anondev.platform.modules.notification.service.NotificationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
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
class JobServiceImplTest {

    @Mock private JobPostingRepository jobPostingRepository;
    @Mock private CompanyRepository companyRepository;
    @Mock private TechnicalTestRepository technicalTestRepository;
    @Mock private TestAttemptRepository testAttemptRepository;
    @Mock private InterviewInvitationRepository invitationRepository;
    @Mock private AiSanitizerService aiSanitizerService;
    @Mock private BillingService billingService;
    @Mock private UserRepository userRepository;
    @Mock private NotificationService notificationService;

    @InjectMocks
    private JobServiceImpl jobService;

    private void stubEmployer(String email, UUID userId, Company company) {
        when(userRepository.findByEmail(email)).thenReturn(Optional.of(User.builder().id(userId).email(email).build()));
        lenient().when(companyRepository.findByOwnerUserId(userId)).thenReturn(Optional.of(company));
        lenient().when(companyRepository.findByOwnerUserIdForUpdate(userId)).thenReturn(Optional.of(company));
    }

    @Test
    void editJob_locksTitleScoreAndTestWhenCandidatesStarted() {
        String email = "hr@techcorp.vn";
        UUID userId = UUID.randomUUID();
        UUID companyId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        Company company = Company.builder().id(companyId).ownerUserId(userId).build();
        stubEmployer(email, userId, company);

        JobPosting job = JobPosting.builder()
                .id(jobId).companyId(companyId).title("Backend Java").minPassScore(BigDecimal.valueOf(80))
                .descriptionSanitized("Old desc").provinceCity("Ha Noi").workMode("HYBRID")
                .status("ACTIVE").fundingSource("SINGLE_PURCHASE").build();
        TechnicalTest test = TechnicalTest.builder().jobPostingId(jobId).title("Algo Test")
                .problemStatement("Solve X").timeLimitMinutes(45).build();

        when(jobPostingRepository.findByIdForUpdate(jobId)).thenReturn(Optional.of(job));
        when(technicalTestRepository.findByJobPostingId(jobId)).thenReturn(Optional.of(test));
        when(testAttemptRepository.countByJobPostingId(jobId)).thenReturn(2L);

        // Changing title must fail
        assertThrows(BusinessException.class, () -> jobService.updateJob(email, jobId,
                UpdateJobRequest.builder().title("Different Role").build()));

        // Changing minPassScore must fail
        assertThrows(BusinessException.class, () -> jobService.updateJob(email, jobId,
                UpdateJobRequest.builder().minPassScore(BigDecimal.valueOf(60)).build()));

        // Changing test content must fail
        assertThrows(BusinessException.class, () -> jobService.updateJob(email, jobId,
                UpdateJobRequest.builder().problemStatement("Brand new problem").build()));

        // Editing description, city, salary is allowed
        when(aiSanitizerService.sanitizeText("Updated desc")).thenReturn("Updated desc");
        when(jobPostingRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(testAttemptRepository.aggregateCountsByJobPostingIds(anyCollection())).thenReturn(List.of());
        when(invitationRepository.countUnlockedByJobPostingIds(anyCollection())).thenReturn(List.of());

        JobPostingResponse updated = jobService.updateJob(email, jobId,
                UpdateJobRequest.builder()
                        .description("Updated desc")
                        .provinceCity("TP Ho Chi Minh")
                        .salaryMin(BigDecimal.valueOf(30_000_000))
                        .salaryMax(BigDecimal.valueOf(50_000_000))
                        .build());

        assertEquals("Updated desc", updated.getDescriptionSanitized());
        assertEquals("TP Ho Chi Minh", updated.getProvinceCity());
        assertEquals("Backend Java", updated.getTitle());
    }

    @Test
    void editJob_allowsFullEditWhenZeroCandidatesStarted() {
        String email = "hr@techcorp.vn";
        UUID userId = UUID.randomUUID();
        UUID companyId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        Company company = Company.builder().id(companyId).ownerUserId(userId).build();
        stubEmployer(email, userId, company);

        JobPosting job = JobPosting.builder()
                .id(jobId).companyId(companyId).title("Backend Java").minPassScore(BigDecimal.valueOf(80))
                .descriptionSanitized("Old").provinceCity("Ha Noi").workMode("HYBRID")
                .status("ACTIVE").fundingSource("SINGLE_PURCHASE").build();
        TechnicalTest test = TechnicalTest.builder().jobPostingId(jobId).title("Old Test")
                .problemStatement("Old P").timeLimitMinutes(45).build();

        when(jobPostingRepository.findByIdForUpdate(jobId)).thenReturn(Optional.of(job));
        when(technicalTestRepository.findByJobPostingId(jobId)).thenReturn(Optional.of(test));
        when(testAttemptRepository.countByJobPostingId(jobId)).thenReturn(0L);
        when(jobPostingRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(testAttemptRepository.aggregateCountsByJobPostingIds(anyCollection())).thenReturn(List.of());
        when(invitationRepository.countUnlockedByJobPostingIds(anyCollection())).thenReturn(List.of());

        JobPostingResponse updated = jobService.updateJob(email, jobId,
                UpdateJobRequest.builder()
                        .title("Senior Go")
                        .minPassScore(BigDecimal.valueOf(75))
                        .testTitle("Go Concurrency Test")
                        .problemStatement("Worker Pool")
                        .timeLimitMinutes(60)
                        .build());

        assertEquals("Senior Go", updated.getTitle());
        assertEquals(BigDecimal.valueOf(75), updated.getMinPassScore());
        assertEquals("Go Concurrency Test", updated.getTestTitle());
        verify(technicalTestRepository).save(test);
    }

    @Test
    void pauseAndResume_capsCompensationAt14DaysCumulative() {
        String email = "hr@techcorp.vn";
        UUID userId = UUID.randomUUID();
        UUID companyId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        Company company = Company.builder().id(companyId).ownerUserId(userId).build();
        stubEmployer(email, userId, company);

        Instant originalExpiry = Instant.now().plus(10, ChronoUnit.DAYS);
        // Already used 10 days of pause, now paused for 8 more days -> only 4 days compensation allowed!
        JobPosting job = JobPosting.builder()
                .id(jobId).companyId(companyId).status("PAUSED")
                .expiresAt(originalExpiry)
                .pausedDaysUsed(10)
                .pausedSecondsUsed(10L * JobServiceImpl.SECONDS_PER_DAY)
                .pauseCount(1)
                .pausedAt(Instant.now().minus(8, ChronoUnit.DAYS))
                .fundingSource("SINGLE_PURCHASE")
                .build();

        when(jobPostingRepository.findByIdForUpdate(jobId)).thenReturn(Optional.of(job));
        when(jobPostingRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(testAttemptRepository.aggregateCountsByJobPostingIds(anyCollection())).thenReturn(List.of());
        when(invitationRepository.countUnlockedByJobPostingIds(anyCollection())).thenReturn(List.of());

        JobPostingResponse resumed = jobService.resumeJob(email, jobId);

        assertEquals("ACTIVE", resumed.getStatus());
        assertEquals(14, resumed.getPausedDaysUsed());
        assertNull(resumed.getPausedAt());
        long diffDays = ChronoUnit.DAYS.between(originalExpiry, resumed.getExpiresAt());
        assertEquals(4, diffDays);
    }

    @Test
    void pauseJob_blocksThirdPauseWhenPauseCountReaches2() {
        String email = "hr@techcorp.vn";
        UUID userId = UUID.randomUUID();
        UUID companyId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        Company company = Company.builder().id(companyId).ownerUserId(userId).build();
        stubEmployer(email, userId, company);

        JobPosting job = JobPosting.builder()
                .id(jobId).companyId(companyId).status("ACTIVE")
                .expiresAt(Instant.now().plus(20, ChronoUnit.DAYS))
                .pausedDaysUsed(2)
                .pausedSecondsUsed(2L * JobServiceImpl.SECONDS_PER_DAY)
                .pauseCount(0)
                .fundingSource("SINGLE_PURCHASE")
                .build();

        when(jobPostingRepository.findByIdForUpdate(jobId)).thenReturn(Optional.of(job));
        when(jobPostingRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(testAttemptRepository.aggregateCountsByJobPostingIds(anyCollection())).thenReturn(List.of());
        when(invitationRepository.countUnlockedByJobPostingIds(anyCollection())).thenReturn(List.of());

        // 1st pause succeeds
        JobPostingResponse p1 = jobService.pauseJob(email, jobId);
        assertEquals("PAUSED", p1.getStatus());
        assertEquals(1, p1.getPauseCount());

        // Simulate resumed & pause 2nd time succeeds
        job.setStatus("ACTIVE");
        job.setPausedAt(null);
        JobPostingResponse p2 = jobService.pauseJob(email, jobId);
        assertEquals("PAUSED", p2.getStatus());
        assertEquals(2, p2.getPauseCount());

        // Simulate resumed & 3rd pause must be rejected
        job.setStatus("ACTIVE");
        job.setPausedAt(null);
        assertThrows(BusinessException.class, () -> jobService.pauseJob(email, jobId));
    }

    @Test
    void cancelJob_within48hZeroAttempts_cancelsAndRefunds() {
        String email = "hr@techcorp.vn";
        UUID userId = UUID.randomUUID();
        UUID companyId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        Company company = Company.builder().id(companyId).ownerUserId(userId).build();
        stubEmployer(email, userId, company);

        JobPosting job = JobPosting.builder()
                .id(jobId).companyId(companyId).title("Java Dev").status("ACTIVE")
                .fundingSource("SINGLE_PURCHASE")
                .publishedAt(Instant.now().minus(12, ChronoUnit.HOURS))
                .build();

        when(jobPostingRepository.findByIdForUpdate(jobId)).thenReturn(Optional.of(job));
        when(testAttemptRepository.countByJobPostingId(jobId)).thenReturn(0L);
        when(jobPostingRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(billingService.refundCancelledJob(companyId, jobId, "Java Dev", "SINGLE_PURCHASE")).thenReturn("WALLET_REFUNDED");
        when(testAttemptRepository.aggregateCountsByJobPostingIds(anyCollection())).thenReturn(List.of());
        when(invitationRepository.countUnlockedByJobPostingIds(anyCollection())).thenReturn(List.of());

        CancelJobResult result = jobService.cancelJob(email, jobId);

        assertEquals("CANCELLED", result.job().getStatus());
        assertEquals("WALLET_REFUNDED", result.refundOutcome());
        verify(billingService).refundCancelledJob(companyId, jobId, "Java Dev", "SINGLE_PURCHASE");
    }

    @Test
    void cancelJob_after48hOrWithAttempts_closesWithoutRefund() {
        String email = "hr@techcorp.vn";
        UUID userId = UUID.randomUUID();
        UUID companyId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        Company company = Company.builder().id(companyId).ownerUserId(userId).build();
        stubEmployer(email, userId, company);

        JobPosting job = JobPosting.builder()
                .id(jobId).companyId(companyId).title("Java Dev").status("ACTIVE")
                .fundingSource("SINGLE_PURCHASE")
                .publishedAt(Instant.now().minus(6, ChronoUnit.HOURS))
                .build();

        when(jobPostingRepository.findByIdForUpdate(jobId)).thenReturn(Optional.of(job));
        when(testAttemptRepository.countByJobPostingId(jobId)).thenReturn(1L);
        when(jobPostingRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(testAttemptRepository.aggregateCountsByJobPostingIds(anyCollection())).thenReturn(List.of());
        when(invitationRepository.countUnlockedByJobPostingIds(anyCollection())).thenReturn(List.of());

        CancelJobResult result = jobService.cancelJob(email, jobId);

        assertEquals("CLOSED", result.job().getStatus());
        assertEquals("NO_REFUND", result.refundOutcome());
        verifyNoInteractions(billingService);
    }

    @Test
    void cancelJob_rejectsNonActiveNonPaused() {
        String email = "hr@techcorp.vn";
        UUID userId = UUID.randomUUID();
        UUID companyId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        Company company = Company.builder().id(companyId).ownerUserId(userId).build();
        stubEmployer(email, userId, company);

        JobPosting job = JobPosting.builder()
                .id(jobId).companyId(companyId).status("EXPIRED").fundingSource("SINGLE_PURCHASE").build();
        when(jobPostingRepository.findByIdForUpdate(jobId)).thenReturn(Optional.of(job));

        assertThrows(BusinessException.class, () -> jobService.cancelJob(email, jobId));
        verifyNoInteractions(billingService);
    }

    @Test
    void renewJob_onlyAllowsActiveOrExpired_andUsesMaxNowOrExpiresAtPlus30Days() {
        String email = "hr@techcorp.vn";
        UUID userId = UUID.randomUUID();
        UUID companyId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        Company company = Company.builder().id(companyId).ownerUserId(userId).isTaxVerified(true).isBlockedByOverdueStatus(false).build();
        stubEmployer(email, userId, company);

        // CANCELLED cannot be renewed
        JobPosting cancelled = JobPosting.builder().id(jobId).companyId(companyId).status("CANCELLED").build();
        when(jobPostingRepository.findByIdForUpdate(jobId)).thenReturn(Optional.of(cancelled));
        assertThrows(BusinessException.class, () -> jobService.renewJob(email, jobId));

        // ACTIVE job expiring in 5 days -> renewed to +35 days from now (expiresAt + 30 days)
        Instant existingExpiry = Instant.now().plus(5, ChronoUnit.DAYS);
        JobPosting active = JobPosting.builder()
                .id(jobId).companyId(companyId).title("Java Dev").status("ACTIVE")
                .fundingSource("SINGLE_PURCHASE").expiresAt(existingExpiry)
                .pausedDaysUsed(10).pausedSecondsUsed(10L * JobServiceImpl.SECONDS_PER_DAY)
                .build();
        when(jobPostingRepository.findByIdForUpdate(jobId)).thenReturn(Optional.of(active));
        when(jobPostingRepository.countByCompanyIdAndStatusInAndIdNot(eq(companyId), anyCollection(), eq(jobId))).thenReturn(1L);
        when(billingService.chargeForJobPosting(companyId, "Java Dev", 1L))
                .thenReturn(new JobFundingResult("SUBSCRIPTION_SLOT", true, "PRO"));
        when(jobPostingRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(testAttemptRepository.aggregateCountsByJobPostingIds(anyCollection())).thenReturn(List.of());
        when(invitationRepository.countUnlockedByJobPostingIds(anyCollection())).thenReturn(List.of());

        JobPostingResponse renewed = jobService.renewJob(email, jobId);

        assertEquals("ACTIVE", renewed.getStatus());
        assertEquals("PRO", renewed.getBillingSource());
        assertEquals(0, renewed.getPausedDaysUsed());
        assertEquals(30, ChronoUnit.DAYS.between(existingExpiry, renewed.getExpiresAt()));
    }

    @Test
    void publicProjection_doesNotExposeProblemStatementOrFunnelMetrics() {
        JobPosting job = JobPosting.builder()
                .id(UUID.randomUUID()).companyId(UUID.randomUUID()).title("Secret Job")
                .fundingSource("SUBSCRIPTION_SLOT").billingPlanCode("PRO").status("ACTIVE").build();

        JobPostingResponse publicResp = JobPostingResponse.fromEntity(job);
        assertNull(publicResp.getProblemStatement());
        assertNull(publicResp.getTestTitle());
        assertNull(publicResp.getStartedCount());
        assertEquals("PRO", publicResp.getBillingSource());
    }

    @Test
    void scheduler_autoResumesAtCumulative14DaysAndArchivesAfter30DaysExpired() {
        JobLifecycleScheduler scheduler = new JobLifecycleScheduler(jobPostingRepository, companyRepository, notificationService);
        Instant now = Instant.now();

        UUID pausedId = UUID.randomUUID();
        Instant initialExpiry = now.plus(5, ChronoUnit.DAYS);
        JobPosting paused = JobPosting.builder()
                .id(pausedId).status("PAUSED")
                .pausedDaysUsed(10)
                .pausedSecondsUsed(10L * JobServiceImpl.SECONDS_PER_DAY)
                .pausedAt(now.minus(5, ChronoUnit.DAYS))
                .expiresAt(initialExpiry)
                .build();

        UUID expiredId = UUID.randomUUID();
        JobPosting expired = JobPosting.builder()
                .id(expiredId).status("EXPIRED")
                .expiresAt(now.minus(31, ChronoUnit.DAYS))
                .build();

        when(jobPostingRepository.findByStatusAndPausedAtIsNotNull("PAUSED")).thenReturn(List.of(paused));
        when(jobPostingRepository.findByIdForUpdate(pausedId)).thenReturn(Optional.of(paused));
        when(jobPostingRepository.findByStatusAndExpiresAtBefore(eq("EXPIRED"), any(Instant.class))).thenReturn(List.of(expired));
        when(jobPostingRepository.findByIdForUpdate(expiredId)).thenReturn(Optional.of(expired));

        int resumedCount = scheduler.autoResumeMaxPausedJobs(now);
        int archivedCount = scheduler.archiveExpiredJobs(now);

        assertEquals(1, resumedCount);
        assertEquals("ACTIVE", paused.getStatus());
        assertEquals(14, paused.getPausedDaysUsed());
        // Compensation capped at 14 - 10 = 4 days
        assertEquals(4, ChronoUnit.DAYS.between(initialExpiry, paused.getExpiresAt()));

        assertEquals(1, archivedCount);
        assertEquals("ARCHIVED", expired.getStatus());
    }

    @Test
    void scheduler_sends48hReminderOnceWhenPauseRemainingWithin48h() {
        JobLifecycleScheduler scheduler = new JobLifecycleScheduler(jobPostingRepository, companyRepository, notificationService);
        Instant now = Instant.now();
        UUID jobId = UUID.randomUUID();
        UUID companyId = UUID.randomUUID();
        UUID ownerUserId = UUID.randomUUID();

        // 12 days used + 12h elapsed = 12.5 days used -> 36h remaining (<= 48h window)
        JobPosting paused = JobPosting.builder()
                .id(jobId)
                .companyId(companyId)
                .title("Senior Go")
                .status("PAUSED")
                .pausedDaysUsed(12)
                .pausedSecondsUsed(12L * JobServiceImpl.SECONDS_PER_DAY)
                .pausedAt(now.minus(12, ChronoUnit.HOURS))
                .pauseReminder48hSentAt(null)
                .build();

        when(jobPostingRepository.findByStatusAndPausedAtIsNotNullAndPauseReminder48hSentAtIsNull("PAUSED"))
                .thenReturn(List.of(paused));
        when(jobPostingRepository.findByIdForUpdate(jobId)).thenReturn(Optional.of(paused));
        when(companyRepository.findById(companyId)).thenReturn(Optional.of(
                Company.builder().id(companyId).ownerUserId(ownerUserId).build()
        ));

        int sentFirst = scheduler.sendPauseExpiry48hReminders(now);
        assertEquals(1, sentFirst);
        assertNotNull(paused.getPauseReminder48hSentAt());
        verify(notificationService, times(1)).createNotification(
                eq(ownerUserId),
                eq("JOB_PAUSE_EXPIRING_48H"),
                contains("Senior Go"),
                contains("36 giờ"),
                eq(jobId)
        );

        // Second run must NOT resend
        int sentSecond = scheduler.sendPauseExpiry48hReminders(now);
        assertEquals(0, sentSecond);
        verify(notificationService, times(1)).createNotification(any(), any(), any(), any(), any());
    }
}
