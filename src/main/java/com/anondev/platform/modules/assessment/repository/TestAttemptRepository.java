package com.anondev.platform.modules.assessment.repository;

import com.anondev.platform.modules.assessment.entity.TestAttempt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface TestAttemptRepository extends JpaRepository<TestAttempt, UUID> {
    Optional<TestAttempt> findByJobPostingIdAndCandidateIdAndIsRetakeAttempt(UUID jobPostingId, UUID candidateId, Boolean isRetakeAttempt);
    Optional<TestAttempt> findFirstByJobPostingIdAndCandidateIdOrderByStartedAtDesc(UUID jobPostingId, UUID candidateId);
    List<TestAttempt> findByJobPostingIdAndIsPassedThreshold(UUID jobPostingId, Boolean isPassedThreshold);
    boolean existsByJobPostingIdAndCandidateId(UUID jobPostingId, UUID candidateId);
    long countByJobPostingId(UUID jobPostingId);

    @Query("""
        SELECT a.jobPostingId,
               COUNT(a.id),
               SUM(CASE WHEN a.submittedAt IS NOT NULL THEN 1 ELSE 0 END),
               SUM(CASE WHEN a.isPassedThreshold = true THEN 1 ELSE 0 END)
        FROM TestAttempt a
        WHERE a.jobPostingId IN :jobIds
        GROUP BY a.jobPostingId
    """)
    List<Object[]> aggregateCountsByJobPostingIds(@Param("jobIds") Collection<UUID> jobIds);
}
