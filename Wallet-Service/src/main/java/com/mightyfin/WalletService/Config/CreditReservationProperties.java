package com.mightyfin.WalletService.Config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "wallet.credit-reservation")
public record CreditReservationProperties(@DefaultValue("72") int ttlHours) {

}
