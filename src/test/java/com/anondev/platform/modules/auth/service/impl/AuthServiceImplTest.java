package com.anondev.platform.modules.auth.service.impl;

import com.anondev.platform.common.BusinessException;
import com.anondev.platform.modules.auth.dto.AuthResponse;
import com.anondev.platform.modules.auth.dto.LoginRequest;
import com.anondev.platform.modules.auth.dto.RegisterCandidateRequest;
import com.anondev.platform.modules.auth.entity.User;
import com.anondev.platform.modules.auth.repository.UserRepository;
import com.anondev.platform.modules.auth.service.JwtService;
import com.anondev.platform.modules.candidate.entity.CandidateBlindProfile;
import com.anondev.platform.modules.candidate.repository.BlindProfileRepository;
import com.anondev.platform.modules.candidate.repository.IdentityVaultRepository;
import com.anondev.platform.modules.company.repository.CompanyRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceImplTest {

    @Mock private UserRepository userRepository;
    @Mock private BlindProfileRepository blindProfileRepository;
    @Mock private IdentityVaultRepository identityVaultRepository;
    @Mock private CompanyRepository companyRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtService jwtService;

    @InjectMocks
    private AuthServiceImpl authService;

    @Test
    void login_rejectsBannedAndRestrictedAccounts() {
        User banned = User.builder()
                .id(UUID.randomUUID())
                .email("banned@anondev.vn")
                .passwordHash("hash")
                .role("CANDIDATE")
                .accountStatus("BANNED")
                .build();

        User restricted = User.builder()
                .id(UUID.randomUUID())
                .email("restricted@anondev.vn")
                .passwordHash("hash")
                .role("EMPLOYER")
                .accountStatus("RESTRICTED")
                .build();

        when(userRepository.findByEmail("banned@anondev.vn")).thenReturn(Optional.of(banned));
        when(userRepository.findByEmail("restricted@anondev.vn")).thenReturn(Optional.of(restricted));
        when(passwordEncoder.matches("secret123", "hash")).thenReturn(true);

        BusinessException bannedEx = assertThrows(BusinessException.class,
                () -> authService.login(new LoginRequest("banned@anondev.vn", "secret123")));
        assertTrue(bannedEx.getMessage().contains("banned"));

        BusinessException restrictedEx = assertThrows(BusinessException.class,
                () -> authService.login(new LoginRequest("restricted@anondev.vn", "secret123")));
        assertTrue(restrictedEx.getMessage().contains("restricted"));

        verifyNoInteractions(jwtService);
    }

    @Test
    void login_candidateSkipsCompanyQuery() {
        UUID userId = UUID.randomUUID();
        User candidate = User.builder()
                .id(userId)
                .email("cand@anondev.vn")
                .passwordHash("hash")
                .role("CANDIDATE")
                .accountStatus("ACTIVE")
                .build();

        when(userRepository.findByEmail("cand@anondev.vn")).thenReturn(Optional.of(candidate));
        when(passwordEncoder.matches("secret123", "hash")).thenReturn(true);
        when(blindProfileRepository.findById(userId)).thenReturn(Optional.of(
                CandidateBlindProfile.builder().candidateId(userId).candidateCode("CAND-12345").build()));
        when(jwtService.generateToken(userId, "cand@anondev.vn", "CANDIDATE")).thenReturn("jwt-token");

        AuthResponse response = authService.login(new LoginRequest("cand@anondev.vn", "secret123"));

        assertEquals("CAND-12345", response.getCandidateCode());
        assertNull(response.getCompanyId());
        verifyNoInteractions(companyRepository);
    }

    @Test
    void registerCandidate_retriesOnCandidateCodeCollision() {
        UUID userId = UUID.randomUUID();
        RegisterCandidateRequest req = RegisterCandidateRequest.builder()
                .email("new@anondev.vn")
                .phone("0912345678")
                .password("secret123")
                .realFullName("Nguyen Van A")
                .build();

        when(userRepository.existsByEmail(req.getEmail())).thenReturn(false);
        when(userRepository.existsByPhone(req.getPhone())).thenReturn(false);
        when(passwordEncoder.encode(req.getPassword())).thenReturn("encoded");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(userId);
            return u;
        });
        when(blindProfileRepository.existsByCandidateCode(anyString())).thenReturn(true, false);
        when(jwtService.generateToken(userId, req.getEmail(), "CANDIDATE")).thenReturn("jwt-token");

        AuthResponse response = authService.registerCandidate(req);

        assertNotNull(response.getCandidateCode());
        assertTrue(response.getCandidateCode().startsWith("CAND-"));
        verify(blindProfileRepository, times(2)).existsByCandidateCode(anyString());
    }
}
