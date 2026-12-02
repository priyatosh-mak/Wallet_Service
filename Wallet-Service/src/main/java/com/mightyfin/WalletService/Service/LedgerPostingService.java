package com.mightyfin.WalletService.Service;

import java.math.BigDecimal;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.mightyfin.WalletService.Exception.BusinessRuleException;
import com.mightyfin.WalletService.Repo.WalletLedgerEntryRepo;
import com.mightyfin.WalletService.Repo.WalletRepo;
import com.mightyfin.WalletService.Repo.WalletTransactionRepo;
import com.mightyfin.WalletService.Service.rule.MoneyAmounts;
import com.mightyfin.WalletService.entity.Wallet;
import com.mightyfin.WalletService.entity.WalletLedgerEntry;
import com.mightyfin.WalletService.entity.WalletTransaction;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
@RequiredArgsConstructor 
public class LedgerPostingService {


    public enum Direction { DEBIT, CREDIT }

    /**
     * What to post. {@code wallet} must be loaded with {@code findByIdForUpdate} in the current transaction.
     *
     * @param kind          cash_in / cash_out / p2p (counts toward the general limit), or null for a movement that does not
     *                      (for example a loan disbursement)
     * @param userId        the acting login; null when the platform posts it
     * @param paymentId     logical FK to the payment service (counterparty kind payment)
     * @param agreementId   logical FK to the loan service (counterparty kind loan)
     * @param purpose       why the movement exists; required
     */
    public record Posting(Wallet wallet, Direction direction, String kind, BigDecimal amount, Integer counterpartyWalletId,
                          String notes, String idempotencyOwner, String idempotencyKey, String externalReference,
                          Integer userId, Integer paymentId, Integer agreementId, String purpose) {

        /** The earlier shape: no acting user, no payment or loan link, purpose taken from the kind. */
        public Posting(Wallet wallet, Direction direction, String kind, BigDecimal amount, Integer counterpartyWalletId,
                       String notes, String idempotencyOwner, String idempotencyKey, String externalReference) {
            this(wallet, direction, kind, amount, counterpartyWalletId, notes, idempotencyOwner, idempotencyKey,
                    externalReference, null, null, null, kind);
        }
    }

    private final WalletTransactionRepo transactionRepository;
    private final WalletLedgerEntryRepo ledgerRepository;
    private final WalletRepo walletRepository;
    private final EntityManager entityManager;

    @Transactional(propagation = Propagation.MANDATORY)
    public WalletTransaction post(Posting p) {
        Wallet wallet = p.wallet();
        if (wallet == null || p.direction() == null || p.purpose() == null || p.purpose().isBlank()) {
            throw new IllegalArgumentException("wallet, direction and purpose are required");
        }
        int links = (p.counterpartyWalletId() != null ? 1 : 0) + (p.paymentId() != null ? 1 : 0)
                + (p.agreementId() != null ? 1 : 0);
        if (links > 1) {
            throw new IllegalArgumentException("a transaction has at most one counterparty: wallet, payment or loan");
        }
        requireLocked(wallet);
        BigDecimal amount = MoneyAmounts.requireValid(p.amount());
        MoneyAmounts.requireFitsCurrency(amount, wallet.getCurrency());
        if (!wallet.isActive()) {
            throw new BusinessRuleException("WALLET_INACTIVE", "Wallet is not active.");
        }

        WalletTransaction txn = transactionRepository.save(WalletTransaction.builder()
                .wallet(wallet)
                .userId(p.userId())
                .counterpartyKind(p.counterpartyWalletId() != null ? "wallet" : p.paymentId() != null ? "payment"
                        : p.agreementId() != null ? "loan" : "internal")
                .counterpartyWalletId(p.counterpartyWalletId())
                .paymentId(p.paymentId())
                .agreementId(p.agreementId())
                .direction(p.direction().name())
                .generalTransactionKind(p.kind())
                .type(p.kind() != null ? p.kind() : p.agreementId() != null ? "loan_disbursement" : null)
                .purpose(p.purpose().trim())
                .amount(amount)
                .status(WalletTransaction.COMPLETED)
                .notes(p.notes())
                .idempotencyOwner(p.idempotencyOwner())
                .idempotencyKey(p.idempotencyKey())
                .externalReference(p.externalReference())
                .build());

        if (p.direction() == Direction.CREDIT) {
            MoneyAmounts.requireBalanceRoom(wallet.getBalance(), amount);
            wallet.credit(amount);
        } else {
            if (wallet.getAvailableBalance().compareTo(amount) < 0) {
                throw new BusinessRuleException("INSUFFICIENT_BALANCE", "Insufficient spendable balance.");
            }
            wallet.debit(amount);
        }

        ledgerRepository.save(WalletLedgerEntry.builder()
                .wallet(wallet)
                .walletTransactionId(txn.getId())
                .occurredAt(txn.getTxnAt() != null ? txn.getTxnAt() : java.time.Instant.now())
                .direction(p.direction().name())
                .amount(amount)
                .balanceAfter(wallet.getBalance())
                .notes(p.notes())
                .build());
        walletRepository.save(wallet);
        return txn;
    }

    private void requireLocked(Wallet wallet) {
        LockModeType mode = entityManager.getLockMode(wallet);
        if (mode != LockModeType.PESSIMISTIC_WRITE && mode != LockModeType.PESSIMISTIC_FORCE_INCREMENT) {
            throw new IllegalStateException("Wallet " + wallet.getId() + " must be locked (findByIdForUpdate) before posting.");
        }
    }
}
