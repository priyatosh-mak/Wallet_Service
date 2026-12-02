package com.mightyfin.WalletService.Dto.request;

import java.math.BigDecimal;

public record CashInReceipt(
    Integer transactionId, Integer walletId, BigDecimal amount, String status
) {

}
