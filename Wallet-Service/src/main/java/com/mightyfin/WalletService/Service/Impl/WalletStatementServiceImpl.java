package com.mightyfin.WalletService.Service.Impl;

import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;

import com.mightyfin.WalletService.Dto.response.PageResponse;
import com.mightyfin.WalletService.Dto.response.TransactionResponse;
import com.mightyfin.WalletService.Repo.WalletRepo;
import com.mightyfin.WalletService.Repo.WalletTransactionRepo;
import com.mightyfin.WalletService.Security.WalletAccessGuard;
import com.mightyfin.WalletService.Security.WalletScope;
import com.mightyfin.WalletService.Security.WalletSecurityException;
import com.mightyfin.WalletService.Service.WalletStatementService;
import com.mightyfin.WalletService.entity.Wallet;
import com.mightyfinance.auth.starter.security.AuthPrincipal;

import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor 
public class WalletStatementServiceImpl implements WalletStatementService{

    static final int MAX_PAGE_SIZE = 100;

    private final WalletRepo walletRepository;
    private final WalletTransactionRepo transactionRepository;
    private final WalletAccessGuard guard;

    @Override
    @Transactional (readOnly = true)
    public PageResponse<TransactionResponse> list(Integer walletId, int page, int size, AuthPrincipal caller) {
        requireAccess(walletId, caller);
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        return PageResponse.of(transactionRepository.findStatement(walletId, PageRequest.of(safePage, safeSize)),
                TransactionResponse::from);
    }

    @Override
    @Transactional(readOnly = true)
    public TransactionResponse get(Integer walletId, Integer transactionId, AuthPrincipal caller) {
        requireAccess(walletId, caller);
        return transactionRepository.findById(transactionId)
                .filter(t -> t.getWallet().getId().equals(walletId))
                .map(TransactionResponse::from)
                .orElseThrow(WalletSecurityException.WalletNotFound::new);
    }

    private void requireAccess(Integer walletId, AuthPrincipal caller) {
        Wallet wallet = walletRepository.findById(walletId).orElseThrow(WalletSecurityException.WalletNotFound::new);
        guard.assertCanAccess(caller, WalletScope.of(wallet));
    }


}
