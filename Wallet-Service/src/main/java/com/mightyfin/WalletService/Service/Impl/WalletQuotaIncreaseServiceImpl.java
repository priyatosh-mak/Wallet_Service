package com.mightyfin.WalletService.Service.Impl;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.apache.kafka.common.errors.ResourceNotFoundException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mightyfin.WalletService.Config.QuotaIncreaseProperties;
import com.mightyfin.WalletService.Dto.request.ApproveQuotaIncreaseRequest;
import com.mightyfin.WalletService.Dto.request.RejectLimitIncreaseRequest;
import com.mightyfin.WalletService.Dto.request.SubmitQuotaIncreaseRequest;
import com.mightyfin.WalletService.Dto.request.SubmitQuuotaIncreaseRequest;
import com.mightyfin.WalletService.Dto.response.PageResponse;
import com.mightyfin.WalletService.Dto.response.QuotaIncreaseResponse;
import com.mightyfin.WalletService.Exception.BusinessRuleException;
import com.mightyfin.WalletService.Repo.WalletDisbursementQuotaAdjustmentRepo;
import com.mightyfin.WalletService.Repo.WalletLimitAdjustmentRepo;
import com.mightyfin.WalletService.Repo.WalletOwnerView;
import com.mightyfin.WalletService.Repo.WalletQuotaIncreaseRequestRepo;
import com.mightyfin.WalletService.Repo.WalletRepo;
import com.mightyfin.WalletService.Security.WalletAccessGuard;
import com.mightyfin.WalletService.Security.WalletRole;
import com.mightyfin.WalletService.Security.WalletScope;
import com.mightyfin.WalletService.Security.exception.WalletSecurityAudit;
import com.mightyfin.WalletService.Security.exception.WalletSecurityException;
import com.mightyfin.WalletService.Service.WalletQuotaIncreaseService;
import com.mightyfin.WalletService.Service.rule.MoneyAmounts;
import com.mightyfin.WalletService.entity.Wallet;
import com.mightyfin.WalletService.entity.WalletDisbursementQuotaAdjustment;
import com.mightyfin.WalletService.entity.WalletLimitAdjustment;
import com.mightyfin.WalletService.entity.WalletQuotaIncreaseRequest;
import com.mightyfin.WalletService.entity.Enum.LimitIncreaseStatus;
import com.mightyfin.WalletService.entity.Enum.QuotaKind;
import com.mightyfin.WalletService.event.WalletEventRecorder;
import com.mightyfinance.auth.starter.security.AuthPrincipal;

import lombok.RequiredArgsConstructor;

@Service 
@RequiredArgsConstructor 
public class WalletQuotaIncreaseServiceImpl implements WalletQuotaIncreaseService {

    private static final Set<String> REQUESTER_ROLES =
            Set.of(WalletRole.INDIVIDUAL, WalletRole.BUSINESS_ADMIN, WalletRole.EMBEDDED_ADMIN);

    static final int DEFAULT_PAGE_SIZE = 20;
    static final int MAX_PAGE_SIZE = 50;

    private final WalletRepo walletRepository;
    private final WalletQuotaIncreaseRequestRepo requestRepository;
    private final WalletLimitAdjustmentRepo adjustmentRepository;
    private final WalletDisbursementQuotaAdjustmentRepo quotaAdjustmentRepository;
    private final WalletAccessGuard guard;
    private final WalletEventRecorder events;
    private final WalletSecurityAudit audit;
    private final QuotaIncreaseProperties properties;
    private final Clock clock;

    // ------------------------------------------------------------------------------------------------ requester

    @Override
    @Transactional
    public QuotaIncreaseResponse submit(Integer walletId, QuotaKind kind, SubmitQuuotaIncreaseRequest request,
                                        AuthPrincipal caller) {
        requireRequester(caller);
        Wallet wallet = authorizeThenLock(walletId, caller);
        Instant now = Instant.now(clock);

        if (!wallet.isActive()) {
            throw new BusinessRuleException("WALLET_NOT_ACTIVE", "Wallet is not active.");
        }
        requireQuotaUsable(wallet, kind);

        BigDecimal requested = MoneyAmounts.requireValid(request.getRequestedIncrease());
        MoneyAmounts.requireFitsCurrency(requested, wallet.getCurrency());
        requireWithinCeiling(wallet.getQuotaRemaining(kind).add(requested));
        String reason = cleanReason(request.getReason());

        Optional<WalletQuotaIncreaseRequest> open = requestRepository.findPending(walletId, kind);
        if (open.isPresent()) {
            WalletQuotaIncreaseRequest existing = open.get();
            if (existing.isExpired(now)) {
                existing.expire(now);
                requestRepository.saveAndFlush(existing);   // flushed so the new row never meets the old one in the unique index
                events.quotaIncreaseExpired(existing);
            } else if (Objects.equals(existing.getRequestedByUserId(), caller.userId())
                    && existing.getRequestedIncrease().compareTo(requested) == 0) {
                return QuotaIncreaseResponse.from(existing);
            } else {
                throw new BusinessRuleException("QUOTA_REQUEST_ALREADY_PENDING",
                        "A request for this quota is already waiting for a decision. "
                                + "Cancel it first if you want to ask for a different amount.");
            }
        }
        requireCooldownOver(walletId, kind, now);

        WalletQuotaIncreaseRequest saved = requestRepository.save(WalletQuotaIncreaseRequest.submit(
                wallet, kind, caller.userId(), caller.role(), wallet.getQuotaRemaining(kind), requested, reason,
                now.plus(Duration.ofDays(properties.getExpiryDays()))));
        events.quotaIncreaseSubmitted(saved);
        audit.adminOperation(caller, "QUOTA_INCREASE_SUBMIT", String.valueOf(saved.getId()));
        return QuotaIncreaseResponse.from(saved);
    }

    @Override
    @Transactional
    public QuotaIncreaseResponse cancel(Integer requestId, AuthPrincipal caller) {
        requireRequester(caller);
        Integer walletId = requestRepository.findWalletIdById(requestId).orElseThrow(WalletSecurityException.WalletNotFound::new);
        authorizeThenLock(walletId, caller);
        WalletQuotaIncreaseRequest request = requestRepository.findByIdForUpdate(requestId)
                .orElseThrow(WalletSecurityException.WalletNotFound::new);

        if (request.getStatus() == LimitIncreaseStatus.CANCELLED) {
            return QuotaIncreaseResponse.from(request);
        }
        requirePending(request, "cancel");
        request.cancel(caller.userId(), Instant.now(clock));
        requestRepository.save(request);
        events.quotaIncreaseCancelled(request);
        audit.adminOperation(caller, "QUOTA_INCREASE_CANCEL", String.valueOf(requestId));
        return QuotaIncreaseResponse.from(request);
    }

    // ------------------------------------------------------------------------------------------------ administrator

    @Override
    @Transactional
    public QuotaIncreaseResponse approve(Integer requestId, ApproveQuotaIncreaseRequest body, AuthPrincipal caller) {
        guard.requireSuperAdmin(caller);
        Wallet wallet = lockWalletOf(requestId);
        WalletQuotaIncreaseRequest request = lockRequest(requestId);
        Instant now = Instant.now(clock);

        if (request.getStatus() == LimitIncreaseStatus.APPROVED) {
            return QuotaIncreaseResponse.from(request);
        }
        requirePending(request, "approve");

        if (Objects.equals(caller.userId(), request.getRequestedByUserId())) {
            throw new BusinessRuleException("SELF_APPROVAL_NOT_ALLOWED", "You cannot approve your own request.");
        }
        if (request.isExpired(now)) {
            throw new BusinessRuleException("REQUEST_EXPIRED", "This request has expired. Ask the requester to submit a new one.");
        }
        if (!wallet.isActive()) {
            throw new BusinessRuleException("WALLET_NOT_ACTIVE",
                    "Wallet is not active. Reactivate it before approving, or reject the request.");
        }
        QuotaKind kind = request.getQuotaKind();
        requireQuotaUsable(wallet, kind);   // the gate or the type may have been switched off since the request was made

        BigDecimal approved = body == null || body.getApprovedIncrease() == null
                ? request.getRequestedIncrease()
                : MoneyAmounts.requireValid(body.getApprovedIncrease());
        MoneyAmounts.requireFitsCurrency(approved, wallet.getCurrency());
        if (approved.compareTo(request.getRequestedIncrease()) > 0) {
            throw new BusinessRuleException("APPROVED_ABOVE_REQUESTED", "You cannot approve more than was requested.");
        }
        BigDecimal before = wallet.getQuotaRemaining(kind);
        requireWithinCeiling(before.add(approved));

        wallet.increaseQuota(kind, approved);
        walletRepository.save(wallet);
        adjustmentRepository.save(WalletLimitAdjustment.builder()
                .walletId(wallet.getId())
                .limitKind(kind == QuotaKind.SUPPLY ? WalletLimitAdjustment.KIND_SUPPLY : WalletLimitAdjustment.KIND_ORIGINATION)
                .oldLimit(before)
                .newLimit(wallet.getQuotaRemaining(kind))
                .oldEnabled(true)
                .newEnabled(true)
                .reason("Approved quota increase request " + requestId)
                .adjustedBy(caller.userId())
                .createdAt(now)
                .build());

        quotaAdjustmentRepository.save(WalletDisbursementQuotaAdjustment.forChange(wallet.getId(), kind, before,
                wallet.getQuotaRemaining(kind), "Approved quota increase request " + requestId, caller.userId()));

        request.approve(approved, caller.userId(), blankToNull(body == null ? null : body.getNote()), now);
        requestRepository.save(request);

        events.quotaChanged(wallet, kind, before, true, caller);
        events.quotaIncreaseApproved(request);
        audit.adminOperation(caller, "QUOTA_INCREASE_APPROVE", String.valueOf(requestId));
        return QuotaIncreaseResponse.from(request);
    }

    @Override
    @Transactional
    public QuotaIncreaseResponse reject(Integer requestId, RejectLimitIncreaseRequest body, AuthPrincipal caller) {
        guard.requireSuperAdmin(caller);
        String note = body == null ? null : blankToNull(body.getNote());
        if (note == null || note.length() < 5) {
            throw new BusinessRuleException("DECISION_NOTE_REQUIRED", "A rejection needs a note of at least 5 characters.");
        }
        lockWalletOf(requestId);
        WalletQuotaIncreaseRequest request = lockRequest(requestId);

        if (request.getStatus() == LimitIncreaseStatus.REJECTED) {
            return QuotaIncreaseResponse.from(request);
        }
        requirePending(request, "reject");
        request.reject(caller.userId(), note, Instant.now(clock));
        requestRepository.save(request);
        events.quotaIncreaseRejected(request);
        audit.adminOperation(caller, "QUOTA_INCREASE_REJECT", String.valueOf(requestId));
        return QuotaIncreaseResponse.from(request);
    }

    // ------------------------------------------------------------------------------------------------ reads

    @Override
    @Transactional (readOnly = true)
    public QuotaIncreaseResponse get(Integer requestId, AuthPrincipal caller) {
        WalletQuotaIncreaseRequest request = requestRepository.findById(requestId)
                .orElseThrow(WalletSecurityException.WalletNotFound::new);
        guard.assertCanAccess(caller, WalletScope.of(request.getWallet()));
        return QuotaIncreaseResponse.from(request);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<QuotaIncreaseResponse> listForWallet(Integer walletId, int page, int size, AuthPrincipal caller) {
        WalletOwnerView owner = walletRepository.findOwnerById(walletId).orElseThrow(WalletSecurityException.WalletNotFound::new);
        guard.assertCanAccess(caller, scopeOf(owner));
        Page<WalletQuotaIncreaseRequest> result = requestRepository.findForWallet(walletId, pageOf(page, size));
        return PageResponse.of(result, QuotaIncreaseResponse::from);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<QuotaIncreaseResponse> listAll(LimitIncreaseStatus status, int page, int size, AuthPrincipal caller) {
        guard.requireSuperAdmin(caller);
        Pageable pageable = pageOf(page, size);
        Page<WalletQuotaIncreaseRequest> result = status == LimitIncreaseStatus.PENDING
                ? requestRepository.findByStatusOldestFirst(status, pageable)
                : status != null
                    ? requestRepository.findAllNewestFirstByStatus(status, pageable)
                    : requestRepository.findAllNewestFirst(pageable);
        return PageResponse.of(result, QuotaIncreaseResponse::from);
    }

    // ------------------------------------------------------------------------------------------------ expiry

    @Override
    @Transactional
    public boolean expire(Integer requestId) {
        Optional<Integer> walletId = requestRepository.findWalletIdById(requestId);
        if (walletId.isEmpty()) {
            return false;
        }
        walletRepository.findByIdForUpdate(walletId.get());
        Optional<WalletQuotaIncreaseRequest> locked = requestRepository.findByIdForUpdate(requestId);
        Instant now = Instant.now(clock);
        if (locked.isEmpty() || !locked.get().isExpired(now)) {
            return false;
        }
        WalletQuotaIncreaseRequest request = locked.get();
        request.expire(now);
        requestRepository.save(request);
        events.quotaIncreaseExpired(request);
        // audit.systemOperation("QUOTA_INCREASE_EXPIRE", String.valueOf(requestId), "no_decision_in_time");
        return true;
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private void requireRequester(AuthPrincipal caller) {
        if (!REQUESTER_ROLES.contains(caller.role()) || caller.userId() == null) {
            guard.requireNotPlatformAdmin(caller);
            audit.accessDenied(caller, "quota_request_role_not_allowed");
            throw new WalletSecurityException.Forbidden();
        }
    }

    private Wallet authorizeThenLock(Integer walletId, AuthPrincipal caller) {
        WalletOwnerView owner = walletRepository.findOwnerById(walletId).orElseThrow(WalletSecurityException.WalletNotFound::new);
        guard.assertCanAccess(caller, scopeOf(owner));
        return walletRepository.findByIdForUpdate(walletId).orElseThrow(WalletSecurityException.WalletNotFound::new);
    }

    private Wallet lockWalletOf(Integer requestId) {
        Integer walletId = requestRepository.findWalletIdById(requestId)
                .orElseThrow(() -> new ResourceNotFoundException("Quota request not found"));
        return walletRepository.findByIdForUpdate(walletId).orElseThrow(() -> new ResourceNotFoundException("Wallet not found"));
    }

    private WalletQuotaIncreaseRequest lockRequest(Integer requestId) {
        Supplier<RuntimeException> notFound = () -> new ResourceNotFoundException("Quota request not found");
        return requestRepository.findByIdForUpdate(requestId).orElseThrow(notFound);
    }

    /** The gate is on and the wallet type still allows it. Asking to grow a quota that cannot be used is pointless. */
    private static void requireQuotaUsable(Wallet wallet, QuotaKind kind) {
        if (!wallet.canUseQuota(kind)) {
            throw new BusinessRuleException("QUOTA_NOT_ENABLED",
                    kind.name().toLowerCase() + " quota is not enabled for this wallet. Contact support.");
        }
    }

    private static WalletScope scopeOf(WalletOwnerView owner) {
        return new WalletScope(owner.getUserId(), owner.getBusinessPublicUuid(), null);
    }

    private static void requirePending(WalletQuotaIncreaseRequest request, String action) {
        if (!request.isPending()) {
            throw new BusinessRuleException("INVALID_REQUEST_STATE",
                    "Cannot " + action + " a request that is " + request.getStatus() + ".");
        }
    }

    private void requireWithinCeiling(BigDecimal resultingRemaining) {
        BigDecimal ceiling = properties.getMaxQuotaRemaining();
        if (ceiling != null && resultingRemaining.compareTo(ceiling) > 0) {
            throw new BusinessRuleException("QUOTA_ABOVE_MAXIMUM", "That would put the quota above the maximum this service allows.");
        }
    }

    private void requireCooldownOver(Integer walletId, QuotaKind kind, Instant now) {
        List<WalletQuotaIncreaseRequest> latest = requestRepository.findDecided(walletId, kind,
                List.of(LimitIncreaseStatus.APPROVED, LimitIncreaseStatus.REJECTED), PageRequest.of(0, 1));
        if (latest.isEmpty()) {
            return;
        }
        WalletQuotaIncreaseRequest last = latest.get(0);
        int hours = last.getStatus() == LimitIncreaseStatus.REJECTED
                ? properties.getCooldownAfterRejectionHours() : properties.getCooldownAfterApprovalHours();
        Instant retryAt = last.getDecidedAt().plus(Duration.ofHours(hours));
        if (retryAt.isAfter(now)) {
            throw new BusinessRuleException("QUOTA_REQUEST_COOLDOWN", "You can ask again after " + retryAt + ".");
        }
    }

    private static String cleanReason(String reason) {
        String cleaned = reason == null ? "" : reason.trim();
        if (cleaned.length() < 10 || cleaned.length() > 500) {
            throw new BusinessRuleException("INVALID_REASON", "Reason must be between 10 and 500 characters.");
        }
        return cleaned;
    }

    private static String blankToNull(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Pageable pageOf(int page, int size) {
        int safeSize = size < 1 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        return PageRequest.of(Math.max(page, 0), safeSize);
    }

}
