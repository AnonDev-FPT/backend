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
import com.anondev.platform.modules.job.dto.CreateJobRequest;
import com.anondev.platform.modules.job.dto.JobPostingResponse;
import com.anondev.platform.modules.job.dto.UpdateJobRequest;
import com.anondev.platform.modules.job.entity.JobPosting;
import com.anondev.platform.modules.job.repository.JobPostingRepository;
import com.anondev.platform.modules.job.service.JobService;
import com.anondev.platform.modules.matching.repository.InterviewInvitationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class JobServiceImpl implements JobService {

    public static final long SECONDS_PER_DAY = 86_400L;
    public static final long MAX_PAUSE_DAYS = 14L;
    public static final long MAX_PAUSE_SECONDS = MAX_PAUSE_DAYS * SECONDS_PER_DAY;
    public static final int MAX_PAUSE_COUNT = 2;
    public static final long PAUSE_REMINDER_WINDOW_SECONDS = 48L * 3600L;
    public static final List<String> OCCUPIED_SLOT_STATUSES = List.of("ACTIVE", "PAUSED");

    private final JobPostingRepository jobPostingRepository;
    private final CompanyRepository companyRepository;
    private final TechnicalTestRepository technicalTestRepository;
    private final TestAttemptRepository testAttemptRepository;
    private final InterviewInvitationRepository invitationRepository;
    private final AiSanitizerService aiSanitizerService;
    private final BillingService billingService;
    private final UserRepository userRepository;

    private User resolveUser(String userEmail) {
        return userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new BusinessException("User not found"));
    }

    public static long effectivePausedSeconds(JobPosting job) {
        if (job.getPausedSecondsUsed() != null && job.getPausedSecondsUsed() > 0) {
            return job.getPausedSecondsUsed();
        }
        int days = job.getPausedDaysUsed() != null ? Math.max(0, job.getPausedDaysUsed()) : 0;
        return days * SECONDS_PER_DAY;
    }

    @Override
    @Transactional
    public JobPostingResponse createJob(String userEmail, CreateJobRequest request) {
        return createJob(resolveUser(userEmail).getId(), request);
    }

    @Override
    @Transactional
    public JobPostingResponse createJob(UUID userId, CreateJobRequest request) {
        if (request.getSalaryMin() != null && request.getSalaryMax() != null
                && request.getSalaryMin().compareTo(request.getSalaryMax()) > 0) {
            throw new BusinessException("Minimum salary cannot exceed maximum salary.");
        }

        // Lock company record for transaction integrity (BR-24, BR-25)
        Company company = companyRepository.findByOwnerUserIdForUpdate(userId)
                .orElseThrow(() -> new BusinessException("Company profile not found for user"));

        // BR-17: Verified Tax ID required
        if (!Boolean.TRUE.equals(company.getIsTaxVerified())) {
            throw new BusinessException("Company Tax ID (KYB) must be verified before posting jobs (BR-17).");
        }

        // BR-09: Check blocked status due to overdue 14-day update
        if (Boolean.TRUE.equals(company.getIsBlockedByOverdueStatus())) {
            throw new BusinessException("Job posting blocked: Company has overdue candidate status updates (BR-09).");
        }

        // Count both ACTIVE and PAUSED jobs as occupied slots to prevent pause-abuse
        long occupiedSlots = jobPostingRepository.countByCompanyIdAndStatusIn(company.getId(), OCCUPIED_SLOT_STATUSES);
        JobFundingResult funding = billingService.chargeForJobPosting(company.getId(), request.getTitle(), occupiedSlots);

        String sanitizedDesc = aiSanitizerService.sanitizeText(request.getDescription());
        Instant now = Instant.now();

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
                .billingPlanCode(funding.billingPlanCode())
                .isPriorityDisplay(funding.priorityDisplay())
                .publishedAt(now)
                .expiresAt(now.plus(30, ChronoUnit.DAYS))
                .pausedDaysUsed(0)
                .pausedSecondsUsed(0L)
                .pauseCount(0)
                .status("ACTIVE")
                .build();
        job = jobPostingRepository.save(job);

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

        return JobPostingResponse.fromEntityForEmployer(job, test, 0, 0, 0, 0);
    }

    @Override
    @Transactional(readOnly = true)
    public List<JobPostingResponse> getJobsByCompany(String userEmail) {
        return getJobsByCompany(resolveUser(userEmail).getId());
    }

    @Override
    @Transactional(readOnly = true)
    public List<JobPostingResponse> getJobsByCompany(UUID userId) {
        Company company = companyRepository.findByOwnerUserId(userId)
                .orElseThrow(() -> new BusinessException("Company profile not found for user"));
        List<JobPosting> jobs = jobPostingRepository.findByCompanyIdOrderByPublishedAtDesc(company.getId());
        if (jobs.isEmpty()) {
            return List.of();
        }

        List<UUID> jobIds = jobs.stream().map(JobPosting::getId).toList();

        Map<UUID, TechnicalTest> testMap = technicalTestRepository.findByJobPostingIdIn(jobIds).stream()
                .collect(Collectors.toMap(TechnicalTest::getJobPostingId, Function.identity(), (a, b) -> a));

        Map<UUID, long[]> attemptCountsMap = new HashMap<>();
        for (Object[] row : testAttemptRepository.aggregateCountsByJobPostingIds(jobIds)) {
            UUID jId = (UUID) row[0];
            long started = toLong(row[1]);
            long submitted = toLong(row[2]);
            long qualified = toLong(row[3]);
            attemptCountsMap.put(jId, new long[]{started, submitted, qualified});
        }

        Map<UUID, Long> unlockedMap = new HashMap<>();
        for (Object[] row : invitationRepository.countUnlockedByJobPostingIds(jobIds)) {
            unlockedMap.put((UUID) row[0], toLong(row[1]));
        }

        return jobs.stream().map(job -> {
            long[] counts = attemptCountsMap.getOrDefault(job.getId(), new long[]{0, 0, 0});
            long unlocked = unlockedMap.getOrDefault(job.getId(), 0L);
            return JobPostingResponse.fromEntityForEmployer(
                    job,
                    testMap.get(job.getId()),
                    counts[0],
                    counts[1],
                    counts[2],
                    unlocked
            );
        }).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<JobPostingResponse> getActiveJobs() {
        return jobPostingRepository.findByStatusAndExpiresAtAfter("ACTIVE", Instant.now())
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

    @Override
    @Transactional
    public JobPostingResponse updateJob(String userEmail, UUID jobId, UpdateJobRequest request) {
        Company company = companyRepository.findByOwnerUserId(resolveUser(userEmail).getId())
                .orElseThrow(() -> new BusinessException("Company profile not found for user"));

        JobPosting job = jobPostingRepository.findByIdForUpdate(jobId)
                .orElseThrow(() -> new BusinessException("Job posting not found"));
        verifyOwnership(job, company.getId());

        if (!"ACTIVE".equalsIgnoreCase(job.getStatus()) && !"PAUSED".equalsIgnoreCase(job.getStatus())) {
            throw new BusinessException("Chỉ có thể chỉnh sửa tin đang ở trạng thái ACTIVE hoặc PAUSED.");
        }

        BigDecimal newSalaryMin = request.getSalaryMin() != null ? request.getSalaryMin() : job.getSalaryMin();
        BigDecimal newSalaryMax = request.getSalaryMax() != null ? request.getSalaryMax() : job.getSalaryMax();
        if (newSalaryMin != null && newSalaryMax != null && newSalaryMin.compareTo(newSalaryMax) > 0) {
            throw new BusinessException("Minimum salary cannot exceed maximum salary.");
        }

        TechnicalTest test = technicalTestRepository.findByJobPostingId(jobId).orElse(null);
        long startedCount = testAttemptRepository.countByJobPostingId(jobId);

        if (startedCount >= 1) {
            boolean titleChanged = request.getTitle() != null && !request.getTitle().trim().equals(job.getTitle());
            boolean scoreChanged = request.getMinPassScore() != null && job.getMinPassScore() != null
                    && request.getMinPassScore().compareTo(job.getMinPassScore()) != 0;
            boolean testChanged = test != null && (
                    (request.getTestTitle() != null && !request.getTestTitle().trim().equals(nullToEmpty(test.getTitle())))
                    || (request.getProblemStatement() != null && !request.getProblemStatement().trim().equals(nullToEmpty(test.getProblemStatement())))
                    || (request.getTimeLimitMinutes() != null && !Objects.equals(request.getTimeLimitMinutes(), test.getTimeLimitMinutes()))
                    || (request.getStarterCodeJson() != null && !request.getStarterCodeJson().equals(nullToEmpty(test.getStarterCodeJson())))
                    || (request.getTestCasesJson() != null && !request.getTestCasesJson().equals(nullToEmpty(test.getTestCasesJson())))
            );
            if (titleChanged || scoreChanged || testChanged) {
                throw new BusinessException("Đã khóa chức danh, điểm sàn và bài test vì đã có ứng viên bắt đầu làm bài.");
            }
        } else {
            if (request.getTitle() != null && !request.getTitle().isBlank()) {
                job.setTitle(request.getTitle().trim());
            }
            if (request.getMinPassScore() != null) {
                job.setMinPassScore(request.getMinPassScore());
            }
            if (test != null) {
                boolean testUpdated = false;
                if (request.getTestTitle() != null && !request.getTestTitle().isBlank()) {
                    test.setTitle(request.getTestTitle().trim());
                    testUpdated = true;
                }
                if (request.getProblemStatement() != null && !request.getProblemStatement().isBlank()) {
                    test.setProblemStatement(request.getProblemStatement().trim());
                    testUpdated = true;
                }
                if (request.getTimeLimitMinutes() != null) {
                    test.setTimeLimitMinutes(request.getTimeLimitMinutes());
                    testUpdated = true;
                }
                if (request.getStarterCodeJson() != null) {
                    test.setStarterCodeJson(request.getStarterCodeJson());
                    testUpdated = true;
                }
                if (request.getTestCasesJson() != null) {
                    test.setTestCasesJson(request.getTestCasesJson());
                    testUpdated = true;
                }
                if (testUpdated) {
                    technicalTestRepository.save(test);
                }
            }
        }

        // Editable at any time while ACTIVE or PAUSED
        if (request.getDescription() != null && !request.getDescription().isBlank()) {
            job.setDescriptionSanitized(aiSanitizerService.sanitizeText(request.getDescription().trim()));
        }
        if (request.getProvinceCity() != null && !request.getProvinceCity().isBlank()) {
            job.setProvinceCity(request.getProvinceCity().trim());
        }
        if (request.getWorkMode() != null && !request.getWorkMode().isBlank()) {
            job.setWorkMode(request.getWorkMode().trim().toUpperCase());
        }
        job.setSalaryMin(newSalaryMin);
        job.setSalaryMax(newSalaryMax);

        job = jobPostingRepository.save(job);
        return enrichSingleJob(job, test);
    }

    @Override
    @Transactional
    public JobPostingResponse pauseJob(String userEmail, UUID jobId) {
        Company company = companyRepository.findByOwnerUserId(resolveUser(userEmail).getId())
                .orElseThrow(() -> new BusinessException("Company profile not found for user"));

        JobPosting job = jobPostingRepository.findByIdForUpdate(jobId)
                .orElseThrow(() -> new BusinessException("Job posting not found"));
        verifyOwnership(job, company.getId());

        Instant now = Instant.now();
        if (!"ACTIVE".equalsIgnoreCase(job.getStatus())) {
            throw new BusinessException("Chỉ có thể tạm dừng tin đang ở trạng thái ACTIVE.");
        }
        if (job.getExpiresAt() != null && !job.getExpiresAt().isAfter(now)) {
            throw new BusinessException("Tin tuyển dụng đã hết hạn, không thể tạm dừng.");
        }
        int currentPauseCount = job.getPauseCount() != null ? job.getPauseCount() : 0;
        if (currentPauseCount >= MAX_PAUSE_COUNT) {
            throw new BusinessException("Tin tuyển dụng đã đạt giới hạn tối đa 2 lần tạm dừng.");
        }
        if (effectivePausedSeconds(job) >= MAX_PAUSE_SECONDS) {
            throw new BusinessException("Tin tuyển dụng đã dùng hết hạn mức 14 ngày tạm dừng cộng dồn.");
        }

        job.setStatus("PAUSED");
        job.setPausedAt(now);
        job.setPauseCount(currentPauseCount + 1);
        job.setPauseReminder48hSentAt(null);
        job = jobPostingRepository.save(job);
        return enrichSingleJob(job, null);
    }

    @Override
    @Transactional
    public JobPostingResponse resumeJob(String userEmail, UUID jobId) {
        Company company = companyRepository.findByOwnerUserId(resolveUser(userEmail).getId())
                .orElseThrow(() -> new BusinessException("Company profile not found for user"));

        JobPosting job = jobPostingRepository.findByIdForUpdate(jobId)
                .orElseThrow(() -> new BusinessException("Job posting not found"));
        verifyOwnership(job, company.getId());

        if (!"PAUSED".equalsIgnoreCase(job.getStatus())) {
            throw new BusinessException("Chỉ có thể tiếp tục tin đang ở trạng thái PAUSED.");
        }

        applyResume(job, Instant.now());
        job = jobPostingRepository.save(job);
        return enrichSingleJob(job, null);
    }

    public static void applyResume(JobPosting job, Instant now) {
        long usedBefore = effectivePausedSeconds(job);
        long elapsed = job.getPausedAt() != null
                ? Math.max(0L, ChronoUnit.SECONDS.between(job.getPausedAt(), now))
                : 0L;
        long remainingCap = Math.max(0L, MAX_PAUSE_SECONDS - usedBefore);
        long compensation = Math.min(elapsed, remainingCap);
        long newTotal = Math.min(MAX_PAUSE_SECONDS, usedBefore + elapsed);

        Instant baseExpiry = job.getExpiresAt() != null ? job.getExpiresAt() : now;
        job.setExpiresAt(baseExpiry.plusSeconds(compensation));
        job.setPausedSecondsUsed(newTotal);
        job.setPausedDaysUsed((int) Math.min(MAX_PAUSE_DAYS, newTotal / SECONDS_PER_DAY));
        job.setPausedAt(null);
        job.setPauseReminder48hSentAt(null);
        job.setStatus(job.getExpiresAt().isAfter(now) ? "ACTIVE" : "EXPIRED");
    }

    @Override
    @Transactional
    public CancelJobResult cancelJob(String userEmail, UUID jobId) {
        // Lock company then job inside @Transactional to prevent double-refund races
        Company company = companyRepository.findByOwnerUserIdForUpdate(resolveUser(userEmail).getId())
                .orElseThrow(() -> new BusinessException("Company profile not found for user"));

        JobPosting job = jobPostingRepository.findByIdForUpdate(jobId)
                .orElseThrow(() -> new BusinessException("Job posting not found"));
        verifyOwnership(job, company.getId());

        String currentStatus = job.getStatus() != null ? job.getStatus().toUpperCase() : "";
        if (!"ACTIVE".equals(currentStatus) && !"PAUSED".equals(currentStatus)) {
            throw new BusinessException("Chỉ có thể đóng/hủy tin đang ở trạng thái ACTIVE hoặc PAUSED.");
        }

        Instant now = Instant.now();
        long startedCount = testAttemptRepository.countByJobPostingId(jobId);
        Instant anchor = job.getPublishedAt() != null ? job.getPublishedAt() : job.getCreatedAt();
        boolean within48h = anchor != null && !now.isAfter(anchor.plus(48, ChronoUnit.HOURS));

        String refundOutcome = "NO_REFUND";
        String message;

        if (within48h && startedCount == 0) {
            job.setStatus("CANCELLED");
            job.setPausedAt(null);
            job = jobPostingRepository.save(job);

            refundOutcome = billingService.refundCancelledJob(
                    company.getId(), job.getId(), job.getTitle(), job.getFundingSource()
            );
            message = switch (refundOutcome) {
                case "WALLET_REFUNDED" -> "Đã hủy tin và hoàn 100% (100.000đ) vào Ví Credit AnonDev.";
                case "FREE_TRIAL_RESTORED" -> "Đã hủy tin và hoàn lại 1 lượt tin Free Trial (tối đa 1 lần/MST).";
                case "FREE_TRIAL_REFUND_LIMIT_REACHED" -> "Đã hủy tin. Doanh nghiệp đã dùng hết giới hạn 1 lần hoàn Free Trial nên không hoàn thêm lượt.";
                case "SUBSCRIPTION_SLOT_RELEASED" -> "Đã hủy tin và giải phóng ngay 1 slot gói thuê bao.";
                default -> "Đã hủy tin thành công.";
            };
        } else {
            job.setStatus("CLOSED");
            job.setPausedAt(null);
            job = jobPostingRepository.save(job);

            message = startedCount >= 1
                    ? "Đã đóng tin tuyển dụng. Do đã có " + startedCount + " ứng viên bắt đầu làm bài nên không hoàn tiền/slot."
                    : "Đã đóng tin tuyển dụng (quá 48 giờ kể từ khi đăng nên không hoàn tiền/slot).";
        }

        return new CancelJobResult(enrichSingleJob(job, null), refundOutcome, message);
    }

    @Override
    @Transactional
    public JobPostingResponse renewJob(String userEmail, UUID jobId) {
        // Lock company then job inside @Transactional to prevent concurrent double-charges
        Company company = companyRepository.findByOwnerUserIdForUpdate(resolveUser(userEmail).getId())
                .orElseThrow(() -> new BusinessException("Company profile not found for user"));

        if (!Boolean.TRUE.equals(company.getIsTaxVerified())) {
            throw new BusinessException("Company Tax ID (KYB) must be verified before renewing jobs (BR-17).");
        }
        if (Boolean.TRUE.equals(company.getIsBlockedByOverdueStatus())) {
            throw new BusinessException("Job renewal blocked: Company has overdue candidate status updates (BR-09).");
        }

        JobPosting job = jobPostingRepository.findByIdForUpdate(jobId)
                .orElseThrow(() -> new BusinessException("Job posting not found"));
        verifyOwnership(job, company.getId());

        String currentStatus = job.getStatus() != null ? job.getStatus().toUpperCase() : "";
        if (!"ACTIVE".equals(currentStatus) && !"EXPIRED".equals(currentStatus)) {
            throw new BusinessException("Chỉ có thể gia hạn tin đang ở trạng thái ACTIVE hoặc EXPIRED.");
        }

        long occupiedExcludingSelf = jobPostingRepository.countByCompanyIdAndStatusInAndIdNot(
                company.getId(), OCCUPIED_SLOT_STATUSES, job.getId()
        );
        JobFundingResult funding = billingService.chargeForJobPosting(company.getId(), job.getTitle(), occupiedExcludingSelf);

        Instant now = Instant.now();
        Instant baseExpiry = (job.getExpiresAt() != null && job.getExpiresAt().isAfter(now)) ? job.getExpiresAt() : now;

        job.setFundingSource(funding.fundingSource());
        job.setBillingPlanCode(funding.billingPlanCode());
        job.setIsPriorityDisplay(funding.priorityDisplay());
        job.setPublishedAt(now);
        job.setExpiresAt(baseExpiry.plus(30, ChronoUnit.DAYS));
        job.setStatus("ACTIVE");
        job.setPausedAt(null);
        job.setPausedDaysUsed(0);
        job.setPausedSecondsUsed(0L);
        job.setPauseCount(0);
        job.setPauseReminder48hSentAt(null);

        job = jobPostingRepository.save(job);
        return enrichSingleJob(job, null);
    }

    private JobPostingResponse enrichSingleJob(JobPosting job, TechnicalTest preloadedTest) {
        TechnicalTest test = preloadedTest != null
                ? preloadedTest
                : technicalTestRepository.findByJobPostingId(job.getId()).orElse(null);
        long started = 0, submitted = 0, qualified = 0, unlocked = 0;
        for (Object[] row : testAttemptRepository.aggregateCountsByJobPostingIds(List.of(job.getId()))) {
            started = toLong(row[1]);
            submitted = toLong(row[2]);
            qualified = toLong(row[3]);
        }
        for (Object[] row : invitationRepository.countUnlockedByJobPostingIds(List.of(job.getId()))) {
            unlocked = toLong(row[1]);
        }
        return JobPostingResponse.fromEntityForEmployer(job, test, started, submitted, qualified, unlocked);
    }

    private void verifyOwnership(JobPosting job, UUID companyId) {
        if (companyId == null || !companyId.equals(job.getCompanyId())) {
            throw new BusinessException("Unauthorized: This job posting does not belong to your company.");
        }
    }

    private static String nullToEmpty(String value) {
        return value != null ? value.trim() : "";
    }

    private static long toLong(Object value) {
        if (value instanceof Number num) {
            return num.longValue();
        }
        return 0L;
    }
}
