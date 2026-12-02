package com.mightyfin.WalletService.Repo;

import java.time.Instant;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mightyfin.WalletService.entity.WalletGeneralTransactionUsage;

import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;

public interface WalletGeneralTransactionUsageRepo extends JpaRepository<WalletGeneralTransactionUsage,Long>{

    /** The bucket of this wallet for this period and period start, locked. {@code period} is lower case (daily...). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(value = """
            SELECT * FROM wallet_general_transaction_usage u
             WHERE u.wallet_id = :walletId
               AND u.period = CAST(:period AS wallet_limit_period)
               AND u.period_start = :periodStart
               FOR UPDATE
            """, nativeQuery = true)
    Optional<WalletGeneralTransactionUsage> findBucketForUpdate(@Param("walletId") Integer walletId,
                                                                @Param("period") String period,
                                                                @Param("periodStart") Instant periodStart);

    /**
     * Creates the bucket if it does not exist. One statement, so two concurrent callers can never both insert: the
     * unique constraint (wallet, period, period start) decides, the loser does nothing.
     */
    @Modifying
    @Transactional 
    @Query(value = """
            INSERT INTO wallet_general_transaction_usage (wallet_id, period, period_start, amount_used, created_at, updated_at)
            VALUES (:walletId, CAST(:period AS wallet_limit_period), :periodStart, 0, :now, :now)
            ON CONFLICT (wallet_id, period, period_start) DO NOTHING
            """, nativeQuery = true)
    int insertBucketIfAbsent(@Param("walletId") Integer walletId, @Param("period") String period,
                             @Param("periodStart") Instant periodStart, @Param("now") Instant now);
}
