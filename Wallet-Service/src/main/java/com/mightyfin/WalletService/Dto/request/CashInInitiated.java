package com.mightyfin.WalletService.Dto.request;

import java.math.BigDecimal;

public record CashInInitiated(
    Integer transactionId, Integer walletId, BigDecimal amount, String currency,
                              String status, String reference
) {

}
