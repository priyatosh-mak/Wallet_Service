package com.mightyfin.WalletService.Dto.response;

import java.math.BigDecimal;
import java.time.Instant;

import com.mightyfin.WalletService.entity.Enum.CreditReservationStatus;

public record CreditReservationResponse(
        Integer agreementId,
        CreditReservationStatus status,
        BigDecimal amount,
        Integer borrowerWalletId,
        Integer supplierWalletId,
        Integer originationWalletId,
        BigDecimal restoredAmount,
        Instant expiresAt,
        Instant decidedAt) {
}
