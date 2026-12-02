package com.mightyfin.WalletService.Controller;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

import com.mightyfin.WalletService.Config.InternalApiProperties;
import com.mightyfin.WalletService.Dto.request.ReleaseCreditRequest;
import com.mightyfin.WalletService.Dto.request.ReserveCreditRequest;
import com.mightyfin.WalletService.Dto.request.RestoreQuotaRequest;
import com.mightyfin.WalletService.Dto.response.ApiResponse;
import com.mightyfin.WalletService.Dto.response.CreditReservationResponse;
import com.mightyfin.WalletService.Security.WalletSecurityException;
import com.mightyfin.WalletService.Service.CreditReservationService;
import com.mightyfin.WalletService.Service.DisburseLoanCommand;
import com.mightyfin.WalletService.Service.LoanDisbursementService;
import com.mightyfin.WalletService.Service.ReserveCreditCommand;

import jakarta.validation.Valid;

public class InternalCreditController {

    static final String TOKEN_HEADER = "X-Service-Token";

    private final CreditReservationService reservations;
    private final LoanDisbursementService disbursements;
    private final byte[] expectedToken;

    public InternalCreditController(CreditReservationService reservations, LoanDisbursementService disbursements,
                                    InternalApiProperties properties) {
        this.reservations = reservations;
        this.disbursements = disbursements;
        this.expectedToken = properties.serviceToken().getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/reservations")
    public ResponseEntity<ApiResponse<CreditReservationResponse>> reserve(
            @RequestHeader(value = TOKEN_HEADER, required = false) String token,
            @Valid @RequestBody ReserveCreditRequest r) {
        authenticate(token);
        return ResponseEntity.ok(ApiResponse.success("Credit reserved", reservations.reserve(new ReserveCreditCommand(
                r.agreementId(), r.borrowerWalletId(), r.supplierWalletId(), r.originationWalletId(),
                r.amount(), r.currentOutstanding(), r.debtorUserId()))));
    }

    @PostMapping("/reservations/{agreementId}/release")
    public ResponseEntity<ApiResponse<CreditReservationResponse>> release(
            @RequestHeader(value = TOKEN_HEADER, required = false) String token,
            @PathVariable Integer agreementId, @Valid @RequestBody ReleaseCreditRequest r) {
        authenticate(token);
        return ResponseEntity.ok(ApiResponse.success("Credit released", reservations.release(agreementId, r.reason())));
    }

    // @PostMapping("/reservations/{agreementId}/disburse")
    // public ResponseEntity<ApiResponse<DisbursementReceipt>> disburse(
    //         @RequestHeader(value = TOKEN_HEADER, required = false) String token,
    //         @PathVariable Integer agreementId, @Valid @RequestBody DisburseRequest r) {
    //     authenticate(token);
    //     return ResponseEntity.ok(ApiResponse.success("Loan disbursed",
    //             disbursements.disburse(new DisburseLoanCommand(agreementId, r.purpose(), r.amount()))));
    // }

    @PostMapping("/reservations/{agreementId}/restore")
    public ResponseEntity<ApiResponse<CreditReservationResponse>> restore(
            @RequestHeader(value = TOKEN_HEADER, required = false) String token,
            @PathVariable Integer agreementId, @Valid @RequestBody RestoreQuotaRequest r) {
        authenticate(token);
        CreditReservationResponse out = "cancelled".equals(r.reason())
                ? reservations.restoreCancelled(agreementId, r.reference(), r.principal())
                : reservations.restore(agreementId, r.reference(), r.principal());
        return ResponseEntity.ok(ApiResponse.success("Quota restored", out));
    }

    private void authenticate(String token) {
        byte[] given = token == null ? new byte[0] : token.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expectedToken, given)) {
            throw new WalletSecurityException.Forbidden();
        }
    }
}
