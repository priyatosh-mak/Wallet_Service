package com.mightyfin.WalletService.Dto.response;

import java.math.BigDecimal;

public record CashOutReceipt(Integer transactionId, Integer walletId, BigDecimal amount, String status) {

}
