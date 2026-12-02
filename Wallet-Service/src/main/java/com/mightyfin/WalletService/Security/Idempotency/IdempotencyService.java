package com.mightyfin.WalletService.Security.Idempotency;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;

import com.mightyfin.WalletService.Security.WalletSecurityPropperties;
import com.mightyfin.WalletService.Security.exception.WalletSecurityAudit;
import com.mightyfin.WalletService.Security.exception.WalletSecurityException;

import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor 
public class IdempotencyService {


    private static final Pattern VALID_KEY = Pattern.compile("^[A-Za-z0-9_-]{16,80}$");

    private final IdempotencyRepo repository;
    private final WalletSecurityPropperties properties;
    private final WalletSecurityAudit audit;

    // IdempotencyService(IdempotencyRepo repository, WalletSecurityPropperties properties,
    //                    WalletSecurityAudit audit) {
    //     this.repository = repository;
    //     this.properties = properties;
    //     this.audit = audit;
    // }

    /** Result of the money operation plus the reference used to replay it. */
    public record Stored<T>(T value, String resourceRef) {
    }

    /**
     * Runs {@code action} at most once per (owner, key).
     *
     * @param ownerPublicUuid    the caller's user public UUID
     * @param key                value of the Idempotency-Key header
     * @param operation          e.g. "TRANSFER", "CASH_OUT" (max 40 chars)
     * @param requestFingerprint from {@link #fingerprint(String...)} over wallet, amount, currency, counterparty
     * @param action             the money operation, run inside this transaction
     * @param replayLoader       loads the earlier result from its reference
     */
    @Transactional 
    public <T> T execute(UUID ownerPublicUuid, String key, String operation, String requestFingerprint,
                         Supplier<Stored<T>> action, Function<String, T> replayLoader) {
        requireValidKey(key);
        String owner = ownerPublicUuid.toString();
        Instant now = Instant.now();

        Optional<IdempotencyRecord> existing = repository.findForUpdate(owner, key);
        if (existing.isPresent()) {
            IdempotencyRecord record = existing.get();
            if (record.getExpiresAt().isAfter(now)) {
                return replay(ownerPublicUuid, record, operation, requestFingerprint, replayLoader);
            }
            repository.delete(record);
            repository.flush();
        }

        IdempotencyRecord record = new IdempotencyRecord(owner, key, operation, requestFingerprint, now,
                now.plus(Duration.ofHours(properties.idempotency().retentionHours())));
        try {
            repository.saveAndFlush(record);
        } catch (DataIntegrityViolationException e) {
            throw new WalletSecurityException.RequestInProgress();
        }

        Stored<T> stored = action.get();
        record.complete(stored.resourceRef(), Instant.now());
        return stored.value();
    }

    private <T> T replay(UUID owner, IdempotencyRecord record, String operation, String fingerprint,
                         Function<String, T> loader) {
        if (!record.getOperation().equals(operation) || !record.getRequestFingerprint().equals(fingerprint)) {
            throw new WalletSecurityException.IdempotencyKeyReused();
        }
        if (record.isInProgress()) {
            throw new WalletSecurityException.RequestInProgress();
        }
        audit.idempotentReplay(owner, operation);
        return loader.apply(record.getResourceRef());
    }

    /** Validates the header value: required, 16-80 chars of letters, digits, '-' and '_'. */
    public static String requireValidKey(String key) {
        if (key == null || key.isBlank()) {
            throw new WalletSecurityException.IdempotencyKeyRequired();
        }
        if (!VALID_KEY.matcher(key).matches()) {
            throw new WalletSecurityException.IdempotencyKeyInvalid();
        }
        return key;
    }

    /** SHA-256 over the request parts, so the same key with a different payload is detected. */
    public static String fingerprint(String... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(String.join("\u001f", parts).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    /** Hourly clean-up. Needs {@code @EnableScheduling} on the application; otherwise call it from your own job. */
    @Scheduled(cron = "0 15 * * * *")
    @Transactional
    public void purgeExpired() {
        repository.deleteExpired(Instant.now());
    }
}
