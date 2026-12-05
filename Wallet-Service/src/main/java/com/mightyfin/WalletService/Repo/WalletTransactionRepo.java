package com.mightyfin.WalletService.Repo;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mightyfin.WalletService.entity.WalletTransaction;

import jakarta.persistence.LockModeType;

public interface WalletTransactionRepo extends JpaRepository<WalletTransaction,Integer>{

    /** Row lock so a cash-out can be completed or failed by one caller only. Lock the transaction before its wallet. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from WalletTransaction t where t.id = :id")
    Optional<WalletTransaction> findByIdForUpdate(@Param("id") Integer id);

    /** True when this (owner, key) already created a transaction, even if its idempotency record has expired. */
    boolean existsByIdempotencyOwnerAndIdempotencyKey(String idempotencyOwner, String idempotencyKey);

    /** The transaction this (owner, key) created: the stored result of an operation that already committed. */
    Optional<WalletTransaction> findByIdempotencyOwnerAndIdempotencyKey(String idempotencyOwner, String idempotencyKey);

    /** True when a payment with this provider reference was already booked for the kind (cash_in). Kind in lower case. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM wallet_transactions t
                            WHERE t.general_transaction_kind = CAST(:kind AS wallet_general_transaction_kind)
                              AND t.external_reference = :reference)
            """, nativeQuery = true)
    boolean existsByKindAndExternalReference(@Param("kind") String kind, @Param("reference") String reference);

    /** Oldest first. Used by the sweep that settles cash-outs that have been pending too long. Status in upper case. */
    @Query(value = """
            SELECT * FROM wallet_transactions t
             WHERE t.status = CAST(lower(:status) AS wallet_transaction_status)
               AND t.general_transaction_kind = CAST(:kind AS wallet_general_transaction_kind)
               AND t.created_at < :createdBefore
             ORDER BY t.created_at ASC
            """, nativeQuery = true)
    List<WalletTransaction> findOldestByStatusAndKindCreatedBefore(
            @Param("status") String status, @Param("kind") String kind, @Param("createdBefore") Instant createdBefore,
            Pageable page);

            @Query(value = "select t from WalletTransaction t where t.wallet.id = :walletId order by t.txnAt desc, t.id desc",
            countQuery = "select count(t) from WalletTransaction t where t.wallet.id = :walletId")
    Page<WalletTransaction> findStatement(@Param("walletId") Integer walletId, Pageable page);
}
