package com.anondev.platform.modules.assessment.repository;

import com.anondev.platform.modules.assessment.entity.ProctoringLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ProctoringLogRepository extends JpaRepository<ProctoringLog, UUID> {
    Optional<ProctoringLog> findByAttemptId(UUID attemptId);

    @Modifying
    @Query("UPDATE ProctoringLog p SET p.keystrokeHistoryJson = '[]', p.commitHistoryJson = '[]', p.isAnonymizedAfterExpiry = true WHERE p.isAnonymizedAfterExpiry = false AND p.retentionExpiresAt < :now")
    int anonymizeExpiredLogs(@Param("now") Instant now);
}
