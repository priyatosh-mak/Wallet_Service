package com.mightyfin.WalletService.Security;

import org.springframework.boot.context.properties.bind.DefaultValue;
import java.util.List;

public record WalletSecurityPropperties(
    @DefaultValue RateLimit rateLimit,
        @DefaultValue Idempotency idempotency
) {


    public record RateLimit(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("20") int moneyRequestsPerMinute,
            @DefaultValue("/api/v1/**") List<String> pathPatterns) {
    }

    /** @param retentionHours keys older than this may be purged and reused */
    public record Idempotency(@DefaultValue("24") int retentionHours) {
    }
}
