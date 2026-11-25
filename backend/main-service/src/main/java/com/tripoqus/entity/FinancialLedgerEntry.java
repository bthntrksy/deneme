package com.tripoqus.entity;

import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.FinancialLedgerEntryType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Immutable
@Table(
    name = "financial_ledger_entries",
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_financial_ledger_entries_split_type", columnNames = {"source_split_id", "entry_type"}),
        @UniqueConstraint(name = "uk_financial_ledger_entries_payment_type", columnNames = {"source_payment_id", "entry_type"})
    }
)
public class FinancialLedgerEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false, columnDefinition = "UUID DEFAULT gen_random_uuid()")
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "group_id", nullable = false, updatable = false)
    private Group group;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_type", length = 30, nullable = false, updatable = false)
    private FinancialLedgerEntryType entryType;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "direction",nullable = false,length = 6,columnDefinition = "CHAR(6)")
    private String direction;

    @Column(name = "amount", precision = 12, scale = 2, nullable = false, updatable = false, columnDefinition = "NUMERIC(12, 2) CHECK (amount > 0)")
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(name = "currency", length = 10, nullable = false, updatable = false)
    private Currency currency;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_expense_id", nullable = true, updatable = false)
    private Expense sourceExpense;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_split_id", nullable = true, updatable = false)
    private ExpenseSplit sourceSplit;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_payment_id", nullable = true, updatable = false)
    private SettlementPayment sourcePayment;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reversed_entry_id", nullable = true, unique = true, updatable = false)
    private FinancialLedgerEntry reversedEntry;

    @Column(name = "description", columnDefinition = "TEXT", nullable = false, updatable = false)
    private String description;

    @Column(name = "created_at", nullable = false, updatable = false, columnDefinition = "TIMESTAMPTZ DEFAULT NOW()")
    private OffsetDateTime createdAt;

    public FinancialLedgerEntry() {
    }

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = OffsetDateTime.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public Group getGroup() {
        return group;
    }

    public void setGroup(Group group) {
        this.group = group;
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public FinancialLedgerEntryType getEntryType() {
        return entryType;
    }

    public void setEntryType(FinancialLedgerEntryType entryType) {
        this.entryType = entryType;
    }

    public String getDirection() {
        return direction;
    }

    public void setDirection(String direction) {
        this.direction = direction;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public Currency getCurrency() {
        return currency;
    }

    public void setCurrency(Currency currency) {
        this.currency = currency;
    }

    public Expense getSourceExpense() {
        return sourceExpense;
    }

    public void setSourceExpense(Expense sourceExpense) {
        this.sourceExpense = sourceExpense;
    }

    public ExpenseSplit getSourceSplit() {
        return sourceSplit;
    }

    public void setSourceSplit(ExpenseSplit sourceSplit) {
        this.sourceSplit = sourceSplit;
    }

    public SettlementPayment getSourcePayment() {
        return sourcePayment;
    }

    public void setSourcePayment(SettlementPayment sourcePayment) {
        this.sourcePayment = sourcePayment;
    }

    public FinancialLedgerEntry getReversedEntry() {
        return reversedEntry;
    }

    public void setReversedEntry(FinancialLedgerEntry reversedEntry) {
        this.reversedEntry = reversedEntry;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}