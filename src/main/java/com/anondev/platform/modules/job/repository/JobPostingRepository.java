package com.anondev.platform.modules.job.repository;

import com.anondev.platform.modules.job.entity.JobPosting;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface JobPostingRepository extends JpaRepository<JobPosting, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT j FROM JobPosting j WHERE j.id = :id")
    Optional<JobPosting> findByIdForUpdate(@Param("id") UUID id);

    List<JobPosting> findByCompanyId(UUID companyId);
    List<JobPosting> findByCompanyIdOrderByPublishedAtDesc(UUID companyId);
    List<JobPosting> findByStatus(String status);
    List<JobPosting> findByStatusAndExpiresAtAfter(String status, Instant now);
    List<JobPosting> findByStatusAndExpiresAtBefore(String status, Instant threshold);
    List<JobPosting> findByStatusAndPausedAtIsNotNull(String status);
    List<JobPosting> findByStatusAndPausedAtIsNotNullAndPauseReminder48hSentAtIsNull(String status);
    long countByCompanyIdAndStatus(UUID companyId, String status);
    long countByCompanyIdAndStatusIn(UUID companyId, Collection<String> statuses);
    long countByCompanyIdAndStatusInAndIdNot(UUID companyId, Collection<String> statuses, UUID excludedId);
}
