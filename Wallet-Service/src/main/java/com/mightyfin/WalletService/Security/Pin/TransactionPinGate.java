package com.mightyfin.WalletService.Security.Pin;

import com.mightyfinance.auth.starter.security.AuthPrincipal;

public interface TransactionPinGate {

        void verify(AuthPrincipal caller, String transactionPin);

}
