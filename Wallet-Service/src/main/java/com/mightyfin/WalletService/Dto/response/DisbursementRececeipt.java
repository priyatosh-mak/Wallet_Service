package com.mightyfin.WalletService.Dto.response;

import java.math.BigDecimal;

import com.mightyfin.WalletService.Service.DisbursementPurpose;

public record DisbursementRececeipt(
    Integer agreementId,
        Integer transactionId,
        Integer creditedWalletId,
        BigDecimal amount,
        DisbursementPurpose purpose,
        String status
) {

}
