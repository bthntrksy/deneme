package com.tripoqus.controller;

import com.tripoqus.dto.request.CreateSettlementPaymentRequest;
import com.tripoqus.dto.response.FinancialLedgerEntryResponse;
import com.tripoqus.dto.response.MinimumTransferResponse;
import com.tripoqus.dto.response.SettlementPaymentResponse;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.FinancialLedgerEntryType;
import com.tripoqus.entity.enums.SettlementPaymentStatus;
import com.tripoqus.service.BalanceQueryService;
import com.tripoqus.service.MinimumTransferService;
import com.tripoqus.service.SettlementService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class SettlementControllerTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @MockitoBean
    private BalanceQueryService balanceQueryService;

    @MockitoBean
    private MinimumTransferService minimumTransferService;

    @MockitoBean
    private SettlementService settlementService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
            .apply(springSecurity())
            .build();
    }

    @Test
    void getGroupBalancesShouldReturnOkAndPassJwtSubjectAsActorUserId() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID debtorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();

        Map<UUID, BigDecimal> balances = new LinkedHashMap<>();
        balances.put(actorUserId, new BigDecimal("300.00"));
        balances.put(debtorUserId, new BigDecimal("-300.00"));

        when(balanceQueryService.getGroupBalances(actorUserId, groupId)).thenReturn(balances);

        mockMvc.perform(get("/api/v1/groups/{groupId}/settlements/balances", groupId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$['" + actorUserId + "']").value(300.00))
            .andExpect(jsonPath("$['" + debtorUserId + "']").value(-300.00));

        verify(balanceQueryService).getGroupBalances(actorUserId, groupId);
    }

    @Test
    void getGroupBalancesShouldReturnUnauthorizedWithoutJwt() throws Exception {
        UUID groupId = UUID.randomUUID();

        mockMvc.perform(get("/api/v1/groups/{groupId}/settlements/balances", groupId))
            .andExpect(status().isUnauthorized());

        verifyNoInteractions(balanceQueryService);
    }

    @Test
    void getMinimumTransfersShouldReturnOkWithTransferSuggestions() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID debtorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();

        MinimumTransferResponse response = new MinimumTransferResponse(
            groupId,
            Currency.TRY,
            List.of(
                new MinimumTransferResponse.TransferSuggestion(
                    debtorUserId,
                    actorUserId,
                    new BigDecimal("300.00")
                )
            )
        );

        when(minimumTransferService.getMinimumTransfers(actorUserId, groupId)).thenReturn(response);

        mockMvc.perform(get("/api/v1/groups/{groupId}/settlements/optimize", groupId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.groupId").value(groupId.toString()))
            .andExpect(jsonPath("$.currency").value("TRY"))
            .andExpect(jsonPath("$.transfers[0].fromUserId").value(debtorUserId.toString()))
            .andExpect(jsonPath("$.transfers[0].toUserId").value(actorUserId.toString()))
            .andExpect(jsonPath("$.transfers[0].amount").value(300.00));

        verify(minimumTransferService).getMinimumTransfers(actorUserId, groupId);
    }

    @Test
    void createPaymentShouldReturnCreatedAndPassJwtSubjectAsActorUserId() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID recipientId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        SettlementPaymentResponse response = buildPaymentResponse(
            paymentId,
            groupId,
            actorUserId,
            recipientId,
            SettlementPaymentStatus.PENDING,
            null,
            null,
            null
        );

        when(settlementService.createPayment(eq(actorUserId), eq(groupId), any(CreateSettlementPaymentRequest.class)))
            .thenReturn(response);

        String requestBody = """
            {
              "toUserId": "%s",
              "amount": 300.00,
              "currency": "TRY",
              "idempotencyKey": "idem-key-123",
              "note": "FAST ile gönderildi"
            }
            """.formatted(recipientId);

        mockMvc.perform(post("/api/v1/groups/{groupId}/settlements/payments", groupId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString())))
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(paymentId.toString()))
            .andExpect(jsonPath("$.fromUserId").value(actorUserId.toString()))
            .andExpect(jsonPath("$.toUserId").value(recipientId.toString()))
            .andExpect(jsonPath("$.amount").value(300.00))
            .andExpect(jsonPath("$.status").value("PENDING"));

        verify(settlementService).createPayment(eq(actorUserId), eq(groupId), any(CreateSettlementPaymentRequest.class));
    }

    @Test
    void createPaymentShouldUseIdempotencyKeyHeaderWhenBodyKeyIsMissing() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID recipientId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        SettlementPaymentResponse response = buildPaymentResponse(
            paymentId,
            groupId,
            actorUserId,
            recipientId,
            SettlementPaymentStatus.PENDING,
            null,
            null,
            null
        );

        when(settlementService.createPayment(eq(actorUserId), eq(groupId), any(CreateSettlementPaymentRequest.class)))
            .thenReturn(response);

        String requestBody = """
            {
              "toUserId": "%s",
              "amount": 300.00,
              "currency": "TRY",
              "note": "Header ile gönderildi"
            }
            """.formatted(recipientId);

        mockMvc.perform(post("/api/v1/groups/{groupId}/settlements/payments", groupId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString())))
                .header("Idempotency-Key", "  header-idem-key-123  ")
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(paymentId.toString()));

        ArgumentCaptor<CreateSettlementPaymentRequest> captor =
            ArgumentCaptor.forClass(CreateSettlementPaymentRequest.class);
        verify(settlementService).createPayment(eq(actorUserId), eq(groupId), captor.capture());
        assertEquals("header-idem-key-123", captor.getValue().idempotencyKey());
    }

    @Test
    void createPaymentShouldPreferIdempotencyKeyHeaderOverBodyKey() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID recipientId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        SettlementPaymentResponse response = buildPaymentResponse(
            paymentId,
            groupId,
            actorUserId,
            recipientId,
            SettlementPaymentStatus.PENDING,
            null,
            null,
            null
        );

        when(settlementService.createPayment(eq(actorUserId), eq(groupId), any(CreateSettlementPaymentRequest.class)))
            .thenReturn(response);

        String requestBody = """
            {
              "toUserId": "%s",
              "amount": 300.00,
              "currency": "TRY",
              "idempotencyKey": "body-idem-key-999",
              "note": "Header öncelik testi"
            }
            """.formatted(recipientId);

        mockMvc.perform(post("/api/v1/groups/{groupId}/settlements/payments", groupId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString())))
                .header("Idempotency-Key", "header-priority-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(paymentId.toString()));

        ArgumentCaptor<CreateSettlementPaymentRequest> captor =
            ArgumentCaptor.forClass(CreateSettlementPaymentRequest.class);
        verify(settlementService).createPayment(eq(actorUserId), eq(groupId), captor.capture());
        assertEquals("header-priority-key", captor.getValue().idempotencyKey());
    }

    @Test
    void createPaymentShouldReturnBadRequestWhenPayloadIsInvalid() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();

        String invalidRequestBody = """
            {
              "amount": 0.00,
              "idempotencyKey": ""
            }
            """;

        mockMvc.perform(post("/api/v1/groups/{groupId}/settlements/payments", groupId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString())))
                .contentType(MediaType.APPLICATION_JSON)
                .content(invalidRequestBody))
            .andExpect(status().isBadRequest());

        verifyNoInteractions(settlementService);
    }

    @Test
    void confirmPaymentShouldReturnOkWithConfirmedPayment() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID senderId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();

        SettlementPaymentResponse response = buildPaymentResponse(
            paymentId,
            groupId,
            senderId,
            actorUserId,
            SettlementPaymentStatus.CONFIRMED,
            now,
            null,
            null
        );

        when(settlementService.confirmPayment(actorUserId, groupId, paymentId)).thenReturn(response);

        mockMvc.perform(put("/api/v1/groups/{groupId}/settlements/payments/{paymentId}/confirm", groupId, paymentId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(paymentId.toString()))
            .andExpect(jsonPath("$.status").value("CONFIRMED"));

        verify(settlementService).confirmPayment(actorUserId, groupId, paymentId);
    }

    @Test
    void confirmPaymentShouldReturnForbiddenWhenServiceRejectsNonRecipient() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        when(settlementService.confirmPayment(actorUserId, groupId, paymentId))
            .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the recipient can confirm this payment"));

        mockMvc.perform(put("/api/v1/groups/{groupId}/settlements/payments/{paymentId}/confirm", groupId, paymentId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isForbidden());

        verify(settlementService).confirmPayment(actorUserId, groupId, paymentId);
    }

    @Test
    void rejectPaymentShouldReturnOkWithRejectedPaymentAndPassReason() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID senderId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();

        SettlementPaymentResponse response = buildPaymentResponse(
            paymentId,
            groupId,
            senderId,
            actorUserId,
            SettlementPaymentStatus.REJECTED,
            null,
            now,
            "Hesaba geçmedi"
        );

        when(settlementService.rejectPayment(actorUserId, groupId, paymentId, "Hesaba geçmedi"))
            .thenReturn(response);

        mockMvc.perform(put("/api/v1/groups/{groupId}/settlements/payments/{paymentId}/reject", groupId, paymentId)
                .param("rejectionReason", "Hesaba geçmedi")
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(paymentId.toString()))
            .andExpect(jsonPath("$.status").value("REJECTED"))
            .andExpect(jsonPath("$.rejectionReason").value("Hesaba geçmedi"));

        verify(settlementService).rejectPayment(actorUserId, groupId, paymentId, "Hesaba geçmedi");
    }

    @Test
    void getGroupLedgerShouldReturnOkWithLedgerEntries() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID entryId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        FinancialLedgerEntryResponse entry = new FinancialLedgerEntryResponse(
            entryId,
            groupId,
            actorUserId,
            "User A",
            FinancialLedgerEntryType.SETTLEMENT_SENT,
            "CREDIT",
            new BigDecimal("300.00"),
            Currency.TRY,
            null,
            null,
            paymentId,
            null,
            "Settlement sent to User B",
            OffsetDateTime.now()
        );

        Page<FinancialLedgerEntryResponse> page = new PageImpl<>(List.of(entry), PageRequest.of(0, 20), 1);
        when(settlementService.getGroupLedger(eq(actorUserId), eq(groupId), any(Pageable.class)))
            .thenReturn(page);

        mockMvc.perform(get("/api/v1/groups/{groupId}/settlements/ledger", groupId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.content[0].id").value(entryId.toString()))
            .andExpect(jsonPath("$.content[0].entryType").value("SETTLEMENT_SENT"))
            .andExpect(jsonPath("$.content[0].direction").value("CREDIT"))
            .andExpect(jsonPath("$.content[0].amount").value(300.00));

        verify(settlementService).getGroupLedger(eq(actorUserId), eq(groupId), any(Pageable.class));
    }

    private SettlementPaymentResponse buildPaymentResponse(
        UUID paymentId,
        UUID groupId,
        UUID fromUserId,
        UUID toUserId,
        SettlementPaymentStatus status,
        OffsetDateTime confirmedAt,
        OffsetDateTime rejectedAt,
        String rejectionReason
    ) {
        return new SettlementPaymentResponse(
            paymentId,
            groupId,
            fromUserId,
            "User B",
            toUserId,
            "User A",
            new BigDecimal("300.00"),
            Currency.TRY,
            "idem-key-123",
            status,
            "FAST ile gönderildi",
            confirmedAt,
            rejectedAt,
            rejectionReason,
            OffsetDateTime.now()
        );
    }
}