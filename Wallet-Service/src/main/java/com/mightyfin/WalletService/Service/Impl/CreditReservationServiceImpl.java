package com.mightyfin.WalletService.Service.Impl;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.apache.kafka.common.errors.ResourceNotFoundException;

import com.mightyfin.WalletService.Config.CreditReservationProperties;
import com.mightyfin.WalletService.Dto.response.CreditReservationResponse;
import com.mightyfin.WalletService.Exception.BusinessRuleException;
import com.mightyfin.WalletService.Exception.DuplicateResourceException;
import com.mightyfin.WalletService.Repo.WalletCreditReservationRepo;
import com.mightyfin.WalletService.Repo.WalletDisbursementQuotaConsumptionRepo;
import com.mightyfin.WalletService.Repo.WalletDisbursementQuotaRestorationRepo;
import com.mightyfin.WalletService.Repo.WalletQuotsRestorationRepo;
import com.mightyfin.WalletService.Repo.WalletRepo;
import com.mightyfin.WalletService.Service.CreditReservationService;
import com.mightyfin.WalletService.Service.ReserveCreditCommand;
import com.mightyfin.WalletService.Service.rule.MoneyAmounts;
import com.mightyfin.WalletService.entity.Wallet;
import com.mightyfin.WalletService.entity.WalletCreditReservation;
import com.mightyfin.WalletService.entity.WalletDisbursementQuotaConsumption;
import com.mightyfin.WalletService.entity.WalletDisbursementQuotaRestoration;
import com.mightyfin.WalletService.entity.WalletQuotaRestoration;
import com.mightyfin.WalletService.entity.Enum.CreditReservationStatus;
import com.mightyfin.WalletService.entity.Enum.QuotaKind;
import com.mightyfin.WalletService.event.WalletEventRecorder;

import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor 
public class CreditReservationServiceImpl implements CreditReservationService{

    private static final Set<CreditReservationStatus> LIVE =
            EnumSet.of(CreditReservationStatus.RESERVED, CreditReservationStatus.CONSUMED);
    private static final int MAX_NOTE = 200;
    private static final Pattern REFERENCE = Pattern.compile("[A-Za-z0-9._:/-]{1,80}");

    private final WalletRepo walletRepository;
    private final WalletCreditReservationRepo reservationRepository;
    private final WalletDisbursementQuotaRestorationRepo restorationRepository;
    private final WalletDisbursementQuotaConsumptionRepo consumptionRepository;
    private final WalletEventRecorder events;
    private final CreditReservationProperties properties;
    private final Clock clock;

    // ------------------------------------------------------------------ reserve (steps 1-2)

    @Override
    @Transactional
    public CreditReservationResponse reserve(ReserveCreditCommand command) {
        Integer agreementId = requireAgreementId(command.agreementId());
        Integer debtorUserId = command.debtorUserId();
        if (debtorUserId == null || debtorUserId <= 0) {
            throw new BusinessRuleException("INVALID_RESERVATION", "debtorUserId is required.");
        }
        BigDecimal amount = MoneyAmounts.requireValid(command.amount());
        BigDecimal outstanding = requireOutstanding(command.currentOutstanding());
        Integer borrowerId = command.borrowerWalletId();
        if (borrowerId == null) {
            throw new BusinessRuleException("INVALID_RESERVATION", "borrowerWalletId is required.");
        }
        Integer supplierId = command.supplierWalletId();
        Integer originationId = command.originationWalletId();
        if (borrowerId.equals(supplierId) || borrowerId.equals(originationId)) {
            throw new BusinessRuleException("INVALID_RESERVATION", "A wallet cannot supply or originate its own loan.");
        }

        Map<Integer, Wallet> locked = lockInIdOrder(borrowerId, supplierId, originationId);
        Wallet borrower = locked.get(borrowerId);

        // Checked AFTER the locks: a concurrent retry of the same agreement has committed by now and is seen here.
        var live = reservationRepository.findByAgreementIdAndStatusIn(agreementId, LIVE);
        if (live.isPresent()) {
            return replay(live.get(), borrowerId, supplierId, originationId, amount);
        }

        Instant now = Instant.now(clock);
        requireActive(borrower, "The borrower wallet is not active.");

        // Borrower: pooled credit. Room = limit - what Loan says is outstanding - what is already promised.
        BigDecimal room = borrower.getCreditLimit().subtract(outstanding).subtract(borrower.getCreditReserved());
        if (room.compareTo(amount) < 0) {
            throw new BusinessRuleException("CREDIT_LIMIT_EXCEEDED",
                    "The requested amount is above the borrower's available credit.");
        }

        takeQuota(locked.get(supplierId), QuotaKind.SUPPLY, borrower, amount);
        takeQuota(locked.get(originationId), QuotaKind.ORIGINATION, borrower, amount);
        borrower.reserveCredit(amount);

        WalletCreditReservation saved = reservationRepository.save(WalletCreditReservation.builder()
                .agreementId(agreementId)
                .debtorUserId(debtorUserId)
                .borrowerWalletId(borrowerId)
                .supplierWalletId(supplierId)
                .originationWalletId(originationId)
                .amount(amount)
                .status(CreditReservationStatus.RESERVED)
                .expiresAt(now.plus(Duration.ofHours(properties.ttlHours())))
                .createdAt(now)
                .build());

        events.creditReserved(borrower, saved);
        return toResponse(saved);
    }

    /** Fail closed: the wallet is active, its gate is on AND its type still allows it, same currency, quota left. */
    private static void takeQuota(Wallet wallet, QuotaKind kind, Wallet borrower, BigDecimal amount) {
        if (wallet == null) {
            return;
        }
        String name = kind.name();
        requireActive(wallet, "The " + name.toLowerCase() + " wallet is not active.");
        if (!wallet.canUseQuota(kind)) {
            throw new BusinessRuleException(name + "_NOT_ENABLED",
                    "This wallet is not enabled for " + name.toLowerCase() + " on credit.");
        }
        if (!Objects.equals(wallet.getCurrency().getId(), borrower.getCurrency().getId())) {
            throw new BusinessRuleException("CURRENCY_MISMATCH", "The wallets use different currencies.");
        }
        if (wallet.getQuotaRemaining(kind).compareTo(amount) < 0) {
            throw new BusinessRuleException(name + "_QUOTA_EXHAUSTED",
                    "No " + name.toLowerCase() + " quota left for this amount.");
        }
        wallet.takeQuota(kind, amount);
    }

    // ------------------------------------------------------------------ consume (step 5)

    @Override
    @Transactional
    public CreditReservationResponse consume(Integer agreementId) {
        WalletCreditReservation preview = latest(requireAgreementId(agreementId));
        Map<Integer, Wallet> locked = lockInIdOrder(preview.getBorrowerWalletId(), preview.getSupplierWalletId(),
                preview.getOriginationWalletId());
        WalletCreditReservation r = lockRow(preview);

        if (r.getStatus() == CreditReservationStatus.CONSUMED) {
            return toResponse(r);
        }
        if (!r.isOpen()) {
            throw new BusinessRuleException("RESERVATION_NOT_ACTIVE",
                    "The reservation for this agreement is " + r.getStatus().name().toLowerCase()
                            + ". Reserve again before disbursing.");
        }

        // The quota was taken when the request was reserved and stays taken. What ends here is the borrower reservation:
        // from now on the loan is Loan's outstanding. Loan must count it before the next request reads currentOutstanding.
        Wallet borrower = locked.get(r.getBorrowerWalletId());
        borrower.releaseCreditReservation(r.getAmount());
        r.markConsumed(Instant.now(clock));
        recordConsumptions(r);

        events.creditConsumed(borrower, r);
        return toResponse(r);
    }

    // ------------------------------------------------------------------ release / expire

    @Override
    @Transactional
    public CreditReservationResponse release(Integer agreementId, String reason) {
        WalletCreditReservation preview = latest(requireAgreementId(agreementId));
        Map<Integer, Wallet> locked = lockInIdOrder(preview.getBorrowerWalletId(), preview.getSupplierWalletId(),
                preview.getOriginationWalletId());
        WalletCreditReservation r = lockRow(preview);

        switch (r.getStatus()) {
            case RELEASED, EXPIRED -> {
                return toResponse(r);
            }
            case CONSUMED -> throw new BusinessRuleException("RESERVATION_ALREADY_CONSUMED",
                    "The loan was already disbursed. Cancelling a disbursed loan needs Loan's cancel rules.");
            default -> {
                // RESERVED: give the capacity back
            }
        }
        r.markReleased(Instant.now(clock), note(reason));
        giveBack(r, locked);
        events.creditReleased(locked.get(r.getBorrowerWalletId()), r);
        return toResponse(r);
    }

    @Override
    @Transactional
    public boolean expire(Long reservationId) {
        WalletCreditReservation preview = reservationRepository.findById(reservationId).orElse(null);
        if (preview == null || !preview.isOpen()) {
            return false;
        }
        Map<Integer, Wallet> locked = lockInIdOrder(preview.getBorrowerWalletId(), preview.getSupplierWalletId(),
                preview.getOriginationWalletId());
        WalletCreditReservation r = lockRow(preview);
        Instant now = Instant.now(clock);
        if (!r.isOpen() || r.getExpiresAt().isAfter(now)) {
            return false;      // decided or extended meanwhile
        }
        r.markExpired(now);
        giveBack(r, locked);
        events.creditReleased(locked.get(r.getBorrowerWalletId()), r);
        return true;
    }

    // ------------------------------------------------------------------ restore (principal repaid)

    @Override
    @Transactional
    public CreditReservationResponse restore(Integer agreementId, String repaymentReference, BigDecimal principalRepaid) {
        return restoreWithReason(agreementId, repaymentReference, principalRepaid, WalletDisbursementQuotaRestoration.PRINCIPAL_REPAID);
    }

    @Override
    @Transactional
    public CreditReservationResponse restoreCancelled(Integer agreementId, String reference, BigDecimal leftoverPrincipal) {
        return restoreWithReason(agreementId, reference, leftoverPrincipal, WalletDisbursementQuotaRestoration.CANCELLED);
    }

    private CreditReservationResponse restoreWithReason(Integer agreementId, String repaymentReference,
                                                        BigDecimal principalRepaid, String reason) {
        String reference = requireReference(repaymentReference);
        BigDecimal repaid = MoneyAmounts.requireValid(principalRepaid);
        WalletCreditReservation preview = latest(requireAgreementId(agreementId));
        Map<Integer, Wallet> locked = lockInIdOrder(preview.getBorrowerWalletId(), preview.getSupplierWalletId(),
                preview.getOriginationWalletId());
        WalletCreditReservation r = lockRow(preview);

        // A repayment already booked is answered with the stored result (Loan retries). A different amount under the same
        // reference is a caller bug, not a retry.
        var existing = restorationRepository.findByAgreementIdAndRepaymentReference(r.getAgreementId(), reference);
        if (!existing.isEmpty()) {
            return toResponse(r);
        }
        if (r.getStatus() != CreditReservationStatus.CONSUMED) {
            throw new BusinessRuleException("RESERVATION_NOT_ACTIVE",
                    "Quota is restored only for a disbursed loan; this reservation is " + r.getStatus().name().toLowerCase() + ".");
        }

        // Never more than was taken. Deliberately not gated on the flags: a repayment restores even after supply or
        // origination was switched off for the wallet.
        BigDecimal restore = repaid.min(r.getRestorable());
        if (restore.signum() == 0) {
            return toResponse(r);
        }
        Instant now = Instant.now(clock);
        if (r.getSupplierWalletId() != null) {
            locked.get(r.getSupplierWalletId()).giveBackQuota(QuotaKind.SUPPLY, restore);
            restorationRepository.save(restorationRow(r, r.getSupplierWalletId(), QuotaKind.SUPPLY, restore, reference, reason));
        }
        if (r.getOriginationWalletId() != null) {
            locked.get(r.getOriginationWalletId()).giveBackQuota(QuotaKind.ORIGINATION, restore);
            restorationRepository.save(restorationRow(r, r.getOriginationWalletId(), QuotaKind.ORIGINATION, restore, reference, reason));
        }
        r.addRestored(restore);

        events.quotaRestored(locked.get(r.getBorrowerWalletId()), r, restore);
        return toResponse(r);
    }

    // ------------------------------------------------------------------ helpers

    /** One audit row per consumed kind. For goods on credit the funds go to the legal supplier. */
    private void recordConsumptions(WalletCreditReservation r) {
        Integer fundsWallet = r.getSupplierWalletId() != null ? r.getSupplierWalletId() : r.getBorrowerWalletId();
        if (r.getSupplierWalletId() != null) {
            consumptionRepository.save(consumptionRow(r, r.getSupplierWalletId(), QuotaKind.SUPPLY, fundsWallet));
        }
        if (r.getOriginationWalletId() != null) {
            consumptionRepository.save(consumptionRow(r, r.getOriginationWalletId(), QuotaKind.ORIGINATION, fundsWallet));
        }
    }

    private static WalletDisbursementQuotaConsumption consumptionRow(WalletCreditReservation r, Integer quotaWalletId,
                                                                      QuotaKind kind, Integer fundsWalletId) {
        return WalletDisbursementQuotaConsumption.builder()
                .walletId(quotaWalletId)
                .quotaKind(kind.name().toLowerCase(java.util.Locale.ROOT))
                .agreementId(r.getAgreementId())
                .userId(r.getDebtorUserId())
                .disbursementWalletId(fundsWalletId)
                .amount(r.getAmount())
                .build();
    }

    private static WalletDisbursementQuotaRestoration restorationRow(WalletCreditReservation r, Integer quotaWalletId,
                                                                      QuotaKind kind, BigDecimal amount, String reference,
                                                                      String reason) {
        return WalletDisbursementQuotaRestoration.builder()
                .walletId(quotaWalletId)
                .quotaKind(kind.name().toLowerCase(java.util.Locale.ROOT))
                .agreementId(r.getAgreementId())
                .userId(r.getDebtorUserId())
                .amount(amount)
                .reason(reason)
                .repaymentReference(reference)
                .build();
    }

    private static void giveBack(WalletCreditReservation r, Map<Integer, Wallet> locked) {
        locked.get(r.getBorrowerWalletId()).releaseCreditReservation(r.getAmount());
        if (r.getSupplierWalletId() != null) {
            locked.get(r.getSupplierWalletId()).giveBackQuota(QuotaKind.SUPPLY, r.getAmount());
        }
        if (r.getOriginationWalletId() != null) {
            locked.get(r.getOriginationWalletId()).giveBackQuota(QuotaKind.ORIGINATION, r.getAmount());
        }
    }

    /** Same details as the live reservation: the answer is the stored one. Different details: a caller bug. */
    private CreditReservationResponse replay(WalletCreditReservation r, Integer borrowerId, Integer supplierId,
                                             Integer originationId, BigDecimal amount) {
        boolean same = r.getBorrowerWalletId().equals(borrowerId)
                && Objects.equals(r.getSupplierWalletId(), supplierId)
                && Objects.equals(r.getOriginationWalletId(), originationId)
                && r.getAmount().compareTo(amount) == 0;
        if (!same) {
            throw new DuplicateResourceException(
                    "Agreement " + r.getAgreementId() + " already has a reservation with different details.");
        }
        return toResponse(r);
    }

    private Map<Integer, Wallet> lockInIdOrder(Integer borrowerId, Integer supplierId, Integer originationId) {
        Set<Integer> ids = new TreeSet<>();
        ids.add(borrowerId);
        if (supplierId != null) {
            ids.add(supplierId);
        }
        if (originationId != null) {
            ids.add(originationId);
        }
        Map<Integer, Wallet> wallets = new LinkedHashMap<>();
        for (Integer id : ids) {
            wallets.put(id, walletRepository.findByIdForUpdate(id)
                    .orElseThrow(() -> new BusinessRuleException("WALLET_NOT_FOUND", "Wallet not found: " + id)));
        }
        return wallets;
    }

    private WalletCreditReservation lockRow(WalletCreditReservation preview) {
        return reservationRepository.findByIdForUpdate(preview.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found: " + preview.getId()));
    }

    private WalletCreditReservation latest(Integer agreementId) {
        return reservationRepository.findFirstByAgreementIdOrderByIdDesc(agreementId)
                .orElseThrow(() -> new ResourceNotFoundException("No reservation for agreement " + agreementId));
    }

    private static void requireActive(Wallet wallet, String message) {
        if (!wallet.isActive()) {
            throw new BusinessRuleException("WALLET_INACTIVE", message);
        }
    }

    private static Integer requireAgreementId(Integer agreementId) {
        if (agreementId == null || agreementId <= 0) {
            throw new BusinessRuleException("INVALID_RESERVATION", "agreementId is required and must be a positive number.");
        }
        return agreementId;
    }

    private static String requireReference(String reference) {
        if (reference == null || !REFERENCE.matcher(reference.trim()).matches()) {
            throw new BusinessRuleException("INVALID_REPAYMENT_REFERENCE",
                    "A repayment reference of 1-80 letters, digits or . _ : / - is required.");
        }
        return reference.trim();
    }

    private static BigDecimal requireOutstanding(BigDecimal outstanding) {
        if (outstanding == null || outstanding.signum() < 0) {
            throw new BusinessRuleException("INVALID_RESERVATION", "currentOutstanding must be zero or positive.");
        }
        return outstanding;
    }

    private static String note(String reason) {
        if (reason == null || reason.isBlank()) {
            return null;
        }
        String trimmed = reason.trim();
        return trimmed.length() > MAX_NOTE ? trimmed.substring(0, MAX_NOTE) : trimmed;
    }

    private static CreditReservationResponse toResponse(WalletCreditReservation r) {
        return new CreditReservationResponse(r.getAgreementId(), r.getStatus(), r.getAmount(),
                r.getBorrowerWalletId(), r.getSupplierWalletId(), r.getOriginationWalletId(),
                r.getRestoredAmount(), r.getExpiresAt(), r.getDecidedAt());
    }

}
