package com.anondev.platform.modules.job.dto;

public record CancelJobResult(JobPostingResponse job, String refundOutcome, String message) {
}
