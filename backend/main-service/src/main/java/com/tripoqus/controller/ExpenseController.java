package com.tripoqus.controller;

import com.tripoqus.dto.request.CreateExpenseRequest;
import com.tripoqus.dto.response.ExpenseResponse;
import com.tripoqus.service.ExpenseService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/groups/{groupId}/expenses")
public class ExpenseController {

    private final ExpenseService expenseService;

    public ExpenseController(ExpenseService expenseService) {
        this.expenseService = expenseService;
    }

    @PostMapping
    public ResponseEntity<ExpenseResponse> createExpense(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId,
        @Valid @RequestBody CreateExpenseRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        ExpenseResponse response = expenseService.createExpense(actorUserId, groupId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public ResponseEntity<Page<ExpenseResponse>> getGroupExpenses(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId,
        @PageableDefault(size = 20) Pageable pageable
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(expenseService.getGroupExpenses(actorUserId, groupId, pageable));
    }

    @GetMapping("/{expenseId}")
    public ResponseEntity<ExpenseResponse> getExpenseDetail(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId,
        @PathVariable UUID expenseId
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(expenseService.getExpenseDetail(actorUserId, groupId, expenseId));
    }

    @DeleteMapping("/{expenseId}")
    public ResponseEntity<ExpenseResponse> cancelExpense(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable UUID groupId,
        @PathVariable UUID expenseId,
        @RequestParam(required = false) String cancellationReason
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(
            expenseService.cancelExpense(actorUserId, groupId, expenseId, cancellationReason)
        );
    }
}