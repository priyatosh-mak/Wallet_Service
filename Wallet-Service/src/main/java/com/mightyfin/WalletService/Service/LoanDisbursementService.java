package com.mightyfin.WalletService.Service;

import com.mightyfin.WalletService.Dto.response.DisbursementRececeipt;

public interface LoanDisbursementService {

        DisbursementRececeipt disburse(DisburseLoanCommand command);

}
