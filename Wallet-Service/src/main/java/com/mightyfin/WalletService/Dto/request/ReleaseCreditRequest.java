package com.mightyfin.WalletService.Dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ReleaseCreditRequest(
    @NotBlank @Size(max = 200) String reason
) {

}
