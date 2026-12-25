package com.anondev.platform.modules.billing.dto;

import java.math.BigDecimal;

public record InvitationHoldResult(String billingMethod, BigDecimal unlockFeeCharged) {
}
