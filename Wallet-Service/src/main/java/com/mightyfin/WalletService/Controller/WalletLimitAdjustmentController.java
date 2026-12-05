// package com.mightyfin.WalletService.Controller;

// import org.springframework.http.ResponseEntity;
// import org.springframework.web.bind.annotation.PathVariable;
// import org.springframework.web.bind.annotation.PutMapping;
// import org.springframework.web.bind.annotation.RequestBody;

// import com.mightyfin.WalletService.Dto.response.ApiResponse;
// import com.mightyfin.WalletService.Dto.response.WalletResponse;
// import com.mightyfin.WalletService.Security.WalletPermissions;
// import com.mightyfin.WalletService.Security.WalletRole;
// import com.mightyfinance.auth.starter.security.AuthPrincipal;
// import com.mightyfinance.auth.starter.security.CurrentUser;
// import com.mightyfinance.auth.starter.security.RequiresPermission;

// import jakarta.validation.Valid;

// public class WalletLimitAdjustmentController {


//     private final WalletLimitAdjustmentService adjustmentService;

//     /** {@code kind} is {@code supply} (Limit 1) or {@code origination} (Limit 2). */
//     @RequiresPermission(value = WalletPermissions.LIMIT_SET, roles = WalletRole.SUPER_ADMIN)
//     @PutMapping("/{walletId}/quotas/{kind}")
//     public ResponseEntity<ApiResponse<WalletResponse>> setQuota(@PathVariable Integer walletId,
//                                                                 @PathVariable String kind,
//                                                                 @Valid @RequestBody UpdateQuotaRequest request,
//                                                                 @CurrentUser AuthPrincipal caller) {
//         return ResponseEntity.ok(ApiResponse.success("Quota updated",
//                 adjustmentService.setQuota(walletId, QuotaKinds.parse(kind), request, caller)));
//     }

//     @RequiresPermission(value = WalletPermissions.LIMIT_SET, roles = WalletRole.SUPER_ADMIN)
//     @PutMapping("/{walletId}/credit-limit")
//     public ResponseEntity<ApiResponse<WalletResponse>> setCreditLimit(@PathVariable Integer walletId,
//                                                                       @Valid @RequestBody UpdateCreditLimitRequest request,
//                                                                       @CurrentUser AuthPrincipal caller) {
//         return ResponseEntity.ok(ApiResponse.success("Credit limit updated",
//                 adjustmentService.setCreditLimit(walletId, request, caller)));
//     }
// }
