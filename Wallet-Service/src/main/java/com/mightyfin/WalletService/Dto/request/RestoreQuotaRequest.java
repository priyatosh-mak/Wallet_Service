package com.mightyfin.WalletService.Dto.request;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RestoreQuotaRequest(

    @NotBlank @Pattern (regexp = "principal_repaid|cancelled") String reason,
        @NotBlank @Size(max = 100) String reference,
        @NotNull @DecimalMin(value = "0.01") BigDecimal principal
) {

}
