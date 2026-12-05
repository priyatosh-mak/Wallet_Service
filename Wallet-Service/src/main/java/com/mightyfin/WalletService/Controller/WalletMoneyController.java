package com.mightyfin.WalletService.Controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

import com.mightyfin.WalletService.Dto.request.CashInInitiated;
import com.mightyfin.WalletService.Dto.request.CashInReceipt;
import com.mightyfin.WalletService.Dto.request.CashInRequest;
import com.mightyfin.WalletService.Dto.request.CashOutReceipt;
import com.mightyfin.WalletService.Dto.request.ConfirmCashInRequest;
import com.mightyfin.WalletService.Dto.request.FailCashInRequest;
import com.mightyfin.WalletService.Dto.request.StartCashInRequest;
import com.mightyfin.WalletService.Dto.request.TransferReceipt;
import com.mightyfin.WalletService.Dto.response.ApiResponse;
import com.mightyfin.WalletService.Dto.response.PageResponse;
import com.mightyfin.WalletService.Dto.response.TransactionResponse;
import com.mightyfin.WalletService.Security.WalletPermissions;
import com.mightyfin.WalletService.Security.WalletRole;
import com.mightyfin.WalletService.Service.WalletStatementService;
import com.mightyfin.WalletService.Service.WalletTopUpService;
import com.mightyfin.WalletService.Service.Impl.WalletCashInService;
import com.mightyfin.WalletService.Service.Impl.WalletCashOutService;
import com.mightyfin.WalletService.Service.Impl.WalletP2PService;
import com.mightyfinance.auth.starter.security.AuthPrincipal;
import com.mightyfinance.auth.starter.security.CurrentUser;
import com.mightyfinance.auth.starter.security.RequiresPermission;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor 
public class WalletMoneyController {


    static final String IDEMPOTENCY_HEADER = "Idempotency-Key";

    private final WalletCashInService cashIn;
    private final WalletTopUpService topUp;
    private final WalletCashOutService cashOut;
    private final WalletP2PService p2p;
    private final WalletStatementService statements;

    @RequiresPermission(WalletPermissions.CASH_IN)
    @PostMapping("/wallets/{walletId}/cash-in")
    public ResponseEntity<ApiResponse<CashInInitiated>> startCashIn(
            @PathVariable Integer walletId,
            @RequestHeader(value = IDEMPOTENCY_HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody StartCashInRequest request,
            @CurrentUser AuthPrincipal caller) {
        return ResponseEntity.ok(ApiResponse.success("Cash-in started. Your balance updates when the payment is confirmed.",
                topUp.initiate(caller, walletId, request.amount(), request.currency(), request.notes(), idempotencyKey)));
    }

    @RequiresPermission(roles = WalletRole.SUPER_ADMIN)
    @PostMapping("/transactions/{transactionId}/cash-in/complete")
    public ResponseEntity<ApiResponse<CashInInitiated>> completeCashIn(@PathVariable Integer transactionId,
                                                                       @Valid @RequestBody ConfirmCashInRequest request,
                                                                       @CurrentUser AuthPrincipal caller) {
        return ResponseEntity.ok(ApiResponse.success("Wallet credited",
                topUp.complete(caller, transactionId, request.reference(), request.amount())));
    }

    @RequiresPermission(roles = WalletRole.SUPER_ADMIN)
    @PostMapping("/transactions/{transactionId}/cash-in/fail")
    public ResponseEntity<ApiResponse<CashInInitiated>> failCashIn(@PathVariable Integer transactionId,
                                                                   @Valid @RequestBody FailCashInRequest request,
                                                                   @CurrentUser AuthPrincipal caller) {
        return ResponseEntity.ok(ApiResponse.success("Cash-in failed",
                topUp.fail(caller, transactionId, request.reference())));
    }

    @RequiresPermission(value = WalletPermissions.CASH_IN, roles = WalletRole.SUPER_ADMIN)
    @PostMapping("/wallets/{walletId}/manual-credit")
    public ResponseEntity<ApiResponse<CashInReceipt>> manualCredit(
            @PathVariable Integer walletId,
            @RequestHeader(value = IDEMPOTENCY_HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CashInRequest request,
            @CurrentUser AuthPrincipal caller) {
        return ResponseEntity.ok(ApiResponse.success("Wallet credited", cashIn.credit(caller, walletId,
                request.amount(), request.currency(), request.providerReference(), request.notes(), idempotencyKey)));
    }

//     @RequiresPermission(WalletPermissions.CASH_OUT)
//     @PostMapping("/wallets/{walletId}/cash-out")
//     public ResponseEntity<ApiResponse<CashOutReceipt>> cashOut(
//             @PathVariable Integer walletId,
//             @RequestHeader(value = IDEMPOTENCY_HEADER, required = false) String idempotencyKey,
//             @Valid @RequestBody CashOutRequest request,
//             @CurrentUser AuthPrincipal caller) {
//         return ResponseEntity.ok(ApiResponse.success("Cash-out initiated", cashOut.initiate(caller, walletId,
//                 request.amount(), request.notes(), idempotencyKey, request.transactionPin())));
//     }

//     @RequiresPermission(roles = WalletRole.SUPER_ADMIN)
//     @PostMapping("/transactions/{transactionId}/cash-out/complete")
//     public ResponseEntity<ApiResponse<CashOutReceipt>> completeCashOut(@PathVariable Integer transactionId,
//                                                                        @CurrentUser AuthPrincipal caller) {
//         return ResponseEntity.ok(ApiResponse.success("Cash-out completed", cashOut.complete(caller, transactionId)));
//     }

//     @RequiresPermission(roles = WalletRole.SUPER_ADMIN)
//     @PostMapping("/transactions/{transactionId}/cash-out/fail")
//     public ResponseEntity<ApiResponse<CashOutReceipt>> failCashOut(@PathVariable Integer transactionId,
//                                                                    @CurrentUser AuthPrincipal caller) {
//         return ResponseEntity.ok(ApiResponse.success("Cash-out failed and the hold released",
//                 cashOut.fail(caller, transactionId)));
//     }

//     @RequiresPermission(WalletPermissions.TRANSFER)
//     @PostMapping("/wallets/{walletId}/transfers")
//     public ResponseEntity<ApiResponse<TransferReceipt>> transfer(
//             @PathVariable Integer walletId,
//             @RequestHeader(value = IDEMPOTENCY_HEADER, required = false) String idempotencyKey,
//             @Valid @RequestBody TransferRequest request,
//             @CurrentUser AuthPrincipal caller) {
//         return ResponseEntity.ok(ApiResponse.success("Transfer completed", p2p.transfer(caller, walletId,
//                 request.recipientWalletId(), request.amount(), request.notes(), idempotencyKey,
//                 request.transactionPin())));
//     }

    @RequiresPermission(WalletPermissions.VIEW)
    @GetMapping("/wallets/{walletId}/transactions")
    public ResponseEntity<ApiResponse<PageResponse<TransactionResponse>>> statement(
            @PathVariable Integer walletId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @CurrentUser AuthPrincipal caller) {
        return ResponseEntity.ok(ApiResponse.success("Transactions retrieved",
                statements.list(walletId, page, size, caller)));
    }

    @RequiresPermission(WalletPermissions.VIEW)
    @GetMapping("/wallets/{walletId}/transactions/{transactionId}")
    public ResponseEntity<ApiResponse<TransactionResponse>> transaction(@PathVariable Integer walletId,
                                                                       @PathVariable Integer transactionId,
                                                                       @CurrentUser AuthPrincipal caller) {
        return ResponseEntity.ok(ApiResponse.success("Transaction retrieved",
                statements.get(walletId, transactionId, caller)));
    }
}
