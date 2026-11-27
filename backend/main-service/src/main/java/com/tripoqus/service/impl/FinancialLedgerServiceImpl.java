package com.tripoqus.service.impl;

import com.tripoqus.entity.Expense;
import com.tripoqus.entity.ExpenseSplit;
import com.tripoqus.entity.FinancialLedgerEntry;
import com.tripoqus.entity.enums.FinancialLedgerEntryType;
import com.tripoqus.repository.FinancialLedgerEntryRepository;
import com.tripoqus.service.FinancialLedgerService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import com.tripoqus.entity.SettlementPayment;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class FinancialLedgerServiceImpl implements FinancialLedgerService {

    private static final String DIRECTION_CREDIT = "CREDIT";
    private static final String DIRECTION_DEBIT = "DEBIT";

    private final FinancialLedgerEntryRepository financialLedgerEntryRepository;

    public FinancialLedgerServiceImpl(FinancialLedgerEntryRepository financialLedgerEntryRepository) {
        this.financialLedgerEntryRepository = financialLedgerEntryRepository;
    }

    @Override
    @Transactional
    public void recordExpenseEntries(Expense expense, List<ExpenseSplit> splits) {
        if (expense == null || splits == null || splits.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expense and splits are required");
        }

        List<FinancialLedgerEntry> entries = new ArrayList<>();

        FinancialLedgerEntry paidEntry = new FinancialLedgerEntry();
        paidEntry.setGroup(expense.getGroup());
        paidEntry.setUser(expense.getPaidByUser());
        paidEntry.setEntryType(FinancialLedgerEntryType.EXPENSE_PAID);
        paidEntry.setDirection(DIRECTION_CREDIT);
        paidEntry.setAmount(expense.getTotalAmount());
        paidEntry.setCurrency(expense.getCurrency());
        paidEntry.setSourceExpense(expense);
        paidEntry.setDescription("Expense paid: " + expense.getTitle());
        entries.add(paidEntry);

        for (ExpenseSplit split : splits) {
            if (split.getShareAmount() == null || split.getShareAmount().compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            FinancialLedgerEntry debtEntry = new FinancialLedgerEntry();
            debtEntry.setGroup(expense.getGroup());
            debtEntry.setUser(split.getUser());
            debtEntry.setEntryType(FinancialLedgerEntryType.EXPENSE_SPLIT_DEBT);
            debtEntry.setDirection(DIRECTION_DEBIT);
            debtEntry.setAmount(split.getShareAmount());
            debtEntry.setCurrency(expense.getCurrency());
            debtEntry.setSourceExpense(expense);
            debtEntry.setSourceSplit(split);
            debtEntry.setDescription("Expense share: " + expense.getTitle());
            entries.add(debtEntry);
        }

        financialLedgerEntryRepository.saveAll(entries);
        financialLedgerEntryRepository.flush();

        verifyZeroSumInvariant(expense.getGroup().getId());
    }

    @Override
    @Transactional
    public void reverseExpenseEntries(Expense expense) {
        if (expense == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expense is required");
        }

        if (financialLedgerEntryRepository.existsBySourceExpenseIdAndReversedEntryIsNotNull(expense.getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Expense ledger entries have already been reversed");
        }

        List<FinancialLedgerEntry> originalEntries = financialLedgerEntryRepository
            .findOriginalEntriesBySourceExpenseId(expense.getId());

        if (originalEntries.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "No original ledger entries found for expense");
        }

        List<FinancialLedgerEntry> reversalEntries = new ArrayList<>();
        for (FinancialLedgerEntry original : originalEntries) {
            boolean originalIsCredit = DIRECTION_CREDIT.equals(original.getDirection().trim());

            FinancialLedgerEntry reversal = new FinancialLedgerEntry();
            reversal.setGroup(original.getGroup());
            reversal.setUser(original.getUser());
            reversal.setEntryType(
                originalIsCredit ? FinancialLedgerEntryType.REVERSAL_DEBIT : FinancialLedgerEntryType.REVERSAL_CREDIT
            );
            reversal.setDirection(originalIsCredit ? DIRECTION_DEBIT : DIRECTION_CREDIT);
            reversal.setAmount(original.getAmount());
            reversal.setCurrency(original.getCurrency());
            reversal.setSourceExpense(original.getSourceExpense());
            reversal.setSourceSplit(original.getSourceSplit());
            reversal.setSourcePayment(original.getSourcePayment());
            reversal.setReversedEntry(original);
            reversal.setDescription("Reversal: " + original.getDescription());
            reversalEntries.add(reversal);
        }

        financialLedgerEntryRepository.saveAll(reversalEntries);
        financialLedgerEntryRepository.flush();

        verifyZeroSumInvariant(expense.getGroup().getId());
    }

    @Override
    @Transactional(readOnly = true)
    public void verifyZeroSumInvariant(UUID groupId) {
        List<Object[]> rows = financialLedgerEntryRepository.findNetBalancesByGroupId(groupId);
        BigDecimal total = BigDecimal.ZERO;
        for (Object[] row : rows) {
            if (row[1] != null) {
                total = total.add((BigDecimal) row[1]);
            }
        }
        if (total.compareTo(BigDecimal.ZERO) != 0) {
            throw new IllegalStateException(
                "Zero-sum invariant violated for group " + groupId + ": sum=" + total
            );
        }
    }
    
    @Override
    @Transactional
    public void recordSettlementEntries(SettlementPayment payment) {
        if (payment == null || payment.getId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Settlement payment is required");
        }

        if (financialLedgerEntryRepository.existsBySourcePaymentId(payment.getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Settlement payment ledger entries already exist");
        }

        FinancialLedgerEntry sentEntry = new FinancialLedgerEntry();
        sentEntry.setGroup(payment.getGroup());
        sentEntry.setUser(payment.getFromUser());
        sentEntry.setEntryType(FinancialLedgerEntryType.SETTLEMENT_SENT);
        sentEntry.setDirection(DIRECTION_CREDIT);
        sentEntry.setAmount(payment.getAmount());
        sentEntry.setCurrency(payment.getCurrency());
        sentEntry.setSourcePayment(payment);
        sentEntry.setDescription("Settlement sent to " + payment.getToUser().getFullName());

        FinancialLedgerEntry receivedEntry = new FinancialLedgerEntry();
        receivedEntry.setGroup(payment.getGroup());
        receivedEntry.setUser(payment.getToUser());
        receivedEntry.setEntryType(FinancialLedgerEntryType.SETTLEMENT_RECEIVED);
        receivedEntry.setDirection(DIRECTION_DEBIT);
        receivedEntry.setAmount(payment.getAmount());
        receivedEntry.setCurrency(payment.getCurrency());
        receivedEntry.setSourcePayment(payment);
        receivedEntry.setDescription("Settlement received from " + payment.getFromUser().getFullName());

        financialLedgerEntryRepository.saveAll(List.of(sentEntry, receivedEntry));
        financialLedgerEntryRepository.flush();

        verifyZeroSumInvariant(payment.getGroup().getId());
    }
}