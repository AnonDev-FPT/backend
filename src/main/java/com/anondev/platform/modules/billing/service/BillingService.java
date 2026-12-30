package com.anondev.platform.modules.billing.service;

import com.anondev.platform.modules.billing.dto.InvitationHoldResult;
import com.anondev.platform.modules.billing.dto.JobFundingResult;
import com.anondev.platform.modules.billing.dto.MockTopupRequest;
import com.anondev.platform.modules.billing.dto.SubscribeRequest;
import com.anondev.platform.modules.billing.entity.CompanySubscription;
import com.anondev.platform.modules.billing.entity.SubscriptionPlan;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface BillingService {

    BigDecimal mockTopupByUserEmail(String userEmail, MockTopupRequest request);

    CompanySubscription subscribeByUserEmail(String userEmail, SubscribeRequest request);

    BigDecimal mockTopup(UUID companyId, MockTopupRequest request);

    CompanySubscription subscribe(UUID companyId, SubscribeRequest request);

    List<SubscriptionPlan> getAllPlans();

    JobFundingResult chargeForJobPosting(UUID companyId, String jobTitle, long currentActiveJobs);

    String refundCancelledJob(UUID companyId, UUID jobId, String jobTitle, String fundingSource);

    InvitationHoldResult holdForInvitation(UUID companyId);

    void releaseInvitationHold(UUID companyId, String billingMethod, BigDecimal unlockFeeCharged, Instant sentAt);

    void captureInvitationHold(UUID companyId, UUID invitationId, String billingMethod, BigDecimal unlockFeeCharged, Instant sentAt);

    void awardStatusUpdateQuota(UUID companyId);

    String refundDispute(UUID companyId, UUID disputeId, String refundReason, String originalBillingMethod, BigDecimal unlockFeeCharged);
}
