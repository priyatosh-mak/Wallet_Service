package com.mightyfin.WalletService.Service.Impl;

import java.math.BigDecimal;
import java.util.regex.Pattern;

import org.springframework.dao.DataIntegrityViolationException;

import com.mightyfin.WalletService.Dto.request.CashInReceipt;
import com.mightyfin.WalletService.Exception.BusinessRuleException;
import com.mightyfin.WalletService.Exception.DuplicateResourceException;
import com.mightyfin.WalletService.Repo.WalletRepo;
import com.mightyfin.WalletService.Repo.WalletTransactionRepo;
import com.mightyfin.WalletService.Security.WalletAccessGuard;
import com.mightyfin.WalletService.Security.WalletScope;
import com.mightyfin.WalletService.Security.Idempotency.IdempotencyService;
import com.mightyfin.WalletService.Security.exception.WalletSecurityAudit;
import com.mightyfin.WalletService.Security.exception.WalletSecurityException;
import com.mightyfin.WalletService.Service.LedgerPostingService;
import com.mightyfin.WalletService.Service.rule.MoneyAmounts;
import com.mightyfin.WalletService.entity.Wallet;
import com.mightyfin.WalletService.entity.WalletTransaction;
import com.mightyfinance.auth.starter.security.AuthPrincipal;

import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor 
public class WalletCashInService {


    static final String OPERATION = "CASH_IN";
    public static final String KIND = "cash_in";
    private static final Pattern REFERENCE = Pattern.compile("[A-Za-z0-9._:/-]{1,80}");
    private static final int MAX_NOTES = 255;
    private static final String REFERENCE_INDEX = "uq_wallet_txn_external_reference";

    private final WalletRepo walletRepository;
    private final WalletTransactionRepo transactionRepository;
    private final LedgerPostingService posting;
    private final WalletTransactionServiceImpl limits;
    private final WalletAccessGuard guard;
    private final IdempotencyService idempotency;
    private final WalletSecurityAudit audit;

    public CashInReceipt credit(AuthPrincipal caller, Integer walletId, BigDecimal amount, String currencyCode,
                                String providerReference, String notes, String idempotencyKey) {
        IdempotencyService.requireValidKey(idempotencyKey);
        guard.requireSuperAdmin(caller);

        final BigDecimal value = MoneyAmounts.requireValid(amount);
        final String reference = requireReference(providerReference);
        final String cleanNotes = requireNotes(notes);
        if (walletId == null || currencyCode == null || currencyCode.isBlank()) {
            throw new BusinessRuleException("INVALID_CASH_IN", "walletId and currency are required.");
        }

        Wallet wallet = walletRepository.findById(walletId).orElseThrow(WalletSecurityException.WalletNotFound::new);
        guard.assertCanAccess(caller, WalletScope.of(wallet));

        String fingerprint = IdempotencyService.fingerprint(String.valueOf(walletId),
                value.stripTrailingZeros().toPlainString(), currencyCode.trim().toUpperCase(), reference,
                cleanNotes == null ? "" : cleanNotes);

        String owner = caller.userPublicUuid().toString();
        CashInReceipt receipt = idempotency.execute(caller.userPublicUuid(), idempotencyKey, OPERATION, fingerprint,
                () -> {
                    CashInReceipt done = book(walletId, value, currencyCode.trim(), reference, cleanNotes, owner,
                            idempotencyKey, caller.userId());
                    return new IdempotencyService.Stored<>(done, String.valueOf(done.transactionId()));
                },
                ref -> replay(caller, ref));
        audit.moneyOperation(caller, OPERATION, String.valueOf(receipt.transactionId()));
        return receipt;
    }

    /** Runs inside the idempotency transaction. */
    private CashInReceipt book(Integer walletId, BigDecimal amount, String currencyCode, String reference, String notes,
                               String owner, String idempotencyKey, Integer userId) {
        if (transactionRepository.existsByIdempotencyOwnerAndIdempotencyKey(owner, idempotencyKey)) {
            // throw new WalletSecurityException.IdempotencyKeyExpired();
        }
        if (transactionRepository.existsByKindAndExternalReference(KIND, reference)) {
            throw duplicateReference();
        }

        Wallet wallet = walletRepository.findByIdForUpdate(walletId).orElseThrow(WalletSecurityException.WalletNotFound::new);
        if (!wallet.isActive()) {
            throw new BusinessRuleException("WALLET_INACTIVE", "Wallet is not active.");
        }
        if (!wallet.getCurrency().getCode().equalsIgnoreCase(currencyCode)) {
            throw new BusinessRuleException("CURRENCY_MISMATCH", "The payment currency does not match the wallet currency.");
        }

        limits.processGeneralTransaction(walletId, amount, KIND);
        try {
            WalletTransaction txn = posting.post(new LedgerPostingService.Posting(wallet,
                    LedgerPostingService.Direction.CREDIT, KIND, amount, null, notes, owner, idempotencyKey, reference,
                    userId, null, null, "Cash-in from payment provider"));
            return new CashInReceipt(txn.getId(), wallet.getId(), amount, txn.getStatus());
        } catch (DataIntegrityViolationException ex) {
            // Two requests with the same provider reference raced past the check above; the unique index decided.
            if (String.valueOf(ex.getMostSpecificCause().getMessage()).contains(REFERENCE_INDEX)) {
                throw duplicateReference();
            }
            throw ex;
        }
    }

    private CashInReceipt replay(AuthPrincipal caller, String ref) {
        WalletTransaction txn = transactionRepository.findById(Integer.valueOf(ref))
                .orElseThrow(WalletSecurityException.WalletNotFound::new);
        guard.assertCanAccess(caller, WalletScope.of(txn.getWallet()));
        return new CashInReceipt(txn.getId(), txn.getWallet().getId(), txn.getAmount(), txn.getStatus());
    }

    private static String requireReference(String reference) {
        if (reference == null || !REFERENCE.matcher(reference.trim()).matches()) {
            throw new BusinessRuleException("INVALID_PROVIDER_REFERENCE",
                    "A provider reference of 1-80 letters, digits or . _ : / - is required.");
        }
        return reference.trim();
    }

    private static String requireNotes(String notes) {
        if (notes == null || notes.isBlank()) {
            return null;
        }
        String trimmed = notes.trim();
        if (trimmed.length() > MAX_NOTES || trimmed.chars().anyMatch(Character::isISOControl)) {
            throw new BusinessRuleException("INVALID_NOTES", "Notes must be at most " + MAX_NOTES + " characters of plain text.");
        }
        return trimmed;
    }

    private static DuplicateResourceException duplicateReference() {
        return new DuplicateResourceException("This provider payment was already credited.");
    }
}
