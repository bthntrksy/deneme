package com.tripoqus.controller;

import com.tripoqus.dto.request.CreateExpenseRequest;
import com.tripoqus.dto.response.ExpenseResponse;
import com.tripoqus.dto.response.ExpenseSplitResponse;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.ExpenseCategory;
import com.tripoqus.entity.enums.ExpenseStatus;
import com.tripoqus.entity.enums.SplitMethod;
import com.tripoqus.service.ExpenseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class ExpenseControllerTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @MockitoBean
    private ExpenseService expenseService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
            .apply(springSecurity())
            .build();
    }

    @Test
    void createExpenseShouldReturnCreatedAndPassJwtSubjectAsActorUserId() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID participantId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID expenseId = UUID.randomUUID();

        ExpenseResponse response = buildExpenseResponse(
            expenseId,
            groupId,
            actorUserId,
            participantId,
            ExpenseStatus.ACTIVE,
            null,
            null,
            null
        );

        when(expenseService.createExpense(eq(actorUserId), eq(groupId), any(CreateExpenseRequest.class)))
            .thenReturn(response);

        String requestBody = """
            {
              "title": "Akşam Yemeği",
              "description": "Sahil restoranı",
              "category": "FOOD_DRINK",
              "totalAmount": 900.00,
              "currency": "TRY",
              "paidByUserId": "%s",
              "participantUserIds": ["%s", "%s"]
            }
            """.formatted(actorUserId, actorUserId, participantId);

        mockMvc.perform(post("/api/v1/groups/{groupId}/expenses", groupId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString())))
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(expenseId.toString()))
            .andExpect(jsonPath("$.groupId").value(groupId.toString()))
            .andExpect(jsonPath("$.title").value("Akşam Yemeği"))
            .andExpect(jsonPath("$.totalAmount").value(900.00))
            .andExpect(jsonPath("$.status").value("ACTIVE"))
            .andExpect(jsonPath("$.splits.length()").value(2));

        verify(expenseService).createExpense(eq(actorUserId), eq(groupId), any(CreateExpenseRequest.class));
    }

    @Test
    void createExpenseShouldReturnUnauthorizedWithoutJwt() throws Exception {
        UUID groupId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/groups/{groupId}/expenses", groupId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isUnauthorized());

        verifyNoInteractions(expenseService);
    }

    @Test
    void createExpenseShouldReturnBadRequestWhenPayloadIsInvalid() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();

        String invalidRequestBody = """
            {
              "title": "",
              "totalAmount": 0.00,
              "currency": "TRY",
              "paidByUserId": "%s",
              "participantUserIds": []
            }
            """.formatted(actorUserId);

        mockMvc.perform(post("/api/v1/groups/{groupId}/expenses", groupId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString())))
                .contentType(MediaType.APPLICATION_JSON)
                .content(invalidRequestBody))
            .andExpect(status().isBadRequest());

        verifyNoInteractions(expenseService);
    }

    @Test
    void getGroupExpensesShouldReturnOkWithExpensesList() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID participantId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID expenseId = UUID.randomUUID();

        ExpenseResponse response = buildExpenseResponse(
            expenseId,
            groupId,
            actorUserId,
            participantId,
            ExpenseStatus.ACTIVE,
            null,
            null,
            null
        );

        Page<ExpenseResponse> page = new PageImpl<>(List.of(response), PageRequest.of(0, 20), 1);
        when(expenseService.getGroupExpenses(eq(actorUserId), eq(groupId), any(Pageable.class)))
            .thenReturn(page);

        mockMvc.perform(get("/api/v1/groups/{groupId}/expenses", groupId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.content[0].id").value(expenseId.toString()))
            .andExpect(jsonPath("$.content[0].title").value("Akşam Yemeği"));

        verify(expenseService).getGroupExpenses(eq(actorUserId), eq(groupId), any(Pageable.class));
    }

    @Test
    void getExpenseDetailShouldReturnOkForAuthorizedMember() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID participantId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID expenseId = UUID.randomUUID();

        ExpenseResponse response = buildExpenseResponse(
            expenseId,
            groupId,
            actorUserId,
            participantId,
            ExpenseStatus.ACTIVE,
            null,
            null,
            null
        );

        when(expenseService.getExpenseDetail(actorUserId, groupId, expenseId)).thenReturn(response);

        mockMvc.perform(get("/api/v1/groups/{groupId}/expenses/{expenseId}", groupId, expenseId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(expenseId.toString()))
            .andExpect(jsonPath("$.currency").value("TRY"));

        verify(expenseService).getExpenseDetail(actorUserId, groupId, expenseId);
    }

    @Test
    void getExpenseDetailShouldReturnForbiddenWhenServiceRejectsAccess() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID expenseId = UUID.randomUUID();

        when(expenseService.getExpenseDetail(actorUserId, groupId, expenseId))
            .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));

        mockMvc.perform(get("/api/v1/groups/{groupId}/expenses/{expenseId}", groupId, expenseId)
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isForbidden());

        verify(expenseService).getExpenseDetail(actorUserId, groupId, expenseId);
    }

    @Test
    void cancelExpenseShouldReturnOkWithCancelledExpenseAndPassReason() throws Exception {
        UUID actorUserId = UUID.randomUUID();
        UUID participantId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID expenseId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();

        ExpenseResponse cancelledResponse = buildExpenseResponse(
            expenseId,
            groupId,
            actorUserId,
            participantId,
            ExpenseStatus.CANCELLED,
            now,
            actorUserId,
            "Yanlış tutar girildi"
        );

        when(expenseService.cancelExpense(actorUserId, groupId, expenseId, "Yanlış tutar girildi"))
            .thenReturn(cancelledResponse);

        mockMvc.perform(delete("/api/v1/groups/{groupId}/expenses/{expenseId}", groupId, expenseId)
                .param("cancellationReason", "Yanlış tutar girildi")
                .with(jwt().jwt(j -> j.subject(actorUserId.toString()))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(expenseId.toString()))
            .andExpect(jsonPath("$.status").value("CANCELLED"))
            .andExpect(jsonPath("$.cancellationReason").value("Yanlış tutar girildi"));

        verify(expenseService).cancelExpense(actorUserId, groupId, expenseId, "Yanlış tutar girildi");
    }

    private ExpenseResponse buildExpenseResponse(
        UUID expenseId,
        UUID groupId,
        UUID paidByUserId,
        UUID participantId,
        ExpenseStatus status,
        OffsetDateTime cancelledAt,
        UUID cancelledByUserId,
        String cancellationReason
    ) {
        OffsetDateTime now = OffsetDateTime.now();
        return new ExpenseResponse(
            expenseId,
            groupId,
            paidByUserId,
            "User A",
            paidByUserId,
            "Akşam Yemeği",
            "Sahil restoranı",
            ExpenseCategory.FOOD_DRINK,
            new BigDecimal("900.00"),
            Currency.TRY,
            SplitMethod.EQUAL,
            now,
            status,
            cancelledAt,
            cancelledByUserId,
            cancellationReason,
            false,
            now,
            List.of(
                new ExpenseSplitResponse(UUID.randomUUID(), paidByUserId, "User A", new BigDecimal("450.00"), true),
                new ExpenseSplitResponse(UUID.randomUUID(), participantId, "User B", new BigDecimal("450.00"), true)
            )
        );
    }
}