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
public class WalletDisbursementQuotaRestoration {

    public static final String PRINCIPAL_REPAID = "principal_repaid";
    public static final String CANCELLED = "cancelled";

    @Id 
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "wallet_id", nullable = false, updatable = false)
    private Integer walletId;

    @Column(name = "quota_kind", nullable = false, updatable = false)
    @ColumnTransformer(read = "quota_kind::text", write = "?::wallet_quota_kind")
    private String quotaKind;

    @Column(name = "agreement_id", nullable = false, updatable = false)
    private Integer agreementId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Integer userId;

    @Column(nullable = false, precision = 18, scale = 2, updatable = false)
    private BigDecimal amount;

    /** principal_repaid or cancelled (database enum wallet_disbursement_quota_restoration_reason). */
    @Column(nullable = false, updatable = false)
    @ColumnTransformer(read = "reason::text", write = "?::wallet_disbursement_quota_restoration_reason")
    private String reason;

    @Column(name = "repayment_reference", nullable = false, length = 80, updatable = false)
    private String repaymentReference;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
