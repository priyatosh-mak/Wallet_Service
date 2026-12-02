package com.mightyfin.WalletService.Security.Idempotency;

import java.time.Instant;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface IdempotencyRepo extends JpaRepository<IdempotencyRecord,Long>{

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from IdempotencyRecord r where r.ownerPublicUuid = :owner and r.idempotencyKey = :key")
    Optional<IdempotencyRecord> findForUpdate(@Param("owner") String owner, @Param("key") String key);

    @Modifying
    @Query("delete from IdempotencyRecord r where r.expiresAt < :cutoff")
    int deleteExpired(@Param("cutoff") Instant cutoff);
}
