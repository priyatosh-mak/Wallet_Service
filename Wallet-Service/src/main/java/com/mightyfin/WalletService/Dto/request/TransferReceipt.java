package com.mightyfin.WalletService.Dto.request;

import java.math.BigDecimal;

public record TransferReceipt(
    Integer transactionId, Integer senderWalletId, Integer recipientWalletId,
                              BigDecimal amount, String status
) {

}
