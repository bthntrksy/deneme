package com.tripoqus.service.impl;

import com.tripoqus.dto.request.CreateSettlementPaymentRequest;
import com.tripoqus.dto.response.FinancialLedgerEntryResponse;
import com.tripoqus.dto.response.SettlementPaymentResponse;
import com.tripoqus.entity.FinancialLedgerEntry;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.GroupMember;
import com.tripoqus.entity.SettlementPayment;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.entity.enums.SettlementPaymentStatus;
import com.tripoqus.repository.ExpenseRepository;
import com.tripoqus.repository.FinancialLedgerEntryRepository;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.SettlementPaymentRepository;
import com.tripoqus.service.BalanceQueryService;
import com.tripoqus.service.FinancialLedgerService;
import com.tripoqus.service.GroupAccessService;
import com.tripoqus.service.SettlementService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class SettlementServiceImpl implements SettlementService {

    private final SettlementPaymentRepository settlementPaymentRepository;
    private final GroupRepository groupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final ExpenseRepository expenseRepository;
    private final FinancialLedgerEntryRepository financialLedgerEntryRepository;
    private final GroupAccessService groupAccessService;
    private final BalanceQueryService balanceQueryService;
    private final FinancialLedgerService financialLedgerService;

    public SettlementServiceImpl(
        SettlementPaymentRepository settlementPaymentRepository,
        GroupRepository groupRepository,
        GroupMemberRepository groupMemberRepository,
        ExpenseRepository expenseRepository,
        FinancialLedgerEntryRepository financialLedgerEntryRepository,
        GroupAccessService groupAccessService,
        BalanceQueryService balanceQueryService,
        FinancialLedgerService financialLedgerService
    ) {
        this.settlementPaymentRepository = settlementPaymentRepository;
        this.groupRepository = groupRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.expenseRepository = expenseRepository;
        this.financialLedgerEntryRepository = financialLedgerEntryRepository;
        this.groupAccessService = groupAccessService;
        this.balanceQueryService = balanceQueryService;
        this.financialLedgerService = financialLedgerService;
    }

    @Override
    @Transactional
    public SettlementPaymentResponse createPayment(
        UUID actorUserId,
        UUID groupId,
        CreateSettlementPaymentRequest request
    ) {
        validateCreateRequest(actorUserId, groupId, request);

        groupAccessService.requireActiveMember(groupId, actorUserId);

        Group group = groupRepository.findActiveByIdForUpdate(groupId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found"));

        BigDecimal normalizedAmount = normalizeAmount(request.amount());
        String normalizedKey = request.idempotencyKey().trim();
        String normalizedNote = normalizeText(request.note());

        Optional<SettlementPayment> existingOpt = settlementPaymentRepository
            .findByIdempotencyKeyWithUsers(normalizedKey);
        if (existingOpt.isPresent()) {
            SettlementPayment existing = existingOpt.get();
            if (isMatchingIdempotentRequest(existing, actorUserId, groupId, request, normalizedAmount, normalizedNote)) {
                return toPaymentResponse(existing);
            }
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Idempotency key already used with different payment details"
            );
        }

        if (actorUserId.equals(request.toUserId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Sender and recipient cannot be the same user");
        }

        if (request.currency() != group.getBaseCurrency()) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Payment currency must match group base currency: " + group.getBaseCurrency()
            );
        }

        List<GroupMember> activeMembers = groupMemberRepository.findAllByGroupIdAndStatusWithUser(
            groupId,
            GroupMemberStatus.ACTIVE
        );
        Map<UUID, User> activeUsersById = activeMembers.stream()
            .collect(Collectors.toMap(
                gm -> gm.getUser().getId(),
                GroupMember::getUser,
                (first, second) -> first,
                LinkedHashMap::new
            ));

        User fromUser = activeUsersById.get(actorUserId);
        if (fromUser == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Active group membership not found");
        }

        User toUser = activeUsersById.get(request.toUserId());
        if (toUser == null) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Recipient must be an active member of the group"
            );
        }

        validateBalancesForPayment(groupId, actorUserId, request.toUserId(), normalizedAmount, HttpStatus.BAD_REQUEST);

        SettlementPayment payment = new SettlementPayment();
        payment.setGroup(group);
        payment.setFromUser(fromUser);
        payment.setToUser(toUser);
        payment.setAmount(normalizedAmount);
        payment.setCurrency(request.currency());
        payment.setIdempotencyKey(normalizedKey);
        payment.setStatus(SettlementPaymentStatus.PENDING);
        payment.setNote(normalizedNote);

        SettlementPayment savedPayment = settlementPaymentRepository.save(payment);
        return toPaymentResponse(savedPayment);
    }

    @Override
    @Transactional
    public SettlementPaymentResponse confirmPayment(UUID actorUserId, UUID groupId, UUID paymentId) {
        if (actorUserId == null || groupId == null || paymentId == null) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Actor user ID, group ID and payment ID are required"
            );
        }

        groupAccessService.requireActiveMember(groupId, actorUserId);

        groupRepository.findActiveByIdForUpdate(groupId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found"));

        SettlementPayment payment = settlementPaymentRepository.findByGroupIdAndIdForUpdate(groupId, paymentId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Settlement payment not found"));

        if (!payment.getToUser().getId().equals(actorUserId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the recipient can confirm this payment");
        }

        if (payment.getStatus() != SettlementPaymentStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only pending payments can be confirmed");
        }

        validateBalancesForPayment(
            groupId,
            payment.getFromUser().getId(),
            payment.getToUser().getId(),
            payment.getAmount(),
            HttpStatus.CONFLICT
        );

        payment.setStatus(SettlementPaymentStatus.CONFIRMED);
        payment.setConfirmedAt(OffsetDateTime.now());

        SettlementPayment savedPayment = settlementPaymentRepository.save(payment);
        settlementPaymentRepository.flush();

        financialLedgerService.recordSettlementEntries(savedPayment);
        expenseRepository.lockActiveExpensesByGroupId(groupId);

        return toPaymentResponse(savedPayment);
    }

    @Override
    @Transactional
    public SettlementPaymentResponse rejectPayment(
        UUID actorUserId,
        UUID groupId,
        UUID paymentId,
        String rejectionReason
    ) {
        if (actorUserId == null || groupId == null || paymentId == null) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Actor user ID, group ID and payment ID are required"
            );
        }

        groupAccessService.requireActiveMember(groupId, actorUserId);

        groupRepository.findActiveByIdForUpdate(groupId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found"));

        SettlementPayment payment = settlementPaymentRepository.findByGroupIdAndIdForUpdate(groupId, paymentId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Settlement payment not found"));

        if (!payment.getToUser().getId().equals(actorUserId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the recipient can reject this payment");
        }

        if (payment.getStatus() != SettlementPaymentStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only pending payments can be rejected");
        }

        payment.setStatus(SettlementPaymentStatus.REJECTED);
        payment.setRejectedAt(OffsetDateTime.now());
        payment.setRejectionReason(normalizeText(rejectionReason));

        SettlementPayment savedPayment = settlementPaymentRepository.save(payment);
        return toPaymentResponse(savedPayment);
    }

    @Override
    @Transactional(readOnly = true)
    public List<FinancialLedgerEntryResponse> getGroupLedger(UUID actorUserId, UUID groupId) {
        if (actorUserId == null || groupId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Actor user ID and group ID are required");
        }

        groupAccessService.requireActiveMember(groupId, actorUserId);

        List<FinancialLedgerEntry> entries = financialLedgerEntryRepository.findAllByGroupIdWithUser(groupId);
        return entries.stream()
            .map(this::toLedgerResponse)
            .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Page<FinancialLedgerEntryResponse> getGroupLedger(UUID actorUserId, UUID groupId, Pageable pageable) {
        if (actorUserId == null || groupId == null || pageable == null) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Actor user ID, group ID and pageable are required"
            );
        }

        groupAccessService.requireActiveMember(groupId, actorUserId);

        return financialLedgerEntryRepository.findAllByGroupIdWithUser(groupId, pageable)
            .map(this::toLedgerResponse);
    }

    private void validateCreateRequest(UUID actorUserId, UUID groupId, CreateSettlementPaymentRequest request) {
        if (actorUserId == null || groupId == null || request == null) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Actor user ID, group ID and request are required"
            );
        }
        if (request.toUserId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Recipient user ID is required");
        }
        if (request.amount() == null || request.amount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Payment amount must be positive");
        }
        if (request.currency() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Currency is required");
        }
        if (request.idempotencyKey() == null || request.idempotencyKey().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency key is required");
        }
        if (request.idempotencyKey().trim().length() > 128) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Idempotency key must be at most 128 characters"
            );
        }
    }

    private BigDecimal normalizeAmount(BigDecimal amount) {
        try {
            return amount.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException ex) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Payment amount must have at most 2 decimal places"
            );
        }
    }

    private String normalizeText(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private boolean isMatchingIdempotentRequest(
        SettlementPayment existing,
        UUID actorUserId,
        UUID groupId,
        CreateSettlementPaymentRequest request,
        BigDecimal normalizedAmount,
        String normalizedNote
    ) {
        return existing.getGroup().getId().equals(groupId)
            && existing.getFromUser().getId().equals(actorUserId)
            && existing.getToUser().getId().equals(request.toUserId())
            && existing.getAmount().compareTo(normalizedAmount) == 0
            && existing.getCurrency() == request.currency()
            && Objects.equals(normalizeText(existing.getNote()), normalizedNote);
    }

    private void validateBalancesForPayment(
        UUID groupId,
        UUID fromUserId,
        UUID toUserId,
        BigDecimal amount,
        HttpStatus errorStatus
    ) {
        BigDecimal fromBalance = balanceQueryService.getNetBalance(groupId, fromUserId);
        if (fromBalance.compareTo(BigDecimal.ZERO) >= 0) {
            throw new ResponseStatusException(errorStatus, "Sender does not have an open debt balance");
        }

        BigDecimal toBalance = balanceQueryService.getNetBalance(groupId, toUserId);
        if (toBalance.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ResponseStatusException(errorStatus, "Recipient does not have an open credit balance");
        }

        BigDecimal maxPayableBySender = fromBalance.negate();
        if (amount.compareTo(maxPayableBySender) > 0) {
            throw new ResponseStatusException(errorStatus, "Payment amount exceeds sender's open debt");
        }

        if (amount.compareTo(toBalance) > 0) {
            throw new ResponseStatusException(errorStatus, "Payment amount exceeds recipient's open credit");
        }
    }

    private SettlementPaymentResponse toPaymentResponse(SettlementPayment payment) {
        return new SettlementPaymentResponse(
            payment.getId(),
            payment.getGroup().getId(),
            payment.getFromUser().getId(),
            payment.getFromUser().getFullName(),
            payment.getToUser().getId(),
            payment.getToUser().getFullName(),
            payment.getAmount(),
            payment.getCurrency(),
            payment.getIdempotencyKey(),
            payment.getStatus(),
            payment.getNote(),
            payment.getConfirmedAt(),
            payment.getRejectedAt(),
            payment.getRejectionReason(),
            payment.getCreatedAt()
        );
    }

    private FinancialLedgerEntryResponse toLedgerResponse(FinancialLedgerEntry entry) {
        return new FinancialLedgerEntryResponse(
            entry.getId(),
            entry.getGroup().getId(),
            entry.getUser().getId(),
            entry.getUser().getFullName(),
            entry.getEntryType(),
            entry.getDirection() != null ? entry.getDirection().trim() : null,
            entry.getAmount(),
            entry.getCurrency(),
            entry.getSourceExpense() != null ? entry.getSourceExpense().getId() : null,
            entry.getSourceSplit() != null ? entry.getSourceSplit().getId() : null,
            entry.getSourcePayment() != null ? entry.getSourcePayment().getId() : null,
            entry.getReversedEntry() != null ? entry.getReversedEntry().getId() : null,
            entry.getDescription(),
            entry.getCreatedAt()
        );
    }
}