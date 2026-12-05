package com.mightyfin.WalletService.entity;

import java.math.BigDecimal;
import java.time.Instant;

import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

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

@Entity 
@Data 
@Builder 
@AllArgsConstructor 
@NoArgsConstructor 
public class WalletGeneralTransactionUsage {

    @Id 
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "wallet_id", nullable = false, updatable = false)
    private Wallet wallet;

    /** daily, weekly or monthly (the database enum wallet_limit_period, lower case). */
    @Column(nullable = false, updatable = false)
    @ColumnTransformer(read = "period::text", write = "?::wallet_limit_period")
    private String period;

    @Column(name = "period_start", nullable = false, updatable = false)
    private Instant periodStart;

    @Builder .Default
    @Column(name = "amount_used", nullable = false, precision = 18, scale = 2)
    private BigDecimal amountUsed = BigDecimal.ZERO;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public void addUsage(BigDecimal amount) {
        if (amount != null && amount.compareTo(BigDecimal.ZERO) > 0) {
            this.amountUsed = this.amountUsed.add(amount);
        }
    }

    /** Gives usage back (a cash-out that failed). Never goes below zero. */
    public void removeUsage(BigDecimal amount) {
        if (amount != null && amount.compareTo(BigDecimal.ZERO) > 0) {
            this.amountUsed = this.amountUsed.subtract(amount).max(BigDecimal.ZERO);
        }
    }
}
