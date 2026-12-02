package com.mightyfin.WalletService.Config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties (prefix = "wallet.internal-api")

public record InternalApiProperties(@DefaultValue ("false") boolean enabled, @DefaultValue("") String serviceToken) {

    public static final int MIN_TOKEN_LENGTH = 32;

    public InternalApiProperties {
        if (enabled && (serviceToken == null || serviceToken.length() < MIN_TOKEN_LENGTH)) {
            throw new IllegalStateException("wallet.internal-api.service-token must be at least "
                    + MIN_TOKEN_LENGTH + " characters when the internal API is enabled.");
        }
    }
}
