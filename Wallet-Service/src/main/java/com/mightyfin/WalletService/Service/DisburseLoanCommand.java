package com.mightyfin.WalletService.Service;

import java.math.BigDecimal;

public record DisburseLoanCommand(
    Integer agreementId, DisbursementPurpose purpose, BigDecimal amount
) {

}
