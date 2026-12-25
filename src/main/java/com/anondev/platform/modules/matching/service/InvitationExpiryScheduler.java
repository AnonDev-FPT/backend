package com.anondev.platform.modules.matching.service;

import com.anondev.platform.modules.assessment.repository.ProctoringLogRepository;
import com.anondev.platform.modules.company.entity.Company;
import com.anondev.platform.modules.company.repository.CompanyRepository;
import com.anondev.platform.modules.matching.entity.InterviewInvitation;
import com.anondev.platform.modules.matching.repository.InterviewInvitationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
public class InvitationExpiryScheduler {

    private final InterviewInvitationRepository invitationRepository;
    private final MatchingUnlockService matchingUnlockService;
    private final CompanyRepository companyRepository;
    private final ProctoringLogRepository proctoringLogRepository;

    @Scheduled(cron = "0 */15 * * * *")
    public void sweepExpiredInvitations() {
        Instant now = Instant.now();
        List<InterviewInvitation> expiredList = invitationRepository.findByInvitationStatusAndExpiresAtBefore("PENDING", now);
        if (!expiredList.isEmpty()) {
            log.info("Found {} pending invitations past expiry deadline. Processing release holds...", expiredList.size());
            for (InterviewInvitation invitation : expiredList) {
                try {
                    matchingUnlockService.expireInvitation(invitation);
                } catch (Exception e) {
                    log.error("Failed to expire invitation ID {}: {}", invitation.getId(), e.getMessage(), e);
                }
            }
        }
    }

    @Scheduled(cron = "0 0 * * * *")
    public void checkOverdueStatusDeadlines() {
        Instant now = Instant.now();
        List<InterviewInvitation> overdueInvitations = invitationRepository.findOverdueStatusInvitations(now);
        if (!overdueInvitations.isEmpty()) {
            log.warn("Found {} unlocked invitations with overdue 14-day candidate status updates. Blocking companies (BR-09)...", overdueInvitations.size());
            Set<UUID> companyIds = overdueInvitations.stream()
                    .map(InterviewInvitation::getCompanyId)
                    .collect(Collectors.toSet());

            List<Company> toBlock = new ArrayList<>();
            for (Company company : companyRepository.findAllById(companyIds)) {
                if (!Boolean.TRUE.equals(company.getIsBlockedByOverdueStatus())) {
                    company.setIsBlockedByOverdueStatus(true);
                    toBlock.add(company);
                    log.warn("Company {} ({}) has been BLOCKED due to overdue status update (BR-09)",
                            company.getCompanyName(), company.getId());
                }
            }
            if (!toBlock.isEmpty()) {
                companyRepository.saveAll(toBlock);
            }
        }
    }

    @Scheduled(cron = "0 30 2 * * *")
    @Transactional
    public void anonymizeExpiredProctoringLogs() {
        int anonymized = proctoringLogRepository.anonymizeExpiredLogs(Instant.now());
        if (anonymized > 0) {
            log.info("BR-13 Decree 13 retention sweep: anonymized {} expired proctoring log(s).", anonymized);
        }
    }
}
