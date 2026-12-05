package com.mightyfin.WalletService.Security.Idempotency;

import java.time.Instant;
import java.util.Map;

import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import lombok.Data;

@Entity 
@Data 
public class IdempotencyRecord {

    static final String IN_PROGRESS = "in_progress";
    static final String COMPLETED = "completed";

    @Id 
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "caller_id", nullable = false, length = 255, updatable = false)
    private String ownerPublicUuid;

    @Column(name = "`key`", nullable = false, length = 255, updatable = false)
    private String idempotencyKey;

    @Column(name = "operation", nullable = false, length = 128, updatable = false)
    private String operation;

    @Column(name = "request_hash", nullable = false, length = 255, updatable = false)
    private String requestFingerprint;

    /** in_progress or completed (database enum idempotency_status). */
    @Column(nullable = false)
    @ColumnTransformer(read = "status::text", write = "?::idempotency_status")
    private String status;

    /** {"resourceRef": "..."}: what to load when the same request is repeated. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> response;

    @Column(name = "response_status")
    private Integer responseStatus;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    protected IdempotencyRecord() {
    }

    IdempotencyRecord(String ownerPublicUuid, String idempotencyKey, String operation,
                      String requestFingerprint, Instant createdAt, Instant expiresAt) {
        this.ownerPublicUuid = ownerPublicUuid;
        this.idempotencyKey = idempotencyKey;
        this.operation = operation;
        this.requestFingerprint = requestFingerprint;
        this.status = IN_PROGRESS;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    String getOperation() {
        return operation;
    }

    String getRequestFingerprint() {
        return requestFingerprint;
    }

    boolean isInProgress() {
        return IN_PROGRESS.equals(status);
    }

    String getResourceRef() {
        return response == null ? null : (String) response.get("resourceRef");
    }

    void complete(String resourceRef, Instant now) {
        this.response = Map.of("resourceRef", resourceRef);
        this.responseStatus = 200;
        this.status = COMPLETED;
        this.completedAt = now;
    }

    Instant getExpiresAt() {
        return expiresAt;
    }
}
