package com.anondev.platform.modules.job.service;

import com.anondev.platform.modules.company.entity.Company;
import com.anondev.platform.modules.company.repository.CompanyRepository;
import com.anondev.platform.modules.job.entity.JobPosting;
import com.anondev.platform.modules.job.repository.JobPostingRepository;
import com.anondev.platform.modules.job.service.impl.JobServiceImpl;
import com.anondev.platform.modules.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class JobLifecycleScheduler {

    private final JobPostingRepository jobPostingRepository;
    private final CompanyRepository companyRepository;
    private final NotificationService notificationService;

    @Scheduled(cron = "0 */15 * * * *")
    public void sweepJobLifecycles() {
        Instant now = Instant.now();
        expireActiveJobs(now);
        archiveExpiredJobs(now);
        autoResumeMaxPausedJobs(now);
        sendPauseExpiry48hReminders(now);
    }

    @Transactional
    public int expireActiveJobs(Instant now) {
        List<JobPosting> expiredList = jobPostingRepository.findByStatusAndExpiresAtBefore("ACTIVE", now);
        int count = 0;
        for (JobPosting candidate : expiredList) {
            JobPosting locked = jobPostingRepository.findByIdForUpdate(candidate.getId()).orElse(null);
            if (locked == null || !"ACTIVE".equalsIgnoreCase(locked.getStatus())) {
                continue;
            }
            if (locked.getExpiresAt() != null && !locked.getExpiresAt().isAfter(now)) {
                locked.setStatus("EXPIRED");
                jobPostingRepository.save(locked);
                count++;
            }
        }
        if (count > 0) {
            log.info("JobLifecycleScheduler: expired {} ACTIVE job(s).", count);
        }
        return count;
    }

    @Transactional
    public int archiveExpiredJobs(Instant now) {
        Instant archiveCutoff = now.minus(30, ChronoUnit.DAYS);
        List<JobPosting> toArchive = jobPostingRepository.findByStatusAndExpiresAtBefore("EXPIRED", archiveCutoff);
        int count = 0;
        for (JobPosting candidate : toArchive) {
            JobPosting locked = jobPostingRepository.findByIdForUpdate(candidate.getId()).orElse(null);
            if (locked == null || !"EXPIRED".equalsIgnoreCase(locked.getStatus())) {
                continue;
            }
            if (locked.getExpiresAt() != null && !locked.getExpiresAt().isAfter(archiveCutoff)) {
                locked.setStatus("ARCHIVED");
                jobPostingRepository.save(locked);
                count++;
            }
        }
        if (count > 0) {
            log.info("JobLifecycleScheduler: archived {} EXPIRED job(s) past 30-day grace window.", count);
        }
        return count;
    }

    @Transactional
    public int autoResumeMaxPausedJobs(Instant now) {
        List<JobPosting> pausedList = jobPostingRepository.findByStatusAndPausedAtIsNotNull("PAUSED");
        int count = 0;
        for (JobPosting candidate : pausedList) {
            long usedBefore = JobServiceImpl.effectivePausedSeconds(candidate);
            long elapsed = Math.max(0L, ChronoUnit.SECONDS.between(candidate.getPausedAt(), now));
            if (usedBefore + elapsed < JobServiceImpl.MAX_PAUSE_SECONDS) {
                continue;
            }

            JobPosting locked = jobPostingRepository.findByIdForUpdate(candidate.getId()).orElse(null);
            if (locked == null || !"PAUSED".equalsIgnoreCase(locked.getStatus()) || locked.getPausedAt() == null) {
                continue;
            }
            long lockedUsed = JobServiceImpl.effectivePausedSeconds(locked);
            long lockedElapsed = Math.max(0L, ChronoUnit.SECONDS.between(locked.getPausedAt(), now));
            if (lockedUsed + lockedElapsed >= JobServiceImpl.MAX_PAUSE_SECONDS) {
                JobServiceImpl.applyResume(locked, now);
                jobPostingRepository.save(locked);
                count++;
            }
        }
        if (count > 0) {
            log.info("JobLifecycleScheduler: auto-resumed {} PAUSED job(s) reaching cumulative 14-day pause cap.", count);
        }
        return count;
    }

    @Transactional
    public int sendPauseExpiry48hReminders(Instant now) {
        List<JobPosting> candidates = jobPostingRepository
                .findByStatusAndPausedAtIsNotNullAndPauseReminder48hSentAtIsNull("PAUSED");
        int count = 0;
        for (JobPosting candidate : candidates) {
            long usedBefore = JobServiceImpl.effectivePausedSeconds(candidate);
            long elapsed = Math.max(0L, ChronoUnit.SECONDS.between(candidate.getPausedAt(), now));
            long remaining = JobServiceImpl.MAX_PAUSE_SECONDS - (usedBefore + elapsed);
            if (remaining <= 0 || remaining > JobServiceImpl.PAUSE_REMINDER_WINDOW_SECONDS) {
                continue;
            }

            JobPosting locked = jobPostingRepository.findByIdForUpdate(candidate.getId()).orElse(null);
            if (locked == null
                    || !"PAUSED".equalsIgnoreCase(locked.getStatus())
                    || locked.getPausedAt() == null
                    || locked.getPauseReminder48hSentAt() != null) {
                continue;
            }
            long lockedUsed = JobServiceImpl.effectivePausedSeconds(locked);
            long lockedElapsed = Math.max(0L, ChronoUnit.SECONDS.between(locked.getPausedAt(), now));
            long lockedRemaining = JobServiceImpl.MAX_PAUSE_SECONDS - (lockedUsed + lockedElapsed);
            if (lockedRemaining <= 0 || lockedRemaining > JobServiceImpl.PAUSE_REMINDER_WINDOW_SECONDS) {
                continue;
            }

            Company company = companyRepository.findById(locked.getCompanyId()).orElse(null);
            if (company != null) {
                long hoursLeft = Math.max(1L, (lockedRemaining + 3599L) / 3600L);
                notificationService.createNotification(
                        company.getOwnerUserId(),
                        "JOB_PAUSE_EXPIRING_48H",
                        "Tin \"" + locked.getTitle() + "\" sắp hết hạn tạm dừng",
                        "Tin tuyển dụng còn khoảng " + hoursLeft
                                + " giờ tạm dừng trước khi tự động bật lại (giới hạn tối đa 14 ngày cộng dồn).",
                        locked.getId()
                );
            }
            locked.setPauseReminder48hSentAt(now);
            jobPostingRepository.save(locked);
            count++;
        }
        if (count > 0) {
            log.info("JobLifecycleScheduler: sent {} 48h pause-expiry reminder notification(s).", count);
        }
        return count;
    }
}
