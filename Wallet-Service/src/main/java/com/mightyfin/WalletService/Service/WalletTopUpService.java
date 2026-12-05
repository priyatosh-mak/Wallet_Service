package com.mightyfin.WalletService.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.springframework.transaction.annotation.Transactional;

import com.mightyfin.WalletService.Dto.request.CashInInitiated;
import com.mightyfin.WalletService.Exception.BusinessRuleException;
import com.mightyfin.WalletService.Repo.WalletLedgerEntryRepo;
import com.mightyfin.WalletService.Repo.WalletRepo;
import com.mightyfin.WalletService.Repo.WalletTransactionRepo;
import com.mightyfin.WalletService.Security.WalletAccessGuard;
import com.mightyfin.WalletService.Security.WalletScope;
import com.mightyfin.WalletService.Security.WalletSecurityException;
import com.mightyfin.WalletService.Security.Idempotency.IdempotencyService;
import com.mightyfin.WalletService.Security.exception.WalletSecurityAudit;
import com.mightyfin.WalletService.Service.Impl.WalletTransactionServiceImpl;
import com.mightyfin.WalletService.Service.rule.MoneyAmounts;
import com.mightyfin.WalletService.entity.Wallet;
import com.mightyfin.WalletService.entity.WalletLedgerEntry;
import com.mightyfin.WalletService.entity.WalletTransaction;
import com.mightyfinance.auth.starter.security.AuthPrincipal;

import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor 
public class WalletTopUpService {


    static final String OPERATION = "TOP_UP";
    static final String KIND = "cash_in";

    private final WalletRepo walletRepository;
    private final WalletTransactionRepo transactionRepository;
    private final WalletLedgerEntryRepo ledgerRepository;
    private final WalletTransactionServiceImpl limits;
    private final WalletAccessGuard guard;
    private final IdempotencyService idempotency;
    private final WalletSecurityAudit audit;

    public CashInInitiated initiate(AuthPrincipal caller, Integer walletId, BigDecimal amount, String currencyCode,
                                    String notes, String idempotencyKey) {
        IdempotencyService.requireValidKey(idempotencyKey);
        guard.requireNotPlatformAdmin(caller);
        if (walletId == null || currencyCode == null || currencyCode.isBlank()) {
            throw new BusinessRuleException("INVALID_CASH_IN", "walletId and currency are required.");
        }
        final BigDecimal value = MoneyAmounts.requireValid(amount);
        final String cleanNotes = cleanNotes(notes);

        Wallet wallet = walletRepository.findById(walletId).orElseThrow(WalletSecurityException.WalletNotFound::new);
        guard.assertCanAccess(caller, WalletScope.of(wallet));
        if (!wallet.isActive()) {
            throw new BusinessRuleException("WALLET_INACTIVE", "Wallet is not active.");
        }

        String currency = currencyCode.trim().toUpperCase();
        String fingerprint = IdempotencyService.fingerprint(String.valueOf(walletId),
                value.stripTrailingZeros().toPlainString(), currency, cleanNotes == null ? "" : cleanNotes);
        String owner = caller.userPublicUuid().toString();

        CashInInitiated receipt = idempotency.execute(caller.userPublicUuid(), idempotencyKey, OPERATION, fingerprint,
                () -> {
                    CashInInitiated done = hold(walletId, value, currency, cleanNotes, owner, idempotencyKey, caller.userId());
                    return new IdempotencyService.Stored<>(done, String.valueOf(done.transactionId()));
                },
                ref -> replay(caller, ref));
        audit.moneyOperation(caller, OPERATION + "_INITIATE", String.valueOf(receipt.transactionId()));
        return receipt;
    }

    /** Runs inside the idempotency transaction. */
    private CashInInitiated hold(Integer walletId, BigDecimal amount, String currency, String notes, String owner,
                                 String idempotencyKey, Integer userId) {
        if (transactionRepository.existsByIdempotencyOwnerAndIdempotencyKey(owner, idempotencyKey)) {
            throw new WalletSecurityException.IdempotencyKeyExpired();
        }
        Wallet wallet = walletRepository.findByIdForUpdate(walletId).orElseThrow(WalletSecurityException.WalletNotFound::new);
        if (!wallet.isActive()) {
            throw new BusinessRuleException("WALLET_INACTIVE", "Wallet is not active.");
        }
        if (!wallet.getCurrency().getCode().equalsIgnoreCase(currency)) {
            throw new BusinessRuleException("CURRENCY_MISMATCH", "The currency does not match the wallet currency.");
        }
        MoneyAmounts.requireFitsCurrency(amount, wallet.getCurrency());
        MoneyAmounts.requireBalanceRoom(wallet.getBalance(), amount);

        limits.processGeneralTransaction(walletId, amount, KIND);

        String reference = "CI-" + UUID.randomUUID();
        WalletTransaction txn = transactionRepository.save(WalletTransaction.builder()
                .wallet(wallet)
                .userId(userId)
                .counterpartyKind("internal")   // becomes "payment" once the Payment service links its payment id
                .direction("CREDIT")
                .generalTransactionKind(KIND)
                .type("cash_in")
                .purpose("Cash-in from bank (awaiting payment confirmation)")
                .amount(amount)
                .status(WalletTransaction.PENDING)
                .notes(notes)
                .idempotencyOwner(owner)
                .idempotencyKey(idempotencyKey)
                .externalReference(reference)
                .build());
        return receipt(txn);
    }

    /** Super_admin fallback for when the payment callback is lost. The same reference and amount checks apply. */
    @Transactional 
    public CashInInitiated complete(AuthPrincipal caller, Integer transactionId, String reference, BigDecimal amount) {
        guard.requireSuperAdmin(caller);
        Settled s = doComplete(transactionId, reference, amount);
        if (s.changed()) {
            audit.moneyOperation(caller, OPERATION + "_COMPLETE", String.valueOf(transactionId));
        }
        return s.receipt();
    }

    @Transactional
    public CashInInitiated fail(AuthPrincipal caller, Integer transactionId, String reference) {
        guard.requireSuperAdmin(caller);
        Settled s = doFail(transactionId, reference);
        if (s.changed()) {
            audit.moneyOperation(caller, OPERATION + "_FAIL", String.valueOf(transactionId));
        }
        return s.receipt();
    }

    /** The payment side confirmed the bank money. <b>Not for user-facing controllers</b>: it performs no authorisation. */
    @Transactional
    public CashInInitiated completeAsSystem(Integer transactionId, String reference, BigDecimal amount, String source) {
        Settled s = doComplete(transactionId, reference, amount);
        if (s.changed()) {
            audit.systemMoneyOperation(OPERATION + "_COMPLETE", String.valueOf(transactionId), source);
        }
        return s.receipt();
    }

    /** The payment failed or timed out. Same warning as {@link #completeAsSystem}. */
    @Transactional
    public CashInInitiated failAsSystem(Integer transactionId, String reference, String source) {
        Settled s = doFail(transactionId, reference);
        if (s.changed()) {
            audit.systemMoneyOperation(OPERATION + "_FAIL", String.valueOf(transactionId), source);
        }
        return s.receipt();
    }

    private record Settled(CashInInitiated receipt, boolean changed) {
    }

    private Settled doComplete(Integer transactionId, String reference, BigDecimal confirmedAmount) {
        WalletTransaction txn = loadForUpdate(transactionId, reference);
        BigDecimal confirmed = MoneyAmounts.requireValid(confirmedAmount);
        if (confirmed.compareTo(txn.getAmount()) != 0) {
            throw new BusinessRuleException("AMOUNT_MISMATCH", "The confirmed amount does not match the cash-in.");
        }
        if (WalletTransaction.COMPLETED.equals(txn.getStatus())) {
            return new Settled(receipt(txn), false);
        }
        requirePending(txn, "complete");

        Wallet wallet = walletRepository.findByIdForUpdate(txn.getWallet().getId())
                .orElseThrow(WalletSecurityException.WalletNotFound::new);
        // Refused (and left PENDING for operations) rather than dropped: the bank money has arrived and must not vanish.
        if (!wallet.isActive()) {
            throw new BusinessRuleException("WALLET_INACTIVE", "Wallet is not active.");
        }
        MoneyAmounts.requireBalanceRoom(wallet.getBalance(), txn.getAmount());

        txn.complete();
        // The ledger trigger requires the transaction to be COMPLETED in the database before its ledger row goes in.
        transactionRepository.saveAndFlush(txn);

        wallet.credit(txn.getAmount());
        walletRepository.save(wallet);
        ledgerRepository.save(WalletLedgerEntry.builder()
                .wallet(wallet)
                .walletTransactionId(txn.getId())
                .occurredAt(Instant.now())
                .direction("CREDIT")
                .amount(txn.getAmount())
                .balanceAfter(wallet.getBalance())
                .notes(txn.getNotes())
                .build());
        return new Settled(receipt(txn), true);
    }

    private Settled doFail(Integer transactionId, String reference) {
        WalletTransaction txn = loadForUpdate(transactionId, reference);
        if (WalletTransaction.FAILED.equals(txn.getStatus())) {
            return new Settled(receipt(txn), false);
        }
        requirePending(txn, "fail");

        Wallet wallet = walletRepository.findByIdForUpdate(txn.getWallet().getId())
                .orElseThrow(WalletSecurityException.WalletNotFound::new);
        txn.fail();
        transactionRepository.save(txn);
        limits.releaseGeneralTransaction(wallet.getId(), txn.getAmount(), KIND, txn.getCreatedAt());
        return new Settled(receipt(txn), true);
    }

    /** Locks the transaction, then checks it is a cash-in carrying exactly this reference. Lock order: transaction, then wallet. */
    private WalletTransaction loadForUpdate(Integer transactionId, String reference) {
        WalletTransaction txn = transactionRepository.findByIdForUpdate(transactionId)
                .orElseThrow(WalletSecurityException.WalletNotFound::new);
        if (!KIND.equals(txn.getGeneralTransactionKind()) || txn.getExternalReference() == null
                || !"CREDIT".equals(txn.getDirection())) {
            throw new WalletSecurityException.WalletNotFound();
        }
        if (reference == null || !txn.getExternalReference().equals(reference.trim())) {
            // Same answer as "not found": a wrong reference must not confirm that the id exists.
            throw new WalletSecurityException.WalletNotFound();
        }
        return txn;
    }

    private static void requirePending(WalletTransaction txn, String action) {
        if (!txn.isPending()) {
            throw new BusinessRuleException("INVALID_TRANSACTION_STATE",
                    "Cannot " + action + " a cash-in that is " + txn.getStatus() + ".");
        }
    }

    private CashInInitiated replay(AuthPrincipal caller, String ref) {
        WalletTransaction txn = transactionRepository.findById(Integer.valueOf(ref))
                .orElseThrow(WalletSecurityException.WalletNotFound::new);
        guard.assertCanAccess(caller, WalletScope.of(txn.getWallet()));
        return receipt(txn);
    }

    private static CashInInitiated receipt(WalletTransaction txn) {
        return new CashInInitiated(txn.getId(), txn.getWallet().getId(), txn.getAmount(),
                txn.getWallet().getCurrency().getCode(), txn.getStatus(), txn.getExternalReference());
    }

    private static String cleanNotes(String notes) {
        if (notes == null || notes.isBlank()) {
            return null;
        }
        String t = notes.trim();
        if (t.length() > 255 || t.chars().anyMatch(Character::isISOControl)) {
            throw new BusinessRuleException("INVALID_NOTES", "Notes must be at most 255 characters of plain text.");
        }
        return t;
    }
}
