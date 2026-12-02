package com.mightyfin.WalletService.Security.Pin;

import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.util.StringUtils;

import com.mightyfin.WalletService.Security.WalletRole;
import com.mightyfin.WalletService.Security.exception.WalletSecurityAudit;
import com.mightyfin.WalletService.Security.exception.WalletSecurityException;
import com.mightyfinance.auth.grpc.AuthServiceGrpc;
import com.mightyfinance.auth.grpc.VerifyTransactionPinRequest;
import com.mightyfinance.auth.grpc.VerifyTransactionPinResponse;
import com.mightyfinance.auth.starter.security.AuthPrincipal;

import io.grpc.ChannelCredentials;
import io.grpc.Grpc;
import io.grpc.InsecureChannelCredentials;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.TlsChannelCredentials;
import io.grpc.stub.MetadataUtils;
import jakarta.annotation.PreDestroy;

public class GrpcTransactionPinGate implements TransactionPinGate {

   private static final Logger log = LoggerFactory.getLogger(GrpcTransactionPinGate.class);
    private static final Metadata.Key<String> CORRELATION_ID_KEY =
            Metadata.Key.of("x-correlation-id", Metadata.ASCII_STRING_MARSHALLER);

    private final ManagedChannel channel;
    private final long deadlineMs;
    private final WalletSecurityAudit audit;

    public GrpcTransactionPinGate(WalletAuthGrpcProperties properties,
                                  ObjectProvider<SslBundles> sslBundles,
                                  Environment environment,
                                  WalletSecurityAudit audit) {
        this.audit = audit;
        this.deadlineMs = properties.deadlineMs();
        ChannelCredentials credentials = credentials(properties, sslBundles.getIfAvailable(), environment);
        this.channel = Grpc.newChannelBuilderForAddress(properties.host(), properties.port(), credentials).build();
    }

    @Override
    public void verify(AuthPrincipal caller, String transactionPin) {
        if (!StringUtils.hasText(transactionPin)) {
            throw new WalletSecurityException.PinRequired();
        }
        Integer userId = caller.userId();
        if (userId == null) {
            log.error("Cannot verify transaction PIN: principal has no internal user id");
            audit.pinResult(caller, "ERROR");
            throw new WalletSecurityException.PinUnavailable();
        }

        VerifyTransactionPinRequest request = VerifyTransactionPinRequest.newBuilder()
                .setUserId(userId)
                .setBusinessPublicUuid(businessContext(caller))
                .setPin(transactionPin)
                .build();

        VerifyTransactionPinResponse response;
        try {
            response = stub().verifyTransactionPin(request);
        } catch (StatusRuntimeException e) {
            Status.Code code = e.getStatus().getCode();
            log.warn("VerifyTransactionPin failed with gRPC status {}", code);
            audit.pinResult(caller, "ERROR");
            throw new WalletSecurityException.PinUnavailable();
        }

        if (response.getLocked()) {
            audit.pinResult(caller, "LOCKED");
            throw new WalletSecurityException.PinLocked();
        }
        if (!response.getMatched()) {
            audit.pinResult(caller, "MISMATCH");
            throw new WalletSecurityException.PinInvalid(Math.max(0, response.getAttemptsRemaining()));
        }
        audit.pinResult(caller, "MATCHED");
    }

    /**
     * Auth keeps the transaction PIN of business_admin / embedded_admin on the business access row,
     * so those roles must send the active business. Everyone else sends an empty string.
     */
    private static String businessContext(AuthPrincipal caller) {
        if (!WalletRole.ORGANISATION_ROLES.contains(caller.role())) {
            return "";
        }
        if (caller.activeBusinessPublicUuid() == null) {
            throw new WalletSecurityException.BusinessContextRequired();
        }
        return caller.activeBusinessPublicUuid().toString();
    }

    private AuthServiceGrpc.AuthServiceBlockingStub stub() {
        AuthServiceGrpc.AuthServiceBlockingStub stub = AuthServiceGrpc.newBlockingStub(channel)
                .withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS);
        String correlationId = MDC.get("correlationId");
        if (StringUtils.hasText(correlationId)) {
            Metadata metadata = new Metadata();
            metadata.put(CORRELATION_ID_KEY, correlationId);
            stub = stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata));
        }
        return stub;
    }

    private static ChannelCredentials credentials(WalletAuthGrpcProperties properties,
                                                  SslBundles sslBundles,
                                                  org.springframework.core.env.Environment environment) {
        if (StringUtils.hasText(properties.sslBundle())) {
            if (sslBundles == null) {
                throw new IllegalStateException("wallet.auth-grpc.ssl-bundle is set but no SslBundles bean exists");
            }
            SslBundle bundle = sslBundles.getBundle(properties.sslBundle());
            log.info("Auth gRPC channel for transaction PIN uses mTLS (ssl bundle '{}')", properties.sslBundle());
            return TlsChannelCredentials.newBuilder()
                    .keyManager(bundle.getManagers().getKeyManagerFactory().getKeyManagers())
                    .trustManager(bundle.getManagers().getTrustManagerFactory().getTrustManagers())
                    .build();
        }
        if (properties.allowPlaintext()) {
            if (environment.acceptsProfiles(Profiles.of("prod", "production"))) {
                throw new IllegalStateException(
                        "wallet.auth-grpc.allow-plaintext must not be enabled in the prod profile");
            }
            log.warn("Auth gRPC channel for transaction PIN is PLAINTEXT. Local development only.");
            return InsecureChannelCredentials.create();
        }
        throw new IllegalStateException("No transport security configured for the auth gRPC channel. "
                + "Set wallet.auth-grpc.ssl-bundle (mTLS), or wallet.auth-grpc.allow-plaintext=true for local use.");
    }

    @PreDestroy
    void shutdown() {
        channel.shutdown();
        try {
            if (!channel.awaitTermination(5, TimeUnit.SECONDS)) {
                channel.shutdownNow();
            }
        } catch (InterruptedException e) {
            channel.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

}
