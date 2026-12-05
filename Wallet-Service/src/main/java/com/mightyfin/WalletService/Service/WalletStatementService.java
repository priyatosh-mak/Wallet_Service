package com.mightyfin.WalletService.Service;

import com.mightyfin.WalletService.Dto.response.PageResponse;
import com.mightyfin.WalletService.Dto.response.TransactionResponse;
import com.mightyfinance.auth.starter.security.AuthPrincipal;

public interface WalletStatementService {


    PageResponse<TransactionResponse> list(Integer walletId, int page, int size, AuthPrincipal caller);

    /** The transaction must belong to {@code walletId}, otherwise it is not found. */
    TransactionResponse get(Integer walletId, Integer transactionId, AuthPrincipal caller);
}
