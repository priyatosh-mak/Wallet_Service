package com.mightyfin.WalletService.Dto.request;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record ReserveCreditRequest(
    @NotNull @Positive Integer agreementId,
        @NotNull @Positive Integer borrowerWalletId,
        @Positive Integer supplierWalletId,
        @Positive Integer originationWalletId,
        @NotNull @DecimalMin(value = "0.01") BigDecimal amount,
        @NotNull @DecimalMin(value = "0") BigDecimal currentOutstanding,
        @NotNull @Positive Integer debtorUserId
) {

}
