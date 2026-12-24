package com.tripoqus.service;

import com.tripoqus.dto.request.CreateSettlementPaymentRequest;
import com.tripoqus.dto.response.FinancialLedgerEntryResponse;
import com.tripoqus.dto.response.SettlementPaymentResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.UUID;

public interface SettlementService {

    SettlementPaymentResponse createPayment(
        UUID actorUserId,
        UUID groupId,
        CreateSettlementPaymentRequest request
    );

    SettlementPaymentResponse confirmPayment(UUID actorUserId, UUID groupId, UUID paymentId);

    SettlementPaymentResponse rejectPayment(
        UUID actorUserId,
        UUID groupId,
        UUID paymentId,
        String rejectionReason
    );

    List<FinancialLedgerEntryResponse> getGroupLedger(UUID actorUserId, UUID groupId);
    
    Page<FinancialLedgerEntryResponse> getGroupLedger(UUID actorUserId, UUID groupId, Pageable pageable);
}