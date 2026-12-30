package com.anondev.platform.modules.job.service;

import com.anondev.platform.modules.job.dto.CancelJobResult;
import com.anondev.platform.modules.job.dto.CreateJobRequest;
import com.anondev.platform.modules.job.dto.JobPostingResponse;
import com.anondev.platform.modules.job.dto.UpdateJobRequest;

import java.util.List;
import java.util.UUID;

public interface JobService {
    JobPostingResponse createJob(String userEmail, CreateJobRequest request);
    JobPostingResponse createJob(UUID userId, CreateJobRequest request);
    List<JobPostingResponse> getJobsByCompany(String userEmail);
    List<JobPostingResponse> getJobsByCompany(UUID userId);
    List<JobPostingResponse> getActiveJobs();
    JobPostingResponse getJobById(UUID jobId);
    JobPostingResponse updateJob(String userEmail, UUID jobId, UpdateJobRequest request);
    JobPostingResponse pauseJob(String userEmail, UUID jobId);
    JobPostingResponse resumeJob(String userEmail, UUID jobId);
    CancelJobResult cancelJob(String userEmail, UUID jobId);
    JobPostingResponse renewJob(String userEmail, UUID jobId);
}
