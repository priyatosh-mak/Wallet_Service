package com.mightyfin.WalletService.Repo;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mightyfin.WalletService.entity.WalletCreditReservation;
import com.mightyfin.WalletService.entity.Enum.CreditReservationStatus;

import jakarta.persistence.LockModeType;

public interface WalletCreditReservationRepo extends JpaRepository<WalletCreditReservation,Long>{

    /** The live (RESERVED or CONSUMED) reservation of an agreement; at most one exists (partial unique index). */
    Optional<WalletCreditReservation> findByAgreementIdAndStatusIn(Integer agreementId,
                                                                   Collection<CreditReservationStatus> statuses);

    /** The newest reservation of an agreement in any state, for idempotent answers and clear errors. */
    Optional<WalletCreditReservation> findFirstByAgreementIdOrderByIdDesc(Integer agreementId);

    /** Take the wallet row locks first, then this one (same order everywhere, so no deadlocks). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from WalletCreditReservation r where r.id = :id")
    Optional<WalletCreditReservation> findByIdForUpdate(@Param("id") Long id);

    @Query("""
            select r.id from WalletCreditReservation r
            where r.status = :status and r.expiresAt <= :now
            order by r.expiresAt
            """)
    List<Long> findDueIds(@Param("status") CreditReservationStatus status, @Param("now") Instant now, Pageable page);

    /**
     * True when the wallet is the borrower, supplier or originator of a DISBURSED reservation whose principal is not fully
     * repaid yet (restored amount below the amount). Wallet's own view of "open loan".
     */
    @Query("""
            select (count(r) > 0) from WalletCreditReservation r
            where r.status = com.mightyfin.wallet.entity.CreditReservationStatus.CONSUMED
              and r.restoredAmount < r.amount
              and (r.borrowerWalletId = :walletId or r.supplierWalletId = :walletId or r.originationWalletId = :walletId)
            """)
    boolean existsUnrepaidDisbursedForWallet(@Param("walletId") Integer walletId);

    /** True when the wallet is the borrower, supplier or originator of a reservation in the given state. */
    @Query("""
            select (count(r) > 0) from WalletCreditReservation r
            where r.status = :status and (r.borrowerWalletId = :walletId or r.supplierWalletId = :walletId
                   or r.originationWalletId = :walletId)
            """)
    boolean existsForWallet(@Param("walletId") Integer walletId, @Param("status") CreditReservationStatus status);
}
