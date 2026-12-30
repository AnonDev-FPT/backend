package com.anondev.platform.modules.matching.repository;

import com.anondev.platform.modules.matching.entity.InterviewInvitation;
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
public interface InterviewInvitationRepository extends JpaRepository<InterviewInvitation, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM InterviewInvitation i WHERE i.id = :id")
    Optional<InterviewInvitation> findByIdForUpdate(@Param("id") UUID id);

    Optional<InterviewInvitation> findByJobPostingIdAndCandidateId(UUID jobPostingId, UUID candidateId);
    List<InterviewInvitation> findByJobPostingIdAndCandidateIdIn(UUID jobPostingId, Collection<UUID> candidateIds);
    List<InterviewInvitation> findByCandidateId(UUID candidateId);
    List<InterviewInvitation> findByCompanyId(UUID companyId);
    List<InterviewInvitation> findByInvitationStatusAndExpiresAtBefore(String status, Instant now);

    @Query("SELECT i FROM InterviewInvitation i WHERE i.invitationStatus = 'ACCEPTED_UNLOCKED' AND i.postUnlockHiringStatus = 'AWAITING_UPDATE' AND i.statusUpdateDeadline IS NOT NULL AND i.statusUpdateDeadline < :now")
    List<InterviewInvitation> findOverdueStatusInvitations(@Param("now") Instant now);

    @Query("SELECT CASE WHEN COUNT(i) > 0 THEN true ELSE false END FROM InterviewInvitation i WHERE i.companyId = :companyId AND i.invitationStatus = 'ACCEPTED_UNLOCKED' AND i.postUnlockHiringStatus = 'AWAITING_UPDATE' AND i.statusUpdateDeadline IS NOT NULL AND i.statusUpdateDeadline < :now")
    boolean existsOverdueStatusInvitationsByCompanyId(@Param("companyId") UUID companyId, @Param("now") Instant now);

    @Query("""
        SELECT i.jobPostingId, COUNT(i.id)
        FROM InterviewInvitation i
        WHERE i.jobPostingId IN :jobIds AND i.invitationStatus = 'ACCEPTED_UNLOCKED'
        GROUP BY i.jobPostingId
    """)
    List<Object[]> countUnlockedByJobPostingIds(@Param("jobIds") Collection<UUID> jobIds);
}
