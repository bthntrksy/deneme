package com.tripoqus.controller;

import com.tripoqus.dto.request.CreateSettlementPaymentRequest;
import com.tripoqus.dto.response.FinancialLedgerEntryResponse;
import com.tripoqus.dto.response.MinimumTransferResponse;
import com.tripoqus.dto.response.SettlementPaymentResponse;
import com.tripoqus.service.BalanceQueryService;
import com.tripoqus.service.MinimumTransferService;
import com.tripoqus.service.SettlementService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/groups/{groupId}/settlements")
public class SettlementController {

    private final BalanceQueryService balanceQueryService;
    private final MinimumTransferService minimumTransferService;
    private final SettlementService settlementService;

    public SettlementController(
        BalanceQueryService balanceQueryService,
        MinimumTransferService minimumTransferService,
        SettlementService settlementService
    ) {
        this.balanceQueryService = balanceQueryService;
        this.minimumTransferService = minimumTransferService;
        this.settlementService = settlementService;
    }

    @GetMapping("/balances")
    public ResponseEntity<Map<UUID, BigDecimal>> getGroupBalances(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(balanceQueryService.getGroupBalances(actorUserId, groupId));
    }

    @GetMapping("/optimize")
    public ResponseEntity<MinimumTransferResponse> getMinimumTransfers(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(minimumTransferService.getMinimumTransfers(actorUserId, groupId));
    }

    @PostMapping("/payments")
    public ResponseEntity<SettlementPaymentResponse> createPayment(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId,
        @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKeyHeader,
        @Valid @RequestBody CreateSettlementPaymentRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        String resolvedIdempotencyKey = (idempotencyKeyHeader != null && !idempotencyKeyHeader.isBlank())
            ? idempotencyKeyHeader.trim()
            : request.idempotencyKey();
        CreateSettlementPaymentRequest effectiveRequest = new CreateSettlementPaymentRequest(
            request.toUserId(),
            request.amount(),
            request.currency(),
            resolvedIdempotencyKey,
            request.note()
        );
        SettlementPaymentResponse response = settlementService.createPayment(actorUserId, groupId, effectiveRequest);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PutMapping("/payments/{paymentId}/confirm")
    public ResponseEntity<SettlementPaymentResponse> confirmPayment(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId,
        @PathVariable UUID paymentId
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(settlementService.confirmPayment(actorUserId, groupId, paymentId));
    }

    @PutMapping("/payments/{paymentId}/reject")
    public ResponseEntity<SettlementPaymentResponse> rejectPayment(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId,
        @PathVariable UUID paymentId,
        @RequestParam(required = false) String rejectionReason
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(
            settlementService.rejectPayment(actorUserId, groupId, paymentId, rejectionReason)
        );
    }

    @GetMapping("/ledger")
    public ResponseEntity<Page<FinancialLedgerEntryResponse>> getGroupLedger(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId,
        @PageableDefault(size = 20) Pageable pageable
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(settlementService.getGroupLedger(actorUserId, groupId, pageable));
    }
}