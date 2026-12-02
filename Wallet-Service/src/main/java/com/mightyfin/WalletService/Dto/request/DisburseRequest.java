package com.mightyfin.WalletService.Dto.request;

import java.math.BigDecimal;

import com.mightyfin.WalletService.Service.DisbursementPurpose;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

public record DisburseRequest(
    @NotNull DisbursementPurpose purpose,
        @NotNull @DecimalMin(value = "0.01") BigDecimal amount
) {

}
