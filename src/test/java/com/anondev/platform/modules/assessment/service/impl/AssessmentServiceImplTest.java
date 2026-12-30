package com.anondev.platform.modules.assessment.service.impl;

import com.anondev.platform.common.BusinessException;
import com.anondev.platform.integration.ai.AiSanitizerService;
import com.anondev.platform.modules.assessment.dto.SubmitTestRequest;
import com.anondev.platform.modules.assessment.dto.TestAttemptSummaryDto;
import com.anondev.platform.modules.assessment.entity.TechnicalTest;
import com.anondev.platform.modules.assessment.entity.TestAttempt;
import com.anondev.platform.modules.assessment.repository.ProctoringLogRepository;
import com.anondev.platform.modules.assessment.repository.TechnicalTestRepository;
import com.anondev.platform.modules.assessment.repository.TestAttemptRepository;
import com.anondev.platform.modules.auth.repository.UserRepository;
import com.anondev.platform.modules.company.repository.CompanyRepository;
import com.anondev.platform.modules.job.entity.JobPosting;
import com.anondev.platform.modules.job.repository.JobPostingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AssessmentServiceImplTest {

    @Mock private TechnicalTestRepository technicalTestRepository;
    @Mock private TestAttemptRepository testAttemptRepository;
    @Mock private ProctoringLogRepository proctoringLogRepository;
    @Mock private JobPostingRepository jobPostingRepository;
    @Mock private AiSanitizerService aiSanitizerService;
    @Mock private UserRepository userRepository;
    @Mock private CompanyRepository companyRepository;

    @InjectMocks
    private AssessmentServiceImpl service;

    @Test
    void getJobTest_blocksNewAttemptOnExpiredJob() {
        UUID jobId = UUID.randomUUID();
        UUID candidateId = UUID.randomUUID();
        TechnicalTest test = TechnicalTest.builder().id(UUID.randomUUID()).jobPostingId(jobId).timeLimitMinutes(45).build();
        JobPosting expiredJob = JobPosting.builder().id(jobId).status("EXPIRED").expiresAt(Instant.now().minus(1, ChronoUnit.DAYS)).build();

        when(technicalTestRepository.findByJobPostingId(jobId)).thenReturn(Optional.of(test));
        when(testAttemptRepository.findFirstByJobPostingIdAndCandidateIdOrderByStartedAtDesc(jobId, candidateId)).thenReturn(Optional.empty());
        when(jobPostingRepository.findById(jobId)).thenReturn(Optional.of(expiredJob));

        assertThrows(BusinessException.class, () -> service.getJobTest(jobId, candidateId));
    }

    @Test
    void getJobTestAndSubmit_allowExistingStartedAttemptWithinTimeLimitEvenIfJobExpired() {
        UUID jobId = UUID.randomUUID();
        UUID candidateId = UUID.randomUUID();
        UUID testId = UUID.randomUUID();
        TechnicalTest test = TechnicalTest.builder().id(testId).jobPostingId(jobId).timeLimitMinutes(45).build();
        JobPosting expiredJob = JobPosting.builder().id(jobId).status("EXPIRED").minPassScore(BigDecimal.valueOf(80)).expiresAt(Instant.now().minus(5, ChronoUnit.MINUTES)).build();
        TestAttempt startedAttempt = TestAttempt.builder()
                .id(UUID.randomUUID()).jobPostingId(jobId).technicalTestId(testId).candidateId(candidateId)
                .startedAt(Instant.now().minus(10, ChronoUnit.MINUTES))
                .submittedAt(null)
                .build();

        when(technicalTestRepository.findByJobPostingId(jobId)).thenReturn(Optional.of(test));
        when(testAttemptRepository.findFirstByJobPostingIdAndCandidateIdOrderByStartedAtDesc(jobId, candidateId)).thenReturn(Optional.of(startedAttempt));

        // Can reopen test
        TechnicalTest reopened = service.getJobTest(jobId, candidateId);
        assertEquals(testId, reopened.getId());

        // Can submit existing attempt
        when(jobPostingRepository.findById(jobId)).thenReturn(Optional.of(expiredJob));
        when(aiSanitizerService.sanitizeText("code")).thenReturn("code");
        when(testAttemptRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        TestAttemptSummaryDto summary = service.submitTest(jobId, candidateId,
                SubmitTestRequest.builder().decree13ConsentAccepted(true).submittedCode("code").build());

        assertNotNull(summary.getSubmittedAt());
        assertTrue(summary.getIsPassedThreshold());
    }
}
