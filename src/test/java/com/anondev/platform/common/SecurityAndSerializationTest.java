package com.anondev.platform.common;

import com.anondev.platform.modules.assessment.entity.TechnicalTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SecurityAndSerializationTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void technicalTest_serializationExcludesTestCasesJson() throws Exception {
        TechnicalTest test = TechnicalTest.builder()
                .id(UUID.randomUUID())
                .jobPostingId(UUID.randomUUID())
                .creationMethod("MANUAL")
                .title("Two Sum")
                .problemStatement("Find two indices")
                .starterCodeJson("{\"java\":\"class Solution {}\"}")
                .testCasesJson("[{\"input\":\"[2,7,11,15],9\",\"expected\":\"[0,1]\"}]")
                .build();

        String json = objectMapper.writeValueAsString(test);

        assertTrue(json.contains("Two Sum"));
        assertTrue(json.contains("starterCodeJson"));
        assertFalse(json.contains("testCasesJson"));
        assertFalse(json.contains("[2,7,11,15],9"));
    }

    @Test
    void globalExceptionHandler_hidesInternalExceptionDetails() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        RuntimeException sensitiveError = new RuntimeException("ERROR: duplicate key value violates constraint idx_secret_sql");

        ResponseEntity<ApiResponse<Object>> response = handler.handleGenericException(sensitiveError);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertNotNull(response.getBody());
        assertFalse(response.getBody().isSuccess());
        assertEquals("Internal server error", response.getBody().getMessage());
        assertEquals(Map.of("errorCode", "INTERNAL_ERROR"), response.getBody().getData());
    }
}
