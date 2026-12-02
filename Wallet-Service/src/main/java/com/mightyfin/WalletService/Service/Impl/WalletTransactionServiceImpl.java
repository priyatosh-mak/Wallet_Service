package com.mightyfin.WalletService.Service.Impl;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

import com.mightyfin.WalletService.Exception.BusinessRuleException;
import com.mightyfin.WalletService.Repo.WalletGeneralTransactionUsageRepo;
import com.mightyfin.WalletService.Repo.WalletRepo;
import com.mightyfin.WalletService.entity.Wallet;
import com.mightyfin.WalletService.entity.WalletGeneralTransactionUsage;
import com.mightyfin.WalletService.entity.Enum.WalletLimitPeriod;

import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor 
public class WalletTransactionServiceImpl {


    private final WalletRepo walletRepository;
    private final WalletGeneralTransactionUsageRepo usageRepository;
    private final Clock clock;

    @Transactional 
    public void processGeneralTransaction(Integer walletId, BigDecimal amount, String kind) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessRuleException("INVALID_AMOUNT", "Transaction amount must be greater than zero.");
        }

        Wallet wallet = walletRepository.findByIdForUpdate(walletId)
                .orElseThrow(() -> new BusinessRuleException("WALLET_NOT_FOUND", "Wallet not found: " + walletId));

        if (!wallet.isActive()) {
            throw new BusinessRuleException("WALLET_INACTIVE", "Wallet is not active for transactions.");
        }

        // Fail closed: a wallet without a limit does not get an unlimited one.
        BigDecimal limit = wallet.getGeneralTransactionLimit();
        if (limit == null) {
            throw new BusinessRuleException("LIMITS_NOT_CONFIGURED",
                    "Transaction limits are not configured for this wallet.");
        }

        Instant now = Instant.now(clock);
        WalletLimitPeriod period = wallet.getGeneralTransactionPeriod() == null
                ? WalletLimitPeriod.DAILY : wallet.getGeneralTransactionPeriod();
        String periodLabel = period.name().toLowerCase(Locale.ROOT);
        Instant periodStart = windowStart(now, period);

        // ONE bucket per (wallet, period, period start), shared by cash_in, cash_out and p2p because the limit is shared.
        // The insert creates it if missing (the unique constraint decides a race); then it is read back under lock.
        // Changing the wallet's period (MONTHLY -> DAILY) just selects another bucket: the old one is never counted.
        usageRepository.insertBucketIfAbsent(walletId, periodLabel, periodStart, now);
        WalletGeneralTransactionUsage usage = usageRepository.findBucketForUpdate(walletId, periodLabel, periodStart)
                .orElseThrow(() -> new IllegalStateException("No usage bucket for wallet " + walletId));

        if (usage.getAmountUsed().add(amount).compareTo(limit) > 0) {
            throw new BusinessRuleException("GENERAL_TRANSACTION_LIMIT_EXCEEDED",
                    "Transaction exceeds the general transaction limit for the current period.");
        }

        usage.addUsage(amount);
        usageRepository.save(usage);
    }

    /**
     * Gives back limit usage that a failed operation consumed. {@code originalTime} is when the usage was recorded, so
     * the amount returns to the bucket it came from (under the wallet's CURRENT period). A bucket that does not exist
     * any more, for example because the period was changed since, is ignored.
     */
    @Transactional
    public void releaseGeneralTransaction(Integer walletId, BigDecimal amount, String kind, Instant originalTime) {
        Wallet wallet = walletRepository.findByIdForUpdate(walletId).orElse(null);
        if (wallet == null) {
            return;
        }
        WalletLimitPeriod period = wallet.getGeneralTransactionPeriod() == null
                ? WalletLimitPeriod.DAILY : wallet.getGeneralTransactionPeriod();
        usageRepository.findBucketForUpdate(walletId, period.name().toLowerCase(Locale.ROOT), windowStart(originalTime, period))
                .ifPresent(usage -> {
                    usage.removeUsage(amount);
                    usageRepository.save(usage);
                });
    }

    /** Start of the calendar window (UTC) that contains {@code at}. */
    static Instant windowStart(Instant at, WalletLimitPeriod period) {
        ZonedDateTime zdt = at.atZone(ZoneOffset.UTC);
        return switch (period) {
            case WEEKLY -> zdt.with(java.time.DayOfWeek.MONDAY).truncatedTo(ChronoUnit.DAYS).toInstant();
            case MONTHLY -> zdt.withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS).toInstant();
            default -> zdt.truncatedTo(ChronoUnit.DAYS).toInstant();
        };
    }
}
