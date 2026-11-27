package com.tripoqus.service;

import com.tripoqus.entity.Expense;
import com.tripoqus.entity.ExpenseSplit;
import com.tripoqus.entity.SettlementPayment;

import java.util.List;
import java.util.UUID;

public interface FinancialLedgerService {

    void recordExpenseEntries(Expense expense, List<ExpenseSplit> splits);

    void reverseExpenseEntries(Expense expense);

    void verifyZeroSumInvariant(UUID groupId);

    void recordSettlementEntries(SettlementPayment payment);
}