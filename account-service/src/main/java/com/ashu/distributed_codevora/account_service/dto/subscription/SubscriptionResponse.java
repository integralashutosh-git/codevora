package com.ashu.distributed_codevora.account_service.dto.subscription;

import com.ashu.distributed_codevora.common_lib.dto.PlanDto;

import java.time.Instant;

public record SubscriptionResponse(
        PlanDto plan,
        String status,
        Instant currentPeriodEnd,
        Long tokensUsedThisCycle
) {
}
