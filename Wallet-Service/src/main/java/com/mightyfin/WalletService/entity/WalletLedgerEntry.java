package com.mightyfin.WalletService.entity;

import java.math.BigDecimal;
import java.time.Instant;

import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.CreationTimestamp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data 
@Builder 
@Entity 
@AllArgsConstructor 
@NoArgsConstructor 
public class WalletLedgerEntry {


    @Id 
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "wallet_id", nullable = false, updatable = false)
    private Wallet wallet;

    @Column(name = "wallet_transaction_id", nullable = false, updatable = false)
    private Integer walletTransactionId;

    @Column(nullable = false, updatable = false)
    @ColumnTransformer(read = "upper(direction::text)", write = "lower(?)::wallet_transaction_direction")
    private String direction;

    @Column(nullable = false, precision = 18, scale = 2, updatable = false)
    private BigDecimal amount;

    /** Running balance after this row. The database refuses a row that does not continue the previous one. */
    @Column(name = "balance_after", nullable = false, precision = 18, scale = 2, updatable = false)
    private BigDecimal balanceAfter;

    @Column(updatable = false)
    private String notes;
    

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false, insertable = false, updatable = false)
    private Instant updatedAt;
}
