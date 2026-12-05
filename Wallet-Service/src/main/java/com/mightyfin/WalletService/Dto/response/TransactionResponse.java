package com.mightyfin.WalletService.Dto.response;

import java.math.BigDecimal;
import java.time.Instant;

import com.mightyfin.WalletService.entity.WalletTransaction;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data 
@AllArgsConstructor 
@NoArgsConstructor 
public class TransactionResponse {

    private Integer id;
       private String txnId;
        private Integer walletId;
        private String direction;
        private String type;
        private BigDecimal amount;
        private BigDecimal fee;
        private BigDecimal total;
        private String status;
        private String counterpartyKind;
        private Integer counterpartyWalletId;
        private Integer agreementId;
        private String generalTransactionKind;
        private String notes;
        private Instant txnAt;



        public static TransactionResponse from(WalletTransaction t) {
        return new TransactionResponse(t.getId(), t.getTxnId(), t.getWallet().getId(), t.getDirection(), t.getType(),
                t.getAmount(), t.getFee(), t.getTotal(), t.getStatus(), t.getCounterpartyKind(),
                t.getCounterpartyWalletId(), t.getAgreementId(), t.getGeneralTransactionKind(), t.getNotes(),
                t.getTxnAt());
    }
}
