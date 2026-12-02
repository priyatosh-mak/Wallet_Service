package com.mightyfin.WalletService.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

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
import jakarta.persistence.PrePersist;
import lombok.Builder;
import lombok.Data;

@Data 
@Builder 
@Entity 
public class WalletTransaction {

    public static final String PENDING = "PENDING";
    public static final String COMPLETED = "COMPLETED";
    public static final String FAILED = "FAILED";

    @Id 
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "wallet_id", nullable = false, updatable = false)
    private Wallet wallet;

    /** The acting login. Null when the platform posts the movement (the subject is the wallet). */
    @Column(name = "user_id", updatable = false)
    private Integer userId;

    /** External / idempotent statement id. Generated when not given. */
    @Column(name = "txn_id", nullable = false, length = 255, updatable = false)
    private String txnId;

    @Column(nullable = false, updatable = false)
    @ColumnTransformer(read = "upper(direction::text)", write = "lower(?)::wallet_transaction_direction")
    private String direction; // DEBIT or CREDIT

    @Column(name = "txn_at", nullable = false, updatable = false)
    private Instant txnAt;

    @Column(length = 255, updatable = false)
    private String type;

    @Column(nullable = false, precision = 18, scale = 2, updatable = false)
    private BigDecimal amount;

    @Column(nullable = false, precision = 18, scale = 2, updatable = false)
    private BigDecimal fee;

    /** amount + fee. */
    @Column(nullable = false, precision = 18, scale = 2, updatable = false)
    private BigDecimal total;

    @Column(nullable = false)
    @ColumnTransformer(read = "upper(status::text)", write = "lower(?)::wallet_transaction_status")
    private String status; // PENDING, COMPLETED, FAILED

    @Column(length = 255, updatable = false)
    private String method;

    @Column(name = "counterparty_kind", nullable = false, updatable = false)
    @ColumnTransformer(read = "counterparty_kind::text", write = "?::wallet_counterparty_kind")
    private String counterpartyKind; // wallet, payment, loan, internal

    @Column(name = "counterparty_wallet_id", updatable = false)
    private Integer counterpartyWalletId;

    /** Logical FK to the payment service, for counterparty kind {@code payment}. */
    @Column(name = "payment_id", updatable = false)
    private Integer paymentId;

    /** Logical FK to the loan service, for counterparty kind {@code loan}. */
    @Column(name = "agreement_id", updatable = false)
    private Integer agreementId;

    @Column(name = "partner_id", updatable = false)
    private Integer partnerId;

    @Column(name = "reverses_txn_id", updatable = false)
    private Integer reversesTxnId;

    /** cash_in / cash_out / p2p count toward the general limit. Null does not count. */
    @Column(name = "general_transaction_kind", updatable = false)
    @ColumnTransformer(read = "general_transaction_kind::text", write = "?::wallet_general_transaction_kind")
    private String generalTransactionKind;

    @Column(updatable = false)
    private String notes;

    /** Why this debit or credit exists. Required. */
    @Column(nullable = false, updatable = false)
    private String purpose;

    /** Who and which key created this transaction. Permanent (unlike wallet_idempotency_keys), so a key can never move money twice. */
    @Column(name = "idempotency_owner", length = 36, updatable = false)
    private String idempotencyOwner;

    @Column(name = "idempotency_key", length = 80, updatable = false)
    private String idempotencyKey;

    /** The payment provider's reference for a cash-in. Unique per kind: one provider payment is credited once. */
    @Column(name = "external_reference", length = 80, updatable = false)
    private String externalReference;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Fills what callers should not have to think about. A missing purpose is a programming error and is refused. */
    @PrePersist
    void applyDefaults() {
        if (txnId == null) {
            txnId = UUID.randomUUID().toString();
        }
        if (txnAt == null) {
            txnAt = Instant.now();
        }
        if (fee == null) {
            fee = BigDecimal.ZERO;
        }
        if (total == null && amount != null) {
            total = amount.add(fee);
        }
        if (counterpartyKind == null) {
            counterpartyKind = counterpartyWalletId != null ? "wallet"
                    : paymentId != null ? "payment"
                    : agreementId != null ? "loan" : "internal";
        }
        if (purpose == null || purpose.isBlank()) {
            throw new IllegalStateException("A wallet transaction needs a purpose.");
        }
    }

    public boolean isPending() {
        return PENDING.equals(status);
    }

    public void complete() {
        this.status = COMPLETED;
    }

    public void fail() {
        this.status = FAILED;
    }
}
