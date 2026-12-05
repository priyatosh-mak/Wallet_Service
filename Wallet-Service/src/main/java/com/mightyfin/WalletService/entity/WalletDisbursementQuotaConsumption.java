package com.mightyfin.WalletService.entity;

import java.math.BigDecimal;
import java.time.Instant;

import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.CreationTimestamp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Builder 
@Entity 
@Data
@AllArgsConstructor 
@NoArgsConstructor 
public class WalletDisbursementQuotaConsumption {

    @Id 
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "wallet_id", nullable = false, updatable = false)
    private Integer walletId;

    /** supply or origination (database enum wallet_quota_kind, lower case). */
    @Column(name = "quota_kind", nullable = false, updatable = false)
    @ColumnTransformer(read = "quota_kind::text", write = "?::wallet_quota_kind")
    private String quotaKind;

    @Column(name = "agreement_id", nullable = false, updatable = false)
    private Integer agreementId;

    /** Debtor login. */
    @Column(name = "user_id", nullable = false, updatable = false)
    private Integer userId;

    /** Wallet that received the funds. For goods on credit: the legal supplier. */
    @Column(name = "disbursement_wallet_id", nullable = false, updatable = false)
    private Integer disbursementWalletId;

    @Column(nullable = false, precision = 18, scale = 2, updatable = false)
    private BigDecimal amount;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
