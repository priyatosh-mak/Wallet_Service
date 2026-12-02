package com.mightyfin.WalletService.Service;

import java.math.BigDecimal;

public record ReserveCreditCommand(
    Integer agreementId, Integer borrowerWalletId, Integer supplierWalletId,
                                   Integer originationWalletId, BigDecimal amount, BigDecimal currentOutstanding,
                                   Integer debtorUserId
) {

}
