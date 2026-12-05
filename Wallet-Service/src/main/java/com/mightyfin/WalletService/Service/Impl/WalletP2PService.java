package com.mightyfin.WalletService.Service.Impl;

import java.math.BigDecimal;

import com.mightyfin.WalletService.Dto.request.TransferReceipt;
import com.mightyfin.WalletService.Exception.BusinessRuleException;
import com.mightyfin.WalletService.Repo.WalletLedgerEntryRepo;
import com.mightyfin.WalletService.Repo.WalletRepo;
import com.mightyfin.WalletService.Repo.WalletTransactionRepo;
import com.mightyfin.WalletService.Security.WalletAccessGuard;
import com.mightyfin.WalletService.Security.WalletScope;
import com.mightyfin.WalletService.Security.WalletSecurityException;
import com.mightyfin.WalletService.Security.Idempotency.IdempotencyService;
import com.mightyfin.WalletService.Security.Pin.TransactionPinGate;
import com.mightyfin.WalletService.Security.exception.WalletSecurityAudit;
import com.mightyfin.WalletService.Service.rule.MoneyAmounts;
import com.mightyfin.WalletService.entity.Wallet;
import com.mightyfin.WalletService.entity.WalletLedgerEntry;
import com.mightyfin.WalletService.entity.WalletTransaction;
import com.mightyfinance.auth.starter.security.AuthPrincipal;

import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor 
public class WalletP2PService {

    static final String OPERATION = "P2P_TRANSFER";
    private static final String KIND = "p2p";

    private final WalletRepo walletRepository;
    private final WalletTransactionRepo transactionRepository;
    private final WalletLedgerEntryRepo ledgerRepository;
    private final WalletTransactionServiceImpl transactionService;
    private final WalletAccessGuard guard;
    private final TransactionPinGate pinGate;
    private final IdempotencyService idempotency;
    private final WalletSecurityAudit audit;

    public TransferReceipt transfer(AuthPrincipal caller, Integer senderWalletId, Integer recipientWalletId,
                                    BigDecimal amount, String notes, String idempotencyKey, String transactionPin) {
        IdempotencyService.requireValidKey(idempotencyKey);
        guard.requireNotPlatformAdmin(caller);

        Wallet sender = walletRepository.findById(senderWalletId)
                .orElseThrow(WalletSecurityException.WalletNotFound::new);
        guard.assertCanAccess(caller, WalletScope.of(sender));

        if (senderWalletId.equals(recipientWalletId)) {
            throw new BusinessRuleException("INVALID_TRANSFER", "Cannot transfer funds to the same wallet.");
        }
        // Positive, at most 2 decimal places, inside the column range. Never rounded by the database.
        final BigDecimal value = MoneyAmounts.requireValid(amount);
        if (!sender.isActive()) {
            throw new BusinessRuleException("WALLET_INACTIVE", "Sender wallet is not active.");
        }

        pinGate.verify(caller, transactionPin);

        String fingerprint = IdempotencyService.fingerprint(String.valueOf(senderWalletId),
                String.valueOf(recipientWalletId), value.stripTrailingZeros().toPlainString(),
                notes == null ? "" : notes);

        String owner = caller.userPublicUuid().toString();
        TransferReceipt receipt = idempotency.execute(caller.userPublicUuid(), idempotencyKey, OPERATION, fingerprint,
                () -> {
                    TransferReceipt done = move(senderWalletId, recipientWalletId, value, notes, owner, idempotencyKey);
                    return new IdempotencyService.Stored<>(done, String.valueOf(done.transactionId()));
                },
                ref -> replay(caller, ref));
        audit.moneyOperation(caller, OPERATION, String.valueOf(receipt.transactionId()));
        return receipt;
    }

    /** Runs inside the idempotency transaction. Locks both wallets in id order to avoid deadlocks. */
    private TransferReceipt move(Integer senderWalletId, Integer recipientWalletId, BigDecimal amount, String notes,
                                 String owner, String idempotencyKey) {
        // The idempotency record may have expired, but the transaction it created never does. Never run a used key again.
        if (transactionRepository.existsByIdempotencyOwnerAndIdempotencyKey(owner, idempotencyKey)) {
            throw new WalletSecurityException.IdempotencyKeyExpired();
        }

        Wallet sender;
        Wallet recipient;
        if (senderWalletId < recipientWalletId) {
            sender = lockSender(senderWalletId);
            recipient = lockRecipient(recipientWalletId);
        } else {
            recipient = lockRecipient(recipientWalletId);
            sender = lockSender(senderWalletId);
        }

        // One message for "missing" and "inactive", so recipient wallet ids cannot be probed.
        if (!sender.isActive() || !recipient.isActive()) {
            throw new BusinessRuleException("WALLET_INACTIVE", "Both sender and recipient wallets must be active.");
        }
        if (!sender.getCurrency().getId().equals(recipient.getCurrency().getId())) {
            throw new BusinessRuleException("CURRENCY_MISMATCH",
                    "Sender and recipient wallets must use the same currency.");
        }
        MoneyAmounts.requireFitsCurrency(amount, sender.getCurrency());
        MoneyAmounts.requireBalanceRoom(recipient.getBalance(), amount);
        // Spendable = balance minus money held for pending cash-outs.
        if (sender.getAvailableBalance().compareTo(amount) < 0) {
            throw new BusinessRuleException("INSUFFICIENT_BALANCE", "Sender has insufficient spendable balance.");
        }

        transactionService.processGeneralTransaction(senderWalletId, amount, KIND);

        WalletTransaction senderTxn = transactionRepository.save(WalletTransaction.builder()
                .wallet(sender)
                .counterpartyWalletId(recipient.getId())
                .direction("DEBIT")
                .generalTransactionKind(KIND)
                .amount(amount)
                .status("COMPLETE")
                .notes(notes)
                .idempotencyOwner(owner)
                .idempotencyKey(idempotencyKey)
                .build());

        WalletTransaction recipientTxn = transactionRepository.save(WalletTransaction.builder()
                .wallet(recipient)
                .counterpartyWalletId(sender.getId())
                .direction("CREDIT")
                .generalTransactionKind(KIND)
                .amount(amount)
                .status("COMPLETE")
                .notes(notes)
                .build());

        sender.debit(amount);
        recipient.credit(amount);
        walletRepository.save(sender);
        walletRepository.save(recipient);

        ledgerRepository.save(WalletLedgerEntry.builder()
                .wallet(sender)
                .walletTransactionId(senderTxn.getId())
                .direction("DEBIT")
                .amount(amount)
                .balanceAfter(sender.getBalance())
                .notes(notes)
                .build());

        ledgerRepository.save(WalletLedgerEntry.builder()
                .wallet(recipient)
                .walletTransactionId(recipientTxn.getId())
                .direction("CREDIT")
                .amount(amount)
                .balanceAfter(recipient.getBalance())
                .notes(notes)
                .build());

        return new TransferReceipt(senderTxn.getId(), sender.getId(), recipient.getId(), amount, "COMPLETE");
    }

    /** Replays an earlier result. The stored transaction must belong to a wallet the caller may access. */
    private TransferReceipt replay(AuthPrincipal caller, String ref) {
        WalletTransaction txn = transactionRepository.findById(Integer.valueOf(ref))
                .orElseThrow(WalletSecurityException.WalletNotFound::new);
        guard.assertCanAccess(caller, WalletScope.of(txn.getWallet()));
        return new TransferReceipt(txn.getId(), txn.getWallet().getId(), txn.getCounterpartyWalletId(),
                txn.getAmount(), txn.getStatus());
    }

    private Wallet lockSender(Integer walletId) {
        return walletRepository.findByIdForUpdate(walletId)
                .orElseThrow(WalletSecurityException.WalletNotFound::new);
    }

    private Wallet lockRecipient(Integer walletId) {
        return walletRepository.findByIdForUpdate(walletId)
                .orElseThrow(() -> new BusinessRuleException("WALLET_INACTIVE",
                        "Both sender and recipient wallets must be active."));
    }
}
