package com.mightyfin.WalletService.Dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record FailCashInRequest(
    @NotBlank @Pattern (regexp = "[A-Za-z0-9._:/-]{1,80}") String reference
) {

}
