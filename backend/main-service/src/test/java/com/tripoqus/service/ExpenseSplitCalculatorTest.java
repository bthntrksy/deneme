package com.tripoqus.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ExpenseSplitCalculatorTest {

    private ExpenseSplitCalculator calculator;

    @BeforeEach
    void setUp() {
        calculator = new ExpenseSplitCalculator();
    }

    @Test
    void calculateEqualSplitShouldDistributeRemainderCentsDeterministicallyFor100DividedBy3() {
        UUID userA = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID userB = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID userC = UUID.fromString("00000000-0000-0000-0000-000000000003");

        Map<UUID, BigDecimal> result = calculator.calculateEqualSplit(
            new BigDecimal("100.00"),
            List.of(userC, userA, userB)
        );

        assertEquals(3, result.size());
        assertEquals(0, new BigDecimal("33.34").compareTo(result.get(userA)));
        assertEquals(0, new BigDecimal("33.33").compareTo(result.get(userB)));
        assertEquals(0, new BigDecimal("33.33").compareTo(result.get(userC)));

        BigDecimal sum = result.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, new BigDecimal("100.00").compareTo(sum));
    }

    @Test
    void calculateEqualSplitShouldSplitEvenlyWhenDivisible() {
        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();
        UUID userC = UUID.randomUUID();

        Map<UUID, BigDecimal> result = calculator.calculateEqualSplit(
            new BigDecimal("900.00"),
            List.of(userA, userB, userC)
        );

        assertEquals(3, result.size());
        assertEquals(0, new BigDecimal("300.00").compareTo(result.get(userA)));
        assertEquals(0, new BigDecimal("300.00").compareTo(result.get(userB)));
        assertEquals(0, new BigDecimal("300.00").compareTo(result.get(userC)));
    }

    @Test
    void calculateEqualSplitShouldProduceIdenticalResultRegardlessOfInputOrder() {
        UUID user1 = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID user2 = UUID.fromString("22222222-2222-2222-2222-222222222222");
        UUID user3 = UUID.fromString("33333333-3333-3333-3333-333333333333");

        Map<UUID, BigDecimal> first = calculator.calculateEqualSplit(
            new BigDecimal("10.01"),
            List.of(user3, user1, user2)
        );
        Map<UUID, BigDecimal> second = calculator.calculateEqualSplit(
            new BigDecimal("10.01"),
            List.of(user2, user3, user1)
        );

        assertEquals(first, second);
        assertEquals(0, new BigDecimal("3.34").compareTo(first.get(user1)));
        assertEquals(0, new BigDecimal("3.34").compareTo(first.get(user2)));
        assertEquals(0, new BigDecimal("3.33").compareTo(first.get(user3)));
    }

    @Test
    void calculateEqualSplitShouldHandleTinyAmountWithZeroShareForRemainingParticipants() {
        UUID userA = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID userB = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID userC = UUID.fromString("00000000-0000-0000-0000-000000000003");

        Map<UUID, BigDecimal> result = calculator.calculateEqualSplit(
            new BigDecimal("0.02"),
            List.of(userA, userB, userC)
        );

        assertEquals(0, new BigDecimal("0.01").compareTo(result.get(userA)));
        assertEquals(0, new BigDecimal("0.01").compareTo(result.get(userB)));
        assertEquals(0, new BigDecimal("0.00").compareTo(result.get(userC)));
    }

    @Test
    void calculateEqualSplitShouldAssignFullAmountToSingleParticipant() {
        UUID userA = UUID.randomUUID();

        Map<UUID, BigDecimal> result = calculator.calculateEqualSplit(
            new BigDecimal("45.50"),
            List.of(userA)
        );

        assertEquals(1, result.size());
        assertEquals(0, new BigDecimal("45.50").compareTo(result.get(userA)));
    }

    @Test
    void calculateEqualSplitShouldRejectZeroOrNegativeAmount() {
        UUID userA = UUID.randomUUID();

        ResponseStatusException zeroEx = assertThrows(
            ResponseStatusException.class,
            () -> calculator.calculateEqualSplit(BigDecimal.ZERO, List.of(userA))
        );
        assertEquals(HttpStatus.BAD_REQUEST, zeroEx.getStatusCode());

        ResponseStatusException negativeEx = assertThrows(
            ResponseStatusException.class,
            () -> calculator.calculateEqualSplit(new BigDecimal("-10.00"), List.of(userA))
        );
        assertEquals(HttpStatus.BAD_REQUEST, negativeEx.getStatusCode());
    }

    @Test
    void calculateEqualSplitShouldRejectMoreThanTwoDecimalPlaces() {
        UUID userA = UUID.randomUUID();

        ResponseStatusException ex = assertThrows(
            ResponseStatusException.class,
            () -> calculator.calculateEqualSplit(new BigDecimal("10.123"), List.of(userA))
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void calculateEqualSplitShouldRejectEmptyNullOrDuplicateParticipants() {
        UUID userA = UUID.randomUUID();

        ResponseStatusException emptyEx = assertThrows(
            ResponseStatusException.class,
            () -> calculator.calculateEqualSplit(new BigDecimal("100.00"), List.of())
        );
        assertEquals(HttpStatus.BAD_REQUEST, emptyEx.getStatusCode());

        ResponseStatusException nullElementEx = assertThrows(
            ResponseStatusException.class,
            () -> calculator.calculateEqualSplit(new BigDecimal("100.00"), Arrays.asList(userA, null))
        );
        assertEquals(HttpStatus.BAD_REQUEST, nullElementEx.getStatusCode());

        ResponseStatusException duplicateEx = assertThrows(
            ResponseStatusException.class,
            () -> calculator.calculateEqualSplit(new BigDecimal("100.00"), List.of(userA, userA))
        );
        assertEquals(HttpStatus.BAD_REQUEST, duplicateEx.getStatusCode());
    }
}