package com.anondev.platform.modules.tournament.service.impl;

import com.anondev.platform.modules.auth.repository.UserRepository;
import com.anondev.platform.modules.candidate.entity.CandidateBlindProfile;
import com.anondev.platform.modules.candidate.repository.BlindProfileRepository;
import com.anondev.platform.modules.tournament.dto.TournamentLeaderboardDto;
import com.anondev.platform.modules.tournament.dto.TournamentSummaryDto;
import com.anondev.platform.modules.tournament.entity.CodingTournament;
import com.anondev.platform.modules.tournament.entity.TournamentParticipant;
import com.anondev.platform.modules.tournament.repository.CodingTournamentRepository;
import com.anondev.platform.modules.tournament.repository.TournamentParticipantRepository;
import com.anondev.platform.modules.tournament.repository.TournamentProblemRepository;
import com.anondev.platform.modules.tournament.repository.TournamentSubmissionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TournamentServiceImplTest {

    @Mock private CodingTournamentRepository tournamentRepository;
    @Mock private TournamentProblemRepository problemRepository;
    @Mock private TournamentParticipantRepository participantRepository;
    @Mock private TournamentSubmissionRepository submissionRepository;
    @Mock private BlindProfileRepository blindProfileRepository;
    @Mock private UserRepository userRepository;

    @InjectMocks
    private TournamentServiceImpl service;

    @Test
    void getAllTournaments_usesBatchCountQueries() {
        UUID t1Id = UUID.randomUUID();
        UUID t2Id = UUID.randomUUID();
        UUID candId = UUID.randomUUID();
        Instant now = Instant.now();

        CodingTournament t1 = CodingTournament.builder()
                .id(t1Id).title("Weekly #1")
                .startTime(now.minus(1, ChronoUnit.HOURS))
                .endTime(now.plus(1, ChronoUnit.HOURS))
                .build();
        CodingTournament t2 = CodingTournament.builder()
                .id(t2Id).title("Weekly #2")
                .startTime(now.plus(1, ChronoUnit.DAYS))
                .endTime(now.plus(2, ChronoUnit.DAYS))
                .build();

        when(tournamentRepository.findAll()).thenReturn(List.of(t1, t2));
        when(participantRepository.countByTournamentIds(anyCollection()))
                .thenReturn(List.<Object[]>of(new Object[]{t1Id, 12L}, new Object[]{t2Id, 5L}));
        when(problemRepository.countByTournamentIds(anyCollection()))
                .thenReturn(List.<Object[]>of(new Object[]{t1Id, 3L}));
        when(participantRepository.findRegisteredTournamentIds(eq(candId), anyCollection()))
                .thenReturn(Set.of(t1Id));

        List<TournamentSummaryDto> result = service.getAllTournaments(candId);

        assertEquals(2, result.size());
        assertEquals(12L, result.get(0).getParticipantCount());
        assertEquals(3L, result.get(0).getProblemCount());
        assertTrue(result.get(0).getIsRegistered());
        assertEquals("ONGOING", result.get(0).getStatus());

        assertEquals(5L, result.get(1).getParticipantCount());
        assertEquals(0L, result.get(1).getProblemCount());
        assertFalse(result.get(1).getIsRegistered());
        assertEquals("UPCOMING", result.get(1).getStatus());

        verify(participantRepository, times(1)).countByTournamentIds(anyCollection());
        verify(problemRepository, times(1)).countByTournamentIds(anyCollection());
        verify(participantRepository, never()).countByTournamentId(any());
        verify(problemRepository, never()).countByTournamentId(any());
    }

    @Test
    void getLeaderboard_batchesSolvedCountsAndBlindProfiles() {
        UUID tournamentId = UUID.randomUUID();
        UUID cand1 = UUID.randomUUID();
        UUID cand2 = UUID.randomUUID();

        TournamentParticipant p1 = TournamentParticipant.builder()
                .tournamentId(tournamentId).candidateId(cand1).totalScore(200).penaltySeconds(300).build();
        TournamentParticipant p2 = TournamentParticipant.builder()
                .tournamentId(tournamentId).candidateId(cand2).totalScore(100).penaltySeconds(600).build();

        when(tournamentRepository.existsById(tournamentId)).thenReturn(true);
        when(participantRepository.findLeaderboard(tournamentId)).thenReturn(List.of(p1, p2));
        when(submissionRepository.countDistinctSolvedProblemsByTournament(tournamentId))
                .thenReturn(List.<Object[]>of(new Object[]{cand1, 2L}));
        when(blindProfileRepository.findAllById(anyCollection()))
                .thenReturn(List.of(CandidateBlindProfile.builder().candidateId(cand1).candidateCode("CAND-99999").build()));

        List<TournamentLeaderboardDto> board = service.getLeaderboard(tournamentId);

        assertEquals(2, board.size());
        assertEquals(1, board.get(0).getRank());
        assertEquals("CAND-99999", board.get(0).getCandidateCode());
        assertEquals(2L, board.get(0).getProblemsSolved());

        assertEquals(2, board.get(1).getRank());
        assertEquals(0L, board.get(1).getProblemsSolved());
        assertTrue(board.get(1).getCandidateCode().startsWith("CAND-"));

        verify(submissionRepository, times(1)).countDistinctSolvedProblemsByTournament(tournamentId);
        verify(blindProfileRepository, times(1)).findAllById(anyCollection());
        verify(submissionRepository, never()).countDistinctSolvedProblems(any(), any());
        verify(blindProfileRepository, never()).findById(any());
    }
}
