package com.mightyfin.WalletService.Security.Pin;

import org.springframework.boot.context.properties.bind.DefaultValue;

public record WalletAuthGrpcProperties (

    @DefaultValue("localhost") String host,
        @DefaultValue("9090") int port,
        String sslBundle,
        @DefaultValue("false") boolean allowPlaintext,
        @DefaultValue("2000") long deadlineMs
){

}
