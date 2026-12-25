package com.anondev.platform.modules.tournament.repository;

import com.anondev.platform.modules.tournament.entity.TournamentProblem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface TournamentProblemRepository extends JpaRepository<TournamentProblem, UUID> {
    List<TournamentProblem> findByTournamentIdOrderByCreatedAtAsc(UUID tournamentId);
    long countByTournamentId(UUID tournamentId);

    @Query("SELECT p.tournamentId, COUNT(p) FROM TournamentProblem p WHERE p.tournamentId IN :tournamentIds GROUP BY p.tournamentId")
    List<Object[]> countByTournamentIds(@Param("tournamentIds") Collection<UUID> tournamentIds);
}

