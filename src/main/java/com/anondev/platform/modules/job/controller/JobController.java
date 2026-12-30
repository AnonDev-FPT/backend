package com.anondev.platform.modules.job.controller;

import com.anondev.platform.common.ApiResponse;
import com.anondev.platform.modules.job.dto.CancelJobResult;
import com.anondev.platform.modules.job.dto.CreateJobRequest;
import com.anondev.platform.modules.job.dto.JobPostingResponse;
import com.anondev.platform.modules.job.dto.UpdateJobRequest;
import com.anondev.platform.modules.job.service.JobService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/jobs")
@RequiredArgsConstructor
@Tag(name = "Job")
public class JobController {

    private final JobService jobService;

    @PostMapping
    @PreAuthorize("hasRole('EMPLOYER')")
    @Operation(summary = "Create Job")
    public ResponseEntity<ApiResponse<JobPostingResponse>> createJob(
            @AuthenticationPrincipal UserDetails userDetails,
            @Valid @RequestBody CreateJobRequest request
    ) {
        JobPostingResponse job = jobService.createJob(userDetails.getUsername(), request);
        return ResponseEntity.ok(ApiResponse.ok("Job posting created successfully", job));
    }

    @GetMapping("/my-jobs")
    @PreAuthorize("hasRole('EMPLOYER')")
    @Operation(summary = "Get list of jobs posted by current employer with funnel metrics")
    public ResponseEntity<ApiResponse<List<JobPostingResponse>>> getMyJobs(
            @AuthenticationPrincipal UserDetails userDetails
    ) {
        List<JobPostingResponse> jobs = jobService.getJobsByCompany(userDetails.getUsername());
        return ResponseEntity.ok(ApiResponse.ok(jobs));
    }

    @GetMapping
    @Operation(summary = "List Active Jobs")
    public ResponseEntity<ApiResponse<List<JobPostingResponse>>> getActiveJobs() {
        List<JobPostingResponse> jobs = jobService.getActiveJobs();
        return ResponseEntity.ok(ApiResponse.ok(jobs));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get Job Details")
    public ResponseEntity<ApiResponse<JobPostingResponse>> getJobById(@PathVariable UUID id) {
        JobPostingResponse job = jobService.getJobById(id);
        return ResponseEntity.ok(ApiResponse.ok(job));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('EMPLOYER')")
    @Operation(summary = "Update Job Posting (locks title, minPassScore and test after first attempt)")
    public ResponseEntity<ApiResponse<JobPostingResponse>> updateJob(
            @PathVariable UUID id,
            @AuthenticationPrincipal UserDetails userDetails,
            @Valid @RequestBody UpdateJobRequest request
    ) {
        JobPostingResponse updated = jobService.updateJob(userDetails.getUsername(), id, request);
        return ResponseEntity.ok(ApiResponse.ok("Cập nhật tin tuyển dụng thành công.", updated));
    }

    @PatchMapping("/{id}/pause")
    @PreAuthorize("hasRole('EMPLOYER')")
    @Operation(summary = "Pause active job posting (max 30 cumulative days)")
    public ResponseEntity<ApiResponse<JobPostingResponse>> pauseJob(
            @PathVariable UUID id,
            @AuthenticationPrincipal UserDetails userDetails
    ) {
        JobPostingResponse paused = jobService.pauseJob(userDetails.getUsername(), id);
        return ResponseEntity.ok(ApiResponse.ok("Đã tạm dừng tin tuyển dụng.", paused));
    }

    @PatchMapping("/{id}/resume")
    @PreAuthorize("hasRole('EMPLOYER')")
    @Operation(summary = "Resume paused job posting and compensate remaining expiry time")
    public ResponseEntity<ApiResponse<JobPostingResponse>> resumeJob(
            @PathVariable UUID id,
            @AuthenticationPrincipal UserDetails userDetails
    ) {
        JobPostingResponse resumed = jobService.resumeJob(userDetails.getUsername(), id);
        return ResponseEntity.ok(ApiResponse.ok("Đã tiếp tục hiển thị tin tuyển dụng.", resumed));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasRole('EMPLOYER')")
    @Operation(summary = "Cancel or close active/paused job posting with 48h refund check")
    public ResponseEntity<ApiResponse<JobPostingResponse>> cancelJob(
            @PathVariable UUID id,
            @AuthenticationPrincipal UserDetails userDetails
    ) {
        CancelJobResult result = jobService.cancelJob(userDetails.getUsername(), id);
        return ResponseEntity.ok(ApiResponse.ok(result.message(), result.job()));
    }

    @PostMapping("/{id}/renew")
    @PreAuthorize("hasRole('EMPLOYER')")
    @Operation(summary = "Renew active or expired job posting for +30 days")
    public ResponseEntity<ApiResponse<JobPostingResponse>> renewJob(
            @PathVariable UUID id,
            @AuthenticationPrincipal UserDetails userDetails
    ) {
        JobPostingResponse renewed = jobService.renewJob(userDetails.getUsername(), id);
        return ResponseEntity.ok(ApiResponse.ok("Đã gia hạn tin tuyển dụng thêm 30 ngày.", renewed));
    }
}
