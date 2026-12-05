package com.mightyfin.WalletService.entity;

import java.math.BigDecimal;
import java.time.Instant;

import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.CreationTimestamp;

import com.mightyfin.WalletService.entity.Enum.QuotaKind;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Entity 
@NoArgsConstructor 
@AllArgsConstructor
@Data 
@Builder 
public class WalletDisbursementQuotaAdjustment {

    public static final String INCREASE = "increase";
    public static final String DECREASE = "decrease";

    @Id 
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "wallet_id", nullable = false, updatable = false)
    private Integer walletId;

    @Column(name = "quota_kind", nullable = false, updatable = false)
    @ColumnTransformer(read = "quota_kind::text", write = "?::wallet_quota_kind")
    private String quotaKind;

    /** increase or decrease (database enum wallet_quota_adjustment_effect). */
    @Column(nullable = false, updatable = false)
    @ColumnTransformer(read = "effect::text", write = "?::wallet_quota_adjustment_effect")
    private String effect;

    @Column(nullable = false, precision = 18, scale = 2, updatable = false)
    private BigDecimal amount;

    @Column(updatable = false)
    private String reason;

    @Column(name = "performed_by_user_id", nullable = false, updatable = false)
    private Integer performedByUserId;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Builds the row for a change of the remaining amount from {@code before} to {@code after}. Null when nothing changed. */
    public static WalletDisbursementQuotaAdjustment forChange(Integer walletId, QuotaKind kind, BigDecimal before,
                                                              BigDecimal after, String reason, Integer performedBy) {
        int cmp = after.compareTo(before);
        if (cmp == 0) {
            return null;
        }
        return WalletDisbursementQuotaAdjustment.builder()
                .walletId(walletId)
                .quotaKind(kind.name().toLowerCase(java.util.Locale.ROOT))
                .effect(cmp > 0 ? INCREASE : DECREASE)
                .amount(after.subtract(before).abs())
                .reason(reason)
                .performedByUserId(performedBy)
                .build();
    }
}
