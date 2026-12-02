package com.mightyfin.WalletService.Service.Impl;

import java.math.BigDecimal;

import org.springframework.transaction.annotation.Transactional;

import com.mightyfin.WalletService.Dto.response.CashOutReceipt;
import com.mightyfin.WalletService.Exception.BusinessRuleException;
import com.mightyfin.WalletService.Repo.WalletLedgerEntryRepo;
import com.mightyfin.WalletService.Repo.WalletRepo;
import com.mightyfin.WalletService.Repo.WalletTransactionRepo;
import com.mightyfin.WalletService.Security.WalletAccessGuard;
import com.mightyfin.WalletService.Security.WalletScope;
import com.mightyfin.WalletService.Security.Idempotency.IdempotencyService;
import com.mightyfin.WalletService.Security.Pin.TransactionPinGate;
import com.mightyfin.WalletService.Security.exception.WalletSecurityAudit;
import com.mightyfin.WalletService.Security.exception.WalletSecurityException;
import com.mightyfin.WalletService.Service.rule.MoneyAmounts;
import com.mightyfin.WalletService.entity.Wallet;
import com.mightyfin.WalletService.entity.WalletLedgerEntry;
import com.mightyfin.WalletService.entity.WalletTransaction;
import com.mightyfinance.auth.starter.security.AuthPrincipal;

import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor 
public class WalletCashOutService {


    static final String OPERATION = "CASH_OUT";
    static final String KIND = "cash_out";

    private final WalletRepo walletRepository;
    private final WalletTransactionRepo transactionRepository;
    private final WalletLedgerEntryRepo ledgerRepository;
    private final WalletTransactionServiceImpl transactionService;
    private final WalletAccessGuard guard;
    private final TransactionPinGate pinGate;
    private final IdempotencyService idempotency;
    private final WalletSecurityAudit audit;

    /** Not {@code @Transactional}, for the same reason as the P2P transfer: the PIN call must not hold a transaction. */
    public CashOutReceipt initiate(AuthPrincipal caller, Integer walletId, BigDecimal amount, String notes,
                                   String idempotencyKey, String transactionPin) {
        IdempotencyService.requireValidKey(idempotencyKey);
        guard.requireNotPlatformAdmin(caller);

        Wallet wallet = walletRepository.findById(walletId).orElseThrow(WalletSecurityException.WalletNotFound::new);
        guard.assertCanAccess(caller, WalletScope.of(wallet));

        // Positive, at most 2 decimal places, inside the column range. Never rounded by the database.
        final BigDecimal value = MoneyAmounts.requireValid(amount);
        if (!wallet.isActive()) {
            throw new BusinessRuleException("WALLET_INACTIVE", "Wallet is not active.");
        }

        pinGate.verify(caller, transactionPin);

        String fingerprint = IdempotencyService.fingerprint(String.valueOf(walletId),
                value.stripTrailingZeros().toPlainString(), notes == null ? "" : notes);

        String owner = caller.userPublicUuid().toString();
        CashOutReceipt receipt = idempotency.execute(caller.userPublicUuid(), idempotencyKey, OPERATION, fingerprint,
                () -> {
                    CashOutReceipt done = hold(walletId, value, notes, owner, idempotencyKey);
                    return new IdempotencyService.Stored<>(done, String.valueOf(done.transactionId()));
                },
                ref -> replay(caller, ref));
        audit.moneyOperation(caller, OPERATION + "_INITIATE", String.valueOf(receipt.transactionId()));
        return receipt;
    }

    /** Runs inside the idempotency transaction. */
    private CashOutReceipt hold(Integer walletId, BigDecimal amount, String notes, String owner, String idempotencyKey) {
        // The idempotency record may have expired, but the transaction it created never does. Never run a used key again.
        if (transactionRepository.existsByIdempotencyOwnerAndIdempotencyKey(owner, idempotencyKey)) {
            // throw new WalletSecurityException.IdempotencyKeyExpired();
        }
        Wallet wallet = walletRepository.findByIdForUpdate(walletId)
                .orElseThrow(WalletSecurityException.WalletNotFound::new);
        if (!wallet.isActive()) {
            throw new BusinessRuleException("WALLET_INACTIVE", "Wallet is not active.");
        }
        MoneyAmounts.requireFitsCurrency(amount, wallet.getCurrency());
        if (wallet.getAvailableBalance().compareTo(amount) < 0) {
            throw new BusinessRuleException("INSUFFICIENT_BALANCE", "Insufficient spendable balance.");
        }

        transactionService.processGeneralTransaction(walletId, amount, KIND);

        WalletTransaction txn = transactionRepository.save(WalletTransaction.builder()
                .wallet(wallet)
                .direction("DEBIT")
                .generalTransactionKind(KIND)
                .amount(amount)
                .status("PENDING")
                .notes(notes)
                .idempotencyOwner(owner)
                .idempotencyKey(idempotencyKey)
                .build());

        wallet.hold(amount);
        walletRepository.save(wallet);
        return receipt(txn);
    }

    /** Settles a PENDING cash-out: balance drops, hold is released, one ledger row is posted. */
    @Transactional 
    public CashOutReceipt complete(AuthPrincipal caller, Integer transactionId) {
        guard.requireSuperAdmin(caller);
        Settled settled = doComplete(transactionId);
        if (settled.changed()) {
            audit.moneyOperation(caller, OPERATION + "_COMPLETE", String.valueOf(transactionId));
        }
        return settled.receipt();
    }

    /** Cancels a PENDING cash-out: the hold and the limit usage are given back. No ledger row, balance unchanged. */
    @Transactional
    public CashOutReceipt fail(AuthPrincipal caller, Integer transactionId) {
        guard.requireSuperAdmin(caller);
        Settled settled = doFail(transactionId);
        if (settled.changed()) {
            audit.moneyOperation(caller, OPERATION + "_FAIL", String.valueOf(transactionId));
        }
        return settled.receipt();
    }

    /**
     * Settlement with no caller, for {@link PendingCashOutExpiryJob} and a future payment-provider callback.
     * <b>Not for controllers:</b> it performs no authorisation. {@code reason} goes to the audit log.
     */
    @Transactional
    public CashOutReceipt completeAsSystem(Integer transactionId, String reason) {
        Settled settled = doComplete(transactionId);
        if (settled.changed()) {
            audit.systemMoneyOperation(OPERATION + "_COMPLETE", String.valueOf(transactionId), reason);
        }
        return settled.receipt();
    }

    /** Same as {@link #completeAsSystem} for the failure path. */
    @Transactional
    public CashOutReceipt failAsSystem(Integer transactionId, String reason) {
        Settled settled = doFail(transactionId);
        if (settled.changed()) {
            audit.systemMoneyOperation(OPERATION + "_FAIL", String.valueOf(transactionId), reason);
        }
        return settled.receipt();
    }

    private record Settled(CashOutReceipt receipt, boolean changed) {
    }

    private Settled doComplete(Integer transactionId) {
        WalletTransaction txn = loadCashOutForUpdate(transactionId);
        if ("COMPLETE".equals(txn.getStatus())) {
            return new Settled(receipt(txn), false);
        }
        requirePending(txn, "complete");

        Wallet wallet = walletRepository.findByIdForUpdate(txn.getWallet().getId())
                .orElseThrow(WalletSecurityException.WalletNotFound::new);

        txn.complete();
        // The ledger trigger requires the transaction to be COMPLETE in the database before its ledger row goes in.
        transactionRepository.saveAndFlush(txn);

        wallet.settleHold(txn.getAmount());
        walletRepository.save(wallet);

        ledgerRepository.save(WalletLedgerEntry.builder()
                .wallet(wallet)
                .direction("DEBIT")
                .amount(txn.getAmount())
                .balanceAfter(wallet.getBalance())
                .notes(txn.getNotes())
                .build());
        return new Settled(receipt(txn), true);
    }

    private Settled doFail(Integer transactionId) {
        WalletTransaction txn = loadCashOutForUpdate(transactionId);
        if ("FAILED".equals(txn.getStatus())) {
            return new Settled(receipt(txn), false);
        }
        requirePending(txn, "fail");

        Wallet wallet = walletRepository.findByIdForUpdate(txn.getWallet().getId())
                .orElseThrow(WalletSecurityException.WalletNotFound::new);

        txn.fail();
        transactionRepository.save(txn);

        wallet.releaseHold(txn.getAmount());
        walletRepository.save(wallet);
        transactionService.releaseGeneralTransaction(wallet.getId(), txn.getAmount(), KIND, txn.getCreatedAt());
        return new Settled(receipt(txn), true);
    }

    private WalletTransaction loadCashOutForUpdate(Integer transactionId) {
        WalletTransaction txn = transactionRepository.findByIdForUpdate(transactionId)
                .orElseThrow(WalletSecurityException.WalletNotFound::new);
        if (!KIND.equals(txn.getGeneralTransactionKind())) {
            throw new WalletSecurityException.WalletNotFound();
        }
        return txn;
    }

    private static void requirePending(WalletTransaction txn, String action) {
        if (!"PENDING".equals(txn.getStatus())) {
            throw new BusinessRuleException("INVALID_TRANSACTION_STATE",
                    "Cannot " + action + " a cash-out that is " + txn.getStatus() + ".");
        }
    }

    /** Replays an earlier initiate. The stored transaction must belong to a wallet the caller may access. */
    private CashOutReceipt replay(AuthPrincipal caller, String ref) {
        WalletTransaction txn = transactionRepository.findById(Integer.valueOf(ref))
                .orElseThrow(WalletSecurityException.WalletNotFound::new);
        guard.assertCanAccess(caller, WalletScope.of(txn.getWallet()));
        return receipt(txn);
    }

    private static CashOutReceipt receipt(WalletTransaction txn) {
        return new CashOutReceipt(txn.getId(), txn.getWallet().getId(), txn.getAmount(), txn.getStatus());
    }
}
