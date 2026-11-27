package com.tripoqus.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
public class ExpenseSplitCalculator {

    public Map<UUID, BigDecimal> calculateEqualSplit(BigDecimal totalAmount, List<UUID> participantUserIds) {
        if (totalAmount == null || totalAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Total amount must be positive");
        }

        BigDecimal normalizedTotal;
        try {
            normalizedTotal = totalAmount.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Total amount must have at most 2 decimal places");
        }

        if (participantUserIds == null || participantUserIds.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "At least one participant is required");
        }

        Set<UUID> uniqueParticipants = new HashSet<>();
        for (UUID userId : participantUserIds) {
            if (userId == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Participant user ID cannot be null");
            }
            if (!uniqueParticipants.add(userId)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Duplicate participant user ID: " + userId);
            }
        }

        List<UUID> sortedParticipants = uniqueParticipants.stream()
            .sorted(Comparator.comparing(UUID::toString))
            .toList();

        long totalCents = normalizedTotal.movePointRight(2).longValueExact();
        int participantCount = sortedParticipants.size();
        long baseShareCents = totalCents / participantCount;
        long remainderCents = totalCents % participantCount;

        Map<UUID, BigDecimal> splits = new LinkedHashMap<>();
        for (int i = 0; i < participantCount; i++) {
            long shareCents = baseShareCents + (i < remainderCents ? 1L : 0L);
            splits.put(sortedParticipants.get(i), BigDecimal.valueOf(shareCents, 2));
        }

        return splits;
    }
}